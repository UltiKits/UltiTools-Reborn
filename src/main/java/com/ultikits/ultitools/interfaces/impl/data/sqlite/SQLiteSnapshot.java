package com.ultikits.ultitools.interfaces.impl.data.sqlite;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import org.jetbrains.annotations.ApiStatus;
import org.sqlite.SQLiteConfig;
import org.sqlite.SQLiteConnection;
import org.sqlite.SQLiteErrorCode;
import org.sqlite.SQLiteException;
import org.sqlite.SQLiteOpenMode;
import org.sqlite.jdbc4.JDBC4Connection;

/**
 * Copies one SQLite file while others write to it, and checks the copy. It uses a connection of its own, so it never
 * takes one from the pool of the module or plugin that owns the file.
 */
@ApiStatus.Internal
public final class SQLiteSnapshot {
    /** Guards both fields, so that {@link #cancel()} never reaches a connection that is being closed. */
    private final Object lock = new Object();
    private SQLiteConnection running;
    private boolean cancelled;

    /**
     * Writes the committed content of {@code source}, as of one instant, to the new file {@code target}, then opens
     * that file again and checks it.
     *
     * @param inUse whether the server may be writing to the file; such a file is copied only in WAL mode, because in
     *              every other mode the copy would hold up its writes
     * @return the number of rows of each table in the copy
     * @throws SQLException if the source cannot be read, the copy cannot be written or fails its check, or on cancel
     * @throws IOException  if the copy cannot be forced to disk
     */
    public Map<String, Long> copy(Path source, Path target, boolean inUse) throws SQLException, IOException {
        // Not read-only: that could not roll back what a crash left behind. CREATE is off, so a missing file stays so.
        run(source, SQLiteOpenMode.READWRITE, statement -> {
            if (inUse && !"wal".equalsIgnoreCase(text(statement, "PRAGMA journal_mode"))) {
                throw new SQLException("it is not in WAL mode, so copying it now would hold up its writes");
            }
            try (var vacuum = statement.getConnection().prepareStatement("VACUUM INTO ?")) {
                vacuum.setString(1, target.toString());
                vacuum.executeUpdate();
            }
            return null;
        });
        Map<String, Long> rows = run(target, SQLiteOpenMode.READONLY, SQLiteSnapshot::check);
        try (var channel = FileChannel.open(target, StandardOpenOption.WRITE)) {
            channel.force(true);
        }
        return rows;
    }

    private static Map<String, Long> check(Statement statement) throws SQLException {
        String result = text(statement, "PRAGMA quick_check(1)");
        if (!"ok".equalsIgnoreCase(result)) {
            throw new SQLiteException("the copy failed its check: " + result, SQLiteErrorCode.SQLITE_CORRUPT);
        }
        List<String> tables = new ArrayList<>();
        try (ResultSet names = statement.executeQuery(
                "SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite\\_%' ESCAPE '\\'")) {
            while (names.next()) {
                tables.add(names.getString(1));
            }
        }
        Map<String, Long> rows = new TreeMap<>();
        for (String table : tables) {
            rows.put(table, Long.parseLong(text(statement,
                    "SELECT COUNT(*) FROM \"" + table.replace("\"", "\"\"") + '"')));
        }
        return rows;
    }

    private <T> T run(Path file, SQLiteOpenMode mode, Work<T> work) throws SQLException {
        var config = new SQLiteConfig();
        config.resetOpenMode(SQLiteOpenMode.CREATE);
        if (mode == SQLiteOpenMode.READONLY) {
            config.setReadOnly(true);
        }
        try (var connection = new JDBC4Connection("jdbc:sqlite:" + file, file.toString(), config.toProperties());
             var statement = connection.createStatement()) {
            synchronized (lock) {
                if (cancelled) {
                    throw new SQLException("cancelled");
                }
                running = connection;
            }
            try {
                return work.with(statement);
            } finally {
                synchronized (lock) {
                    running = null;
                }
            }
        }
    }

    private static String text(Statement statement, String sql) throws SQLException {
        // nosemgrep: java_inject_rule-SqlInjection, java.lang.security.audit.sqli.jdbc-sqli.jdbc-sqli -- fixed text, or a quoted table name from the file itself.
        try (ResultSet result = statement.executeQuery(sql)) {
            return result.next() ? result.getString(1) : "";
        }
    }

    /**
     * Interrupts the copy that is running and refuses every later one. A copy between two statements does not notice,
     * so call this again until {@link #copy} has returned.
     */
    public void cancel() {
        synchronized (lock) {
            cancelled = true;
            if (running != null) {
                try {
                    running.getDatabase().interrupt();
                } catch (SQLException ignored) {
                    // Nothing is running on this connection any more.
                }
            }
        }
    }

    /** One use of a connection. */
    private interface Work<T> {
        T with(Statement statement) throws SQLException;
    }
}
