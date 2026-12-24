package com.ultikits.ultitools.playerdata.internal;

import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.entities.InsertResult;
import com.ultikits.ultitools.entities.ModifyResult;
import com.ultikits.ultitools.exceptions.DataAccessException;
import com.ultikits.ultitools.exceptions.ErrorCode;
import com.ultikits.ultitools.interfaces.DataOperator;
import com.ultikits.ultitools.playerdata.PlayerData;
import com.ultikits.ultitools.playerdata.PlayerRow;
import com.ultikits.ultitools.scheduling.Scheduler;
import java.lang.reflect.Constructor;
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
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.bukkit.plugin.IllegalPluginAccessException;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

/**
 * One entity's rows. Everything that touches storage for a player goes through that player's queue,
 * so a slow read cannot replace the copy of a later write, and two changes keep their order.
 */
@ApiStatus.Internal
final class StoredPlayerData<T extends BaseDataEntity<String>> implements PlayerData<T> {
    private static final Logger LOGGER = Logger.getLogger(StoredPlayerData.class.getName());
    /** Each lost round means that another writer created and removed the row, so this is ample. */
    private static final int CREATE_ATTEMPTS = 3;
    private static final long FIRST_RETRY_SECONDS = 5;
    private static final long LAST_RETRY_SECONDS = 60;

    private final String name;
    private final Constructor<T> newRow;
    private final DataOperator<T> rows;
    private final Scheduler scheduler;
    private final Map<UUID, Visit<T>> online = new ConcurrentHashMap<>();
    /** Unfinished work per player. Guarded by itself. */
    private final Map<UUID, Queue> queues = new HashMap<>();
    private boolean refusing;

    /** One stay on the server. A load belongs to the visit that asked for it, not to the player. */
    private static final class Visit<T> {
        private volatile PlayerRow<T> copy = PlayerRow.notLoaded();
        // Used only in the player's queue.
        private long retrySeconds;
        private boolean retryPlanned;
    }

    /** One player's work, which exactly one thread takes on. */
    private static final class Queue {
        private final Deque<Work<?>> waiting = new ArrayDeque<>();
        private boolean taken;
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
    StoredPlayerData(Class<T> entity, HostPlayerData.Operators operators, Scheduler scheduler) {
        this.scheduler = scheduler;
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
        return submit(playerId, () -> {
            try {
                ModifyResult result = store(playerId.toString(), change);
                if (result == ModifyResult.CONTENDED) {
                    warn("A change was not stored, because other writers kept changing the row", playerId, null);
                }
                return result;
            } catch (Exception | Error failure) {
                warn("A change failed", playerId, failure);
                throw failure;
            } finally {
                // Also after a failure: the write may have reached the database.
                refresh(playerId);
            }
        });
    }

    void joined(UUID playerId) {
        if (online.putIfAbsent(playerId, new Visit<>()) == null) {
            enqueue(playerId, new Work<>(() -> {
                refresh(playerId);
                return null;
            }, new CompletableFuture<>()));
        }
    }

    void left(UUID playerId) {
        online.remove(playerId);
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

    /** Returns {@code false}, without queueing, once the owner is unloading. */
    private boolean enqueue(UUID playerId, Work<?> work) {
        synchronized (queues) {
            if (refusing) {
                return false;
            }
            Queue queue = queues.get(playerId);
            if (queue != null) {
                queue.waiting.add(work);
                return true;
            }
            queue = new Queue();
            queue.waiting.add(work);
            try {
                // The worker waits for this lock before it looks for the queue.
                scheduler.async().execute(() -> drain(playerId));
                queues.put(playerId, queue);
                return true;
            } catch (IllegalPluginAccessException stopping) {
                // Paper takes no new tasks while the server stops the framework. A screen that ends
                // then can still store its last change, on the thread that asks for it.
                LOGGER.log(Level.FINE, "Storing on the calling thread while the server stops", stopping);
                queues.put(playerId, queue);
            }
        }
        drain(playerId);
        return true;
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
        synchronized (queues) {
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
        synchronized (queues) {
            next = queues.get(playerId).waiting.poll();
            if (next == null) {
                queues.remove(playerId);
                queues.notifyAll();
                return false;
            }
        }
        next.run();
        return true;
    }

    void refuse() {
        synchronized (queues) {
            refusing = true;
        }
        online.clear();
    }

    /**
     * Empties the queues. Runs what no worker has started here, because a task may start late or
     * never while its owner stops, and waits for the running rest. Fails and logs what has not
     * started by the deadline.
     */
    void finishUntil(long deadline) {
        List<UUID> players;
        synchronized (queues) {
            players = List.copyOf(queues.keySet());
        }
        for (UUID playerId : players) {
            boolean more = deadline - System.nanoTime() > 0 && take(playerId);
            while (more) {
                more = runNext(playerId) && deadline - System.nanoTime() > 0;
            }
        }
        List<Work<?>> dropped = new ArrayList<>();
        int running = 0;
        synchronized (queues) {
            try {
                long left = deadline - System.nanoTime();
                while (!queues.isEmpty() && left > 0) {
                    TimeUnit.NANOSECONDS.timedWait(queues, left);
                    left = deadline - System.nanoTime();
                }
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
            for (Queue queue : queues.values()) {
                running += queue.taken ? 1 : 0;
                dropped.addAll(queue.waiting);
                queue.waiting.clear();
            }
        }
        if (running > 0 || !dropped.isEmpty()) {
            LOGGER.log(Level.WARNING, "[UltiTools-API] " + scheduler.owner() + " was unloaded before storage of " + name
                    + " finished: " + dropped.size() + " operation(s) were dropped, and " + running
                    + " player(s) had one running that may still finish.");
        }
        dropped.forEach(work -> work.result.completeExceptionally(
                new RejectedExecutionException("Owner unloaded before this started: " + scheduler.owner())));
    }

    private void warn(String what, UUID playerId, @Nullable Throwable failure) {
        LOGGER.log(Level.WARNING, "[UltiTools-API] " + scheduler.owner() + ": " + what + " (" + name + ", player "
                + playerId + ").", failure);
    }
}
