package com.ultikits.ultitools.interfaces.impl.data;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;

import com.ultikits.ultitools.exceptions.DataAccessException;
import com.ultikits.ultitools.exceptions.ErrorCode;
import com.ultikits.ultitools.exceptions.UniqueConstraintException;

/**
 * Backs every {@link UniqueKey} of one table with a unique index. Unlike {@link DeclaredIndexes},
 * the operator does not open without them.
 */
final class UniqueIndexes {
    private static final String SQLITE_FAILURE = "UNIQUE constraint failed: ";
    static final Set<Integer> MYSQL_DUPLICATE = Set.of(1062, 1586, 1859);
    private static final int SQLITE_CONSTRAINT = 19;

    private final TimeoutAwareQueryRunner runner;
    private final String table;
    private final UnaryOperator<String> columnKey;
    private final boolean mysql;
    /** The primary key and each index that backs a declaration, by its lower-case name. */
    private final Map<String, UniqueKey> backing = new HashMap<>();

    UniqueIndexes(TimeoutAwareQueryRunner runner, String table, UnaryOperator<String> columnKey, boolean mysql) {
        this.runner = runner;
        this.table = table;
        this.columnKey = columnKey;
        this.mysql = mysql;
        backing.put("primary", new UniqueKey(table, "PRIMARY", List.of("id")));
        runner.uniqueIndexes = names();
    }

    Set<String> names() {
        return backing.keySet();
    }

    void ensure(List<UniqueKey> keys) {
        for (UniqueKey key : keys) {
            try {
                if (findBacking(key)) {
                    continue;
                }
            } catch (SQLException e) {
                throw unprotected(key, "its indexes could not be read.", e);
            }
            create(key);
        }
    }

    /** Build first and look for repeated values only after a refusal, so no other writer can slip in between. */
    private void create(UniqueKey key) {
        String sql = "CREATE UNIQUE INDEX " + DeclaredIndexes.quote(key.name()) + " ON " + DeclaredIndexes.quote(table)
                + " (" + key.columns().stream().map(DeclaredIndexes::quote).collect(Collectors.joining(", ")) + ")";
        try (var connection = runner.getDataSource().getConnection();
             var statement = runner.prepareStatement(connection, sql)) {
            DeclaredIndexes.create(connection, statement, table);
            backing.put(columnKey.apply(key.name()), key);
        } catch (SQLException e) {
            if (DeclaredIndexes.connectionLost(e)) {
                throw unprotected(key, "the connection was lost while the unique index was built. The database may "
                        + "still be building it. Start again after it has finished.", e);
            }
            explain(key, e);
        }
    }

    /** Returns only if another server built the index in the meantime. */
    private void explain(UniqueKey key, SQLException failure) {
        try {
            if (findBacking(key)) {
                return;
            }
            DataAccessException repeated = isViolation(failure) ? repeated(key, failure) : null;
            if (repeated != null) {
                throw repeated;
            }
        } catch (SQLException e) {
            failure.addSuppressed(e);
        }
        throw unprotected(key, "the unique index '" + key.name() + "' could not be created (" + failure.getMessage()
                + ")." + DeclaredIndexes.limitHint(failure), failure);
    }

    private static DataAccessException unprotected(UniqueKey key, String reason, SQLException cause) {
        return new DataAccessException(ErrorCode.DATA_OPERATION_FAILED, "Table '" + key.table()
                + "' was not opened because @Unique " + key.columns() + " cannot be guaranteed: " + reason, cause);
    }

    /** Lists the rows in the way, or returns {@code null} if another writer has just removed them. */
    private DataAccessException repeated(UniqueKey key, SQLException failure) throws SQLException {
        String name = DeclaredIndexes.quote(table);
        List<String> quoted = key.columns().stream().map(DeclaredIndexes::quote).toList();
        String present = quoted.stream().map(column -> column + " IS NOT NULL").collect(Collectors.joining(" AND "));
        // The database groups and joins with the same equality as the index.
        String groups = " FROM " + name + " WHERE " + present + " GROUP BY " + String.join(", ", quoted)
                + " HAVING COUNT(*) > 1";
        long[] totals = runner.query("SELECT COUNT(*), SUM(n) FROM (SELECT COUNT(*) AS n" + groups + ") g", rs -> {
            rs.next();
            return new long[] {rs.getLong(1), rs.getLong(2)};
        });
        if (totals[0] == 0) {
            return null;
        }
        List<String> shared = new ArrayList<>();
        List<String> joins = new ArrayList<>();
        List<String> order = new ArrayList<>();
        for (int i = 0; i < quoted.size(); i++) {
            shared.add("MIN(" + quoted.get(i) + ") AS v" + i);
            joins.add("r." + quoted.get(i) + " = g.v" + i);
            order.add("g.v" + i);
        }
        String values = String.join(", ", order);
        // Rows that UltiTools-API 6.2.0 stored in SQLite can still have no id (#546).
        String id = mysql ? "r.id" : "COALESCE(r.id, 'rowid ' || r._rowid_)";
        Map<List<String>, List<String>> listed = runner.query("SELECT " + id + ", " + values + " FROM " + name
                + " r JOIN (SELECT " + String.join(", ", shared) + groups + ") g ON " + String.join(" AND ", joins)
                + " ORDER BY " + values + ", r.id LIMIT " + UniqueKey.LISTED_ROWS, rs -> readRows(rs, quoted.size()));
        return key.alreadyViolated(listed, totals[0], totals[1], "with a database tool", failure);
    }

    private static Map<List<String>, List<String>> readRows(ResultSet rs, int columns) throws SQLException {
        Map<List<String>, List<String>> rows = new LinkedHashMap<>();
        while (rs.next()) {
            List<String> values = new ArrayList<>();
            for (int i = 0; i < columns; i++) {
                values.add(rs.getString(i + 2));
            }
            rows.computeIfAbsent(values, ignored -> new ArrayList<>()).add(rs.getString(1));
        }
        return rows;
    }

    /** One unique index of the table. A partial, prefix or expression index does not cover every row. */
    private record Existing(List<String> columns, boolean complete) {}

    private boolean findBacking(UniqueKey key) throws SQLException {
        Set<String> wanted = key.columns().stream().map(columnKey).collect(Collectors.toSet());
        for (Map.Entry<String, Existing> index : readUniqueIndexes().entrySet()) {
            Existing found = index.getValue();
            if (found.complete() && found.columns().size() == wanted.size() && wanted.equals(new HashSet<>(found.columns()))) {
                backing.putIfAbsent(index.getKey(), key);
                return true;
            }
        }
        return false;
    }

    private Map<String, Existing> readUniqueIndexes() throws SQLException {
        return mysql ? runner.query("SHOW INDEX FROM " + DeclaredIndexes.quote(table), rs -> {
            Map<String, Existing> indexes = new HashMap<>();
            while (rs.next()) {
                if (!rs.getBoolean("Non_unique")) {
                    add(indexes, rs.getString("Key_name"), rs.getString("Column_name"), rs.getObject("Sub_part") == null);
                }
            }
            return indexes;
        }) : runner.query("SELECT l.name, c.name, l.partial FROM pragma_index_list(?) l "
                + "JOIN pragma_index_info(l.name) c WHERE l.\"unique\" = 1", rs -> {
            Map<String, Existing> indexes = new HashMap<>();
            while (rs.next()) {
                add(indexes, rs.getString(1), rs.getString(2), !rs.getBoolean(3));
            }
            return indexes;
        }, table);
    }

    private void add(Map<String, Existing> indexes, String index, String column, boolean complete) {
        List<String> part = column == null ? List.of() : List.of(columnKey.apply(column));
        indexes.merge(columnKey.apply(index), new Existing(part, complete && column != null), (left, right) -> {
            List<String> columns = new ArrayList<>(left.columns());
            columns.addAll(right.columns());
            return new Existing(columns, left.complete() && right.complete());
        });
    }

    /** The typed error if {@code failure} is a repeated value in unique columns, otherwise {@code null}. */
    UniqueConstraintException violation(String message, SQLException failure) {
        if (!isViolation(failure)) {
            return null;
        }
        UniqueKey key = violated(original(failure).getMessage());
        return key != null ? key.violated(message, failure) : new UniqueConstraintException(message
                + ": another row of table '" + table + "' already has the same value in unique columns", List.of(), failure);
    }

    private static boolean isViolation(SQLException failure) {
        SQLException original = original(failure);
        return MYSQL_DUPLICATE.contains(original.getErrorCode()) || "23505".equals(original.getSQLState())
                || (original.getErrorCode() == SQLITE_CONSTRAINT && String.valueOf(original.getMessage()).contains(SQLITE_FAILURE));
    }

    /** QueryRunner adds the statement to its message and keeps the driver's exception behind it. */
    private static SQLException original(SQLException failure) {
        SQLException original = failure;
        while (original.getNextException() != null) {
            original = original.getNextException();
        }
        return original;
    }

    /** SQLite names the columns and MySQL ends with the index name. Never search the part with the value. */
    private UniqueKey violated(String message) {
        int columns = message.indexOf(SQLITE_FAILURE);
        for (Map.Entry<String, UniqueKey> entry : backing.entrySet()) {
            UniqueKey key = entry.getValue();
            if (mysql) {
                String text = columnKey.apply(message);
                if (text.endsWith("." + entry.getKey() + "'") || text.endsWith("'" + entry.getKey() + "'")) {
                    return key;
                }
            } else if (columns >= 0) {
                Set<String> failed = new HashSet<>();
                for (String name : message.substring(columns + SQLITE_FAILURE.length()).replaceFirst("\\)$", "").split(", ")) {
                    failed.add(columnKey.apply(name.substring(Math.min(name.length(), table.length() + 1))));
                }
                if (failed.equals(key.columns().stream().map(columnKey).collect(Collectors.toSet()))) {
                    return key;
                }
            }
        }
        return null;
    }
}
