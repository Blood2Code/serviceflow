package uz.devid.serviceflow.starter.embedded;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import uz.devid.serviceflow.starter.TestApp;

/** Embedded mode on the application's own (H2) DataSource: no collector anywhere. */
@SpringBootTest(
        classes = TestApp.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "serviceflow.service-name=crm",
            "serviceflow.flush-interval=100ms",
            "serviceflow.embedded.enabled=true",
            "serviceflow.embedded.storage=app",
            "serviceflow.embedded.read-key=secret-read-key-0123",
            "spring.datasource.url=jdbc:h2:mem:viewtest;DB_CLOSE_DELAY=-1"
        })
class EmbeddedViewTest {

    @Autowired TestRestTemplate rest;
    @Autowired EventStore store;

    private ResponseEntity<String> get(String path, String key) {
        HttpHeaders h = new HttpHeaders();
        if (key != null) h.set("X-Serviceflow-Read-Key", key);
        return rest.exchange(path, HttpMethod.GET, new HttpEntity<>(h), String.class);
    }

    @Test
    void usesTheApplicationsDataSourceAndTheMapShowsTheTraffic() throws Exception {
        assertThat(store.describe()).contains("sf_events").contains("H2");
        rest.getForObject("/call", String.class);
        long deadline = System.currentTimeMillis() + 5000;
        List<StoredEvent> seen;
        while ((seen = store.recent(100, null)).size() < 3 && System.currentTimeMillis() < deadline) Thread.sleep(50);
        assertThat(seen).extracting(StoredEvent::path).contains("/call", "/echo");

        ResponseEntity<String> api = get("/serviceflow/api/events?limit=50", "secret-read-key-0123");
        assertThat(api.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode events = new ObjectMapper().readTree(api.getBody());
        assertThat(events.isArray()).isTrue();
        assertThat(events.get(0).has("eventId")).isTrue();
        assertThat(events.get(0).get("startedAtMs").asLong()).isPositive();

        String trace = events.get(0).get("traceId").asText();
        assertThat(get("/serviceflow/api/traces/" + trace, "secret-read-key-0123").getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    @Test
    void thePageIsServedButTheDataNeedsTheKey() {
        ResponseEntity<String> page = get("/serviceflow/", null);
        assertThat(page.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(page.getBody()).contains("app.js");
        assertThat(page.getHeaders().getFirst("Content-Security-Policy")).contains("default-src 'none'");
        assertThat(get("/serviceflow/app.js", null).getStatusCode()).isEqualTo(HttpStatus.OK);

        assertThat(get("/serviceflow/api/events", null).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(get("/serviceflow/api/events", "wrong").getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(get("/serviceflow/api/traces/x", "wrong").getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(get("/serviceflow/nope.txt", null).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(get("/serviceflow/../etc/passwd", null).getStatusCode()).isNotEqualTo(HttpStatus.OK);
    }

    @Test
    @org.springframework.test.annotation.DirtiesContext(methodMode = org.springframework.test.annotation.DirtiesContext.MethodMode.AFTER_METHOD)
    void wrongGuessesNeverLockTheRealKeyOut() {
        for (int i = 0; i < 80; i++) get("/serviceflow/api/events", "guess-" + i);
        assertThat(get("/serviceflow/api/events", "wrong").getStatusCode().value()).isEqualTo(429);
        assertThat(get("/serviceflow/api/events", "secret-read-key-0123").getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    @Test
    void theViewDoesNotRecordItself() throws Exception {
        get("/serviceflow/api/events", "secret-read-key-0123");
        Thread.sleep(600);
        // the test's own HTTP client is instrumented too and records its OUTBOUND side; the application side must not appear
        assertThat(store.recent(1000, null)).noneMatch(e -> "INBOUND".equals(e.direction()) && e.path() != null && e.path().startsWith("/serviceflow"));
    }
}
