package uz.devid.serviceflow.ingest;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Timer;
import io.micrometer.prometheusmetrics.PrometheusConfig;
import io.micrometer.prometheusmetrics.PrometheusMeterRegistry;
import java.time.Duration;
import org.springframework.stereotype.Component;

/**
 * Turns the events the collector receives into Prometheus metrics, so Grafana can chart traffic
 * without reading the event table.
 *
 * <ul>
 *   <li>{@code serviceflow_server_requests_seconds}: what each service served, by method and status class.</li>
 *   <li>{@code serviceflow_edge_requests_seconds}: calls between two instrumented services, source to target.
 *       Taken from the callee's inbound event, which names its caller, so no joining is needed.</li>
 *   <li>{@code serviceflow_client_requests_seconds}: what each service called, by destination host.</li>
 * </ul>
 *
 * Paths are deliberately not labels: /orders/42 and /orders/43 would each become a new series.
 */
@Component
public class FlowMetrics {

    private static final Duration[] BUCKETS = {
        Duration.ofMillis(5), Duration.ofMillis(10), Duration.ofMillis(25), Duration.ofMillis(50),
        Duration.ofMillis(100), Duration.ofMillis(250), Duration.ofMillis(500),
        Duration.ofSeconds(1), Duration.ofSeconds(2), Duration.ofSeconds(5)
    };

    /** Most distinct values kept per label; anything beyond is counted as "other" so a forged name cannot create series without end. */
    private static final int MAX_VALUES = 200;
    private static final java.util.regex.Pattern NAME = java.util.regex.Pattern.compile("[A-Za-z0-9._:-]{1,64}");
    private static final java.util.Set<String> METHODS = java.util.Set.of("GET", "POST", "PUT", "PATCH", "DELETE", "HEAD", "OPTIONS", "TRACE");

    /** Services that have reported events themselves. Only these may appear as the source of an edge. */
    private final java.util.Set<String> reportingServices = java.util.concurrent.ConcurrentHashMap.newKeySet();
    /** Hosts our services call. Kept apart so a flood of one kind of name cannot use up the other's allowance. */
    private final java.util.Set<String> outboundHosts = java.util.concurrent.ConcurrentHashMap.newKeySet();

    private final PrometheusMeterRegistry registry = new PrometheusMeterRegistry(PrometheusConfig.DEFAULT);
    private final Counter ingested = Counter.builder("serviceflow.ingested.events")
            .description("Events accepted by the collector").register(registry);

    public void record(String service, String direction, String peer, String method, Integer status, long durationMs) {
        if (service == null || direction == null) return;
        ingested.increment();
        service = bounded(service, reportingServices);
        String statusClass = statusClass(status);
        String verb = method != null && METHODS.contains(method.toUpperCase(java.util.Locale.ROOT)) ? method.toUpperCase(java.util.Locale.ROOT) : "OTHER";
        Duration took = Duration.ofMillis(Math.max(durationMs, 0));
        if (direction.equals("INBOUND")) {
            timer("serviceflow.server.requests", "service", service, "method", verb, "status", statusClass).record(took);
            if (peer != null && !peer.isBlank()) {
                // the caller's name comes from a request header anyone can forge, so only a service that has
                // itself reported to us counts as a source; everything else is lumped together
                String source = reportingServices.contains(peer) ? peer : "other";
                timer("serviceflow.edge.requests", "source", source, "target", service, "status", statusClass).record(took);
            }
        } else if (direction.equals("OUTBOUND")) {
            timer("serviceflow.client.requests", "service", service, "peer", peer == null ? "unknown" : bounded(peer, outboundHosts),
                    "method", verb, "status", statusClass).record(took);
        }
    }

    public String scrape() {
        return registry.scrape();
    }

    private Timer timer(String name, String... tags) {
        return Timer.builder(name)
                .tags(tags)
                .serviceLevelObjectives(BUCKETS)
                .register(registry);
    }

    /** A label value must look like a name and the number of distinct values is capped. */
    private static String bounded(String value, java.util.Set<String> seen) {
        if (!NAME.matcher(value).matches()) return "other";
        if (seen.contains(value)) return value;
        if (seen.size() >= MAX_VALUES) return "other";
        seen.add(value);
        return value;
    }

    static String statusClass(Integer status) {
        return status == null || status < 100 || status > 599 ? "error" : (status / 100) + "xx";
    }
}
