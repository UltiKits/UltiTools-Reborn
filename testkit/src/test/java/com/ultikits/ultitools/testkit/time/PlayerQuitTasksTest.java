package com.ultikits.ultitools.testkit.time;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginDescriptionFile;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import com.ultikits.ultitools.annotations.Autowired;
import com.ultikits.ultitools.scheduling.NotRunReason;
import com.ultikits.ultitools.scheduling.PendingTasks;
import com.ultikits.ultitools.scheduling.Scheduler;
import com.ultikits.ultitools.scheduling.TaskHandle;
import com.ultikits.ultitools.scheduling.TaskRetiredException;
import com.ultikits.ultitools.scheduling.TaskState;
import com.ultikits.ultitools.scheduling.Ticks;
import com.ultikits.ultitools.scheduling.WhenUnavailable;
import com.ultikits.ultitools.testkit.UltiToolsTest;

import fixture.inprocess.FixtureModule;
import fixture.pending.PendingExternalPlugin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** On Paper a player who leaves takes the waiting entity tasks along; so does one of the in-process server. */
@UltiToolsTest(FixtureModule.class)
class PlayerQuitTasksTest {
    @Autowired private Scheduler scheduler;

    enum Leave {
        DISCONNECT(PlayerMock::disconnect),
        KICK(PlayerMock::kick),
        BAN(player -> player.ban("test", (Instant) null, "test"));

        private final Consumer<PlayerMock> action;

        Leave(Consumer<PlayerMock> action) {
            this.action = action;
        }
    }

    @Test
    void everyWaitingTaskEndsWhenThePlayerLeaves(ServerMock server) {
        for (var leave : Leave.values()) {
            assertEveryTaskRetires(server, server.addPlayer(), leave);
        }
    }

    @Test
    void everyWaitingTaskEndsWhenADeadPlayerLeaves(ServerMock server) {
        for (var leave : Leave.values()) {
            var player = server.addPlayer("Fallen" + leave.ordinal());
            player.setHealth(0);
            assertEveryTaskRetires(server, player, leave);
        }
    }

    @Test
    void externalPluginGetsItsRefundAndNoLateGreeting(ServerMock server) {
        var description = new PluginDescriptionFile("PendingExternal", "1.0", PendingExternalPlugin.class.getName());
        var plugin = MockBukkit.loadWith(PendingExternalPlugin.class, description);
        var shop = plugin.shop();
        try {
            for (var leave : Leave.values()) {
                shop.refunds.clear();
                var player = server.addPlayer();
                shop.greetSoon(player);
                shop.deliver(player);
                leave.action.accept(player);
                assertThat(shop.isGreetingPending(player)).as("pending after %s", leave).isFalse();
                assertThat(shop.refunds).as("refunds after %s", leave).containsExactly(NotRunReason.ENTITY_UNAVAILABLE);
            }
            new TestTime(server).advanceTicks(30);
            assertThat(shop.greeted).isEmpty();
            assertThat(shop.delivered).isEmpty();
        } finally {
            server.getPluginManager().disablePlugin(plugin);
        }
    }

    @Test
    void tasksSubmittedAfterTheReturnRunAndEarlierOnesDoNot(ServerMock server) {
        var time = new TestTime(server);
        var ran = new ArrayList<String>();
        var player = server.addPlayer();
        scheduler.entity(player).runLater(Ticks.of(5), () -> ran.add("before the quit"));
        assertThat(player.disconnect()).isTrue();
        assertThat(player.reconnect()).isTrue();
        scheduler.entity(player).runLater(Ticks.of(5), () -> ran.add("after the return"));
        player.kick();
        // MockBukkit's reconnect() only follows disconnect().
        server.addPlayer(player);
        var last = scheduler.entity(player).runLater(Ticks.of(5), () -> ran.add("after the second return"));
        time.advanceTicks(10);
        assertThat(ran).containsExactly("after the second return");
        assertThat(last.state()).isEqualTo(TaskState.COMPLETED);
        player.disconnect();
    }

    @Test
    void quitListenersStillSubmitAndTheirTasksRetireAfterTheEvent(ServerMock server) {
        var handles = new ArrayList<TaskHandle>();
        var states = new ArrayList<TaskState>();
        var player = server.addPlayer();
        var listener = new Listener() {
            @EventHandler
            public void onQuit(PlayerQuitEvent event) {
                var handle = scheduler.entity(event.getPlayer()).run(() -> { });
                states.add(handle.state());
                handles.add(handle);
            }
        };
        withListener(server, listener, player::disconnect);
        assertThat(states).containsExactly(TaskState.SCHEDULED);
        assertThat(handles).extracting(TaskHandle::state).containsExactly(TaskState.RETIRED);
    }

    @Test
    void aRefusedJoinLeavesNoTaskWaiting(ServerMock server) {
        var handles = new ArrayList<TaskHandle>();
        var listener = new Listener() {
            @EventHandler
            public void onJoin(PlayerJoinEvent event) {
                handles.add(scheduler.entity(event.getPlayer()).run(() -> { }));
            }
        };
        server.setWhitelist(true);
        try {
            withListener(server, listener, server::addPlayer);
        } finally {
            server.setWhitelist(false);
        }
        assertThat(handles).extracting(TaskHandle::state).containsExactly(TaskState.RETIRED);
    }

    @Test
    void replacingAllPlayersEndsTheTasksOfThoseRemoved(ServerMock server) {
        var removed = scheduler.entity(server.addPlayer()).runLater(Ticks.of(5), () -> { });
        server.setPlayers(1);
        assertThat(removed.state()).isEqualTo(TaskState.RETIRED);
        var kept = scheduler.entity(server.getPlayer(0)).run(() -> { });
        new TestTime(server).advanceTicks(2);
        assertThat(kept.state()).isEqualTo(TaskState.COMPLETED);
        server.setPlayers(0);
    }

    @Test
    void aTaskThatKicksItsOwnPlayerEndsAsOnPaper(ServerMock server) {
        var time = new TestTime(server);
        var player = server.addPlayer();
        var runs = new ArrayList<String>();
        var once = scheduler.entity(player).run(player::kick);
        var repeating = scheduler.entity(player).runRepeating(Ticks.of(1), Ticks.of(1), handle -> runs.add("repeat"));
        time.advanceTicks(5);
        assertThat(once.state()).isEqualTo(TaskState.COMPLETED);
        assertThat(repeating.state()).isEqualTo(TaskState.RETIRED);
        assertThat(runs).isEmpty();
    }

    /** Code that uses Paper's own entity scheduler, without the framework's. */
    @Test
    void paperSchedulerOfThePlayerRetiresToo(ServerMock server) {
        var time = new TestTime(server);
        Plugin plugin = server.getPluginManager().getPlugin("UltiTools");
        var player = server.addPlayer();
        var paper = player.getScheduler();
        var events = new ArrayList<String>();
        paper.run(plugin, task -> events.add("run"), () -> events.add("run retired"));
        paper.runDelayed(plugin, task -> events.add("delayed"), () -> events.add("delayed retired"), 3);
        paper.runAtFixedRate(plugin, task -> events.add("rate"), () -> events.add("rate retired"), 1, 1);
        assertThat(paper.execute(plugin, () -> events.add("execute"), () -> events.add("execute retired"), 3)).isTrue();
        paper.runDelayed(plugin, task -> events.add("no callback"), null, 3);
        time.advanceTicks(1);
        assertThat(events).containsExactlyInAnyOrder("run", "rate");

        events.clear();
        paper.run(plugin, task -> { }, () -> {
            throw new IllegalStateException("a failing callback does not keep the others waiting");
        });
        paper.run(plugin, task -> { }, () -> events.add("last retired"));
        player.disconnect();
        var retired = List.of("delayed retired", "rate retired", "execute retired", "last retired");
        assertThat(events).containsExactlyInAnyOrderElementsOf(retired);

        assertThat(paper.run(plugin, task -> events.add("late"), () -> events.add("late retired"))).isNull();
        assertThat(paper.runDelayed(plugin, task -> events.add("late"), null, 1)).isNull();
        assertThat(paper.runAtFixedRate(plugin, task -> events.add("late"), null, 1, 1)).isNull();
        assertThat(paper.execute(plugin, () -> events.add("late"), () -> events.add("late retired"), 1)).isFalse();
        time.advanceTicks(5);
        assertThat(events).containsExactlyInAnyOrderElementsOf(retired);
    }

    @Test
    void aDisabledPluginHearsNothingOfALaterQuit(ServerMock server) {
        var plugin = MockBukkit.createMockPlugin("DisabledBeforeQuit");
        var events = new ArrayList<String>();
        var player = server.addPlayer();
        player.getScheduler().run(plugin, task -> events.add("run"), () -> events.add("retired"));
        server.getPluginManager().disablePlugin(plugin);
        player.disconnect();
        assertThat(events).isEmpty();
    }

    @Test
    void aFailedAssertionInACallbackSurfacesAfterEveryTaskEnded(ServerMock server) {
        Plugin plugin = server.getPluginManager().getPlugin("UltiTools");
        var first = server.addPlayer();
        var second = server.addPlayer();
        var failure = new AssertionError("from the callback");
        var tasks = new ArrayList<TaskHandle>();
        for (var player : List.of(first, second)) {
            player.getScheduler().run(plugin, task -> { }, () -> {
                throw failure;
            });
            tasks.add(scheduler.entity(player).run(() -> { }));
        }
        assertThatThrownBy(() -> server.setPlayers(0)).isSameAs(failure);
        assertThat(tasks).extracting(TaskHandle::state).containsOnly(TaskState.RETIRED);
    }

    @Test
    void aMissingTaskIsRefusedAtOnce(ServerMock server) {
        Plugin plugin = server.getPluginManager().getPlugin("UltiTools");
        var player = server.addPlayer();
        var paper = player.getScheduler();
        assertThatNullPointerException().isThrownBy(() -> paper.run(plugin, null, null));
        assertThatNullPointerException().isThrownBy(() -> paper.runDelayed(plugin, null, null, 1));
        assertThatNullPointerException().isThrownBy(() -> paper.runAtFixedRate(plugin, null, null, 1, 1));
        assertThatNullPointerException().isThrownBy(() -> paper.execute(plugin, null, null, 1));
        player.disconnect();
    }

    /** The replaced {@code addPlayer} methods hand out what MockBukkit's do. */
    @Test
    void addedPlayersKeepTheirNamesAndIdentity(ServerMock server) {
        var first = server.addPlayer();
        var offline = server.getOfflinePlayer(UUID.randomUUID());
        var second = server.addPlayer();
        assertThat(first.getName()).matches("Player\\d+");
        assertThat(List.of(first.getName(), offline.getName(), second.getName())).doesNotHaveDuplicates();
        assertThat(server.getPlayer(first.getUniqueId())).isSameAs(first);
        var named = server.addPlayer("Steve");
        assertThat(server.getPlayerExact("Steve")).isSameAs(named);
        server.setPlayers(0);
    }

    private void assertEveryTaskRetires(ServerMock server, PlayerMock player, Leave leave) {
        var time = new TestTime(server);
        var ran = new ArrayList<String>();
        var refused = new ArrayList<NotRunReason>();
        var pending = new PendingTasks(scheduler);
        var tasks = scheduler.entity(player);
        var waiting = List.of(
                tasks.run(() -> ran.add("one-shot")),
                tasks.runLater(Ticks.of(10), () -> ran.add("delayed")),
                tasks.runRepeating(Ticks.of(10), Ticks.of(5), handle -> ran.add("repeating")),
                tasks.runLater(Ticks.of(10), WhenUnavailable.DEFER, () -> ran.add("deferred")),
                pending.runLaterIfAbsent(player, Ticks.of(10), WhenUnavailable.DEFER, () -> ran.add("pending")),
                tasks.runOrElse(() -> ran.add("with refund"), refused::add));
        assertThat(waiting).extracting(TaskHandle::state).containsOnly(TaskState.SCHEDULED);

        leave.action.accept(player);

        assertThat(waiting).as("after %s", leave).extracting(TaskHandle::state).containsOnly(TaskState.RETIRED);
        assertThat(waiting).allSatisfy(task -> assertThatThrownBy(() -> task.completion().toCompletableFuture().join())
                .hasCauseInstanceOf(TaskRetiredException.class));
        assertThat(pending.isPending(player)).isFalse();
        assertThat(refused).containsExactly(NotRunReason.ENTITY_UNAVAILABLE);

        // As on Paper, the player object of a finished session accepts nothing more.
        assertThat(tasks.run(() -> ran.add("late")).state()).isEqualTo(TaskState.RETIRED);
        time.advanceTicks(30);
        assertThat(ran).isEmpty();
    }

    private static void withListener(ServerMock server, Listener listener, Runnable action) {
        server.getPluginManager().registerEvents(listener, server.getPluginManager().getPlugin("UltiTools"));
        try {
            action.run();
        } finally {
            HandlerList.unregisterAll(listener);
        }
    }
}
