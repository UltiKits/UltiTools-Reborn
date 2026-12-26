package com.ultikits.ultitools.interfaces.impl.data.json;

import java.io.IOException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantLock;
import java.util.concurrent.locks.ReentrantReadWriteLock;

import org.jetbrains.annotations.ApiStatus;

import com.ultikits.ultitools.exceptions.DataAccessException;
import com.ultikits.ultitools.exceptions.ErrorCode;

/**
 * The durable state shared by every JSON table of one identity (a plugin, an external data folder,
 * or one directly constructed operator): its redo journal, the sequence numbers its records draw
 * from, the commit gate, the checkpoint mutex, the registry of its operators and the generation
 * counter behind their dirty marks.
 * <p>
 * <b>Commit gate.</b> A commit holds the gate's read side from allocating its record's sequence
 * number until its changes are in the operators' committed entries; a write outside a transaction
 * holds it while it applies. A checkpoint takes the write side only to capture the dirty entries and
 * allocate its own number, so every commit numbered below the checkpoint is fully applied before
 * the capture and every other commit is numbered above it.
 * <p>
 * <b>Checkpoint.</b> {@link #checkpoint()} writes every entry changed since the last checkpoint, of
 * every operator of the identity, to its file through one checkpoint record, then truncates the
 * journal. Checkpoints of one identity run one at a time, from capture to clearing the dirty marks.
 * <p>
 * <b>Lock order.</b> Table locks, then the checkpoint mutex, then the store's map of operators; and table locks, then the
 * commit gate, then the visibility lock. A checkpoint takes the gate while it holds the mutex. An operator is
 * constructed inside a computation of the map, so its constructor must never take the mutex, and nobody touches the
 * map while holding the gate or the visibility lock.
 * <p>
 * <b>Recovery.</b> {@link #recoverOnce()} replays the identity's committed records into its table
 * files before any of its tables is read. Success is remembered; a refusal (a damaged record, an
 * unreadable file) is not, so the next request for one of the identity's operators runs recovery
 * again, for example after the server operator has moved a damaged record aside.
 * <p>
 * Internal to the JSON backend. Public only because {@code JsonTransactionManager}, in another
 * package, holds one; not part of the supported API.
 *
 * @since 6.3.0
 */
@ApiStatus.Internal
public final class JsonIdentity {

    /** Fired after a checkpoint's capture and number allocation, with the gate released, before its record is written. */
    static final String STEP_CHECKPOINT_CAPTURED = "checkpoint.captured";

    /** Fired after a checkpoint's truncation, before its dirty marks are cleared. */
    static final String STEP_CHECKPOINT_TRUNCATED = "checkpoint.truncated";

    private static final StepHook NO_STEP_HOOK = step -> { };

    /**
     * Test seam: called with a step name at the points named above. A no-op in production; a test
     * installs a callback that pauses or fails at one step and resets it afterwards.
     */
    private static volatile StepHook stepHook = NO_STEP_HOOK;

    /** The identity's name, used only in messages. */
    private final String name;

    private final JsonJournal journal;

    /** See the class javadoc. Lock order: table locks, then this, then the visibility lock. */
    private final ReentrantReadWriteLock commitGate = new ReentrantReadWriteLock();

    /** Held by a checkpoint from its capture until its dirty marks are cleared: one checkpoint at a time. */
    private final ReentrantLock checkpointMutex = new ReentrantLock();

    /** The identity's operators, in registration order. */
    private final List<SimpleJsonDataOperator<?>> operators = new CopyOnWriteArrayList<>();

    /**
     * Files to write that belong to no operator's dirty rows, by table and key. The end of a module copy's replacement
     * leaves them: a row as the other copy's entity class wrote it, or one to delete. Changed under the commit gate's
     * read side and the visibility write side. No row is here and dirty in an operator at once.
     */
    private final Map<List<String>, JsonJournal.Entry> unowned = new ConcurrentHashMap<>();

    /** Source of dirty-mark generations; a mark's generation changes whenever its key is written again. */
    private final AtomicLong generations = new AtomicLong();

    /** Whether {@link #recoverOnce()} has succeeded; guarded by {@code this}. */
    private boolean recovered;

    private JsonIdentity(String name, Path root, Path journalDirectory) {
        this.name = Objects.requireNonNull(name, "name");
        this.journal = new JsonJournal(root, journalDirectory);
    }

    /**
     * The identity of a plugin or an external data folder: its tables are the sub-directories of
     * {@code root}, and its journal is {@code <root>/.ultitools-journal}.
     *
     * @param name the identity's name, for messages
     * @param root the directory whose sub-directories are the identity's tables
     * @return the identity
     */
    static JsonIdentity atRoot(String name, Path root) {
        Path absolute = root.toAbsolutePath().normalize();
        return new JsonIdentity(name, absolute, absolute.resolve(JsonJournal.DIRECTORY_NAME));
    }

    /**
     * The identity of one directly constructed operator: its table directory's parent is the root,
     * and its journal is {@code <table dir>.ultitools-journal}, a sibling of the table directory, so
     * the table directory never holds a journal file.
     *
     * @param tableDirectory the operator's table directory
     * @return the identity
     */
    static JsonIdentity forStandaloneTable(String tableDirectory) {
        Path table = Paths.get(tableDirectory).toAbsolutePath().normalize();
        Path parent = table.getParent() != null ? table.getParent() : table;
        return new JsonIdentity(tableDirectory, parent,
                parent.resolve(table.getFileName() + JsonJournal.DIRECTORY_NAME));
    }

    /**
     * The identity's name, for messages.
     *
     * @return the plugin name, data-folder path or table directory this identity stands for
     */
    public String name() {
        return name;
    }

    JsonJournal journal() {
        return journal;
    }

    ReentrantReadWriteLock commitGate() {
        return commitGate;
    }

    ReentrantLock checkpointMutex() {
        return checkpointMutex;
    }

    /**
     * The name a journal record gives {@code tableDirectory}: its path relative to the identity
     * root. A table directory that is not a direct child of the root gives a name the journal
     * refuses, so a record can never write outside the table's own directory.
     */
    String tableName(String tableDirectory) {
        Path table = Paths.get(tableDirectory).toAbsolutePath().normalize();
        return journal.identityRoot().relativize(table).toString();
    }

    /** Adds {@code operator} to the operators a checkpoint captures. */
    void register(SimpleJsonDataOperator<?> operator) {
        if (!operators.contains(operator)) {
            operators.add(operator);
        }
    }

    /** Lets the next checkpoint write {@code entry}, unless an operator has a change of that row to write. */
    void writeUnowned(JsonJournal.Entry entry) {
        if (operators.stream().noneMatch(operator -> operator.journalTable().equals(entry.table())
                && operator.dirtyKeys().contains(entry.key()))) {
            unowned.put(List.of(entry.table(), entry.key()), entry);
        }
    }

    /** Called when an operator has changed the row, and so writes it itself. */
    void forgetUnowned(String table, Object key) {
        if (!unowned.isEmpty()) {
            unowned.remove(List.of(table, key.toString()));
        }
    }

    /**
     * Whether the files of {@code tableDirectory} can be older than the rows an operator has, so that a checkpoint has
     * to come before another operator reads them.
     */
    boolean hasRowsToWrite(String tableDirectory) {
        String table = tableName(tableDirectory);
        return !unowned.isEmpty() || operators.stream().anyMatch(operator -> operator.journalTable().equals(table));
    }

    List<SimpleJsonDataOperator<?>> operators() {
        return operators;
    }

    /** A generation no dirty mark of this identity has carried before. */
    long nextGeneration() {
        return generations.incrementAndGet();
    }

    /**
     * Brings the identity's table files to the state of its committed journal records, once.
     * Called before any of the identity's tables is read. Success is remembered; a refusal is not,
     * so the next call runs recovery again.
     *
     * @throws DataAccessException naming the file if a committed record is damaged
     *                             ({@code DATA_INTEGRITY_VIOLATION}, question 8 option A), naming the
     *                             file, table and id if a committed record holds an id this file
     *                             system cannot name ({@code DATA_PERSISTENCE_FAILED}, question 12
     *                             option A), or {@code DATA_PERSISTENCE_FAILED} if a journal or table file cannot
     *                             be read, written or deleted, or a table or journal directory
     *                             cannot be forced to disk; either way the identity stays closed
     *                             and the next request runs recovery again
     */
    synchronized void recoverOnce() {
        if (recovered) {
            return;
        }
        try {
            journal.recover();
        } catch (IOException e) {
            throw new DataAccessException(ErrorCode.DATA_PERSISTENCE_FAILED,
                    "Could not recover the JSON journal of " + name + " in " + journal.directory()
                            + "; this identity's JSON data stays closed until recovery succeeds.", e);
        }
        recovered = true;
    }

    /**
     * Writes every entry changed since the last checkpoint to its file, crash atomically, and
     * truncates the journal. In order:
     * <ol>
     *   <li>take the checkpoint mutex, so checkpoints of this identity run one at a time, waiting
     *       for one already running;</li>
     *   <li>under the commit gate's write side, capture every dirty key of every operator with its
     *       generation and its committed value or absence, and the unowned files to write, and allocate
     *       the checkpoint's sequence number K; nothing captured: return without writing anything;</li>
     *   <li>write checkpoint record K, then the captured entity files (deleting those of deleted
     *       entries), force the table directories, and delete every record numbered up to K in
     *       ascending order, K last ({@link JsonJournal#checkpoint(long, List)});</li>
     *   <li>clear each captured dirty mark whose generation is unchanged, so a key written again
     *       after the capture stays dirty for the next checkpoint.</li>
     * </ol>
     * Because a commit holds the gate's read side from its number to its apply, every commit
     * numbered below K is in the captured values and every later one is numbered above K, so the
     * truncation never drops a commit.
     *
     * @throws DataAccessException ({@code DATA_PERSISTENCE_FAILED}) if a record or entity file
     *         cannot be written, moved or deleted, or a journal or table directory cannot be forced
     *         to disk; the dirty marks stay, so the next checkpoint writes the same entries again
     */
    void checkpoint() {
        checkpoint(() -> { /* Nothing else to capture. */ });
    }

    /**
     * {@link #checkpoint()}, which also runs {@code whileCapturing} at the instant it captures, when no commit or plain
     * write is applying. What that sees is what the files hold afterwards, as long as the caller keeps the mutex.
     */
    void checkpoint(Runnable whileCapturing) {
        checkpointMutex.lock();
        try {
            List<Captured> captured = new ArrayList<>();
            List<JsonJournal.Entry> ownerless;
            long sequence;
            ReentrantReadWriteLock.WriteLock gate = commitGate.writeLock();
            gate.lock();
            try {
                for (SimpleJsonDataOperator<?> operator : operators) {
                    operator.captureDirty(captured);
                }
                ownerless = List.copyOf(unowned.values());
                whileCapturing.run();
                if (captured.isEmpty() && ownerless.isEmpty()) {
                    return;
                }
                sequence = journal.nextSequence();
            } finally {
                gate.unlock();
            }
            fire(STEP_CHECKPOINT_CAPTURED);
            List<JsonJournal.Entry> entries = entriesOf(captured);
            entries.addAll(0, ownerless);
            journal.checkpoint(sequence, entries);
            fire(STEP_CHECKPOINT_TRUNCATED);
            for (Captured each : captured) {
                each.operator.clearDirty(each.key, each.generation);
            }
            // An equal entry that has been put here since writes the same file, so it can go as well.
            ownerless.forEach(entry -> unowned.remove(List.of(entry.table(), entry.key()), entry));
        } catch (IOException e) {
            throw new DataAccessException(ErrorCode.DATA_PERSISTENCE_FAILED,
                    "Failed to flush the JSON data of " + name + " to disk; the changed entries stay pending and"
                            + " the next flush writes them again.", e);
        } finally {
            checkpointMutex.unlock();
        }
    }

    private List<JsonJournal.Entry> entriesOf(List<Captured> captured) {
        List<JsonJournal.Entry> entries = new ArrayList<>(captured.size());
        for (Captured each : captured) {
            try {
                entries.add(each.operator.checkpointEntry(each.key, each.value));
            } catch (IllegalArgumentException invalid) {
                throw new DataAccessException(ErrorCode.DATA_PERSISTENCE_FAILED,
                        "Failed to flush the JSON data of " + name + ": an entry of table '"
                                + each.operator.tableName() + "' cannot be stored as a file ("
                                + invalid.getMessage() + ").", invalid);
            }
        }
        return entries;
    }

    static void installStepHook(StepHook hook) {
        stepHook = hook == null ? NO_STEP_HOOK : hook;
    }

    static void resetStepHook() {
        stepHook = NO_STEP_HOOK;
    }

    static void fire(String step) {
        stepHook.onStep(step);
    }

    /** A test callback for the named checkpoint steps. */
    interface StepHook {
        void onStep(String step);
    }

    /** One dirty key captured by a checkpoint: its generation and its committed value, or {@code null} if deleted. */
    static final class Captured {
        final SimpleJsonDataOperator<?> operator;
        final Object key;
        final long generation;
        final Object value;

        Captured(SimpleJsonDataOperator<?> operator, Object key, long generation, Object value) {
            this.operator = operator;
            this.key = key;
            this.generation = generation;
            this.value = value;
        }
    }
}
