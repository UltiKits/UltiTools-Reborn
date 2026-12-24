package com.ultikits.ultitools.manager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.ultikits.testfixtures.gridask.SaleScreen;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.item.ItemRenderer;
import com.ultikits.ultitools.item.ItemSpec;
import com.ultikits.ultitools.scheduling.ManualScheduler;
import com.ultikits.ultitools.text.FixedLocaleResolver;
import com.ultikits.ultitools.text.InMemoryMessages;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.BindingMode;
import com.ultikits.ultitools.ui.CloseReason;
import com.ultikits.ultitools.ui.Confirm;
import com.ultikits.ultitools.ui.ContainerSpec;
import com.ultikits.ultitools.ui.ContainerState;
import com.ultikits.ultitools.ui.Disposition;
import com.ultikits.ultitools.ui.Form;
import com.ultikits.ultitools.ui.Grid;
import com.ultikits.ultitools.ui.GridSession;
import com.ultikits.ultitools.ui.ShowOptions;
import com.ultikits.ultitools.ui.SliderInput;
import com.ultikits.ultitools.ui.SlotContainer;
import com.ultikits.ultitools.ui.UiResult;
import com.ultikits.ultitools.ui.UiService;
import com.ultikits.ultitools.ui.UiSession;
import com.ultikits.ultitools.ui.dialog.ButtonRole;
import com.ultikits.ultitools.ui.dialog.DialogModel;
import com.ultikits.ultitools.ui.dialog.DialogPresenter;
import com.ultikits.ultitools.ui.dialog.DialogTicket;
import io.papermc.paper.dialog.DialogResponseView;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.logging.Logger;
import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.damage.DamageSource;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

/** A question over an open grid: the grid comes back, and the real items in it always have exactly one owner. */
@Timeout(20)
class GridAskTest {
    private static final int PRICE_BUTTON = 8;
    private final List<DialogTicket> tickets = new ArrayList<>();
    private final List<Inventory> opened = new ArrayList<>();
    private int dismissals;
    private ServerMock server;
    private PlayerMock viewer;
    private ManualScheduler.Engine clock;
    private UiManager manager;
    private UltiToolsPlugin module;
    private UiService ui;

    @BeforeEach
    void prepare() {
        server = MockBukkit.mock();
        viewer = server.addPlayer("Alice");
        clock = new ManualScheduler.Engine();
        ItemRenderer items = mock(ItemRenderer.class);
        when(items.render(any(ItemSpec.class), any(Audience.class))).thenAnswer(call -> new ItemStack(Material.NAME_TAG));
        manager = UiManager.create(clock.scheduler("GridAsk"),
                new InMemoryMessages("test", new FixedLocaleResolver(Locale.ENGLISH, Optional.empty())), items,
                Logger.getAnonymousLogger(), Thread.currentThread(), new DialogPresenter() {
                    @Override public void show(Player player, DialogModel model, DialogTicket ticket) { tickets.add(ticket); }
                    @Override public void dismiss(Player player) { dismissals++; }
                });
        manager.registerListeners(MockBukkit.createMockPlugin());
        module = mock(UltiToolsPlugin.class);
        when(module.getPluginName()).thenReturn("Sales");
        ui = manager.serviceFor(module);
        listen(new Listener() {
            @EventHandler public void record(InventoryOpenEvent event) { opened.add(event.getInventory()); }
        });
    }

    @AfterEach
    void dispose() {
        try {
            manager.close();
            clock.close();
        } finally {
            MockBukkit.unmock();
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void theGridComesBackWithTheAnswerAndTheItemsStayInItsContainer(boolean asModule) {
        SaleScreen sale = new SaleScreen(asModule ? ui
                : manager.serviceFor(MockBukkit.createMockPlugin("SalePlugin"), "SalePlugin"));
        GridSession session = askedSale(sale);

        assertThat(session.isOpen()).isTrue();
        assertThat(session.result().toCompletableFuture()).isNotDone();
        assertThat(showsAChest()).isFalse();
        assertThat(sale.goods.isViewed()).isTrue();
        assertThat(sale.goods.get(0).getAmount()).isEqualTo(5);
        assertThat(emeraldsOfViewer()).isZero();

        submit("250");
        assertThat(sale.question.isOpen()).isFalse();
        assertThat(showsAChest()).isTrue();
        assertThat(opened).hasSize(2);
        assertThat(session.current().title()).isEqualTo(Text.plain("Sale: 250"));
        assertThat(top().getItem(0)).isEqualTo(new ItemStack(Material.EMERALD, 5));

        // The reopened screen is live: it takes clicks, and its close ends the session and returns the items once.
        click(PRICE_BUTTON, InventoryAction.PICKUP_ALL);
        tick();
        assertThat(tickets).hasSize(2);
        submit("300");
        viewer.closeInventory(InventoryCloseEvent.Reason.PLAYER);
        settle();
        assertClosed(session, CloseReason.PLAYER);
        assertThat(sale.goods.state()).isEqualTo(ContainerState.ENDED);
        assertThat(emeraldsOfViewer()).isEqualTo(5);
        assertThat(sale.undelivered).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(names = {"PLAYER", "TIMED_OUT", "CLOSED_BY_CODE"})
    void theGridComesBackWhenTheQuestionEndsWithoutAnAnswer(CloseReason reason) {
        SaleScreen sale = openSale();
        UiSession<Boolean> question = sale.session.ask(confirmation(),
                ShowOptions.builder().timeout(Duration.ofSeconds(1)).build());
        tick();
        assertThat(showsAChest()).isFalse();
        switch (reason) {
            case PLAYER -> tickets.getFirst().accept(new ButtonRole.Cancel(), null, viewer);
            case TIMED_OUT -> clock.advanceTicks(20);
            default -> question.close();
        }
        settle();
        assertClosed(question, reason);
        assertThat(sale.session.isOpen()).isTrue();
        assertThat(showsAChest()).isTrue();
        assertThat(top().getItem(0)).isEqualTo(new ItemStack(Material.EMERALD, 5));
        assertThat(emeraldsOfViewer()).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"DEATH", "WORLD", "INVENTORY"})
    void whatInterruptsTheQuestionAlsoEndsTheGridAndReturnsTheItems(String event) {
        SaleScreen sale = new SaleScreen(ui);
        askedSale(sale);
        Inventory foreign = server.createInventory(null, 9);
        switch (event) {
            case "DEATH" -> server.getPluginManager().callEvent(new PlayerDeathEvent(viewer, mock(DamageSource.class),
                    new ArrayList<>(), 0, Component.empty(), false));
            case "WORLD" -> server.getPluginManager().callEvent(new PlayerChangedWorldEvent(viewer, viewer.getWorld()));
            default -> viewer.openInventory(foreign);
        }
        settle();
        assertClosed(sale.question, CloseReason.INTERRUPTED);
        assertClosed(sale.session, CloseReason.INTERRUPTED);
        assertThat(sale.goods.state()).isEqualTo(ContainerState.ENDED);
        assertThat(emeraldsOfViewer()).isEqualTo(5);
        if (event.equals("INVENTORY")) { assertThat(top()).isSameAs(foreign); }
    }

    @ParameterizedTest
    @EnumSource(names = {"CLOSED_BY_CODE", "TIMED_OUT", "REPLACED", "OWNER_UNLOADED", "DISCONNECTED"})
    void endingTheGridDuringTheQuestionEndsBothAndReleasesTheItemsOnce(CloseReason reason) {
        SaleScreen sale = new SaleScreen(ui);
        sale.session = ui.show(viewer, sale.grid("timed"), ShowOptions.builder().timeout(Duration.ofSeconds(5)).build());
        tick();
        fill();
        click(PRICE_BUTTON, InventoryAction.PICKUP_ALL);
        tick();
        List<CloseReason> results = new ArrayList<>();
        sale.session.result().thenAccept(result -> results.add(((UiResult.Closed<?>) result).reason()));
        GridSession other = null;
        switch (reason) {
            case CLOSED_BY_CODE -> sale.session.close();
            case TIMED_OUT -> clock.advanceTicks(100);
            case REPLACED -> other = ui.show(viewer, Grid.builder(Text.plain("Other"), 1).build());
            case OWNER_UNLOADED -> manager.unload(module);
            default -> viewer.disconnect();
        }
        settle();
        assertThat(results).containsExactly(reason);
        assertClosed(sale.question, reason);
        assertThat(sale.goods.state()).isEqualTo(ContainerState.ENDED);
        boolean quit = reason == CloseReason.DISCONNECTED;
        assertThat(sale.undelivered).isEqualTo(quit ? List.of(new ItemStack(Material.EMERALD, 5)) : List.of());
        assertThat(emeraldsOfViewer()).isEqualTo(quit ? 0 : 5);
        assertThat(dismissals).isEqualTo(quit ? 0 : 1);
        // Only the replacement opened a second chest, and a late answer changes nothing.
        assertThat(opened).hasSize(other == null ? 1 : 2);
        tickets.getFirst().accept(new ButtonRole.Submit(), response("9"), viewer);
        settle();
        assertThat(opened).hasSize(other == null ? 1 : 2);
        if (other != null) { assertThat(other.isOpen()).isTrue(); }
    }

    @Test
    void askingAgainFromTheAnswerDoesNotFlashTheGridAndClosingItKeepsItAway() {
        SaleScreen sale = openSale();
        List<UiSession<Boolean>> again = new ArrayList<>();
        sale.session.ask(confirmation()).result().thenAccept(first -> {
            again.add(sale.session.ask(confirmation()));
            again.getFirst().result().thenAccept(second -> sale.session.close());
        });
        tick();
        tickets.getFirst().accept(new ButtonRole.Yes(), null, viewer);
        settle();
        assertThat(tickets).hasSize(2);
        assertThat(opened).hasSize(1);
        assertThat(sale.session.isOpen()).isTrue();
        tickets.getLast().accept(new ButtonRole.Yes(), null, viewer);
        settle();
        assertClosed(sale.session, CloseReason.CLOSED_BY_CODE);
        assertThat(opened).hasSize(1);
        assertThat(emeraldsOfViewer()).isEqualTo(5);
    }

    @Test
    void anotherScreenShownFromTheAnswerReplacesTheWaitingGrid() {
        SaleScreen sale = openSale();
        List<GridSession> next = new ArrayList<>();
        sale.session.ask(confirmation()).result().thenAccept(result ->
                next.add(ui.show(viewer, Grid.builder(Text.plain("Next"), 1).build())));
        tick();
        tickets.getFirst().accept(new ButtonRole.Yes(), null, viewer);
        settle();
        assertClosed(sale.session, CloseReason.REPLACED);
        assertThat(next.getFirst().isOpen()).isTrue();
        assertThat(opened).hasSize(2);
        assertThat(emeraldsOfViewer()).isEqualTo(5);
    }

    @Test
    void aSecondQuestionReplacesTheFirstAndTheGridWaitsForTheSecond() {
        SaleScreen sale = openSale();
        UiSession<Boolean> first = sale.session.ask(confirmation());
        tick();
        UiSession<Boolean> second = sale.session.ask(confirmation());
        settle();
        assertClosed(first, CloseReason.REPLACED);
        assertThat(sale.session.isOpen()).isTrue();
        assertThat(showsAChest()).isFalse();
        tickets.getLast().accept(new ButtonRole.No(), null, viewer);
        settle();
        assertThat(second.result().toCompletableFuture()).isCompletedWithValue(new UiResult.Completed<>(false));
        assertThat(showsAChest()).isTrue();
    }

    @Test
    void anUnsupportedSecondQuestionLeavesTheFirstOnScreen() {
        SaleScreen sale = openSale();
        UiSession<Boolean> first = sale.session.ask(confirmation());
        tick();
        UiSession<?> second = sale.session.ask(unsupported());
        settle();
        assertClosed(second, CloseReason.UNSUPPORTED);
        assertThat(first.isOpen()).isTrue();
        assertThat(showsAChest()).isFalse();
    }

    @Test
    void twoClicksInOneTickAskOnce() {
        SaleScreen sale = openSale();
        click(PRICE_BUTTON, InventoryAction.PICKUP_ALL);
        UiSession<?> asked = sale.question;
        server.getPluginManager().callEvent(new InventoryClickEvent(viewer.getOpenInventory(),
                InventoryType.SlotType.CONTAINER, PRICE_BUTTON, ClickType.RIGHT, InventoryAction.PICKUP_HALF));
        settle();
        assertThat(asked).isNull();
        assertThat(tickets).hasSize(1);
        assertThat(sale.question.isOpen()).isTrue();
    }

    @Test
    void updatesDuringTheQuestionAreShownOnReturnAndTheirContainersAreReleasedWithTheGrid() {
        SaleScreen sale = openSale();
        sale.session.ask(confirmation());
        tick();
        sale.goods.load(List.of(new ItemStack(Material.EMERALD, 7)));
        SlotContainer extra = ui.container(ContainerSpec.storage(1).disposition(Disposition.RETURN_TO_CONTRIBUTORS)
                .undelivered((id, items) -> { }).initial(viewer.getUniqueId(), List.of(new ItemStack(Material.EMERALD, 2)))
                .build());
        sale.session.update(Grid.builder(Text.plain("Both"), 1).bindRange(0, 0, 1, sale.goods, 0, BindingMode.EDITABLE)
                .bindRange(0, 1, 1, extra, 0, BindingMode.EDITABLE).build());
        settle();
        assertThat(showsAChest()).isFalse();
        assertThat(extra.isViewed()).isTrue();
        tickets.getFirst().accept(new ButtonRole.Yes(), null, viewer);
        settle();
        assertThat(top().getItem(0)).isEqualTo(new ItemStack(Material.EMERALD, 7));
        assertThat(top().getItem(1)).isEqualTo(new ItemStack(Material.EMERALD, 2));
        sale.session.ask(confirmation());
        tick();
        sale.session.close();
        settle();
        assertThat(extra.state()).isEqualTo(ContainerState.ENDED);
        assertThat(emeraldsOfViewer()).isEqualTo(2);
    }

    @Test
    void aRefusedReturnEndsTheGridAndReturnsTheItems() {
        SaleScreen sale = openSale();
        sale.session.ask(confirmation());
        tick();
        listen(new Listener() {
            @EventHandler public void refuse(InventoryOpenEvent event) { event.setCancelled(true); }
        });
        tickets.getFirst().accept(new ButtonRole.Yes(), null, viewer);
        settle();
        assertClosed(sale.session, CloseReason.INTERRUPTED);
        assertThat(emeraldsOfViewer()).isEqualTo(5);
    }

    @Test
    void anUnsupportedQuestionLeavesTheGridOnScreen() {
        SaleScreen sale = openSale();
        Inventory before = top();
        UiSession<?> question = sale.session.ask(unsupported());
        settle();
        assertClosed(question, CloseReason.UNSUPPORTED);
        assertThat(top()).isSameAs(before);
        assertThat(opened).hasSize(1);
        assertThat(sale.session.isOpen()).isTrue();
    }

    @Test
    void askingFromAnEndedGridOpensNothingAndRepeatsItsReason() {
        SaleScreen sale = openSale();
        viewer.closeInventory(InventoryCloseEvent.Reason.PLAYER);
        UiSession<Boolean> question = sale.session.ask(confirmation());
        settle();
        assertClosed(question, CloseReason.PLAYER);
        assertThat(tickets).isEmpty();
    }

    @Test
    void aGridIsNotAQuestionAndOlderSessionsSaySo() {
        SaleScreen sale = openSale();
        Grid grid = Grid.builder(Text.plain("Inner"), 1).build();
        assertThatThrownBy(() -> sale.session.ask(grid)).isInstanceOf(IllegalArgumentException.class);
        GridSession old = mock(GridSession.class, CALLS_REAL_METHODS);
        assertThatThrownBy(() -> old.ask(confirmation())).isInstanceOf(UnsupportedOperationException.class);
    }

    private SaleScreen openSale() {
        SaleScreen sale = new SaleScreen(ui);
        sale.open(viewer);
        tick();
        fill();
        return sale;
    }

    private GridSession askedSale(SaleScreen sale) {
        GridSession session = sale.open(viewer);
        tick();
        fill();
        click(PRICE_BUTTON, InventoryAction.PICKUP_ALL);
        tick();
        assertThat(tickets).hasSize(1);
        return session;
    }

    /** Puts five emeralds from the cursor into the bound slot. */
    private void fill() {
        viewer.getOpenInventory().setCursor(new ItemStack(Material.EMERALD, 5));
        click(0, InventoryAction.PLACE_ALL);
        assertThat(viewer.getOpenInventory().getCursor().isEmpty()).isTrue();
    }

    private void click(int slot, InventoryAction action) {
        server.getPluginManager().callEvent(new InventoryClickEvent(viewer.getOpenInventory(),
                InventoryType.SlotType.CONTAINER, slot, ClickType.LEFT, action));
    }

    private void submit(String price) {
        tickets.getLast().accept(new ButtonRole.Submit(), response(price), viewer);
        settle();
    }

    private static DialogResponseView response(String price) {
        DialogResponseView response = mock(DialogResponseView.class);
        when(response.getText(anyString())).thenReturn(price);
        return response;
    }

    private void listen(Listener listener) {
        server.getPluginManager().registerEvents(listener, MockBukkit.createMockPlugin("Listener" + System.nanoTime()));
    }

    private Inventory top() { return viewer.getOpenInventory().getTopInventory(); }
    /** MockBukkit reports no top inventory once a screen is closed; Paper reports the player's crafting grid. */
    private boolean showsAChest() { return top() != null && top().getType() == InventoryType.CHEST; }
    private int emeraldsOfViewer() {
        return Arrays.stream(viewer.getInventory().getStorageContents()).filter(Objects::nonNull)
                .filter(item -> item.getType() == Material.EMERALD).mapToInt(ItemStack::getAmount).sum();
    }
    private static Confirm confirmation() { return Confirm.builder(Text.plain("Sure?")).build(); }
    /** A step this fine cannot be represented by the dialog's float slider, so no backend shows it. */
    private static Form unsupported() {
        return Form.builder(Text.plain("Slider"))
                .input(SliderInput.builder("s", Text.plain("S"), 16_777_216, 16_777_226).step(0.5).build()).build();
    }
    private static void assertClosed(UiSession<?> session, CloseReason reason) {
        assertThat(session.result().toCompletableFuture()).isCompletedWithValueMatching(
                result -> result instanceof UiResult.Closed<?> closed && closed.reason() == reason, "closed " + reason);
    }
    private void tick() { clock.advanceTicks(1); }
    private void settle() { clock.advanceTicks(3); }
}
