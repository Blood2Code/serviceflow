package uz.devid.serviceflow.starter.embedded;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.StringReader;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Types;
import java.util.ArrayList;
import java.util.List;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import uz.devid.serviceflow.starter.FlowEvent;

/**
 * Keeps events in one table, {@code sf_events}, in whatever database the DataSource points at.
 * PostgreSQL, MySQL/MariaDB, Oracle, SQLite and H2 are supported. The table is created if it is missing
 * (unless told not to) and nothing else in the database is touched.
 */
public class JdbcEventStore implements EventStore {

    private static final Logger log = LoggerFactory.getLogger(JdbcEventStore.class);

    static final String TABLE = "sf_events";
    private static final String COLUMNS = "event_id, trace_id, span_id, parent_span_id, service_name, direction, peer, http_method,"
            + " path, query_string, http_status, started_at_ms, duration_ms, req_headers, resp_headers, req_body, resp_body, error_text";
    private static final String INSERT = "INSERT INTO " + TABLE + " (" + COLUMNS + ") VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)";

    private final DataSource dataSource;
    private final Dialect dialect;
    private final ObjectMapper mapper = new ObjectMapper();
    private final String description;

    public JdbcEventStore(DataSource dataSource, boolean createSchema, String source) {
        this.dataSource = dataSource;
        String product;
        try (Connection c = dataSource.getConnection()) {
            product = c.getMetaData().getDatabaseProductName();
        } catch (SQLException e) {
            throw new IllegalStateException("cannot connect to the database (" + Safe.describe(e) + ")");
        }
        this.dialect = Dialect.of(product);
        this.description = "table " + TABLE + " in " + product + " (" + source + ")";
        if (!tableExists()) {
            if (!createSchema) {
                throw new IllegalStateException("table " + TABLE + " does not exist and serviceflow.embedded.create-schema is false."
                        + " Create it with:\n" + createSql());
            }
            create();
        }
    }

    /** The statements that create the table, for a DBA when the application may not run DDL. */
    public static String ddl(String databaseProductName) {
        return new JdbcEventStore(Dialect.of(databaseProductName)).createSql();
    }

    private JdbcEventStore(Dialect dialect) {
        this.dataSource = null;
        this.dialect = dialect;
        this.description = "";
    }

    private JdbcTemplate template() {
        return new JdbcTemplate(dataSource);
    }

    private boolean tableExists() {
        try {
            template().queryForList("SELECT 1 FROM " + TABLE + " WHERE 1=0");
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    String createSql() {
        String t = dialect.text;
        return "CREATE TABLE " + TABLE + " (\n"
                + "  event_id " + dialect.varchar(64) + " NOT NULL PRIMARY KEY,\n"
                + "  trace_id " + dialect.varchar(64) + ",\n"
                + "  span_id " + dialect.varchar(64) + ",\n"
                + "  parent_span_id " + dialect.varchar(64) + ",\n"
                + "  service_name " + dialect.varchar(255) + ",\n"
                + "  direction " + dialect.varchar(16) + ",\n"
                + "  peer " + dialect.varchar(255) + ",\n"
                + "  http_method " + dialect.varchar(16) + ",\n"
                + "  path " + dialect.varchar(dialect.maxPath()) + ",\n"
                + "  query_string " + dialect.varchar(dialect.maxPath()) + ",\n"
                + "  http_status " + dialect.integer + ",\n"
                + "  started_at_ms " + dialect.bigint + " NOT NULL,\n"
                + "  duration_ms " + dialect.bigint + ",\n"
                + "  req_headers " + t + ",\n"
                + "  resp_headers " + t + ",\n"
                + "  req_body " + t + ",\n"
                + "  resp_body " + t + ",\n"
                + "  error_text " + dialect.varchar(dialect.maxError()) + "\n"
                + ");\n"
                + "CREATE INDEX sf_ev_trace_ix ON " + TABLE + " (trace_id);\n"
                + "CREATE INDEX sf_ev_start_ix ON " + TABLE + " (started_at_ms);";
    }

    private void create() {
        JdbcTemplate jdbc = template();
        for (String statement : createSql().split(";\n?")) {
            if (!statement.isBlank()) jdbc.execute(statement.trim());
        }
        log.info("serviceflow: created table {}", TABLE);
    }

    @Override
    public void save(List<FlowEvent> batch) {
        List<StoredEvent> rows = new ArrayList<>(batch.size());
        for (FlowEvent e : batch) rows.add(StoredEvent.from(e, mapper, dialect.maxPath(), dialect.maxError()));
        try {
            insert(rows);
        } catch (RuntimeException e) {
            // one bad row (for instance a repeated id) must not cost the whole batch: retry them one by one
            if (rows.size() == 1) throw e;
            RuntimeException last = null;
            for (StoredEvent row : rows) {
                try {
                    insert(List.of(row));
                } catch (RuntimeException single) {
                    last = single;
                }
            }
            if (last != null) log.debug("serviceflow: some events were not stored: {}", Safe.describe(last));
        }
    }

    private void insert(List<StoredEvent> rows) {
        template().execute((Connection con) -> {
            try (PreparedStatement ps = con.prepareStatement(INSERT)) {
                for (StoredEvent r : rows) {
                    int i = 1;
                    ps.setString(i++, r.eventId());
                    ps.setString(i++, r.traceId());
                    ps.setString(i++, r.spanId());
                    ps.setString(i++, r.parentSpanId());
                    ps.setString(i++, r.service());
                    ps.setString(i++, r.direction());
                    ps.setString(i++, r.peer());
                    ps.setString(i++, r.method());
                    ps.setString(i++, r.path());
                    ps.setString(i++, r.query());
                    if (r.status() == null) ps.setNull(i++, Types.INTEGER); else ps.setInt(i++, r.status());
                    ps.setLong(i++, r.startedAtMs());
                    ps.setLong(i++, r.durationMs());
                    setText(ps, i++, r.requestHeaders());
                    setText(ps, i++, r.responseHeaders());
                    setText(ps, i++, r.requestBody());
                    setText(ps, i++, r.responseBody());
                    ps.setString(i, r.error());
                    ps.addBatch();
                }
                ps.executeBatch();
                return null;
            }
        });
    }

    /** Long text goes in as a character stream: Oracle's setString has limits on CLOB columns in older drivers. */
    private void setText(PreparedStatement ps, int index, String value) throws SQLException {
        if (value == null) {
            ps.setNull(index, dialect == Dialect.ORACLE ? Types.CLOB : Types.VARCHAR);
        } else if (dialect == Dialect.ORACLE) {
            ps.setCharacterStream(index, new StringReader(value), value.length());
        } else {
            ps.setString(index, value);
        }
    }

    private static final RowMapper<StoredEvent> MAPPER = (rs, n) -> {
        int status = rs.getInt("http_status");
        Integer http = rs.wasNull() ? null : status;
        return new StoredEvent(rs.getString("event_id"), rs.getString("trace_id"), rs.getString("span_id"),
                rs.getString("parent_span_id"), rs.getString("service_name"), rs.getString("direction"),
                rs.getString("peer"), rs.getString("http_method"), rs.getString("path"), rs.getString("query_string"),
                http, rs.getLong("started_at_ms"), rs.getLong("duration_ms"), rs.getString("req_headers"),
                rs.getString("resp_headers"), rs.getString("req_body"), rs.getString("resp_body"), rs.getString("error_text"));
    };

    @Override
    public List<StoredEvent> recent(int limit, String service) {
        // setMaxRows is the portable row limit: LIMIT, FETCH FIRST and TOP differ between the databases, this does not
        JdbcTemplate jdbc = template();
        jdbc.setMaxRows(limit);
        boolean all = service == null || service.isBlank();
        return jdbc.query("SELECT " + COLUMNS + " FROM " + TABLE + (all ? "" : " WHERE service_name = ?")
                + " ORDER BY started_at_ms DESC", MAPPER, all ? new Object[0] : new Object[] {service});
    }

    @Override
    public List<StoredEvent> trace(String traceId) {
        JdbcTemplate jdbc = template();
        jdbc.setMaxRows(2000);
        return jdbc.query("SELECT " + COLUMNS + " FROM " + TABLE + " WHERE trace_id = ? ORDER BY started_at_ms ASC", MAPPER, traceId);
    }

    @Override
    public void purgeBefore(long startedAtMs) {
        template().update("DELETE FROM " + TABLE + " WHERE started_at_ms < ?", startedAtMs);
    }

    @Override
    public String describe() {
        return description;
    }
}
