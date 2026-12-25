package com.ultikits.ultitools.manager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import com.ultikits.ultitools.item.ItemRenderer;
import com.ultikits.ultitools.scheduling.ManualScheduler;
import com.ultikits.ultitools.text.FixedLocaleResolver;
import com.ultikits.ultitools.text.InMemoryMessages;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.Delivery;
import com.ultikits.ultitools.ui.Grid;
import com.ultikits.ultitools.ui.UiService;
import com.ultikits.ultitools.ui.dialog.DialogPresenter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.CompletionStage;
import java.util.logging.Logger;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.entity.Item;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;
import org.mockbukkit.mockbukkit.plugin.PluginMock;

/**
 * Author code uses only the public UI API; respawns and quits arrive through the registered Bukkit listeners.
 * Paper keeps a dead player's entity for 20 ticks, then removes it until the respawn; the player object stays the same.
 */
@Timeout(20)
class DeathDeliveryTest {
    private ServerMock server;
    private PlayerMock alice;
    private ManualScheduler.Engine clock;
    private UiManager manager;
    private UiService ui;
    private PluginMock plugin;
    private final Object owner = new Object();

    @BeforeEach void setUp() {
        server = MockBukkit.mock();
        alice = server.addPlayer("Alice");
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

    @Test void afterAFailedDeliveryOnTheDeathScreenTheRespawnedPlayerReceivesItemsAgain() {
        die();
        removeEntity();
        CompletionStage<Delivery> onDeathScreen = ui.deliver(alice, stone(5));
        clock.advanceTicks(2);
        assertUndelivered(onDeathScreen, 5);
        assertThat(ui.canDeliver(alice, stone(1))).as("still on the death screen").isFalse();

        respawn();

        assertThat(ui.canDeliver(alice, stone(7))).isTrue();
        CompletionStage<Delivery> afterRespawn = ui.deliver(alice, stone(7));
        clock.advanceTicks(3);
        assertThat(done(afterRespawn).given()).containsExactlyElementsOf(stone(7));
        assertThat(stones()).as("nothing is lost or given twice").isEqualTo(7);
        assertThat(alice.getWorld().getEntitiesByClass(Item.class)).isEmpty();
    }

    @Test void everyDeathScreenAndEveryRespawnIsJudgedOnItsOwn() {
        for (int round = 1; round <= 3; round++) {
            die();
            removeEntity();
            for (int attempt = 0; attempt < 3; attempt++) {
                CompletionStage<Delivery> refused = ui.deliver(alice, stone(1));
                clock.advanceTicks(2);
                assertUndelivered(refused, 1);
            }
            respawn();
            alice.getInventory().clear();
            CompletionStage<Delivery> given = ui.deliver(alice, stone(round));
            clock.advanceTicks(2);
            assertThat(done(given).given()).containsExactlyElementsOf(stone(round));
            assertThat(stones()).isEqualTo(round);
        }
    }

    @Test void beforeTheEntityIsRemovedADeadPlayerStillReceivesItemsAndKeepsThem() {
        die();
        assertThat(ui.canDeliver(alice, stone(5))).isTrue();
        CompletionStage<Delivery> pending = ui.deliver(alice, stone(5));
        clock.advanceTicks(1);
        assertThat(done(pending).given()).containsExactlyElementsOf(stone(5));
        removeEntity();
        respawn();
        assertThat(stones()).isEqualTo(5);
    }

    @Test void canDeliverIsFalseOnceTheEntityIsRemovedEvenWithoutAnEarlierAttempt() {
        die();
        removeEntity();
        assertThat(ui.canDeliver(alice, stone(1))).isFalse();
        CompletionStage<Delivery> pending = ui.deliver(alice, stone(1));
        clock.advanceTicks(2);
        assertUndelivered(pending, 1);
    }

    @Test void aRespawnListenerIsToldTheTruthBecauseItsDeliveryArrivesAfterTheRespawn() {
        List<Boolean> answers = new ArrayList<>();
        List<CompletionStage<Delivery>> kits = new ArrayList<>();
        server.getPluginManager().registerEvents(new Listener() {
            @EventHandler public void kit(PlayerRespawnEvent event) {
                answers.add(ui.canDeliver(event.getPlayer(), stone(9)));
                kits.add(ui.deliver(event.getPlayer(), stone(9)));
            }
        }, plugin);
        die();
        removeEntity();
        respawn();
        clock.advanceTicks(2);
        assertThat(answers).containsExactly(true);
        assertThat(done(kits.getFirst()).given()).containsExactlyElementsOf(stone(9));
        server.getScheduler().performOneTick();
        die();
        removeEntity();
        assertThat(ui.canDeliver(alice, stone(1))).as("an old respawn says nothing about this death").isFalse();
    }

    @Test void aDeliveryBesideAWaitingFailureIsReportedOnceAndCanDeliverAgrees() {
        die();
        removeEntity();
        CompletionStage<Delivery> first = ui.deliver(alice, stone(5));
        clock.advanceTicks(1); // Paper has refused the task, but the framework has not reported it yet.
        assertThat(first.toCompletableFuture()).isNotDone();
        respawn();
        assertThat(ui.canDeliver(alice, stone(6))).isFalse();
        CompletionStage<Delivery> second = ui.deliver(alice, stone(6));
        clock.advanceTicks(3);
        assertUndelivered(first, 5);
        assertUndelivered(second, 6);
        assertThat(ui.canDeliver(alice, stone(6))).isTrue();
        CompletionStage<Delivery> retry = ui.deliver(alice, stone(6));
        clock.advanceTicks(1);
        assertThat(done(retry).given()).containsExactlyElementsOf(stone(6));
        assertThat(stones()).isEqualTo(6);
    }

    @Test void quittingInTheTickOfTheRespawnEndsTheOldConnectionForGood() {
        die();
        removeEntity();
        CompletionStage<Delivery> first = ui.deliver(alice, stone(5));
        clock.advanceTicks(1);
        respawn();
        CompletionStage<Delivery> second = ui.deliver(alice, stone(6));
        server.getPluginManager().callEvent(new PlayerQuitEvent(alice, Component.empty()));
        assertThat(ui.canDeliver(alice, stone(1))).isFalse();
        server.getPlayerList().disconnectPlayer(alice);
        clock.advanceTicks(3);
        assertUndelivered(first, 5);
        assertUndelivered(second, 6);
        assertThat(stones()).isZero();
    }

    @Test void anUnloadSettlesAWaitingFailureAtOnceAndExactlyOnce() {
        die();
        removeEntity();
        CompletionStage<Delivery> waiting = ui.deliver(alice, stone(5));
        clock.advanceTicks(1); // Paper has refused the task, but the framework has not reported it yet.
        assertThat(waiting.toCompletableFuture()).isNotDone();
        manager.unload(owner);
        assertUndelivered(waiting, 5);
        clock.advanceTicks(3);
        assertThat(stones()).isZero();
    }

    @Test void aDeliveryInTheTickOfTheRespawnIsGivenAlthoughCanDeliverCouldNotKnow() {
        die();
        removeEntity();
        assertThat(ui.canDeliver(alice, stone(5))).isFalse();
        CompletionStage<Delivery> pending = ui.deliver(alice, stone(5));
        respawn();
        clock.advanceTicks(1);
        assertThat(done(pending).given()).containsExactlyElementsOf(stone(5));
        assertThat(stones()).isEqualTo(5);
    }

    @Test void aCallDuringTheUnloadGivesAtOnceAlsoOnTheDeathScreenAndCanDeliverAgrees() {
        PlayerMock bob = server.addPlayer("Bob");
        List<Boolean> answers = new ArrayList<>();
        List<CompletionStage<Delivery>> atUnload = new ArrayList<>();
        ui.show(bob, Grid.builder(Text.plain("Box"), 1).build()).result().thenRun(() -> {
            answers.add(ui.canDeliver(alice, stone(8)));
            atUnload.add(ui.deliver(alice, stone(8)));
        });
        clock.advanceTicks(1);
        die();
        removeEntity();
        CompletionStage<Delivery> failed = ui.deliver(alice, stone(5));
        clock.advanceTicks(2);
        assertUndelivered(failed, 5);

        manager.unload(owner);

        assertThat(answers).containsExactly(true);
        assertThat(done(atUnload.getFirst()).given()).containsExactlyElementsOf(stone(8));
        clock.advanceTicks(3);
        assertThat(stones()).isEqualTo(8);
    }

    /** Health is zero and the inventory was dropped; the entity is still in the world. */
    private void die() {
        alice.setHealth(0);
        alice.getInventory().clear();
        assertThat(alice.isDead()).isTrue();
    }

    private void removeEntity() {
        server.unregisterEntity(alice);
        clock.remove(alice);
        assertThat(server.getEntity(alice.getUniqueId())).isNull();
        assertThat(alice.isOnline()).isTrue();
    }

    /** Paper calls PlayerRespawnEvent first and puts the same player object back into the world after it. */
    private void respawn() {
        alice.respawn();
        server.registerEntity(alice);
        clock.restore(alice);
        assertThat(alice.isDead()).isFalse();
    }

    private static List<ItemStack> stone(int amount) { return List.of(new ItemStack(Material.STONE, amount)); }

    private static Delivery done(CompletionStage<Delivery> stage) {
        assertThat(stage.toCompletableFuture()).isCompleted();
        return stage.toCompletableFuture().join();
    }

    private static void assertUndelivered(CompletionStage<Delivery> stage, int amount) {
        assertThat(done(stage).undelivered()).containsExactlyElementsOf(stone(amount));
        assertThat(done(stage).given()).isEmpty();
        assertThat(done(stage).dropped()).isEmpty();
    }

    private int stones() {
        return Arrays.stream(alice.getInventory().getStorageContents())
                .filter(item -> item != null && item.getType() == Material.STONE).mapToInt(ItemStack::getAmount).sum();
    }
}
