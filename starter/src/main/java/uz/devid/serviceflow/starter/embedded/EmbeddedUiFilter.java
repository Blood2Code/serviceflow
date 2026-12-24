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
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Serves the map and its small JSON API under {@code <app>/serviceflow/}. It runs before Spring Security, so the
 * application's own login does not get in the way, and for the same reason it does its own check: every API call
 * needs the read key, compared in constant time, and wrong keys get 429 after too many tries, and the right key is never blocked.
 */
public class EmbeddedUiFilter extends OncePerRequestFilter {

    private static final Map<String, String> TYPES = Map.of(
            "index.html", "text/html;charset=UTF-8", "app.js", "text/javascript;charset=UTF-8", "style.css", "text/css;charset=UTF-8");
    private static final int MAX_FAILURES_PER_MINUTE = 30;

    private final String base;
    private final byte[] readKey;
    private final EventStore store;
    private final ObjectMapper mapper = new ObjectMapper();
    private final AtomicInteger failures = new AtomicInteger();
    private volatile long failureWindowStart = System.currentTimeMillis();

    public EmbeddedUiFilter(String base, String readKey, EventStore store) {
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
        // the right key is always accepted, so wrong guesses from someone else can never lock the real user out
        String given = req.getHeader("X-Serviceflow-Read-Key");
        if (given != null && MessageDigest.isEqual(readKey, given.getBytes(StandardCharsets.UTF_8))) return true;
        long now = System.currentTimeMillis();
        if (now - failureWindowStart > 60_000) {
            failureWindowStart = now;
            failures.set(0);
        }
        // past the limit a wrong key is told to slow down instead of being told "wrong"; the key is long enough that guessing is hopeless
        res.sendError(failures.incrementAndGet() > MAX_FAILURES_PER_MINUTE ? 429 : HttpServletResponse.SC_UNAUTHORIZED);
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
