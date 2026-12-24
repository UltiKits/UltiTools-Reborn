package com.ultikits.ultitools.manager;

import static com.ultikits.ultitools.manager.OwedItemRow.DELIVERED;
import static com.ultikits.ultitools.manager.OwedItemRow.DELIVERING;
import static com.ultikits.ultitools.manager.OwedItemRow.WAITING;

import com.destroystokyo.paper.event.player.PlayerPostRespawnEvent;
import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.entities.Comparison;
import com.ultikits.ultitools.entities.WhereCondition;
import com.ultikits.ultitools.exceptions.DataAccessException;
import com.ultikits.ultitools.exceptions.ErrorCode;
import com.ultikits.ultitools.interfaces.DataOperator;
import com.ultikits.ultitools.scheduling.internal.FrameworkScheduling;
import com.ultikits.ultitools.services.OwedItems;
import com.ultikits.ultitools.services.OwedItems.Outcome;
import com.ultikits.ultitools.ui.UndeliveredHandler;
import com.ultikits.ultitools.ui.runtime.ContainerHost;
import java.io.File;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.logging.Level;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

/**
 * Stores and hands over the items of every {@link OwedItems}. One framework table holds all owners.
 * Nothing is opened, and no table is created, until the first owner injects the service.
 *
 * <p>All storage work runs on one thread. A delivery claims the row there, gives the items on the
 * player's own thread, and writes the result back on the storage thread.
 */
@ApiStatus.Internal
public final class OwedItemManager implements Listener {
    private static final int ATTEMPTS = 3;
    private static final Duration KEEP_FINISHED = Duration.ofDays(30);
    private static final long STOP_WAIT_SECONDS = 10;
    /** Containers use it for items that no player put in. */
    private static final String NOBODY = new UUID(0, 0).toString();

    private final ExecutorService storage = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task, "UltiTools-OwedItems");
        thread.setDaemon(true);
        return thread;
    });
    private final AtomicBoolean opened = new AtomicBoolean();
    private volatile boolean stopping;
    /** Used on the storage thread only. */
    private @Nullable DataOperator<OwedItemRow> table;

    /** Names are the identity on purpose: a module finds its records again after an update or restart. */
    OwedItems serviceFor(boolean module, String name) {
        if (opened.compareAndSet(false, true)) {
            Bukkit.getPluginManager().registerEvents(this, UltiTools.getInstance());
            storage.execute(this::removeFinished);
        }
        return new Owned(this, (module ? "module:" : "plugin:") + name);
    }

    private record Owned(OwedItemManager manager, String owner) implements OwedItems {
        @Override public CompletionStage<Outcome> give(UUID player, List<ItemStack> items, String reason) {
            Objects.requireNonNull(player, "player");
            checkReason(reason);
            List<ItemStack> stacks = ContainerHost.deliveryStacks(items);
            if (stacks.isEmpty()) { return CompletableFuture.completedStage(Outcome.DELIVERED); }
            OwedItemRow row;
            try {
                row = OwedItemRow.of(owner, player, reason, stacks);
            } catch (RuntimeException failure) { // NOPMD - Paper does not specify what it throws for an item it cannot write
                throw new IllegalArgumentException("Cannot serialize the items: " + OwedItemRow.describe(stacks), failure);
            }
            return manager.give(row, stacks).minimalCompletionStage();
        }
        @Override public CompletionStage<Outcome> deliver(Player player) {
            return manager.deliver(Objects.requireNonNull(player, "player"), owner).minimalCompletionStage();
        }
        @Override public UndeliveredHandler handler(String reason) {
            checkReason(reason);
            return (player, items) -> give(player, items, reason);
        }
        private static void checkReason(String reason) {
            if (reason.isBlank() || reason.length() > MAX_REASON_LENGTH) {
                throw new IllegalArgumentException("reason must have 1 to " + MAX_REASON_LENGTH + " characters");
            }
        }
    }

    /** Waiting items of every owner: their module may be renamed or gone, but the player is still owed. */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) { deliverAll(event.getPlayer()); }

    /** A dead player receives nothing, because respawning can clear the inventory. */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onRespawn(PlayerPostRespawnEvent event) { deliverAll(event.getPlayer()); }

    private void deliverAll(Player player) {
        deliver(player, null).whenComplete((outcome, failure) -> {
            if (failure != null) { log(Level.WARNING, "Could not deliver the items owed to " + player.getUniqueId(), failure); }
        });
    }

    private CompletableFuture<Outcome> give(OwedItemRow row, List<ItemStack> items) {
        if (row.getPlayer().equals(NOBODY)) {
            log(Level.WARNING, "Owed-item record " + row.getId() + " of " + row.getOwner() + " (" + row.getReason()
                    + ") belongs to no player, so nobody will receive it: " + OwedItemRow.describe(items), null);
        }
        CompletableFuture<Outcome> result = onStorage(() -> {
            store(row);
            // Looked up after storing: a player who joins later finds the row through the join event.
            Player player = Bukkit.getPlayer(UUID.fromString(row.getPlayer()));
            return player == null ? CompletableFuture.completedFuture(Outcome.WAITING) : handOver(row, player);
        });
        return result.whenComplete((outcome, failure) -> {
            if (failure != null) {
                log(Level.SEVERE, "Items owed to " + row.getPlayer() + " by " + row.getOwner() + " (" + row.getReason()
                        + ") could not be stored as record " + row.getId() + ": " + OwedItemRow.describe(items)
                        + ". As Base64 of ItemStack#serializeItemsAsBytes: " + row.getItems(), failure);
            }
        });
    }

    private CompletableFuture<Outcome> deliver(Player player, @Nullable String owner) {
        return onStorage(() -> {
            // One query, so a record that another server claims or releases meanwhile cannot be missed.
            List<OwedItemRow> owed = rows().getAll(WhereCondition.eq("player", player.getUniqueId().toString()),
                    WhereCondition.eq("finished", 0L)).stream()
                    .filter(row -> owner == null || owner.equals(row.getOwner()))
                    .sorted(Comparator.comparingLong(OwedItemRow::getCreated)).toList();
            Outcome atBest = owed.stream().allMatch(row -> row.getState().equals(WAITING)) ? Outcome.DELIVERED : Outcome.UNCLEAR;
            return handOverAll(owed.stream().filter(row -> row.getState().equals(WAITING)).iterator(), player, atBest);
        });
    }

    private CompletableFuture<Outcome> onStorage(Supplier<CompletableFuture<Outcome>> work) {
        try {
            return CompletableFuture.supplyAsync(work, storage).thenCompose(Function.identity());
        } catch (RejectedExecutionException stopped) {
            return CompletableFuture.failedFuture(stopped);
        }
    }

    private CompletableFuture<Outcome> handOverAll(Iterator<OwedItemRow> rows, Player player, Outcome worst) {
        if (!rows.hasNext()) { return CompletableFuture.completedFuture(worst); }
        return handOver(rows.next(), player).thenCompose(outcome ->
                handOverAll(rows, player, outcome.compareTo(worst) > 0 ? outcome : worst));
    }

    /** Runs on the storage thread, and the result completes there. */
    private CompletableFuture<Outcome> handOver(OwedItemRow row, Player player) {
        if (stopping) { return CompletableFuture.completedFuture(Outcome.WAITING); }
        List<ItemStack> items;
        String seen = row.getClaim();
        try {
            items = row.readItems();
            row.setState(DELIVERING);
            row.setClaim(UUID.randomUUID().toString());
            row.setServer(serverLabel());
            row.setStarted(System.currentTimeMillis());
            if (!replace(row, WAITING, seen)) { return CompletableFuture.completedFuture(Outcome.WAITING); }
        } catch (IllegalArgumentException unreadable) {
            log(Level.WARNING, "Owed-item record " + row.getId() + " stays stored: " + unreadable.getMessage(), unreadable);
            return CompletableFuture.completedFuture(Outcome.WAITING);
        } catch (DataAccessException failure) {
            log(Level.WARNING, "Owed-item record " + row.getId() + " was not delivered, but may be stored as "
                    + DELIVERING, failure);
            return CompletableFuture.completedFuture(Outcome.UNCLEAR);
        }
        AtomicBoolean started = new AtomicBoolean();
        CompletableFuture<List<ItemStack>> remaining;
        try {
            remaining = FrameworkScheduling.scheduler().entity(player).supply(() -> {
                started.set(true);
                return insert(player, items);
            });
        } catch (RuntimeException notScheduled) { // NOPMD - the server is stopping; each scheduler layer refuses in its own way
            return CompletableFuture.completedFuture(settle(row, items));
        }
        return remaining.handleAsync((left, failure) -> {
            if (failure == null) { return settle(row, left); }
            // The player left, or the server is stopping, before the first item was given.
            if (!started.get()) { return settle(row, items); }
            log(Level.SEVERE, "The delivery of owed-item record " + row.getId() + " to " + row.getPlayer()
                    + " failed halfway. The player may have some of these items: " + OwedItemRow.describe(items), failure);
            return Outcome.UNCLEAR;
        }, storage);
    }

    /** Runs on the player's thread. Returns what the player did not receive. */
    private static List<ItemStack> insert(Player player, List<ItemStack> items) {
        if (!player.isOnline() || player.isDead()) { return items; }
        List<ItemStack> left = new ArrayList<>();
        for (ItemStack item : items) { left.addAll(player.getInventory().addItem(item.clone()).values()); }
        if (!left.equals(items)) {
            try {
                // Without this, a crash before the next autosave takes the items back while the record says delivered.
                player.saveData();
            } catch (RuntimeException failure) { // NOPMD - the items are in the inventory whatever the server throws here
                log(Level.WARNING, "Could not save " + player.getName() + " after delivering owed items", failure);
            }
        }
        return left;
    }

    private Outcome settle(OwedItemRow row, List<ItemStack> left) {
        try {
            if (left.isEmpty()) {
                row.setState(DELIVERED);
                row.setFinished(System.currentTimeMillis());
            } else {
                row.setState(WAITING);
                row.writeItems(left);
            }
            if (replace(row, DELIVERING, row.getClaim())) { return left.isEmpty() ? Outcome.DELIVERED : Outcome.WAITING; }
            log(Level.WARNING, "Owed-item record " + row.getId() + " was changed while its delivery to "
                    + row.getPlayer() + " was running", null);
        } catch (RuntimeException failure) { // NOPMD - whatever failed, the record no longer says what the player has
            log(Level.SEVERE, "Owed-item record " + row.getId() + " stays " + DELIVERING + " although its delivery to "
                    + row.getPlayer() + " ended. Not given: "
                    + (left.isEmpty() ? "nothing" : OwedItemRow.describe(left)), failure);
        }
        return Outcome.UNCLEAR;
    }

    private DataOperator<OwedItemRow> rows() {
        if (table == null) {
            UltiTools framework = UltiTools.getInstance();
            table = framework.getDataStore().getOperator(
                    new DataScope("UltiTools", framework.getDataFolder(), Set.of(OwedItemRow.class)), OwedItemRow.class);
        }
        return table;
    }

    /** The id is new, so finding it stored can only mean that an earlier attempt of this call succeeded. */
    private void store(OwedItemRow row) {
        retrying(() -> rows().transaction(() -> rows().insertIfAbsent(row)));
    }

    /**
     * Writes the row if the stored one still has this state and claim. The transaction makes the JSON
     * backend write to disk at once. After a lost connection the next attempt looks at the stored row
     * first, because the failed one may have been written. It looks again after an update that matched
     * nothing, because the failed one may have been committed between that look and the update.
     */
    private boolean replace(OwedItemRow row, String state, @Nullable String claim) {
        return retrying(() -> {
            return isStored(row) || rows().transaction(() -> rows().updateIf(row, WhereCondition.eq("state", state),
                    WhereCondition.eq("claim", claim))) || isStored(row);
        });
    }

    private boolean isStored(OwedItemRow row) {
        OwedItemRow stored = rows().getById(row.getId());
        return stored != null && stored.sameAttempt(row);
    }

    private <T> T retrying(Callable<T> write) {
        Exception failure = null;
        for (int attempt = 0; attempt < ATTEMPTS; attempt++) {
            try {
                return write.call();
            } catch (Exception e) { // NOPMD - DataOperator#transaction declares Exception
                failure = e;
            }
        }
        throw new DataAccessException(ErrorCode.DATA_OPERATION_FAILED, "Owed items could not be written", failure);
    }

    private void removeFinished() {
        try {
            rows().del(WhereCondition.builder().column("finished").value(0L).comparison(Comparison.GREATER).build(),
                    WhereCondition.builder().column("finished").comparison(Comparison.LESS)
                            .value(System.currentTimeMillis() - KEEP_FINISHED.toMillis()).build());
        } catch (RuntimeException failure) { // NOPMD - the next use opens the table again
            log(Level.WARNING, "Could not open the table of owed items", failure);
        }
    }

    /** Tells an administrator which server it was: its folder, host and port. */
    private static String serverLabel() {
        String host;
        try {
            host = InetAddress.getLocalHost().getHostName();
        } catch (UnknownHostException unresolved) {
            host = "unknown host";
        }
        String label = new File("").getAbsoluteFile().getName() + " (" + host + ":" + Bukkit.getPort() + ")";
        return label.substring(0, Math.min(label.length(), 255));
    }

    /** Called while the data stores are still open and the framework scheduler is not. */
    void close() {
        stopping = true;
        storage.shutdown();
        try {
            if (!storage.awaitTermination(STOP_WAIT_SECONDS, TimeUnit.SECONDS)) {
                log(Level.SEVERE, "Items owed to players were still being stored after " + STOP_WAIT_SECONDS
                        + " seconds and can be lost", null);
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private static void log(Level level, String message, @Nullable Throwable failure) {
        Bukkit.getLogger().log(level, "[UltiTools-API] " + message, failure);
    }
}
