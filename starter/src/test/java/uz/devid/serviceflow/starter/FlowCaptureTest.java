package uz.devid.serviceflow.starter;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest(
        classes = TestApp.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "serviceflow.service-name=orders",
            "serviceflow.api-key=k-123",
            "serviceflow.flush-interval=100ms"
        })
class FlowCaptureTest {

    private static final StubCollector COLLECTOR = collector();

    private static StubCollector collector() {
        try {
            return new StubCollector();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @DynamicPropertySource
    static void collectorUrl(DynamicPropertyRegistry registry) {
        registry.add("serviceflow.collector-url", COLLECTOR::url);
    }

    @AfterAll
    static void stop() { COLLECTOR.close(); }

    @Autowired
    TestRestTemplate rest;

    @Test
    void oneRequestBecomesALinkedTrace() throws Exception {
        rest.getForObject("/call", String.class);

        List<JsonNode> events = COLLECTOR.await(3);
        JsonNode inboundCall = find(events, "INBOUND", "/call");
        String trace = inboundCall.get("traceId").asText();
        List<JsonNode> sameTrace = events.stream().filter(e -> e.get("traceId").asText().equals(trace)).toList();

        // one trace, three exchanges made by the application
        JsonNode outbound = find(sameTrace, "OUTBOUND", "/echo");
        JsonNode inboundEcho = find(sameTrace, "INBOUND", "/echo");

        // the outbound span is the parent of the callee's inbound span: that is the edge
        assertThat(inboundEcho.get("parentSpanId").asText()).isEqualTo(outbound.get("spanId").asText());
        assertThat(outbound.get("parentSpanId").asText()).isEqualTo(inboundCall.get("spanId").asText());

        // names and peers
        assertThat(outbound.get("service").asText()).isEqualTo("orders");
        assertThat(inboundEcho.get("peer").asText()).isEqualTo("orders");
        assertThat(outbound.get("status").asInt()).isEqualTo(200);
        assertThat(outbound.get("durationMs").asLong()).isGreaterThanOrEqualTo(0);
    }

    @Test
    void secretsNeverLeaveTheProcess() throws Exception {
        rest.getForObject("/call", String.class);
        List<JsonNode> events = COLLECTOR.await(3);

        String everything = events.toString();
        assertThat(everything).doesNotContain("hunter2").doesNotContain("super-secret");

        JsonNode outbound = find(events, "OUTBOUND", "/echo");
        assertThat(outbound.get("requestBody").asText()).contains("bob").contains("***");
        assertThat(outbound.get("responseBody").asText()).contains("received").doesNotContain("hunter2");
    }

    @Test
    void authorizationHeaderIsMasked() throws Exception {
        String marker = "m-" + System.nanoTime();
        HttpHeaders headers = new HttpHeaders();
        headers.set("Authorization", "Bearer super-secret");
        headers.set("X-Marker", marker);
        rest.exchange("/call", org.springframework.http.HttpMethod.GET, new HttpEntity<>(headers), String.class);

        long deadline = System.currentTimeMillis() + 5_000;
        JsonNode inbound = null;
        while (inbound == null && System.currentTimeMillis() < deadline) {
            inbound = COLLECTOR.events().stream()
                    .filter(e -> e.get("direction").asText().equals("INBOUND") && e.get("path").asText().equals("/call"))
                    .filter(e -> marker.equals(e.get("requestHeaders").path("x-marker").asText()))
                    .findFirst().orElse(null);
            if (inbound == null) Thread.sleep(50);
        }
        assertThat(inbound).as("the marked request was recorded").isNotNull();
        assertThat(inbound.get("requestHeaders").get("authorization").asText()).isEqualTo("***");
        assertThat(COLLECTOR.events().toString()).doesNotContain("super-secret");
    }

    @Test
    void excludedPathsAreNotRecordedAndTheKeyIsSent() throws Exception {
        rest.getForObject("/actuator/ping", String.class);
        rest.getForObject("/call", String.class); // a recorded request to wait on
        List<JsonNode> events = COLLECTOR.await(3);

        assertThat(events).noneMatch(e -> e.get("path").asText().startsWith("/actuator"));
        assertThat(COLLECTOR.keys()).allMatch("k-123"::equals);
    }

    @Test
    void anUnhandledExceptionIsRecordedAsA500WithoutItsMessage() throws Exception {
        var response = rest.getForEntity("/boom", String.class);
        assertThat(response.getStatusCode().value()).isEqualTo(500);

        JsonNode inbound = find(COLLECTOR.await(1), "INBOUND", "/boom");
        assertThat(inbound.get("status").asInt()).isEqualTo(500);
        // the class is kept, the message (which can carry secrets) is not unless the operator opts in
        assertThat(inbound.get("error").asText()).isEqualTo("IllegalStateException");
    }

    @Test
    void aHugeResponseIsStillDeliveredInFullButNotRecorded() throws Exception {
        String length = rest.getForObject("/callbig", String.class);
        assertThat(length).isEqualTo(String.valueOf("{\"data\":\"".length() + 2_000_000 + "\"}".length()));

        long deadline = System.currentTimeMillis() + 5_000;
        JsonNode outbound = null;
        while (outbound == null && System.currentTimeMillis() < deadline) {
            outbound = COLLECTOR.events().stream()
                    .filter(e -> e.get("direction").asText().equals("OUTBOUND") && e.get("path").asText().equals("/big"))
                    .findFirst().orElse(null);
            if (outbound == null) Thread.sleep(50);
        }
        assertThat(outbound).isNotNull();
        assertThat(outbound.get("responseBody").asText()).contains("omitted").hasSizeLessThan(200);
    }

    private static JsonNode find(List<JsonNode> events, String direction, String path) {
        return events.stream()
                .filter(e -> e.get("direction").asText().equals(direction) && e.get("path").asText().equals(path))
                .findFirst()
                .orElseThrow(() -> new AssertionError("no " + direction + " " + path + " in " + events));
    }
}
