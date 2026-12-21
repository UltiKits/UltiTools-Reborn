package com.ultikits.ultitools.interfaces;

import java.util.Collection;
import java.util.List;

import com.ultikits.ultitools.abstracts.data.BaseDataEntity;

/**
 * Fluent query builder for data entities.
 * Provides a readable DSL for filtering, ordering, and paginating results.
 * <p>
 * As of 7.8.0, the built-in operators compare finite numbers and enum constants
 * against non-key text columns mapped to String using {@code Number.toString()}
 * and Gson's serialized names. IDs use {@code toString()}. Columns declared as
 * JSON retain their earlier bindings.
 * Both signs of floating-point zero become {@code "0.0"}.
 * This includes values in {@link #in(Collection)} and filters used by {@link #delete()}.
 * Equality uses the backend's comparison rules. In-memory filters compare strings in Java.
 *
 * <p>Usage example:
 * <pre>{@code
 * HomeEntity home = plugin.getDataOperator(HomeEntity.class)
 *     .query()
 *     .where("playerId").eq(uuid)
 *     .and("name").eq("base")
 *     .first();
 * }</pre>
 *
 * @param <T> the entity type
 */
public interface Query<T extends BaseDataEntity<String>> {

    // === Conditions ===

    /**
     * Start a where condition on a column.
     *
     * @param column the column name
     * @return this query for chaining
     */
    Query<T> where(String column);

    /**
     * Add an AND condition on a column.
     *
     * @param column the column name
     * @return this query for chaining
     */
    Query<T> and(String column);

    // === Operators (called after where/and) ===

    /**
     * Equal to.
     *
     * @param value the value to compare
     * @return this query for chaining
     */
    Query<T> eq(Object value);

    /**
     * Not equal to. On a String field, a UUID operand also compares as its text.
     *
     * @param value the value to compare
     * @return this query for chaining
     */
    Query<T> ne(Object value);

    /**
     * Greater than.
     *
     * @param value the value to compare
     * @return this query for chaining
     */
    Query<T> gt(Object value);

    /**
     * Less than.
     *
     * @param value the value to compare
     * @return this query for chaining
     */
    Query<T> lt(Object value);

    /**
     * Greater than or equal to.
     *
     * @param value the value to compare
     * @return this query for chaining
     */
    Query<T> gte(Object value);

    /**
     * Less than or equal to.
     *
     * @param value the value to compare
     * @return this query for chaining
     */
    Query<T> lte(Object value);

    /**
     * Matches the entire non-null value for reads and deletes. {@code %} matches zero or
     * more characters and {@code _} matches exactly one, including line breaks. All other
     * characters are literal, including backslashes.
     * <p>
     * JSON, SQLite and MySQL all apply this filter in memory. Only ASCII letters ignore
     * case, regardless of database collation.
     *
     * @param pattern the LIKE pattern
     * @return this query for chaining
     */
    Query<T> like(String pattern);

    /**
     * Value is in the given collection. On a String field, UUID elements also compare as text.
     *
     * @param values the collection of allowed values
     * @return this query for chaining
     */
    Query<T> in(Collection<?> values);

    // === Ordering ===

    /**
     * Order results by column ascending.
     *
     * @param column the column to order by
     * @return this query for chaining
     */
    Query<T> orderBy(String column);

    /**
     * Order results by column descending.
     *
     * @param column the column to order by
     * @return this query for chaining
     */
    Query<T> orderByDesc(String column);

    // === Pagination ===

    /**
     * Limit the number of results.
     *
     * @param count the maximum number of results
     * @return this query for chaining
     */
    Query<T> limit(int count);

    /**
     * Skip a number of results.
     *
     * @param start the number of results to skip
     * @return this query for chaining
     */
    Query<T> offset(int start);

    // === Terminal operations ===

    /**
     * Execute the query and return all matching results.
     *
     * @return list of matching entities
     */
    List<T> list();

    /**
     * Execute the query and return the first matching result, or null if none.
     * This narrows the builder's limit to at most one. On SQLite and MySQL, an
     * unordered query with no filters or only equality filters loads only the
     * returned entity and calls its {@code onLoad()} once.
     *
     * @return the first matching entity, or null
     */
    T first();

    /**
     * Check if any results match the query.
     *
     * @return true if at least one result exists
     */
    boolean exists();

    /**
     * Count matching results after applying the offset and limit. On SQLite and
     * MySQL, unordered queries with no filters or only equality filters count
     * without calling {@code onLoad()}. Use {@link #list()} to load the candidates.
     *
     * @return the count of matching results
     */
    long count();

    /**
     * Delete matching results. At least one complete predicate is required.
     * Ordering, limits and offsets alone do not qualify.
     * <p>
     * With the built-in JDBC managers and no active transaction, SQLite and MySQL
     * select and validate all IDs before starting batches of up to 100 IDs.
     * Each batch locks before reading rows for {@code onDelete()}. A delete or hook failure
     * rolls back the current batch. Earlier commits remain in effect. Use an
     * explicit transaction for all-or-nothing deletion.
     *
     * Each delete checks the current elements of {@link #in(Collection)} along with
     * the other comparison values. In-memory reads and sorting keep their usual numeric order.
     *
     * @return the count of deleted rows
     * @throws com.ultikits.ultitools.exceptions.DataAccessException with {@code DATA_ENTITY_INVALID}
     *         before reading any rows if a comparison value is a non-finite {@link Float} or
     *         {@link Double} (NaN or either infinity), or if the filter is missing or incomplete.
     *         A matched row with a null id is rejected before deletion.
     */
    int delete();
}
