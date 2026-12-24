package com.ultikits.ultitools.entities;

import java.util.Objects;

import com.ultikits.ultitools.exceptions.DataAccessException;
import com.ultikits.ultitools.exceptions.ErrorCode;
import com.ultikits.ultitools.interfaces.DataOperator;

/**
 * What {@link DataOperator#insertIfAbsent} did with a row.
 * <pre>{@code
 * InsertResult<Account> result = accounts.insertIfAbsent(account);
 * if (result.created()) {
 *     // this call stored the row; no other caller is told so
 * }
 * Account stored = result.row();   // throws if the outcome is UNKNOWN
 * }</pre>
 *
 * @param <T> the entity type
 * @since 7.10.0
 */
public final class InsertResult<T> {

    /**
     * What happened to the row.
     *
     * @since 7.10.0
     */
    public enum Outcome {
        /** This call stored the row. */
        CREATED,
        /** A row with this id was already stored. Nothing was written. */
        EXISTED,
        /**
         * The database connection was lost before the answer arrived, so the row may or may not
         * be stored, or may still be stored shortly. Read the row again before you act on it. A
         * row found then does not tell you whether this call or another one stored it.
         */
        UNKNOWN
    }

    private final Outcome outcome;
    private final T row;
    private final DataAccessException failure;

    private InsertResult(Outcome outcome, T row, DataAccessException failure) {
        this.outcome = outcome;
        this.row = row;
        this.failure = failure;
    }

    /**
     * A result for a row that this call stored. For implementations of {@link DataOperator}.
     *
     * @param row the entity that was stored
     * @param <T> the entity type
     * @return the result
     */
    public static <T> InsertResult<T> ofCreated(T row) {
        return new InsertResult<>(Outcome.CREATED, Objects.requireNonNull(row, "row"), null);
    }

    /**
     * A result for a row that was already stored. For implementations of {@link DataOperator}.
     *
     * @param row the row read from storage
     * @param <T> the entity type
     * @return the result
     */
    public static <T> InsertResult<T> ofExisting(T row) {
        return new InsertResult<>(Outcome.EXISTED, Objects.requireNonNull(row, "row"), null);
    }

    /**
     * A result for a write whose outcome is unknown. For implementations of {@link DataOperator}.
     *
     * @param failure what interrupted the write
     * @param <T>     the entity type
     * @return the result
     */
    public static <T> InsertResult<T> ofUnknown(DataAccessException failure) {
        return new InsertResult<>(Outcome.UNKNOWN, null, Objects.requireNonNull(failure, "failure"));
    }

    /**
     * What happened to the row.
     *
     * @return the outcome
     */
    public Outcome outcome() {
        return outcome;
    }

    /**
     * Whether this call stored the row. {@code false} covers both {@link Outcome#EXISTED} and
     * {@link Outcome#UNKNOWN}.
     *
     * @return {@code true} only for {@link Outcome#CREATED}
     */
    public boolean created() {
        return outcome == Outcome.CREATED;
    }

    /**
     * The stored row: the entity you passed if this call created it, otherwise a copy read from
     * storage.
     *
     * @return the row
     * @throws DataAccessException if the outcome is {@link Outcome#UNKNOWN}, with {@link #failure()}
     *         as its cause
     */
    public T row() {
        if (failure != null) {
            throw new DataAccessException(ErrorCode.DATA_OPERATION_FAILED,
                    "It is unknown whether the row was stored. Read it again before acting on it.", failure);
        }
        return row;
    }

    /**
     * What interrupted the write.
     *
     * @return the failure if the outcome is {@link Outcome#UNKNOWN}, otherwise {@code null}
     */
    public DataAccessException failure() {
        return failure;
    }

    @Override
    public String toString() {
        return "InsertResult[" + outcome + "]";
    }
}
