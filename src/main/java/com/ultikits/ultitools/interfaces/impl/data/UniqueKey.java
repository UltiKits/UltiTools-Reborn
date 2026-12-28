package com.ultikits.ultitools.interfaces.impl.data;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.jetbrains.annotations.ApiStatus;

import com.google.common.hash.Hashing;
import com.ultikits.ultitools.annotations.Column;
import com.ultikits.ultitools.annotations.Unique;
import com.ultikits.ultitools.exceptions.DataAccessException;
import com.ultikits.ultitools.exceptions.ErrorCode;
import com.ultikits.ultitools.exceptions.UniqueConstraintException;
import com.ultikits.ultitools.utils.ReflectionUtil;

/**
 * One checked {@link Unique} declaration, with the errors that every backend shares.
 *
 * @param table   the table name
 * @param name    the index name, also used to tell declarations apart on JSON
 * @param columns the mapped column names in declaration order
 */
@ApiStatus.Internal
public record UniqueKey(String table, String name, List<String> columns) {

    /** How many rows an error lists. It also states how many there are. */
    public static final int LISTED_ROWS = 20;
    private static final int SHOWN_LENGTH = 64;

    /**
     * Reads and checks the declarations of an entity. A mistake is an error, not a warning: the
     * table must never look protected when it is not.
     *
     * @param type  the entity class
     * @param table its table name
     * @return the constraints in declaration order
     * @throws DataAccessException if a declaration names no column, an unmapped or repeated column,
     *         or an unusable or repeated index name
     */
    public static List<UniqueKey> declaredOn(Class<?> type, String table) {
        // All stores check the entity here, including tables without unique keys.
        EntityWarnings.fields(type);
        Unique[] declarations = type.getDeclaredAnnotationsByType(Unique.class);
        if (declarations.length == 0) {
            return List.of();
        }
        Set<String> mapped = Arrays.stream(ReflectionUtil.getFields(type))
                .filter(field -> field.isAnnotationPresent(Column.class))
                .map(field -> field.getAnnotation(Column.class).value()).collect(Collectors.toSet());
        List<UniqueKey> keys = new ArrayList<>();
        Set<String> names = new HashSet<>();
        for (Unique declaration : declarations) {
            List<String> columns = List.of(declaration.value());
            if (columns.isEmpty() || !mapped.containsAll(columns) || Set.copyOf(columns).size() != columns.size()) {
                throw invalid(type, columns, "expected one or more different mapped @Column names");
            }
            String name = declaration.name().isEmpty() ? defaultName(table, columns) : declaration.name();
            if (!DeclaredIndexes.NAME.matcher(name).matches()) {
                throw invalid(type, columns, "expected an index name matching " + DeclaredIndexes.NAME);
            }
            if (!names.add(name.toLowerCase(Locale.ROOT))) {
                throw invalid(type, columns, "the index name '" + name + "' is declared twice");
            }
            keys.add(new UniqueKey(table, name, columns));
        }
        return List.copyOf(keys);
    }

    private static DataAccessException invalid(Class<?> type, List<String> columns, String reason) {
        return new DataAccessException(ErrorCode.DATA_ENTITY_INVALID,
                "Invalid @Unique " + columns + " on " + type.getName() + ": " + reason + ".");
    }

    private static String defaultName(String table, List<String> columns) {
        // NUL separates identifiers unambiguously even when they contain underscores.
        String identity = table + "\0" + String.join("\0", columns);
        return "uk_" + Hashing.sha256().hashString(identity, StandardCharsets.UTF_8).toString().substring(0, 32);
    }

    /**
     * The error for a write that this constraint refused.
     *
     * @param message what was attempted
     * @param cause   the database's failure, or {@code null}
     * @return the exception to throw
     */
    public UniqueConstraintException violated(String message, Throwable cause) {
        return new UniqueConstraintException(message + ": another row of table '" + table
                + "' already has the same " + columns, columns, cause);
    }

    /**
     * The error for a table whose rows already break this constraint.
     *
     * @param listed the ids of up to {@link #LISTED_ROWS} rows, by their shared values
     * @param values how many values are repeated
     * @param rows   how many rows share them
     * @param repair where to repair them
     * @param cause  the database's failure, or {@code null}
     * @return the exception to throw
     */
    public DataAccessException alreadyViolated(Map<List<String>, List<String>> listed, long values, long rows,
                                               String repair, Throwable cause) {
        String shown = listed.entrySet().stream()
                .map(entry -> entry.getKey().stream().map(UniqueKey::shorten).toList() + " in rows " + entry.getValue())
                .collect(Collectors.joining("; "));
        int count = listed.values().stream().mapToInt(List::size).sum();
        return new DataAccessException(ErrorCode.DATA_INTEGRITY_VIOLATION, "Table '" + table
                + "' was not opened and no row was changed: @Unique " + columns + " is declared, but " + rows
                + " rows share " + values + " repeated value(s). "
                + (count < rows ? "The first " + count + " rows, by value and id: " : "By value and id: ") + shown
                + ". Stop the server, back up the data, and delete or change the rows you do not want to keep "
                + repair + ". Then start the server again.", cause);
    }

    static String shorten(String value) {
        return value.length() <= SHOWN_LENGTH ? value : value.substring(0, SHOWN_LENGTH) + "...";
    }
}
