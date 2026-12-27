package com.ultikits.ultitools.ui.chest;

import com.ultikits.ultitools.ui.BindingMode;
import com.ultikits.ultitools.ui.CloseReason;
import com.ultikits.ultitools.ui.ContainerKind;
import com.ultikits.ultitools.ui.ContainerSpec.StorageGesture;
import com.ultikits.ultitools.ui.Gesture;
import com.ultikits.ultitools.ui.Grid;
import com.ultikits.ultitools.ui.GridSlot;
import com.ultikits.ultitools.ui.SlotBinding;
import com.ultikits.ultitools.ui.SlotContainer;
import com.ultikits.ultitools.ui.container.FrameworkSlotContainer;
import com.ultikits.ultitools.ui.runtime.UiRuntime;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.LongSupplier;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

/** Owns all input touching a framework chest, before any module listener runs. */
@ApiStatus.Internal
public final class ChestListener implements Listener {
    private final UiRuntime runtime;
    private final LongSupplier nanoTime;

    public ChestListener(UiRuntime runtime) { this(runtime, System::nanoTime); }

    /** Accepts a monotonic clock so the icon double-click window can be tested without sleeping. */
    public ChestListener(UiRuntime runtime, LongSupplier nanoTime) {
        this.runtime = Objects.requireNonNull(runtime, "runtime");
        this.nanoTime = Objects.requireNonNull(nanoTime, "nanoTime");
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = false)
    public void onClick(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder(false) instanceof ChestMenuScreen screen)) { return; }
        boolean previouslyCancelled = event.isCancelled();
        event.setCancelled(true);
        if (previouslyCancelled || !accepts(screen, event.getView())) { screen.synchronizeClient(); return; }
        try {
            ClickInput input = input(screen, event);
            boolean storageBound = input.kind() == SlotKind.OUTSIDE && screen.grid().bindings().values().stream()
                    .anyMatch(binding -> binding.container().kind() == ContainerKind.STORAGE);
            ClickDecision decision = ClickDecoder.decode(input, storageBound, clickGestures(screen.grid(), input));
            if (decision instanceof ClickDecision.Allow) {
                event.setCancelled(false);
            } else {
                dispatch(screen, event.getView(), decision);
            }
        } finally {
            if (event.isCancelled()) { screen.synchronizeClient(); }
        }
        screen.reopenLater();
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = false)
    public void onDrag(InventoryDragEvent event) {
        if (!(event.getView().getTopInventory().getHolder(false) instanceof ChestMenuScreen screen)) { return; }
        boolean previouslyCancelled = event.isCancelled();
        event.setCancelled(true);
        if (previouslyCancelled || !accepts(screen, event.getView())) { screen.synchronizeClient(); return; }
        try {
            Map<Integer, SlotKind> targets = new LinkedHashMap<>();
            event.getRawSlots().forEach(raw -> targets.put(raw, screen.kind(raw)));
            InventoryView view = event.getView();
            ClickDecision decision = DragDecoder.decode(event.getType(), targets, view::convertSlot,
                    raw -> storageGestures(screen.grid().bindings().get(GridSlot.ofIndex(raw))).contains(StorageGesture.CROSS_DRAG));
            if (decision instanceof ClickDecision.Allow) {
                event.setCancelled(false);
            } else if (decision instanceof ClickDecision.Apply apply) {
                deferDrag(screen, event, apply.gesture());
            }
        } finally {
            if (event.isCancelled()) { screen.synchronizeClient(); }
        }
        screen.reopenLater();
    }

    private void deferDrag(ChestMenuScreen screen, InventoryDragEvent event, Gesture gesture) {
        InventoryView view = event.getView();
        ItemStack oldCursor = event.getOldCursor().clone();
        Grid snapshot = runtime.rendered(screen.session());
        PlayerViewerItems side = new PlayerViewerItems(view, (Player) view.getPlayer());
        Map<SlotContainer, Map<GridSlot, SlotBinding>> bindings = new IdentityHashMap<>();
        Map<Integer, ItemStack> playerSlots = new LinkedHashMap<>();
        Set<GridSlot> boundSlots = switch (gesture) {
            case Gesture.Spread spread -> spread.slots();
            case Gesture.CrossDrag cross -> {
                cross.playerSlots().forEach(index -> playerSlots.put(index, side.slot(index)));
                yield cross.boundSlots();
            }
            default -> Set.of();
        };
        if (boundSlots.isEmpty()) { return; }
        for (GridSlot slot : boundSlots) {
            SlotBinding binding = snapshot.bindings().get(slot);
            if (binding == null) { return; }
            bindings.computeIfAbsent(binding.container(), ignored -> new LinkedHashMap<>()).put(slot, binding);
        }
        // Paper restores oldCursor after a cancelled drag; spend it only on the following entity tick.
        screen.deferDrag(() -> {
            if (!accepts(screen, view) || !screen.showing(screen.session().viewer().getOpenInventory())) { return; }
            if (!view.getCursor().equals(oldCursor) || !unchanged(runtime.rendered(screen.session()), bindings)) { return; }
            if (playerSlots.entrySet().stream().anyMatch(slot ->
                    !slot.getValue().equals(side.slot(slot.getKey())))) { return; }
            runtime.applyGesture(screen.session(), side, gesture);
        });
    }

    private static boolean unchanged(Grid snapshot, Map<SlotContainer, Map<GridSlot, SlotBinding>> expected) {
        for (Map<GridSlot, SlotBinding> slots : expected.values()) {
            for (GridSlot slot : slots.keySet()) {
                SlotBinding current = snapshot.bindings().get(slot);
                if (current == null) { return false; }
                Map<GridSlot, SlotBinding> original = expected.get(current.container());
                if (original == null || !current.equals(original.get(slot))) { return false; }
            }
        }
        return true;
    }

    private static Set<StorageGesture> clickGestures(Grid grid, ClickInput input) {
        if (input.kind() == SlotKind.BOUND_EDITABLE) { return storageGestures(grid.bindings().get(input.slot())); }
        if (input.kind() == SlotKind.PLAYER_STORAGE && input.action() == InventoryAction.COLLECT_TO_CURSOR
                && grid.bindings().values().stream().anyMatch(binding ->
                        storageGestures(binding).contains(StorageGesture.COLLECT_TO_CURSOR))) {
            return Set.of(StorageGesture.COLLECT_TO_CURSOR);
        }
        return Set.of();
    }

    private static Set<StorageGesture> storageGestures(@Nullable SlotBinding binding) {
        return binding != null && binding.mode() == BindingMode.EDITABLE
                && binding.container() instanceof FrameworkSlotContainer container ? container.storageGestures() : Set.of();
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onClose(InventoryCloseEvent event) {
        if (!(event.getView().getTopInventory().getHolder(false) instanceof ChestMenuScreen screen)) { return; }
        if (screen.showing(event.getView())) { screen.restore(runtime); }
        if (accepts(screen, event.getView()) && !screen.reopening()) {
            if (event.getReason() == InventoryCloseEvent.Reason.CANT_USE) {
                runtime.deferInterruptedClose(screen.session());
            } else {
                CloseReason reason = ChestCloseReasons.map(event.getReason());
                if (reason == CloseReason.INTERRUPTED) {
                    screen.callbacks().interrupted(ChestCloseReasons.cause(event.getReason()));
                } else {
                    screen.callbacks().closed(reason);
                }
            }
        }
    }

    private static boolean accepts(ChestMenuScreen screen, InventoryView view) {
        // A grid behind a question is open without a screen: its own close must not end the session.
        return !screen.closed() && screen.session().isOpen() && screen.showing(view)
                && screen.session().viewer().getUniqueId().equals(view.getPlayer().getUniqueId());
    }

    private void dispatch(ChestMenuScreen screen, InventoryView view, ClickDecision decision) {
        if (decision instanceof ClickDecision.Apply apply) {
            runtime.applyGesture(screen.session(),
                    new PlayerViewerItems(view, (Player) view.getPlayer()), apply.gesture());
        } else if (decision instanceof ClickDecision.Report report) {
            long arrivedAtNanos = nanoTime.getAsLong();
            if (screen.acceptIconClick(report.slot(), report.kind(), arrivedAtNanos)) {
                screen.callbacks().clicked(report.slot(), report.kind(), arrivedAtNanos);
            }
        }
        // Cancel has no side effects; Allow is handled before dispatch.
    }

    private static ClickInput input(ChestMenuScreen screen, InventoryClickEvent event) {
        SlotKind kind = screen.kind(event.getRawSlot());
        GridSlot slot = GridSlot.ofIndex(kind == SlotKind.OUTSIDE || kind == SlotKind.PLAYER_STORAGE
                ? 0 : event.getRawSlot());
        SlotBinding binding = screen.grid().bindings().get(slot);
        ItemStack contents = binding == null ? ItemStack.empty() : binding.container().get(binding.index());
        ItemStack cursor = event.getView().getCursor();
        CursorState state = cursor.isEmpty() ? CursorState.EMPTY
                : cursor.isSimilar(contents) ? CursorState.SIMILAR : CursorState.DIFFERENT;
        return new ClickInput(event.getAction(), event.getClick(), kind, state,
                contents.isEmpty(), slot, event.getSlot(), event.getHotbarButton());
    }
}
