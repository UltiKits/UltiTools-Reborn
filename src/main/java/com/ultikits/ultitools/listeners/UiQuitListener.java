package com.ultikits.ultitools.listeners;

import com.ultikits.ultitools.ui.runtime.UiRuntime;
import java.util.Objects;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.jetbrains.annotations.ApiStatus;

/** Returns opted-in items before other quit handlers, and retires the viewer lane after all ordinary ones. */
@ApiStatus.Internal
public final class UiQuitListener implements Listener {
    private final UiRuntime runtime;

    public UiQuitListener(UiRuntime runtime) {
        this.runtime = Objects.requireNonNull(runtime, "runtime");
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onQuitStart(PlayerQuitEvent event) {
        runtime.returnDuringQuit(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        runtime.quit(event.getPlayer());
    }
}
