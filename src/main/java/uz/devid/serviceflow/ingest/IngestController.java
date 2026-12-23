package uz.devid.serviceflow.ingest;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** Receives batches from the starter and serves them back to the UI. */
@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
public class IngestController {

    /** Events per batch and characters per free-text field; the starter sends 100 and cuts bodies far below this. */
    private static final int MAX_BATCH = 1000;
    private static final int MAX_TEXT = 65_536;

    private final FlowEventRepository repository;
    private final ObjectMapper mapper;
    private final FlowMetrics metrics;
    private final LiveFeed liveFeed;

    /** Batches must carry this as X-Serviceflow-Key. Shared with every instrumented service. */
    @Value("${serviceflow.ingest-key:}")
    private String ingestKey;

    /** Read endpoints require this as X-Serviceflow-Read-Key. Kept apart from the ingest key, which is widely distributed. */
    @Value("${serviceflow.read-key:}")
    private String readKey;

    /** Local development only: accept batches without a key. */
    @Value("${serviceflow.open-ingest:false}")
    private boolean openIngest;

    @PostMapping("/ingest")
    public ResponseEntity<Void> ingest(
            @RequestHeader(value = "X-Serviceflow-Key", required = false) String key,
            @RequestBody JsonNode batch) {
        if (!openIngest && !matches(ingestKey, key)) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        JsonNode incoming = batch.path("events");
        if (incoming.size() > MAX_BATCH) return ResponseEntity.status(HttpStatus.PAYLOAD_TOO_LARGE).build();
        List<FlowEventRecord> records = new ArrayList<>();
        for (JsonNode e : incoming) {
            String direction = text(e, "direction", 16);
            String id = text(e, "eventId", 64);
            // a malformed event is skipped; it must not cost the rest of the batch
            if (id == null || id.isBlank() || !("INBOUND".equals(direction) || "OUTBOUND".equals(direction))) continue;
            records.add(FlowEventRecord.builder()
                    .eventId(id)
                    .traceId(text(e, "traceId", 64))
                    .spanId(text(e, "spanId", 64))
                    .parentSpanId(text(e, "parentSpanId", 64))
                    .service(text(e, "service", 255))
                    .direction(direction)
                    .peer(text(e, "peer", 255))
                    .method(text(e, "method", 16))
                    .path(text(e, "path", 2048))
                    .query(text(e, "query", 2048))
                    .status(e.hasNonNull("status") ? e.get("status").asInt() : null)
                    .startedAtMs(e.path("startedAtMs").asLong())
                    .durationMs(e.path("durationMs").asLong())
                    .requestHeaders(cut(json(e.get("requestHeaders")), MAX_TEXT))
                    .responseHeaders(cut(json(e.get("responseHeaders")), MAX_TEXT))
                    .requestBody(text(e, "requestBody", MAX_TEXT))
                    .responseBody(text(e, "responseBody", MAX_TEXT))
                    .error(text(e, "error", 1024))
                    .build());
        }
        repository.saveAll(records);
        for (FlowEventRecord r : records) {
            metrics.record(r.getService(), r.getDirection(), r.getPeer(), r.getMethod(), r.getStatus(), r.getDurationMs());
        }
        if (liveFeed.listeners() > 0 && !records.isEmpty()) {
            try {
                liveFeed.broadcast(mapper.writeValueAsString(java.util.Map.of("events", records)));
            } catch (Exception ignored) {
                // the live view is best effort; the events are already stored
            }
        }
        return ResponseEntity.accepted().build();
    }

    /** A single-use ticket for the live WebSocket, so the read key itself is never put in a URL. */
    @PostMapping("/live-ticket")
    public java.util.Map<String, String> liveTicket(
            @RequestHeader(value = "X-Serviceflow-Read-Key", required = false) String key) {
        requireReader(key);
        return java.util.Map.of("ticket", liveFeed.issueTicket());
    }

    @GetMapping("/events")
    public List<FlowEventRecord> recent(
            @RequestHeader(value = "X-Serviceflow-Read-Key", required = false) String key,
            @RequestParam(defaultValue = "100") int limit,
            @RequestParam(required = false) String service) {
        requireReader(key);
        PageRequest page = PageRequest.of(0, Math.min(Math.max(limit, 1), 1000));
        return service == null || service.isBlank()
                ? repository.findByOrderByStartedAtMsDesc(page)
                : repository.findByServiceOrderByStartedAtMsDesc(service, page);
    }

    @GetMapping("/traces/{traceId}")
    public List<FlowEventRecord> trace(
            @RequestHeader(value = "X-Serviceflow-Read-Key", required = false) String key,
            @PathVariable String traceId) {
        requireReader(key);
        return repository.findByTraceIdOrderByStartedAtMsAsc(traceId);
    }

    private void requireReader(String key) {
        if (!matches(readKey, key)) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
    }

    /** Constant-time comparison; an unconfigured (blank) expected key never matches. */
    private static boolean matches(String expected, String given) {
        return expected != null && !expected.isBlank() && given != null
                && MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8), given.getBytes(StandardCharsets.UTF_8));
    }

    /** A string field, with NUL characters removed (Postgres rejects them) and cut to its column size. */
    private static String text(JsonNode node, String field, int max) {
        JsonNode value = node.get(field);
        return value == null || value.isNull() ? null : cut(value.asText().replace("\u0000", ""), max);
    }

    private static String cut(String value, int max) {
        return value == null || value.length() <= max ? value : value.substring(0, max);
    }

    private String json(JsonNode node) {
        try {
            return node == null || node.isNull() ? null : mapper.writeValueAsString(node);
        } catch (Exception e) {
            return null;
        }
    }
}
