package uz.devid.serviceflow.starter;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.ResponseEntity;

/** The application must serve normally even when nothing is listening where events are sent. */
@SpringBootTest(
        classes = TestApp.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "serviceflow.collector-url=http://localhost:1/api/ingest",
            "serviceflow.flush-interval=50ms",
            "serviceflow.send-timeout=300ms"
        })
class CollectorDownTest {

    @Autowired TestRestTemplate rest;
    @Autowired FlowSender sender;

    @Test
    void requestsStillSucceedAndEventsAreCountedAsDropped() throws Exception {
        ResponseEntity<String> response = rest.getForEntity("/call", String.class);
        assertThat(response.getStatusCode().is2xxSuccessful()).isTrue();

        long deadline = System.currentTimeMillis() + 5_000;
        while (sender.dropped() == 0 && System.currentTimeMillis() < deadline) Thread.sleep(50);
        assertThat(sender.dropped()).isGreaterThan(0);
        assertThat(sender.sent()).isZero();
    }
}
