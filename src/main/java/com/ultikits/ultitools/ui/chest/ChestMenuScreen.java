package com.ultikits.ultitools.ui.chest;

import com.ultikits.ultitools.scheduling.Scheduler;
import com.ultikits.ultitools.scheduling.TaskHandle;
import com.ultikits.ultitools.ui.BindingMode;
import com.ultikits.ultitools.ui.ClickKind;
import com.ultikits.ultitools.ui.CloseCause;
import com.ultikits.ultitools.ui.Grid;
import com.ultikits.ultitools.ui.GridItem;
import com.ultikits.ultitools.ui.GridSession;
import com.ultikits.ultitools.ui.GridSlot;
import com.ultikits.ultitools.ui.SlotBinding;
import com.ultikits.ultitools.ui.UiBackend.BackendCallbacks;
import com.ultikits.ultitools.ui.runtime.PlayerInventoryPreparation;
import com.ultikits.ultitools.ui.runtime.SessionScreen;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Supplier;
import org.bukkit.Bukkit;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
import net.kyori.adventure.text.Component;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.NotNull;

/**
 * One session's screen identity and last backend snapshot. The inventory holds display copies only.
 *
 * <p>Keep {@code Menu} in the class name: some inventory plugins recognise another plugin's screen only by a holder
 * class name that contains {@code menu} or {@code gui}.
 */
@ApiStatus.Internal
public final class ChestMenuScreen implements SessionScreen {
    private static final long DOUBLE_CLICK_NANOS = 250_000_000L;
    private final GridSession session;
    private final BackendCallbacks<?> callbacks;
    private final Scheduler scheduler;
    private final Map<GridSlot, Long> leftClicks = new HashMap<>();
    private final Map<Object, TaskHandle> drags = new HashMap<>();
    private final ItemStack[] icons;
    private Object renderVersion;
    private Inventory inventory;
    private Grid grid;
    private TaskHandle syncTask;
    private TaskHandle reopenTask;
    private Component title;
    private Component pendingTitle;
    private boolean reopening;
    private boolean closed;

    ChestMenuScreen(GridSession session, BackendCallbacks<?> callbacks, Scheduler scheduler, Grid grid, Component title) {
        this.session = session;
        this.callbacks = callbacks;
        this.scheduler = scheduler;
        this.grid = grid;
        this.title = title;
        icons = new ItemStack[grid.rows() * Grid.COLUMNS];
        inventory = Bukkit.createInventory(this, icons.length, title);
    }

    @Override public @NotNull Inventory getInventory() { return inventory; }
    @Override public GridSession session() { return session; }
    BackendCallbacks<?> callbacks() { return callbacks; }
    Grid grid() { return grid; }
    void grid(Grid next) { grid = next; }

    /** Only this screen owns the rendered originals. The inventory receives independent copies. */
    ItemStack[] icons(Object version) {
        if (version == null || !version.equals(renderVersion)) {
            Arrays.fill(icons, null);
            renderVersion = version;
        }
        return icons;
    }

    boolean showing(InventoryView view) { return inventory.equals(view.getTopInventory()); }

    void open() { openInventory(() -> inventory); }

    private Inventory openInventory(Supplier<Inventory> createInventory) {
        try {
            if (!session.viewer().isOnline() || session.viewer().isDead()) {
                callbacks.interrupted(CloseCause.OPEN_REFUSED);
                return null;
            }
            Inventory next = createInventory.get();
            PlayerInventoryPreparation.beforeShow(session.viewer());
            InventoryView opened = session.viewer().openInventory(next);
            if (opened == null || !session.viewer().isOnline() || session.viewer().isDead()
                    || !next.equals(session.viewer().getOpenInventory().getTopInventory())) {
                callbacks.interrupted(CloseCause.OPEN_REFUSED);
                return null;
            }
            callbacks.shown();
            return next;
        } catch (Throwable failure) {
            callbacks.interrupted(CloseCause.OPEN_REFUSED);
            throw failure;
        }
    }

    SlotKind kind(int rawSlot) {
        if (rawSlot < 0) { return SlotKind.OUTSIDE; }
        if (rawSlot >= inventory.getSize()) { return SlotKind.PLAYER_STORAGE; }
        GridSlot slot = GridSlot.ofIndex(rawSlot);
        if (grid.items().containsKey(slot)) { return SlotKind.ICON; }
        SlotBinding binding = grid.bindings().get(slot);
        if (binding == null) { return SlotKind.EMPTY; }
        return binding.mode() == BindingMode.EDITABLE ? SlotKind.BOUND_EDITABLE : SlotKind.BOUND_VIEW;
    }

    boolean acceptIconClick(GridSlot slot, ClickKind kind, long now) {
        if (kind != ClickKind.LEFT) { return true; }
        Long previous = leftClicks.get(slot);
        if (previous != null && now - previous < DOUBLE_CLICK_NANOS
                && !grid.item(slot).map(GridItem::allowsRepeatedLeftClicks).orElse(false)) {
            return false;
        }
        leftClicks.put(slot, now);
        return true;
    }

    void deferDrag(Runnable gesture) {
        if (closed) { return; }
        Object token = new Object();
        TaskHandle handle = scheduler.entity(session.viewer()).run(() -> {
            drags.remove(token);
            if (!closed && session.isOpen() && session.viewer().isOnline()) { gesture.run(); }
        });
        drags.put(token, handle);
    }

    void synchronizeClient() {
        if (closed || syncTask != null) { return; }
        syncTask = scheduler.entity(session.viewer()).run(() -> {
            syncTask = null;
            if (session.viewer().isOnline()) { session.viewer().updateInventory(); }
        });
    }

    boolean reopening() { return reopening; }

    void changeTitle(Component next) {
        pendingTitle = title.equals(next) ? null : next;
        reopenLater();
    }

    void reopenLater() {
        if (closed || pendingTitle == null || reopenTask != null) { return; }
        reopenTask = scheduler.entity(session.viewer()).run(() -> {
            reopenTask = null;
            if (pendingTitle == null || !session.isOpen()) { return; }
            if (!session.viewer().isOnline() || session.viewer().isDead()) {
                pendingTitle = null;
                callbacks.interrupted(CloseCause.OPEN_REFUSED);
                return;
            }
            if (!showing(session.viewer().getOpenInventory()) || !session.viewer().getItemOnCursor().isEmpty()) { return; }
            reopen();
        });
    }

    private void reopen() {
        Component nextTitle = pendingTitle;
        pendingTitle = null;
        reopening = true;
        try {
            Inventory next = openInventory(() -> {
                Inventory replacement = Bukkit.createInventory(this, grid.rows() * Grid.COLUMNS, nextTitle);
                replacement.setContents(inventory.getContents());
                return replacement;
            });
            if (next != null) {
                inventory = next;
                title = nextTitle;
            }
        } finally { reopening = false; }
    }

    boolean closed() { return closed; }

    void close() {
        closed = true;
        if (syncTask != null) { syncTask.cancel(); }
        if (reopenTask != null) { reopenTask.cancel(); }
        drags.values().forEach(TaskHandle::cancel);
        drags.clear();
        leftClicks.clear();
        Arrays.fill(icons, null);
        if (session.viewer().isOnline() && showing(session.viewer().getOpenInventory())) {
            session.viewer().closeInventory();
        }
    }
}
