package uz.devid.serviceflow.starter.embedded;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import uz.devid.serviceflow.starter.FlowEvent;

/** Keeps the last {@code maxEvents} in memory. Gone on restart; needs no database. */
public class MemoryEventStore implements EventStore {

    private final ObjectMapper mapper = new ObjectMapper();
    private final ArrayDeque<StoredEvent> events = new ArrayDeque<>();
    private final int maxEvents;

    public MemoryEventStore(int maxEvents) {
        this.maxEvents = Math.max(100, maxEvents);
    }

    @Override
    public synchronized void save(List<FlowEvent> batch) {
        for (FlowEvent e : batch) {
            events.addLast(StoredEvent.from(e, mapper, 2048, 1024));
            if (events.size() > maxEvents) events.removeFirst();
        }
    }

    @Override
    public synchronized List<StoredEvent> recent(int limit, String service) {
        List<StoredEvent> out = new ArrayList<>();
        for (StoredEvent e : events) {
            if (service == null || service.isBlank() || service.equals(e.service())) out.add(e);
        }
        out.sort(Comparator.comparingLong(StoredEvent::startedAtMs).reversed());
        return out.size() > limit ? new ArrayList<>(out.subList(0, limit)) : out;
    }

    @Override
    public synchronized List<StoredEvent> trace(String traceId) {
        List<StoredEvent> out = new ArrayList<>();
        for (StoredEvent e : events) {
            if (traceId != null && traceId.equals(e.traceId())) out.add(e);
        }
        out.sort(Comparator.comparingLong(StoredEvent::startedAtMs));
        return out;
    }

    @Override
    public synchronized void purgeBefore(long startedAtMs) {
        events.removeIf(e -> e.startedAtMs() < startedAtMs);
    }

    @Override
    public String describe() {
        return "memory (last " + maxEvents + " events, lost on restart)";
    }
}
