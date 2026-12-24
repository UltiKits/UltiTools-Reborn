package com.ultikits.ultitools.exceptions;

import java.util.List;

import com.ultikits.ultitools.annotations.Unique;

/**
 * Thrown when a write is refused because another row already has the same values in columns that
 * must be unique. The refused row was not stored or changed.
 * <pre>{@code
 * try {
 *     blocks.insert(block);
 * } catch (UniqueConstraintException e) {
 *     // the player was already blocked
 * }
 * }</pre>
 * Its error code is {@link ErrorCode#DATA_OPERATION_FAILED}, as for other refused writes, so code
 * that already catches {@link DataAccessException} keeps working.
 *
 * @since 7.10.0
 */
public class UniqueConstraintException extends DataAccessException {
    private static final long serialVersionUID = 1L;

    private final List<String> columns;

    /**
     * Creates the exception. Implementations of
     * {@link com.ultikits.ultitools.interfaces.DataOperator} can throw it too.
     *
     * @param message what was refused
     * @param columns the columns whose values must be unique, or an empty list if not known
     * @param cause   the failure the database reported, or {@code null}
     */
    public UniqueConstraintException(String message, List<String> columns, Throwable cause) {
        super(ErrorCode.DATA_OPERATION_FAILED, message, cause);
        this.columns = List.copyOf(columns);
    }

    /**
     * The columns of the constraint that refused the write.
     *
     * @return the columns as listed in {@link Unique#value()}, {@code id} for the primary key, or an
     *         empty list for a constraint that was declared in another way, such as {@code UNIQUE}
     *         in a column type
     */
    public List<String> columns() {
        return columns;
    }
}
