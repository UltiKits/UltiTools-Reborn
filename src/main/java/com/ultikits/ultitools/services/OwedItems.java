package com.ultikits.ultitools.services;

import com.ultikits.ultitools.ui.UndeliveredHandler;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletionStage;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.NotNull;

/**
 * Keeps items owed to players until they can receive them. Inject it into a module or into a
 * connected external plugin.
 *
 * <pre>{@code
 * owed.give(winner.getUniqueId(), prizes, "tournament prize");
 *
 * ContainerSpec.storage(27).disposition(Disposition.RETURN_TO_CONTRIBUTORS)
 *         .undelivered(owed.handler("trade window"))
 *         .build();
 * }</pre>
 *
 * <p>The items are stored first, in the configured data store. An online player then receives them,
 * and any other player receives them on their next join. They go into the storage slots of the
 * inventory and are never dropped. What does not fit stays stored for the next {@link #deliver},
 * respawn or join. A dead player receives nothing until they respawn, and, as of 7.14.0, a player whose inventory
 * is held with {@link PlayerHolds} receives nothing until they have their own again.
 *
 * <p><b>Crashes.</b> A record is marked as being delivered before the first item is handed over, and
 * as delivered after the player's data was saved. A normal stop that cancels a queued delivery
 * before it starts returns the items to waiting. If the server crashes in between, nobody can tell
 * whether the player has the items. Such a record is never delivered again automatically:
 * an administrator lists it with {@code /ul owed list} and decides to owe the items again or to write
 * them off. A record
 * that is waiting is always delivered at most once, also when several servers share one MySQL
 * database.
 *
 * <p><b>Several servers.</b> Servers that share one database also share the records. The next server
 * that the player joins hands over the items, which is not necessarily the server that owes them.
 * Do not share the database between servers whose inventories are separate.
 *
 * <p><b>Limits.</b> This relies on the server saving player data. If another plugin replaces the
 * inventory after a join, for example to synchronise it between servers or to hide it until the
 * player has logged in, items delivered before that can be lost.
 *
 * <p><b>Owners.</b> Records belong to the module or external plugin by its name, and
 * {@link #deliver} only touches the caller's own. Joins and respawns deliver the records of every
 * owner, so items still reach the player after their owner was renamed or removed, as long as one
 * loaded module or plugin injects this service.
 *
 * <p>Methods may be called from any thread. The returned stages complete on a framework thread that
 * also does the storage work: do not block in their continuations, and use
 * {@code scheduler.global()} for work on the server. A write is never part of the caller's transaction.
 *
 * @since 7.10.0
 */
@ApiStatus.NonExtendable
public interface OwedItems {
    /** Longest accepted {@code reason}, in characters. */
    int MAX_REASON_LENGTH = 255;

    /** What happened to the items. Constants may be added, so handle others like {@link #UNCLEAR}. */
    enum Outcome {
        /** The player has all of them. */
        DELIVERED,
        /** Some or all are stored and will be delivered later. */
        WAITING,
        /**
         * A delivery started and did not finish cleanly, or is still running. The player may have some
         * or all of the items.
         */
        UNCLEAR
    }

    /**
     * Stores {@code items} for a player and hands them over now if possible. Once the stage completes
     * normally, the items are the framework's responsibility: do not give them again.
     *
     * @param player who the items are owed to
     * @param items  the items, which are copied. Empty stacks are ignored
     * @param reason a short note for administrators, such as where the items come from
     * @return the outcome. It fails if the items could not be stored, and with
     *         {@link com.ultikits.ultitools.exceptions.CommitOutcomeUnknownException} if they may have been stored
     *         because the database did not confirm it. Do not give them again in that case: a stored record is
     *         delivered later. The log says which of the two it was, with the record's id and the items, listed
     *         and serialized. A callback on the stage may receive either failure inside a
     *         {@link java.util.concurrent.CompletionException}, so check the type of its {@code getCause()}
     * @throws IllegalArgumentException if {@code reason} is blank or too long, or an item cannot be
     *         serialized
     */
    @NotNull CompletionStage<Outcome> give(@NotNull UUID player, @NotNull List<ItemStack> items, @NotNull String reason);

    /**
     * Hands over what this owner still owes to an online player, for example after they made room.
     *
     * @return {@link Outcome#DELIVERED} if this owner owes the player nothing more,
     *         {@link Outcome#UNCLEAR} if the result of any delivery to the player is unknown, also of an
     *         earlier one, and otherwise {@link Outcome#WAITING}
     */
    @NotNull CompletionStage<Outcome> deliver(@NotNull Player player);

    /**
     * An undelivered handler for {@code ContainerSpec}, which calls {@link #give} with this reason.
     * Items that no player put into the container are stored too, but nobody receives them. A warning
     * in the log lists them.
     *
     * @throws IllegalArgumentException if {@code reason} is blank or too long
     */
    @NotNull UndeliveredHandler handler(@NotNull String reason);
}
