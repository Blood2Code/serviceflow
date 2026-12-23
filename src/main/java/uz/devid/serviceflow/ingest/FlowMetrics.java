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

    private final PrometheusMeterRegistry registry = new PrometheusMeterRegistry(PrometheusConfig.DEFAULT);
    private final Counter ingested = Counter.builder("serviceflow.ingested.events")
            .description("Events accepted by the collector").register(registry);

    public void record(String service, String direction, String peer, String method, Integer status, long durationMs) {
        if (service == null || direction == null) return;
        ingested.increment();
        String statusClass = statusClass(status);
        String verb = method == null ? "UNKNOWN" : method;
        Duration took = Duration.ofMillis(Math.max(durationMs, 0));
        if (direction.equals("INBOUND")) {
            timer("serviceflow.server.requests", "service", service, "method", verb, "status", statusClass).record(took);
            if (peer != null && !peer.isBlank()) {
                timer("serviceflow.edge.requests", "source", peer, "target", service, "status", statusClass).record(took);
            }
        } else if (direction.equals("OUTBOUND")) {
            timer("serviceflow.client.requests", "service", service, "peer", peer == null ? "unknown" : peer,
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

    static String statusClass(Integer status) {
        return status == null || status < 100 || status > 599 ? "error" : (status / 100) + "xx";
    }
}
