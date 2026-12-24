'use strict';

/* ServiceFlow UI. No build step, no dependencies. All data from the collector is untrusted,
   so everything is put on the page with textContent / setAttribute, never innerHTML. */

const NS = 'http://www.w3.org/2000/svg';
const KEY_STORE = 'serviceflow.readKey';
const MAX_EVENTS = 5000;

const state = {
  events: new Map(),          // eventId -> event
  selected: null,             // node name
  tab: 'in',                  // 'in' | 'out'
  trace: null,                // traceId being shown, or null
  open: new Set(),            // expanded row ids
  pulses: new Map(),          // edge key -> expiry ms
  graph: { nodes: [], edges: [] },
  key: localStorage.getItem(KEY_STORE) || '',
  socket: null,
  retry: 0,
  dirty: false,
  pos: new Map(),             // node name -> {x, y}: where the user dragged it (loaded below)
  drag: null,
};

/* ---------- remembered positions (per browser, per page address) ---------- */
const LAYOUT_STORE = 'serviceflow.layout:' + location.pathname;
function loadPositions() {
  try {
    const raw = JSON.parse(localStorage.getItem(LAYOUT_STORE) || '{}');
    return new Map(Object.entries(raw).filter(([, p]) => p && Number.isFinite(p.x) && Number.isFinite(p.y)));
  } catch { return new Map(); }
}
state.pos = loadPositions();
function savePositions() {
  try { localStorage.setItem(LAYOUT_STORE, JSON.stringify(Object.fromEntries(state.pos))); } catch { /* storage full or blocked: positions last until reload */ }
}

/* ---------- tiny DOM helpers ---------- */
function h(tag, attrs, ...kids) {
  const node = document.createElement(tag);
  for (const [k, v] of Object.entries(attrs || {})) {
    if (v == null || v === false) continue;
    if (k === 'class') node.className = v;
    else if (k.startsWith('on')) node.addEventListener(k.slice(2), v);
    else node.setAttribute(k, v === true ? '' : v);
  }
  for (const kid of kids.flat()) if (kid != null && kid !== false) node.append(kid);
  return node;
}
function s(tag, attrs, ...kids) {
  const node = document.createElementNS(NS, tag);
  for (const [k, v] of Object.entries(attrs || {})) {
    if (v == null) continue;
    if (k.startsWith('on')) node.addEventListener(k.slice(2), v);
    else node.setAttribute(k, v);
  }
  for (const kid of kids.flat()) if (kid != null) node.append(kid);
  return node;
}
const $ = (id) => document.getElementById(id);

/* ---------- loading ---------- */
// The collector serves this page at /, the embedded starter at <app>/serviceflow/; every call goes under the page's own folder.
const BASE = location.pathname.replace(/[^/]*$/, '').replace(/\/$/, '');

async function api(path) {
  const res = await fetch(BASE + path, { headers: { 'X-Serviceflow-Read-Key': state.key } });
  if (res.status === 401) throw Object.assign(new Error('unauthorized'), { unauthorized: true });
  if (!res.ok) throw new Error(path + ' -> ' + res.status);
  return res.json();
}

async function loadEvents() {
  const events = await api('/api/events?limit=1000');
  state.events.clear();
  addEvents(events, false);
}

function addEvents(list, live) {
  for (const e of list) {
    state.events.set(e.eventId, e);
    if (live && e.direction === 'OUTBOUND') pulse(e);
  }
  if (state.events.size > MAX_EVENTS) {
    const oldest = [...state.events.values()].sort((a, b) => a.startedAtMs - b.startedAtMs)
      .slice(0, state.events.size - MAX_EVENTS);
    for (const e of oldest) state.events.delete(e.eventId);
  }
  scheduleRender();
}

function pulse(outbound) {
  // the edge key needs the callee, which may not have arrived yet; pulse by source+peer and let render match
  state.pulses.set(outbound.service + '>' + (outbound.peer || ''), Date.now() + 1400);
  setTimeout(scheduleRender, 1450);
}

/* ---------- graph model ---------- */
function buildGraph() {
  const events = [...state.events.values()];
  const owner = new Map();                 // outbound spanId -> service that received it
  const instrumented = new Set();
  for (const e of events) {
    instrumented.add(e.service);
    if (e.direction === 'INBOUND' && e.parentSpanId) owner.set(e.parentSpanId, e.service);
  }
  const nodes = new Map();
  const node = (name) => {
    if (!nodes.has(name)) nodes.set(name, { name, external: !instrumented.has(name), in: 0, out: 0, err: 0, ms: 0, n: 0 });
    return nodes.get(name);
  };
  const edges = new Map();
  for (const e of events) {
    const bad = e.error != null || e.status == null || e.status >= 500;
    if (e.direction === 'INBOUND') {
      const n = node(e.service);
      n.in++; n.n++; n.ms += e.durationMs; if (bad) n.err++;
    } else {
      node(e.service).out++;
      const target = owner.get(e.spanId) || e.peer || 'unknown';
      const t = node(target);
      if (t.external) { t.in++; t.n++; t.ms += e.durationMs; if (bad) t.err++; }
      const key = e.service + '>' + target;
      let edge = edges.get(key);
      if (!edge) edges.set(key, edge = { key, source: e.service, target, peer: e.peer || '', count: 0, ms: 0, lastAt: 0, bad: false });
      edge.count++; edge.ms += e.durationMs;
      if (e.startedAtMs >= edge.lastAt) { edge.lastAt = e.startedAtMs; edge.bad = bad; }
    }
  }
  return { nodes: [...nodes.values()], edges: [...edges.values()] };
}

const NODE_H = 46, LAYER_GAP = 120, ROW_GAP = 78, COL_GAP = 36, PAD = 60, MARGIN = 12;

/** Split one layer into rows no wider than maxRow, so a wide layer wraps instead of stretching the page. */
function wrapRows(layer, maxRow) {
  const rows = [];
  let row = [], used = 0;
  for (const n of layer) {
    const need = n.w + (row.length ? COL_GAP : 0);
    if (row.length && used + need > maxRow) { rows.push(row); row = []; used = 0; }
    used += n.w + (row.length ? COL_GAP : 0);
    row.push(n);
  }
  if (row.length) rows.push(row);
  return rows;
}

/** True when two nodes (centre x, y and width w) are closer than MARGIN. */
function overlaps(a, b, margin = MARGIN) {
  return Math.abs(a.x - b.x) < (a.w + b.w) / 2 + margin && Math.abs(a.y - b.y) < NODE_H + margin;
}

/** Push nodes that are not pinned out of the way of the ones that are, until nothing overlaps. */
function separate(nodes, pinned) {
  for (let pass = 0; pass < 40; pass++) {
    let moved = false;
    for (let i = 0; i < nodes.length; i++) {
      for (let j = i + 1; j < nodes.length; j++) {
        const a = nodes[i], b = nodes[j];
        if (!overlaps(a, b)) continue;
        // move the one that is free; if both are free (or both pinned) the later one gives way
        const mover = pinned.has(b.name) && !pinned.has(a.name) ? a : b;
        const fixed = mover === a ? b : a;
        const dx = (mover.w + fixed.w) / 2 + MARGIN - Math.abs(mover.x - fixed.x);
        const dy = NODE_H + MARGIN - Math.abs(mover.y - fixed.y);
        if (dx <= dy) mover.x += (mover.x >= fixed.x ? 1 : -1) * dx; else mover.y += (mover.y >= fixed.y ? 1 : -1) * dy;
        moved = true;
      }
    }
    if (!moved) break;
  }
}

function layout(graph, available) {
  const { nodes, edges } = graph;
  const byName = new Map(nodes.map((n) => [n.name, n]));
  const out = new Map(nodes.map((n) => [n.name, []]));
  for (const e of edges) if (e.source !== e.target) out.get(e.source).push(e);

  // break cycles: edges that point back along a depth-first walk do not take part in layering
  const color = new Map();
  const back = new Set();
  const visit = (name) => {
    color.set(name, 1);
    for (const e of out.get(name)) {
      const c = color.get(e.target) || 0;
      if (c === 1) back.add(e.key);
      else if (c === 0) visit(e.target);
    }
    color.set(name, 2);
  };
  const hasIncoming = new Set(edges.filter((e) => e.source !== e.target).map((e) => e.target));
  for (const n of nodes) if (!hasIncoming.has(n.name)) visit(n.name);
  for (const n of nodes) if (!color.get(n.name)) visit(n.name);

  const layerOf = new Map(nodes.map((n) => [n.name, 0]));
  const forward = edges.filter((e) => e.source !== e.target && !back.has(e.key));
  for (let i = 0; i < nodes.length; i++) {
    let changed = false;
    for (const e of forward) {
      const want = layerOf.get(e.source) + 1;
      if (layerOf.get(e.target) < want) { layerOf.set(e.target, want); changed = true; }
    }
    if (!changed) break;
  }
  const layers = [];
  for (const n of nodes) (layers[layerOf.get(n.name)] ||= []).push(n);
  for (let i = 0; i < layers.length; i++) if (!layers[i]) layers[i] = [];

  // a few barycenter passes keep connected services close together
  const order = new Map();
  layers.forEach((l) => { l.sort((a, b) => a.name.localeCompare(b.name)); l.forEach((n, i) => order.set(n.name, i)); });
  for (let pass = 0; pass < 4; pass++) {
    for (let li = 1; li < layers.length; li++) {
      const score = (n) => {
        const parents = forward.filter((e) => e.target === n.name).map((e) => order.get(e.source));
        return parents.length ? parents.reduce((a, b) => a + b, 0) / parents.length : order.get(n.name);
      };
      layers[li].sort((a, b) => score(a) - score(b));
      layers[li].forEach((n, i) => order.set(n.name, i));
    }
  }

  for (const n of nodes) n.w = Math.max(112, n.name.length * 7.6 + 34);
  // rows wrap at the width of the window, so the page grows downwards, not sideways
  const maxRow = Math.max(360, available - PAD * 2);
  const grid = layers.map((l) => wrapRows(l, maxRow));
  const rowWidth = (row) => row.reduce((sum, n) => sum + n.w, 0) + COL_GAP * Math.max(0, row.length - 1);
  const widest = Math.max(360, ...grid.flat().map(rowWidth));
  const width = Math.max(available, widest + PAD * 2);
  let y = PAD + NODE_H / 2;
  grid.forEach((rows, li) => {
    rows.forEach((row, ri) => {
      let x = (width - rowWidth(row)) / 2;
      for (const n of row) { n.x = x + n.w / 2; n.y = y; n.layer = li; x += n.w + COL_GAP; }
      y += ri < rows.length - 1 ? ROW_GAP : 0;
    });
    y += LAYER_GAP;
  });
  let height = y - LAYER_GAP + NODE_H / 2 + PAD;

  // places the user chose win over the automatic ones; everything else steps aside
  const pinned = new Set();
  for (const n of nodes) {
    const p = state.pos.get(n.name);
    if (p) { n.x = p.x; n.y = p.y; pinned.add(n.name); }
  }
  separate(nodes, pinned);
  for (const n of nodes) {
    n.x = Math.max(n.w / 2 + MARGIN, n.x);
    n.y = Math.max(NODE_H / 2 + MARGIN, n.y);
  }
  const right = Math.max(...nodes.map((n) => n.x + n.w / 2)) + PAD;
  const bottom = Math.max(...nodes.map((n) => n.y + NODE_H / 2)) + PAD;
  return { width: Math.max(width, right), height: Math.max(height, bottom), byName, back };
}

/* ---------- rendering the graph ---------- */
function edgePath(a, b) {
  if (b.layer > a.layer) {
    const y1 = a.y + NODE_H / 2, y2 = b.y - NODE_H / 2, dy = Math.max(30, (y2 - y1) / 2);
    return `M${a.x},${y1} C${a.x},${y1 + dy} ${b.x},${y2 - dy} ${b.x},${y2}`;
  }
  // same layer or pointing back up: leave from the right side and loop round
  const x1 = a.x + a.w / 2, x2 = b.x + b.w / 2, bulge = 70;
  if (a === b) return `M${x1},${a.y - 8} C${x1 + 50},${a.y - 40} ${x1 + 50},${a.y + 40} ${x1},${a.y + 8}`;
  return `M${x1},${a.y} C${x1 + bulge},${a.y} ${x2 + bulge},${b.y} ${x2},${b.y}`;
}

function renderGraph() {
  const svg = $('graph');
  state.graph = buildGraph();
  const { nodes, edges } = state.graph;
  $('empty').hidden = nodes.length > 0;
  $('meta').textContent = `${nodes.filter((n) => !n.external).length} services · ${state.events.size} events`;
  svg.replaceChildren();
  if (!nodes.length) { svg.setAttribute('width', 0); svg.setAttribute('height', 0); return; }

  const geo = layout(state.graph, Math.max(480, $('stage').clientWidth - 8));
  state.geo = geo;
  svg.setAttribute('width', geo.width);
  svg.setAttribute('height', geo.height);
  svg.setAttribute('viewBox', `0 0 ${geo.width} ${geo.height}`);

  const marker = (id, cls) => s('marker', { id, class: cls, viewBox: '0 0 10 10', refX: 9, refY: 5, markerWidth: 7, markerHeight: 7, orient: 'auto-start-reverse' },
    s('path', { d: 'M0,1 L9,5 L0,9 z' }));
  svg.append(s('defs', {}, marker('arrow', ''), marker('arrow-bad', 'bad')));

  const now = Date.now();
  const sel = state.selected;
  const edgeLayer = s('g'), labelLayer = s('g'), nodeLayer = s('g');
  for (const e of edges) {
    const a = geo.byName.get(e.source), b = geo.byName.get(e.target);
    const path = edgePath(a, b);
    const related = sel && (e.source === sel || e.target === sel);
    const cls = ['edge', edges.length > 12 && !e.bad ? 'crowded' : '', e.bad ? 'bad' : '', sel && !related ? 'dim' : '', related ? 'hot' : '',
      (state.pulses.get(e.source + '>' + e.peer) || 0) > now ? 'pulse' : ''].filter(Boolean).join(' ');
    edgeLayer.append(s('path', { class: cls, d: path, 'marker-end': `url(#${e.bad ? 'arrow-bad' : 'arrow'})` }));
    const hit = s('path', { class: 'edge-hit', d: path });
    hit.append(s('title', {}, `${e.source} → ${e.target}\n${e.count} calls, avg ${Math.round(e.ms / e.count)} ms`));
    edgeLayer.append(hit);
    if (!sel || related) {
      // near the called end: labels of many edges leaving one node then sit above their own targets instead of piling up mid-way
      const t = b.layer > a.layer ? 0.8 : 0.5;
      const lx = a.x + (b.x - a.x) * t, ly = a.y + (b.y - a.y) * t - 4;
      labelLayer.append(s('text', { class: 'edge-label', x: lx, y: ly }, `${e.count} · ${Math.round(e.ms / e.count)}ms`));
    }
  }
  for (const n of nodes) {
    const cls = ['node', n.external ? 'ext' : '', sel === n.name ? 'sel' : ''].filter(Boolean).join(' ');
    const g = s('g', { class: cls + (state.drag && state.drag.name === n.name ? ' drag' : ''), transform: `translate(${n.x - n.w / 2},${n.y - NODE_H / 2})`,
      onpointerdown: (ev) => startDrag(ev, n) });
    g.append(s('rect', { width: n.w, height: NODE_H, rx: NODE_H / 2 }));
    g.append(s('text', { x: n.w / 2, y: 20 }, n.name));
    g.append(s('text', { class: 'sub', x: n.w / 2, y: 35 }, `${n.in} in · ${n.out} out`));
    if (n.err) g.append(s('circle', { class: 'flag', cx: n.w - 12, cy: 12, r: 4 }));
    nodeLayer.append(g);
  }
  svg.append(edgeLayer, labelLayer, nodeLayer);
}

/* ---------- dragging nodes ---------- */
/** The free position closest to {x, y}, searched in growing rings (up to 220 px away); null if there is none. */
function nearestFree(want, free, maxX, minX) {
  if (free(want)) return want;
  for (let r = 12; r <= 220; r += 12) {
    let best = null, bestD = Infinity;
    const steps = Math.max(12, Math.round(r / 5));
    for (let i = 0; i < steps; i++) {
      const a = (i / steps) * Math.PI * 2;
      const p = { x: Math.min(Math.max(want.x + Math.cos(a) * r, minX), maxX), y: Math.max(want.y + Math.sin(a) * r, NODE_H / 2 + MARGIN) };
      const d = Math.hypot(p.x - want.x, p.y - want.y);
      if (d < bestD && free(p)) { best = p; bestD = d; }
    }
    if (best) return best;
  }
  return null;
}

// A press that moves less than a few pixels is a click (select); a longer one moves the node, never onto another node.
function startDrag(ev, n) {
  if (ev.button !== 0) return;
  ev.preventDefault();
  const rect = $('graph').getBoundingClientRect();
  state.drag = { name: n.name, startX: ev.clientX, startY: ev.clientY, offX: ev.clientX - rect.left - n.x, offY: ev.clientY - rect.top - n.y, moved: false };
}

window.addEventListener('pointermove', (ev) => {
  const d = state.drag;
  if (!d) return;
  if (!d.moved && Math.hypot(ev.clientX - d.startX, ev.clientY - d.startY) < 5) return;
  d.moved = true;
  const geo = state.geo, me = geo.byName.get(d.name);
  const rect = $('graph').getBoundingClientRect();
  const want = {
    x: Math.min(Math.max(ev.clientX - rect.left - d.offX, me.w / 2 + MARGIN), geo.width - me.w / 2 - MARGIN),
    y: Math.max(ev.clientY - rect.top - d.offY, NODE_H / 2 + MARGIN),
  };
  const others = state.graph.nodes.filter((o) => o.name !== d.name);
  const free = (p) => !others.some((o) => overlaps({ x: p.x, y: p.y, w: me.w }, o));
  // where the pointer is, or the closest free place to it: a node dropped on another one lands next to it, never on top
  const ok = nearestFree(want, free, geo.width - me.w / 2 - MARGIN, me.w / 2 + MARGIN);
  if (!ok || (ok.x === me.x && ok.y === me.y)) return;
  state.pos.set(d.name, ok);
  redrawGraphSoon();
});

window.addEventListener('pointerup', () => {
  const d = state.drag;
  if (!d) return;
  state.drag = null;
  if (d.moved) { savePositions(); redrawGraphSoon(); } else select(d.name);
});
window.addEventListener('pointercancel', () => { state.drag = null; redrawGraphSoon(); });

let resizeTimer;
window.addEventListener('resize', () => { clearTimeout(resizeTimer); resizeTimer = setTimeout(scheduleRender, 150); });

/* ---------- the side panel ---------- */
function select(name) {
  state.selected = state.selected === name ? null : name;
  state.trace = null;
  state.open.clear();
  if (state.selected) fetchMore(state.selected);
  scheduleRender();
}

async function fetchMore(name) {
  try {
    const node = state.graph.nodes.find((n) => n.name === name);
    if (node && node.external) return;
    addEvents(await api('/api/events?limit=1000&service=' + encodeURIComponent(name)), false);
  } catch (e) { if (e.unauthorized) askKey(); }
}

function eventsFor(name, tab) {
  const node = state.graph.nodes.find((n) => n.name === name);
  const owner = new Map();
  for (const e of state.events.values()) if (e.direction === 'INBOUND' && e.parentSpanId) owner.set(e.parentSpanId, e.service);
  const list = [];
  for (const e of state.events.values()) {
    if (tab === 'in') {
      if (node && node.external ? (e.direction === 'OUTBOUND' && (owner.get(e.spanId) || e.peer) === name)
        : (e.direction === 'INBOUND' && e.service === name)) list.push(e);
    } else if (e.direction === 'OUTBOUND' && e.service === name) list.push(e);
  }
  return list.sort((a, b) => b.startedAtMs - a.startedAtMs);
}

const isBad = (e) => e.error != null || e.status == null || e.status >= 500;
const time = (ms) => { const d = new Date(ms); return d.toLocaleTimeString([], { hour12: false }) + '.' + String(d.getMilliseconds()).padStart(3, '0'); };

function renderPanel() {
  const panel = $('panel');
  if (!state.selected) { panel.hidden = true; return; }
  panel.hidden = false;
  const node = state.graph.nodes.find((n) => n.name === state.selected);
  if (!node) { state.selected = null; panel.hidden = true; return; }
  const keepScroll = panel.querySelector('.list, .trace')?.scrollTop || 0;
  panel.replaceChildren();

  const avg = node.n ? Math.round(node.ms / node.n) : 0;
  panel.append(h('div', { class: 'p-head' },
    h('div', { class: 'p-title' }, node.name, node.external ? h('span', { class: 'tag' }, 'not instrumented') : null,
      h('button', { class: 'x', title: 'Close', onclick: () => select(node.name) }, '×')),
    h('div', { class: 'stats' },
      stat(node.in, node.external ? 'calls to it' : 'received'), stat(node.out, 'sent'),
      stat(node.err, 'failed', node.err > 0), stat(avg + ' ms', 'avg served'))));

  if (state.trace) { renderTrace(panel); return; }

  panel.append(h('div', { class: 'tabs' },
    tabButton('in', node.external ? 'Calls to it' : 'Received'), tabButton('out', 'Sent')));
  const list = h('div', { class: 'list' });
  const rows = eventsFor(node.name, state.tab).slice(0, 200);
  if (!rows.length) list.append(h('div', { class: 'none' }, state.tab === 'in' ? 'Nothing received yet.' : 'Nothing sent yet.'));
  for (const e of rows) {
    list.append(row(e));
    if (state.open.has(e.eventId)) list.append(detail(e));
  }
  panel.append(list);
  list.scrollTop = keepScroll;
}

const stat = (value, label, bad) => h('div', { class: 'stat' + (bad ? ' bad' : '') }, h('b', {}, String(value)), h('span', {}, label));
const tabButton = (id, label) => h('button', { class: 'tab' + (state.tab === id ? ' on' : ''), onclick: () => { state.tab = id; state.open.clear(); scheduleRender(); } }, label);

function chip(e) {
  if (e.status == null) return h('span', { class: 'chip err' }, 'ERR');
  return h('span', { class: 'chip c' + Math.floor(e.status / 100) }, String(e.status));
}

function row(e) {
  const who = e.direction === 'INBOUND' ? (e.peer ? 'from ' + e.peer : 'from a client') : 'to ' + (e.peer || '?');
  return h('div', { class: 'row', onclick: () => { state.open.has(e.eventId) ? state.open.delete(e.eventId) : state.open.add(e.eventId); scheduleRender(); } },
    h('div', { class: 'l1' }, h('span', { class: 'method' }, e.method), h('span', { class: 'path', title: e.path }, e.path + (e.query ? '?' + e.query : '')),
      chip(e), h('span', { class: 'ms' }, e.durationMs + ' ms')),
    h('div', { class: 'l2' }, h('span', {}, time(e.startedAtMs)), h('span', {}, who)));
}

function pretty(text) {
  if (text == null || text === '') return null;
  try { return JSON.stringify(JSON.parse(text), null, 2); } catch { return text; }
}
function headersText(json) {
  if (!json) return null;
  try { return Object.entries(JSON.parse(json)).map(([k, v]) => `${k}: ${v}`).join('\n'); } catch { return json; }
}

function detail(e) {
  const part = (title, text, cls) => text ? [h('h4', {}, title), h('pre', { class: cls }, text)] : [];
  return h('div', { class: 'detail' },
    part('Error', e.error, 'err'),
    part('Request headers', headersText(e.requestHeaders)),
    part('Request body', pretty(e.requestBody)),
    part('Response headers', headersText(e.responseHeaders)),
    part('Response body', pretty(e.responseBody)),
    h('button', { class: 'linkbtn', onclick: (ev) => { ev.stopPropagation(); openTrace(e.traceId); } }, 'Open trace'));
}

async function openTrace(traceId) {
  state.trace = traceId;
  try { addEvents(await api('/api/traces/' + encodeURIComponent(traceId)), false); } catch { /* show what we have */ }
  scheduleRender();
}

function renderTrace(panel) {
  panel.append(h('button', { class: 'ghost back', onclick: () => { state.trace = null; scheduleRender(); } }, '← back to requests'));
  const spans = [...state.events.values()].filter((e) => e.traceId === state.trace).sort((a, b) => a.startedAtMs - b.startedAtMs);
  const wrap = h('div', { class: 'trace' });
  if (!spans.length) { wrap.append(h('div', { class: 'none' }, 'No events for this trace.')); panel.append(wrap); return; }
  const t0 = Math.min(...spans.map((e) => e.startedAtMs));
  const total = Math.max(1, Math.max(...spans.map((e) => e.startedAtMs + e.durationMs)) - t0);
  const bySpan = new Map(spans.map((e) => [e.spanId, e]));
  const depth = (e) => { let d = 0, p = bySpan.get(e.parentSpanId); while (p && d < 20) { d++; p = bySpan.get(p.parentSpanId); } return d; };
  for (const e of spans) {
    const left = ((e.startedAtMs - t0) / total) * 100, width = Math.max(1, (e.durationMs / total) * 100);
    const label = h('div', { class: 'nm', style: `padding-left:${depth(e) * 12}px`, title: `${e.service} ${e.method} ${e.path}` },
      e.service, ' ', h('small', {}, (e.direction === 'OUTBOUND' ? '→ ' : '') + e.method + ' ' + e.path + ' · ' + e.durationMs + ' ms'));
    const bar = h('div', { class: 'bar ' + (isBad(e) ? 'bad' : e.direction === 'OUTBOUND' ? 'out' : ''), style: `left:${left}%;width:${width}%` });
    wrap.append(h('div', { class: 'span' }, label, h('div', { class: 'track' }, bar)));
  }
  panel.append(wrap);
}

/* ---------- render scheduling ---------- */
// while a node is being dragged only the picture is redrawn, on the next frame, so it follows the pointer
let frame = 0;
function redrawGraphSoon() {
  if (frame) return;
  frame = requestAnimationFrame(() => { frame = 0; renderGraph(); });
}
function scheduleRender() {
  if (state.dirty) return;
  state.dirty = true;
  setTimeout(() => { state.dirty = false; renderGraph(); renderPanel(); }, 200);
}

/* ---------- live feed ---------- */
function setLive(on, text) {
  $('live').classList.toggle('on', on);
  $('liveText').textContent = text;
}

async function connect() {
  if (!state.key) return;
  // the long-lived key stays in a header; the socket URL carries a one-time ticket instead
  let ticket;
  try {
    const res = await fetch(BASE + '/api/live-ticket', { method: 'POST', headers: { 'X-Serviceflow-Read-Key': state.key } });
    if (res.status === 401) return askKey();
    const body = await res.json();
    if (body.poll) return poll();          // embedded mode has no WebSocket: ask for new events every few seconds
    ticket = body.ticket;
  } catch { setLive(false, 'collector unreachable'); return setTimeout(connect, 5000); }
  const url = (location.protocol === 'https:' ? 'wss://' : 'ws://') + location.host + BASE + '/ws/live?ticket=' + encodeURIComponent(ticket);
  const socket = new WebSocket(url);
  state.socket = socket;
  let opened = false;
  socket.onopen = () => { opened = true; state.retry = 0; setLive(true, 'live'); };
  socket.onmessage = (m) => { try { addEvents(JSON.parse(m.data).events || [], true); } catch { /* ignore a malformed frame */ } };
  socket.onclose = () => {
    setLive(false, opened ? 'reconnecting' : 'offline');
    if (state.socket !== socket) return;
    const wait = Math.min(15000, 1000 * 2 ** state.retry++);
    setTimeout(async () => {
      try { await loadEvents(); connect(); } catch (e) { if (e.unauthorized) askKey(); else connect(); }
    }, wait);
  };
}

async function poll() {
  setLive(true, 'live (every 3 s)');
  const tick = async () => {
    try {
      const fresh = (await api('/api/events?limit=200')).filter((e) => !state.events.has(e.eventId));
      if (fresh.length) addEvents(fresh, true);
      setLive(true, 'live (every 3 s)');
    } catch (e) {
      if (e.unauthorized) return askKey();
      setLive(false, 'offline');
    }
    state.pollTimer = setTimeout(tick, 3000);
  };
  clearTimeout(state.pollTimer);
  state.pollTimer = setTimeout(tick, 3000);
}

/* ---------- key gate ---------- */
function askKey(message) {
  state.socket = null;
  $('gateMsg').textContent = message || "The saved read key was not accepted. Enter the collector's read key.";
  $('gate').hidden = false;
  $('keyInput').focus();
}

$('gateForm').addEventListener('submit', (ev) => {
  ev.preventDefault();
  state.key = $('keyInput').value.trim();
  localStorage.setItem(KEY_STORE, state.key);
  $('gate').hidden = true;
  // http://host/#key=...&select=orders  saves the key, opens a service, then tidies the address bar
const hash = new URLSearchParams(location.hash.slice(1));
if (hash.get('key')) { state.key = hash.get('key'); localStorage.setItem(KEY_STORE, state.key); }
if (hash.get('select')) { state.selected = hash.get('select'); if (hash.get('tab') === 'out') state.tab = 'out'; }
if (location.hash) history.replaceState(null, '', location.pathname);

start().then(() => { if (hash.get('trace')) openTrace(hash.get('trace')); });
});
$('resetLayout').addEventListener('click', () => { state.pos.clear(); savePositions(); scheduleRender(); });
$('forgetKey').addEventListener('click', () => { localStorage.removeItem(KEY_STORE); state.key = ''; if (state.socket) state.socket.close(); askKey('Enter the collector\'s read key.'); });

async function start() {
  if (!state.key) return askKey('Enter the collector\'s read key to see traffic.');
  try { await loadEvents(); connect(); } catch (e) { e.unauthorized ? askKey() : setLive(false, 'collector unreachable'); }
}

// http://host/#key=...&select=orders  saves the key, opens a service, then tidies the address bar
const hash = new URLSearchParams(location.hash.slice(1));
if (hash.get('key')) { state.key = hash.get('key'); localStorage.setItem(KEY_STORE, state.key); }
if (hash.get('select')) { state.selected = hash.get('select'); if (hash.get('tab') === 'out') state.tab = 'out'; }
if (location.hash) history.replaceState(null, '', location.pathname);

start().then(() => { if (hash.get('trace')) openTrace(hash.get('trace')); });
