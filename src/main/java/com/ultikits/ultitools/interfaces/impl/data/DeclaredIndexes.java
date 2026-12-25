package com.ultikits.ultitools.interfaces.impl.data;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.SQLTimeoutException;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.UnaryOperator;
import java.util.logging.Logger;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import com.google.common.hash.Hashing;
import com.ultikits.ultitools.annotations.Index;
import com.ultikits.ultitools.exceptions.DataAccessException;
import com.ultikits.ultitools.exceptions.ErrorCode;

/** Additive, best-effort schema work, scoped to one operator opening after column reconciliation. */
record DeclaredIndexes(TimeoutAwareQueryRunner runner, String table, Set<String> columns,
                       UnaryOperator<String> columnKey, Set<String> warnings, Set<String> numericText) {
    private static final Logger LOGGER = Logger.getLogger(DeclaredIndexes.class.getName());
    static final Pattern NAME = Pattern.compile("[A-Za-z_][A-Za-z0-9_]{0,63}");

    void reconcile(Index[] declarations) {
        if (declarations.length == 0) {
            return;
        }
        Map<String, List<String>> existing;
        try {
            existing = readIndexes();
        } catch (SQLException e) {
            for (Index index : declarations) {
                warn(index, "could not inspect existing indexes: " + e.getMessage());
            }
            return;
        }
        for (Index index : declarations) {
            try {
                ensure(index, existing);
            } catch (SQLException disconnected) {
                warn(index, "creation failed (" + disconnected.getMessage() + "). The server may still be building "
                        + "the index. Skipping remaining indexes until the next open checks the database.");
                return;
            }
        }
    }

    private void ensure(Index index, Map<String, List<String>> existing) throws SQLException {
        List<String> names = List.of(index.value());
        if (names.isEmpty() || !columns.containsAll(names)) {
            warn(index, "expected one or more mapped @Column names");
            return;
        }
        String name = nameOf(index);
        if (!NAME.matcher(name).matches()) {
            warn(index, "expected an index name matching " + NAME);
            return;
        }
        String key = columnKey.apply(name);
        List<String> requested = names.stream().map(columnKey).toList();
        List<String> found = existing.get(key);
        if (found != null) {
            if (!found.equals(requested)) {
                warn(index, "keeping existing index on " + found);
            }
            return;
        }

        if (build(index, name, names)) {
            existing.put(key, requested);
        }
    }

    private boolean build(Index index, String name, List<String> names) throws SQLException {
        List<String> mismatches = names.stream().filter(numericText::contains).toList();
        if (!mismatches.isEmpty()) {
            warn(index, "building an index on numeric fields stored as text " + mismatches
                    + ". MySQL numeric comparisons cannot use a VARCHAR lookup. Declare a numeric type such as INT.");
        }
        String fields = names.stream().map(DeclaredIndexes::quote).collect(Collectors.joining(", "));
        String sql = "CREATE INDEX " + quote(name) + " ON " + quote(table) + " (" + fields + ")";
        try (var connection = runner.getDataSource().getConnection();
             var statement = runner.prepareStatement(connection, sql)) {
            create(connection, statement, table);
            // Non-strict MySQL can shorten a key and return a warning instead of failing the DDL.
            var warning = statement.getWarnings();
            if (warning != null) {
                warn(index, "check the resulting index: " + StatementFailures.withoutValues(warning, null).getMessage());
            }
            return true;
        } catch (SQLException e) {
            if (connectionLost(e)) {
                throw e;
            }
            warn(index, "creation failed (" + e.getMessage() + ")" + limitHint(e));
            return false;
        }
    }

    static String limitHint(SQLException e) {
        return switch (e.getErrorCode()) {
            case 1071, 1709 -> " Check the combined key length (utf8mb4 VARCHAR(255) can use 1020 bytes).";
            case 1170, 3152 -> " Use a bounded scalar column instead of TEXT, BLOB or JSON.";
            default -> "";
        };
    }

    static boolean connectionLost(SQLException e) {
        return e instanceof SQLTimeoutException || (e.getSQLState() != null && e.getSQLState().startsWith("08"));
    }

    static void create(Connection connection, PreparedStatement statement, String table) throws SQLException {
        // SQLite can roll back the entire caller transaction on an I/O error.
        var before = connection instanceof NonClosingConnectionProxy ? connection.setSavepoint() : null;
        try {
            // nosemgrep: java.lang.security.audit.formatted-sql-string.formatted-sql-string -- prepared DDL, only quoted mapped identifiers.
            statement.executeUpdate();
            if (before != null) {
                connection.releaseSavepoint(before);
            }
        } catch (SQLException refused) {
            SQLException failure = StatementFailures.withoutValues(refused, null);
            if (before == null) {
                throw failure;
            }
            try {
                connection.rollback(before);
                connection.releaseSavepoint(before);
            } catch (SQLException rollback) {
                failure.addSuppressed(rollback);
                throw new DataAccessException(ErrorCode.TRANSACTION_FAILED,
                        "Could not roll back index creation on " + table, failure);
            }
            throw failure;
        }
    }

    private Map<String, List<String>> readIndexes() throws SQLException {
        Map<String, TreeMap<Integer, String>> parts = new HashMap<>();
        try (var connection = runner.getDataSource().getConnection()) {
            var metadata = connection.getMetaData();
            String stored = metadata.storesUpperCaseIdentifiers() ? table.toUpperCase(Locale.ROOT) : table;
            try (var rows = metadata.getIndexInfo(connection.getCatalog(), null, stored, false, true)) {
                while (rows.next()) {
                    String name = rows.getString("INDEX_NAME");
                    if (name != null) {
                        String column = rows.getString("COLUMN_NAME");
                        parts.computeIfAbsent(columnKey.apply(name), ignored -> new TreeMap<>())
                                .put(rows.getInt("ORDINAL_POSITION"), column == null ? null : columnKey.apply(column));
                    }
                }
            }
        }
        Map<String, List<String>> indexes = new HashMap<>();
        parts.forEach((name, fields) -> indexes.put(name, fields.values().stream().toList()));
        return indexes;
    }

    private String nameOf(Index index) {
        if (!index.name().isEmpty()) {
            return index.name();
        }
        // NUL separates identifiers unambiguously even when they contain underscores.
        String identity = table + "\0" + String.join("\0", index.value());
        return "idx_" + Hashing.sha256().hashString(identity, StandardCharsets.UTF_8).toString().substring(0, 32);
    }

    static String quote(String identifier) {
        return "`" + identifier.replace("`", "``") + "`";
    }

    private void warn(Index index, String reason) {
        String message = "Index '" + nameOf(index) + "' on " + table + " " + List.of(index.value()) + ": " + reason;
        if (warnings.add(message)) {
            LOGGER.warning(message);
        }
    }
}
