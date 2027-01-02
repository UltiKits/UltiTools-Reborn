package com.ultikits.ultitools.playerdata.internal;

import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.compat.BackgroundThreads;
import com.ultikits.ultitools.entities.InsertResult;
import com.ultikits.ultitools.entities.ModifyResult;
import com.ultikits.ultitools.exceptions.DataAccessException;
import com.ultikits.ultitools.exceptions.ErrorCode;
import com.ultikits.ultitools.interfaces.DataOperator;
import com.ultikits.ultitools.interfaces.impl.data.sqlite.SQLiteDataOperator;
import com.ultikits.ultitools.playerdata.PlayerData;
import com.ultikits.ultitools.playerdata.PlayerRow;
import com.ultikits.ultitools.scheduling.Scheduler;
import java.lang.reflect.Constructor;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Predicate;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.bukkit.plugin.IllegalPluginAccessException;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;
import org.sqlite.SQLiteErrorCode;

/**
 * One entity's rows. Everything that touches storage for a player goes through that player's queue,
 * so a slow read cannot replace the copy of a later write, and two changes keep their order.
 */
@ApiStatus.Internal
final class StoredPlayerData<T extends BaseDataEntity<String>> implements PlayerData<T> {
    private static final Logger LOGGER = Logger.getLogger(StoredPlayerData.class.getName());
    private static final Executor DROPPED = BackgroundThreads.many("UltiTools player data dropped ");
    /** Each lost round means that another writer created and removed the row, so this is ample. */
    private static final int CREATE_ATTEMPTS = 3;
    private static final long FIRST_RETRY_SECONDS = 5;
    private static final long LAST_RETRY_SECONDS = 60;
    /** Accepting and downloading a resource pack comes between the login and the join. */
    private static final Duration LONGEST_LOGIN = Duration.ofMinutes(10);
    /** Fewer than the connections of the MySQL pool, so that others still get one. */
    private static final int EXPECTED_READS = 4;
    private static final int MOST_EXPECTED = 1000;

    private final String name;
    private final Constructor<T> newRow;
    private final DataOperator<T> rows;
    private final Scheduler scheduler;
    private final Map<UUID, Visit<T>> online = new ConcurrentHashMap<>();
    /** Visits of players who are logging in. Not in {@code online}, because the same player may still be there. */
    private final Map<UUID, Visit<T>> expected = new ConcurrentHashMap<>();
    private final Semaphore expectedReads = new Semaphore(EXPECTED_READS);
    private final AtomicBoolean cleanupPlanned = new AtomicBoolean();
    /** Whether the log has said that a limit was reached, until the next cleanup. */
    private final AtomicBoolean limitReported = new AtomicBoolean();
    /** Also the monitor of the queues, because an unload waits until those of all tables are empty at once. */
    private final HostPlayerData.Phase phase;
    /** Unfinished work per player. */
    private final Map<UUID, Queue> queues = new HashMap<>();

    /** One stay on the server. A load belongs to the visit that asked for it, not to the player. */
    private static final class Visit<T> {
        private volatile PlayerRow<T> copy = PlayerRow.notLoaded();
        // Used only in the player's queue.
        private long retrySeconds;
        private boolean retryPlanned;
        // Used only by the cleanup.
        private boolean overdue;
    }

    /** One player's work, which exactly one thread takes on. */
    private static final class Queue {
        private final Deque<Work<?>> waiting = new ArrayDeque<>();
        private boolean taken;
        private @Nullable Work<?> running;
    }

    private record Work<R>(Callable<R> body, CompletableFuture<R> result) {
        void run() {
            try {
                result.complete(body.call());
            } catch (Throwable failure) { // The caller's future is the report.
                result.completeExceptionally(failure);
            }
        }
    }

    @SuppressWarnings("PMD.AvoidAccessibilityAlteration") // Entities may keep this constructor private.
    StoredPlayerData(Class<T> entity, HostPlayerData.Operators operators, Scheduler scheduler,
                     HostPlayerData.Phase phase) {
        this.scheduler = scheduler;
        this.phase = phase;
        name = entity.getName();
        try {
            newRow = entity.getDeclaredConstructor();
        } catch (NoSuchMethodException missing) {
            throw new IllegalArgumentException(name + " needs a constructor without parameters, "
                    + "which creates the row of a player who has none.", missing);
        }
        newRow.setAccessible(true); // NOPMD
        rows = operators.open(entity);
    }

    @Override
    public PlayerRow<T> get(UUID playerId) {
        Visit<T> visit = online.get(Objects.requireNonNull(playerId, "playerId"));
        return visit == null ? PlayerRow.notLoaded() : visit.copy;
    }

    @Override
    public CompletableFuture<PlayerRow<T>> load(UUID playerId) {
        Objects.requireNonNull(playerId, "playerId");
        return submit(playerId, () -> {
            Visit<T> visit = online.get(playerId);
            PlayerRow<T> read = read(playerId);
            if (visit != null) {
                visit.copy = read;
            }
            return read;
        });
    }

    @Override
    public CompletableFuture<ModifyResult> change(UUID playerId, Predicate<? super T> change) {
        Objects.requireNonNull(playerId, "playerId");
        Objects.requireNonNull(change, "change");
        Callable<ModifyResult> body = () -> {
            try {
                ModifyResult result = storeInTurn(playerId.toString(), change);
                if (result == ModifyResult.CONTENDED) {
                    warn("A change was not stored, because other writers kept changing the row", playerId, null);
                }
                return result;
            } catch (Exception | Error failure) {
                warn("A change failed", playerId, failure);
                throw failure;
            } finally {
                // Also after a failure: the write may have reached the database.
                refreshExpected(playerId); // First, because a join moves it to the players who are online.
                refresh(playerId);
            }
        };
        try {
            return submit(playerId, body);
        } catch (RejectedExecutionException unloaded) {
            // In a stage of an earlier change the exception may reach nobody.
            warn("A change was refused, because its owner is unloaded", playerId, null);
            throw unloaded;
        }
    }

    /**
     * Reads the row of a player who is logging in, so that it is there as soon as the player joins. Anybody can start
     * logins, so there are few of these reads at a time, and few rows are kept. Beyond that this completes at once,
     * and the row is read after the join, as it is for every player who joins without this.
     */
    CompletableFuture<Void> expect(UUID playerId) {
        if (expected.size() >= MOST_EXPECTED || !expectedReads.tryAcquire()) {
            expected.remove(playerId); // Read for an earlier login, so it may be old.
            if (!limitReported.getAndSet(true)) {
                LOGGER.log(Level.INFO, "[UltiTools-API] " + scheduler.owner() + ": Many players are logging in, or storage is"
                        + " slow. For now, some rows are read after the join instead of before it (" + name + ").");
                planCleanup();
            }
            return CompletableFuture.completedFuture(null);
        }
        CompletableFuture<Void> done;
        try {
            done = submit(playerId, () -> {
                expected.remove(playerId);
                Visit<T> visit = new Visit<>();
                visit.copy = read(playerId);
                expected.put(playerId, visit);
                planCleanup();
                return null;
            });
        } catch (RejectedExecutionException unloaded) {
            expectedReads.release();
            throw unloaded;
        }
        done.whenComplete((nothing, failure) -> expectedReads.release());
        // The player waits for this, and a scheduler task may start late: in tests with a manual clock, never.
        drainOnOwnThread(playerId);
        return done;
    }

    /** One task for all, because one per login could pile up. */
    private void planCleanup() {
        if (cleanupPlanned.compareAndSet(false, true)) {
            try {
                scheduler.async().runLater(LONGEST_LOGIN, this::dropOverdue);
            } catch (RejectedExecutionException | IllegalPluginAccessException stopping) {
                LOGGER.log(Level.FINE, "No cleanup while the owner stops", stopping);
            }
        }
    }

    /**
     * Drops the rows of players who did not join, at the second run after they were read. Not when a connection
     * closes: that is also reported for an older connection of the same player.
     */
    private void dropOverdue() {
        cleanupPlanned.set(false);
        limitReported.set(false);
        expected.values().removeIf(visit -> visit.overdue);
        expected.values().forEach(visit -> visit.overdue = true);
        if (!expected.isEmpty()) {
            planCleanup();
        }
    }

    void joined(UUID playerId) {
        Visit<T> visit = expected.get(playerId);
        boolean first = online.putIfAbsent(playerId, visit == null ? new Visit<>() : visit) == null;
        if (visit != null) {
            expected.remove(playerId, visit); // Only now, so that a change always finds it in one of the two.
        }
        if (first) {
            enqueue(playerId, new Work<>(() -> {
                refresh(playerId);
                return null;
            }, new CompletableFuture<>()));
        }
    }

    void left(UUID playerId) {
        online.remove(playerId);
    }

    /**
     * On SQLite, repeats a change from its read on while others hold the write lock. A statement that
     * SQLite refused as busy has stored nothing, because no transaction is active here.
     */
    private ModifyResult storeInTurn(String id, Predicate<? super T> change) throws ReflectiveOperationException {
        if (!(rows instanceof SQLiteDataOperator)) {
            return store(id, change);
        }
        long deadline = System.nanoTime() + phase.lockWait.toNanos();
        while (true) {
            Turn<T> turn = new Turn<>(phase.sqliteTurns, change, deadline);
            try (turn) {
                return store(id, turn);
            } catch (DataAccessException refused) {
                if (turn.inFunction || !isLocked(refused) || deadline - System.nanoTime() <= 0
                        || Thread.currentThread().isInterrupted() || phase.isRefusing()) {
                    throw refused;
                }
            }
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(10)); // SQLite can also refuse without having waited.
        }
    }

    private static boolean isLocked(DataAccessException refused) {
        return refused.getCause() instanceof SQLException sql
                && sql.getErrorCode() == SQLiteErrorCode.SQLITE_BUSY.code;
    }

    /** Has the host's turn from the end of the author's function, which may wait for other changes, to the write. */
    private static final class Turn<T> implements Predicate<T>, AutoCloseable {
        private final Semaphore turns;
        private final Predicate<? super T> change;
        private final long deadline;
        private boolean held;
        private boolean inFunction;

        Turn(Semaphore turns, Predicate<? super T> change, long deadline) {
            this.turns = turns;
            this.change = change;
            this.deadline = deadline;
        }

        @Override
        public boolean test(T row) {
            close(); // Another writer changed the row, so the function runs again.
            inFunction = true;
            boolean write = change.test(row);
            inFunction = false;
            if (write) {
                try {
                    // Without a turn in time, the write still tries for SQLite's lock.
                    held = turns.tryAcquire(deadline - System.nanoTime(), TimeUnit.NANOSECONDS);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
            }
            return write;
        }

        @Override
        public void close() {
            if (held) {
                held = false;
                turns.release();
            }
        }
    }

    private ModifyResult store(String id, Predicate<? super T> change) throws ReflectiveOperationException {
        for (int attempt = 0; attempt < CREATE_ATTEMPTS; attempt++) {
            ModifyResult result = rows.modify(id, change);
            if (result != ModifyResult.MISSING) {
                return result;
            }
            T row = newRow.newInstance();
            row.setId(id);
            if (!change.test(row)) {
                return ModifyResult.UNCHANGED;
            }
            row.setId(id);
            InsertResult<T> inserted = rows.insertIfAbsent(row);
            if (inserted.outcome() == InsertResult.Outcome.UNKNOWN) {
                throw new DataAccessException(ErrorCode.DATA_OPERATION_FAILED,
                        "It is unknown whether the new row was stored.", inserted.failure());
            }
            if (inserted.created()) {
                return ModifyResult.WRITTEN;
            }
        }
        return ModifyResult.CONTENDED;
    }

    private PlayerRow<T> read(UUID playerId) {
        String id = playerId.toString();
        T row = rows.getById(id);
        if (row == null && rows.unreadableIds().contains(id)) {
            throw new DataAccessException(ErrorCode.DATA_OPERATION_FAILED,
                    "The row " + id + " is stored but could not be read.");
        }
        return PlayerRow.loaded(row);
    }

    /** Replaces the copy of an online player, or plans another try. Runs in the player's queue. */
    private void refresh(UUID playerId) {
        Visit<T> visit = online.get(playerId);
        if (visit == null) {
            return;
        }
        try {
            visit.copy = read(playerId);
            visit.retrySeconds = 0;
        } catch (Exception | Error failure) {
            if (visit.retrySeconds == 0) {
                warn("A row could not be loaded and will be tried again", playerId, failure);
            }
            if (!visit.retryPlanned) {
                planRetry(playerId, visit);
            }
        }
    }

    private void refreshExpected(UUID playerId) {
        Visit<T> visit = expected.get(playerId);
        if (visit != null) {
            try {
                visit.copy = read(playerId);
            } catch (Exception | Error failure) {
                expected.remove(playerId, visit);
                LOGGER.log(Level.FINE, "The row is loaded after the join instead", failure);
            }
        }
    }

    @SuppressWarnings("PMD.CompareObjectsWithEquals") // Identity: a new visit has its own load.
    private void planRetry(UUID playerId, Visit<T> visit) {
        visit.retrySeconds = visit.retrySeconds == 0 ? FIRST_RETRY_SECONDS
                : Math.min(LAST_RETRY_SECONDS, visit.retrySeconds * 2);
        visit.retryPlanned = true;
        Work<Void> retry = new Work<>(() -> {
            if (online.get(playerId) == visit) {
                visit.retryPlanned = false;
                refresh(playerId);
            }
            return null;
        }, new CompletableFuture<>());
        try {
            scheduler.async().runLater(Duration.ofSeconds(visit.retrySeconds), () -> enqueue(playerId, retry));
        } catch (RejectedExecutionException | IllegalPluginAccessException stopping) {
            LOGGER.log(Level.FINE, "No retry while the owner stops", stopping);
        }
    }

    private <R> CompletableFuture<R> submit(UUID playerId, Callable<R> body) {
        Work<R> work = new Work<>(body, new CompletableFuture<>());
        if (!enqueue(playerId, work)) {
            throw new RejectedExecutionException("Owner unloaded: " + scheduler.owner());
        }
        return work.result;
    }

    /** Returns {@code false}, without queueing, once the unload of the owner has finished its last work. */
    private boolean enqueue(UUID playerId, Work<?> work) {
        synchronized (phase) {
            if (phase.refusing) {
                return false;
            }
            Queue queue = queues.get(playerId);
            if (queue != null) {
                queue.waiting.add(work);
                return true;
            }
            queue = new Queue();
            queue.waiting.add(work);
            // The worker waits for this lock before it looks for the queue.
            if (phase.ownThreads) {
                drainOnOwnThread(playerId);
            } else {
                try {
                    scheduler.async().execute(() -> drain(playerId));
                } catch (IllegalPluginAccessException stopping) {
                    // Paper takes no new tasks while the server stops the framework. A screen that ends
                    // then can still store its last change.
                    LOGGER.log(Level.FINE, "Storing on an own thread while the server stops", stopping);
                    drainOnOwnThread(playerId);
                }
            }
            queues.put(playerId, queue);
            return true;
        }
    }

    /** For work that no scheduler task will start. Never the calling thread: it may be the server thread. */
    private void drainOnOwnThread(UUID playerId) {
        Thread.ofPlatform().daemon().name("UltiTools player data").start(() -> drain(playerId));
    }

    private void drain(UUID playerId) {
        if (take(playerId)) {
            boolean more = true;
            while (more) {
                more = runNext(playerId);
            }
        }
    }

    /** Makes the calling thread the player's only worker, unless another one was first. */
    private boolean take(UUID playerId) {
        synchronized (phase) {
            Queue queue = queues.get(playerId);
            if (queue == null || queue.taken) {
                return false;
            }
            queue.taken = true;
            return true;
        }
    }

    private boolean runNext(UUID playerId) {
        Work<?> next;
        synchronized (phase) {
            Queue queue = queues.get(playerId);
            next = queue.waiting.poll();
            queue.running = next;
            if (next == null) {
                queues.remove(playerId);
                phase.notifyAll();
                return false;
            }
        }
        next.run();
        return true;
    }

    /**
     * Starts what no worker has started, because a task may start late or never while its owner stops.
     * The caller holds the monitor and has switched to own threads.
     */
    void startWaiting() {
        queues.forEach((playerId, queue) -> {
            if (!queue.taken) {
                drainOnOwnThread(playerId);
            }
        });
    }

    /** The caller holds the monitor. */
    boolean isIdle() {
        return queues.isEmpty();
    }

    /**
     * Drops the copies and what has not started. The caller holds the monitor, refuses calls from now on,
     * and then runs the returned report without the monitor. No stage that an author added runs in it.
     *
     * @param release whether to fail the futures of running work too, for a caller that may wait for one
     */
    Runnable stop(boolean release) {
        List<Work<?>> dropped = new ArrayList<>();
        List<Work<?>> running = new ArrayList<>();
        List<UUID> players = new ArrayList<>();
        queues.forEach((playerId, queue) -> {
            // Work whose result is known has ended, although a stage of it may still run.
            boolean unfinished = queue.running != null && !queue.running.result.isDone();
            if (unfinished) {
                running.add(queue.running);
            }
            if (unfinished || !queue.waiting.isEmpty()) {
                players.add(playerId);
            }
            dropped.addAll(queue.waiting);
            queue.waiting.clear();
        });
        online.clear();
        expected.clear();
        return () -> {
            if (!running.isEmpty() || !dropped.isEmpty()) {
                LOGGER.log(Level.WARNING, "[UltiTools-API] " + scheduler.owner() + " was unloaded before storage of "
                        + name + " finished: " + dropped.size() + " operation(s) were dropped, and " + running.size()
                        + " player(s) had one running that may still finish. Players: " + players);
            }
            dropped.forEach(work -> fail(work,
                    new RejectedExecutionException("Owner unloaded before this started: " + scheduler.owner())));
            if (release) {
                running.forEach(work -> fail(work, new TimeoutException("Still running when the time to unload "
                        + scheduler.owner() + " was over. It may still be stored.")));
            }
        };
    }

    /**
     * Off this thread, because this runs the stages that authors added: one of them may need the server thread, which
     * is busy with the unload. There can be thousands.
     */
    private static void fail(Work<?> work, Exception reason) {
        DROPPED.execute(() -> work.result.completeExceptionally(reason));
    }

    private void warn(String what, UUID playerId, @Nullable Throwable failure) {
        LOGGER.log(Level.WARNING, "[UltiTools-API] " + scheduler.owner() + ": " + what + " (" + name + ", player "
                + playerId + ").", failure);
    }
}
