package uz.devid.serviceflow.starter.embedded;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import javax.sql.DataSource;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import uz.devid.serviceflow.starter.FlowEvent;

/**
 * The same checks on each supported database. SQLite and H2 (in its MySQL and Oracle modes, which only
 * approximates them) always run. PostgreSQL, MySQL/MariaDB and Oracle run when a server is given:
 * SF_TEST_POSTGRES_URL, SF_TEST_MYSQL_URL, SF_TEST_ORACLE_URL, each with SF_TEST_*_USER and SF_TEST_*_PASSWORD.
 */
class RealDatabasesTest {

    private static void exercise(DataSource ds) {
        JdbcTemplate jdbc = new JdbcTemplate(ds);
        try { jdbc.execute("DROP TABLE sf_events"); } catch (RuntimeException ignored) { /* not there yet */ }
        try {
            EventStoreTest.behaves(new JdbcEventStore(ds, true, "test"));

            // oversized and unicode text, a batch with a repeated id, and a long path
            EventStore store = new JdbcEventStore(ds, true, "test");
            String longBody = "Ўзбекистон ".repeat(8000);
            String longPath = "/p/" + "ш".repeat(3000);
            FlowEvent big = new FlowEvent("big1", "tb", "sb", null, "crm", FlowEvent.Direction.OUTBOUND, "peer", "GET", longPath,
                    null, 200, 5000, 3, Map.of("a", "b"), Map.of(), longBody, null, "x".repeat(3000));
            store.save(List.of(big));
            store.save(List.of(big, EventStoreTest.event("big2", "tb", "crm", 5001, 200, "z")));
            List<StoredEvent> got = store.trace("tb");
            assertThat(got).extracting(StoredEvent::eventId).containsExactly("big1", "big2");
            assertThat(got.get(0).requestBody()).startsWith("Ўзбекистон").hasSize(StoredEvent.MAX_TEXT);
            assertThat(got.get(0).path()).startsWith("/p/ш");
            assertThat(got.get(0).error()).hasSizeGreaterThan(900);
        } finally {
            try { jdbc.execute("DROP TABLE sf_events"); } catch (RuntimeException ignored) { /* best effort */ }
        }
    }

    @Test
    void sqlite() throws Exception {
        Path file = Files.createTempFile("sf-", ".db");
        try {
            exercise(new DriverManagerDataSource("jdbc:sqlite:" + file));
        } finally {
            Files.deleteIfExists(file);
        }
    }

    @Test
    void h2InMySqlMode() {
        exercise(new DriverManagerDataSource("jdbc:h2:mem:mysqlmode;MODE=MySQL;DB_CLOSE_DELAY=-1"));
    }

    @Test
    void h2InOracleMode() {
        exercise(new DriverManagerDataSource("jdbc:h2:mem:oraclemode;MODE=Oracle;DB_CLOSE_DELAY=-1"));
    }

    private static void server(String name) {
        String url = System.getenv("SF_TEST_" + name + "_URL");
        Assumptions.assumeTrue(url != null && !url.isBlank(), "SF_TEST_" + name + "_URL is not set");
        exercise(new DriverManagerDataSource(url, System.getenv("SF_TEST_" + name + "_USER"), System.getenv("SF_TEST_" + name + "_PASSWORD")));
    }

    @Test
    void postgresql() { server("POSTGRES"); }

    @Test
    void mysql() { server("MYSQL"); }

    @Test
    void oracle() { server("ORACLE"); }
}
