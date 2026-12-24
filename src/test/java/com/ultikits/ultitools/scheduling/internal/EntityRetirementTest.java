package com.ultikits.ultitools.scheduling.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.ultikits.ultitools.scheduling.NotRunReason;
import com.ultikits.ultitools.scheduling.PendingTasks;
import com.ultikits.ultitools.scheduling.TaskHandle;
import com.ultikits.ultitools.scheduling.TaskRetiredException;
import com.ultikits.ultitools.scheduling.TaskState;
import com.ultikits.ultitools.scheduling.Ticks;
import com.ultikits.ultitools.scheduling.WhenUnavailable;
import com.ultikits.ultitools.utils.MockBukkitHelper;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.logging.Logger;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

@Timeout(30)
class EntityRetirementTest {
    private ServerMock server;
    private RetiringBackend backend;
    private OwnedScheduler scheduler;

    @BeforeEach
    void setUp() {
        MockBukkitHelper.ensureCleanState();
        server = MockBukkit.mock();
        JavaPlugin plugin = MockBukkit.createMockPlugin();
        backend = new RetiringBackend(PaperBackend.live(plugin));
        scheduler = (OwnedScheduler) new PaperSchedulerEngine(plugin, Logger.getAnonymousLogger(), backend)
                .newOwner("retirement");
    }

    @AfterEach
    void tearDown() {
        try {
            if (scheduler != null) {
                scheduler.retire();
            }
        } finally {
            MockBukkitHelper.safeUnmock();
        }
    }

    @Test
    void entityRemovedInsideRepeatingBody_retiresWithoutAnotherDelivery() {
        Entity entity = server.addSimpleWorld("retirement").spawnEntity(
                server.getWorlds().get(0).getSpawnLocation(), EntityType.ARMOR_STAND);
        retireInsideBody(entity);
        assertThat(entity.isValid()).isFalse();
    }

    @Test
    void playerQuitsInsideRepeatingBody_retiresWithoutAnotherDelivery() {
        Entity player = server.addPlayer("retiring-player");
        retireInsideBody(player);
        assertThat(server.getPlayerExact("retiring-player")).isNull();
    }

    @Test
    void entityRemovedBetweenRuns_completesAtRemovalRatherThanNextDueTick() {
        Entity entity = server.addPlayer("between-runs");
        AtomicInteger runs = new AtomicInteger();
        TaskHandle task = scheduler.entity(entity).runRepeating(Duration.ZERO, Ticks.of(20),
                ignored -> runs.incrementAndGet());
        server.getScheduler().performTicks(1);
        assertThat(runs).hasValue(1);
        assertThat(task.state()).isEqualTo(TaskState.SCHEDULED);
        backend.retire(entity);
        assertRetired(task);
        server.getScheduler().performTicks(40);
        assertThat(runs).hasValue(1);
    }

    @Test
    void repeatingPlayerTaskSkipsUnavailableTicksAndResumesOnTheSameHandle() {
        Entity player = server.addPlayer("respawning-player");
        AtomicInteger runs = new AtomicInteger();
        TaskHandle task = scheduler.entity(player).runRepeating(Duration.ZERO, Ticks.of(20),
                ignored -> runs.incrementAndGet());
        server.getScheduler().performTicks(1);
        assertThat(runs).hasValue(1);

        backend.setTemporarilyRemoved(player, true);
        server.getScheduler().performTicks(40);
        assertThat(runs).hasValue(1);
        assertThat(task.state()).isEqualTo(TaskState.SCHEDULED);
        assertThat(task.completion().toCompletableFuture()).isNotDone();

        backend.setTemporarilyRemoved(player, false);
        server.getScheduler().performTicks(19);
        assertThat(runs).hasValue(1);
        server.getScheduler().performTicks(1);
        assertThat(runs).hasValue(2);
        backend.retire(player);
        assertRetired(task);
        server.getScheduler().performTicks(40);
        assertThat(runs).hasValue(2);
    }

    @Test
    void unloadingOwnerCancelsARepeatWaitingForAnUnavailablePlayer() {
        Entity player = server.addPlayer("unavailable-player");
        backend.setTemporarilyRemoved(player, true);
        AtomicInteger runs = new AtomicInteger();
        TaskHandle task = scheduler.entity(player).runRepeating(Duration.ZERO, Ticks.of(20),
                ignored -> runs.incrementAndGet());
        server.getScheduler().performTicks(1);

        scheduler.retire();
        assertThat(task.state()).isEqualTo(TaskState.CANCELLED);
        backend.setTemporarilyRemoved(player, false);
        server.getScheduler().performTicks(40);
        assertThat(runs).hasValue(0);
    }

    @Test
    void oneShotDueWhileThePlayerIsUnavailable_retiresByDefaultAndWaitsWhenDeferred() {
        Entity player = server.addPlayer("dead-player");
        AtomicInteger retiredRuns = new AtomicInteger();
        AtomicInteger deferredRuns = new AtomicInteger();
        TaskHandle plain = scheduler.entity(player).runLater(Ticks.of(2), retiredRuns::incrementAndGet);
        TaskHandle explicit = scheduler.entity(player)
                .runLater(Ticks.of(2), WhenUnavailable.RETIRE, retiredRuns::incrementAndGet);
        TaskHandle deferred = scheduler.entity(player)
                .runLater(Ticks.of(2), WhenUnavailable.DEFER, deferredRuns::incrementAndGet);
        backend.setTemporarilyRemoved(player, true);
        server.getScheduler().performTicks(40);
        assertThat(plain.state()).isEqualTo(TaskState.RETIRED);
        assertThat(explicit.state()).isEqualTo(TaskState.RETIRED);
        assertThat(deferred.state()).isEqualTo(TaskState.SCHEDULED);
        assertThat(deferred.isRepeating()).isFalse();
        assertThat(deferred.completion().toCompletableFuture()).isNotDone();

        backend.setTemporarilyRemoved(player, false);
        server.getScheduler().performTicks(1);
        assertThat(deferredRuns).hasValue(1);
        assertThat(deferred.state()).isEqualTo(TaskState.COMPLETED);
        server.getScheduler().performTicks(40);
        assertThat(deferredRuns).hasValue(1);
        assertThat(retiredRuns).hasValue(0);
        assertThat(scheduler.live).isEmpty();
    }

    /**
     * Paper calls the body callback, not the retired one, until the death animation ends. MockBukkit removes
     * a player at once, so this drives the callbacks directly.
     */
    @Test
    void deferredTaskWaitsWhilePaperStillDeliversToADyingPlayer() {
        PaperBackend delivering = mock(PaperBackend.class);
        ScheduledTask paperTask = mock(ScheduledTask.class);
        Deque<Consumer<ScheduledTask>> deliveries = new ArrayDeque<>();
        when(delivering.entity(any(), any(), any(), anyLong())).thenAnswer(call -> {
            deliveries.add(call.getArgument(1));
            return paperTask;
        });
        Entity dying = mock(Entity.class);
        when(dying.isDead()).thenReturn(true);
        AtomicInteger runs = new AtomicInteger();
        TaskHandle task = new PaperSchedulerEngine(MockBukkit.createMockPlugin("dying"), Logger.getAnonymousLogger(),
                delivering).newOwner("dying").entity(dying)
                .runLater(Ticks.of(2), WhenUnavailable.DEFER, runs::incrementAndGet);
        for (int tick = 0; tick < 20; tick++) {
            deliveries.remove().accept(paperTask);
        }
        assertThat(runs).hasValue(0);
        assertThat(task.state()).isEqualTo(TaskState.SCHEDULED);

        when(dying.isDead()).thenReturn(false);
        deliveries.remove().accept(paperTask);
        assertThat(runs).hasValue(1);
        assertThat(task.state()).isEqualTo(TaskState.COMPLETED);
        assertThat(deliveries).isEmpty();
    }

    @Test
    void deferredTaskKeepsItsDelayAndEndsWithQuitCancelOrUnload() {
        PlayerMock player = server.addPlayer("quitting-player");
        PlayerMock staying = server.addPlayer("staying-player");
        AtomicInteger runs = new AtomicInteger();
        TaskHandle quits = scheduler.entity(player).runLater(Ticks.of(2), WhenUnavailable.DEFER, runs::incrementAndGet);
        TaskHandle cancelled = scheduler.entity(staying).runLater(Ticks.of(2), WhenUnavailable.DEFER, runs::incrementAndGet);
        TaskHandle unloaded = scheduler.entity(staying).runLater(Ticks.of(2), WhenUnavailable.DEFER, runs::incrementAndGet);
        server.getScheduler().performTicks(1);
        assertThat(runs).hasValue(0);
        backend.setTemporarilyRemoved(player, true);
        backend.setTemporarilyRemoved(staying, true);
        server.getScheduler().performTicks(5);
        assertThat(List.of(quits.state(), cancelled.state(), unloaded.state())).containsOnly(TaskState.SCHEDULED);

        backend.retire(player);
        assertThat(quits.state()).isEqualTo(TaskState.RETIRED);
        assertThat(cancelled.cancel()).isTrue();
        scheduler.retire();
        assertThat(unloaded.state()).isEqualTo(TaskState.CANCELLED);
        assertThat(scheduler.live).isEmpty();
        backend.setTemporarilyRemoved(staying, false);
        server.getScheduler().performTicks(40);
        assertThat(runs).hasValue(0);
    }

    @Test
    void pendingTaskStaysPendingAcrossTheDeathScreen() {
        PlayerMock player = server.addPlayer("joined-dead");
        PendingTasks joins = new PendingTasks(scheduler);
        AtomicInteger runs = new AtomicInteger();
        backend.setTemporarilyRemoved(player, true);
        joins.runLaterIfAbsent(player, Ticks.of(2), WhenUnavailable.DEFER, runs::incrementAndGet);
        server.getScheduler().performTicks(20);
        assertThat(joins.isPending(player)).isTrue();
        joins.runLaterIfAbsent(player, Ticks.of(2), WhenUnavailable.DEFER, runs::incrementAndGet);
        backend.setTemporarilyRemoved(player, false);
        server.getScheduler().performTicks(20);
        assertThat(runs).hasValue(1);
        assertThat(joins.isPending(player)).isFalse();
    }

    @Test
    void runOrElseReportsATaskDueOnTheDeathScreen() {
        Entity player = server.addPlayer("buyer");
        List<NotRunReason> reasons = new ArrayList<>();
        AtomicInteger runs = new AtomicInteger();
        backend.setTemporarilyRemoved(player, true);
        scheduler.entity(player).runOrElse(runs::incrementAndGet, reasons::add);
        server.getScheduler().performTicks(3);
        assertThat(reasons).containsExactly(NotRunReason.ENTITY_UNAVAILABLE);
        assertThat(runs).hasValue(0);
    }

    private void retireInsideBody(Entity entity) {
        AtomicInteger runs = new AtomicInteger();
        AtomicInteger bodyReturns = new AtomicInteger();
        TaskHandle task = scheduler.entity(entity).runRepeating(Duration.ZERO, Ticks.of(20), ignored -> {
            runs.incrementAndGet();
            backend.retire(entity);
            bodyReturns.incrementAndGet();
        });
        server.getScheduler().performTicks(1);
        assertRetired(task);
        assertThat(bodyReturns).hasValue(1);
        server.getScheduler().performTicks(40);
        assertThat(runs).hasValue(1);
    }

    private void assertRetired(TaskHandle task) {
        assertThat(task.state()).isEqualTo(TaskState.RETIRED);
        assertThat(task.completion().toCompletableFuture()).isCompletedExceptionally();
        assertThat(task.completion().toCompletableFuture())
                .hasFailedWithThrowableThat().isInstanceOf(TaskRetiredException.class);
        assertThat(scheduler.live).isEmpty();
    }
}
