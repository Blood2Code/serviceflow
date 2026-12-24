package uz.devid.serviceflow.starter.embedded;

import java.util.List;
import uz.devid.serviceflow.starter.FlowEvent;

/** Where the embedded mode keeps what it recorded. Implementations must be safe to call from several threads. */
public interface EventStore extends AutoCloseable {

    void save(List<FlowEvent> events);

    /** Newest first, at most {@code limit}; only one service when {@code service} is given. */
    List<StoredEvent> recent(int limit, String service);

    /** Every event of one trace, oldest first. */
    List<StoredEvent> trace(String traceId);

    /** Forget everything that started before the given time. */
    void purgeBefore(long startedAtMs);

    /** One line for the log: what is used. */
    String describe();

    @Override
    default void close() {}
}
