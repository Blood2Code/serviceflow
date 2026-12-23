package uz.devid.serviceflow.starter;

import java.util.Map;

/**
 * One HTTP exchange, seen from one side.
 *
 * <p>A call from service A to service B produces two events that share a {@code traceId}:
 * an OUTBOUND one from A and an INBOUND one from B. The OUTBOUND event's {@code spanId} is
 * the INBOUND event's {@code parentSpanId}, which is how the collector joins them into one edge.
 */
public record FlowEvent(
        String eventId,
        String traceId,
        String spanId,
        String parentSpanId,
        String service,
        Direction direction,
        /** Outbound: the host called. Inbound: the calling service, when it announced itself. */
        String peer,
        String method,
        String path,
        String query,
        Integer status,
        long startedAtMs,
        long durationMs,
        Map<String, String> requestHeaders,
        Map<String, String> responseHeaders,
        String requestBody,
        String responseBody,
        String error) {

    public enum Direction { INBOUND, OUTBOUND }
}
