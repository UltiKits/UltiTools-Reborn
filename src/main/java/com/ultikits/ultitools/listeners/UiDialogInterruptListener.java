package com.ultikits.ultitools.listeners;

import com.ultikits.ultitools.ui.CloseCause;
import com.ultikits.ultitools.ui.dialog.DialogBackend;
import com.ultikits.ultitools.ui.runtime.UiRuntime;
import java.util.Objects;
import java.util.function.BiConsumer;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.jetbrains.annotations.ApiStatus;

/** Observes game-driven Dialog dismissal without changing chest-session close behaviour. */
@ApiStatus.Internal
public final class UiDialogInterruptListener implements Listener {
    private final BiConsumer<Player, CloseCause> interrupt;

    public UiDialogInterruptListener(DialogBackend dialogs) {
        interrupt = Objects.requireNonNull(dialogs, "dialogs")::interrupt;
    }

    /** Also interrupts pages waiting for their first frame.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public UiDialogInterruptListener(DialogBackend dialogs, UiRuntime runtime) {
        interrupt = (player, cause) -> {
            runtime.interruptOpeningPages(player, cause);
            dialogs.interrupt(player, cause);
        };
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDeath(PlayerDeathEvent event) { interrupt.accept(event.getEntity(), CloseCause.DEATH); }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onChangedWorld(PlayerChangedWorldEvent event) {
        interrupt.accept(event.getPlayer(), CloseCause.WORLD_CHANGE);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onInventoryOpen(InventoryOpenEvent event) {
        if (event.getPlayer() instanceof Player player) { interrupt.accept(player, CloseCause.OTHER_SCREEN); }
    }
}
