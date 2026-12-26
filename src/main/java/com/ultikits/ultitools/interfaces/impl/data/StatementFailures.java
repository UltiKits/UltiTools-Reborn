package com.ultikits.ultitools.interfaces.impl.data;

import java.sql.BatchUpdateException;
import java.sql.DataTruncation;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.sqlite.SQLiteErrorCode;
import org.sqlite.SQLiteException;

/**
 * Drivers repeat row values in their error texts, for example MySQL in {@code Duplicate entry 'value' for key 'name'}.
 * Everything that runs a statement replaces its {@link SQLException} with {@link #withoutValues}.
 */
final class StatementFailures {
    /** Complete texts without a variable part. The last one is the framework's own. */
    private static final Set<String> FIXED = Set.of("Lock wait timeout exceeded; try restarting transaction",
            "Deadlock found when trying to get lock; try restarting transaction",
            "SQLite cannot write to this database while a suspended transaction on the same thread holds a "
                    + "conflicting lock (REQUIRES_NEW or NOT_SUPPORTED).");
    /** What a MySQL code means, where the server's text also names an account or an option. */
    private static final Map<Integer, String> MEANINGS = Map.of(1044, "the account has no permission for the database",
            1142, "the account has no permission to run this statement on the table",
            1290, "the server does not accept this statement because of an option it runs with, for example read_only");
    /** The name of the index ends the text of a repeated value in most languages of MySQL, as in "pour la clef 'table.name'". */
    private static final Pattern LAST_NAME = Pattern.compile("'(?:[^'.]*\\.)?([^']*)'\\z");
    /** The part of a MySQL text that names something in the schema, by error code. A value can only stand before it. */
    private static final Map<Integer, Pattern> MYSQL = new HashMap<>();
    /** SQLite builds the texts of these codes from names only. A trigger has its own code and any text. */
    private static final Set<SQLiteErrorCode> SQLITE_NAMED = Set.of(SQLiteErrorCode.SQLITE_CONSTRAINT_UNIQUE,
            SQLiteErrorCode.SQLITE_CONSTRAINT_PRIMARYKEY, SQLiteErrorCode.SQLITE_CONSTRAINT_ROWID,
            SQLiteErrorCode.SQLITE_CONSTRAINT_NOTNULL, SQLiteErrorCode.SQLITE_CONSTRAINT_CHECK,
            SQLiteErrorCode.SQLITE_CONSTRAINT_FOREIGNKEY, SQLiteErrorCode.SQLITE_ERROR);
    private static final Pattern SQLITE = Pattern.compile("(?:(?:UNIQUE|NOT NULL|CHECK|FOREIGN KEY) constraint failed.*"
            + "|no such table: .*|no such column: .*|table .* has no column named .*|duplicate column name: .*"
            + "|(?:table|index) .* already exists|near \"[^\"]*\": syntax error)\\)");

    static {
        mysql("for key '[^']*'", 1062, 1586, 1859);
        mysql("(?:(?:Data too long|Out of range value|Data truncated) )?for column '[^']*' at row \\d+", 1264, 1265, 1292, 1366, 1406);
        mysql("Column '[^']*' cannot be null", 1048);
        mysql("Field '[^']*' doesn't have a default value", 1364);
        mysql("Check constraint '[^']*' is violated\\.", 3819);
        mysql("Table '[^']*' doesn't exist", 1146);
        mysql("Unknown column '[^']*' in '[^']*'", 1054);
        mysql("Packet for query is too large \\([\\d,.]+ > [\\d,.]+\\)\\. You can change this value on the server by "
                + "setting the 'max_allowed_packet' variable\\.", 0);
        mysql("The table '[^']*' is full", 1114);
        mysql("Specified key was too long; max key length is \\d+ bytes", 1071);
        mysql("BLOB/TEXT column '[^']*' used in key specification without a key length", 1170);
    }

    private StatementFailures() {}

    private static void mysql(String names, int... codes) {
        for (int code : codes) {
            MYSQL.put(code, Pattern.compile(names + "\\z"));
        }
    }

    /**
     * A copy of {@code failure} and its chain with the same standard type, SQLState, error code, update counts and stack
     * trace. Its texts are built here and name a key, column or table only where the driver's text has a known form.
     *
     * @param sql  the statement with its placeholders, or {@code null} if the caller adds it
     * @param keys the lower-case names of unique indexes to recognize in a MySQL text of any language
     */
    static SQLException withoutValues(SQLException failure, String sql, Set<String> keys) {
        return copy(failure, sql == null ? "" : sql + ": ", keys, new IdentityHashMap<>());
    }

    static SQLException withoutValues(SQLException failure, String sql) {
        return withoutValues(failure, sql, Set.of());
    }

    private static SQLException copy(SQLException failure, String prefix, Set<String> keys, Map<SQLException, SQLException> copies) {
        SQLException copy = copies.get(failure);
        if (copy != null) {
            return copy;
        }
        copy = sameType(failure, prefix + text(failure, keys));
        copies.put(failure, copy);
        copy.setStackTrace(failure.getStackTrace());
        // Another kind of exception in the chain belongs to the driver and usually repeats its text.
        if (failure.getCause() instanceof SQLException cause) {
            copy.initCause(copy(cause, "", keys, copies));
        }
        if (failure.getNextException() != null) {
            copy.setNextException(copy(failure.getNextException(), "", keys, copies));
        }
        for (Throwable suppressed : failure.getSuppressed()) {
            if (suppressed instanceof SQLException sql) {
                copy.addSuppressed(copy(sql, "", keys, copies));
            }
        }
        return copy;
    }

    private static String text(SQLException failure, Set<String> keys) {
        String driverText = String.valueOf(failure.getMessage());
        if (failure instanceof SQLiteException sqlite) {
            String code = sqlite.getResultCode().toString();
            String detail = driverText.startsWith(code + " (") ? driverText.substring(code.length() + 2) : "";
            return SQLITE_NAMED.contains(sqlite.getResultCode()) && SQLITE.matcher(detail).matches() ? driverText : code;
        }
        Pattern names = MYSQL.get(failure.getErrorCode());
        Matcher known = names == null ? null : names.matcher(driverText);
        // Copies only the name of a known index, never the text around it.
        Matcher last = LAST_NAME.matcher(driverText);
        boolean index = UniqueIndexes.MYSQL_DUPLICATE.contains(failure.getErrorCode()) && last.find()
                && keys.contains(last.group(1).toLowerCase(Locale.ROOT));
        String named = FIXED.contains(driverText) ? driverText : known != null && known.find() ? known.group()
                : index ? "for key '" + last.group(1) + "'" : MEANINGS.getOrDefault(failure.getErrorCode(),
                "the driver's text is left out because it can contain row values");
        // The limit stops at a chain that leads back to itself.
        String causes = Stream.iterate(failure.getCause(), Objects::nonNull, Throwable::getCause).limit(5)
                .filter(cause -> !(cause instanceof SQLException)).map(cause -> cause.getClass().getSimpleName())
                .collect(Collectors.joining(", "));
        return failure.getClass().getSimpleName() + " (SQLState " + failure.getSQLState() + ", error code "
                + failure.getErrorCode() + (causes.isEmpty() ? "" : ", caused by " + causes) + "): " + named;
    }

    private static SQLException sameType(SQLException failure, String text) {
        String state = failure.getSQLState();
        int code = failure.getErrorCode();
        if (failure instanceof SQLiteException sqlite) {
            return new SQLiteException(text, sqlite.getResultCode());
        }
        if (failure instanceof BatchUpdateException batch) {
            return new BatchUpdateException(text, state, code, batch.getUpdateCounts());
        }
        if (failure instanceof DataTruncation truncation) {
            return new DataTruncation(truncation.getIndex(), truncation.getParameter(), truncation.getRead(),
                    truncation.getDataSize(), truncation.getTransferSize()) {
                @Override
                public String getMessage() {
                    return text;
                }

                @Override
                public int getErrorCode() {
                    return code;
                }
            };
        }
        for (Class<?> type = failure.getClass(); type != SQLException.class; type = type.getSuperclass()) {
            if ("java.sql".equals(type.getPackageName())) {
                try {
                    return (SQLException) type.getConstructor(String.class, String.class, int.class).newInstance(text, state, code);
                } catch (ReflectiveOperationException e) {
                    // Try the parent type.
                }
            }
        }
        return new SQLException(text, state, code);
    }
}
