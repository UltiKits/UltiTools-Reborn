package com.ultikits.ultitools.testkit.data;

import java.sql.SQLException;

import org.jetbrains.annotations.ApiStatus;

import com.ultikits.ultitools.abstracts.data.BaseDataEntity;

/**
 * Makes a chosen write to the test's SQLite database fail once. Request it as a test or lifecycle method
 * parameter in an {@link com.ultikits.ultitools.testkit.UltiToolsTest} class.
 * <pre>{@code
 * faults.on(BackupMetadata.class).insert().failWith(StorageFaults.connectionLost());
 * // run the code under test, then check that the player still has the item
 * }</pre>
 * The database connection fails, not the {@code DataOperator}. The framework therefore reports the
 * failure as it does on a server, for example as a {@code DataAccessException}, or as
 * {@code UNKNOWN} from {@code insertIfAbsent}.
 *
 * <p>Each call to {@link Fault#failWith} or {@link Fault#applyThenFailWith} plans one failure for the next
 * matching write by any thread; plan two for two failures. Plans last until the end of the current test
 * method, or of the {@code @AfterAll} methods. If one is left over, the test or class fails, because the write it was meant to break never ran.
 *
 * <p>Only writes through a {@code DataOperator} are supported. Reads do not fail.
 *
 * @since 7.10.0
 */
@ApiStatus.Experimental
@ApiStatus.NonExtendable
public interface StorageFaults {
    /**
     * Selects the table of an entity in the database of the listed module or connected external plugin
     * that owns it. An entity class has only one owner, so the plugin need not be named.
     *
     * @param entity the entity class
     * @param <T> the entity type
     * @return the writes to choose from
     */
    <T extends BaseDataEntity<String>> Writes on(Class<T> entity);

    /**
     * A failure that the framework treats as a lost database connection, as with a remote MySQL server.
     * If it happens in a transaction, everything the transaction wrote is lost.
     *
     * @return a new exception with SQLState {@code 08006}. An error of the framework names it {@code PlannedConnectionLoss}
     */
    static SQLException connectionLost() {
        return new PlannedConnectionLoss();
    }

    /** The kinds of write to one table. */
    @ApiStatus.Experimental
    @ApiStatus.NonExtendable
    interface Writes {
        /** @return the next insert: {@code insert}, {@code insertIfAbsent} or the batch of {@code insertAll} */
        Fault insert();

        /** @return the next update, including those of {@code updateIf}, {@code modify} and {@code updateAll} */
        Fault update();

        /** @return the next delete */
        Fault delete();

        /**
         * Selects the commit of the next transaction that writes to this table: a
         * {@code @Transactional} method, {@code DataOperator.transaction} or {@code writeTransaction},
         * {@code insertAll}, {@code updateAll} or {@code Query.delete}. The caller gets a
         * {@link com.ultikits.ultitools.exceptions.CommitOutcomeUnknownException}. A single write outside a
         * transaction has no separate commit. Plan the failure before the transaction writes to the table.
         *
         * @return the commit
         */
        Fault commit();
    }

    /** What the chosen write does instead of succeeding. */
    @ApiStatus.Experimental
    @ApiStatus.NonExtendable
    interface Fault {
        /**
         * Fails without writing anything.
         *
         * <p>The framework leaves the text of a driver's exception out of its own, because such a text can
         * contain row values. Check the SQLState or error code of the first {@code SQLException} in the
         * {@code getCause()} chain instead. {@code commit()} is the exception: the cause of the
         * {@link com.ultikits.ultitools.exceptions.CommitOutcomeUnknownException} is {@code failure} itself,
         * with its message.
         *
         * @param failure what the database driver throws
         */
        void failWith(SQLException failure);

        /**
         * Performs the write and still fails, as when the answer of the database is lost. If the database
         * refuses the write, for example because the id exists, the planned failure hides that too.
         *
         * <p>For {@code insert()}, {@code update()} and {@code delete()} this waits for a write outside
         * a transaction. Inside one only the commit stores anything, so use {@code commit()} there.
         *
         * @param failure what the database driver throws
         */
        void applyThenFailWith(SQLException failure);
    }
}
