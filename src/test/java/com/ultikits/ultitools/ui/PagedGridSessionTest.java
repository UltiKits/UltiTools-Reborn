package com.ultikits.ultitools.ui;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.ultikits.testfixtures.pagedgrid.KitListScreen;
import com.ultikits.ultitools.item.ItemRenderer;
import com.ultikits.ultitools.item.ItemSpec;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.chest.ChestListener;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.IntStream;
import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Material;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;

/** Turns pages through the real chest backend, listener and session runtime. */
class PagedGridSessionTest extends ChestTestFixture {
    private static final int FIRST_ENTRY = 10;
    private static final GridSlot NEXT = GridSlot.of(0, 8);
    private final AtomicLong monotonic = new AtomicLong();

    /** Names go into item meta: MockBukkit inventories drop data components when they copy a stack. */
    @Override ItemRenderer createItemRenderer() {
        ItemRenderer renderer = mock(ItemRenderer.class);
        when(renderer.render(any(ItemSpec.class), any(Audience.class))).thenAnswer(call -> {
            ItemSpec spec = call.getArgument(0);
            ItemStack item = new ItemStack(Material.matchMaterial(spec.itemType().asString()));
            if (spec.name() != null) {
                item.editMeta(meta -> meta.displayName(messages.render(spec.name(), Locale.ENGLISH)));
            }
            return item;
        });
        return renderer;
    }

    @BeforeEach void registerListener() {
        server.getPluginManager().registerEvents(new ChestListener(runtime, monotonic::get), MockBukkit.createMockPlugin());
    }

    @Test void publicApiScreenTurnsPagesInOneInventory() {
        GridSession session = new KitListScreen(service, kits(60)).open(player);
        tick();
        Inventory inventory = top();
        assertThat(shown(FIRST_ENTRY)).isEqualTo("kit1");
        assertThat(shown(KitListScreen.INDICATOR)).isEqualTo("1/3");
        assertThat(shown(KitListScreen.PREVIOUS)).isEmpty();
        assertThat(shown(4)).isEqualTo("Help");
        click(KitListScreen.NEXT);
        assertThat(shown(FIRST_ENTRY)).isEqualTo("kit29");
        assertThat(shown(KitListScreen.PREVIOUS)).isEqualTo("Previous");
        click(KitListScreen.NEXT);
        assertThat(shown(FIRST_ENTRY)).isEqualTo("kit57");
        assertThat(shown(14)).isEmpty();
        assertThat(shown(KitListScreen.INDICATOR)).isEqualTo("3/3");
        assertThat(shown(KitListScreen.NEXT)).isEmpty();
        click(KitListScreen.PREVIOUS);
        assertThat(shown(FIRST_ENTRY)).isEqualTo("kit29");
        assertThat(shown(4)).isEqualTo("Help");
        assertThat(top()).isSameAs(inventory);
        assertThat(session.isOpen()).isTrue();
    }

    @Test void deletingTheOnlyEntryOfTheLastPageShowsTheNewLastPage() {
        GridSession session = new KitListScreen(service, kits(29)).open(player);
        tick();
        click(KitListScreen.NEXT);
        assertThat(shown(FIRST_ENTRY)).isEqualTo("kit29");
        click(FIRST_ENTRY);
        assertThat(shown(FIRST_ENTRY)).isEqualTo("kit1");
        assertThat(shown(KitListScreen.INDICATOR)).isEqualTo("1/1");
        assertThat(PagedGrid.pageOf(session.current())).isOne();
    }

    @Test void twoQuickClicksTurnTwoPages() {
        new KitListScreen(service, kits(100)).open(player);
        tick();
        press(KitListScreen.NEXT);
        press(KitListScreen.NEXT);
        settle();
        assertThat(shown(KitListScreen.INDICATOR)).isEqualTo("3/4");
    }

    @Test void quickClicksPastTheEndStayOnTheLastPage() {
        new KitListScreen(service, kits(29)).open(player);
        tick();
        press(KitListScreen.NEXT);
        press(KitListScreen.NEXT);
        settle();
        assertThat(shown(KitListScreen.INDICATOR)).isEqualTo("2/2");
    }

    @Test void aClickOnTheOldPictureTurnsTheRefreshedListInsteadOfRestoringTheOldOne() {
        KitListScreen screen = new KitListScreen(service, kits(60));
        GridSession session = screen.open(player);
        tick();
        press(KitListScreen.NEXT);
        screen.delete("kit1", session);
        settle();
        assertThat(shown(FIRST_ENTRY)).isEqualTo("kit30");
        click(KitListScreen.PREVIOUS);
        assertThat(shown(FIRST_ENTRY)).isEqualTo("kit2");
    }

    @Test void aClickThatArrivesAfterThePagedGridWasReplacedDoesNothing() {
        GridSession session = new KitListScreen(service, kits(60)).open(player);
        tick();
        Grid details = Grid.builder(Text.plain("Kits"), 6).build();
        press(KitListScreen.NEXT);
        session.update(details);
        settle();
        assertThat(session.current()).isSameAs(details);
        assertThat(session.isOpen()).isTrue();
    }

    @Test void bindingsInTheFrameStayAttachedAcrossPages() {
        SlotContainer box = container(1, List.of(stack(Material.STONE, 8)));
        GridSession session = open(bound(box, GridSlot.of(0, 0)).page(1));
        assertThat(box.isViewed()).isTrue();
        click(NEXT.index());
        assertThat(PagedGrid.pageOf(session.current())).isEqualTo(2);
        assertThat(box.isViewed()).isTrue();
        assertThat(top().getItem(0)).isEqualTo(stack(Material.STONE, 8));
    }

    @Test void pagedSlotsMayNotCoverABoundSlot() {
        SlotContainer box = container(1, List.of(stack(Material.STONE, 8)));
        assertThatIllegalArgumentException().isThrownBy(() -> bound(box, GridSlot.of(1, 0)));
        assertThatIllegalArgumentException().isThrownBy(() -> bound(box, NEXT));
    }

    private static PagedGrid<Integer> bound(SlotContainer box, GridSlot slot) {
        Grid frame = Grid.builder(Text.plain("Bound"), 2).bind(slot, box, 0, BindingMode.EDITABLE).build();
        ItemSpec icon = ItemSpec.builder(Material.PAPER).build();
        return PagedGrid.builder(frame, List.of(1, 2)).area(1, 0, 1, 1).item(entry -> GridItem.of(icon))
                .next(NEXT, icon).build();
    }

    private static List<String> kits(int count) {
        return IntStream.rangeClosed(1, count).mapToObj(number -> "kit" + number).toList();
    }

    private void click(int slot) {
        press(slot);
        settle();
    }

    /** One left click 50 ms after the previous one, faster than the chest backend's icon throttle. */
    private void press(int slot) {
        monotonic.addAndGet(50_000_000L);
        server.getPluginManager().callEvent(new InventoryClickEvent(player.getOpenInventory(),
                InventoryType.SlotType.CONTAINER, slot, ClickType.LEFT, InventoryAction.PICKUP_ALL));
    }

    private void settle() { for (int tick = 0; tick < 4; tick++) { tick(); } }

    private String shown(int slot) {
        ItemStack item = top().getItem(slot);
        return item == null || item.isEmpty() ? ""
                : PlainTextComponentSerializer.plainText().serialize(item.getItemMeta().displayName());
    }
}
