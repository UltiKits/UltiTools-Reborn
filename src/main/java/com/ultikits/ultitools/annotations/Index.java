package com.ultikits.ultitools.annotations;

import java.lang.annotation.ElementType;
import java.lang.annotation.Repeatable;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import org.jetbrains.annotations.ApiStatus;

/**
 * Requests a non-unique index on a {@link Table} entity for SQLite and MySQL.
 * The JSON backend ignores this annotation. Repeat it for multiple indexes.
 * Declare indexes directly on the {@code @Table} class. Subclasses do not inherit them.
 * Use {@code @Index("owner_id")} or {@code @Index(value = {"world", "owner_id"}, name = "by_world")}.
 * For uniqueness, keep using {@code UNIQUE} in {@link Column#type()}.
 * <p>
 * Creating missing indexes blocks the calling thread. Open at startup, outside transactions.
 * For numeric lookups on MySQL, declare a numeric column such as {@code @Column(value = "lvl", type = "INT")}.
 * Numeric comparisons on the default VARCHAR cannot use the index to locate rows.
 * If SQLite loses the caller's transaction, opening fails and the caller must abort the transaction.
 * Ordinary failures and conflicts produce warnings. Existing indexes are never replaced
 * or removed, even after the annotation is removed. MySQL must support indexing the full columns.
 *
 * @since 7.8.0
 */
@ApiStatus.Experimental
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Repeatable(Index.List.class)
public @interface Index {
    /** @return One or more mapped {@link Column#value()} names in index order. */
    String[] value();

    /**
     * @return An optional index name (up to 64 ASCII letters, digits or underscores, starting
     * with a letter or underscore). SQLite names must be unique across the database.
     * An empty name selects a stable name derived from the table and ordered columns.
     */
    String name() default "";

    /** Container for repeated {@link Index} declarations. */
    @ApiStatus.Experimental
    @Target(ElementType.TYPE)
    @Retention(RetentionPolicy.RUNTIME)
    @interface List {
        /** @return The indexes declared on the entity. */
        Index[] value();
    }
}
