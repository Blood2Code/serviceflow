package uz.devid.serviceflow.demo;

import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.web.client.RestTemplateBuilder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.RestTemplate;

/**
 * A tiny service used to try the starter. Run it twice with different names and ports and point
 * one at the other to get a real service-to-service edge:
 *
 * <pre>
 * orders:    --spring.application.name=orders    --server.port=8081 --demo.downstream-url=http://localhost:8082
 * inventory: --spring.application.name=inventory --server.port=8082
 * </pre>
 *
 * Nothing here knows about serviceflow; it is only on the classpath and switched on by one property,
 * {@code serviceflow.collector-url}.
 */
@SpringBootApplication
public class DemoApplication {

    public static void main(String[] args) {
        SpringApplication.run(DemoApplication.class, args);
    }

    @RestController
    static class Api {
        private final RestTemplate http;
        private final String downstream;

        private final String external;

        Api(RestTemplateBuilder builder, @Value("${demo.downstream-url:}") String downstream,
                @Value("${demo.external-url:}") String external) {
            this.http = builder.build();
            this.downstream = downstream;
            this.external = external;
        }

        /** Forwards to the downstream service's /orders/{id}; lets a third service sit in front. */
        @GetMapping("/via/{id}")
        Object via(@PathVariable String id) {
            return downstream.isBlank() ? Map.of("id", id) : http.getForObject(downstream + "/orders/" + id, Object.class);
        }

        /** Calls something that does not run the starter, to show an external node. */
        @GetMapping("/ext")
        Object ext() {
            return external.isBlank() ? Map.of("ext", "n/a") : http.getForObject(external + "/rates", Object.class);
        }

        @GetMapping("/orders/{id}")
        Map<String, Object> order(@PathVariable String id) {
            Object stock = downstream.isBlank() ? "n/a" : http.getForObject(downstream + "/stock/" + id, Object.class);
            return Map.of("id", id, "stock", stock);
        }

        @PostMapping("/orders")
        Map<String, Object> create(@RequestBody Map<String, Object> order) {
            Object reserved = downstream.isBlank() ? "n/a" : http.postForObject(downstream + "/reserve", order, Object.class);
            return Map.of("created", true, "reservation", reserved);
        }

        @GetMapping("/stock/{id}")
        Map<String, Object> stock(@PathVariable String id) throws InterruptedException {
            Thread.sleep(20 + (id.hashCode() & 31));
            if (id.equals("0")) throw new IllegalStateException("unknown item");
            return Map.of("item", id, "available", 7);
        }

        @PostMapping("/reserve")
        Map<String, Object> reserve(@RequestBody Map<String, Object> order) {
            return Map.of("reserved", true, "echo", order);
        }
    }
}
