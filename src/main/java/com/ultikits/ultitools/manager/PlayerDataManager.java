package com.ultikits.ultitools.manager;

import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.api.ExternalPluginAdapter;
import com.ultikits.ultitools.api.UltiToolsAPI;
import com.ultikits.ultitools.interfaces.DataOperator;
import com.ultikits.ultitools.playerdata.PlayerDataService;
import com.ultikits.ultitools.playerdata.internal.HostPlayerData;
import com.ultikits.ultitools.scheduling.Scheduler;
import java.time.Duration;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

/** Tells every host's {@link PlayerDataService} who is online, and ends it with its host. */
@ApiStatus.Internal
final class PlayerDataManager implements Listener {
    /** As long as an unload waits for async commands. */
    private static final Duration UNLOAD_WAIT = Duration.ofSeconds(10);

    private final Map<Object, HostPlayerData> hosts = new IdentityHashMap<>();

    synchronized PlayerDataService serviceFor(Object ownerToken, Scheduler scheduler) {
        return serviceFor(ownerToken, scheduler, operatorsOf(ownerToken));
    }

    /** For rows of the framework itself, which are no entity of a module or external plugin. */
    synchronized PlayerDataService serviceFor(Object ownerToken, Scheduler scheduler, HostPlayerData.Operators operators) {
        return hosts.computeIfAbsent(ownerToken, owner -> new HostPlayerData(scheduler, operators));
    }

    private static HostPlayerData.Operators operatorsOf(Object ownerToken) {
        if (ownerToken instanceof UltiToolsPlugin module) {
            return module::getDataOperator;
        }
        ExternalPluginAdapter adapter = (ExternalPluginAdapter) ownerToken;
        return new HostPlayerData.Operators() {
            @Override
            public <T extends BaseDataEntity<String>> DataOperator<T> open(Class<T> entity) {
                return UltiToolsAPI.getDataOperator(adapter.getJavaPlugin(), entity);
            }
        };
    }

    /** Must run before the host's scheduler is retired, because until then changes are stored on its tasks. */
    void beginUnload(Object ownerToken) {
        HostPlayerData data = hostOf(ownerToken);
        if (data != null) {
            data.beginClose(UNLOAD_WAIT);
        }
    }

    /** Must run after the host's scheduler is retired, because that calls back code that may change rows. */
    void unload(Object ownerToken) {
        HostPlayerData data = hostOf(ownerToken);
        if (data != null) {
            data.close(UNLOAD_WAIT);
            synchronized (this) {
                hosts.remove(ownerToken);
            }
        }
    }

    private synchronized @Nullable HostPlayerData hostOf(Object ownerToken) {
        return hosts.get(ownerToken);
    }

    private synchronized List<HostPlayerData> snapshot() {
        return List.copyOf(hosts.values());
    }

    /** First, so that the rows are on their way when a module's own join listener runs. */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onJoin(PlayerJoinEvent event) {
        snapshot().forEach(data -> data.joined(event.getPlayer().getUniqueId()));
    }

    /** After the listeners of every lower priority, which still see the rows. */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        snapshot().forEach(data -> data.left(event.getPlayer().getUniqueId()));
    }
}
