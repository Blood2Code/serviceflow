package uz.devid.serviceflow.starter.embedded;

import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;

/** Picks the store from {@code serviceflow.embedded.storage}. A problem here never stops the application: it falls back to memory. */
public final class StoreFactory {

    private static final Logger log = LoggerFactory.getLogger(StoreFactory.class);

    private StoreFactory() {}

    public static EventStore create(EmbeddedProperties p, ObjectProvider<DataSource> appDataSource) {
        try {
            switch (p.getStorage()) {
                case APP -> {
                    DataSource ds = appDataSource.getIfUnique();
                    if (ds == null) {
                        throw new IllegalStateException("storage=app needs exactly one (or one primary) DataSource bean in the application");
                    }
                    return new JdbcEventStore(ds, p.isCreateSchema(), "the application's DataSource");
                }
                case CUSTOM -> {
                    EmbeddedProperties.Datasource d = p.getDatasource();
                    if (d.getUrl() == null || d.getUrl().isBlank()) {
                        throw new IllegalStateException("storage=custom needs serviceflow.embedded.datasource.url");
                    }
                    return new JdbcEventStore(customDataSource(d), p.isCreateSchema(), "serviceflow.embedded.datasource");
                }
                default -> {
                    return new MemoryEventStore(p.getMaxEvents());
                }
            }
        } catch (RuntimeException | LinkageError e) {
            log.error("serviceflow: cannot use storage '{}' ({}); keeping events in memory instead", p.getStorage(), Safe.describe(e));
            return new MemoryEventStore(p.getMaxEvents());
        }
    }

    private static DataSource customDataSource(EmbeddedProperties.Datasource d) {
        org.springframework.jdbc.datasource.DriverManagerDataSource ds = new org.springframework.jdbc.datasource.DriverManagerDataSource();
        ds.setUrl(d.getUrl());
        ds.setUsername(d.getUsername());
        ds.setPassword(d.getPassword());
        if (d.getDriverClassName() != null && !d.getDriverClassName().isBlank()) ds.setDriverClassName(d.getDriverClassName());
        return ds;
    }
}
