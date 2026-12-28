package com.ultikits.testfixtures.quitcache;

import com.ultikits.ultitools.annotations.PlayerCache;
import com.ultikits.ultitools.annotations.PlayerCacheSaver;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;

/** The same listener and cache in two separately scanned packages. */
public abstract class QuitProbe implements Listener, PlayerCacheSaver {
    @PlayerCache(saveBeforeRemove = true)
    public final Map<UUID, String> entries = new HashMap<>();
    public final List<String> observations = new ArrayList<>();
    public Runnable atNormal = () -> {};
    public boolean failSave;

    @EventHandler public void join(PlayerJoinEvent event) {
        entries.put(event.getPlayer().getUniqueId(), "joined");
    }

    @Override public void savePlayerData(UUID id) {
        observations.add("save " + entries.get(id));
        if (failSave) throw new IllegalStateException("test save failure");
    }

    private void record(String priority, PlayerQuitEvent event) {
        observations.add(priority + " " + entries.get(event.getPlayer().getUniqueId()));
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void lowest(PlayerQuitEvent event) { record("lowest", event); }

    @EventHandler(priority = EventPriority.LOW)
    public void low(PlayerQuitEvent event) { record("low", event); }

    @EventHandler public void normal(PlayerQuitEvent event) {
        record("normal", event);
        atNormal.run();
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void high(PlayerQuitEvent event) { record("high", event); }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void highest(PlayerQuitEvent event) { record("highest", event); }

    @EventHandler(priority = EventPriority.MONITOR)
    public void monitor(PlayerQuitEvent event) { record("monitor", event); }
}
