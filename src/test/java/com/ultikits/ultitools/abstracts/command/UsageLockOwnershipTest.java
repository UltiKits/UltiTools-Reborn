package com.ultikits.ultitools.abstracts.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.annotations.command.CmdCD;
import com.ultikits.ultitools.annotations.command.CmdMapping;
import com.ultikits.ultitools.annotations.command.RunAsync;
import com.ultikits.ultitools.annotations.command.UsageLimit;
import com.ultikits.ultitools.command.engine.CommandTestSupport;
import com.ultikits.ultitools.manager.PlayerCacheManager;
import com.ultikits.ultitools.manager.PluginManager;
import com.ultikits.ultitools.scheduling.TaskHandle;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.MockedStatic;

/** A command body releases only the usage lock that its own dispatch acquired (#1795). */
@Timeout(30)
@ExtendWith(CommandTestExtension.class)
class UsageLockOwnershipTest {
    private final UUID id = UUID.randomUUID();
    private final PlayerCacheManager caches = new PlayerCacheManager();
    private final ExecutorService workers = Executors.newCachedThreadPool();
    private final List<Future<?>> submitted = new ArrayList<>();
    private final Fixture executor = new Fixture();
    private MockedStatic<UltiTools> plugin;

    @BeforeEach
    void setUp() {
        var framework = mock(UltiTools.class);
        var manager = mock(PluginManager.class);
        lenient().when(framework.getPluginManager()).thenReturn(manager);
        lenient().when(manager.getPlayerCacheManager()).thenReturn(caches);
        plugin = mockStatic(UltiTools.class);
        plugin.when(UltiTools::getInstance).thenReturn(framework);
        when(CommandRuntime.scheduler().async().run(any(Runnable.class))).thenAnswer(call -> {
            submitted.add(workers.submit(call.getArgument(0, Runnable.class)));
            return mock(TaskHandle.class);
        });
    }

    @AfterEach
    void tearDown() {
        executor.bodies.forEach(body -> body.release.countDown());
        workers.shutdownNow();
        plugin.close();
    }

    @ParameterizedTest
    @ValueSource(strings = {"sender", "all"})
    void bodyFromBeforeTheReconnectKeepsTheNewSessionLocked(String mapping) throws Exception {
        dispatch(session(id), mapping);
        assertThat(executor.bodies).hasSize(1);
        caches.onPlayerQuit(id);

        Player reconnected = session(id);
        dispatch(reconnected, mapping);
        assertThat(executor.bodies).as("quitting frees the lock for the new session").hasSize(2);

        finish(0);
        dispatch(reconnected, mapping);
        assertThat(executor.bodies).as("the old body must not free the new session's lock").hasSize(2);

        finish(1);
        dispatch(reconnected, mapping);
        assertThat(executor.bodies).as("the holder's own completion frees it").hasSize(3);
    }

    @Test
    void bodyFromBeforeTheQuitKeepsAnotherPlayersServerWideLock() throws Exception {
        dispatch(session(id), "all");
        caches.onPlayerQuit(id);
        dispatch(session(UUID.randomUUID()), "all");

        finish(0);
        dispatch(session(id), "all");

        assertThat(executor.bodies).hasSize(2);
    }

    @ParameterizedTest
    @CsvSource({"sender, false", "all, false", "sender, true", "all, true"})
    void sameSessionLockClearedAndTakenAgainBelongsToTheSecondCall(String mapping, boolean everyLock)
            throws Exception {
        Player player = session(id);
        dispatch(player, mapping);
        if (everyLock) {
            // What an unload does when its wait for running bodies expires.
            executor.getLockValidator().clearAllLocks();
        } else {
            executor.getLockValidator().clearPlayerLocks(id);
        }
        dispatch(player, mapping);
        assertThat(executor.bodies).hasSize(2);

        finish(0);
        dispatch(player, mapping);

        assertThat(executor.bodies).hasSize(2);
    }

    @ParameterizedTest
    @ValueSource(strings = {"sender", "all"})
    void refusedCallLeavesTheHoldersLock(String mapping) {
        Player player = session(id);
        dispatch(player, mapping);
        dispatch(player, mapping);
        dispatch(player, mapping);

        assertThat(executor.bodies).hasSize(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"cooled-sender", "cooled-all"})
    void cooldownRefusalReleasesItsOwnLock(String mapping) throws Exception {
        Player player = session(id);
        dispatch(player, mapping);
        finish(0);
        dispatch(player, mapping);
        assertThat(executor.bodies).as("refused by the cooldown, after the lock was taken").hasSize(1);

        executor.getCooldownValidator().clearCooldowns(id);
        dispatch(player, mapping);

        assertThat(executor.bodies).hasSize(2);
    }

    private void finish(int index) throws Exception {
        executor.bodies.get(index).release.countDown();
        submitted.get(index).get(10, TimeUnit.SECONDS);
    }

    private void dispatch(Player player, String mapping) {
        int before = submitted.size();
        CommandTestSupport.dispatch(executor, player, mock(org.bukkit.command.Command.class),
                "fixture", new String[]{mapping});
        if (submitted.size() > before) {
            executor.awaitBody(submitted.size());
        }
    }

    /** Paper creates a new Player object for every session of one account. */
    private static Player session(UUID id) {
        Player player = mock(Player.class);
        lenient().when(player.getUniqueId()).thenReturn(id);
        lenient().when(player.isOnline()).thenReturn(true);
        return player;
    }

    private record Body(CountDownLatch release) { }

    static class Fixture extends BaseCommandExecutor {
        final List<Body> bodies = new java.util.concurrent.CopyOnWriteArrayList<>();

        @RunAsync
        @UsageLimit(UsageLimit.LimitType.SENDER)
        @CmdMapping(format = "sender")
        public void sender() { hold(); }

        @RunAsync
        @UsageLimit(UsageLimit.LimitType.ALL)
        @CmdMapping(format = "all")
        public void all() { hold(); }

        @RunAsync
        @CmdCD(60)
        @UsageLimit(UsageLimit.LimitType.SENDER)
        @CmdMapping(format = "cooled-sender")
        public void cooledSender() { hold(); }

        @RunAsync
        @CmdCD(60)
        @UsageLimit(UsageLimit.LimitType.ALL)
        @CmdMapping(format = "cooled-all")
        public void cooledAll() { hold(); }

        private void hold() {
            Body body = new Body(new CountDownLatch(1));
            bodies.add(body);
            try {
                body.release.await();
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        }

        void awaitBody(int count) {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (bodies.size() < count && System.nanoTime() < deadline) {
                Thread.onSpinWait();
            }
            assertThat(bodies).hasSizeGreaterThanOrEqualTo(count);
        }

        @Override
        protected void handleHelp(CommandSender sender) { /* Not exercised. */ }
    }
}
