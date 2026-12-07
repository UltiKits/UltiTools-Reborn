package com.ultikits.ultitools.ui;

import static org.assertj.core.api.Assertions.assertThat;

import com.ultikits.ultitools.ui.ContainerSpec.StorageGesture;
import com.ultikits.ultitools.ui.chest.ChestListener;
import com.ultikits.ultitools.ui.container.FrameworkContainerRuntime;
import com.ultikits.ultitools.ui.runtime.ContainerRuntime;
import java.util.List;
import java.util.Map;
import org.bukkit.Material;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockbukkit.mockbukkit.MockBukkit;

class ChestStorageGesturesTest extends ChestTestFixture {
    @Override ContainerRuntime createContainerRuntime() {
        Thread thread = Thread.currentThread();
        return new FrameworkContainerRuntime(() -> thread.equals(Thread.currentThread()), (viewer, text) -> { });
    }

    @BeforeEach void listen() {
        server.getPluginManager().registerEvents(new ChestListener(runtime), MockBukkit.createMockPlugin());
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 9})
    void collectFromEitherAreaRemainsCancelledAndOnlyMovesAuthoritativeItems(int raw) {
        SlotContainer box = create(stone(8), StorageGesture.COLLECT_TO_CURSOR);
        open(grid(box, BindingMode.EDITABLE));
        player.setItemOnCursor(stone(1));
        player.getInventory().setItem(9, stone(5));

        click(raw, ClickType.DOUBLE_CLICK, InventoryAction.COLLECT_TO_CURSOR);

        assertThat(box.get(0).isEmpty()).isTrue();
        assertThat(isEmpty(player.getInventory().getItem(9))).isTrue();
        assertThat(player.getItemOnCursor()).isEqualTo(stone(14));
        assertThat(isEmpty(top().getItem(0))).isTrue();
    }

    @Test void swapUsesOffhandAndNotAHotbarSlot() {
        SlotContainer box = create(stone(8), StorageGesture.OFFHAND_SWAP);
        open(grid(box, BindingMode.EDITABLE));
        ItemStack offhand = stack(Material.SHIELD, 1);
        player.getInventory().setItemInOffHand(offhand);
        player.getInventory().setItem(0, stone(3));

        click(0, ClickType.SWAP_OFFHAND, InventoryAction.HOTBAR_SWAP);

        assertThat(box.get(0)).isEqualTo(offhand);
        assertThat(player.getInventory().getItemInOffHand()).isEqualTo(stone(8));
        assertThat(player.getInventory().getItem(0)).isEqualTo(stone(3));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void deferredCrossDragReadsConvertedSlotAndRejectsAStalePlayerSlot(boolean stale) {
        SlotContainer box = create(ItemStack.empty(), StorageGesture.CROSS_DRAG);
        open(grid(box, BindingMode.EDITABLE));
        InventoryView view = player.getOpenInventory();
        int raw = top().getSize();
        int playerSlot = view.convertSlot(raw);
        assertThat(playerSlot).isEqualTo(9);
        ItemStack oldCursor = stone(8);
        InventoryDragEvent event = new InventoryDragEvent(view, ItemStack.empty(), oldCursor, false,
                Map.of(0, stone(4), raw, stone(4)));
        server.getPluginManager().callEvent(event);
        assertThat(event.isCancelled()).isTrue();
        view.setCursor(oldCursor);
        assertThat(box.get(0).isEmpty()).isTrue();
        assertThat(isEmpty(player.getInventory().getItem(playerSlot))).isTrue();

        if (stale) { player.getInventory().setItem(playerSlot, stone(1)); }
        tick();

        assertThat(box.get(0)).isEqualTo(stale ? ItemStack.empty() : stone(4));
        assertThat(player.getInventory().getItem(playerSlot)).isEqualTo(stone(stale ? 1 : 4));
        assertThat(player.getItemOnCursor()).isEqualTo(stale ? oldCursor : ItemStack.empty());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void deferredCrossDragLeavesItemsAloneAfterCursorChangeOrClose(boolean close) {
        SlotContainer box = create(ItemStack.empty(), StorageGesture.CROSS_DRAG);
        GridSession session = open(grid(box, BindingMode.EDITABLE));
        InventoryView view = player.getOpenInventory();
        int raw = top().getSize();
        ItemStack oldCursor = stone(8);
        InventoryDragEvent event = new InventoryDragEvent(view, ItemStack.empty(), oldCursor, false,
                Map.of(0, stone(4), raw, stone(4)));
        server.getPluginManager().callEvent(event);
        assertThat(event.isCancelled()).isTrue();
        view.setCursor(oldCursor);

        if (close) {
            session.close();
            assertThat(session.isOpen()).isFalse();
            assertThat(view.getCursor()).isEqualTo(oldCursor);
        } else {
            view.setCursor(stone(7));
        }
        ItemStack cursorBeforeTick = player.getItemOnCursor().clone();
        ItemStack[] storageBeforeTick = player.getInventory().getStorageContents();
        tick();

        assertThat(box.get(0)).isEqualTo(ItemStack.empty());
        assertThat(player.getInventory().getStorageContents()).containsExactly(storageBeforeTick);
        assertThat(player.getItemOnCursor()).isEqualTo(close ? ItemStack.empty() : cursorBeforeTick);
    }

    @Test void defaultOffDoesNotCollectFromPlayerStorage() {
        SlotContainer box = create(stone(8));
        open(grid(box, BindingMode.EDITABLE));
        player.getInventory().setItem(9, stone(5));
        player.setItemOnCursor(stone(1));

        click(9, ClickType.DOUBLE_CLICK, InventoryAction.COLLECT_TO_CURSOR);

        assertThat(box.get(0)).isEqualTo(stone(8));
        assertThat(player.getInventory().getItem(9)).isEqualTo(stone(5));
        assertThat(player.getItemOnCursor()).isEqualTo(stone(1));
    }

    private void click(int raw, ClickType type, InventoryAction action) {
        InventoryClickEvent event = new InventoryClickEvent(player.getOpenInventory(),
                InventoryType.SlotType.CONTAINER, raw, type, action);
        server.getPluginManager().callEvent(event);
        assertThat(event.isCancelled()).isTrue();
    }

    private SlotContainer create(ItemStack contents, StorageGesture... gestures) {
        return service.container(ContainerSpec.storage(1).disposition(Disposition.RETURN_TO_CONTRIBUTORS)
                .undelivered((playerId, items) -> { }).allowGestures(gestures).baseline(List.of(contents)).build());
    }

    private static ItemStack stone(int amount) { return stack(Material.STONE, amount); }
    private static boolean isEmpty(ItemStack item) { return item == null || item.isEmpty(); }
}
