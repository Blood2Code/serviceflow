package uz.devid.serviceflow.starter;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Hands events to the collector without ever making the application wait for it.
 *
 * <p>{@link #offer} only puts the event in a bounded queue. One background thread drains the
 * queue into batches and POSTs them. If the collector is slow, down, or the queue is full, events
 * are dropped and counted: losing a trace is acceptable, slowing the caller's request is not.
 */
public class FlowSender implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(FlowSender.class);

    private final ServiceflowProperties props;
    private final String service;
    private final BlockingQueue<FlowEvent> queue;
    private final HttpClient client;
    private final ObjectMapper mapper = new ObjectMapper();
    /** Embedded mode: batches go here instead of to a collector. */
    private final Consumer<List<FlowEvent>> localSink;
    private final Thread worker;
    private final AtomicLong dropped = new AtomicLong();
    private final AtomicLong sent = new AtomicLong();
    private volatile boolean running = true;
    private volatile long lastWarnAt;

    public FlowSender(ServiceflowProperties props, String service) {
        this(props, service, null);
    }

    public FlowSender(ServiceflowProperties props, String service, Consumer<List<FlowEvent>> localSink) {
        this.localSink = localSink;
        this.props = props;
        this.service = service;
        this.queue = new ArrayBlockingQueue<>(props.getQueueCapacity());
        this.client = HttpClient.newBuilder().connectTimeout(props.getSendTimeout()).build();
        this.worker = new Thread(this::drainLoop, "serviceflow-sender");
        this.worker.setDaemon(true);
        this.worker.start();
    }

    public void offer(FlowEvent event) {
        if (!queue.offer(event)) dropped.incrementAndGet();
    }

    public long dropped() { return dropped.get(); }

    public long sent() { return sent.get(); }

    private void drainLoop() {
        while (running || !queue.isEmpty()) {
            try {
                FlowEvent first = queue.poll(props.getFlushInterval().toMillis(), TimeUnit.MILLISECONDS);
                if (first == null) continue;
                List<FlowEvent> batch = new ArrayList<>();
                batch.add(first);
                queue.drainTo(batch, props.getBatchSize() - 1);
                post(batch);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            } catch (RuntimeException e) {
                warn("unexpected error while sending events: " + e);
            }
        }
    }

    private void post(List<FlowEvent> batch) {
        if (localSink != null) {
            try {
                localSink.accept(batch);
                sent.addAndGet(batch.size());
            } catch (RuntimeException e) {
                dropped.addAndGet(batch.size());
                warn("could not store " + batch.size() + " events (" + uz.devid.serviceflow.starter.embedded.Safe.describe(e) + ")");
            }
            return;
        }
        try {
            String json = mapper.writeValueAsString(Map.of("service", service, "events", batch));
            HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(props.getCollectorUrl()))
                    .timeout(props.getSendTimeout())
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(json));
            if (props.getApiKey() != null && !props.getApiKey().isBlank()) {
                request.header("X-Serviceflow-Key", props.getApiKey());
            }
            HttpResponse<Void> response = client.send(request.build(), HttpResponse.BodyHandlers.discarding());
            if (response.statusCode() / 100 == 2) {
                sent.addAndGet(batch.size());
            } else {
                dropped.addAndGet(batch.size());
                warn("collector answered " + response.statusCode() + ", dropped " + batch.size() + " events");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            dropped.addAndGet(batch.size());
            warn("collector unreachable (" + e.getClass().getSimpleName() + "), dropped " + batch.size() + " events");
        }
    }

    /** At most one warning every 30 seconds, so a dead collector does not flood the log. */
    private void warn(String message) {
        long now = System.currentTimeMillis();
        if (now - lastWarnAt > 30_000) {
            lastWarnAt = now;
            log.warn("serviceflow: {}", message);
        }
    }

    @Override
    public void close() {
        running = false;
        try {
            worker.join(props.getSendTimeout().toMillis() + 500);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
