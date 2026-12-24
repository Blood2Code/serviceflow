package uz.devid.serviceflow.starter.embedded;

import java.time.Duration;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Deletes events older than the retention period: at start and then every ten minutes. */
public class Retention implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(Retention.class);
    private final ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "serviceflow-retention");
        t.setDaemon(true);
        return t;
    });

    public Retention(EventStore store, Duration keep) {
        executor.scheduleWithFixedDelay(() -> {
            try {
                store.purgeBefore(System.currentTimeMillis() - keep.toMillis());
            } catch (RuntimeException e) {
                log.warn("serviceflow: could not delete old events: {}", Safe.describe(e));
            }
        }, 5, 600, TimeUnit.SECONDS);
    }

    @Override
    public void close() {
        executor.shutdownNow();
    }
}
