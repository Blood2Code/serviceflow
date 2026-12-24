package uz.devid.serviceflow.starter.embedded;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import uz.devid.serviceflow.starter.FlowEvent;
import uz.devid.serviceflow.starter.FlowEvent.Direction;

class EventStoreTest {

    static FlowEvent event(String id, String trace, String service, long at, Integer status, String body) {
        return new FlowEvent(id, trace, "s-" + id, null, service, Direction.INBOUND, "peer", "POST", "/loans", "a=1",
                status, at, 12, Map.of("content-type", "application/json"), Map.of(), body, "{\"ok\":true}", null);
    }

    private static DataSource h2(String name) {
        return new DriverManagerDataSource("jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=-1");
    }

    static void behaves(EventStore store) {
        store.save(List.of(
                event("e1", "t1", "crm", 1000, 200, "one"),
                event("e2", "t1", "loan", 2000, null, "two"),
                event("e3", "t2", "crm", 3000, 500, "three")));

        assertThat(store.recent(10, null)).extracting(StoredEvent::eventId).containsExactly("e3", "e2", "e1");
        assertThat(store.recent(2, null)).hasSize(2);
        assertThat(store.recent(10, "crm")).extracting(StoredEvent::eventId).containsExactly("e3", "e1");
        assertThat(store.trace("t1")).extracting(StoredEvent::eventId).containsExactly("e1", "e2");

        StoredEvent first = store.trace("t1").get(0);
        assertThat(first.status()).isEqualTo(200);
        assertThat(first.requestBody()).isEqualTo("one");
        assertThat(first.requestHeaders()).contains("content-type");   // headers travel as JSON text
        assertThat(store.trace("t1").get(1).status()).isNull();

        store.purgeBefore(2500);
        assertThat(store.recent(10, null)).extracting(StoredEvent::eventId).containsExactly("e3");
    }

    @Test
    void memoryStoreKeepsTheNewestAndAnswersQueries() {
        behaves(new MemoryEventStore(1000));
        MemoryEventStore small = new MemoryEventStore(100);
        for (int i = 0; i < 150; i++) small.save(List.of(event("m" + i, "t", "crm", i, 200, "x")));
        assertThat(small.recent(1000, null)).hasSize(100);
        assertThat(small.recent(1, null).get(0).eventId()).isEqualTo("m149");
    }

    @Test
    void jdbcStoreWorksOnH2AndCreatesItsTable() {
        behaves(new JdbcEventStore(h2("queries"), true, "test"));
    }

    @Test
    void aRepeatedIdDoesNotCostTheRestOfTheBatch() {
        EventStore store = new JdbcEventStore(h2("dupes"), true, "test");
        store.save(List.of(event("d1", "t", "crm", 1, 200, "a")));
        store.save(List.of(event("d1", "t", "crm", 1, 200, "a"), event("d2", "t", "crm", 2, 200, "b")));
        assertThat(store.recent(10, null)).extracting(StoredEvent::eventId).containsExactlyInAnyOrder("d1", "d2");
    }

    @Test
    void longTextNulCharactersAndUnicodeAreStored() {
        EventStore store = new JdbcEventStore(h2("text"), true, "test");
        String big = "я".repeat(70_000) + "\u0000";
        store.save(List.of(event("x1", "t", "crm", 1, 200, big)));
        String stored = store.recent(1, null).get(0).requestBody();
        assertThat(stored).hasSize(StoredEvent.MAX_TEXT).doesNotContain("\u0000").startsWith("яяя");
    }

    @Test
    void doesNotCreateTheTableWhenToldNotToAndPrintsWhatToRun() {
        assertThatThrownBy(() -> new JdbcEventStore(h2("nodl"), false, "test"))
                .hasMessageContaining("CREATE TABLE sf_events");
    }

    @Test
    void generatesDdlForEverySupportedDatabaseForADba() {
        for (String product : List.of("PostgreSQL", "MySQL", "MariaDB", "Oracle", "SQLite", "H2")) {
            String ddl = JdbcEventStore.ddl(product);
            assertThat(ddl).contains("CREATE TABLE sf_events").contains("CREATE INDEX sf_ev_trace_ix").contains("CREATE INDEX sf_ev_start_ix");
        }
        assertThat(JdbcEventStore.ddl("Oracle")).contains("VARCHAR2(1000 CHAR)").contains("CLOB").contains("NUMBER(19)").doesNotContain("TEXT");
        assertThat(JdbcEventStore.ddl("MySQL")).contains("LONGTEXT");
        assertThat(JdbcEventStore.ddl("PostgreSQL")).contains("TEXT").contains("BIGINT");
        assertThatThrownBy(() -> JdbcEventStore.ddl("Microsoft SQL Server")).hasMessageContaining("unsupported database");
    }

    @Test
    void logsNeverCarryDriverMessages() {
        java.sql.SQLException e = new java.sql.SQLException("jdbc:mysql://host/db?user=root&password=hunter2 Key (event_id)=(abc)", "23505", 1062);
        String text = Safe.describe(new IllegalStateException("wrapped", e));
        assertThat(text).contains("SQLException").contains("23505").doesNotContain("hunter2").doesNotContain("abc");
        assertThat(Safe.describe(new RuntimeException("secret detail"))).isEqualTo("RuntimeException");
        assertThatThrownBy(() -> new JdbcEventStore(new DriverManagerDataSource("jdbc:h2:tcp://127.0.0.1:1/none;password=hunter2"), true, "t"))
                .hasMessageNotContaining("hunter2");
    }

    @Test
    void indexNamesFitOracleThirtyCharacterLimit() {
        assertThat(List.of("sf_ev_trace_ix", "sf_ev_start_ix", "sf_events")).allMatch(n -> n.length() <= 30);
        assertThat(UUID.randomUUID().toString()).hasSize(36);   // event ids are UUIDs: they fit VARCHAR(64)
    }
}
