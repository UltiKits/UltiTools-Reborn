package com.ultikits.ultitools.entities;

import lombok.Builder;
import lombok.Getter;
import lombok.Setter;

/**
 * Condition class.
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
     * Always non-null: {@code @Builder.Default} guarantees {@link Comparison#EQUAL} when the
     * builder does not set it explicitly, so no relational WHERE builder has to null-check this
     * field before mapping it to a SQL operator.
     */
    @Builder.Default
    private Comparison comparison = Comparison.EQUAL;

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
     * The value must be of the column's own type, and a number must be passed as a number:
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
