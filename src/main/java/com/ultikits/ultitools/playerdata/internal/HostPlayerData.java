package com.ultikits.ultitools.playerdata.internal;

import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.interfaces.DataOperator;
import com.ultikits.ultitools.playerdata.PlayerData;
import com.ultikits.ultitools.playerdata.PlayerDataService;
import com.ultikits.ultitools.scheduling.Scheduler;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import org.bukkit.Bukkit;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

/** The player data of one module instance or one external connection. */
@ApiStatus.Internal
public final class HostPlayerData implements PlayerDataService {
    private final Scheduler scheduler;
    private final Operators operators;
    private final Map<Class<?>, StoredPlayerData<?>> opened = new LinkedHashMap<>();
    private final Phase phase = new Phase();
    private boolean closed;
    private volatile @Nullable Thread finisher;

    /** How far the unload is, for every table of the host. It is also the monitor of their queues. */
    static final class Phase {
        /** Changes are stored on own threads, because the owner's tasks are about to end. */
        boolean ownThreads;
        /** No callback of a cancelled task is left to run, so the unload is over once all queues are empty. */
        boolean ending;
        boolean refusing;
    }

    /** The owner's own way to open a table, which refuses entities of others. */
    @FunctionalInterface
    public interface Operators {
        /** Opens the table of one entity. */
        <T extends BaseDataEntity<String>> DataOperator<T> open(Class<T> entity);
    }

    /** Creates the data of one owner, whose tasks run on {@code scheduler}. */
    public HostPlayerData(Scheduler scheduler, Operators operators) {
        this.scheduler = Objects.requireNonNull(scheduler, "scheduler");
        this.operators = Objects.requireNonNull(operators, "operators");
    }

    @Override
    @SuppressWarnings("unchecked") // Each class is stored with the data opened for it.
    public synchronized <T extends BaseDataEntity<String>> PlayerData<T> of(Class<T> entity) {
        Objects.requireNonNull(entity, "entity");
        StoredPlayerData<?> known = opened.get(entity);
        if (known != null) {
            return (PlayerData<T>) known;
        }
        if (closed) {
            throw new RejectedExecutionException("Owner unloaded: " + scheduler.owner());
        }
        StoredPlayerData<T> data = new StoredPlayerData<>(entity, operators, scheduler, phase);
        // On the next tick a module copy that this one replaces has stored its last changes. That is
        // not enough on JSON if the copy comes from another class loader: its operator has read the
        // table already (#1981).
        scheduler.global().run(() -> Bukkit.getOnlinePlayers().forEach(player -> data.joined(player.getUniqueId())));
        opened.put(entity, data);
        return data;
    }

    /** Starts loading the player's rows. */
    public void joined(UUID playerId) {
        snapshot().forEach(data -> data.joined(playerId));
    }

    /** Drops the player's rows. */
    public void left(UUID playerId) {
        snapshot().forEach(data -> data.left(playerId));
    }

    /**
     * Starts the unload: storing no longer needs the owner's tasks, so they can be cancelled while their
     * callbacks still make changes. {@code limit} covers everything from here to the end of {@link #close}.
     */
    public synchronized void beginClose(Duration limit) {
        if (closed) {
            return;
        }
        closed = true;
        if (opened.isEmpty()) {
            return;
        }
        long deadline = System.nanoTime() + limit.toNanos();
        List<StoredPlayerData<?>> all = snapshot();
        synchronized (phase) {
            phase.ownThreads = true;
            all.forEach(StoredPlayerData::startWaiting);
        }
        // Not the unloading thread: a callback on it may be waiting for a change when the time is over.
        finisher = Thread.ofPlatform().daemon().name("UltiTools player data unload").start(() -> finish(all, deadline));
    }

    /** Waits until no table has work left, and refuses further calls from then on or from the deadline on. */
    private void finish(List<StoredPlayerData<?>> all, long deadline) {
        List<Runnable> reports;
        synchronized (phase) {
            try {
                long left = deadline - System.nanoTime();
                while (left > 0 && !(phase.ending && all.stream().allMatch(StoredPlayerData::isIdle))) {
                    TimeUnit.NANOSECONDS.timedWait(phase, left);
                    left = deadline - System.nanoTime();
                }
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt(); // By close, which waits no longer.
            }
            phase.refusing = true;
            reports = all.stream().map(data -> data.stop(!phase.ending)).toList();
        }
        reports.forEach(Runnable::run);
    }

    /**
     * Finishes the calls already made and those that depend on them, then refuses further ones.
     *
     * @param limit the time for that, unless {@link #beginClose} has set it
     */
    public void close(Duration limit) {
        beginClose(limit);
        synchronized (phase) {
            phase.ending = true;
            phase.notifyAll();
        }
        Thread last = finisher;
        if (last != null) {
            try {
                last.join();
            } catch (InterruptedException interrupted) {
                last.interrupt();
                Thread.currentThread().interrupt();
            }
        }
        synchronized (this) {
            opened.clear();
        }
    }

    private synchronized List<StoredPlayerData<?>> snapshot() {
        return List.copyOf(opened.values());
    }
}
