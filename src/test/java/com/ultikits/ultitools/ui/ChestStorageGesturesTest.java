package com.ultikits.ultitools.ui;

import static org.assertj.core.api.Assertions.assertThat;

import com.ultikits.ultitools.ui.ContainerSpec.StorageGesture;
import com.ultikits.ultitools.ui.chest.ChestListener;
import com.ultikits.ultitools.ui.container.FrameworkContainerRuntime;
import com.ultikits.ultitools.ui.runtime.ContainerRuntime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.atomic.AtomicReference;
import org.bukkit.Material;
import org.bukkit.entity.Player;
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
    void explicitEndWaitsForOffhandToSettle(boolean refused) {
        AtomicReference<SlotContainer> target = new AtomicReference<>();
        AtomicReference<ContainerState> stateDuringPolicy = new AtomicReference<>();
        List<CompletionStage<EndOutcome>> endings = new ArrayList<>();
        List<ContainerChange> changes = new ArrayList<>();
        List<ItemStack> undelivered = new ArrayList<>();
        SlotContainer box = service.container(ContainerSpec.storage(1).disposition(Disposition.RETURN_TO_CONTRIBUTORS)
                .initial(player.getUniqueId(), List.of(stone(8))).allowGestures(StorageGesture.OFFHAND_SWAP)
                .undelivered((id, items) -> undelivered.addAll(items)).onChange(changes::add).policy(request -> {
                    if (request.kind() == TransferKind.TAKE_OUT) { return TransferDecision.allow(); }
                    endings.add(target.get().end());
                    endings.add(target.get().end());
                    stateDuringPolicy.set(target.get().state());
                    return refused ? TransferDecision.refuse() : TransferDecision.allow();
                }).build());
        target.set(box);
        open(grid(box, BindingMode.EDITABLE));
        ItemStack shield = stack(Material.SHIELD, 1);
        player.getInventory().setItemInOffHand(shield);

        click(0, ClickType.SWAP_OFFHAND, InventoryAction.HOTBAR_SWAP);
        tick();

        assertThat(storageAmount(Material.STONE)).isEqualTo(refused ? 8 : 0);
        assertThat(storageAmount(Material.SHIELD)).isEqualTo(refused ? 0 : 1);
        assertThat(player.getInventory().getItemInOffHand()).isEqualTo(refused ? shield : stone(8));
        assertThat(box.state()).isEqualTo(ContainerState.ENDED);
        assertThat(box.contents()).containsExactly(ItemStack.empty());
        assertThat(box.changes().isEmpty()).isTrue();
        assertThat(undelivered).isEmpty();
        assertThat(changes).hasSize(refused ? 0 : 2);
        assertThat(stateDuringPolicy).hasValue(ContainerState.EDITABLE);
        assertThat(endings).containsExactly(box.end(), box.end());
        assertThat(endings.getFirst().toCompletableFuture()).isCompletedWithValue(EndOutcome.RETURNED);
    }

    @Test void bukkitCloseDuringCollectRestoresStagedContentsBeforeLastViewerEndsBox() {
        List<ContainerChange> changes = new ArrayList<>();
        SlotContainer box = service.container(returning(2)
                .initial(player.getUniqueId(), List.of(stone(3), stone(4)))
                .allowGestures(StorageGesture.COLLECT_TO_CURSOR).onChange(changes::add).policy(request -> {
                    if (request.index() == 1) { closeAndReturnCursor(request.viewer()); }
                    return TransferDecision.allow();
                }).build());
        GridSession session = open(grid(box, BindingMode.EDITABLE));
        player.setItemOnCursor(stone(1));
        player.getInventory().setItem(9, stone(5));
        ContainerChanges before = box.changes();

        click(0, ClickType.DOUBLE_CLICK, InventoryAction.COLLECT_TO_CURSOR);

        assertThat(box.contents()).containsExactly(stone(3), stone(4));
        assertThat(box.changes().putIn()).containsExactlyElementsOf(before.putIn());
        assertThat(box.changes().takenOut()).isEmpty();
        assertThat(changes).isEmpty();
        assertClosedAndReturned(box, session, 13);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void crossDragSettlesBeforeFrameworkCloseOrRollsBackIfBukkitAlreadyClosed(boolean bukkitClose) {
        AtomicReference<GridSession> opened = new AtomicReference<>();
        List<ContainerChange> changes = new ArrayList<>();
        SlotContainer box = service.container(returning(2)
                .allowGestures(StorageGesture.CROSS_DRAG).onChange(changes::add).policy(request -> {
                    if (request.index() == 1) {
                        if (bukkitClose) { closeAndReturnCursor(request.viewer()); }
                        else { opened.get().close(); }
                    }
                    return TransferDecision.allow();
                }).build());
        GridSession session = open(grid(box, BindingMode.EDITABLE));
        opened.set(session);
        InventoryView view = player.getOpenInventory();
        int raw = top().getSize();
        ItemStack oldCursor = stone(12);
        InventoryDragEvent event = new InventoryDragEvent(view, ItemStack.empty(), oldCursor, false,
                Map.of(0, stone(4), 1, stone(4), raw, stone(4)));
        server.getPluginManager().callEvent(event);
        assertThat(event.isCancelled()).isTrue();
        view.setCursor(oldCursor);
        tick();

        assertThat(changes).hasSize(bukkitClose ? 0 : 2);
        assertClosedAndReturned(box, session, 12);
        CloseReason expected = bukkitClose ? CloseReason.INTERRUPTED : CloseReason.CLOSED_BY_CODE;
        assertThat(session.result().toCompletableFuture()).isCompletedWithValue(new UiResult.Closed<Ack>(expected));
    }

    @Test void bukkitCloseDuringShiftMoveRollsBackTheEarlierPut() {
        List<ContainerChange> changes = new ArrayList<>();
        SlotContainer box = service.container(returning(2)
                .initial(player.getUniqueId(), List.of(stone(60), ItemStack.empty()))
                .onChange(changes::add).policy(request -> {
                    if (request.index() == 1) { request.viewer().closeInventory(); }
                    return TransferDecision.allow();
                }).build());
        GridSession session = open(grid(box, BindingMode.EDITABLE));
        player.getInventory().setItem(9, stone(8));

        click(top().getSize(), ClickType.SHIFT_LEFT, InventoryAction.MOVE_TO_OTHER_INVENTORY);

        assertThat(box.contents()).containsExactly(stone(60), ItemStack.empty());
        assertThat(box.changes().putIn()).containsExactly(stone(60));
        assertThat(player.getInventory().getItem(9)).isEqualTo(stone(8));
        assertThat(changes).isEmpty();
        assertClosedAndReturned(box, session, 68);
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

    private static ContainerSpec.Builder returning(int size) {
        return ContainerSpec.storage(size).disposition(Disposition.RETURN_TO_CONTRIBUTORS)
                .undelivered((contributor, items) -> assertThat(items).isEmpty());
    }

    private void assertClosedAndReturned(SlotContainer box, GridSession session, int expectedStone) {
        tick();
        tick();
        assertThat(session.isOpen()).isFalse();
        assertThat(box.state()).isEqualTo(ContainerState.ENDED);
        assertThat(box.contents()).allMatch(ItemStack::isEmpty);
        assertThat(box.end().toCompletableFuture()).isCompletedWithValue(EndOutcome.RETURNED);
        assertThat(player.getItemOnCursor()).isEqualTo(ItemStack.empty());
        assertThat(storageAmount(Material.STONE)).isEqualTo(expectedStone);
    }

    private int storageAmount(Material material) {
        return Arrays.stream(player.getInventory().getStorageContents())
                .filter(item -> item != null && item.getType() == material).mapToInt(ItemStack::getAmount).sum();
    }

    private static void closeAndReturnCursor(Player viewer) {
        ItemStack carried = viewer.getItemOnCursor().clone();
        viewer.closeInventory();
        assertThat(viewer.getInventory().addItem(carried)).isEmpty();
    }

    private static ItemStack stone(int amount) { return stack(Material.STONE, amount); }
    private static boolean isEmpty(ItemStack item) { return item == null || item.isEmpty(); }
}
