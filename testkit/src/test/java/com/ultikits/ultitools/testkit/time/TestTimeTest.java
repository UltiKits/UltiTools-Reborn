package com.ultikits.ultitools.testkit.time;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeoutException;

import org.bukkit.Bukkit;
import org.bukkit.plugin.PluginDescriptionFile;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;

import com.ultikits.ultitools.annotations.Autowired;
import com.ultikits.ultitools.annotations.Scheduled;
import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.api.UltiToolsAPI;
import com.ultikits.ultitools.manager.TaskManager;
import com.ultikits.ultitools.testkit.UltiToolsTest;

import fixture.inprocess.FixtureModule;
import fixture.inprocess.FixtureSettings;
import fixture.inprocess.ScheduledCounter;
import fixture.timing.ExternalSchedulePlugin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@UltiToolsTest(FixtureModule.class)
class TestTimeTest {
    @Autowired private ScheduledCounter counter;

    @Test
    void advancesScheduleOfConnectedPaperPlugin(ServerMock server) {
        var description = new PluginDescriptionFile("ExternalSchedule", "1.0", ExternalSchedulePlugin.class.getName());
        var plugin = MockBukkit.loadWith(ExternalSchedulePlugin.class, description);
        try {
            assertThat(UltiToolsAPI.isConnected(plugin)).isTrue();
            var time = new TestTime(server);
            time.advanceTicks(1);
            assertThat(plugin.runs()).isZero();
            time.advanceTicks(1);
            assertThat(plugin.runs()).isEqualTo(1);
            time.advanceTicks(6);
            assertThat(plugin.runs()).isEqualTo(3);
        } finally {
            server.getPluginManager().disablePlugin(plugin);
        }
    }

    @Test
    void frameworkClockMovesOnlyWithTicksForAModule(ServerMock server) {
        var time = new TestTime(server);
        time.advanceTicks(7);
        Instant before = counter.clock().instant();
        assertThat(Duration.between(before, Instant.now()).abs()).isLessThan(Duration.ofMinutes(5));
        assertThat(counter.clock().instant()).isEqualTo(before);
        // The fixture repeats every four ticks, so one run falls in the last four.
        time.advance(Duration.ofSeconds(1));
        assertThat(Duration.between(before, counter.clock().instant())).isEqualTo(Duration.ofSeconds(1));
        assertThat(Duration.between(counter.lastRepeat(), counter.clock().instant()))
                .isBetween(Duration.ZERO, Duration.ofMillis(150));
        var utc = counter.clock().withZone(ZoneOffset.UTC);
        time.advanceTicks(1);
        assertThat(utc.getZone()).isEqualTo(ZoneOffset.UTC);
        assertThat(utc.instant()).isEqualTo(counter.clock().instant()).isEqualTo(before.plusMillis(1_050));
    }

    @Test
    void frameworkClockMovesWithTicksForAConnectedPaperPlugin(ServerMock server) {
        var description = new PluginDescriptionFile("ExternalClock", "1.0", ExternalSchedulePlugin.class.getName());
        var plugin = MockBukkit.loadWith(ExternalSchedulePlugin.class, description);
        try {
            Instant before = plugin.clock().instant();
            assertThat(before).isEqualTo(counter.clock().instant());
            new TestTime(server).advanceTicks(20);
            assertThat(plugin.clock().instant()).isEqualTo(before.plusSeconds(1));
        } finally {
            server.getPluginManager().disablePlugin(plugin);
        }
    }

    @Test
    void awaitsOnlySignaledAsyncWorkWithoutRunningFutureTicks(ServerMock server) {
        var time = new TestTime(server);
        var owner = MockBukkit.createMockPlugin("AsyncTimeOwner");
        var completion = new CompletableFuture<Boolean>();
        var later = new CompletableFuture<Void>();
        Bukkit.getAsyncScheduler().runDelayed(owner, task -> completion.complete(Bukkit.isPrimaryThread()),
                100, java.util.concurrent.TimeUnit.MILLISECONDS);
        server.getScheduler().runTaskLater(owner, () -> later.complete(null), 3);
        long start = server.getScheduler().getCurrentTick();
        time.advanceTicksAndAwait(2, completion, Duration.ofSeconds(5));
        assertThat(completion.join()).isFalse();
        assertThat(server.getScheduler().getCurrentTick()).isEqualTo(start + 2);
        assertThat(later).isNotDone();
        time.advanceTicks(1);
        assertThat(later).isCompleted();
    }

    @Test
    void timeoutReportsTheOriginalAsyncScheduledBodyFailure(ServerMock server) throws Exception {
        var schedule = FailingSchedule.class.getDeclaredMethod("fail").getAnnotation(Scheduled.class);
        assertScheduledFailureOnTimeout(server, time ->
                time.advanceTicksAndAwait(41, schedule, new CompletableFuture<>(), Duration.ofSeconds(1)));
    }

    @Test
    void rawWaitAlsoCapturesTheFrameworkScheduledFailureLog(ServerMock server) {
        assertScheduledFailureOnTimeout(server, time ->
                time.advanceTicksAndAwait(41, new CompletableFuture<>(), Duration.ofSeconds(1)));
    }

    private static void assertScheduledFailureOnTimeout(ServerMock server, java.util.function.Consumer<TestTime> wait) {
        var framework = UltiTools.getInstance();
        var module = framework.getPluginManager().getPluginList().getFirst();
        var tasks = new TaskManager(framework);
        var fixture = new FailingSchedule();
        var handlers = server.getLogger().getHandlers();
        var time = new TestTime(server);
        tasks.registerScheduledMethods(module, fixture);
        try {
            long start = server.getScheduler().getCurrentTick();
            assertThatThrownBy(() -> wait.accept(time))
                    .isInstanceOf(AssertionError.class)
                    .hasMessageContaining("fixture async schedule failed")
                    .hasCause(fixture.failure)
                    .satisfies(failure -> assertThat(failure.getSuppressed()).singleElement()
                            .isInstanceOf(TimeoutException.class));
            assertThat(server.getScheduler().getCurrentTick()).isEqualTo(start + 41);
            assertThatThrownBy(() -> time.advanceTicksAndAwait(0, new CompletableFuture<>(), Duration.ofMillis(25)))
                    .isInstanceOf(AssertionError.class)
                    .hasMessageNotContaining("fixture async schedule failed")
                    .hasCauseInstanceOf(TimeoutException.class);
            assertThat(server.getLogger().getHandlers()).containsExactly(handlers);
        } finally {
            tasks.cancelAll(module);
        }
    }

    static final class FailingSchedule {
        private final IllegalStateException failure = new IllegalStateException("fixture async schedule failed");

        @Scheduled(async = true, config = FixtureSettings.class, delayKey = "features.attempts")
        void fail() {
            throw failure;
        }
    }

    @Test
    void rejectsWallClockScheduleBeforeChangingTicks(ServerMock server) throws NoSuchMethodException {
        var time = new TestTime(server);
        Scheduled schedule = getClass().getDeclaredMethod("wallClockOnly").getAnnotation(Scheduled.class);
        long start = server.getScheduler().getCurrentTick();
        assertThatThrownBy(() -> time.advanceTicksFor(20, schedule))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("ULTI-TEST-INPROC-013")
                .hasMessageContaining("wall-clock");
        assertThat(server.getScheduler().getCurrentTick()).isEqualTo(start);
    }

    @Test
    void scheduleAwareAwaitRejectsWallClockScheduleBeforeChangingTicks(ServerMock server) throws NoSuchMethodException {
        var time = new TestTime(server);
        Scheduled schedule = getClass().getDeclaredMethod("wallClockOnly").getAnnotation(Scheduled.class);
        var completion = CompletableFuture.completedFuture(null);
        long start = server.getScheduler().getCurrentTick();
        assertThatThrownBy(() -> time.advanceTicksAndAwait(20, schedule, completion, Duration.ofSeconds(5)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("[ULTI-TEST-INPROC-013] What happened:")
                .hasMessageContaining("wall-clock")
                .hasMessageContaining("How to fix:")
                .hasMessageContaining("Where to read: META-INF/ultitools-docs/errors/ULTI-TEST-INPROC-013.md");
        assertThat(server.getScheduler().getCurrentTick()).isEqualTo(start);
    }

    @Test
    void rejectsAnAlreadyCompletedSignalBeforeChangingTicks(ServerMock server) {
        var time = new TestTime(server);
        var completion = CompletableFuture.completedFuture(null);
        long start = server.getScheduler().getCurrentTick();
        assertThatThrownBy(() -> time.advanceTicksAndAwait(2, completion, Duration.ofSeconds(5)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("already complete")
                .hasMessageContaining("fresh signal");
        assertThat(server.getScheduler().getCurrentTick()).isEqualTo(start);
    }

    @Scheduled(delay = 20, period = 20, async = true)
    void wallClockOnly() {
        // Supplies the annotation to the test; the method is never registered or invoked.
    }

    @Test
    void advancesUntilBackgroundWorkHasReturnedToTheServerThread(ServerMock server) {
        var owner = MockBukkit.createMockPlugin("RoundTripOwner");
        var scheduler = server.getScheduler();
        var done = new CompletableFuture<String>();
        var released = new CountDownLatch(1);
        scheduler.runTaskAsynchronously(owner, () -> {
            awaitUninterruptibly(released);
            scheduler.runTaskLater(owner, () -> done.complete(Bukkit.isPrimaryThread() ? "saved" : "wrong thread"), 2);
        });
        // The background half finishes only after ticks have already passed, so advancing once cannot be enough.
        scheduler.runTaskLater(owner, released::countDown, 3);

        assertThat(new TestTime(server).advanceUntil(done, Duration.ofSeconds(10))).isEqualTo("saved");
        long stopped = scheduler.getCurrentTick();
        assertThat(new TestTime(server).advanceUntil(done, Duration.ofSeconds(10))).isEqualTo("saved");
        assertThat(scheduler.getCurrentTick()).as("a completed stage needs no tick").isEqualTo(stopped);
    }

    private static void awaitUninterruptibly(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    @Test
    void advanceUntilReportsFailureCancellationAndTimeout(ServerMock server) {
        var time = new TestTime(server);
        var timeout = Duration.ofMillis(30);
        var failure = new IllegalStateException("fixture work failed");
        assertThatThrownBy(() -> time.advanceUntil(CompletableFuture.failedFuture(failure), timeout))
                .isInstanceOf(AssertionError.class).hasCause(failure);
        var cancelled = new CompletableFuture<Void>();
        cancelled.cancel(false);
        assertThatThrownBy(() -> time.advanceUntil(cancelled, timeout))
                .isInstanceOf(AssertionError.class).hasMessageContaining("cancelled");
        long start = server.getScheduler().getCurrentTick();
        assertThatThrownBy(() -> time.advanceUntil(new CompletableFuture<>(), timeout))
                .isInstanceOf(AssertionError.class).hasMessageContaining("did not complete within PT0.03S")
                .hasCauseInstanceOf(TimeoutException.class);
        assertThat(server.getScheduler().getCurrentTick()).isGreaterThan(start);
        assertThatThrownBy(() -> time.advanceUntil(new CompletableFuture<>(), Duration.ZERO))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void advanceUntilTimeoutReportsTheAsyncScheduledFailure(ServerMock server) {
        var framework = UltiTools.getInstance();
        var module = framework.getPluginManager().getPluginList().getFirst();
        var tasks = new TaskManager(framework);
        var fixture = new FailingSchedule();
        tasks.registerScheduledMethods(module, fixture);
        try {
            // The configured delay passes on this helper's own ticks.
            assertThatThrownBy(() -> new TestTime(server).advanceUntil(new CompletableFuture<>(), Duration.ofSeconds(2)))
                    .isInstanceOf(AssertionError.class)
                    .hasMessageContaining("fixture async schedule failed")
                    .hasCause(fixture.failure);
        } finally {
            tasks.cancelAll(module);
        }
    }
}
