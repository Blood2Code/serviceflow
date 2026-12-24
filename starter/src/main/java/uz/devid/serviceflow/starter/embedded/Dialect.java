package uz.devid.serviceflow.starter.embedded;

import java.util.Locale;

/**
 * The few places where the supported databases differ: column types and the size of short text columns.
 * Everything else (insert, select, delete, row limits) is plain portable JDBC.
 */
enum Dialect {
    POSTGRES("TEXT", "BIGINT", "INTEGER", "VARCHAR(%d)"),
    MYSQL("LONGTEXT", "BIGINT", "INT", "VARCHAR(%d)"),
    // Oracle limits VARCHAR2 to 4000 bytes and a character can take 4: keep the long ones at 1000 characters
    ORACLE("CLOB", "NUMBER(19)", "NUMBER(10)", "VARCHAR2(%d CHAR)"),
    SQLITE("TEXT", "INTEGER", "INTEGER", "VARCHAR(%d)"),
    H2("CLOB", "BIGINT", "INTEGER", "VARCHAR(%d)");

    final String text;
    final String bigint;
    final String integer;
    private final String varchar;

    Dialect(String text, String bigint, String integer, String varchar) {
        this.text = text;
        this.bigint = bigint;
        this.integer = integer;
        this.varchar = varchar;
    }

    String varchar(int length) {
        return String.format(varchar, length);
    }

    /** Longest path/query kept. */
    int maxPath() {
        return this == ORACLE ? 1000 : 2048;
    }

    int maxError() {
        return this == ORACLE ? 1000 : 1024;
    }

    static Dialect of(String databaseProductName) {
        String name = databaseProductName == null ? "" : databaseProductName.toLowerCase(Locale.ROOT);
        if (name.contains("postgres")) return POSTGRES;
        if (name.contains("mysql") || name.contains("mariadb")) return MYSQL;
        if (name.contains("oracle")) return ORACLE;
        if (name.contains("sqlite")) return SQLITE;
        if (name.contains("h2")) return H2;
        throw new IllegalArgumentException("unsupported database '" + databaseProductName
                + "'; supported: PostgreSQL, MySQL/MariaDB, Oracle, SQLite, H2");
    }
}
