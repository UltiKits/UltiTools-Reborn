package com.ultikits.ultitools.ui.chest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.ultikits.ultitools.scheduling.Scheduler;
import com.ultikits.ultitools.scheduling.TaskContext;
import com.ultikits.ultitools.ui.CloseCause;
import com.ultikits.ultitools.ui.Grid;
import com.ultikits.ultitools.ui.GridSession;
import com.ultikits.ultitools.ui.UiBackend.BackendCallbacks;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class ChestReopenFailureTest {
    @Test void closingReleasesTheOriginalStacksEvenIfTheScreenIsStillReferenced() {
        var session = mock(GridSession.class);
        var grid = mock(Grid.class);
        when(grid.rows()).thenReturn(1);
        when(session.viewer()).thenReturn(mock(Player.class));
        try (var bukkit = mockStatic(Bukkit.class)) {
            Inventory inventory = mock(Inventory.class);
            bukkit.when(() -> Bukkit.createInventory(any(InventoryHolder.class), eq(9), any(Component.class)))
                    .thenReturn(inventory);
            var screen = new ChestMenuScreen(session, mock(BackendCallbacks.class), mock(Scheduler.class), grid, Component.empty());
            ItemStack[] originals = screen.icons("v1");
            originals[0] = mock(ItemStack.class);
            originals[8] = mock(ItemStack.class);
            screen.close();
            assertThat(originals).containsOnlyNulls();
        }
    }

    @Test
    void throwingTitleReopenDeliversExactlyOneCloseCallback() {
        var callbacks = mock(BackendCallbacks.class);
        var session = mock(GridSession.class);
        var viewer = mock(Player.class);
        var scheduler = mock(Scheduler.class);
        var tasks = mock(TaskContext.class);
        var current = mock(Inventory.class);
        var replacement = mock(Inventory.class);
        var view = mock(InventoryView.class);
        var cursor = mock(ItemStack.class);
        var grid = mock(Grid.class);
        var failure = new IllegalStateException("Cannot reopen the inventory");
        when(grid.rows()).thenReturn(1);
        when(session.viewer()).thenReturn(viewer);
        when(session.isOpen()).thenReturn(true);
        when(viewer.isOnline()).thenReturn(true);
        when(viewer.getOpenInventory()).thenReturn(view);
        when(viewer.getItemOnCursor()).thenReturn(cursor);
        when(viewer.openInventory(replacement)).thenThrow(failure);
        when(cursor.isEmpty()).thenReturn(true);
        when(view.getType()).thenReturn(InventoryType.CHEST);
        when(view.getTopInventory()).thenReturn(current);
        when(current.getContents()).thenReturn(new ItemStack[9]);
        when(scheduler.entity(viewer)).thenReturn(tasks);

        try (var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(() -> Bukkit.createInventory(any(InventoryHolder.class), eq(9), any(Component.class)))
                    .thenReturn(current, replacement);
            var screen = new ChestMenuScreen(session, callbacks, scheduler, grid, Component.text("Before"));
            screen.changeTitle(Component.text("After"));
            var task = ArgumentCaptor.forClass(Runnable.class);
            verify(tasks).run(task.capture());

            assertThatThrownBy(task.getValue()::run).isSameAs(failure);
            verify(callbacks).interrupted(CloseCause.OPEN_REFUSED);
            verifyNoMoreInteractions(callbacks);
        }
    }
}
