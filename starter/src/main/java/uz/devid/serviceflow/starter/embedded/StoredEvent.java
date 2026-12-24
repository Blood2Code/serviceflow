package uz.devid.serviceflow.starter.embedded;

import com.fasterxml.jackson.databind.ObjectMapper;
import uz.devid.serviceflow.starter.FlowEvent;

/**
 * An event as the UI reads it. Same shape the standalone collector serves: headers are JSON text, not objects.
 * Free text is cut to the column sizes so every database accepts it.
 */
public record StoredEvent(
        String eventId,
        String traceId,
        String spanId,
        String parentSpanId,
        String service,
        String direction,
        String peer,
        String method,
        String path,
        String query,
        Integer status,
        long startedAtMs,
        long durationMs,
        String requestHeaders,
        String responseHeaders,
        String requestBody,
        String responseBody,
        String error) {

    static final int MAX_TEXT = 65_536;

    static StoredEvent from(FlowEvent e, ObjectMapper mapper, int maxPath, int maxError) {
        return new StoredEvent(
                cut(e.eventId(), 64), cut(e.traceId(), 64), cut(e.spanId(), 64), cut(e.parentSpanId(), 64),
                cut(e.service(), 255), e.direction() == null ? null : e.direction().name(), cut(e.peer(), 255),
                cut(e.method(), 16), cut(e.path(), maxPath), cut(e.query(), maxPath), e.status(),
                e.startedAtMs(), e.durationMs(),
                cut(json(mapper, e.requestHeaders()), MAX_TEXT), cut(json(mapper, e.responseHeaders()), MAX_TEXT),
                cut(e.requestBody(), MAX_TEXT), cut(e.responseBody(), MAX_TEXT), cut(e.error(), maxError));
    }

    /** NUL characters are removed (PostgreSQL rejects them) and the value is cut to {@code max} characters. */
    static String cut(String value, int max) {
        if (value == null) return null;
        String clean = value.indexOf('\u0000') >= 0 ? value.replace("\u0000", "") : value;
        return clean.length() <= max ? clean : clean.substring(0, max);
    }

    private static String json(ObjectMapper mapper, Object value) {
        try {
            return value == null ? null : mapper.writeValueAsString(value);
        } catch (Exception ex) {
            return null;
        }
    }
}
