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
import org.bukkit.Bukkit;
import org.jetbrains.annotations.ApiStatus;

/** The player data of one module instance or one external connection. */
@ApiStatus.Internal
public final class HostPlayerData implements PlayerDataService {
    private final Scheduler scheduler;
    private final Operators operators;
    private final Map<Class<?>, StoredPlayerData<?>> opened = new LinkedHashMap<>();
    private boolean closed;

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
        if (closed) {
            throw new RejectedExecutionException("Owner unloaded: " + scheduler.owner());
        }
        StoredPlayerData<?> known = opened.get(entity);
        if (known != null) {
            return (PlayerData<T>) known;
        }
        StoredPlayerData<T> data = new StoredPlayerData<>(entity, operators, scheduler);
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

    /** Refuses further calls, and finishes the ones already made within {@code limit} in total. */
    public void close(Duration limit) {
        synchronized (this) {
            closed = true;
        }
        long deadline = System.nanoTime() + limit.toNanos();
        snapshot().forEach(StoredPlayerData::refuse);
        snapshot().forEach(data -> data.finishUntil(deadline));
    }

    private synchronized List<StoredPlayerData<?>> snapshot() {
        return List.copyOf(opened.values());
    }
}
