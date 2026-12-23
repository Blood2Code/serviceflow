package uz.devid.serviceflow.ingest;

import java.io.IOException;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import org.springframework.web.socket.server.HandshakeInterceptor;
import org.springframework.web.util.UriComponentsBuilder;

/**
 * Pushes every accepted batch to the open browser tabs. A tab that cannot keep up is dropped by
 * the session decorator rather than slowing ingestion; it reconnects and reloads from the API.
 */
@Component
public class LiveFeed extends TextWebSocketHandler implements HandshakeInterceptor {

    private static final Logger log = LoggerFactory.getLogger(LiveFeed.class);

    private final Map<String, WebSocketSession> sessions = new ConcurrentHashMap<>();

    private static final long TICKET_TTL_MS = 30_000;
    private static final java.security.SecureRandom RANDOM = new java.security.SecureRandom();

    /** One-time tickets for opening a socket; the long-lived read key never appears in a URL. */
    private final Map<String, Long> tickets = new ConcurrentHashMap<>();

    /** Called after the caller proved it holds the read key. */
    public String issueTicket() {
        long now = System.currentTimeMillis();
        tickets.values().removeIf(expiry -> expiry < now);
        byte[] raw = new byte[32];
        RANDOM.nextBytes(raw);
        String ticket = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
        tickets.put(ticket, now + TICKET_TTL_MS);
        return ticket;
    }

    /** Browsers cannot set headers on a WebSocket, so it presents a ticket as ?ticket=, valid once. */
    @Override
    public boolean beforeHandshake(ServerHttpRequest request, ServerHttpResponse response,
            WebSocketHandler handler, Map<String, Object> attributes) {
        String ticket = UriComponentsBuilder.fromUri(request.getURI()).build().getQueryParams().getFirst("ticket");
        Long expiry = ticket == null ? null : tickets.remove(ticket);
        boolean ok = expiry != null && expiry >= System.currentTimeMillis();
        if (!ok) response.setStatusCode(org.springframework.http.HttpStatus.UNAUTHORIZED);
        return ok;
    }

    @Override
    public void afterHandshake(ServerHttpRequest request, ServerHttpResponse response,
            WebSocketHandler handler, Exception exception) {}

    @Override
    public void afterConnectionEstablished(WebSocketSession session) {
        sessions.put(session.getId(), new ConcurrentWebSocketSessionDecorator(session, 2_000, 512 * 1024));
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        sessions.remove(session.getId());
    }

    public int listeners() {
        return sessions.size();
    }

    public void broadcast(String json) {
        if (sessions.isEmpty()) return;
        TextMessage message = new TextMessage(json);
        sessions.forEach((id, session) -> {
            try {
                session.sendMessage(message);
            } catch (IOException | RuntimeException e) {
                sessions.remove(id);
                try {
                    session.close(CloseStatus.SESSION_NOT_RELIABLE);
                } catch (IOException ignored) {
                    // already gone
                }
                log.debug("dropped a live listener: {}", e.toString());
            }
        });
    }
}
