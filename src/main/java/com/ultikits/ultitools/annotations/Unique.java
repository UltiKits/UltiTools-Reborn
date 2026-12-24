package com.ultikits.ultitools.annotations;

import java.lang.annotation.ElementType;
import java.lang.annotation.Repeatable;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import org.jetbrains.annotations.ApiStatus;

import com.ultikits.ultitools.exceptions.UniqueConstraintException;

/**
 * Allows at most one row of a {@link Table} entity for each combination of values in the given
 * columns, on SQLite, MySQL and JSON.
 * <pre>{@code
 * @Table("blocked_players")
 * @Unique({"player_uuid", "blocked_uuid"})
 * public class BlockedPlayer extends BaseDataEntity<String> { ... }
 * }</pre>
 * Every insert or update that would store a second such row throws
 * {@link UniqueConstraintException} and does not store it. SQLite and MySQL use a unique index, so
 * on MySQL this also holds between servers that share a database. JSON checks under the table's
 * write lock.
 * <p>
 * <b>Rows that already break the rule.</b> The table is not opened, no row is changed or removed,
 * and the error lists the repeated values and the ids of their rows. The tables of a module or a
 * connected external plugin that declare this annotation are opened while it loads, so the module
 * does not load, or {@code UltiToolsAPI.connect} throws. Other modules are not affected. The same
 * happens if the database cannot create the index for any other reason.
 * <p>
 * <b>Which values are the same.</b> Rows with {@code null} in any of the columns are never
 * compared. JSON compares exact characters. SQLite and MySQL follow the collation of the column.
 * On SQLite the default compares exact characters too, and {@code COLLATE NOCASE} in
 * {@link Column#type()} ignores the case of ASCII letters. On MySQL the default,
 * {@code utf8mb4_unicode_520_ci}, treats {@code Bob}, {@code BOB}, {@code Böb} and {@code "Bob "}
 * as the same value. To get the same result everywhere, store UUIDs or text that you have
 * normalized yourself. A {@code double} in a column of the default type keeps 15 significant
 * digits on SQLite, so nearly equal numbers can be the same there. Declare
 * {@code type = "DOUBLE"} for it.
 * <p>
 * <b>Limits.</b> A MySQL index holds up to 3072 bytes, which is three columns of the default type
 * {@code VARCHAR(255)}. Declare a shorter {@link Column#type()} for more columns. {@code TEXT},
 * {@code BLOB} and {@code JSON} columns cannot be used on MySQL.
 * <p>
 * <b>Single columns.</b> {@code @Unique("code")} works for one column too. {@code UNIQUE} in
 * {@link Column#type()} still works, but only when SQLite or MySQL creates the table, or MySQL adds
 * the column. JSON ignores it, and an existing column is not changed. If the column already has a
 * unique index, {@code @Unique} uses that index instead of creating another one.
 * <p>
 * Declare this directly on the {@code @Table} class. Subclasses do not inherit it. Removing the
 * annotation does not remove the index from SQLite or MySQL, so drop the index yourself if the
 * rule no longer applies.
 *
 * @since 7.10.0
 */
@ApiStatus.Experimental
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Repeatable(Unique.List.class)
public @interface Unique {
    /** @return One or more mapped {@link Column#value()} names, spelled exactly as there. */
    String[] value();

    /**
     * @return An optional index name (up to 64 ASCII letters, digits or underscores, starting
     * with a letter or underscore). SQLite names must be unique across the database.
     * An empty name selects a stable name derived from the table and ordered columns.
     */
    String name() default "";

    /** Container for repeated {@link Unique} declarations. */
    @ApiStatus.Experimental
    @Target(ElementType.TYPE)
    @Retention(RetentionPolicy.RUNTIME)
    @interface List {
        /** @return The constraints declared on the entity. */
        Unique[] value();
    }
}
