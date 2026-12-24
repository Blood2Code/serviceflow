package uz.devid.serviceflow.starter.embedded;

import java.time.Duration;

/** {@code serviceflow.embedded.*}: show the map inside this application instead of sending to a collector. */
public class EmbeddedProperties {

    public enum Storage {
        /** Last {@code max-events} in memory; nothing to set up. */
        MEMORY,
        /** The application's own DataSource (the one Spring Boot configured). */
        APP,
        /** A database of its own, from {@code serviceflow.embedded.datasource.*}. */
        CUSTOM
    }

    /** Off by default: turning it on publishes a page and an API that show recorded traffic. */
    private boolean enabled = false;
    /** Where recorded events are kept: memory, app (this application's database) or custom (a separate one). */
    private Storage storage = Storage.MEMORY;
    /** Where the page lives, relative to the application's context path. */
    private String path = "/serviceflow";
    /** The page and API refuse everything without this key. Required, at least 16 characters: the embedded view stays closed otherwise. */
    private String readKey;
    /** Events older than this are deleted. */
    private Duration retention = Duration.ofDays(3);
    /** Memory storage only: how many events to keep. */
    private int maxEvents = 5000;
    /** Create the {@code sf_events} table when it is missing. Turn off when the database user may not run DDL. */
    private boolean createSchema = true;
    @org.springframework.boot.context.properties.NestedConfigurationProperty
    private final Datasource datasource = new Datasource();

    /** Settings of the separate database used when storage is custom. */
    public static class Datasource {
        /** JDBC URL, for example jdbc:postgresql://host:5432/serviceflow. */
        private String url;
        /** Database user. */
        private String username;
        /** Database password. Prefer an environment variable over writing it in the file. */
        private String password;
        /** JDBC driver class; usually found from the URL, set it only if the driver is not detected. */
        private String driverClassName;

        public String getUrl() { return url; }
        public void setUrl(String url) { this.url = url; }
        public String getUsername() { return username; }
        public void setUsername(String username) { this.username = username; }
        public String getPassword() { return password; }
        public void setPassword(String password) { this.password = password; }
        public String getDriverClassName() { return driverClassName; }
        public void setDriverClassName(String driverClassName) { this.driverClassName = driverClassName; }
    }

    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }
    public Storage getStorage() { return storage; }
    public void setStorage(Storage storage) { this.storage = storage; }
    public String getPath() { return path; }
    public void setPath(String path) { this.path = path; }
    public String getReadKey() { return readKey; }
    public void setReadKey(String readKey) { this.readKey = readKey; }
    public Duration getRetention() { return retention; }
    public void setRetention(Duration retention) { this.retention = retention; }
    public int getMaxEvents() { return maxEvents; }
    public void setMaxEvents(int maxEvents) { this.maxEvents = maxEvents; }
    public boolean isCreateSchema() { return createSchema; }
    public void setCreateSchema(boolean createSchema) { this.createSchema = createSchema; }
    public Datasource getDatasource() { return datasource; }

    /** A key that is missing, short, repetitive or an obvious placeholder; the page stays closed with one. */
    public static boolean weakKey(String key) {
        if (key == null || key.length() < 16) return true;
        if (key.chars().distinct().count() < 8) return true;
        // compare without case, dashes, underscores and spaces, so "A_LONG_RANDOM_KEY" and "a-long-random-key" are the same word
        String plain = key.toLowerCase(java.util.Locale.ROOT).replaceAll("[-_\\s.]", "");
        for (String word : new String[] {"changeme", "password", "placeholder", "yourkey", "paste", "example", "longrandomkey", "randomkey",
                "readkey", "secretkey", "123456789", "qwerty", "letmein", "serviceflow"}) {
            if (plain.contains(word)) return true;
        }
        return false;
    }

    /** The path with a leading slash and no trailing one: "/serviceflow". */
    public String normalizedPath() {
        String p = path == null ? "" : path.trim();
        while (p.endsWith("/")) p = p.substring(0, p.length() - 1);
        if (p.isEmpty()) return "/serviceflow";
        return p.startsWith("/") ? p : "/" + p;
    }
}
