package com.ultikits.ultitools.ui.runtime;

import com.ultikits.ultitools.scheduling.Scheduler;
import com.ultikits.ultitools.ui.Ack;
import com.ultikits.ultitools.ui.CloseReason;
import com.ultikits.ultitools.ui.ContainerSpec;
import com.ultikits.ultitools.ui.Delivery;
import com.ultikits.ultitools.ui.Grid;
import com.ultikits.ultitools.ui.GridSession;
import com.ultikits.ultitools.ui.ShowOptions;
import com.ultikits.ultitools.ui.SlotContainer;
import com.ultikits.ultitools.ui.UiIntent;
import com.ultikits.ultitools.ui.UiPage;
import com.ultikits.ultitools.ui.UiResult;
import com.ultikits.ultitools.ui.UiService;
import com.ultikits.ultitools.ui.UiSession;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.function.IntConsumer;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.logging.LogRecord;
import org.bukkit.Bukkit;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

/** One module copy's view of the shared session registry and item-delivery lifecycle. */
@ApiStatus.Internal
final class RuntimeUiService implements UiService, ContainerHost {
    final UiRuntime runtime;
    final UiOwner ownerIdentity;
    boolean unloaded;
    boolean unloading;
    @Nullable Thread unloadingThread;
    /** When a restored screen was last reported, on the runtime's monotonic clock. */
    @Nullable Long restoredWarningAt;
    private final List<PendingDelivery> pendingDeliveries = new ArrayList<>();
    private final Function<Player, InventoryHold> holds;

    RuntimeUiService(UiRuntime runtime, UiOwner owner, boolean unloaded, Function<Player, InventoryHold> holds) {
        this.holds = holds;
        this.runtime = runtime;
        ownerIdentity = owner;
        this.unloaded = unloaded;
    }
    @Override public String owner() { return ownerIdentity.name(); }
    /** Whether this owner took the player's own inventory. */
    boolean holds(Player player) { return holds.apply(player) == InventoryHold.OWN; }
    @Override public boolean holds(UUID id) {
        Player player = Bukkit.getPlayer(id);
        return player != null && holds(player);
    }
    @Override public <R> UiSession<R> show(Player viewer, UiIntent<R> intent) {
        return show(viewer, intent, ShowOptions.defaults());
    }
    @Override public <S, A> CompletionStage<UiResult<Ack>> page(Player viewer, UiPage<S, A> page) {
        return start(new RuntimePageSession<>(this, Objects.requireNonNull(viewer, "viewer"),
                Objects.requireNonNull(page, "page")), ShowOptions.defaults()).result();
    }
    @Override public GridSession show(Player viewer, Grid grid) { return show(viewer, grid, ShowOptions.defaults()); }
    @Override public GridSession show(Player viewer, Grid grid, ShowOptions options) {
        return (GridSession) show(viewer, (UiIntent<Ack>) Objects.requireNonNull(grid, "grid"), options);
    }
    @Override public <R> UiSession<R> show(Player viewer, UiIntent<R> intent, ShowOptions options) {
        Objects.requireNonNull(viewer, "viewer");
        Objects.requireNonNull(intent, "intent");
        Objects.requireNonNull(options, "options");
        if (intent instanceof Grid grid && runtime.isServerThread()) { RuntimeGridSession.validateContainers(grid); }
        return start(newSession(viewer, intent), options);
    }
    /**
     * Registers a new session and queues its opening.
     * @param <R> the answer type
     */
    <R> UiSession<R> start(RuntimeSession<R> session, ShowOptions options) {
        if (runtime.add(session)) {
            session.choose(new UiResult.Closed<>(CloseReason.OWNER_UNLOADED));
            session.closeAndComplete();
        } else if (!runtime.isConnected(session.viewer)) {
            session.requestClose(CloseReason.DISCONNECTED);
        } else {
            if (runtime.isServerThread()) { session.expectBindings(); }
            session.dispatch(() -> session.openTask(options));
        }
        return session;
    }
    @SuppressWarnings("unchecked") // The sealed Grid intent always has Ack as its answer type.
    private <R> RuntimeSession<R> newSession(Player viewer, UiIntent<R> intent) {
        if (intent instanceof Grid grid) { return (RuntimeSession<R>) new RuntimeGridSession(this, viewer, grid); }
        return new RuntimeSession<>(this, viewer, intent, null);
    }
    @Override public SlotContainer container(ContainerSpec spec) {
        Objects.requireNonNull(spec, "spec");
        requireLoaded();
        return runtime.containers.create(ownerIdentity, spec, this);
    }
    @Override public CompletionStage<SlotContainer> container(String key,
            Supplier<? extends CompletionStage<ContainerSpec>> loader) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(loader, "loader");
        requireLoaded();
        return runtime.containers.open(ownerIdentity, key, loader, this);
    }
    @Override public Optional<SlotContainer> findContainer(String key) {
        Objects.requireNonNull(key, "key");
        runtime.checkThread();
        return runtime.containers.find(ownerIdentity, key);
    }
    private void requireLoaded() {
        runtime.checkThread();
        synchronized (runtime.lock) {
            if (unloaded || unloading) { throw new IllegalStateException("Owner unloaded: " + owner()); }
        }
    }

    @Override public CompletionStage<Delivery> deliver(Player player, List<ItemStack> items) {
        return deliver(player, items, false);
    }
    private CompletionStage<Delivery> deliver(Player player, List<ItemStack> items, boolean duringQuit) {
        Objects.requireNonNull(player, "player");
        List<ItemStack> copies = ContainerHost.deliveryStacks(items);
        PendingDelivery delivery = new PendingDelivery(player, copies, duringQuit);
        boolean immediate;
        boolean reject;
        synchronized (runtime.lock) {
            immediate = unloading && Thread.currentThread().equals(unloadingThread);
            reject = !immediate && (unloading || unloaded);
            if (!immediate && !reject) { pendingDeliveries.add(delivery); }
        }
        if (reject) {
            delivery.result.complete(undelivered(copies));
        } else if (immediate) {
            delivery.run();
        } else {
            delivery.lane.execute(delivery);
        }
        return delivery.result.minimalCompletionStage();
    }

    @Override public boolean canDeliver(Player player, List<ItemStack> items) {
        Objects.requireNonNull(player, "player");
        List<ItemStack> stacks = ContainerHost.deliveryStacks(items);
        runtime.checkThread();
        List<PendingDelivery> earlier;
        boolean immediate;
        ViewerLane lane = runtime.lane(player);
        synchronized (runtime.lock) {
            if (unloaded) { return false; }
            immediate = unloading; // This is the unloading thread, where deliver does not wait for an entity task.
            earlier = pendingDeliveries.stream().filter(delivery -> delivery.lane.equals(lane)).toList();
        }
        if (!player.isOnline() || lane.isRetired() || (!immediate && lane.isOutOfWorld())
                || holds.apply(player) == InventoryHold.FOREIGN) { return false; }
        ItemStack[] storage = player.getInventory().getStorageContents();
        earlier.forEach(delivery -> new DeliveryWork(player, delivery.items).fits(storage));
        return new DeliveryWork(player, stacks).fits(storage);
    }

    @Override public boolean owns(Inventory inventory) {
        return Objects.requireNonNull(inventory, "inventory").getHolder(false) instanceof SessionScreen screen
                && screen.session() instanceof RuntimeSession<?> session && session.service.equals(this);
    }

    void flushDeliveries() {
        List<PendingDelivery> pending;
        synchronized (runtime.lock) { pending = List.copyOf(pendingDeliveries); }
        RuntimeCleanup cleanup = new RuntimeCleanup(runtime, owner());
        pending.forEach(delivery -> cleanup.run("Pending delivery failed", delivery));
        cleanup.finish();
    }

    /** Settles this player's opted-in returns now. A settled return may start another, so look again each time. */
    void settleQuitReturns(Player player) {
        boolean all = holds(player);
        settleReturns(player, false, delivery -> delivery.duringQuit || all);
    }

    /** See {@link UiRuntime#settleReturns}. */
    boolean settleReturns(Player player, boolean keep) { return settleReturns(player, keep, delivery -> true); }

    private boolean settleReturns(Player player, boolean keep, Predicate<PendingDelivery> which) {
        while (true) {
            Optional<PendingDelivery> next;
            synchronized (runtime.lock) {
                next = pendingDeliveries.stream().filter(which.and(delivery ->
                        delivery.player.getUniqueId().equals(player.getUniqueId()))).findFirst();
            }
            if (next.isEmpty()) { return true; }
            if (keep && !new DeliveryWork(player, next.get().items).fits(player.getInventory().getStorageContents())) { return false; }
            next.get().settle(!keep);
        }
    }

    @Override public CompletionStage<Delivery> returnTo(UUID contributor, List<ItemStack> items) {
        return returnTo(contributor, items, false);
    }
    @Override public CompletionStage<Delivery> returnDuringQuit(UUID contributor, List<ItemStack> items) {
        return returnTo(contributor, items, true);
    }
    private CompletionStage<Delivery> returnTo(UUID contributor, List<ItemStack> items, boolean duringQuit) {
        Objects.requireNonNull(contributor, "contributor");
        Player player = Bukkit.getPlayer(contributor);
        if (player == null || !player.isOnline()) {
            return CompletableFuture.completedFuture(undelivered(ContainerHost.deliveryStacks(items))).minimalCompletionStage();
        }
        return deliver(player, items, duringQuit);
    }
    @Override public void changed(SlotContainer container) { runtime.redraw(Objects.requireNonNull(container, "container")); }
    @Override public void warn(LogRecord record) { runtime.log(Objects.requireNonNull(record, "record")); }
    @Override public Scheduler scheduler() { return runtime.scheduler; }

    private static Delivery undelivered(List<ItemStack> items) { return new Delivery(List.of(), List.of(), items); }
    private static ItemStack amount(ItemStack item, int count) {
        if (count <= 0) { return ItemStack.empty(); }
        ItemStack copy = item.clone();
        copy.setAmount(count);
        return copy;
    }

    private final class PendingDelivery implements Runnable {
        private final Player player;
        private final List<ItemStack> items;
        private final boolean duringQuit;
        private final ViewerLane lane;
        private final CompletableFuture<Delivery> result = new CompletableFuture<>();
        private boolean started;

        PendingDelivery(Player player, List<ItemStack> items, boolean duringQuit) {
            this.player = player;
            this.items = items;
            this.duringQuit = duringQuit;
            lane = runtime.lane(player);
        }
        @Override public void run() { settle(false); }
        /** @param last whether the server or the framework replaces the player's inventory right after this */
        private void settle(boolean last) {
            synchronized (runtime.lock) {
                if (started) { return; }
                started = true;
                pendingDeliveries.remove(this);
            }
            DeliveryWork work = new DeliveryWork(player, items);
            try {
                // As ContainerSpec.Builder#returnDuringQuit documents, a dead player's quit returns go to the handler.
                InventoryHold hold = holds.apply(player);
                if (last && hold == InventoryHold.OWN) {
                    work.discard();
                } else if (hold != InventoryHold.FOREIGN && player.isOnline() && !lane.isRetired()
                        && !(last && player.isDead())) {
                    work.give(!last);
                }
            } catch (Throwable failure) {
                runtime.warn(owner(), "Item delivery failed", failure);
                UiRuntime.rethrowFatal(failure);
            } finally {
                result.complete(work.answer());
            }
        }
    }

    /** Records each successful write before attempting another, so a failure reports only the remaining items. */
    private static final class DeliveryWork {
        private final Player player;
        private final List<ItemStack> items;
        private final List<ItemStack> given;
        private final List<ItemStack> dropped;
        private final List<ItemStack> remaining;

        DeliveryWork(Player player, List<ItemStack> items) {
            this.player = player;
            this.items = items;
            given = new ArrayList<>(items.stream().map(ignored -> ItemStack.empty()).toList());
            dropped = new ArrayList<>(given);
            remaining = new ArrayList<>(items);
        }
        /** Counts everything as given to an inventory that is void: whoever took the player's own one put it there. */
        void discard() {
            for (int index = 0; index < items.size(); index++) {
                given.set(index, items.get(index));
                remaining.set(index, ItemStack.empty());
            }
        }
        void give(boolean dropOverflow) {
            PlayerInventory inventory = player.getInventory();
            place(inventory.getStorageContents(), inventory::setItem,
                    dropOverflow ? this::drop : index -> { /* What is left over goes to the undelivered handler. */ });
        }
        /** Places the items in {@code storage} only, a copy that then holds them; tells whether nothing was left over. */
        boolean fits(ItemStack[] storage) {
            place(storage, (slot, item) -> { /* The copy is the only target. */ }, index -> { /* Nothing drops. */ });
            return remaining.stream().allMatch(ItemStack::isEmpty);
        }
        private void place(ItemStack[] storage, BiConsumer<Integer, ItemStack> write, IntConsumer overflow) {
            for (int index = 0; index < items.size(); index++) {
                insert(write, storage, index, false);
                insert(write, storage, index, true);
                overflow.accept(index);
            }
        }
        private void insert(BiConsumer<Integer, ItemStack> write, ItemStack[] storage, int source, boolean empty) {
            ItemStack original = items.get(source);
            if (original.isEmpty()) { return; }
            for (int slot = 0; slot < storage.length && !remaining.get(source).isEmpty(); slot++) {
                ItemStack previous = storage[slot] == null ? ItemStack.empty() : storage[slot];
                if (previous.isEmpty() != empty) { continue; }
                int moved = Math.min(remaining.get(source).getAmount(), room(previous, original));
                if (moved <= 0) { continue; }
                int base = previous.isEmpty() ? 0 : previous.getAmount();
                ItemStack next = amount(original, base + moved);
                write.accept(slot, next.clone());
                storage[slot] = next;
                int rest = remaining.get(source).getAmount() - moved;
                remaining.set(source, amount(original, rest));
                given.set(source, amount(original, original.getAmount() - rest));
            }
        }
        private static int room(ItemStack previous, ItemStack original) {
            if (previous.isEmpty()) { return original.getMaxStackSize(); }
            return previous.isSimilar(original) ? Math.max(0, previous.getMaxStackSize() - previous.getAmount()) : 0;
        }
        private void drop(int index) {
            ItemStack rest = remaining.get(index);
            if (!rest.isEmpty()) {
                Item spawned = player.getWorld().dropItemNaturally(player.getLocation(), rest.clone(),
                        item -> item.setOwner(player.getUniqueId()));
                if (spawned.isValid()) {
                    dropped.set(index, rest);
                    remaining.set(index, ItemStack.empty());
                }
            }
        }
        Delivery answer() { return new Delivery(nonempty(given), nonempty(dropped), nonempty(remaining)); }
        private static List<ItemStack> nonempty(List<ItemStack> items) {
            return items.stream().filter(item -> !item.isEmpty()).toList();
        }
    }
}
