package uz.devid.serviceflow.starter.embedded;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Serves the map and its small JSON API under {@code <app>/serviceflow/}. It runs before Spring Security, so the
 * application's own login does not get in the way, and for the same reason it does its own check: every API call
 * needs the read key, compared in constant time, and wrong keys are limited per client address.
 */
public class EmbeddedUiFilter extends OncePerRequestFilter {

    private static final Map<String, String> TYPES = Map.of(
            "index.html", "text/html;charset=UTF-8", "app.js", "text/javascript;charset=UTF-8", "style.css", "text/css;charset=UTF-8");
    /** Wrong keys one address may try per window; after that it gets 429 without its key being looked at. */
    static final int MAX_FAILURES = 10;
    /** Addresses remembered at once; beyond this new ones are simply not tracked, so memory stays bounded. */
    private static final int MAX_TRACKED = 10_000;

    private final String base;
    private final byte[] readKey;
    private final EventStore store;
    private final ObjectMapper mapper = new ObjectMapper();
    private final Map<String, Failures> failures = new ConcurrentHashMap<>();
    private final long windowMs;

    private static final class Failures {
        final AtomicInteger count = new AtomicInteger();
        final long since = System.currentTimeMillis();
    }

    public EmbeddedUiFilter(String base, String readKey, EventStore store) {
        this(base, readKey, store, Duration.ofMinutes(1));
    }

    EmbeddedUiFilter(String base, String readKey, EventStore store, Duration window) {
        this.windowMs = window.toMillis();
        this.base = base;
        this.readKey = readKey.getBytes(StandardCharsets.UTF_8);
        this.store = store;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws ServletException, IOException {
        String path = req.getRequestURI().substring(req.getContextPath().length());
        if (!path.equals(base) && !path.startsWith(base + "/")) {
            chain.doFilter(req, res);
            return;
        }
        res.setHeader("Cache-Control", "no-store");
        res.setHeader("X-Content-Type-Options", "nosniff");
        res.setHeader("Referrer-Policy", "no-referrer");
        res.setHeader("X-Frame-Options", "DENY");
        String rest = path.substring(base.length());
        if (rest.isEmpty()) {
            res.sendRedirect(req.getContextPath() + base + "/");
            return;
        }
        boolean get = "GET".equals(req.getMethod());
        if (rest.equals("/api/live-ticket") && "POST".equals(req.getMethod())) {
            if (authorized(req, res)) json(res, Map.of("poll", true));
        } else if (rest.equals("/api/events") && get) {
            if (authorized(req, res)) events(req, res);
        } else if (rest.startsWith("/api/traces/") && get) {
            if (authorized(req, res)) json(res, store.trace(rest.substring("/api/traces/".length())));
        } else if (get && (rest.equals("/") || TYPES.containsKey(rest.substring(1)))) {
            asset(res, rest.equals("/") ? "index.html" : rest.substring(1));
        } else {
            res.sendError(HttpServletResponse.SC_NOT_FOUND);
        }
    }

    private void events(HttpServletRequest req, HttpServletResponse res) throws IOException {
        int limit = 100;
        try {
            limit = Integer.parseInt(req.getParameter("limit"));
        } catch (NumberFormatException ignored) {
            // keep the default
        }
        json(res, store.recent(Math.min(Math.max(limit, 1), 1000), req.getParameter("service")));
    }

    private boolean authorized(HttpServletRequest req, HttpServletResponse res) throws IOException {
        // Limits are per client address, taken from the connection (Tomcat applies the application's own trusted-proxy
        // settings to it; a forwarding header is never read here). So one address that keeps guessing is shut out,
        // and everyone else is not. Behind a proxy that is not configured as trusted, all clients share its address.
        String client = req.getRemoteAddr();
        long now = System.currentTimeMillis();
        Failures f = failures.get(client);
        if (f != null && now - f.since > windowMs) {
            failures.remove(client, f);
            f = null;
        }
        if (f != null && f.count.get() >= MAX_FAILURES) {
            res.sendError(429);
            return false;
        }
        String given = req.getHeader("X-Serviceflow-Read-Key");
        if (given != null && MessageDigest.isEqual(readKey, given.getBytes(StandardCharsets.UTF_8))) return true;
        if (f == null) {
            if (failures.size() >= MAX_TRACKED) failures.values().removeIf(old -> now - old.since > windowMs);
            if (failures.size() < MAX_TRACKED) f = failures.computeIfAbsent(client, k -> new Failures());
        }
        if (f != null) f.count.incrementAndGet();
        res.sendError(HttpServletResponse.SC_UNAUTHORIZED);
        return false;
    }

    private void asset(HttpServletResponse res, String name) throws IOException {
        try (InputStream in = EmbeddedUiFilter.class.getResourceAsStream("/serviceflow-ui/" + name)) {
            if (in == null) {
                res.sendError(HttpServletResponse.SC_NOT_FOUND);
                return;
            }
            res.setContentType(TYPES.get(name));
            // the page loads only its own script and style, and talks only to this server
            res.setHeader("Content-Security-Policy",
                    "default-src 'none'; script-src 'self'; style-src 'self' 'unsafe-inline'; img-src 'self' data:; connect-src 'self'; base-uri 'none'; form-action 'none'; frame-ancestors 'none'");
            in.transferTo(res.getOutputStream());
        }
    }

    private void json(HttpServletResponse res, Object body) throws IOException {
        res.setContentType("application/json;charset=UTF-8");
        mapper.writeValue(res.getOutputStream(), body instanceof List<?> l ? l : body);
    }
}
