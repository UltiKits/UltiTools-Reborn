package com.ultikits.ultitools.ui;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.spy;

import com.ultikits.ultitools.item.ItemSpec;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.chest.ChestListener;
import com.ultikits.ultitools.ui.container.FrameworkContainerRuntime;
import com.ultikits.ultitools.ui.runtime.ContainerRuntime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.event.Event;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockbukkit.mockbukkit.MockBukkit;

/** A chest screen keeps what the framework drew in its slots, with the real container engine and listener. */
class ChestSlotRestoreTest extends ChestTestFixture {
    private static final GridSlot BOUND = GridSlot.ofIndex(0);
    private static final int ICON = 1;
    private static final int FREE = 8;
    private final List<String> warnings = new ArrayList<>();
    private Plugin other;
    private SlotContainer box;

    @Override ContainerRuntime createContainerRuntime() {
        Thread thread = Thread.currentThread();
        return new FrameworkContainerRuntime(() -> thread.equals(Thread.currentThread()), (viewer, text) -> { });
    }

    @BeforeEach void prepareScreen() {
        logger.setUseParentHandlers(false);
        logger.addHandler(new Handler() {
            @Override public void publish(LogRecord record) {
                if (record.getLevel().intValue() >= Level.WARNING.intValue()) { warnings.add(record.getMessage()); }
            }
            @Override public void flush() { /* Records are captured synchronously. */ }
            @Override public void close() { /* No external resources. */ }
        });
        other = MockBukkit.createMockPlugin("Other");
        server.getPluginManager().registerEvents(new ChestListener(runtime), MockBukkit.createMockPlugin());
        box = container(1, List.of(stack(Material.STONE, 8)));
        player.getInventory().setItem(20, stack(Material.STONE, 5));
    }

    @Test void slotsChangedWhileTheScreenOpensAreDrawnAgainWithoutAWarning() {
        on(InventoryOpenEvent.class, event -> swapBoundSlotAndIcon(event.getInventory()));
        open(screen("Chest"));
        assertDrawn();
        assertThat(warnings).isEmpty();
    }

    @Test void slotsChangedWhileANewTitleOpensAreDrawnAgainWithoutAWarning() {
        GridSession session = open(screen("Chest"));
        on(InventoryOpenEvent.class, event -> swapBoundSlotAndIcon(event.getInventory()));
        retitle(session);
        assertDrawn();
        assertThat(warnings).isEmpty();
    }

    @Test void aNewTitleShowsTheDrawnSlotsAndReportsTheChangedOnes() {
        GridSession session = open(screen("Chest"));
        session.update(screen("Second"));
        tick();
        top().setItem(ICON, null);
        top().setItem(FREE, stack(Material.DIRT, 3));
        tick();
        assertThat(player.getOpenInventory().title()).isEqualTo(Component.text("Second"));
        assertDrawn();
        assertOneWarning(2);
    }

    @Test void aSlotChangedByACloseListenerDuringANewTitleIsNotCarriedOver() {
        GridSession session = open(screen("Chest"));
        on(InventoryCloseEvent.class, event -> event.getInventory().setItem(FREE, stack(Material.DIRT, 3)));
        retitle(session);
        assertDrawn();
        assertOneWarning(1);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, ICON, FREE})
    void aChangedSlotIsRestoredAndReportedBeforeTheNextRedraw(int slot) {
        open(screen("Chest"));
        top().setItem(slot, stack(Material.DIRT, 3));
        box.load(List.of(stack(Material.STONE, 7)));
        tick();
        assertThat(displayed(top(), 0)).isEqualTo(stack(Material.STONE, 7));
        assertThat(displayed(top(), ICON)).isEqualTo(stack(Material.EMERALD, 1));
        assertThat(displayed(top(), FREE).isEmpty()).isTrue();
        assertThat(box.get(0)).isEqualTo(stack(Material.STONE, 7));
        assertPlayerItemsUntouched();
        assertOneWarning(1);
    }

    @Test void aChangedAmountIsRestoredAndReportedBeforeAGridUpdate() {
        GridSession session = open(screen("Chest"));
        top().setItem(0, stack(Material.STONE, 1));
        session.update(screen("Chest"));
        tick();
        assertDrawn();
        assertPlayerItemsUntouched();
        assertOneWarning(1);
    }

    @ParameterizedTest
    @EnumSource(Closing.class)
    void aChangedSlotIsRestoredAndReportedWhenTheScreenCloses(Closing closing) {
        GridSession session = open(screen("Chest"));
        Inventory shown = top();
        shown.setItem(0, null);
        shown.setItem(FREE, stack(Material.DIRT, 3));
        switch (closing) {
            case PLAYER -> player.closeInventory();
            case CODE -> session.close();
            default -> player.openInventory(server.createInventory(null, 9, Component.text("Foreign")));
        }
        tick();
        assertThat(session.isOpen()).isFalse();
        assertThat(displayed(shown, 0)).isEqualTo(stack(Material.STONE, 8));
        assertThat(displayed(shown, FREE).isEmpty()).isTrue();
        assertPlayerItemsUntouched();
        assertOneWarning(2);
    }

    @Test void repeatedChangesUnderOneOwnerAreReportedOnce() {
        GridSession session = open(screen("Chest"));
        top().setItem(FREE, stack(Material.DIRT, 3));
        session.update(screen("Chest"));
        tick();
        top().setItem(FREE, stack(Material.DIRT, 4));
        player.closeInventory();
        tick();
        assertOneWarning(1);
    }

    @Test void eachOwnerIsReportedOnItsOwn() {
        open(screen("Chest"));
        top().setItem(FREE, stack(Material.DIRT, 3));
        runtime.service("another-owner").show(player, Grid.builder(Text.plain("Other"), 1).build());
        tick();
        top().setItem(FREE, stack(Material.DIRT, 3));
        player.closeInventory();
        assertThat(warnings).hasSize(2);
        assertThat(warnings.get(0)).contains("chest-test");
        assertThat(warnings.get(1)).contains("another-owner");
    }

    @Test void ordinaryUseReportsNothing() {
        GridSession session = open(screen("Chest"));
        click(0, ClickType.LEFT, InventoryAction.PICKUP_ALL);
        click(0, ClickType.LEFT, InventoryAction.PLACE_ALL);
        click(0, ClickType.SHIFT_LEFT, InventoryAction.MOVE_TO_OTHER_INVENTORY);
        click(20, ClickType.SHIFT_LEFT, InventoryAction.MOVE_TO_OTHER_INVENTORY);
        click(ICON, ClickType.LEFT, InventoryAction.PICKUP_ALL);
        server.getPluginManager().callEvent(new InventoryClickEvent(player.getOpenInventory(),
                InventoryType.SlotType.CONTAINER, 0, ClickType.NUMBER_KEY, InventoryAction.HOTBAR_SWAP, 2));
        tick();
        drag();
        player.getInventory().addItem(stack(Material.EMERALD, 1), stack(Material.STONE, 8));
        box.load(List.of(stack(Material.DIRT, 5)));
        player.getInventory().addItem(stack(Material.DIRT, 5));
        tick();
        assertThat(displayed(top(), 0)).isEqualTo(stack(Material.DIRT, 5));
        session.update(Grid.builder(Text.plain("Chest"), 1).set(0, 2, ItemSpec.builder(Material.GOLD_INGOT).build(), null)
                .bind(BOUND, box, 0, BindingMode.EDITABLE).build());
        tick();
        assertThat(displayed(top(), ICON).isEmpty()).isTrue();
        assertThat(displayed(top(), 2)).isEqualTo(stack(Material.GOLD_INGOT, 1));
        retitle(session);
        box.load(List.of(stack(Material.STONE, 2)));
        player.closeInventory();
        tick();
        assertThat(warnings).isEmpty();
    }

    @Test void anAmountTheServerLimitsIsNotAChange() {
        try (var bukkit = mockStatic(Bukkit.class, CALLS_REAL_METHODS)) {
            // Paper stores at most 99 items in a slot; MockBukkit has no such limit.
            bukkit.when(() -> Bukkit.createInventory(any(InventoryHolder.class), eq(9), any(Component.class)))
                    .thenAnswer(call -> {
                        Inventory limited = spy(server.createInventory(call.getArgument(0), 9, (Component) call.getArgument(2)));
                        doAnswer(write -> {
                            ItemStack item = write.getArgument(1);
                            if (item != null && item.getAmount() > 99) { item.setAmount(99); }
                            return write.callRealMethod();
                        }).when(limited).setItem(anyInt(), any());
                        return limited;
                    });
            box.load(List.of(stack(Material.STONE, 100)));
            GridSession session = open(screen("Chest"));
            assertThat(displayed(top(), 0).getAmount()).isEqualTo(99);
            session.update(screen("Chest"));
            tick();
            retitle(session);
            player.closeInventory();
            tick();
            assertThat(box.get(0).getAmount()).isEqualTo(100);
            assertThat(warnings).isEmpty();
        }
    }

    private enum Closing { PLAYER, CODE, ANOTHER_SCREEN }

    private Grid screen(String title) {
        return Grid.builder(Text.plain(title), 1).set(0, ICON, ItemSpec.builder(Material.EMERALD).build(), null)
                .bind(BOUND, box, 0, BindingMode.EDITABLE).build();
    }

    private void retitle(GridSession session) {
        Inventory previous = top();
        Grid current = session.current();
        Grid.Builder next = Grid.builder(Text.plain("Second"), 1).bind(BOUND, box, 0, BindingMode.EDITABLE);
        current.items().forEach(next::set);
        session.update(next.build());
        tick();
        tick();
        assertThat(top()).isNotSameAs(previous);
    }

    private void swapBoundSlotAndIcon(Inventory shown) {
        ItemStack icon = shown.getItem(ICON).clone();
        shown.setItem(ICON, null);
        shown.setItem(FREE, shown.getItem(0).clone());
        shown.setItem(0, icon);
    }

    private void click(int raw, ClickType click, InventoryAction action) {
        server.getPluginManager().callEvent(new InventoryClickEvent(player.getOpenInventory(),
                InventoryType.SlotType.CONTAINER, raw, click, action));
        tick();
    }

    private void drag() {
        box.load(List.of(ItemStack.empty()));
        tick();
        InventoryView view = player.getOpenInventory();
        ItemStack cursor = stack(Material.STONE, 4);
        view.setCursor(ItemStack.empty());
        server.getPluginManager().callEvent(new InventoryDragEvent(view, ItemStack.empty(), cursor, false, Map.of(0, cursor)));
        view.setCursor(cursor);
        tick();
        assertThat(displayed(top(), 0)).isEqualTo(cursor);
    }

    private <E extends Event> void on(Class<E> type, Consumer<E> action) {
        server.getPluginManager().registerEvent(type, new Listener() { }, EventPriority.NORMAL,
                (listener, event) -> action.accept(type.cast(event)), other);
    }

    private void assertDrawn() {
        assertThat(displayed(top(), 0)).isEqualTo(stack(Material.STONE, 8));
        assertThat(displayed(top(), ICON)).isEqualTo(stack(Material.EMERALD, 1));
        for (int slot = 2; slot <= FREE; slot++) { assertThat(displayed(top(), slot).isEmpty()).as("slot %d", slot).isTrue(); }
    }

    private void assertPlayerItemsUntouched() {
        assertThat(player.getInventory().getItem(20)).isEqualTo(stack(Material.STONE, 5));
        assertThat(player.getInventory().all(Material.STONE)).hasSize(1);
        assertThat(player.getInventory().contains(Material.DIRT)).isFalse();
        assertThat(player.getItemOnCursor().isEmpty()).isTrue();
    }

    private void assertOneWarning(int slots) {
        assertThat(warnings).singleElement().asString()
                .contains("chest-test", "Alice", slots + (slots == 1 ? " slot " : " slots "), "The screen was restored; check the items of this player.");
    }

    private static ItemStack displayed(Inventory inventory, int slot) {
        ItemStack item = inventory.getItem(slot);
        return item == null || item.isEmpty() ? ItemStack.empty() : item;
    }
}
