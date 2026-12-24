package uz.devid.serviceflow.starter.embedded;

import java.sql.SQLException;

/**
 * What may be written to a log about a failure. Driver and database messages can carry connection URLs with
 * passwords, or fragments of the row that was being written, so only the kind of failure is kept.
 */
public final class Safe {

    private Safe() {}

    public static String describe(Throwable error) {
        for (Throwable t = error; t != null; t = t.getCause()) {
            if (t instanceof SQLException sql) {
                return t.getClass().getSimpleName() + " (SQLState " + sql.getSQLState() + ", code " + sql.getErrorCode() + ")";
            }
            if (t.getCause() == t) break;
        }
        return error == null ? "unknown" : error.getClass().getSimpleName();
    }
}
