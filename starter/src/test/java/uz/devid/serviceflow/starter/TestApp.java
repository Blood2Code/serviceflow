package uz.devid.serviceflow.starter;

import java.util.Map;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.web.client.RestTemplateBuilder;
import org.springframework.core.env.Environment;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.RestTemplate;

@SpringBootApplication
public class TestApp {

    @RestController
    static class Endpoints {
        private final RestTemplate http;
        private final Environment env;

        Endpoints(RestTemplateBuilder builder, Environment env) {
            this.http = builder.build();
            this.env = env;
        }

        @PostMapping(value = "/echo", produces = MediaType.APPLICATION_JSON_VALUE)
        Map<String, Object> echo(@RequestBody Map<String, Object> body) {
            return Map.of("received", body, "ok", true);
        }

        /** Calls its own /echo, so one request yields an inbound, an outbound and a second inbound event. */
        @GetMapping("/call")
        String call() {
            Map<String, Object> payload = Map.of("user", "bob", "password", "hunter2");
            return http.postForObject(
                    "http://localhost:" + env.getProperty("local.server.port") + "/echo", payload, String.class);
        }

        @GetMapping("/boom")
        String boom() {
            throw new IllegalStateException("kaboom");
        }

        @GetMapping("/actuator/ping")
        String ping() {
            return "pong";
        }
    }
}
