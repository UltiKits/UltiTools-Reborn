package com.ultikits.ultitools.interfaces.impl.data.sqlite;

import java.sql.Connection;
import java.sql.SQLException;

import org.jetbrains.annotations.ApiStatus;

/**
 * Runs around each prepared statement, commit and rollback on one SQLite database. The test kit uses it
 * to make chosen writes fail below the framework's own error handling. No server installs one.
 *
 * @since 7.10.0
 */
@ApiStatus.Internal
public interface StatementInterceptor {

    /** The {@code sql} given for {@link Connection#commit()}. */
    String COMMIT = "COMMIT";
    /** The {@code sql} given for {@link Connection#rollback()}. */
    String ROLLBACK = "ROLLBACK";

    /**
     * Runs {@code call}, or fails in its place or after it.
     *
     * @param connection the physical connection
     * @param sql        the statement, {@link #COMMIT} or {@link #ROLLBACK}
     * @param call       performs the operation
     * @param <T>        the type of the operation's result
     * @return the operation's result
     * @throws SQLException the operation's failure, or the one to report instead of its result
     */
    <T> T around(Connection connection, String sql, Call<T> call) throws SQLException;

    /**
     * The intercepted operation.
     *
     * @param <T> the type of its result
     */
    @FunctionalInterface
    interface Call<T> {
        /**
         * Performs the operation.
         *
         * @return its result
         * @throws SQLException its failure
         */
        T run() throws SQLException;
    }
}
