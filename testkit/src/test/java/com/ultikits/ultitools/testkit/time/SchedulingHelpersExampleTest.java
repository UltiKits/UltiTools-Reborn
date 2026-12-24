package com.ultikits.ultitools.testkit.time;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.bukkit.plugin.PluginDescriptionFile;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;

import com.ultikits.ultitools.annotations.Autowired;
import com.ultikits.ultitools.scheduling.Scheduler;
import com.ultikits.ultitools.testkit.UltiToolsTest;

import fixture.helpers.Cleaner;
import fixture.helpers.HelpersExternalPlugin;
import fixture.inprocess.FixtureModule;

import static org.assertj.core.api.Assertions.assertThat;

/** The same author code runs on a module's scheduler and on a connected external plugin's scheduler. */
@Timeout(60)
@UltiToolsTest(FixtureModule.class)
class SchedulingHelpersExampleTest {
    @Autowired private Scheduler scheduler;

    @Test
    void moduleCountsDownCleansInBatchesAndRetriesItsSave(ServerMock server) throws InterruptedException {
        assertThat(scheduler.owner()).isEqualTo("InProcessFixture");
        assertCleansAndSaves(server, new Cleaner(scheduler));
    }

    @Test
    void externalPluginGetsTheSameBehaviourUntilItDisconnects(ServerMock server) throws InterruptedException {
        var description = new PluginDescriptionFile("HelpersExternal", "1.0", HelpersExternalPlugin.class.getName());
        var plugin = MockBukkit.loadWith(HelpersExternalPlugin.class, description);
        var cleaner = plugin.cleaner();
        try {
            assertCleansAndSaves(server, cleaner);
            cleaner.events.clear();
            cleaner.clean();
            new TestTime(server).advanceTicks(1);
            server.getPluginManager().disablePlugin(plugin);
            new TestTime(server).advanceTicks(400);
            assertThat(cleaner.events).containsExactly("removed 1", "removed 2");
            assertThat(cleaner.removal.isRunning()).isFalse();
            assertThat(cleaner.countdown.isRunning()).isFalse();
        } finally {
            server.getPluginManager().disablePlugin(plugin);
        }
    }

    private static void assertCleansAndSaves(ServerMock server, Cleaner cleaner) throws InterruptedException {
        var time = new TestTime(server);
        time.advanceTicks(5 * 20);
        assertThat(cleaner.events).containsExactly("cleaning in 10");
        time.advanceTicks(10 * 20 + 1);
        assertThat(cleaner.events).containsExactly("cleaning in 10", "removed 1", "removed 2");
        time.advanceTicks(2);
        assertThat(cleaner.events).containsExactly("cleaning in 10",
                "removed 1", "removed 2", "removed 3", "removed 4", "removed 5", "removed all 5");

        var attempts = new AtomicInteger();
        var saved = new CountDownLatch(1);
        var save = cleaner.save(() -> {
            if (attempts.incrementAndGet() < 4) {
                throw new IllegalStateException("storage unavailable");
            }
            saved.countDown();
        });
        // Attempts run on real pool threads, so keep the clock going until the last one has run.
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
        do {
            time.advanceTicks(1);
        } while (!saved.await(5, TimeUnit.MILLISECONDS) && System.nanoTime() < deadline);
        assertThat(attempts).hasValue(4);
        assertThat(save.completion().toCompletableFuture()).succeedsWithin(Duration.ofSeconds(10));
    }
}
