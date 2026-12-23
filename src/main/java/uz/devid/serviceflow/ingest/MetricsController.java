package uz.devid.serviceflow.ingest;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * Prometheus scrape endpoint. It needs the read key, as a bearer token (what Prometheus'
 * {@code authorization} setting sends) or as X-Serviceflow-Read-Key.
 */
@RestController
@RequiredArgsConstructor
public class MetricsController {

    private final FlowMetrics metrics;

    @Value("${serviceflow.read-key:}")
    private String readKey;

    @GetMapping(value = "/metrics", produces = "text/plain; version=0.0.4; charset=utf-8")
    public String scrape(
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @RequestHeader(value = "X-Serviceflow-Read-Key", required = false) String key) {
        String given = key != null ? key
                : authorization != null && authorization.startsWith("Bearer ") ? authorization.substring(7) : null;
        if (readKey.isBlank() || given == null || !MessageDigest.isEqual(
                readKey.getBytes(StandardCharsets.UTF_8), given.getBytes(StandardCharsets.UTF_8))) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        }
        return metrics.scrape();
    }
}
