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
        List<FlowEventRecord> records = new ArrayList<>();
        for (JsonNode e : batch.path("events")) {
            records.add(FlowEventRecord.builder()
                    .eventId(text(e, "eventId"))
                    .traceId(text(e, "traceId"))
                    .spanId(text(e, "spanId"))
                    .parentSpanId(text(e, "parentSpanId"))
                    .service(text(e, "service"))
                    .direction(text(e, "direction"))
                    .peer(text(e, "peer"))
                    .method(text(e, "method"))
                    .path(cut(text(e, "path"), 2048))
                    .query(cut(text(e, "query"), 2048))
                    .status(e.hasNonNull("status") ? e.get("status").asInt() : null)
                    .startedAtMs(e.path("startedAtMs").asLong())
                    .durationMs(e.path("durationMs").asLong())
                    .requestHeaders(json(e.get("requestHeaders")))
                    .responseHeaders(json(e.get("responseHeaders")))
                    .requestBody(text(e, "requestBody"))
                    .responseBody(text(e, "responseBody"))
                    .error(cut(text(e, "error"), 1024))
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

    private static String text(JsonNode node, String field) {
        JsonNode value = node.get(field);
        return value == null || value.isNull() ? null : value.asText();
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
