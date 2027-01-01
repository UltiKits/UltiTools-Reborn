package com.ultikits.ultitools.ui;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletionStage;
import java.util.function.Supplier;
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
 * session open. As of 7.18.0, so does a dialog with a text that cannot be rendered or that is over 65,535 modified
 * UTF-8 bytes. A {@link UiPage} whose first view fails this way ends with {@link CloseReason#INTERRUPTED} instead and
 * also leaves the previous session open. Two cases still end the previous session first: a failure while the finished
 * dialog is being sent, and a dialog of any kind that turns out to be unusable only after the player answered a
 * resource pack prompt. While such a prompt is pending, the previous session ends and the dialog waits for the
 * answer, then its text is rendered again.
 *
 * <p>A question asked with {@link GridSession#ask} does not replace its grid: the grid stays open behind it
 * and comes back when the question ends.
 *
 * <p>{@code show} to a viewer who is offline returns a session that is already not open, with
 * {@code Closed(DISCONNECTED)} chosen; its result completes in a task of the global context. At
 * {@code MONITOR} priority, the quit listener closes all of the viewer's sessions with
 * {@link CloseReason#DISCONNECTED}, including sessions that have not opened yet. As of 7.10.0, sessions that show
 * a container with {@link ContainerSpec.Builder#returnDuringQuit} already end inside the event. For either backend,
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
    /** Opens one multi-step dialog and returns its session. Its intent is the framework waiting notice.
     * @see UiPage
     * @since 7.15.0 */
    @ApiStatus.Experimental
    default <S, A> UiSession<Ack> page(Player viewer, UiPage<S, A> page) {
        throw new UnsupportedOperationException("Pages are not supported by this service");
    }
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
     * The one live container of this owner for {@code key}, created from {@code loader} if there is none. Use it for
     * contents that several viewers can open, such as a stored backpack page, so that no second copy of the same
     * items exists. Call on the server thread; the stage completes there too.
     *
     * <ul>
     * <li>A container that is still live for the key is returned at once and {@code loader} is not called, whatever
     * spec it was created from. It may be {@link ContainerState#COMMITTING}, which refuses gestures until the answer
     * arrives, or {@link ContainerState#FAILED}: check {@link SlotContainer#state()}.</li>
     * <li>While the key's container is ending, for example saving after its last viewer left, the stage waits until
     * it has ended and only then calls {@code loader}, so the load sees the finished save.</li>
     * <li>If that save timed out and the store has still not answered it, the stage fails with
     * {@link CommitPendingException} and {@code loader} is not called; the key opens again once the store answers.
     * A store that answers {@link StoreAnswer.Unknown}, late or not, does not block the key: the loader must then
     * find out itself what was written.</li>
     * <li>Callers that ask while a load is running share its result; their own {@code loader} is not called.</li>
     * </ul>
     *
     * <p>{@code loader} runs on the server thread and may complete its stage on any thread, so read storage
     * asynchronously. The framework sets no time limit on it; bound it yourself, for example with
     * {@code CompletableFuture.orTimeout}. If it throws, fails or yields null, the stage fails and the next call
     * loads again. If the owner unloads first, the stage fails with {@link IllegalStateException} and a late load
     * result is discarded.
     *
     * <p>The key is free again once its container has ended. A container that was never shown does not end by itself,
     * for instance when the player left during the load, so end it when the session ends without having shown it:
     * <pre>{@code
     * ui.container("bag:" + owner + ":" + page, () -> loadPage(owner, page)).thenAccept(bag ->
     *         ui.show(player, grid(bag)).result().thenRun(() -> {
     *             if (!bag.isViewed()) { bag.end(); }
     *         }));
     * }</pre>
     *
     * <p>Known limitation: if a store never completes the stage of a timed-out write, its key cannot be opened again
     * until the owner unloads. Give the write its own limit, so that it always completes. A new copy of the module or
     * a reconnected plugin does not know about writes the previous one left unanswered.
     *
     * <p>Keys are compared exactly and are private to this owner: two modules, two copies of a module, or a module
     * and an external plugin never share one. Containers made by {@link #container(ContainerSpec)} have no key. The
     * guarantee covers this server only; servers sharing one database still need a conditional store.
     *
     * @param key identifies the contents within this owner
     * @param loader supplies the spec, normally with the stored contents as its baseline
     * @return the live container; completes on the server thread
     * @throws IllegalStateException if called off the server thread, or while or after the owner unloads
     * @since 7.10.0
     */
    default CompletionStage<SlotContainer> container(String key, Supplier<? extends CompletionStage<ContainerSpec>> loader) {
        throw new UnsupportedOperationException("Keyed containers are not supported by this service");
    }

    /**
     * The live container that {@link #container(String, Supplier)} made for {@code key}, if any; never loads one.
     * A container that is committing, failed or still ending is included; an ended one is not. Call on the server
     * thread.
     *
     * @param key the key the container was opened with
     * @return the live container, or empty
     * @throws IllegalStateException if called off the server thread
     * @since 7.10.0
     */
    default Optional<SlotContainer> findContainer(String key) {
        throw new UnsupportedOperationException("Keyed containers are not supported by this service");
    }

    /**
     * Gives {@code items} to {@code player}: into the storage slots of their inventory (never armour or off-hand),
     * then attempts to drop the rest at their feet, where no other player can pick it up (as of 7.10.1; see
     * {@link Delivery#dropped()}). Runs in a task of the player's entity context; if that task cannot run because
     * the player has quit, or the player is offline when it runs, nothing is given and every item not yet given is in
     * {@link Delivery#undelivered()}. The same happens on the death screen once the server has removed the dead
     * player's entity, about one second after the death, and during the end credits; deliver again after the respawn.
     * What is given before that stays in the inventory. A {@code Player} kept from before a rejoin receives nothing
     * either, although its {@code isOnline()} is true: get the player again after asynchronous work. As of 7.14.0,
     * neither does a player whose inventory another module or plugin holds with
     * {@link com.ultikits.ultitools.services.PlayerHolds}, because the items would be lost.
     * During the owner's unload, a call on the unloading thread
     * gives at once, before it returns; a call from another thread during the unload, or any call after it, gives
     * nothing and returns a stage already completed with every item undelivered. A connected external plugin is
     * unloaded before its {@code onDisable()} runs, so a call from there gives nothing. The stage always completes
     * normally, exactly once.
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
     * @return false also if the player is offline, their entity is removed, the object is from before a rejoin or
     *     another owner holds the inventory (see {@link #deliver}), or if the owner has unloaded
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
