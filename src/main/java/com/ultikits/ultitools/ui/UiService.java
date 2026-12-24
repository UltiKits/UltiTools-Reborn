package com.ultikits.ultitools.ui;

import java.util.List;
import java.util.concurrent.CompletionStage;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.ApiStatus;

/**
 * Shows intents. An injected service belongs to one module or one external plugin connection.
 * May be called from any thread.
 *
 * <p>A player has at most one open session. When an intent opens for a player who has one, the previous
 * session ends with {@link CloseReason#REPLACED} and its screen is closed before the new one opens. An intent
 * that no backend supports ends with {@link CloseReason#UNSUPPORTED}, opens nothing and leaves the previous
 * session open. The one exception is a question asked with {@link GridSession#ask}: its grid stays open behind it
 * and comes back when the question ends.
 *
 * <p>{@code show} to a viewer who is offline returns a session that is already not open, with
 * {@code Closed(DISCONNECTED)} chosen; its result completes in a task of the global context. At
 * {@code MONITOR} priority, the quit listener closes all of the viewer's sessions with
 * {@link CloseReason#DISCONNECTED}, including sessions that have not opened yet. For either backend,
 * the first-open task can only discover that the viewer has gone offline if {@code show} is called
 * after quit handling or concurrently with it from another thread. It selects the same close reason.
 *
 * <p>Both backends first close the player's own backpack menu if its cursor or crafting inputs are nonempty,
 * letting vanilla return items to storage or drop overflow. Empty backpacks receive no extra close.
 * A rejected first chest open or title reopen ends with {@link CloseReason#INTERRUPTED}; its container
 * bindings are released through the normal close/commit path. A quit still selects DISCONNECTED.
 *
 * <p>A shown Dialog ends with {@link CloseReason#INTERRUPTED} if the player dies, changes worlds, or another
 * inventory opens. Other plugins' dialogs have no server-side replacement signal, so undetectable interruptions
 * still rely on {@link ShowOptions#timeout()}. If another plugin's dialog covers this one, timeout dismisses the
 * visible dialog even though it belongs to that plugin. Give long-lived dialogs a suitable timeout.
 *
 * <p>Unloading the owning module or disconnecting the owning plugin on the server thread ends every
 * incomplete session of that owner: before the unload or disconnect returns, each screen is closed and each result completed, with
 * {@code Closed(OWNER_UNLOADED)} or with the outcome already chosen if there was one. Stopping the server
 * unloads modules and disconnects plugins, so no session is left incomplete. {@code show} during or after teardown returns a session
 * whose result is already {@code Closed(OWNER_UNLOADED)} and opens nothing.
 */
@ApiStatus.NonExtendable
public interface UiService {
    /** Owning module or external plugin name, for diagnostics. */
    String owner();
    /** Shows an intent with intent-dependent defaults. */
    <R> UiSession<R> show(Player viewer, UiIntent<R> intent);
    /** Shows an intent with explicit options. */
    <R> UiSession<R> show(Player viewer, UiIntent<R> intent, ShowOptions options);
    /** Shows a grid with intent-dependent defaults. */
    GridSession show(Player viewer, Grid grid);
    /** Shows a grid with explicit options. */
    GridSession show(Player viewer, Grid grid, ShowOptions options);

    /**
     * A new container owned by this module or external plugin connection. Call on the server thread.
     * @throws IllegalStateException if called off that thread, or while or after the owner unloads
     */
    SlotContainer container(ContainerSpec spec);

    /**
     * Gives {@code items} to {@code player}: into the storage slots of their inventory (never armour or off-hand),
     * then attempts to drop the rest at their feet. Runs in a task of the player's entity context; if that task cannot run because
     * the player has quit, or the player is offline when it runs, nothing is given and every item not yet given is in
     * {@link Delivery#undelivered()}. During the owner's unload, a call on the unloading thread gives at once, before
     * it returns; a call from another thread during the unload, or any call after it, gives nothing and returns a
     * stage already completed with every item undelivered. The stage always completes normally, exactly once.
     * May be called from any thread.
     */
    CompletionStage<Delivery> deliver(Player player, List<ItemStack> items);

    /**
     * Whether {@link #deliver} would now put every one of {@code items} into {@code player}'s inventory, dropping
     * nothing. It uses the algorithm of {@code deliver} and changes nothing. Deliveries this service has accepted for
     * the player but not yet made count as taking their space first; those of other owners do not. An empty list fits.
     *
     * <p>This is not a reservation. The inventory can change before the items are given, so ask right before taking
     * payment, call {@code deliver} in the same handler, and still handle {@link Delivery#dropped()} and
     * {@link Delivery#undelivered()}. Call on the server thread.
     * @return false also if the player is offline or the owner has unloaded
     * @throws IllegalStateException if called off the server thread
     * @throws UnsupportedOperationException from an implementation, such as a test double, that predates this method
     * @since 7.10.0
     */
    default boolean canDeliver(Player player, List<ItemStack> items) {
        throw new UnsupportedOperationException("canDeliver");
    }

    /**
     * Whether {@code inventory} is the top inventory of a chest screen that this service showed. The answer is
     * already right while {@link org.bukkit.event.inventory.InventoryOpenEvent} is being called, so a listener that
     * blocks other screens can let its own through. False for screens of other modules and plugins, for the player's
     * own inventory and for every inventory the framework did not create. It does not tell whether the screen is
     * still open. Dialogs have no inventory. Call on the server thread.
     * @throws UnsupportedOperationException from an implementation, such as a test double, that predates this method
     * @since 7.10.0
     */
    default boolean owns(Inventory inventory) {
        throw new UnsupportedOperationException("owns");
    }
}
