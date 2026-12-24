package com.ultikits.ultitools.ui;

import static org.assertj.core.api.Assertions.assertThat;

import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.chest.ChestListener;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicReference;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockbukkit.mockbukkit.MockBukkit;

class ChestCloseDetailsTest extends ChestTestFixture {
    private static final Grid GRID = Grid.builder(Text.plain("Menu"), 1).build();
    private Plugin plugin;

    @BeforeEach void listen() {
        plugin = MockBukkit.createMockPlugin();
        server.getPluginManager().registerEvents(new ChestListener(runtime), plugin);
    }

    @ParameterizedTest
    @CsvSource({"DEATH,DEATH", "PLUGIN,PLUGIN", "OPEN_NEW,OTHER_SCREEN", "TELEPORT,OTHER", "CANT_USE,OTHER",
            "UNLOADED,OTHER", "UNKNOWN,OTHER", "PLAYER,", "DISCONNECT,"})
    void eachPaperReasonHasItsCauseByTheTimeTheResultArrives(InventoryCloseEvent.Reason reason, CloseCause expected) {
        GridSession session = service.show(player, GRID);
        assertThat(session.wasShown()).isFalse();
        tick();
        assertThat(session.wasShown()).isTrue();
        assertThat(session.closeCause()).isEmpty();
        AtomicReference<String> seen = new AtomicReference<>();
        session.result().thenAccept(result -> seen.set(session.wasShown() + ":" + session.closeCause().orElse(null)));
        player.closeInventory(reason);
        tick();
        tick();
        assertThat(seen).hasValue("true:" + expected);
    }

    @Test void aRefusedFirstOpenWasNeverShown() {
        refuseOpens();
        GridSession session = open(GRID);
        tick();
        assertEnded(session, CloseReason.INTERRUPTED, false, CloseCause.OPEN_REFUSED);
    }

    @Test void aRefusedTitleReopenWasShownBefore() {
        GridSession session = open(GRID);
        refuseOpens();
        session.update(Grid.builder(Text.plain("Renamed"), 1).build());
        tick();
        tick();
        tick();
        assertEnded(session, CloseReason.INTERRUPTED, true, CloseCause.OPEN_REFUSED);
    }

    @Test void codeThatClosesOrReplacesAQueuedOpenLeavesItUnshown() {
        GridSession closed = service.show(player, GRID);
        closed.close();
        tick();
        tick();
        assertEnded(closed, CloseReason.CLOSED_BY_CODE, false, null);
        GridSession replaced = open(GRID);
        open(GRID);
        assertEnded(replaced, CloseReason.REPLACED, true, null);
    }

    @Test void frameworkOutcomesHaveNoCause() {
        GridSession timedOut = service.show(player, GRID, ShowOptions.builder().timeout(Duration.ofMillis(50)).build());
        tick();
        tick();
        tick();
        assertEnded(timedOut, CloseReason.TIMED_OUT, true, null);
        GridSession unloaded = open(GRID);
        runtime.unload(service);
        assertEnded(unloaded, CloseReason.OWNER_UNLOADED, true, null);
        assertEnded(service.show(player, GRID), CloseReason.OWNER_UNLOADED, false, null);
    }

    @Test void anOpenThatReturnsAfterTheResultDoesNotChangeTheAnswer() {
        AtomicReference<Boolean> seen = new AtomicReference<>();
        server.getPluginManager().registerEvents(new Listener() {
            @EventHandler public void unload(InventoryOpenEvent event) { runtime.unload(service); }
        }, plugin);
        GridSession session = service.show(player, GRID);
        session.result().thenAccept(result -> seen.set(session.wasShown()));
        tick();
        assertThat(seen).hasValue(false);
        assertThat(player.getOpenInventory().getTopInventory().getSize()).isEqualTo(9);
        assertEnded(session, CloseReason.OWNER_UNLOADED, false, null);
    }

    @Test void theFirstOutcomeKeepsItsCause() {
        GridSession session = open(GRID);
        InventoryCloseEvent plugin = new InventoryCloseEvent(player.getOpenInventory(), InventoryCloseEvent.Reason.PLUGIN);
        InventoryCloseEvent death = new InventoryCloseEvent(player.getOpenInventory(), InventoryCloseEvent.Reason.DEATH);
        server.getPluginManager().callEvent(plugin);
        server.getPluginManager().callEvent(death);
        tick();
        assertEnded(session, CloseReason.INTERRUPTED, true, CloseCause.PLUGIN);
    }

    private static void assertEnded(GridSession session, CloseReason reason, boolean shown, CloseCause cause) {
        assertThat(session.result().toCompletableFuture()).isCompletedWithValue(new UiResult.Closed<Ack>(reason));
        assertThat(session.wasShown()).isEqualTo(shown);
        assertThat(session.closeCause().orElse(null)).isEqualTo(cause);
    }

    private void refuseOpens() {
        server.getPluginManager().registerEvents(new Listener() {
            @EventHandler public void refuse(InventoryOpenEvent event) { event.setCancelled(true); }
        }, plugin);
    }
}
