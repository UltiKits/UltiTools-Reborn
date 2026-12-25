package com.ultikits.ultitools.manager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import com.ultikits.ultitools.item.ItemRenderer;
import com.ultikits.ultitools.scheduling.ManualScheduler;
import com.ultikits.ultitools.text.FixedLocaleResolver;
import com.ultikits.ultitools.text.InMemoryMessages;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.Ack;
import com.ultikits.ultitools.ui.CloseReason;
import com.ultikits.ultitools.ui.Delivery;
import com.ultikits.ultitools.ui.Grid;
import com.ultikits.ultitools.ui.GridSession;
import com.ultikits.ultitools.ui.UiResult;
import com.ultikits.ultitools.ui.UiService;
import com.ultikits.ultitools.ui.dialog.DialogPresenter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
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

/**
 * A plugin still holds the Player of a connection that ended, for example across a database query, and the player is
 * back on a new one. The old object answers isOnline() with true, because Paper looks the player up by UUID.
 */
@Timeout(20)
class OldPlayerObjectTest {
    private ServerMock server;
    private PlayerMock old;
    private ManualScheduler.Engine clock;
    private UiManager manager;
    private UiService ui;
    private PluginMock plugin;
    private final Object owner = new Object();

    @BeforeEach void setUp() {
        server = MockBukkit.mock();
        old = server.addPlayer("Alice");
        clock = new ManualScheduler.Engine();
        InMemoryMessages messages = new InMemoryMessages("test", new FixedLocaleResolver(Locale.ENGLISH, Optional.empty()));
        manager = UiManager.create(clock.scheduler("FrameworkUi"), messages, mock(ItemRenderer.class),
                Logger.getAnonymousLogger(), Thread.currentThread(), mock(DialogPresenter.class));
        plugin = MockBukkit.createMockPlugin();
        manager.registerListeners(plugin);
        ui = manager.serviceFor(owner, "author");
    }

    @AfterEach void tearDown() {
        try {
            manager.close();
            clock.close();
        } finally { MockBukkit.unmock(); }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void theOldObjectReceivesNothingAndTheNewConnectionEverything(boolean oldObjectFirst) {
        PlayerMock now = rejoin();
        if (!oldObjectFirst) { assertGiven(now, 5); }
        for (int round = 0; round < 3; round++) {
            assertRefused(old, 7);
            assertGiven(now, 5);
        }
        assertThat(stones(now)).isEqualTo(oldObjectFirst ? 15 : 20);
        assertThat(stones(old)).isZero();
    }

    @Test void deliveriesWaitingForBothObjectsDoNotAffectEachOther() {
        PlayerMock now = rejoin();
        for (int slot = 1; slot < 36; slot++) { now.getInventory().setItem(slot, new ItemStack(Material.DIRT, 64)); }
        CompletionStage<Delivery> refused = ui.deliver(old, stone(64));
        assertThat(ui.canDeliver(now, stone(64))).as("the waiting delivery takes no space").isTrue();
        CompletionStage<Delivery> given = ui.deliver(now, stone(64));
        clock.advanceTicks(3);
        assertThat(done(refused).undelivered()).containsExactlyElementsOf(stone(64));
        assertThat(done(given).given()).containsExactlyElementsOf(stone(64));
    }

    @Test void theOldObjectReceivesNothingDuringTheUnloadEither() {
        PlayerMock now = rejoin();
        List<Boolean> answers = new ArrayList<>();
        List<CompletionStage<Delivery>> deliveries = new ArrayList<>();
        show(now).result().thenRun(() -> {
            for (Player player : List.of(old, now)) {
                answers.add(ui.canDeliver(player, stone(3)));
                deliveries.add(ui.deliver(player, stone(3)));
            }
        });
        clock.advanceTicks(1);
        manager.unload(owner);
        assertThat(answers).containsExactly(false, true);
        assertThat(done(deliveries.getFirst()).undelivered()).containsExactlyElementsOf(stone(3));
        assertThat(done(deliveries.getLast()).given()).containsExactlyElementsOf(stone(3));
        assertThat(stones(old)).isZero();
        assertThat(stones(now)).isEqualTo(3);
    }

    @Test void aScreenForTheOldObjectEndsAsDisconnectedAndLeavesTheNewConnectionsScreenOpen() {
        PlayerMock now = rejoin();
        GridSession current = show(now);
        clock.advanceTicks(1);
        GridSession stale = show(old);
        clock.advanceTicks(3);
        assertThat(stale.result().toCompletableFuture()).isCompletedWithValue(new UiResult.Closed<Ack>(CloseReason.DISCONNECTED));
        assertThat(current.isOpen()).isTrue();
    }

    @Test void aCallFromAnotherThreadIsJudgedTheSameWay() throws Exception {
        PlayerMock now = rejoin();
        CompletionStage<Delivery> refused = CompletableFuture.supplyAsync(() -> ui.deliver(old, stone(7))).get(5, TimeUnit.SECONDS);
        CompletionStage<Delivery> given = CompletableFuture.supplyAsync(() -> ui.deliver(now, stone(5))).get(5, TimeUnit.SECONDS);
        clock.advanceTicks(3);
        assertThat(done(refused).undelivered()).containsExactlyElementsOf(stone(7));
        assertThat(done(given).given()).containsExactlyElementsOf(stone(5));
        assertThat(stones(now)).isEqualTo(5);
    }

    @Test void theNewObjectIsTheCurrentOneAlreadyInsideTheJoinEvent() {
        List<Boolean> answers = new ArrayList<>();
        List<CompletionStage<Delivery>> deliveries = new ArrayList<>();
        server.getPluginManager().registerEvents(new Listener() {
            @EventHandler public void welcome(PlayerJoinEvent event) {
                answers.add(ui.canDeliver(event.getPlayer(), stone(2)));
                deliveries.add(ui.deliver(event.getPlayer(), stone(2)));
            }
        }, plugin);
        PlayerMock now = rejoin();
        assertThat(answers).containsExactly(true);
        assertThat(done(deliveries.getFirst()).given()).containsExactlyElementsOf(stone(2));
        assertThat(stones(now)).isEqualTo(2);
    }

    /** Not possible on Paper, but tests of module authors do this with a mock server. */
    @Test void anObjectThatJoinsAgainIsConnectedAgain() {
        assertThat(old.disconnect()).isTrue();
        clock.advanceTicks(2);
        assertThat(old.reconnect()).isTrue();
        assertGiven(old, 5);
    }

    /** Paper's order: the quit event, then the entity task queue ends for good, then the player leaves the list. */
    private PlayerMock rejoin() {
        server.getPluginManager().callEvent(new PlayerQuitEvent(old, Component.empty()));
        clock.retire(old);
        server.getPlayerList().disconnectPlayer(old);
        clock.advanceTicks(5);
        PlayerMock now = new PlayerMock(server, "Alice", old.getUniqueId());
        server.addPlayer(now);
        clock.advanceTicks(5);
        assertThat(server.getPlayer(old.getUniqueId())).isSameAs(now);
        assertThat(old.isOnline()).isTrue();
        return now;
    }

    private GridSession show(Player viewer) { return ui.show(viewer, Grid.builder(Text.plain("Box"), 1).build()); }

    private void assertGiven(Player player, int amount) {
        assertThat(ui.canDeliver(player, stone(amount))).isTrue();
        int before = stones(player);
        CompletionStage<Delivery> stage = ui.deliver(player, stone(amount));
        clock.advanceTicks(3);
        assertThat(done(stage)).isEqualTo(new Delivery(stone(amount), List.of(), List.of()));
        assertThat(stones(player)).isEqualTo(before + amount);
    }

    private void assertRefused(Player player, int amount) {
        assertThat(ui.canDeliver(player, stone(amount))).isFalse();
        CompletionStage<Delivery> stage = ui.deliver(player, stone(amount));
        clock.advanceTicks(3);
        assertThat(done(stage)).isEqualTo(new Delivery(List.of(), List.of(), stone(amount)));
    }

    private static Delivery done(CompletionStage<Delivery> stage) {
        assertThat(stage.toCompletableFuture()).isCompleted();
        return stage.toCompletableFuture().join();
    }

    private static List<ItemStack> stone(int amount) { return List.of(new ItemStack(Material.STONE, amount)); }

    private static int stones(Player player) {
        return Arrays.stream(player.getInventory().getStorageContents())
                .filter(item -> item != null && item.getType() == Material.STONE).mapToInt(ItemStack::getAmount).sum();
    }
}
