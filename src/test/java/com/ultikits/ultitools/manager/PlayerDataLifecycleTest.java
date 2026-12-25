package com.ultikits.ultitools.manager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import com.ultikits.testfixtures.playerdata.PlayerDataModule;
import com.ultikits.testfixtures.playerdata.PlayerDataPlugin;
import com.ultikits.testfixtures.playerdata.TradeSettings;
import com.ultikits.testfixtures.playerdata.TradeSettingsService;
import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.api.UltiToolsAPI;
import com.ultikits.ultitools.context.SimpleContainer;
import com.ultikits.ultitools.entities.ModifyResult;
import com.ultikits.ultitools.interfaces.DataOperator;
import com.ultikits.ultitools.interfaces.DataStore;
import com.ultikits.ultitools.interfaces.impl.data.json.JsonStore;
import com.ultikits.ultitools.interfaces.impl.data.sqlite.SQLiteDataStore;
import com.ultikits.ultitools.scheduling.NotRunReason;
import com.ultikits.ultitools.scheduling.Scheduler;
import com.ultikits.ultitools.scheduling.TaskContext;
import com.ultikits.ultitools.scheduling.internal.PaperBackend;
import com.ultikits.ultitools.scheduling.internal.PaperSchedulerEngine;
import com.ultikits.ultitools.utils.EconomyUtils;
import com.ultikits.ultitools.utils.FailedDelivery;
import com.ultikits.ultitools.utils.MockBukkitHelper;
import com.ultikits.ultitools.utils.PurchaseResult;
import com.ultikits.ultitools.utils.ReflectionUtil;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;
import java.util.logging.Logger;
import net.milkbowl.vault.economy.Economy;
import net.milkbowl.vault.economy.EconomyResponse;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.IllegalPluginAccessException;
import org.bukkit.plugin.ServicePriority;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockito.MockedStatic;

/**
 * Real hosts, real SQLite and real join and quit events around fixtures that use only the public API
 * (#1851).
 */
@Timeout(60)
class PlayerDataLifecycleTest {
    @TempDir Path folder;
    private ServerMock server;
    private PluginManager plugins;
    private DataStore store;
    private boolean refusingTasks;
    private MockedStatic<UltiTools> singleton;
    private ExecutorService async;

    @BeforeEach
    void setUp() {
        MockBukkitHelper.ensureCleanState();
        async = Executors.newCachedThreadPool();
        server = MockBukkit.mock();
        EconomyUtils.reset();
        store = new SQLiteDataStore();
        var dependencies = mock(DependenceManagers.class);
        when(dependencies.getContext()).thenReturn(new SimpleContainer());
        var framework = mock(UltiTools.class);
        when(framework.getDependenceManagers()).thenReturn(dependencies);
        when(framework.getDataFolder()).thenReturn(folder.toFile());
        when(framework.getLogger()).thenReturn(Logger.getAnonymousLogger());
        when(framework.getDataStore()).thenReturn(store);
        when(framework.getConfigManager()).thenReturn(mock(ConfigManager.class));
        when(framework.getCommandManager()).thenReturn(mock(CommandManager.class));
        when(framework.getListenerManager()).thenReturn(mock(ListenerManager.class));
        when(framework.getConfig()).thenReturn(new YamlConfiguration());
        singleton = mockStatic(UltiTools.class, CALLS_REAL_METHODS);
        singleton.when(UltiTools::getInstance).thenReturn(framework);
        singleton.when(UltiTools::getPluginVersion).thenReturn(Integer.MAX_VALUE);
        plugins = new PluginManager();
        when(framework.getPluginManager()).thenReturn(plugins);
        var bukkitPlugin = MockBukkit.createMockPlugin("UltiTools");
        // As Paper does, and unlike MockBukkit, start async tasks at once instead of on a tick.
        var backend = mock(PaperBackend.class, delegatesTo(PaperBackend.live(bukkitPlugin)));
        doAnswer(call -> {
            if (refusingTasks) {
                throw new IllegalPluginAccessException("disabled");
            }
            Consumer<ScheduledTask> task = call.getArgument(0);
            var handle = mock(ScheduledTask.class);
            async.execute(() -> task.accept(handle));
            return handle;
        }).when(backend).async(any(), eq(0L));
        ReflectionUtil.setFieldValue(plugins, "taskManager",
                new TaskManager(new PaperSchedulerEngine(bukkitPlugin, bukkitPlugin.getLogger(), backend)));
        plugins.moduleLifecycle().registerPlayerQuitListener(plugins);
    }

    @AfterEach
    void tearDown() {
        try {
            plugins.close();
            store.destroyAllOperators();
            async.shutdownNow();
        } finally {
            EconomyUtils.reset();
            singleton.close();
            MockBukkitHelper.safeUnmock();
        }
    }

    /** One of the two kinds of consumer, seen through what it may use itself. */
    private record Host(TradeSettingsService service, Scheduler scheduler, DataOperator<TradeSettings> rows,
                        Runnable unload) { }

    private Host attach(boolean module) {
        if (module) {
            return attachModule("1.0.0");
        }
        var plugin = MockBukkit.loadSimple(PlayerDataPlugin.class);
        UltiToolsAPI.connect(plugin);
        var beans = UltiToolsAPI.getBeanRegistry(plugin);
        return new Host(beans.getBean(TradeSettingsService.class), beans.getBean(Scheduler.class),
                UltiToolsAPI.getDataOperator(plugin, TradeSettings.class), () -> UltiToolsAPI.disconnect(plugin));
    }

    private Host attachModule(String version) {
        var module = new PlayerDataModule(folder, version);
        assertThat(plugins.register(module)).isTrue();
        return new Host(module.getContext().getBean(TradeSettingsService.class),
                module.getContext().getBean(Scheduler.class), module.getDataOperator(TradeSettings.class),
                () -> plugins.unregister(module));
    }

    private static void awaitState(TradeSettingsService service, UUID player, String expected) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (!expected.equals(service.describe(player)) && System.nanoTime() < deadline) {
            TimeUnit.MILLISECONDS.sleep(5);
        }
        assertThat(service.describe(player)).isEqualTo(expected);
    }

    private static void complete(CompletableFuture<ModifyResult> change) throws Exception {
        assertThat(change.get(10, TimeUnit.SECONDS)).isEqualTo(ModifyResult.WRITTEN);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void loadsOnJoinDropsOnQuitAndLoadsAgain(boolean module) throws Exception {
        var service = attach(module).service();
        var player = server.addPlayer();
        UUID id = player.getUniqueId();
        awaitState(service, id, "no row");
        complete(service.countTrade(id));
        assertThat(service.describe(id)).isEqualTo("trades=1");

        player.disconnect();
        assertThat(service.describe(id)).isEqualTo("not loaded");

        player.reconnect();
        awaitState(service, id, "trades=1");
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void unloadStoresWhatWasCalledAndALaterStartLoadsPlayersWhoAreOnline(boolean module) throws Exception {
        UUID id = server.addPlayer().getUniqueId();
        var first = attach(module);
        CompletableFuture<?>[] changes = new CompletableFuture<?>[20];
        for (int i = 0; i < changes.length; i++) {
            changes[i] = first.service().countTrade(id);
        }
        first.unload().run();

        assertThat(changes).allSatisfy(change -> assertThat(change).isCompleted());
        assertThat(first.service().refusedOnDestroy).isTrue();
        assertThat(first.service().describe(id)).isEqualTo("not loaded");

        if (module) {
            var second = attach(true);
            assertThat(second.service().describe(id)).isEqualTo("not loaded");
            server.getScheduler().performOneTick();
            awaitState(second.service(), id, "trades=20");
        }
    }

    /** Work accepted by an ordered queue still runs during the unload, so what it changes must be stored. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void aChangeMadeByAnOrderedTaskDuringTheUnloadIsStored(boolean module) throws Exception {
        UUID id = server.addPlayer().getUniqueId();
        var host = attach(module);
        var last = host.scheduler().serial("trades").supply(() -> {
            awaitRefusal(host.scheduler());
            return host.service().countTrade(id);
        });
        host.unload().run();

        assertThat(last).isCompleted();
        assertThat(last.join()).isCompletedWithValue(ModifyResult.WRITTEN);
        assertThat(host.service().refusedOnDestroy).isTrue();
    }

    /** Paper takes no more tasks then, so the change is stored on a thread of its own. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void aChangeMadeByAnOrderedTaskWhileTheServerStopsIsStored(boolean module) {
        UUID id = server.addPlayer().getUniqueId();
        var host = attach(module);
        // Waiting for the change shows that the two waits cannot block each other.
        var last = host.scheduler().serial("trades").supply(() -> {
            awaitRefusal(host.scheduler());
            return host.service().countTrade(id).join();
        });
        refusingTasks = true;
        plugins.close();

        assertThat(last).isCompletedWithValue(ModifyResult.WRITTEN);
        assertThat(host.service().refusedOnDestroy).isTrue();
    }

    /** What a payment from player data is waiting for when the unload starts. */
    private enum Unfinished { DELIVERY, PAYMENT, PURCHASE }

    /** The two ways to give a payment back that need no more than what the service already has. */
    private enum Refund { CHANGE, OPERATOR }

    /** The unload reports a task that never started, and a payment still being written ends, before player data closes. */
    @ParameterizedTest
    @CsvSource({"DELIVERY,true", "DELIVERY,false", "PAYMENT,true", "PAYMENT,false", "PURCHASE,true", "PURCHASE,false"})
    void anUnloadStoresARefundThroughPlayerData(Unfinished unfinished, boolean module) throws Exception {
        var player = server.addPlayer();
        var host = attach(module);
        var events = new CopyOnWriteArrayList<Object>();
        payThenDeliver(unfinished, host, player, Refund.CHANGE, events);
        host.unload().run();

        assertThat(events).containsExactly(
                unfinished == Unfinished.PURCHASE ? PurchaseResult.REFUNDED : NotRunReason.OWNER_UNLOADED,
                ModifyResult.WRITTEN);
        assertThat(host.service().refusedOnDestroy).isTrue();
        assertThat(trades(host, player)).isEqualTo(2);
    }

    /** What 7.10 told authors to do instead keeps working. */
    @ParameterizedTest
    @CsvSource({"DELIVERY,true", "DELIVERY,false", "PAYMENT,true", "PAYMENT,false", "PURCHASE,true", "PURCHASE,false"})
    void anUnloadStoresARefundThroughTheOperator(Unfinished unfinished, boolean module) throws Exception {
        var player = server.addPlayer();
        var host = attach(module);
        var events = new CopyOnWriteArrayList<Object>();
        payThenDeliver(unfinished, host, player, Refund.OPERATOR, events);
        host.unload().run();

        assertThat(events).containsExactly(
                unfinished == Unfinished.PURCHASE ? PurchaseResult.REFUNDED : NotRunReason.OWNER_UNLOADED,
                ModifyResult.WRITTEN);
        // Nothing the unload still stores may replace the refund.
        assertThat(trades(host, player)).isEqualTo(2);
    }

    /** The callback runs on the server thread, which must not wait for a task that nobody starts any more. */
    @ParameterizedTest
    @CsvSource({"true,true", "true,false", "false,true"})
    void aRefundThatWaitsForItsChangeDoesNotHoldTheUnload(boolean module, boolean serverStops) throws Exception {
        var player = server.addPlayer();
        UUID id = player.getUniqueId();
        var host = attach(module);
        complete(host.service().countTrade(id));
        var refunded = new CompletableFuture<ModifyResult>();
        host.scheduler().entity(player).runOrElse(() -> { }, reason -> {
            // Quitting drops the copy, but not the change.
            player.disconnect();
            refunded.complete(host.service().countTrade(id).join());
        });
        long before = System.nanoTime();
        refusingTasks = serverStops;
        if (serverStops) {
            plugins.close();
        } else {
            host.unload().run();
        }

        assertThat(refunded).isCompletedWithValue(ModifyResult.WRITTEN);
        assertThat(System.nanoTime() - before).isLessThan(TimeUnit.SECONDS.toNanos(8));
        assertThat(trades(host, player)).isEqualTo(2);
    }

    /** A module that never stops changing its data uses up its ten seconds, and then ends like any other. */
    @Test
    void aModuleThatKeepsChangingItsDataIsStoppedAtTheLimit() {
        UUID id = server.addPlayer().getUniqueId();
        var service = attachModule("1.0.0").service();
        var last = keepCounting(service, id);
        long before = System.nanoTime();
        plugins.close();

        assertThat(System.nanoTime() - before).isBetween(TimeUnit.SECONDS.toNanos(9), TimeUnit.SECONDS.toNanos(20));
        assertThat(service.refusedOnDestroy).isTrue();
        assertThat(last).failsWithin(10, TimeUnit.SECONDS).withThrowableThat()
                .withRootCauseInstanceOf(RejectedExecutionException.class);
    }

    /**
     * Storage does not answer, and what follows a dropped change needs the server thread, as with the usual
     * helper that runs at once on that thread and otherwise hands over and waits.
     */
    @ParameterizedTest
    @CsvSource({"true,false", "false,false", "true,true", "false,true"})
    void aFollowUpThatNeedsTheServerThreadDoesNotHoldTheUnload(boolean module, boolean refundWaits) throws Exception {
        var player = server.addPlayer();
        UUID id = player.getUniqueId();
        var host = attach(module);
        var storage = new CountDownLatch(1);
        var thread = new CompletableFuture<Boolean>();
        host.service().settings.change(id, row -> {
            try {
                storage.await();
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
            return false;
        });
        host.service().countTrade(id).whenComplete((result, failure) -> {
            thread.complete(Bukkit.isPrimaryThread());
            runOnServerThread(() -> { });
        });
        var refunded = new CompletableFuture<ModifyResult>();
        if (refundWaits) {
            host.scheduler().entity(player).runOrElse(() -> { }, reason -> {
                try {
                    refunded.complete(host.service().countTrade(id).join());
                } catch (CompletionException dropped) {
                    refunded.completeExceptionally(dropped.getCause());
                }
            });
        }
        try {
            long before = System.nanoTime();
            host.unload().run();

            assertThat(System.nanoTime() - before).isBetween(TimeUnit.SECONDS.toNanos(9), TimeUnit.SECONDS.toNanos(15));
            assertThat(host.service().refusedOnDestroy).isTrue();
            assertThat(thread.get(5, TimeUnit.SECONDS)).isFalse();
            if (refundWaits) {
                assertThat(refunded).failsWithin(0, TimeUnit.SECONDS).withThrowableThat()
                        .withCauseInstanceOf(RejectedExecutionException.class);
            }
        } finally {
            storage.countDown();
        }
    }

    /** Gives up after 20 seconds, so that a deadlock fails the test instead of hanging it. */
    private static void runOnServerThread(Runnable work) {
        if (Bukkit.isPrimaryThread()) {
            work.run();
            return;
        }
        try {
            Bukkit.getScheduler().callSyncMethod(Bukkit.getPluginManager().getPlugin("UltiTools"), () -> {
                work.run();
                return null;
            }).get(20, TimeUnit.SECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException | TimeoutException failure) {
            throw new IllegalStateException(failure);
        }
    }

    private static CompletableFuture<ModifyResult> keepCounting(TradeSettingsService service, UUID id) {
        return service.countTrade(id).thenCompose(result -> keepCounting(service, id));
    }

    private static int trades(Host host, Player player) {
        return host.rows().getById(player.getUniqueId().toString()).getTrades();
    }

    /** Why a hand-out that follows a payment needs {@code runOrElse}: nobody learns that this one was cancelled. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void aHandOutThatTheUnloadCancelsNeverCompletesItsStage(boolean module) throws Exception {
        var player = server.addPlayer();
        var host = attach(module);
        var paid = host.service().countTrade(player.getUniqueId());
        complete(paid);
        var handedOut = paid.thenAcceptAsync(result -> { }, host.scheduler().entity(player));
        host.unload().run();
        server.getScheduler().performTicks(5);
        assertThat(handedOut).isNotDone();
    }

    /** The owner's tasks are over before its last changes, so what such a change submits must fail visibly. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void aStageSubmittedToTheOwnersSchedulerDuringTheUnloadFails(boolean module) throws Exception {
        UUID id = server.addPlayer().getUniqueId();
        var host = attach(module);
        var ran = new CopyOnWriteArrayList<String>();
        var paid = host.service().settings.change(id, row -> {
            awaitRefusal(host.scheduler().async());
            return TradeSettingsService.addTrade(row);
        });
        var stage = paid.thenRunAsync(() -> ran.add("stage"), host.scheduler().async());
        var direct = paid.thenRun(() -> host.scheduler().async().run(() -> ran.add("run")));
        var reported = paid.thenRun(() -> host.scheduler().async().runOrElse(() -> ran.add("runOrElse"),
                reason -> ran.add(reason.name())));
        host.unload().run();

        assertThat(paid).isCompletedWithValue(ModifyResult.WRITTEN);
        assertThat(List.of(stage, direct)).allSatisfy(future -> assertThat(future).failsWithin(1, TimeUnit.SECONDS)
                .withThrowableThat().withCauseInstanceOf(RejectedExecutionException.class));
        assertThat(reported).isCompleted();
        assertThat(ran).containsExactly("OWNER_UNLOADED");
    }

    /** The same at a server stop, read back from what reached the disk. */
    @ParameterizedTest
    @CsvSource({"DELIVERY,CHANGE,true", "DELIVERY,CHANGE,false", "PAYMENT,CHANGE,true", "PAYMENT,CHANGE,false",
            "PURCHASE,CHANGE,true", "PURCHASE,CHANGE,false", "DELIVERY,OPERATOR,true", "DELIVERY,OPERATOR,false",
            "PAYMENT,OPERATOR,true", "PAYMENT,OPERATOR,false"})
    void aRefundSurvivesAServerStop(Unfinished unfinished, Refund how, boolean json) throws Exception {
        openStore(json);
        var player = server.addPlayer();
        var events = new CopyOnWriteArrayList<Object>();
        payThenDeliver(unfinished, attachModule("1.0.0"), player, how, events);
        refusingTasks = true;
        plugins.close();
        assertThat(events).hasSize(2).endsWith(ModifyResult.WRITTEN);
        store.destroyAllOperators();

        refusingTasks = false;
        openStore(json);
        assertThat(trades(attachModule("1.0.0"), player)).isEqualTo(2);
    }

    /** The payment and its refund each add one trade, so both are stored once when the row counts two. */
    private void payThenDeliver(Unfinished unfinished, Host host, Player player, Refund how, List<Object> events)
            throws Exception {
        UUID id = player.getUniqueId();
        Consumer<Object> refund = reason -> {
            events.add(reason);
            if (how == Refund.CHANGE) {
                host.service().countTrade(id).thenAccept(events::add);
            } else {
                events.add(host.rows().modify(id.toString(), TradeSettingsService::addTrade));
            }
        };
        Runnable deliver = () -> host.scheduler().entity(player).runOrElse(() -> events.add("delivered"), refund);
        if (unfinished == Unfinished.PAYMENT) {
            host.service().settings.change(id, row -> {
                awaitRefusal(host.scheduler());
                return TradeSettingsService.addTrade(row);
            }).thenRun(deliver);
            return;
        }
        complete(host.service().countTrade(id));
        if (unfinished == Unfinished.DELIVERY) {
            deliver.run();
            return;
        }
        var economy = mock(Economy.class);
        when(economy.has(any(OfflinePlayer.class), anyDouble())).thenReturn(true);
        var done = new EconomyResponse(1, 1, EconomyResponse.ResponseType.SUCCESS, null);
        when(economy.withdrawPlayer(any(OfflinePlayer.class), anyDouble())).thenReturn(done);
        when(economy.depositPlayer(any(OfflinePlayer.class), anyDouble())).thenReturn(done);
        server.getServicesManager().register(Economy.class, economy, MockBukkit.createMockPlugin("Vault"),
                ServicePriority.Normal);
        EconomyUtils.purchase(host.scheduler(), player, 1, FailedDelivery.REFUND, () -> events.add("delivered"))
                .thenAccept(refund);
    }

    /** Returns once the owner's queues take no more work, which is when its unload waits for them. */
    private static void awaitRefusal(Scheduler scheduler) {
        awaitRefusal(scheduler.serial("probe"));
    }

    private static void awaitRefusal(TaskContext context) {
        try {
            while (true) {
                context.execute(() -> { });
                TimeUnit.MILLISECONDS.sleep(5);
            }
        } catch (RejectedExecutionException closed) {
            // The unload has reached the queues.
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    /** The new copy is assembled before the old one is unloaded, but must not load before that. */
    @Test
    void aReplacementLoadsWhatTheOldCopyStoredLast() throws Exception {
        UUID id = server.addPlayer().getUniqueId();
        var old = attachModule("1.0.0");
        int created = TradeSettingsService.CREATED.get();
        // The old copy's change ends well after the new copy could have read the row.
        var change = old.service().settings.change(id, row -> {
            try {
                while (TradeSettingsService.CREATED.get() == created) {
                    TimeUnit.MILLISECONDS.sleep(5);
                }
                TimeUnit.MILLISECONDS.sleep(500);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
            row.setTrades(20);
            return true;
        });
        var replacement = attachModule("2.0.0");
        assertThat(change).isCompletedWithValue(ModifyResult.WRITTEN);
        assertThat(old.service().refusedOnDestroy).isTrue();

        server.getScheduler().performOneTick();

        awaitState(replacement.service(), id, "trades=20");
    }

    private Map<?, ?> hosts() {
        return (Map<?, ?>) ReflectionUtil.getFieldValue(plugins.playerData, "hosts");
    }

    private void openStore(boolean json) {
        store = json ? new JsonStore(folder.resolve("json").toString()) : new SQLiteDataStore();
        when(UltiTools.getInstance().getDataStore()).thenReturn(store);
    }

    /** The order of a server stop: Paper takes no more tasks, screens end, modules unload, storage closes. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void aChangeMadeWhileTheServerStopsIsStoredBeforeStorageCloses(boolean json) throws Exception {
        openStore(json);
        UUID id = server.addPlayer().getUniqueId();
        var service = attachModule("1.0.0").service();
        complete(service.countTrade(id));

        refusingTasks = true;
        var last = service.settings.change(id, row -> {
            try {
                TimeUnit.MILLISECONDS.sleep(500);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
            row.setTrades(row.getTrades() + 1);
            return true;
        });
        assertThat(last).isNotDone();
        plugins.close();
        assertThat(last).isCompletedWithValue(ModifyResult.WRITTEN);
        store.destroyAllOperators();

        refusingTasks = false;
        openStore(json); // Empty caches, so this reads what reached the disk.
        var afterRestart = attachModule("1.0.0");
        server.getScheduler().performOneTick();
        awaitState(afterRestart.service(), id, "trades=2");
    }

    @Test
    void anUnloadedHostIsForgotten() {
        var host = attach(true);
        assertThat(hosts()).hasSize(1);
        host.unload().run();
        assertThat(hosts()).isEmpty();
    }
}
