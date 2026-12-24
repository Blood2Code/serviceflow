package uz.devid.serviceflow.starter.embedded;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class ReadKeyThrottleTest {

    private static final String KEY = "a-long-random-read-key-1";

    private static int call(EmbeddedUiFilter filter, String address, String key) throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/serviceflow/api/events");
        req.setRemoteAddr(address);
        // a forwarding header must never decide which client we are talking to
        req.addHeader("X-Forwarded-For", "9.9.9.9");
        if (key != null) req.addHeader("X-Serviceflow-Read-Key", key);
        MockHttpServletResponse res = new MockHttpServletResponse();
        filter.doFilter(req, res, new MockFilterChain());
        return res.getStatus();
    }

    private static EmbeddedUiFilter filter(Duration window) {
        return new EmbeddedUiFilter("/serviceflow", KEY, new MemoryEventStore(100), window);
    }

    @Test
    void anAddressThatKeepsGuessingIsShutOutButOthersAreNot() throws Exception {
        EmbeddedUiFilter f = filter(Duration.ofMinutes(1));
        for (int i = 0; i < EmbeddedUiFilter.MAX_FAILURES; i++) assertThat(call(f, "10.0.0.1", "guess" + i)).isEqualTo(401);

        assertThat(call(f, "10.0.0.1", "guess-more")).isEqualTo(429);
        assertThat(call(f, "10.0.0.1", KEY)).as("guessing is limited even if the next guess is right").isEqualTo(429);
        assertThat(call(f, "10.0.0.2", KEY)).as("someone else is not locked out").isEqualTo(200);
        assertThat(call(f, "10.0.0.2", "wrong")).isEqualTo(401);
    }

    @Test
    void theLimitLiftsAfterTheWindow() throws Exception {
        EmbeddedUiFilter f = filter(Duration.ofMillis(150));
        for (int i = 0; i <= EmbeddedUiFilter.MAX_FAILURES; i++) call(f, "10.0.0.3", "guess" + i);
        assertThat(call(f, "10.0.0.3", KEY)).isEqualTo(429);
        Thread.sleep(250);
        assertThat(call(f, "10.0.0.3", KEY)).isEqualTo(200);
    }

    @Test
    void successfulCallsAreNeverCounted() throws Exception {
        EmbeddedUiFilter f = filter(Duration.ofMinutes(1));
        for (int i = 0; i < 100; i++) assertThat(call(f, "10.0.0.4", KEY)).isEqualTo(200);
    }

    @Test
    void weakKeysAreRefused() {
        assertThat(List.of("", "short", "aaaaaaaaaaaaaaaaaaaa", "changeme-changeme-1", "your-key-goes-here-123", "1234567890123456", "A_LONG_RANDOM_KEY", "a-long-random-key-here", "YOUR_KEY_HERE_12345", "PASTE_THE_OUTPUT_OF_openssl_rand_-hex_24"))
                .allMatch(EmbeddedProperties::weakKey);
        assertThat(EmbeddedProperties.weakKey(null)).isTrue();
        assertThat(EmbeddedProperties.weakKey("p7Jx-93kQzLw-2mVbN8t")).isFalse();
    }
}
