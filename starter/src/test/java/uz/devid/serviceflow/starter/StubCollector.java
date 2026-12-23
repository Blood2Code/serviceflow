package uz.devid.serviceflow.starter;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** A minimal collector that just remembers what it was sent. */
final class StubCollector implements AutoCloseable {

    private final HttpServer server;
    private final ObjectMapper mapper = new ObjectMapper();
    private final List<JsonNode> events = new CopyOnWriteArrayList<>();
    private final List<String> keys = new CopyOnWriteArrayList<>();

    StubCollector() throws IOException {
        server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        server.createContext("/api/ingest", exchange -> {
            JsonNode batch = mapper.readTree(exchange.getRequestBody());
            keys.add(String.valueOf(exchange.getRequestHeaders().getFirst("X-Serviceflow-Key")));
            batch.get("events").forEach(events::add);
            exchange.sendResponseHeaders(202, -1);
            exchange.close();
        });
        server.start();
    }

    String url() { return "http://localhost:" + server.getAddress().getPort() + "/api/ingest"; }

    List<JsonNode> events() { return new ArrayList<>(events); }

    List<String> keys() { return keys; }

    /** Waits until at least {@code count} events have arrived. */
    List<JsonNode> await(int count) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 5_000;
        while (events.size() < count && System.currentTimeMillis() < deadline) Thread.sleep(50);
        return events();
    }

    @Override
    public void close() { server.stop(0); }
}
