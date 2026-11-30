package com.ultikits.ultitools.testkit.time;

import java.time.Duration;
import java.util.concurrent.CompletableFuture;

import org.bukkit.Bukkit;
import org.bukkit.plugin.PluginDescriptionFile;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;

import com.ultikits.ultitools.annotations.Scheduled;
import com.ultikits.ultitools.api.UltiToolsAPI;
import com.ultikits.ultitools.testkit.UltiToolsTest;

import fixture.inprocess.FixtureModule;
import fixture.timing.ExternalSchedulePlugin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@UltiToolsTest(FixtureModule.class)
class TestTimeTest {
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
}
