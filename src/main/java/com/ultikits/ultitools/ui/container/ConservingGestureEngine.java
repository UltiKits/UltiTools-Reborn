package com.ultikits.ultitools.ui.container;

import static com.ultikits.ultitools.ui.container.StackMath.amount;
import static com.ultikits.ultitools.ui.container.StackMath.count;

import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.BindingMode;
import com.ultikits.ultitools.ui.ContainerChange;
import com.ultikits.ultitools.ui.ContainerKind;
import com.ultikits.ultitools.ui.ContainerSpec.StorageGesture;
import com.ultikits.ultitools.ui.Gesture;
import com.ultikits.ultitools.ui.GestureEngine;
import com.ultikits.ultitools.ui.Grid;
import com.ultikits.ultitools.ui.GridSlot;
import com.ultikits.ultitools.ui.SlotBinding;
import com.ultikits.ultitools.ui.SlotContainer;
import com.ultikits.ultitools.ui.TransferDecision;
import com.ultikits.ultitools.ui.TransferKind;
import com.ultikits.ultitools.ui.ViewerItems;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import org.bukkit.entity.Player;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

/** The only item-transfer path: decide in order, apply conserved deltas, then publish. */
@ApiStatus.Internal
final class ConservingGestureEngine implements GestureEngine {
    private final BooleanSupplier onContainerThread;
    private final Predicate<SlotContainer> owns;
    private final BiConsumer<Player, Text> notifier;
    private @Nullable List<Runnable> deferredEnds;

    ConservingGestureEngine(BooleanSupplier onContainerThread, Predicate<SlotContainer> owns, BiConsumer<Player, Text> notifier) {
        this.onContainerThread = onContainerThread;
        this.owns = owns;
        this.notifier = notifier;
    }
    @Override public boolean apply(Grid grid, Player viewer, ViewerItems side, Gesture gesture) {
        if (!onContainerThread.getAsBoolean()) { throw new IllegalStateException("Gesture called off the container thread"); }
        Objects.requireNonNull(grid, "grid");
        Objects.requireNonNull(viewer, "viewer");
        Objects.requireNonNull(side, "side");
        Objects.requireNonNull(gesture, "gesture");
        if (deferredEnds != null) { return false; }
        List<Runnable> endings = new ArrayList<>();
        deferredEnds = endings;
        try {
            Plan plan = new Plan(viewer, side, gesture instanceof Gesture.Atomic);
            try {
                return propose(grid, plan, gesture) && plan.publish();
            } finally {
                plan.finish();
            }
        } finally {
            deferredEnds = null;
            endings.forEach(Runnable::run);
        }
    }

    boolean deferEnd(Runnable end) {
        if (deferredEnds == null) { return false; }
        deferredEnds.add(end);
        return true;
    }

    private boolean propose(Grid grid, Plan plan, Gesture gesture) {
        switch (gesture) {
            case Gesture.Pickup pickup -> pickup(grid, plan, pickup);
            case Gesture.Place place -> place(grid, plan, place);
            case Gesture.SwapWithCursor swap -> swapCursor(grid, plan, swap);
            case Gesture.HotbarSwap swap -> hotbar(grid, plan, swap);
            case Gesture.QuickMoveOut move -> quickOut(grid, plan, move);
            case Gesture.QuickMoveIn move -> quickIn(grid, plan, move);
            case Gesture.Spread spread -> spread(grid, plan, spread);
            case Gesture.CollectToCursor collect -> { return collect(grid, plan, collect); }
            case Gesture.OffhandSwap swap -> { return offhand(grid, plan, swap); }
            case Gesture.CrossDrag drag -> { return crossDrag(grid, plan, drag); }
        }
        return true;
    }
    private @Nullable SlotBinding editable(Grid grid, GridSlot slot) {
        SlotBinding binding = grid.binding(slot).orElse(null);
        if (binding == null || binding.mode() != BindingMode.EDITABLE || !owns.test(binding.container())) { return null; }
        return container(binding).editable() ? binding : null;
    }
    private static FrameworkSlotContainer container(SlotBinding binding) {
        return (FrameworkSlotContainer) binding.container();
    }
    private int allowed(Plan plan, SlotBinding binding, TransferKind kind, ItemStack item, int requested) {
        if (requested <= 0 || !plan.isSameView()) { return 0; }
        TransferDecision decision = container(binding).decide(plan.viewer, kind, binding.index(), item, requested);
        decision.message().filter(plan.sent::add).ifPresent(message -> {
            plan.notifyRefusal(() -> {
                try { notifier.accept(plan.viewer, message); }
                catch (Exception | LinkageError failure) { container(binding).warn("Refusal notification failed", failure); }
            });
        });
        return decision.allowedAmount(requested);
    }
    private void pickup(Grid grid, Plan plan, Gesture.Pickup gesture) {
        SlotBinding binding = editable(grid, gesture.slot());
        if (binding == null || !plan.side.cursor().isEmpty()) { return; }
        ItemStack held = plan.item(binding);
        int requested = binding.container().kind() == ContainerKind.TEMPLATE || !gesture.half()
                ? count(held) : (count(held) + 1) / 2;
        int moved = allowed(plan, binding, TransferKind.TAKE_OUT, held, requested);
        plan.remove(binding, held, moved);
        if (moved > 0 && binding.container().kind() == ContainerKind.STORAGE) { plan.side.cursor(amount(held, moved)); }
    }
    private void place(Grid grid, Plan plan, Gesture.Place gesture) {
        SlotBinding binding = editable(grid, gesture.slot());
        if (binding == null) { return; }
        ItemStack source = plan.side.cursor();
        put(plan, binding, source, gesture.one() ? 1 : count(source), -1);
    }
    private int put(Plan plan, SlotBinding binding, ItemStack source, int requested, int playerSlot) {
        int possible = Math.min(requested, Math.min(count(source), StackMath.room(plan.item(binding), source)));
        int moved = allowed(plan, binding, TransferKind.PUT_IN, source, possible);
        plan.add(binding, source, moved);
        if (moved > 0 && binding.container().kind() == ContainerKind.STORAGE) {
            plan.side.write(playerSlot, amount(source, count(source) - moved));
        }
        return moved;
    }
    private void swapCursor(Grid grid, Plan plan, Gesture.SwapWithCursor gesture) {
        SlotBinding binding = editable(grid, gesture.slot());
        if (binding == null || plan.side.cursor().isEmpty()) { return; }
        exchange(plan, binding, plan.side.cursor(), -1);
    }
    private void hotbar(Grid grid, Plan plan, Gesture.HotbarSwap gesture) {
        SlotBinding binding = editable(grid, gesture.slot());
        if (binding == null || gesture.hotbar() >= plan.side.inventorySize()) { return; }
        ItemStack source = plan.side.slot(gesture.hotbar());
        ItemStack held = plan.item(binding);
        if (binding.container().kind() == ContainerKind.TEMPLATE) {
            exchange(plan, binding, source, gesture.hotbar());
        } else if (held.isEmpty()) {
            put(plan, binding, source, count(source), gesture.hotbar());
        } else if (source.isEmpty()) {
            int moved = allowed(plan, binding, TransferKind.TAKE_OUT, held, count(held));
            plan.remove(binding, held, moved);
            if (moved > 0) { plan.side.slot(gesture.hotbar(), amount(held, moved)); }
        } else {
            exchange(plan, binding, source, gesture.hotbar());
        }
    }
    private void exchange(Plan plan, SlotBinding binding, ItemStack source, int playerSlot) {
        ItemStack held = plan.item(binding);
        if (held.equals(source)) { return; }
        int taken = allowed(plan, binding, TransferKind.TAKE_OUT, held, count(held));
        int put = allowed(plan, binding, TransferKind.PUT_IN, source, count(source));
        if (taken != count(held) || put != count(source)) { return; }
        plan.remove(binding, held, taken);
        plan.add(binding, source, put);
        if (binding.container().kind() == ContainerKind.STORAGE) { plan.side.write(playerSlot, held); }
    }
    private void quickOut(Grid grid, Plan plan, Gesture.QuickMoveOut gesture) {
        SlotBinding binding = editable(grid, gesture.slot());
        if (binding == null) { return; }
        ItemStack held = plan.item(binding);
        int fits = binding.container().kind() == ContainerKind.TEMPLATE ? count(held) : StackMath.fit(plan.side, held);
        int moved = allowed(plan, binding, TransferKind.TAKE_OUT, held, fits);
        plan.remove(binding, held, moved);
        if (binding.container().kind() == ContainerKind.STORAGE) { StackMath.insert(plan.side, held, moved); }
    }
    private void quickIn(Grid grid, Plan plan, Gesture.QuickMoveIn gesture) {
        int sourceSlot = gesture.playerSlot();
        if (sourceSlot < 0 || sourceSlot >= plan.side.inventorySize()) { return; }
        List<SlotBinding> targets = grid.bindings().entrySet().stream()
                .sorted(Map.Entry.comparingByKey(Comparator.comparingInt(GridSlot::index)))
                .map(entry -> editable(grid, entry.getKey())).filter(Objects::nonNull)
                .sorted(Comparator.comparingInt(SlotBinding::index)).toList();
        int remaining = quickInPass(plan, targets, sourceSlot, false, count(plan.side.slot(sourceSlot)));
        quickInPass(plan, targets, sourceSlot, true, remaining);
    }
    private int quickInPass(Plan plan, List<SlotBinding> targets, int sourceSlot, boolean empty, int remaining) {
        int left = remaining;
        for (SlotBinding binding : targets) {
            if (left == 0) { break; }
            if (plan.item(binding).isEmpty() == empty) {
                left -= put(plan, binding, plan.side.slot(sourceSlot), left, sourceSlot);
            }
        }
        return left;
    }
    private void spread(Grid grid, Plan plan, Gesture.Spread gesture) {
        if (gesture.slots().isEmpty()) { return; }
        List<SlotBinding> targets = new ArrayList<>();
        for (GridSlot slot : gesture.slots().stream().sorted(Comparator.comparingInt(GridSlot::index)).toList()) {
            SlotBinding binding = editable(grid, slot);
            if (binding == null) { return; }
            targets.add(binding);
        }
        int each = gesture.one() ? 1 : count(plan.side.cursor()) / targets.size();
        for (SlotBinding binding : targets) { put(plan, binding, plan.side.cursor(), each, -1); }
    }

    private @Nullable SlotBinding enabled(Grid grid, GridSlot slot, StorageGesture gesture) {
        SlotBinding binding = editable(grid, slot);
        return binding != null && container(binding).storageGestures().contains(gesture) ? binding : null;
    }

    private boolean collect(Grid grid, Plan plan, Gesture.CollectToCursor gesture) {
        if (gesture.origin() != null && enabled(grid, gesture.origin(), StorageGesture.COLLECT_TO_CURSOR) == null) {
            return false;
        }
        List<SlotBinding> sources = grid.bindings().keySet().stream().sorted(Comparator.comparingInt(GridSlot::index))
                .map(slot -> enabled(grid, slot, StorageGesture.COLLECT_TO_CURSOR)).filter(Objects::nonNull).toList();
        return !sources.isEmpty() && collectPass(plan, sources, false) && collectPass(plan, sources, true);
    }

    private boolean collectPass(Plan plan, List<SlotBinding> sources, boolean fullStacks) {
        for (SlotBinding binding : sources) {
            ItemStack item = plan.item(binding);
            int moved = collectAmount(plan.side.cursor(), item, fullStacks);
            if (moved == 0) { continue; }
            if (allowed(plan, binding, TransferKind.TAKE_OUT, item, moved) != moved) { return false; }
            plan.remove(binding, item, moved);
            addToCursor(plan, moved);
        }
        int size = plan.side.inventorySize();
        for (int offset = 0; offset < size; offset++) {
            int index = (offset + 9) % size;
            ItemStack item = plan.side.slot(index);
            int moved = collectAmount(plan.side.cursor(), item, fullStacks);
            if (moved > 0) {
                plan.side.slot(index, amount(item, count(item) - moved));
                addToCursor(plan, moved);
            }
        }
        return true;
    }

    private static int collectAmount(ItemStack cursor, ItemStack item, boolean fullStacks) {
        if (cursor.isEmpty() || item.isEmpty() || !cursor.isSimilar(item)
                || (count(item) >= item.getMaxStackSize()) != fullStacks) { return 0; }
        return Math.min(StackMath.room(cursor, item), count(item));
    }

    private static void addToCursor(Plan plan, int moved) {
        ItemStack cursor = plan.side.cursor();
        plan.side.cursor(amount(cursor, count(cursor) + moved));
    }

    private boolean offhand(Grid grid, Plan plan, Gesture.OffhandSwap gesture) {
        SlotBinding binding = enabled(grid, gesture.slot(), StorageGesture.OFFHAND_SWAP);
        if (binding == null) { return false; }
        ItemStack held = plan.item(binding);
        ItemStack source = StackMath.copy(plan.viewer.getInventory().getItemInOffHand());
        int take = count(held);
        int put = count(source);
        ItemStack empty = ItemStack.empty();
        if (held.equals(source) || take > playerRoom(plan, empty, held) || put > StackMath.room(empty, source)) {
            return false;
        }
        if (allowed(plan, binding, TransferKind.TAKE_OUT, held, take) != take) { return false; }
        plan.remove(binding, held, take);
        if (allowed(plan, binding, TransferKind.PUT_IN, source, put) != put) { return false; }
        plan.add(binding, source, put);
        plan.offhand = held;
        return true;
    }

    private boolean crossDrag(Grid grid, Plan plan, Gesture.CrossDrag gesture) {
        if (gesture.boundSlots().isEmpty() || gesture.playerSlots().isEmpty()) { return false; }
        int size = plan.side.inventorySize();
        if (gesture.playerSlots().stream().anyMatch(index -> index < 0 || index >= size || index >= 36)) { return false; }
        List<SlotBinding> targets = new ArrayList<>();
        for (GridSlot slot : gesture.boundSlots().stream().sorted(Comparator.comparingInt(GridSlot::index)).toList()) {
            SlotBinding binding = enabled(grid, slot, StorageGesture.CROSS_DRAG);
            if (binding == null) { return false; }
            targets.add(binding);
        }
        ItemStack source = plan.side.cursor();
        int total = targets.size() + gesture.playerSlots().size();
        if (count(source) < total) { return false; }
        int each = gesture.one() ? 1 : count(source) / total;
        int remaining = count(source);
        for (int index : gesture.playerSlots()) {
            ItemStack previous = plan.side.slot(index);
            int moved = Math.min(each, playerRoom(plan, previous, source));
            if (moved > 0) { plan.side.slot(index, amount(source, count(previous) + moved)); }
            remaining -= moved;
        }
        for (SlotBinding binding : targets) {
            int moved = Math.min(each, StackMath.room(plan.item(binding), source));
            if (allowed(plan, binding, TransferKind.PUT_IN, source, moved) != moved) { return false; }
            plan.add(binding, source, moved);
            remaining -= moved;
        }
        if (remaining < count(source)) { plan.side.cursor(amount(source, remaining)); }
        return true;
    }

    private static int playerRoom(Plan plan, ItemStack previous, ItemStack source) {
        int room = plan.viewer.getInventory().getMaxStackSize() - count(previous);
        return Math.min(Math.max(0, room), StackMath.room(previous, source));
    }

    private static final class Plan {
        final Player viewer;
        final ViewerCopy side;
        final Set<Text> sent = new LinkedHashSet<>();
        private final InventoryView view;
        private final boolean atomic;
        private final Map<SlotBinding, ItemStack> originals = new LinkedHashMap<>();
        private final List<Runnable> refusals = new ArrayList<>();
        private final List<Applied> transfers = new ArrayList<>();
        private final Set<FrameworkSlotContainer> changed = new LinkedHashSet<>();
        private @Nullable ItemStack offhand;
        private boolean published;

        Plan(Player viewer, ViewerItems side, boolean atomic) {
            this.viewer = viewer;
            view = viewer.getOpenInventory();
            this.side = new ViewerCopy(side);
            this.atomic = atomic;
        }
        boolean isSameView() { return view == viewer.getOpenInventory(); }
        ItemStack item(SlotBinding binding) { return binding.container().get(binding.index()); }
        void remove(SlotBinding binding, ItemStack item, int moved) {
            if (moved <= 0) { return; }
            replace(binding, amount(item, count(item) - moved));
            record(binding, TransferKind.TAKE_OUT, item, moved);
        }
        void add(SlotBinding binding, ItemStack item, int moved) {
            if (moved <= 0) { return; }
            replace(binding, amount(item, count(item(binding)) + moved));
            record(binding, TransferKind.PUT_IN, item, moved);
        }
        private void replace(SlotBinding binding, ItemStack next) {
            originals.computeIfAbsent(binding, this::item);
            container(binding).replace(binding.index(), next);
        }
        void notifyRefusal(Runnable notification) {
            if (atomic) { refusals.add(notification); }
            else { notification.run(); }
        }
        private void record(SlotBinding binding, TransferKind kind, ItemStack item, int moved) {
            FrameworkSlotContainer target = container(binding);
            changed.add(target);
            target.record(viewer, kind, item, moved);
            transfers.add(new Applied(target, new ContainerChange(viewer, kind, binding.index(), item, moved)));
        }
        private void finishLedgers(boolean commit) { changed.forEach(container -> container.finishLedger(commit)); }
        boolean publish() {
            if (!isSameView() || transfers.isEmpty() && (!atomic || !side.modified())) { return false; }
            side.publish();
            if (offhand != null) { viewer.getInventory().setItemInOffHand(offhand); }
            finishLedgers(true);
            published = true;
            transfers.forEach(applied -> applied.container().changed(applied.change()));
            changed.forEach(FrameworkSlotContainer::redraw);
            return true;
        }
        void finish() {
            if (!published) {
                try { originals.forEach((binding, item) -> container(binding).replace(binding.index(), item)); }
                finally { finishLedgers(false); }
            }
            refusals.forEach(Runnable::run);
        }
    }
    private record Applied(FrameworkSlotContainer container, ContainerChange change) { }

    /** Read each requested stack once. Only positive transfers stage writes, including a move to empty. */
    private static final class ViewerCopy implements ViewerItems {
        private final ViewerItems source;
        private final ItemStack[] slots;
        private final BitSet changed = new BitSet();
        private @Nullable ItemStack cursor;
        private boolean cursorChanged;

        ViewerCopy(ViewerItems source) {
            this.source = source;
            slots = new ItemStack[source.inventorySize()];
        }

        @Override public ItemStack cursor() {
            if (cursor == null) { cursor = StackMath.copy(source.cursor()); }
            return StackMath.copy(cursor);
        }

        @Override public void cursor(ItemStack item) {
            cursor = StackMath.copy(item);
            cursorChanged = true;
        }

        @Override public int inventorySize() { return slots.length; }

        @Override public ItemStack slot(int index) {
            if (slots[index] == null) { slots[index] = StackMath.copy(source.slot(index)); }
            return StackMath.copy(slots[index]);
        }

        @Override public void slot(int index, ItemStack item) {
            slots[index] = StackMath.copy(item);
            changed.set(index);
        }

        void write(int index, ItemStack item) {
            if (index < 0) { cursor(item); } else { slot(index, item); }
        }

        boolean modified() { return cursorChanged || !changed.isEmpty(); }

        void publish() {
            if (cursorChanged) { source.cursor(cursor()); }
            for (int index = changed.nextSetBit(0); index >= 0; index = changed.nextSetBit(index + 1)) {
                source.slot(index, slot(index));
            }
        }
    }
}
