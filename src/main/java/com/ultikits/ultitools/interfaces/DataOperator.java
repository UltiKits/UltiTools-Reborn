package com.ultikits.ultitools.interfaces;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.function.Predicate;

import org.jetbrains.annotations.ApiStatus;

import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.entities.InsertResult;
import com.ultikits.ultitools.entities.ModifyResult;
import com.ultikits.ultitools.entities.WhereCondition;
import com.ultikits.ultitools.exceptions.DataAccessException;
import com.ultikits.ultitools.exceptions.ErrorCode;
import com.ultikits.ultitools.interfaces.impl.data.QueryImpl;

/**
 * Data operation interface.
 * <p>
 * On SQLite and MySQL, entity updates and existence checks use the key read or inserted
 * for this instance in the same data source and table. Query deletes use the key read
 * before {@code onLoad()}. A stored null key prevents updates and query deletes even
 * if the getter returns another key. Rolling back an insert through the framework restores
 * the previous binding. Unbound instances use {@code getId()}. Explicit id arguments
 * select the supplied key.
 *
 * @param <T> Data type inherited from BaseDataEntity
 */
public interface DataOperator<T extends BaseDataEntity<String>> {

    enum LikeType {
        START, END, CONTAINS
    }

    /**
     * Check if the data record exists.
     *
     * @param object Data record entity
     * @return Whether the record exists
     */
    boolean exist(T object);

    /**
     * Check if the data record exists.
     *
     * @param whereConditions Conditions
     * @return Whether the record exists
     */
    boolean exist(WhereCondition... whereConditions);

    /**
     * Get data record by ID.
     *
     * @param id Record ID
     * @return Data record
     */
    T getById(Object id);

    /**
     * Returns the record with the given identifier, or empty when none exists.
     * Shorthand for {@code Optional.ofNullable(getById(id))}.
     *
     * @param id Record ID
     * @return the record, or empty
     * @since 7.3.0
     */
    default Optional<T> findById(Object id) {
        return Optional.ofNullable(getById(id));
    }

    /**
     * Returns the ids of rows that exist in storage but could not be read when this operator
     * loaded them. Reads and queries skip these rows as if they did not exist, so check this set
     * before creating a row because none was found. If you look rows up by a column other than the
     * id, any entry here may be the row you are looking for. The set holds string ids: compare
     * with {@code id.toString()} if your id is another type, such as a {@link java.util.UUID}.
     * <p>
     * The JSON backend reports each {@code <id>.json} file it could not read as the entity. It
     * loads a table once, when its operator is first obtained, so an id stays listed until the
     * file is repaired or moved away and the server restarts, or until another entity class of the
     * same table, such as the one of a module copy that replaces this one, repairs or deletes the
     * row. Inserts under a listed id are refused with a {@link DataAccessException}, and deletes
     * leave its file in place.
     * <p>
     * SQLite, MySQL and third-party operators that do not override this method always return an
     * empty set. An empty set from them does not mean that every row was readable.
     *
     * @return an immutable set of ids, empty if there are none or the backend does not track them
     * @since 7.9.0
     */
    @ApiStatus.Experimental
    default Set<String> unreadableIds() {
        return Set.of();
    }

    /**
     * Get all data record.
     *
     * @return Data record list
     */
    List<T> getAll();

    /**
     * Get all data record by conditions.
     *
     * @param whereConditions Conditions
     * @return Data record list
     */
    List<T> getAll(WhereCondition... whereConditions);

    /**
     * Pattern query on one column: finds rows whose value at {@code column} starts with
     * ({@link LikeType#START}), ends with ({@link LikeType#END}) or contains
     * ({@link LikeType#CONTAINS}) {@code value}.
     * <p>
     * The built-in backends interpret the arguments differently. This describes their current
     * behaviour, not a cross-backend contract.
     * <ul>
     *   <li>SQLite and MySQL bind {@code value%}, {@code %value} or {@code %value%} to SQL
     *       {@code LIKE} without an {@code ESCAPE} clause, so {@code %} and {@code _} in {@code value}
     *       act as wildcards under the database's rules, and letter case follows the database.
     *       MySQL normally treats backslash as the pattern escape (unless disabled by SQL mode);
     *       SQLite treats it as literal when there is no {@code ESCAPE} clause.
     *       {@code column} is put into the SQL as given, without checking the entity's
     *       {@code @Column} mappings: pass only a column name fixed by your code, never user input.
     *       A name the database rejects throws {@link DataAccessException} with
     *       {@link ErrorCode#DATA_OPERATION_FAILED}.</li>
     *   <li>JSON resolves a mapped column name or a dot-separated field path, turns each non-null
     *       value into text with {@code toString()} after a Gson round trip (an integer {@code 15}
     *       is matched as {@code 15.0}), skips rows without a value there, and compares with
     *       {@link String#startsWith(String)}, {@link String#endsWith(String)} or
     *       {@link String#contains(CharSequence)}. Matching is case-sensitive, and {@code %} and
     *       {@code _} are ordinary characters.</li>
     * </ul>
     * Do not pass {@code null} for {@code value} or {@code likeType}: SQL turns a {@code null} value
     * into the text {@code null}, and a {@code null} {@code likeType} throws {@link NullPointerException}
     * on SQL. JSON throws it for either null argument once a row has a value at {@code column}.
     * For a literal prefix, suffix or substring match, use a {@link WhereCondition} with
     * {@link com.ultikits.ultitools.entities.Comparison#STARTSWITH},
     * {@link com.ultikits.ultitools.entities.Comparison#ENDSWITH} or
     * {@link com.ultikits.ultitools.entities.Comparison#INCLUDE}.
     *
     * @param column   the column name, or on JSON a mapped column name or field path
     * @param value    the text to match
     * @param likeType where {@code value} must occur
     * @return detached copies of the matching rows
     */
    List<T> getLike(String column, String value, LikeType likeType);

    /**
     * Get data record by page.
     *
     * @param page            Page number
     * @param size            Page size
     * @param whereConditions Conditions
     * @return Data record list
     */
    List<T> page(int page, int size, WhereCondition... whereConditions);

    /**
     * Goes through the whole table in batches of at most {@code size} rows, ordered by primary key,
     * until every row was visited or {@code action} returns {@code false}. Use it for work such as
     * interest, leaderboards or deleting expired rows, where {@link #page} can miss or repeat rows
     * and {@link #getAll()} loads the table at once.
     * <pre>{@code
     * accounts.forEachBatch(128, batch -> {
     *     for (Account account : batch) {
     *         if (account.isExpired()) {
     *             accounts.delById(account.getId());
     *         }
     *     }
     *     return true; // false stops early
     * });
     * }</pre>
     * The action can read, update and delete rows of this table. No batch is empty, so an empty
     * table never calls it. Everything runs on the calling thread, so do not call this on the server
     * thread. {@code onLoad()} fires once per row, and an exception from the action ends the call.
     * <p>
     * <b>This is not a consistent snapshot.</b> Each batch shows the rows as they were when it was
     * read. A row that exists for the whole call is visited exactly once. A row inserted or deleted
     * meanwhile may or may not be visited. Another writer can change a row after its batch was read,
     * so write back with {@link #updateIf} or change single columns.
     * <p>
     * SQLite and MySQL use no connection while the action runs. Inside an active transaction they
     * read through that transaction and keep its connection and locks until it ends, so prefer to
     * open a short transaction inside the action. The order is the one the storage gives ids: the
     * column's collation on SQLite and MySQL, {@link String#compareTo(String)} on JSON.
     * <p>
     * This default, used only by a third-party operator that does not override it, calls
     * {@link #getAll()} once and splits the result, so it does not limit memory use.
     *
     * @param size   the largest number of rows in one batch, at least 1
     * @param action receives each batch as a list it may change, and returns whether to continue
     * @throws IllegalArgumentException if {@code size} is less than 1
     * @throws DataAccessException if a read fails, or, before the first batch, if a SQLite row has
     *         no id. Opening such a table logs a warning that counts those rows
     * @since 7.10.0
     */
    default void forEachBatch(int size, Predicate<? super List<T>> action) {
        if (size < 1) {
            throw new IllegalArgumentException("Batch size must be at least 1: " + size);
        }
        Objects.requireNonNull(action, "action");
        List<T> rows = new ArrayList<>(getAll());
        if (rows.stream().anyMatch(row -> row.getId() == null)) {
            throw new DataAccessException(ErrorCode.DATA_ENTITY_INVALID,
                    "Cannot go through the rows in batches: one of them has no id.");
        }
        rows.sort(Comparator.comparing(BaseDataEntity::getId));
        for (int start = 0; start < rows.size(); start += size) {
            // Compare by subtraction: start + size can overflow.
            int end = size < rows.size() - start ? start + size : rows.size();
            if (!action.test(new ArrayList<>(rows.subList(start, end))) || end == rows.size()) {
                return;
            }
        }
    }

    /**
     * Insert data record. Use a new instance to insert a copy under a different key.
     * SQLite and MySQL reject reuse of a loaded instance under a different key.
     *
     * @param obj Data record
     */
    void insert(T obj);

    /**
     * Stores {@code entity} unless a row with its id is already stored, and reports which of the
     * two happened. When several callers insert the same id at once, exactly one of them gets
     * {@link InsertResult#created()}, also across servers sharing one MySQL database. Only the id
     * decides. A conflict in {@link com.ultikits.ultitools.annotations.Unique @Unique} columns throws
     * {@link com.ultikits.ultitools.exceptions.UniqueConstraintException}, as it does on {@link #insert}.
     * <p>
     * As with {@link #insert}, an entity without an id gets a random one, and {@code onCreate()}
     * runs on it before the check, whether or not the row is then stored. {@code onLoad()} runs on
     * a row that was already stored.
     * <p>
     * <b>Lost connection.</b> If the database connection breaks before the answer arrives, the
     * outcome is {@link InsertResult.Outcome#UNKNOWN} instead of an exception. This applies outside
     * a transaction, on MySQL. Every other failure throws, and then this call stored nothing.
     * <p>
     * <b>Inside a transaction</b> the outcome is never {@code UNKNOWN}: a lost connection throws, so
     * that the transaction rolls back. {@code created()} becomes final only when the transaction
     * commits. If the commit itself fails, see {@link #transaction(Callable)}. On MySQL the call
     * reads the latest committed row, which earlier reads of the same transaction may not show.
     * MySQL also locks an existing row until the transaction ends. If two transactions find the same
     * row and then both write it, one of them fails with a deadlock and throws. Let that exception
     * leave the transaction, and then run all of it again.
     *
     * @param entity the row to store, subject to the same key rules as {@link #insert}
     * @return whether the row was created or existed, and the stored row
     * @throws DataAccessException if the write fails for any reason other than an existing id or a
     *         lost connection
     * @throws UnsupportedOperationException if this implementation does not provide it. This is the
     *         default, so a third-party implementation never reports a guess
     * @since 7.10.0
     */
    default InsertResult<T> insertIfAbsent(T entity) {
        throw new UnsupportedOperationException(getClass().getName()
                + " does not implement DataOperator#insertIfAbsent.");
    }

    /**
     * Delete data record by conditions.
     * <p>
     * Since 6.3.0, a call with no conditions (a {@code null} or zero-length
     * {@code whereConditions}) is rejected with a {@code DataAccessException} instead of
     * deleting every row of the table — this is a behavioral change with no migration period
     * (COMPATIBILITY.md's security-fix channel).
     *
     * @param whereConditions Conditions
     */
    void del(WhereCondition... whereConditions);

    /**
     * Delete data record by ID.
     *
     * @param id Record ID
     */
    void delById(Object id);

    /**
     * {@link #delById(Object)}, reporting whether it removed a row. When several callers delete the
     * same row at once, only the one that removed it gets {@code true}. Inside a transaction the
     * removal becomes final when the transaction commits.
     * <p>
     * The framework's operators use the backend's own count. This default, which a third-party
     * implementation inherits unless it overrides it, checks that the row exists before
     * {@code delById} and is gone after it, so two callers can both get {@code true}.
     *
     * @param id Record ID
     * @return {@code true} if this call removed the row, {@code false} if no row had that id
     * @throws DataAccessException if {@code id} is {@code null}, or the delete fails
     * @since 7.10.0
     */
    default boolean deleteById(Object id) {
        if (id == null) {
            throw new DataAccessException(ErrorCode.DATA_ENTITY_INVALID,
                    "Refusing to delete a row by a null id: no row can be addressed by it.");
        }
        WhereCondition byId = WhereCondition.builder().column("id").value(id).build();
        boolean presentBefore = exist(byId);
        delById(id);
        return presentBefore && !exist(byId);
    }

    /**
     * Update one non-key field of one record. To change the primary key, choose an unused ID,
     * insert the new row and confirm the insert succeeded before deleting the old one.
     * JSON silently ignores duplicate IDs, so a normal return alone does not confirm success.
     * <p>
     * As of 7.8.0, on text columns mapped to {@code String}, the built-in operators write finite numbers
     * and enums in the same text form used by {@link WhereCondition}. Existing data is unchanged.
     * As of 7.14.1, they refuse a value that could not be read back into the field.
     *
     * @param column Column name
     * @param value  New value
     * @param id     Record ID
     * @throws DataAccessException if the column targets the primary key
     */
    void update(String column, Object value, Object id);

    /**
     * {@link #update(String, Object, Object)}, returning how many rows it wrote. Unlike
     * {@link #updateCounted(BaseDataEntity)} it leaves every other column alone, so it cannot put
     * back an old value of a column that someone else just changed.
     * <p>
     * A row that already holds {@code value} counts as written. When no row has the id, nothing is
     * written, one WARNING is logged and {@code 0} is returned.
     * <p>
     * The framework's operators use the backend's own count. This default, which a third-party
     * implementation inherits unless it overrides it, checks with {@link #exist(WhereCondition...)}
     * whether the row exists and then calls {@code update}, so it reports {@code 1} if another
     * writer deletes the row in between.
     *
     * @param column Column name
     * @param value  New value
     * @param id     Record ID
     * @return the number of rows written: {@code 1}, or {@code 0} when no row has that id
     * @throws DataAccessException if {@code id} is {@code null}, the column targets the primary key,
     *         or the write fails
     * @since 7.10.0
     */
    default int updateCounted(String column, Object value, Object id) {
        if (id == null) {
            throw new DataAccessException(ErrorCode.DATA_ENTITY_INVALID,
                    "Refusing to update a row by a null id: no row can be addressed by it.");
        }
        if (!exist(WhereCondition.builder().column("id").value(id).build())) {
            return 0;
        }
        update(column, value, id);
        return 1;
    }

    /**
     * Writes every mapped column. A stale entity can overwrite another writer's changes.
     * If another writer may change this row, use {@link #modify(Object, Predicate)}.
     * To change one column, use {@link #update(String, Object, Object) update(column, value, id)}.
     * <p>
     * As of 7.14.1, the built-in operators keep a stored enum name that the class does not declare while
     * the field is null. To clear it, use {@link #update(String, Object, Object)} with null and read the entity again.
     *
     * @param obj Data record
     * @throws IllegalAccessException Please refer{@link IllegalAccessException}
     */
    void update(T obj) throws IllegalAccessException;

    /**
     * Counted update: {@link #update(BaseDataEntity)}, returning how many rows it wrote, so the
     * caller can tell that nothing was written (#558).
     * <p>
     * An update by a non-null id that matches no row writes nothing on every backend: SQLite,
     * MySQL and JSON each log one WARNING naming the table and the id, and return normally.
     * {@code update(T)} gives the caller no way to see that; this method returns {@code 0}
     * instead of {@code 1}. Use it wherever "the row was gone" must be treated as a failure --
     * for example a write that credits an account that another server has just removed. For a
     * write that should apply only while the stored row still has the values you read, use
     * {@link #updateIf} instead.
     * <p>
     * The framework's operators return the backend's own affected-row count. This default, which
     * a third-party implementation inherits unless it overrides it, checks with
     * {@link #exist(WhereCondition...)} whether a row with the entity's id exists, returns
     * {@code 0} without writing if it does not, and otherwise calls {@code update(T)} and returns
     * {@code 1}. It cannot see what that {@code update} wrote, so one case remains in which it
     * reports {@code 1} although nothing was written: another writer deleting the row during that
     * one call.
     *
     * @param entity the new state of the row addressed by its effective id
     * @return the number of rows written: {@code 1}, or {@code 0} when no row has that id
     * @throws DataAccessException if the effective id is {@code null}, or the write fails
     * @since 6.3.0
     */
    default int updateCounted(T entity) {
        Object id = entity.getId();
        if (id == null) {
            throw new DataAccessException(ErrorCode.DATA_ENTITY_INVALID,
                    "Refusing to update a " + entity.getClass().getName() + " by a null id: no row can be addressed by it.");
        }
        if (!exist(WhereCondition.builder().column("id").value(id).build())) {
            return 0;
        }
        try {
            update(entity);
        } catch (IllegalAccessException e) {
            throw new DataAccessException(ErrorCode.DATA_ENTITY_INVALID, "Failed to access entity fields", e);
        }
        return 1;
    }

    /**
     * Conditional update: writes {@code entity} over the stored row with the same id only if
     * that row still matches every one of {@code expected}, and reports whether it did (#543).
     * <p>
     * The check and the write are one step: on SQLite and MySQL a single
     * {@code UPDATE ... WHERE id = ? AND <expected>} whose affected-row count decides the result,
     * so it holds across servers sharing one database; on the JSON backend the check and the write
     * run under the operator's own lock (a JSON store is local to one server). The conditions mean
     * exactly what they mean in {@link #getAll(WhereCondition...)} on the same backend, values are
     * bound as parameters, and a condition whose {@code isEmpty()} is true is ignored.
     * <p>
     * Typical use is compare-and-set: read a row, compute the new state, and write it conditioned
     * on the value that was read; if another writer changed the row in between, nothing is
     * written and {@code false} comes back, so the caller re-reads and decides again rather than
     * writing on top. For example, a wallet merge can condition its update on the
     * balance it read:
     * <pre>{@code
     * Account read = accounts.getById(id);
     * double seen = read.getBalance();
     * read.setBalance(seen + amount);
     * if (!accounts.updateIf(read, WhereCondition.builder().column("balance").value(seen).build())) {
     *     // someone else wrote first: re-read and decide again
     * }
     * }</pre>
     * Like {@link #update(BaseDataEntity)}, every mapped field of {@code entity} is written, and
     * {@code onUpdate()} fires on {@code entity} before the fields are read, whether or not the
     * write then applies.
     * <p>
     * <b>A {@code null} expected value means {@code IS NULL}</b> under the default
     * {@link com.ultikits.ultitools.entities.Comparison#EQUAL} comparison: the condition holds only
     * while the stored column is unset -- on SQLite and MySQL {@code <column> IS NULL} inside the
     * same single statement, on JSON an entry whose field is absent or JSON null. A compare-and-set
     * against a column that was unset when it was read therefore misses, and keeps the value, when
     * another writer filled the column in between. This meaning belongs to {@code updateIf} alone:
     * {@link #getAll(WhereCondition...)}, {@link #exist(WhereCondition...)},
     * {@link #del(WhereCondition...)} and {@link #page(int, int, WhereCondition...)} refuse a
     * {@code null} condition value with a {@code DataAccessException} as of 6.4.0, as they refuse an
     * infinite or NaN {@code Double} or {@code Float} value, which {@code updateIf} refuses too. (6.3.0 snapshots published before this
     * change refused a {@code null} expected value; no release did.)
     *
     * @param entity   the new state of the row addressed by its effective id
     * @param expected the conditions the stored row must still meet
     * @return {@code true} if the row matched and was written; {@code false} if no row with that
     *         id matched every condition, in which case nothing was written
     * @throws com.ultikits.ultitools.exceptions.DataAccessException if the effective id is
     *         {@code null}, a condition is {@code null}, a condition names a column the entity does
     *         not map with {@code @Column} (also when its value is {@code null}), or a condition's
     *         value is {@code null} under a comparison other than {@code EQUAL} (only {@code EQUAL}
     *         gives {@code null} a meaning; under any other the write could never apply) or is an
     *         infinite or NaN {@code Double} or {@code Float} (as of 6.4.0) -- on every
     *         backend, so a misspelt column cannot turn a retry loop into an endless one
     * @throws UnsupportedOperationException if this implementation does not provide conditional
     *         writes -- the default, so a third-party implementation is never silently
     *         unconditional
     * @since 6.3.0
     */
    default boolean updateIf(T entity, WhereCondition... expected) {
        throw new UnsupportedOperationException(getClass().getName()
                + " does not implement DataOperator#updateIf, so it cannot perform a conditional write.");
    }

    /**
     * Reads one row, lets {@code change} edit it, and writes it only if no other writer changed any
     * mapped column in between. After such a conflict it reads the row again and calls
     * {@code change} again.
     * <pre>{@code
     * ModifyResult result = accounts.modify(id, row -> {
     *     if (row.getCash() < amount) {
     *         return false; // nothing to write
     *     }
     *     row.setCash(row.getCash() - amount);
     *     return true;
     * });
     * if (result == ModifyResult.WRITTEN) {
     *     // hand out the item here, not inside the function
     * }
     * }</pre>
     * <b>The function can run more than once, and a run can be thrown away.</b> Only read and edit
     * the row it receives. Do not send messages, move items, call other services or write other rows
     * in it: do that after this method returns, depending on the result. A value the function hands
     * out, for example through an array, must be set on every run.
     * <p>
     * Unlike {@link #updateIf}, there are no conditions to list: every column mapped with
     * {@code @Column} is compared with the value that was read, text by its exact characters. On
     * SQLite and MySQL the comparison and the write are one statement, so this also holds between
     * servers that share a database. On JSON they run under the table's lock.
     * {@code onLoad()} runs after each read and {@code onUpdate()} before each write. The row keeps
     * its id even if the function sets another one.
     * <p>
     * <b>Attempts.</b> Outside a transaction the built-in operators make up to 10 attempts without
     * waiting in between, then return {@link ModifyResult#CONTENDED}. Inside an active transaction
     * they make one, because a second read there can return the same old values.
     * {@code CONTENDED} is a result, not an exception, so a transaction that then returns normally
     * still commits everything it wrote before. To start over, throw an exception so that the
     * transaction rolls back, and then run all of it again.
     * <p>
     * SQLite locks the whole database file. Inside a transaction there, {@code CONTENDED} can
     * also mean that another connection has written a different row since the transaction's first
     * read, or is writing one now. Later writes in that transaction can then fail too.
     * {@link #writeTransaction(Callable)} prevents this, because it holds the write lock from the
     * start.
     * <p>
     * <b>Columns that cannot be compared.</b> A MySQL {@code FLOAT} column does not reliably compare
     * equal to the value it returned, so on a table where a mapped column is a {@code FLOAT} this
     * method throws before it calls the function. Use {@code DOUBLE} or {@code DECIMAL}. If any
     * other stored value turns out not to equal what was read from it, this method throws and names
     * the column instead of retrying. In both cases nothing was written.
     *
     * @param id     the id of the row
     * @param change edits the row it receives, and returns {@code true} to write it or
     *               {@code false} to leave the stored row as it is
     * @return what happened; never {@code null}
     * @throws DataAccessException if {@code id} is {@code null}, a column cannot be compared, or the
     *         storage fails. If the connection breaks during the write, the row may or may not have
     *         been written. Whatever {@code change} throws reaches the caller unchanged, with nothing
     *         written
     * @throws UnsupportedOperationException if this implementation does not provide this method, which
     *         is the default for third-party operators
     * @since 7.10.0
     */
    default ModifyResult modify(Object id, Predicate<? super T> change) {
        throw new UnsupportedOperationException(getClass().getName()
                + " does not implement DataOperator#modify, so it cannot protect the row from other writers.");
    }

    /**
     * Returns a new fluent query builder for this data operator.
     *
     * @return a new Query builder
     */
    default Query<T> query() {
        return new QueryImpl<>(this);
    }

    /**
     * Execute operations within a transaction. All operations commit together
     * or roll back on exception.
     * <p>
     * Every backend this framework ships (SQLite, MySQL, JSON) runs the action in a
     * transaction: it joins the transaction already active on the calling thread, if any,
     * and any {@link Throwable} the action throws rolls it back and is rethrown. SQLite and
     * MySQL use a database transaction. On JSON, the action's writes are staged until commit
     * and are invisible to other threads until then; the commit applies them together, so
     * other threads see all of them at once; a rollback discards them.
     * <p>
     * On JSON, a transaction this method begins locks each table at its first read or write and
     * holds the lock until it commits or rolls back, so a read-modify-write inside the action
     * cannot lose an update, as in 6.2.5, where each JSON {@code transaction(...)} callback ran
     * alone per operator. A read inside the action can therefore wait for another transaction
     * that holds the table: at most 5 seconds, then it fails with a
     * {@link com.ultikits.ultitools.exceptions.DataAccessException} and the transaction rolls
     * back. A call that joins an active transaction keeps that transaction's isolation: inside a
     * {@code @Transactional} method at the default isolation, JSON reads take no table lock.
     * <p>
     * When the commit itself fails: on SQLite and MySQL, this method throws
     * {@link com.ultikits.ultitools.exceptions.CommitOutcomeUnknownException} as of 7.10.0. Whether
     * the database stored the transaction is then unknown, and nothing is retried, so code that must not apply a
     * write twice re-reads the data, or uses {@link #updateIf}, before trying again. On JSON a
     * failed commit commits nothing. An
     * {@link com.ultikits.ultitools.exceptions.UnexpectedRollbackException} from the commit means
     * the transaction was rolled back, none of its writes stored, on every backend.
     * <p>
     * On SQLite, an action that reads first and writes later can fail at its first write, without
     * waiting, because another connection wrote in between or holds the write lock. If that write is
     * a {@link #modify}, it returns {@link ModifyResult#CONTENDED} instead of throwing. Use
     * {@link #writeTransaction(Callable)} for such an action.
     * <p>
     * This default implementation, used only by a third-party operator that does not override
     * it, runs the action directly without a transaction.
     *
     * @param action the operations to execute
     * @param <R> the return type
     * @return the result of the action
     * @throws Exception if the action fails
     */
    default <R> R transaction(Callable<R> action) throws Exception {
        return action.call();
    }

    /**
     * Execute operations within a transaction (void variant), with the same guarantees as
     * {@link #transaction(Callable)} on every shipped backend, including the JSON backend's table
     * lock at the first read of a transaction this method begins. The same commit outcomes apply:
     * see {@link #transaction(Callable)}.
     * <p>
     * This default implementation, used only by a third-party operator that does not override
     * it, runs the action directly without a transaction.
     *
     * @param action the operations to execute
     */
    default void transaction(Runnable action) {
        action.run();
    }

    /**
     * Runs an action that reads and then writes in a transaction that, on SQLite, takes the write
     * lock before the action starts. Use it instead of {@link #transaction(Callable)} when a write
     * depends on something the action has read.
     * <pre>{@code
     * boolean paid = accounts.writeTransaction(() -> {
     *     Account account = accounts.getById(id);
     *     if (account == null || account.getCash() < price) {
     *         return false;
     *     }
     *     account.setCash(account.getCash() - price);
     *     accounts.update(account);
     *     return true;
     * });
     * }</pre>
     * Commit, rollback and exceptions work as in {@link #transaction(Callable)}. What the lock covers
     * depends on the backend:
     * <ul>
     *   <li><b>SQLite:</b> one write transaction at a time per database file, so nothing the action
     *       reads can change before it commits, and none of its writes fails because another
     *       connection wrote first. If another writer holds the lock, this method waits within the
     *       connection's busy timeout (3 seconds by default). After that it throws a
     *       {@link DataAccessException} ({@link ErrorCode#TRANSACTION_FAILED}) and the action has not
     *       run. Until this transaction ends, writes outside a transaction and other
     *       {@code writeTransaction} calls wait the same way, also for other tables. An ordinary
     *       {@code transaction} or {@code @Transactional} method that has already read something
     *       does not wait: its first write fails at once, so use this method there too. In
     *       write-ahead logging (WAL) mode, reads do not wait for the lock. They can wait for a
     *       connection, because each waiting writer uses one of the ten for that file.</li>
     *   <li><b>MySQL:</b> the same as {@link #transaction(Callable)}. <b>Nothing is locked at the
     *       start</b>, and ordinary reads lock nothing, so another thread or server can change a row
     *       between the action's read and its write, and the later write then replaces that change.
     *       Code that can run on MySQL must also make the write conditional with
     *       {@link #updateIf} or {@link #modify}. If the result is {@code false} or
     *       {@link ModifyResult#CONTENDED}, leave the action and run all of it again in a new
     *       {@code writeTransaction}, because reading the row again in the same transaction can
     *       return the old value. Leave by throwing if the action has already written something, so
     *       that it is rolled back.</li>
     *   <li><b>JSON:</b> the same as {@link #transaction(Callable)}: each table is locked at its first
     *       read or write.</li>
     * </ul>
     * <b>Keep the action short.</b> Do not wait in it for another thread, a player or the network:
     * other writers wait or fail meanwhile. This method can itself wait for the lock, so call it from
     * a worker thread.
     * <p>
     * Inside an active {@code writeTransaction} this method joins it, and so does an ordinary
     * {@code transaction} or {@code @Transactional} method called in the action. Inside any other
     * active transaction it throws {@link IllegalStateException} on every backend, because
     * SQLite can no longer take the lock at the start there. Begin the outermost transaction with
     * this method instead.
     *
     * @param action the operations to execute
     * @param <R> the return type
     * @return the result of the action
     * @throws IllegalStateException if a transaction that this method did not begin is active on the
     *         calling thread; the action has not run
     * @throws UnsupportedOperationException if this implementation does not provide this method, which
     *         is the default for third-party operators
     * @throws Exception if the action fails
     * @since 7.10.0
     */
    default <R> R writeTransaction(Callable<R> action) throws Exception {
        throw new UnsupportedOperationException(getClass().getName()
                + " does not implement DataOperator#writeTransaction, so it cannot take a write lock at the start.");
    }

    /**
     * Runs an action without a result, with the same guarantees and limits as
     * {@link #writeTransaction(Callable)}.
     *
     * @param action the operations to execute
     * @throws IllegalStateException if a transaction that {@code writeTransaction} did not begin is
     *         active on the calling thread; the action has not run
     * @throws UnsupportedOperationException if this implementation does not provide
     *         {@link #writeTransaction(Callable)}
     * @since 7.10.0
     */
    default void writeTransaction(Runnable action) {
        try {
            writeTransaction(() -> {
                action.run();
                return null;
            });
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new DataAccessException(ErrorCode.TRANSACTION_FAILED, "Transaction failed", e);
        }
    }

    /**
     * Insert multiple entities atomically: on every shipped backend either all of them are
     * stored or, if one fails, none is. The batch joins an active transaction.
     * SQL backends use JDBC batching or, as of 7.8.0, multi-row inserts in strict MySQL
     * transactions. An insert failure can wrap a driver {@link java.sql.SQLException}
     * directly in {@link DataAccessException} without a {@link java.sql.BatchUpdateException}.
     *
     * @param entities the entities to insert, subject to the same key rules as individual inserts
     */
    default void insertAll(List<T> entities) {
        transaction(() -> {
            for (T entity : entities) {
                insert(entity);
            }
        });
    }

    /**
     * Update multiple entities atomically: on every shipped backend either all of them are
     * updated or, if one fails, none is. Uses JDBC batch for SQL backends; on JSON the batch is
     * one transaction. Inside an active transaction the batch joins it.
     * <p>
     * Each update writes every mapped column. A stale entity can overwrite another writer's changes.
     * If another writer may change a row, use {@link #modify(Object, Predicate)}.
     * To change one column, use {@link #update(String, Object, Object) update(column, value, id)}.
     * <p>
     * This default implementation, used only by a third-party operator that does not override
     * it, updates the entities one by one without a transaction.
     *
     * @param entities the entities to update
     * @throws IllegalAccessException if field access fails
     */
    default void updateAll(List<T> entities) throws IllegalAccessException {
        for (T entity : entities) {
            update(entity);
        }
    }
}
