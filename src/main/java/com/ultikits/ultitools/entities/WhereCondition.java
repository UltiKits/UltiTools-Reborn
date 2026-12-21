package com.ultikits.ultitools.entities;

import com.ultikits.ultitools.exceptions.DataAccessException;
import com.ultikits.ultitools.exceptions.ErrorCode;
import lombok.Builder;
import lombok.Getter;
import lombok.Setter;

/**
 * A comparison on a mapped column. As of 7.8.0, on non-key text columns mapped to {@code String},
 * built-in operators use {@code Number.toString()} for finite numbers and Gson's
 * serialized name for enums. Both signs of floating-point zero become {@code "0.0"}.
 * Pass the stored text directly to match a spelling such as {@code "007"}.
 * IDs use {@code toString()}. Columns declared as JSON retain their earlier bindings.
 * Database collations still apply.
 *
 * @author wisdomme
 * @version 1.0.0
 */
@Getter
@Setter
@Builder
public class WhereCondition {
    /**
     * Whether it is empty.
     */
    private boolean empty;
    /**
     * The field to query.
     */
    private String column;
    /**
     * The value to match.
     */
    private Object value;
    /**
     * The query operator.
     * <p>
     * Defaults to {@link Comparison#EQUAL} when omitted. An explicit null is invalid.
     */
    @Builder.Default
    private Comparison comparison = Comparison.EQUAL;

    WhereCondition(boolean empty, String column, Object value, Comparison comparison) {
        this.empty = empty;
        this.column = column;
        this.value = value;
        this.comparison = requireComparison(comparison);
    }

    public void setComparison(Comparison comparison) {
        this.comparison = requireComparison(comparison);
    }

    private static Comparison requireComparison(Comparison comparison) {
        if (comparison == null) {
            throw new DataAccessException(ErrorCode.DATA_ENTITY_INVALID,
                    "A WhereCondition comparison cannot be null. Omit it to use EQUAL.");
        }
        return comparison;
    }

    public static WhereCondition empty() {
        return WhereCondition.builder().empty(true).build();
    }

    /**
     * Returns a condition that matches {@code column} equal to {@code value}. A {@code null}
     * value means "unset" only in {@link com.ultikits.ultitools.interfaces.DataOperator#updateIf};
     * the query, page, existence and delete methods reject it.
     * @since 7.3.0
     */
    public static WhereCondition eq(String column, Object value) {
        return WhereCondition.builder().column(column).value(value).build();
    }

    /**
     * Returns a condition that matches a stored value greater than {@code value}.
     * <p>
     * For numeric fields, pass a number of the field's own type.
     * {@code "10"} is compared as text, not as ten, and MySQL then sorts it below {@code "2"} in a
     * default text column. See {@link Comparison#GREATER} for the precision each backend gives a
     * numeric field.
     * @since 7.3.0
     */
    public static WhereCondition gt(String column, Object value) {
        return WhereCondition.builder().column(column).comparison(Comparison.GREATER).value(value).build();
    }

    /**
     * Returns a condition that matches a stored value less than {@code value}. Follows the same
     * rules as {@link #gt(String, Object)}, including the "pass a number, not text" caveat, and the
     * typed-number rules of {@link Comparison#LESS}.
     * @since 7.3.0
     */
    public static WhereCondition lt(String column, Object value) {
        return WhereCondition.builder().column(column).comparison(Comparison.LESS).value(value).build();
    }

    /**
     * Returns a condition that matches text containing {@code value} literally.
     * @since 7.3.0
     */
    public static WhereCondition contains(String column, String value) {
        return WhereCondition.builder().column(column).comparison(Comparison.INCLUDE).value(value).build();
    }

    /**
     * Returns a condition that matches text starting with {@code value} literally.
     * @since 7.3.0
     */
    public static WhereCondition startsWith(String column, String value) {
        return WhereCondition.builder().column(column).comparison(Comparison.STARTSWITH).value(value).build();
    }

    /**
     * Returns a condition that matches text ending with {@code value} literally.
     * @since 7.3.0
     */
    public static WhereCondition endsWith(String column, String value) {
        return WhereCondition.builder().column(column).comparison(Comparison.ENDSWITH).value(value).build();
    }
}
