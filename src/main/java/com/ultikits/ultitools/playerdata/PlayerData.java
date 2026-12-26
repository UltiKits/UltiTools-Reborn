package com.ultikits.ultitools.playerdata;

import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.entities.ModifyResult;
import com.ultikits.ultitools.interfaces.DataOperator;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.Predicate;
import org.jetbrains.annotations.ApiStatus;

/**
 * One row per player, kept in memory while the player is online. Get it from
 * {@link PlayerDataService#of}.
 * <p>
 * The row is read off the server thread when the player joins, and dropped at {@code MONITOR}
 * priority of their {@code PlayerQuitEvent}: a quit listener that needs the copy must use a lower
 * priority. A load that finishes after the player left or joined again
 * is ignored. A load that fails is logged once and repeated, first after 5 seconds and later up to
 * every 60 seconds, until it succeeds or the player leaves. Until then {@link #get} answers "not
 * loaded", never "no row".
 * <p>
 * Reads and changes of one player's row run one after another in the order they were called, each on
 * an async thread. All methods can be called from any thread, and none of them waits for storage.
 * <p>
 * <b>The copy can be older than storage.</b> It does not see writes made through a
 * {@link DataOperator} or by another server that shares the database. {@link #change} always starts
 * from the stored row, so such an old copy never overwrites newer data. Decide anything that must be
 * right, such as whether a player can afford something, inside the function you pass to it. Call
 * {@link #load} to refresh the copy.
 *
 * @param <T> the entity type
 * @since 7.10.0
 */
@ApiStatus.NonExtendable
public interface PlayerData<T extends BaseDataEntity<String>> {

    /**
     * Returns the copy in memory. Never reads storage, so it can be called on every tick.
     *
     * @param playerId the player
     * @return the copy; not loaded if the player is offline
     */
    PlayerRow<T> get(UUID playerId);

    /**
     * Reads the row from storage, also for an offline player. If the player is online, the copy is
     * replaced before the future completes. If the read fails, the copy stays as it is.
     *
     * @param playerId the player
     * @return a future with the row, always loaded. It fails with the exception of the failed read,
     *         and it completes on an async thread
     * @throws RejectedExecutionException if the owner is unloaded
     */
    CompletableFuture<PlayerRow<T>> load(UUID playerId);

    /**
     * Changes the stored row with {@link DataOperator#modify}, also for an offline player. If the
     * player has no row, {@code change} receives a new entity, which is stored if it returns
     * {@code true}. If the player is online, the copy is read again before the future completes.
     * <pre>{@code
     * wallets.change(player.getUniqueId(), row -> {
     *     if (row.getCash() < price) {
     *         return false; // nothing to write
     *     }
     *     row.setCash(row.getCash() - price);
     *     return true;
     * }).thenAcceptAsync(result -> {
     *     if (result == ModifyResult.WRITTEN) {
     *         // hand out the item here
     *     }
     * }, scheduler.entity(player));
     * }</pre>
     * If the player has quit by then, {@code scheduler.entity(player)} takes no more tasks: the item is
     * not handed out, and the stage that {@code thenAcceptAsync} returns fails with a
     * {@link RejectedExecutionException}. Handle that if the change took something from the player, for
     * example with a second change that gives it back. An unload can also cancel a hand-out that was
     * already accepted, and then that stage never completes. If the change took something, submit the
     * hand-out with {@link com.ultikits.ultitools.scheduling.TaskContext#runOrElse} instead, which
     * reports both cases.
     * <p>
     * <b>The function runs on an async thread, can run more than once, and a run can be thrown
     * away.</b> Only read and edit the row it receives: do not use the server API, send messages or
     * move items in it. It never joins a transaction of the calling thread.
     * <p>
     * Do not wait for another {@code load} or {@code change} of the same player inside the function,
     * or in a stage added to the future without {@code Async}: that call cannot start before this one
     * has ended.
     * <p>
     * <b>Failures.</b> A change that failed or ended {@link ModifyResult#CONTENDED} is also logged as
     * a warning, so an ignored future does not hide it. It is not repeated. If the connection broke
     * during the write, the change may or may not have been stored.
     * <p>
     * As of 7.12.1, a change on SQLite is repeated from its read on, for about 30 seconds, while other code
     * or another program keeps the database file locked for writing. It fails only after that, with nothing
     * stored. Later changes of the same player wait for it. Until 7.12.0 it failed after about 3 seconds.
     * Do not wait for another change, or for the server thread, in {@code onUpdate} or {@code onCreate} of the
     * entity: on SQLite no other player data of the module or plugin is stored meanwhile, for up to 30 seconds.
     * <p>
     * <b>Unload.</b> Unloading a module and disconnecting a plugin wait up to 10 seconds for its changes
     * that were already called. Stopping the server does so for one module or plugin after another. That
     * happens before {@code @PreDestroy} and {@code unregisterSelf()} run, where this method throws.
     * Changes are stored right away, so there is nothing to save there.
     * <p>
     * As of 7.11.0, you can also give something back with this method while the unload waits: in a
     * {@code runOrElse} callback that receives {@code OWNER_UNLOADED}, in what depends on an
     * {@code EconomyUtils.purchase} that the unload ends, and in a stage added without {@code Async} to
     * the future of an earlier change. The unload waits for these changes too, within the same 10
     * seconds. Do not wait for the change in the callback: it can run inside a stage of the change before
     * it, and then the wait ends only with the 10 seconds. A stage added with {@code Async} can come too
     * late: the unload does not wait for other thread pools, and your schedulers already refuse tasks.
     * Such a callback can run while changes called before it are still being stored. This method queues
     * behind them, but {@link DataOperator#modify} does not, so prefer this method there.
     * <p>
     * When the 10 seconds are over, changes that have not started are dropped and their futures fail with
     * a {@link RejectedExecutionException}. A change that is running may still be stored. If a callback
     * could be waiting for it, its future fails with a {@link java.util.concurrent.TimeoutException}.
     * <b>That means nobody knows whether it was stored.</b> Do not give anything back and do not repeat the
     * change because of it; check the row first. As of 7.11.0, the unload does not wait for the stages of
     * these futures, so they can still run after {@code @PreDestroy} or after storage has closed.
     * Dropped, running and refused changes are logged as warnings with the player's UUID.
     *
     * @param playerId the player
     * @param change   edits the row it receives, and returns {@code true} to store it or {@code false}
     *                 to leave storage as it is
     * @return a future with {@link ModifyResult#WRITTEN}, {@link ModifyResult#UNCHANGED} or
     *         {@link ModifyResult#CONTENDED}. It fails with what {@code change} or storage threw, and it
     *         completes on an async thread
     * @throws RejectedExecutionException if the owner is unloaded
     */
    CompletableFuture<ModifyResult> change(UUID playerId, Predicate<? super T> change);
}
