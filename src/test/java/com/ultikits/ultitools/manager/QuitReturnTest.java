package com.ultikits.ultitools.manager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import com.ultikits.ultitools.item.ItemRenderer;
import com.ultikits.ultitools.scheduling.ManualScheduler;
import com.ultikits.ultitools.text.FixedLocaleResolver;
import com.ultikits.ultitools.text.InMemoryMessages;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.Ack;
import com.ultikits.ultitools.ui.BindingMode;
import com.ultikits.ultitools.ui.CloseReason;
import com.ultikits.ultitools.ui.ContainerSpec;
import com.ultikits.ultitools.ui.ContainerState;
import com.ultikits.ultitools.ui.Disposition;
import com.ultikits.ultitools.ui.EndOutcome;
import com.ultikits.ultitools.ui.Grid;
import com.ultikits.ultitools.ui.GridSession;
import com.ultikits.ultitools.ui.SlotContainer;
import com.ultikits.ultitools.ui.UiResult;
import com.ultikits.ultitools.ui.UiService;
import com.ultikits.ultitools.ui.dialog.DialogPresenter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.logging.Logger;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.entity.Item;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;
import org.mockbukkit.mockbukkit.plugin.PluginMock;

/** Author code uses only the public UI API; quits arrive through the registered Bukkit listeners. */
@Timeout(20)
class QuitReturnTest {
    private ServerMock server;
    private PlayerMock alice;
    private PlayerMock bob;
    private ManualScheduler.Engine clock;
    private UiManager manager;
    private UiService ui;
    private PluginMock plugin;
    private final Map<UUID, Integer> undelivered = new LinkedHashMap<>();

    @BeforeEach void setUp() {
        server = MockBukkit.mock();
        alice = server.addPlayer("Alice");
        bob = server.addPlayer("Bob");
        clock = new ManualScheduler.Engine();
        InMemoryMessages messages = new InMemoryMessages("test", new FixedLocaleResolver(Locale.ENGLISH, Optional.empty()));
        manager = UiManager.create(clock.scheduler("FrameworkUi"), messages, mock(ItemRenderer.class),
                Logger.getAnonymousLogger(), Thread.currentThread(), mock(DialogPresenter.class));
        plugin = MockBukkit.createMockPlugin();
        manager.registerListeners(plugin);
        ui = manager.serviceFor(new Object(), "author");
    }

    @AfterEach void tearDown() {
        try {
            manager.close();
            clock.close();
        } finally { MockBukkit.unmock(); }
    }

    @Test void itemsAreInTheInventoryBeforeOtherQuitListenersAndTheServerSave() {
        List<Integer> seen = new ArrayList<>();
        server.getPluginManager().registerEvents(new Listener() {
            @EventHandler(priority = EventPriority.LOW)
            public void save(PlayerQuitEvent event) { seen.add(stones(event.getPlayer())); }
        }, plugin);
        SlotContainer box = ui.container(spec(alice, 40).returnDuringQuit(true).build());
        GridSession session = show(alice, box);

        quit(alice);

        assertThat(seen).containsExactly(40);
        assertThat(stones(alice)).isEqualTo(40);
        assertThat(session.result().toCompletableFuture()).isCompletedWithValue(new UiResult.Closed<Ack>(CloseReason.DISCONNECTED));
        assertThat(box.end().toCompletableFuture()).isCompletedWithValue(EndOutcome.RETURNED);
        assertOnlyOnce(40);
        assertThat(undelivered).isEmpty();
    }

    @Test void withoutTheOptionTheHandlerStillReceivesTheItemsAfterTheEvent() {
        SlotContainer box = ui.container(spec(alice, 40).build());
        GridSession session = show(alice, box);
        quit(alice);
        assertThat(session.result().toCompletableFuture()).as("the result still waits for the next tick").isNotDone();
        assertThat(box.isViewed()).isTrue();
        assertThat(stones(alice)).isZero();
        assertThat(undelivered).isEmpty();
        server.getPlayerList().disconnectPlayer(alice); // Paper takes the player off the list after the save.
        clock.advanceTicks(3);
        assertThat(stones(alice)).isZero();
        assertThat(undelivered).containsExactly(Map.entry(alice.getUniqueId(), 40));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void overflowGoesToTheHandlerAndNeverToTheWorld(boolean mergeRoom) {
        for (int slot = 0; slot < 36; slot++) { alice.getInventory().setItem(slot, new ItemStack(Material.DIRT, 64)); }
        if (mergeRoom) { alice.getInventory().setItem(35, new ItemStack(Material.STONE, 60)); }
        show(alice, ui.container(spec(alice, 40).returnDuringQuit(true).build()));
        quit(alice);
        clock.advanceTicks(2);
        assertThat(stones(alice)).isEqualTo(mergeRoom ? 64 : 0);
        assertThat(undelivered).containsExactly(Map.entry(alice.getUniqueId(), mergeRoom ? 36 : 40));
        assertThat(alice.getWorld().getEntitiesByClass(Item.class)).isEmpty();
    }

    @Test void aDeadPlayersItemsGoToTheHandlerBecauseRespawnDiscardsTheInventory() {
        show(alice, ui.container(spec(alice, 40).returnDuringQuit(true).build()));
        alice.setHealth(0);
        quit(alice);
        clock.advanceTicks(2);
        assertThat(stones(alice)).isZero();
        assertThat(undelivered).containsExactly(Map.entry(alice.getUniqueId(), 40));
    }

    @Test void aSharedContainerStaysOpenAndLaterReturnsEachContributorOnce() {
        SlotContainer box = ui.container(spec(alice, 40).returnDuringQuit(true).build());
        show(alice, box);
        GridSession other = show(bob, box);
        quit(alice);
        assertThat(box.state()).isEqualTo(ContainerState.EDITABLE);
        assertThat(other.isOpen()).isTrue();
        assertThat(stones(alice)).isZero();
        server.getPlayerList().disconnectPlayer(alice);
        other.close();
        clock.advanceTicks(2);
        assertThat(undelivered).containsExactly(Map.entry(alice.getUniqueId(), 40));
    }

    @Test void aTradeEndedByTheResultCallbackReturnsBothOffers() {
        SlotContainer offerA = ui.container(spec(alice, 40).endWhenUnviewed(false).returnDuringQuit(true).build());
        SlotContainer offerB = ui.container(spec(bob, 7).endWhenUnviewed(false).returnDuringQuit(true).build());
        Grid trade = Grid.builder(Text.plain("Trade"), 1).bindRange(0, 0, 1, offerA, 0, BindingMode.EDITABLE)
                .bindRange(0, 8, 1, offerB, 0, BindingMode.VIEW).build();
        ui.show(alice, trade).result().thenRun(() -> {
            offerA.end();
            offerB.end();
        });
        ui.show(bob, trade);
        clock.advanceTicks(1);

        quit(alice);

        assertThat(stones(alice)).isEqualTo(40);
        assertThat(stones(bob)).as("an online contributor is paid by the ordinary delivery").isZero();
        clock.advanceTicks(2);
        assertThat(stones(alice)).isEqualTo(40);
        assertThat(stones(bob)).isEqualTo(7);
        assertThat(undelivered).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void anEndRequestedByTheAuthorsOwnQuitListenerIsStillSaved(boolean optedIn) {
        SlotContainer hidden = ui.container(spec(alice, 40).endWhenUnviewed(false).returnDuringQuit(optedIn).build());
        server.getPluginManager().registerEvents(new Listener() {
            @EventHandler public void stop(PlayerQuitEvent event) { hidden.end(); }
        }, plugin);
        quit(alice);
        assertThat(stones(alice)).isEqualTo(optedIn ? 40 : 0);
        clock.advanceTicks(2);
        assertThat(stones(alice)).isEqualTo(optedIn ? 40 : 0);
        assertThat(undelivered.getOrDefault(alice.getUniqueId(), 0)).isEqualTo(optedIn ? 0 : 40);
    }

    @Test void aReturnStartedJustBeforeTheQuitIsSettledInTheEvent() {
        SlotContainer box = ui.container(spec(alice, 40).endWhenUnviewed(false).returnDuringQuit(true).build());
        box.end();
        assertThat(stones(alice)).isZero();
        quit(alice);
        assertThat(stones(alice)).isEqualTo(40);
        assertOnlyOnce(40);
    }

    private ContainerSpec.Builder spec(PlayerMock contributor, int amount) {
        return ContainerSpec.storage(1).disposition(Disposition.RETURN_TO_CONTRIBUTORS)
                .undelivered((player, items) -> undelivered.merge(player, count(items), Integer::sum))
                .initial(contributor.getUniqueId(), List.of(new ItemStack(Material.STONE, amount)));
    }

    private GridSession show(PlayerMock viewer, SlotContainer box) {
        GridSession session = ui.show(viewer, Grid.builder(Text.plain("Box"), 1)
                .bindRange(0, 0, 1, box, 0, BindingMode.EDITABLE).build());
        clock.advanceTicks(1);
        assertThat(box.isViewed()).isTrue();
        return session;
    }

    /** Paper's order: close the container, call the event, save, and only then take the player off the list. */
    private void quit(PlayerMock player) {
        player.closeInventory(InventoryCloseEvent.Reason.DISCONNECT);
        server.getPluginManager().callEvent(new PlayerQuitEvent(player, Component.empty()));
    }

    private void assertOnlyOnce(int amount) {
        clock.advanceTicks(3);
        assertThat(stones(alice)).isEqualTo(amount);
        assertThat(undelivered).isEmpty();
    }

    private static int stones(org.bukkit.entity.Player player) {
        return count(Arrays.asList(player.getInventory().getStorageContents()));
    }

    private static int count(List<ItemStack> items) {
        return items.stream().filter(item -> item != null && item.getType() == Material.STONE).mapToInt(ItemStack::getAmount).sum();
    }
}
