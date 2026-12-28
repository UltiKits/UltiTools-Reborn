package com.ultikits.ultitools.manager;

import static java.util.logging.Level.INFO;
import static java.util.logging.Level.WARNING;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.google.gson.JsonObject;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.tree.LiteralCommandNode;
import com.ultikits.testfixtures.commandparser.Currency;
import com.ultikits.testfixtures.commandparser.external.ShopPlugin;
import com.ultikits.testfixtures.commandparser.module.BankModule;
import com.ultikits.testfixtures.duplicatebean.external.DuplicateBeanPlugin;
import com.ultikits.testfixtures.duplicatebean.module.DuplicateBeanModule;
import com.ultikits.testfixtures.externalscan.ScanLifecyclePlugin;
import com.ultikits.testfixtures.externalunwind.UnwindOwnedEntity;
import com.ultikits.testfixtures.hostassembly.external.AssemblyPlugin;
import com.ultikits.testfixtures.hostassembly.external.CheckpointConfig;
import com.ultikits.testfixtures.hostassembly.module.AssemblyModule;
import com.ultikits.testfixtures.placeholders.misplaced.MainPlaceholderModule;
import com.ultikits.testfixtures.placeholders.misplaced.MainPlaceholderPlugin;
import com.ultikits.testfixtures.placeholders.module.ShopModule;
import com.ultikits.testfixtures.reloadhooks.MainHookModule;
import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.command.BaseCommandExecutor;
import com.ultikits.ultitools.abstracts.command.CommandRuntime;
import com.ultikits.ultitools.abstracts.command.CommandTestExtension;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.annotations.EventListener;
import com.ultikits.ultitools.annotations.ModuleEventHandler;
import com.ultikits.ultitools.annotations.PlayerCache;
import com.ultikits.ultitools.annotations.PreDestroy;
import com.ultikits.ultitools.annotations.Table;
import com.ultikits.ultitools.annotations.command.CmdMapping;
import com.ultikits.ultitools.annotations.command.RunAsync;
import com.ultikits.ultitools.aop.ProxyOf;
import com.ultikits.ultitools.api.ExternalPluginAdapter;
import com.ultikits.ultitools.api.UltiToolsAPI;
import com.ultikits.ultitools.command.BrigadierCommand;
import com.ultikits.ultitools.command.engine.CommandEngine;
import com.ultikits.ultitools.command.engine.CommandTestSupport;
import com.ultikits.ultitools.commands.tabcomplete.TabCompletionManager;
import com.ultikits.ultitools.config.ConfigOwner;
import com.ultikits.ultitools.config.ConfigOwnerStubs;
import com.ultikits.ultitools.context.SimpleContainer;
import com.ultikits.ultitools.entities.HandlerEntry;
import com.ultikits.ultitools.events.EventBus;
import com.ultikits.ultitools.events.EventPriority;
import com.ultikits.ultitools.events.ModuleEvent;
import com.ultikits.ultitools.exceptions.ErrorCode;
import com.ultikits.ultitools.exceptions.PluginModuleException;
import com.ultikits.ultitools.interfaces.DataStore;
import com.ultikits.ultitools.scheduling.Scheduler;
import com.ultikits.ultitools.scheduling.TaskContext;
import com.ultikits.ultitools.scheduling.TaskHandle;
import com.ultikits.ultitools.testutil.LoggedLines;
import com.ultikits.ultitools.text.LocaleResolver;
import com.ultikits.ultitools.text.MessageKey;
import com.ultikits.ultitools.text.internal.CatalogueLoader;
import com.ultikits.ultitools.text.internal.TextEngine;
import com.ultikits.ultitools.ui.UiService;
import com.ultikits.ultitools.utils.MockBukkitHelper;
import com.ultikits.ultitools.utils.TestHelper;
import com.ultikits.ultitools.websocket.CloudPlayerLinks;
import com.ultikits.ultitools.websocket.PanelResponderRegistry;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import java.lang.invoke.MethodHandles;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.stream.Stream;
import net.bytebuddy.ByteBuddy;
import net.bytebuddy.description.annotation.AnnotationDescription;
import net.bytebuddy.dynamic.loading.ClassLoadingStrategy;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Server;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.server.PluginDisableEvent;
import org.bukkit.plugin.PluginDescriptionFile;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockito.MockedStatic;

@SuppressWarnings("PMD.AvoidAccessibilityAlteration")
@ExtendWith(TestHelper.UltiToolsStateExtension.class)
class PluginManagerHostAssemblyTest {
    private static final String COMPLETER = "@host-assembly-test";
    private static final Class<?> ENTITY = UnwindOwnedEntity.class;

    @TempDir Path folder;
    private PluginManager manager;
    private CommandManager commands;
    private ListenerManager listeners;
    private TaskManager tasks;
    private PlayerCacheManager caches;
    private EventBus events;
    private PanelResponderRegistry responders;
    private MockedStatic<UltiTools> frameworkStatic;

    @BeforeEach
    void setUp() throws Exception {
        MockBukkitHelper.ensureCleanState();
        MockBukkit.mock();
        manager = new PluginManager();
        commands = mock(CommandManager.class);
        listeners = mock(ListenerManager.class);
        tasks = mock(TaskManager.class);
        when(tasks.schedulerFor(any(), any())).thenReturn(mock(Scheduler.class));
        caches = spy(new PlayerCacheManager());
        events = new EventBus();
        responders = new PanelResponderRegistry();
        var parent = new SimpleContainer();
        var dependencies = mock(DependenceManagers.class);
        when(dependencies.getContext()).thenReturn(parent);
        TestHelper.mockUltiToolsInstance(framework -> {
            when(framework.getPluginManager()).thenReturn(manager);
            when(framework.getDependenceManagers()).thenReturn(dependencies);
            when(framework.getCommandManager()).thenReturn(commands);
            when(framework.getListenerManager()).thenReturn(listeners);
            when(framework.getEventBus()).thenReturn(events);
            when(framework.getPanelResponderRegistry()).thenReturn(responders);
            when(framework.getDataStore()).thenReturn(mock(DataStore.class, CALLS_REAL_METHODS));
            when(framework.getConfig()).thenReturn(new YamlConfiguration());
            when(framework.getConfigManager()).thenReturn(mock(ConfigManager.class));
            when(framework.getDataFolder()).thenReturn(folder.toFile());
            when(framework.getDescription()).thenReturn(new PluginDescriptionFile("UltiTools", "7.2.0", "UltiTools"));
            when(framework.isEnabled()).thenReturn(true);
            parent.registerSingleton("ultiTools", framework);
        });
        var framework = UltiTools.getInstance();
        frameworkStatic = mockStatic(UltiTools.class, CALLS_REAL_METHODS);
        frameworkStatic.when(UltiTools::getInstance).thenReturn(framework);
        frameworkStatic.when(UltiTools::getPluginVersion).thenReturn(Integer.MAX_VALUE);
        setManagerField("playerCacheManager", caches);
        setManagerField("taskManager", tasks);
    }

    private void setManagerField(String name, Object value) throws ReflectiveOperationException {
        Field field = PluginManager.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(manager, value);
    }

    @AfterEach
    void tearDown() throws Exception {
        TabCompletionManager.getInstance().unregister(COMPLETER);
        setField(AssemblyModule.class, null, "instance", null);
        events.shutdown();
        responders.shutdown();
        frameworkStatic.close();
        Field singleton = UltiTools.class.getDeclaredField("ultiTools");
        singleton.setAccessible(true);
        singleton.set(null, null);
        MockBukkitHelper.safeUnmock();
    }

    // Exercise teardown of two copies left by the old loader. Public registration now refuses
    // the second copy before assembly, so arrange that pre-existing state at the host layer.
    private void attachLegacyPair(AssemblyModule first, AssemblyModule second) {
        assertThat(manager.register(first)).isTrue();
        var host = new ModuleHost(manager, second, second.getClass(), manager.classLoader);
        assertThat(new HostAssembly(host, new SimpleContainer()).attach()).isTrue();
        assertThat(manager.getPluginList()).containsExactly(first, second);
    }

    @Test
    void closeContinuesAfterAnExternalFailureAcrossBothHostKinds() {
        var failing = MockBukkit.loadSimple(AssemblyPlugin.class);
        var healthy = MockBukkit.loadSimple(ScanLifecyclePlugin.class);
        var first = new AssemblyModule(folder);
        var second = new AssemblyModule.SecondModule(folder);
        var unloaded = new ArrayList<String>();
        first.deactivate = () -> unloaded.add(first.getPluginName());
        second.deactivate = () -> unloaded.add(second.getPluginName());
        attachLegacyPair(first, second);
        UltiToolsAPI.connect(failing);
        UltiToolsAPI.connect(healthy);
        var disconnectAttempts = new ArrayList<String>();
        var teardownFailure = new IllegalStateException("external stop failed");
        doAnswer(call -> {
            disconnectAttempts.add(call.<ExternalPluginAdapter>getArgument(0).getPluginName());
            if (disconnectAttempts.size() == 1) {
                throw teardownFailure;
            }
            return null;
        }).when(tasks).cancelAll(any(ExternalPluginAdapter.class));
        var logger = mock(Logger.class);
        try (var bukkit = mockStatic(Bukkit.class, CALLS_REAL_METHODS)) {
            bukkit.when(Bukkit::getLogger).thenReturn(logger);
            assertThat(catchThrowable(manager::close)).isNull();
        }
        assertThat(disconnectAttempts).containsExactlyInAnyOrder(failing.getName(), healthy.getName());
        assertNamedTeardownWarning(logger, disconnectAttempts.getFirst(), teardownFailure, "cancel scheduled tasks");
        assertThat(unloaded).containsExactlyInAnyOrder(first.getPluginName(), second.getPluginName());
        assertThat(healthy.componentsDestroyed).isEqualTo(1);
        assertThat(manager.getPluginList()).isEmpty();
        assertThat(UltiToolsAPI.isConnected(failing)).isFalse();
        assertThat(UltiToolsAPI.isConnected(healthy)).isFalse();
        verify(tasks).cancelAllCore();
    }

    @Test
    void externalDisableEventReportsFailedStepOnceBeforeManagerCloses() throws Exception {
        MockBukkit.createMockPlugin("UltiTools");
        PluginManager.moduleLifecycle().registerPluginDisableListener();
        var plugin = MockBukkit.loadSimple(AssemblyPlugin.class);
        UltiToolsAPI.connect(plugin);
        var failure = new IllegalStateException("listener removal failed");
        doThrow(failure).when(listeners).unregisterExternalOwner(externalOwnerOf(plugin));
        var logger = mock(Logger.class);

        try (var bukkit = mockStatic(Bukkit.class, CALLS_REAL_METHODS)) {
            bukkit.when(Bukkit::getLogger).thenReturn(logger);
            Bukkit.getPluginManager().callEvent(new PluginDisableEvent(plugin));
            assertThat(UltiToolsAPI.isConnected(plugin)).isFalse();
            assertNamedTeardownWarning(logger, plugin.getName(), failure, "unregister listeners");
            assertThat(LoggedLines.at(logger, INFO))
                    .doesNotContain("[UltiTools-API] External plugin disconnected: " + plugin.getName());
            manager.close();
        }

        assertNamedTeardownWarning(logger, plugin.getName(), failure, "unregister listeners");
        verify(tasks).cancelAll(externalOwnerOf(plugin));
    }

    @Test
    void disconnectReportsAllFailedStepsAndRethrowsFirstFailure() {
        var plugin = MockBukkit.loadSimple(AssemblyPlugin.class);
        UltiToolsAPI.connect(plugin);
        var listenerFailure = new IllegalStateException("listener removal failed");
        var taskFailure = new IllegalStateException("task cancellation failed");
        doThrow(listenerFailure).when(listeners).unregisterExternalOwner(externalOwnerOf(plugin));
        doThrow(taskFailure).when(tasks).cancelAll(externalOwnerOf(plugin));
        var logger = mock(Logger.class);

        try (var bukkit = mockStatic(Bukkit.class, CALLS_REAL_METHODS)) {
            bukkit.when(Bukkit::getLogger).thenReturn(logger);
            assertThatThrownBy(() -> UltiToolsAPI.disconnect(plugin)).isSameAs(taskFailure);
        }

        assertThat(taskFailure.getSuppressed()).containsExactly(listenerFailure);
        assertNamedTeardownWarning(logger, plugin.getName(), taskFailure,
                "cancel scheduled tasks", "unregister listeners");
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void disconnectLogsSuccessOnlyWhenTeardownSucceeds(boolean failTeardown) {
        var plugin = MockBukkit.loadSimple(AssemblyPlugin.class);
        UltiToolsAPI.connect(plugin);
        var failure = new IllegalStateException("listener removal failed");
        if (failTeardown) {
            doThrow(failure).when(listeners).unregisterExternalOwner(externalOwnerOf(plugin));
        }
        var logger = mock(Logger.class);

        try (var bukkit = mockStatic(Bukkit.class, CALLS_REAL_METHODS)) {
            bukkit.when(Bukkit::getLogger).thenReturn(logger);
            assertThat(catchThrowable(() -> UltiToolsAPI.disconnect(plugin))).isSameAs(failTeardown ? failure : null);
        }

        String success = "[UltiTools-API] External plugin disconnected: " + plugin.getName();
        assertThat(LoggedLines.at(logger, INFO).contains(success)).isEqualTo(!failTeardown);
    }

    private static void assertNamedTeardownWarning(Logger logger, String pluginName, Throwable failure,
            String... steps) {
        String prefix = "[UltiTools-API] Failed to unregister plugin " + pluginName;
        assertThat(LoggedLines.at(logger, WARNING)).filteredOn(line -> line.startsWith(prefix))
                .containsExactly(prefix + " (" + String.join(", ", steps) + "): " + failure.getMessage());
        verify(logger).log(eq(WARNING), any(String.class), same(failure));
    }

    @Test
    void unloadClearsStaticInstanceAndScopeWithoutClearingTheReplacement() throws Exception {
        var original = new AssemblyModule(folder);
        var replacement = new AssemblyModule(folder, "2.0.0");
        var scope = UltiToolsPlugin.class.getDeclaredField("dataScope");
        scope.setAccessible(true);
        try {
            assertThat(manager.register(original)).isTrue();
            assertThat(AssemblyModule.current()).isSameAs(original);
            assertThat(scope.get(original)).isNotNull();
            assertThat(manager.register(replacement)).isTrue();
            assertThat(AssemblyModule.current()).isSameAs(replacement);
            assertThat(scope.get(original)).isNull();
            assertThat(scope.get(replacement)).isNotNull();

            manager.unregister(replacement);

            assertThat(AssemblyModule.current()).isNull();
            assertThat(scope.get(replacement)).isNull();
        } finally {
            manager.close();
        }
    }

    @ParameterizedTest
    @CsvSource({"false, false", "false, true", "true, false", "true, true"})
    void bulkUnloadCallsEachHookOnce(boolean supersede, boolean targetFirst) {
        var caller = new AssemblyModule(folder);
        var target = new AssemblyModule.SecondModule(folder);
        var unloaded = new ArrayList<String>();
        caller.deactivate = () -> {
            unloaded.add("caller");
            manager.unregister(target);
            unloaded.add("returned");
        };
        target.deactivate = () -> unloaded.add("target");
        attachLegacyPair(targetFirst ? target : caller, targetFirst ? caller : target);

        if (supersede) {
            manager.unregisterSupersededVersions(new AssemblyModule(folder, "2.0.0"));
        } else {
            manager.close();
        }

        boolean targetUnloadsFirst = supersede ? targetFirst : !targetFirst;
        assertThat(unloaded).containsExactly(targetUnloadsFirst ? "target" : "caller",
                targetUnloadsFirst ? "caller" : "target", "returned");
        assertThat(manager.getPluginList()).isEmpty();
    }

    @Test
    void closeLogsModuleFailureByModuleName() {
        var module = new AssemblyModule(folder);
        var failure = new IllegalStateException("unregister hook failed");
        module.deactivate = () -> { throw failure; };
        assertThat(manager.register(module)).isTrue();

        var logger = mock(Logger.class);
        try (var bukkit = mockStatic(Bukkit.class, CALLS_REAL_METHODS)) {
            bukkit.when(Bukkit::getLogger).thenReturn(logger);
            assertThat(catchThrowable(manager::close)).isNull();
        }

        assertNamedTeardownWarning(logger, module.getPluginName(), failure, "unregister the module");
    }

    @Test
    void detachReportsModuleLedgerAndHookFailuresTogether() {
        var module = new AssemblyModule(folder);
        var hookFailure = new IllegalStateException("unregister hook failed");
        module.deactivate = () -> { throw hookFailure; };
        assertThat(manager.register(module)).isTrue();
        var taskFailure = new IllegalStateException("task cancellation failed");
        doThrow(taskFailure).when(tasks).cancelAll((Object) module);
        var logger = mock(Logger.class);

        try (var bukkit = mockStatic(Bukkit.class, CALLS_REAL_METHODS)) {
            bukkit.when(Bukkit::getLogger).thenReturn(logger);
            assertThatThrownBy(() -> manager.unregister(module)).isSameAs(hookFailure);
        }

        assertThat(hookFailure.getSuppressed()).containsExactly(taskFailure);
        assertNamedTeardownWarning(logger, module.getPluginName(), hookFailure,
                "cancel scheduled tasks", "unregister the module");
    }

    @Test
    void detachLogsTheNamesOfNonThrowingCleanupFailures() {
        var module = new AssemblyModule(folder);
        assertThat(manager.register(module)).isTrue();
        var taskFailure = new IllegalStateException("failed");
        var cacheFailure = new IllegalStateException("failed");
        doThrow(taskFailure).when(tasks).cancelAll((Object) module);
        doThrow(cacheFailure).when(caches).unregisterBean(module.product);

        var logger = mock(Logger.class);
        try (var bukkit = mockStatic(Bukkit.class, CALLS_REAL_METHODS)) {
            bukkit.when(Bukkit::getLogger).thenReturn(logger);
            manager.unregister(module);
        }

        assertThat(LoggedLines.at(logger, WARNING)).anySatisfy(line -> assertThat(line)
                .contains(module.getPluginName(), "cancel scheduled tasks", "unregister player caches"));
        var reported = org.mockito.ArgumentCaptor.forClass(Throwable.class);
        verify(logger).log(eq(WARNING), any(String.class), reported.capture());
        assertThat(reported.getValue().getSuppressed()).containsExactly(taskFailure, cacheFailure);
        assertThat(manager.getPluginList()).isEmpty();
    }

    @Test
    void shutdownDoesNotRepeatDetachWhenDisconnectStillOwnsTheApiEntry() {
        var plugin = MockBukkit.loadSimple(AssemblyPlugin.class);
        UltiToolsAPI.connect(plugin);
        when(UltiTools.getInstance().getPluginManager()).thenAnswer(call -> {
            assertThat(UltiToolsAPI.isConnected(plugin)).isTrue();
            manager.close();
            verify(tasks, never()).cancelAll(externalOwnerOf(plugin));
            return manager;
        });

        UltiToolsAPI.disconnect(plugin);

        assertThat(UltiToolsAPI.isConnected(plugin)).isFalse();
        verify(tasks).cancelAll(externalOwnerOf(plugin));
        verify(commands).unregisterExternalOwner(externalOwnerOf(plugin));
    }

    @Test
    void staleShutdownSnapshotDoesNotRepeatACompletedDetach() {
        var plugin = MockBukkit.loadSimple(AssemblyPlugin.class);
        UltiToolsAPI.connect(plugin);
        try (var api = mockStatic(UltiToolsAPI.class, CALLS_REAL_METHODS)) {
            api.when(() -> UltiToolsAPI.isConnected(plugin)).thenAnswer(call -> {
                UltiToolsAPI.disconnect(plugin);
                return call.callRealMethod();
            });
            manager.close();
            api.verify(() -> UltiToolsAPI.isConnected(plugin));
        } finally {
            UltiToolsAPI.disconnect(plugin);
        }

        assertThat(UltiToolsAPI.isConnected(plugin)).isFalse();
        verify(tasks).cancelAll(externalOwnerOf(plugin));
        verify(commands).unregisterExternalOwner(externalOwnerOf(plugin));
    }

    @Test
    void externalDisconnectDrainsAnInFlightCommandBeforeDestroyingBeans() throws Exception {
        var plugin = MockBukkit.loadSimple(AssemblyPlugin.class);
        var command = new InFlightCommand();
        plugin.product = command;
        var scheduler = mock(Scheduler.class);
        var async = mock(TaskContext.class);
        when(scheduler.async()).thenReturn(async);
        try (var worker = Executors.newSingleThreadExecutor();
                var runtime = mockStatic(CommandRuntime.class, CALLS_REAL_METHODS)) {
            when(async.run(any(Runnable.class))).thenAnswer(call -> {
                var done = CompletableFuture.runAsync(call.getArgument(0, Runnable.class), worker);
                TaskHandle handle = mock(TaskHandle.class);
                when(handle.completion()).thenReturn(done);
                return handle;
            });
            runtime.when(CommandRuntime::scheduler).thenReturn(scheduler);
            runtime.when(() -> CommandRuntime.awaitAsyncCommands(any())).thenAnswer(call -> {
                command.release.countDown();
                return call.callRealMethod();
            });
            UltiToolsAPI.connect(plugin);
            try {
                assertThat(CommandTestSupport.dispatch(command, mock(CommandSender.class), null, "probe",
                        new String[]{"slow"})).isTrue();
                assertThat(command.started.await(5, TimeUnit.SECONDS)).isTrue();
                UltiToolsAPI.disconnect(plugin);
                assertThat(command.destroyedAfterCompletion).isTrue();
            } finally {
                command.release.countDown();
                UltiToolsAPI.disconnect(plugin);
            }
        }
    }

    public static class InFlightCommand extends BaseCommandExecutor {
        final CountDownLatch started = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        volatile boolean finished;
        boolean destroyedAfterCompletion;

        @RunAsync
        @CmdMapping(format = "slow")
        public void slow() throws InterruptedException {
            started.countDown();
            if (release.await(5, TimeUnit.SECONDS)) {
                // Still running well after the disconnect began: a disconnect that does not wait destroys first.
                Thread.sleep(300);
                finished = true;
            }
        }

        @PreDestroy
        public void destroy() {
            destroyedAfterCompletion = finished;
        }

        @Override protected void handleHelp(CommandSender sender) { /* Not used by the mapped command. */ }
    }

    @Test
    void disconnectReleasesEntityKeysAndLetsAnotherPluginClaimTheSharedEntity() throws Exception {
        var owner = MockBukkit.loadSimple(ScanLifecyclePlugin.class);
        var loader = owner.getClass().getClassLoader();
        Class<?> owned;
        try (var type = new ByteBuddy().subclass(Object.class).name("fixture.DetachOwnedEntity")
                .annotateType(AnnotationDescription.Builder.ofType(Table.class).define("value", "detach_owned").build())
                .make()) {
            owned = type.load(loader, ClassLoadingStrategy.Default.INJECTION).getLoaded();
        }
        assertThat(owned.getClassLoader()).isSameAs(loader);
        Field registry = PluginManager.class.getDeclaredField("entityOwnership");
        registry.setAccessible(true);
        var entities = ((Map<?, ?>) registry.get(manager)).keySet();
        UltiToolsAPI.connect(owner, ENTITY, owned);
        assertThat(entities).anyMatch(owned::equals).anyMatch(ENTITY::equals);
        assertThat(manager.findOwningPlugin(ENTITY)).isEqualTo(owner.getName());
        UltiToolsAPI.disconnect(owner);
        assertThat(entities).noneMatch(key -> ((Class<?>) key).getClassLoader() == loader);
        var newcomer = MockBukkit.loadSimple(AssemblyPlugin.class);
        try {
            UltiToolsAPI.connect(newcomer, ENTITY);
            assertThat(manager.findOwningPlugin(ENTITY)).isEqualTo(newcomer.getName());
        } finally {
            UltiToolsAPI.disconnect(newcomer);
        }
    }

    @Test
    void unloadingThePreviousModuleVersionKeepsTheReplacementEntityClaim() {
        var original = new AssemblyModule(folder);
        var replacement = new AssemblyModule(folder, "2.0.0");
        try {
            assertThat(manager.register(original)).isTrue();
            assertThat(manager.register(replacement)).isTrue();
            assertThat(manager.getPluginList()).containsExactly(replacement);
            assertThat(manager.findOwningPlugin(ENTITY)).isEqualTo(replacement.getPluginName());
        } finally {
            manager.close();
        }
        assertThat(manager.findOwningPlugin(ENTITY)).isNull();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void detachRecordsFailuresAndStillClosesTheContainer(boolean module) {
        var taskFailure = new IllegalStateException("task release failed");
        var commandFailure = new IllegalArgumentException("command release failed");
        var product = new InFlightCommand();
        product.finished = true;
        Throwable failure = module ? unloadFailingModule(product, taskFailure, commandFailure)
                : disconnectFailingExternal(product, taskFailure, commandFailure);
        assertThat(product.destroyedAfterCompletion).isTrue();
        assertThat(failure).isNotNull();
        assertThat(Stream.concat(Stream.of(failure), Arrays.stream(failure.getSuppressed())).toList())
                .contains(taskFailure, commandFailure);
        assertThat(manager.getConnectedExternalScanPackages()).isEmpty();
        assertThat(manager.getPluginList()).isEmpty();
    }

    private Throwable unloadFailingModule(InFlightCommand product, RuntimeException taskFailure,
            RuntimeException commandFailure) {
        var module = new AssemblyModule(folder);
        module.product = product;
        assertThat(manager.register(module)).isTrue();
        doThrow(taskFailure).when(tasks).cancelAll((Object) module);
        doThrow(commandFailure).when(commands).unregisterAll(module);
        return catchThrowable(() -> manager.unregister(module));
    }

    private Throwable disconnectFailingExternal(InFlightCommand product, RuntimeException taskFailure,
            RuntimeException commandFailure) {
        var plugin = MockBukkit.loadSimple(AssemblyPlugin.class);
        plugin.product = product;
        UltiToolsAPI.connect(plugin);
        doThrow(taskFailure).when(tasks).cancelAll(externalOwnerOf(plugin));
        doThrow(commandFailure).when(commands).unregisterExternalOwner(externalOwnerOf(plugin));
        return catchThrowable(() -> UltiToolsAPI.disconnect(plugin));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void hostCleanupSavesLastChangeBeforeDestruction(boolean module) throws Exception {
        var owner = module ? new AssemblyModule(folder) : null;
        var adapter = module ? null : new ExternalPluginAdapter(MockBukkit.loadSimple(AssemblyPlugin.class));
        if (module) {
            assertThat(manager.register(owner)).isTrue();
        } else {
            manager.registerExternal(adapter);
        }
        var context = module ? owner.getContext() : adapter.getContext();
        var saved = new ArrayList<Integer>();
        int[] counter = {1};
        var bean = new DestructionHook(() -> saved.add(counter[0]));
        var available = new AtomicBoolean();
        try {
            context.registerSingleton("pending", bean);
            Runnable finalChange = () -> {
                available.set(context.getSingletonValues().contains(bean));
                counter[0]++;
            };
            if (module) {
                owner.deactivate = finalChange;
            } else {
                doAnswer(call -> {
                    finalChange.run();
                    return null;
                }).when(tasks).cancelAll(adapter);
            }

            // Select the legal shutdown order in which a container hook finishes before Paper cleanup.
            Field registeredHook = SimpleContainer.class.getDeclaredField("shutdownHook");
            registeredHook.setAccessible(true);
            var hook = (Thread) registeredHook.get(context);
            if (hook != null) {
                var failure = new AtomicReference<Throwable>();
                hook.setUncaughtExceptionHandler((thread, error) -> failure.set(error));
                hook.start();
                assertThat(hook.join(Duration.ofSeconds(5))).as("shutdown hook finished").isTrue();
                assertThat(failure.get()).as("shutdown hook failure").isNull();
            }
        } finally {
            if (module) {
                manager.unregister(owner);
            } else {
                manager.unregisterExternal(adapter);
            }
        }
        assertThat(saved).as("final value saved once, bean available during cleanup: %s", available.get())
                .containsExactly(2);
        assertThat(available.get()).isTrue();
    }

    @Test
    void eachExternalConnectionRemovesItsJvmHookEvenWhenCleanupFails() throws Exception {
        var plugin = MockBukkit.loadSimple(AssemblyPlugin.class);
        doThrow(new IllegalStateException("task release failed")).when(tasks).cancelAll(externalOwnerOf(plugin));
        Field registeredHook = SimpleContainer.class.getDeclaredField("shutdownHook");
        registeredHook.setAccessible(true);
        var stillRegistered = new ArrayList<Boolean>();
        for (int attempt = 0; attempt < 2; attempt++) {
            var adapter = new ExternalPluginAdapter(plugin);
            manager.registerExternal(adapter);
            var context = adapter.getContext();
            context.registerShutdownHook();
            var hook = (Thread) registeredHook.get(context);
            assertThat(hook).isNotNull();
            try {
                assertThat(catchThrowable(() -> manager.unregisterExternal(adapter))).isNotNull();
                stillRegistered.add(Runtime.getRuntime().removeShutdownHook(hook));
            } finally {
                context.close();
            }
        }
        assertThat(stillRegistered).containsExactly(false, false);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void nestedConnectCannotTakeTheScanningHostsEntity(boolean module) {
        var inner = MockBukkit.loadSimple(ScanLifecyclePlugin.class);
        var refusal = new AtomicReference<Throwable>();
        Runnable configure = () -> refusal.set(catchThrowable(() -> UltiToolsAPI.connect(inner, ENTITY)));
        var outer = module ? null : MockBukkit.loadSimple(AssemblyPlugin.class);
        var moduleHost = module ? new AssemblyModule(folder) : null;
        try {
            if (module) {
                moduleHost.configure = configure;
                assertThat(manager.register(moduleHost)).isTrue();
            } else {
                outer.configure = configure;
                UltiToolsAPI.connect(outer, ENTITY);
            }
            String owner = module ? moduleHost.getPluginName() : outer.getName();
            assertThat(refusal.get()).hasCauseInstanceOf(PluginModuleException.class)
                    .cause().isInstanceOfSatisfying(PluginModuleException.class, failure -> {
                        assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.ENTITY_NOT_OWNED);
                        assertThat(failure.getMessage()).contains(owner, ENTITY.getName());
                    });
            assertThat(manager.findOwningPlugin(ENTITY)).isEqualTo(owner);
            assertThat(UltiToolsAPI.isConnected(inner)).isFalse();
        } finally {
            UltiToolsAPI.disconnect(inner);
            if (module) {
                manager.unregister(moduleHost);
            } else {
                UltiToolsAPI.disconnect(outer);
            }
        }
    }

    @Test
    void reservationRefusesAnOwnerThatClaimedTheEntityAfterDiscovery() {
        var outer = MockBukkit.loadSimple(AssemblyPlugin.class);
        var adapter = new ExternalPluginAdapter(outer);
        var context = new SimpleContainer();
        var inner = MockBukkit.loadSimple(ScanLifecyclePlugin.class);
        var assembly = new HostAssembly(new ExternalHost(manager, adapter, new Class<?>[]{ENTITY}), context, step -> {
            if (step == HostAssembly.Step.DISCOVER_ENTITIES) {
                UltiToolsAPI.connect(inner, ENTITY);
            }
        });

        try {
            assertThat(catchThrowable(assembly::attach)).isInstanceOfSatisfying(PluginModuleException.class, failure -> {
                assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.PLUGIN_LOAD_FAILED);
                assertThat(failure.getMessage()).contains(outer.getName(), inner.getName(), ENTITY.getName());
            });
            assertThat(UltiToolsAPI.isConnected(inner)).isTrue();
            assertThat(manager.findOwningPlugin(ENTITY)).isEqualTo(inner.getName());
            assertThat(adapter.getDataScope()).isNull();
        } finally {
            UltiToolsAPI.disconnect(inner);
        }
    }

    @Test
    void rollbackKeepsHostScopeAndOwnerOperationsOutOfPublicApi() {
        assertThat(Modifier.isPublic(HostRegistrationScope.class.getModifiers())).isFalse();
        for (Class<?> type : List.of(EventBus.class, TabCompletionManager.class, PanelResponderRegistry.class,
                SimpleContainer.class, HandlerEntry.class)) {
            assertThat(Arrays.stream(type.getDeclaredMethods()).filter(method -> Modifier.isPublic(method.getModifiers()))
                    .map(java.lang.reflect.Method::getName)).doesNotContain("unregisterByOwnerToken", "getOwnerToken",
                    "setPluginHostBean");
        }
        assertThat(HandlerEntry.class.getConstructors())
                .noneMatch(constructor -> constructor.getParameterCount() > 4
                        && constructor.getParameterTypes()[4] == Object.class);
    }

    @Test
    void authorLookupCannotReadHostOwnershipOrAppendRollbackWork() throws IllegalAccessException {
        var module = new AssemblyModule(folder);
        var original = MethodHandles.lookup();
        var teleported = MethodHandles.privateLookupIn(EventBus.class, original);
        var invoked = new AtomicBoolean();
        module.activate = () -> {
            for (var lookup : List.of(original, teleported)) {
                assertThat(catchThrowable(() -> PluginManager.recordScopedRegistration(lookup, (owner, token) -> {
                    invoked.set(true);
                    return () -> invoked.set(true);
                }, null))).isInstanceOf(IllegalArgumentException.class);
            }
        };
        assertThat(manager.register(module)).isTrue();
        try {
            assertThat(invoked).isFalse();
        } finally {
            manager.unregister(module);
        }
    }

    @Test
    void activatedModuleDrainsAndStopsResourcesBeforeItsUnregisterHook() throws Exception {
        var module = new AssemblyModule(folder);
        var order = new ArrayList<String>();
        var ui = mock(UiManager.class);
        when(ui.serviceFor(eq(module), eq(module.getPluginName()), any())).thenReturn(mock(UiService.class));
        setManagerField("uiManager", ui);
        module.activate = () -> events.subscribe(CheckpointEvent.class, event -> order.add("event"));
        module.deactivate = () -> {
            events.publish(new CheckpointEvent());
            order.add("unregister");
        };
        var configs = UltiTools.getInstance().getConfigManager();
        doAnswer(call -> order.add("ui")).when(ui).unload((Object) module);
        doAnswer(call -> order.add("tasks")).when(tasks).cancelAll((Object) module);
        doAnswer(call -> order.add("commands")).when(commands).unregisterAll(module);
        doAnswer(call -> order.add("listeners")).when(listeners).unregisterAll(module);
        doAnswer(call -> order.add("save")).when(configs).saveForShutdown(module);
        doAnswer(call -> order.add("release")).when(configs).unregisterAll(module);
        var failure = new IllegalStateException("command registration failed after activation");
        doThrow(failure).when(commands).registerAll(module);

        try (var runtime = mockStatic(CommandRuntime.class, CALLS_REAL_METHODS)) {
            runtime.when(() -> CommandRuntime.awaitAsyncCommands(any())).thenAnswer(call -> order.add("drain"));
            assertThat(manager.register(module)).isFalse();
        }
        assertThat(order).containsExactly("drain", "ui", "tasks", "unregister", "commands", "listeners", "save", "release");
    }

    @Test
    void moduleKeepsItsCatalogueWhenReferenceWritingThrowsAfterPublication() throws Exception {
        var module = new AssemblyModule(folder);
        var logger = mock(Logger.class);
        try (var engine = new TextEngine(mock(LocaleResolver.class), logger)) {
            String namespace = MessageKey.namespaceFor(module.getPluginName());
            var prepared = engine.prepare(namespace, module.getPluginName(), null, folder, "en");
            setField(UltiToolsPlugin.class, module, "textEngine", engine);
            setField(UltiToolsPlugin.class, module, "preparedMessages", prepared);
            var loader = spy(new CatalogueLoader());
            setField(TextEngine.class, engine, "loader", loader);
            var failure = new IllegalStateException("reference write failed");
            doThrow(failure).when(loader).writeReferences(same(prepared.loaded()), same(folder));

            assertThat(manager.register(module)).isTrue();
            try {
                assertThat(manager.getPluginList()).contains(module);
                verify(loader).writeReferences(same(prepared.loaded()), same(folder));
                verify(logger).log(WARNING, "Could not refresh message references for module '"
                        + module.getPluginName() + "'", failure);
                assertThatThrownBy(() -> engine.publishExternal(prepared)).isInstanceOf(PluginModuleException.class);
            } finally {
                manager.unregister(module);
            }
        }
    }

    @Test
    void nestedUnloadPreservesIncomingRegistrations() {
        var caller = new AssemblyModule.SecondModule(folder);
        var old = new AssemblyModule(folder);
        var incoming = new AssemblyModule(folder, "2.0.0");
        var completions = TabCompletionManager.getInstance();
        var received = new AtomicBoolean();
        String type = "host-assembly.nested";
        var nestedUnload = new AtomicBoolean();
        caller.deactivate = () -> {
            manager.unregister(old);
            nestedUnload.set(manager.getPluginList().stream().noneMatch(listed -> listed == old));
        };
        incoming.activate = () -> {
            completions.register(COMPLETER, context -> List.of("new"));
            events.subscribe(CheckpointEvent.class, EventPriority.NORMAL, false,
                    incoming.getPluginName(), event -> received.set(true));
            responders.registerResponder(type, CompletableFuture::completedFuture, incoming.getPluginName());
        };

        attachLegacyPair(caller, old);
        assertThat(manager.register(incoming)).isTrue();
        try {
            assertThat(nestedUnload).as("old copy removed during the caller's unload hook").isTrue();
            assertThat(manager.getPluginList()).containsExactly(incoming);
            events.publish(new CheckpointEvent());
            assertThat(List.of(responders.hasResponder(type), received.get(), completions.getCompleter(COMPLETER) != null))
                    .as("panel responder, event handler, tab completer").containsExactly(true, true, true);
        } finally {
            manager.unregister(incoming);
        }
    }

    @Test
    void failedModuleActivationRestoresPreviousCopyAfterPartialAuthorRegistrations() {
        var completions = TabCompletionManager.getInstance();
        com.ultikits.ultitools.commands.tabcomplete.TabCompleter oldCompleter = completion -> List.of("old");
        var old = new AssemblyModule(folder);
        String responderType = "host-assembly.module";
        var oldEvent = new AtomicBoolean();
        old.configure = () -> {
            completions.register(COMPLETER, oldCompleter);
            events.subscribe(CheckpointEvent.class, event -> oldEvent.set(true));
            responders.registerResponder(responderType, CompletableFuture::completedFuture, old.getPluginName());
        };
        assertThat(manager.register(old)).isTrue();
        try {
            var incoming = new AssemblyModule(folder, "2.0.0");
            var callbackRan = new AtomicBoolean();
            var incomingEvent = new AtomicBoolean();
            incoming.activate = () -> {
                assertThat(AssemblyModule.current()).isSameAs(incoming);
                assertThat(completions.getCompleter(COMPLETER)).isNull();
                assertThat(responders.hasResponder(responderType)).isFalse();
                events.publish(new CheckpointEvent());
                assertThat(oldEvent).isFalse();
                completions.register(COMPLETER, completion -> List.of("new"));
                events.subscribe(CheckpointEvent.class, event -> incomingEvent.set(true));
                responders.registerResponder(responderType, request -> CompletableFuture.failedFuture(
                        new IllegalStateException("incoming responder must not survive")), incoming.getPluginName());
                callbackRan.set(true);
                throw new IllegalStateException("failed partway through the activation step");
            };

            assertThat(manager.register(incoming)).isFalse();
            assertThat(callbackRan).isTrue();
            assertThat(AssemblyModule.current()).isSameAs(old);
            assertThat(manager.getPluginList()).containsExactly(old);
            assertThat(manager.findOwningPlugin(ENTITY)).isEqualTo(old.getPluginName());
            assertThat(completions.getCompleter(COMPLETER)).isSameAs(oldCompleter);
            events.publish(new CheckpointEvent());
            assertThat(oldEvent).isTrue();
            assertThat(incomingEvent).isFalse();
            assertThat(responders.hasResponder(responderType)).isTrue();
            assertThat(responders.dispatch(responderType, new JsonObject(), "restored").join()).isEqualTo(new JsonObject());
            verify(UltiTools.getInstance().getConfigManager()).unregisterAll(incoming);
            verify(UltiTools.getInstance().getConfigManager(), never()).unregisterAll(old);
        } finally {
            manager.unregister(old);
        }
    }

    @Test
    void failedExternalScanRestoresOverwrittenRegistrationAndReleasesOthers() {
        var plugin = MockBukkit.loadSimple(AssemblyPlugin.class);
        var completions = TabCompletionManager.getInstance();
        com.ultikits.ultitools.commands.tabcomplete.TabCompleter existing = completion -> List.of("existing");
        completions.register(COMPLETER, existing);
        var eventReceived = new AtomicBoolean();
        var failure = new IllegalStateException("failed partway through the scan step");
        String responderType = "host-assembly.external";
        String workerType = responderType + ".worker";
        plugin.beforeConfigure = () -> {
            completions.register(COMPLETER, completion -> List.of("replacement"));
            events.subscribe(CheckpointEvent.class, event -> eventReceived.set(true));
            responders.registerResponder(responderType, request -> {
                responders.registerResponder(workerType, CompletableFuture::completedFuture, plugin.getName());
                return CompletableFuture.completedFuture(request);
            }, plugin.getName());
            responders.dispatch(responderType, new JsonObject(), "during-scan").join();
            assertThat(responders.hasResponder(workerType)).isTrue();
            throw failure;
        };

        try {
            assertThat(catchThrowable(() -> UltiToolsAPI.connect(plugin, ENTITY))).hasRootCause(failure);
            assertThat(UltiToolsAPI.isConnected(plugin)).isFalse();
        } finally {
            UltiToolsAPI.disconnect(plugin);
        }
        assertThat(completions.getCompleter(COMPLETER)).isSameAs(existing);
        events.publish(new CheckpointEvent());
        assertThat(eventReceived).isFalse();
        assertThat(responders.hasResponder(responderType)).isFalse();
        assertThat(responders.hasResponder(workerType)).isFalse();
        assertThat(manager.findOwningPlugin(ENTITY)).isNull();
        assertThat(manager.findScopeForDataFolder(plugin.getDataFolder())).isNull();
    }

    @Test
    void nestedAttachmentRestoresOuterScopeWithoutRollingBackTheInnerHost() {
        var outer = MockBukkit.loadSimple(AssemblyPlugin.class);
        var inner = MockBukkit.loadSimple(ScanLifecyclePlugin.class);
        var completions = TabCompletionManager.getInstance();
        String innerCompleter = COMPLETER + ".inner";
        var failure = new IllegalStateException("outer attachment failed");
        inner.duringScan = () -> completions.register(innerCompleter, completion -> List.of("inner"));
        outer.beforeConfigure = () -> {
            UltiToolsAPI.connect(inner);
            completions.register(COMPLETER, completion -> List.of("outer"));
            throw failure;
        };

        try {
            assertThat(catchThrowable(() -> UltiToolsAPI.connect(outer))).hasRootCause(failure);
            assertThat(completions.getCompleter(COMPLETER)).isNull();
            assertThat(completions.getCompleter(innerCompleter)).isNotNull();
        } finally {
            UltiToolsAPI.disconnect(outer);
            UltiToolsAPI.disconnect(inner);
        }
        assertThat(completions.getCompleter(innerCompleter)).isNull();
    }

    private static void setField(Class<?> declaringClass, Object receiver, String name, Object value)
            throws ReflectiveOperationException {
        Field field = declaringClass.getDeclaredField(name);
        field.setAccessible(true);
        field.set(receiver, value);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void moduleCommandInterfacesUseOnlyTheAuthorsComponent(boolean withService) {
        var module = new AssemblyModule(folder);
        if (withService) {
            module.product = mock(TabExecutor.class);
        }
        assertThat(manager.register(module)).isTrue();
        try {
            assertThat(module.getContext().getBean(CommandExecutor.class)).isSameAs(withService ? module.product : null);
            assertThat(module.getContext().getBean(TabExecutor.class)).isSameAs(withService ? module.product : null);
            assertThat(module.getContext().getBean(TabCompleter.class)).isSameAs(withService ? module.product : null);
        } finally {
            manager.unregister(module);
        }
    }

    @Test
    void externalDisconnectReleasesPlayerLinkHandler() {
        var plugin = MockBukkit.loadSimple(AssemblyPlugin.class);
        var links = mock(CloudPlayerLinks.class);
        when(UltiTools.getInstance().getCloudPlayerLinks()).thenReturn(links);

        try {
            UltiToolsAPI.connect(plugin);
            verify(links, never()).removeHandler(plugin);
        } finally {
            UltiToolsAPI.disconnect(plugin);
        }

        verify(links).removeHandler(plugin);
    }

    @Test
    void externalConnectionRollbackReleasesPlayerLinkHandler() {
        var plugin = MockBukkit.loadSimple(AssemblyPlugin.class);
        var transport = mock(CloudPlayerLinks.Transport.class);
        var links = new CloudPlayerLinks(transport);
        var handler = mock(CloudPlayerLinks.LinkEventHandler.class);
        when(UltiTools.getInstance().getCloudPlayerLinks()).thenReturn(links);
        plugin.beforeConfigure = () -> {
            assertThat(UltiToolsAPI.isConnected(plugin)).isTrue();
            links.setHandler(plugin, handler);
        };
        var failure = new IllegalStateException("injected listener registration failure");
        doThrow(failure).when(listeners).registerAllExternal(any());

        assertThatThrownBy(() -> UltiToolsAPI.connect(plugin))
                .isInstanceOf(IllegalStateException.class).hasCause(failure);

        var calls = inOrder(transport);
        calls.verify(transport).setHandler(plugin, handler);
        calls.verify(transport).removeHandler(plugin);
        assertThat(UltiToolsAPI.isConnected(plugin)).isFalse();
    }

    @Test
    void externalPostConstructCompleterIsReleasedOnDisconnect() {
        var plugin = MockBukkit.loadSimple(ScanLifecyclePlugin.class);
        var completions = TabCompletionManager.getInstance();
        plugin.duringScan = () -> completions.register(COMPLETER, context -> List.of("owned"));
        try {
            UltiToolsAPI.connect(plugin);
            assertThat(completions.getCompleter(COMPLETER)).isNotNull();
        } finally {
            UltiToolsAPI.disconnect(plugin);
        }
        assertThat(completions.getCompleter(COMPLETER)).isNull();
    }

    @Test
    void disconnectKeepsThePluginsOwnRegistrationOfTheSameListener() {
        var plugin = MockBukkit.loadSimple(AssemblyPlugin.class);
        var framework = UltiTools.getInstance();
        when(framework.getPluginLoader()).thenReturn(plugin.getPluginLoader());
        when(framework.getListenerManager()).thenReturn(new ListenerManager());
        var listener = new StandInListener();
        plugin.product = listener;
        var handlers = PlayerJoinEvent.getHandlerList();
        Bukkit.getPluginManager().registerEvents(listener, plugin);
        try {
            UltiToolsAPI.connect(plugin);
            try {
                assertThat(handlers.getRegisteredListeners()).filteredOn(entry -> entry.getListener() == listener)
                        .extracting(entry -> entry.getPlugin()).containsExactlyInAnyOrder(plugin, framework);
            } finally {
                UltiToolsAPI.disconnect(plugin);
            }
            assertThat(handlers.getRegisteredListeners()).filteredOn(entry -> entry.getListener() == listener)
                    .extracting(entry -> entry.getPlugin()).containsExactly(plugin);
        } finally {
            handlers.unregister(listener);
        }
    }

    @Test
    void externalListenerStandInIsNotRegistered() {
        var plugin = MockBukkit.loadSimple(AssemblyPlugin.class);
        var adapter = new ExternalPluginAdapter(plugin);
        var context = mock(SimpleContainer.class);
        var standIn = new StandInListener();
        when(context.getBeanNamesForType(Listener.class)).thenReturn(new String[]{"standIn"});
        when(context.getBean("standIn", Listener.class)).thenReturn(standIn);
        when(context.isTestStandIn(standIn)).thenReturn(true);
        adapter.setContext(context);
        var server = mock(Server.class);
        var bukkitPlugins = mock(org.bukkit.plugin.PluginManager.class);
        when(server.getPluginManager()).thenReturn(bukkitPlugins);
        try (var bukkit = mockStatic(Bukkit.class, CALLS_REAL_METHODS)) {
            bukkit.when(Bukkit::getServer).thenReturn(server);
            new ListenerManager().registerAllExternal(adapter);
        }
        verify(bukkitPlugins, never()).registerEvents(standIn, UltiTools.getInstance());
    }

    @EventListener
    public static class StandInListener implements Listener {
        @EventHandler public void onJoin(PlayerJoinEvent event) {
            // Only registration matters to this test.
        }
    }

    public static class GenericHandler<T extends ModuleEvent> {
        @ModuleEventHandler protected void on(T event) { throw new AssertionError(event); }
    }

    @EventListener
    public static class ModuleOnlyListener extends GenericHandler<CheckpointEvent> {
        private boolean received;
        @Override @ModuleEventHandler public void on(CheckpointEvent event) { received = true; }
    }

    @EventListener
    public static class MistakenListener {
        private int calls;
        @EventHandler public void onJoin(PlayerJoinEvent event) { calls++; }
        @SuppressWarnings({"PMD.UnusedPrivateMethod", "PMD.UnusedFormalParameter"}) // Deliberately ignored by registration.
        @ModuleEventHandler private void hidden(CheckpointEvent event) { calls++; }
        @ModuleEventHandler public void visible(CheckpointEvent event) { calls += 10; }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void ignoredDeclarationsWarnOnceAndOnlyPublicHandlersRun(boolean moduleOnly) {
        var module = new AssemblyModule(folder);
        var bean = new MistakenListener();
        var valid = new ModuleOnlyListener();
        module.product = moduleOnly ? valid : bean;
        List<String> warnings = new ArrayList<>();
        var capture = new Handler() {
            @Override public void publish(LogRecord record) {
                if (Level.WARNING.equals(record.getLevel())) {
                    warnings.add(record.getMessage());
                }
            }
            @Override public void flush() { /* No buffering. */ }
            @Override public void close() { /* No resources. */ }
        };
        Bukkit.getLogger().addHandler(capture);
        try {
            assertThat(manager.register(module)).isTrue();
            events.publish(new CheckpointEvent());
            if (moduleOnly) {
                assertThat(valid.received).isTrue();
                assertThat(warnings).noneMatch(line -> line.contains("@EventListener") || line.contains("@ModuleEventHandler"));
                return;
            }
            assertThat(bean.calls).isEqualTo(10);
            assertThat(warnings).filteredOn(line -> line.contains("@ModuleEventHandler"))
                    .singleElement().asString().contains("MistakenListener#hidden", "public");
            assertThat(warnings).filteredOn(line -> line.contains("@EventListener"))
                    .singleElement().asString().contains("MistakenListener", "org.bukkit.event.Listener");
        } finally {
            Bukkit.getLogger().removeHandler(capture);
            manager.unregister(module);
        }
    }

    @Test
    void invalidPlayerCacheRefusesBeforeModuleActivation() {
        var module = new AssemblyModule(folder);
        var activated = new AtomicBoolean();
        module.activate = () -> activated.set(true);
        module.product = new InvalidCacheProxy();
        assertThat(manager.register(module)).isFalse();
        assertThat(activated).isFalse();
    }

    @Test
    void invalidExternalPlayerCacheNamesAuthorClassNotProxy() {
        var plugin = MockBukkit.loadSimple(AssemblyPlugin.class);
        plugin.product = new InvalidCacheProxy();
        try {
            assertThat(catchThrowable(() -> UltiToolsAPI.connect(plugin)))
                    .hasCauseInstanceOf(PluginModuleException.class)
                    .hasRootCauseMessage("@PlayerCache field 'players' declared on "
                            + InvalidCache.class.getName() + " requests saveBeforeRemove = true, but bean "
                            + InvalidCache.class.getName() + " does not implement PlayerCacheSaver");
        } finally {
            UltiToolsAPI.disconnect(plugin);
        }
    }

    static class InvalidCache {
        @PlayerCache(saveBeforeRemove = true) Set<UUID> players = Set.of();
    }

    @ProxyOf(InvalidCache.class)
    static class InvalidCacheProxy extends InvalidCache {}

    @Test
    void connectFailureMessageIncludesOriginalDiagnosticFirstLine() {
        var plugin = MockBukkit.loadSimple(AssemblyPlugin.class);
        var failing = spy(manager);
        when(UltiTools.getInstance().getPluginManager()).thenReturn(failing);
        var diagnostic = new PluginModuleException(ErrorCode.INVALID_ARGUMENT, "first line\nprivate detail");
        doThrow(diagnostic).when(failing).registerExternal(any(), any());
        assertThat(catchThrowable(() -> UltiToolsAPI.connect(plugin)))
                .hasMessageContaining(ErrorCode.INVALID_ARGUMENT.getFormattedCode()).hasMessageContaining("first line")
                .hasMessageNotContaining("private detail").hasCause(diagnostic);
    }

    enum Stage { SCAN, ACTIVATION, COMMANDS, LISTENERS }

    @ParameterizedTest
    @EnumSource(Stage.class)
    void failedModuleAssemblyReleasesOwnedRegistrations(Stage stage) {
        var module = new AssemblyModule(folder);
        var failures = new IllegalStateException("injected " + stage);
        module.beforeConfigure = () -> {
            TabCompletionManager.getInstance().register(COMPLETER, context -> List.of());
            if (stage == Stage.SCAN) {
                throw failures;
            }
        };
        switch (stage) {
            case ACTIVATION -> module.activate = () -> { throw failures; };
            case COMMANDS -> doThrow(failures).when(commands).registerAll(module);
            case LISTENERS -> doThrow(failures).when(listeners).registerAll(module);
            default -> { }
        }

        assertThat(manager.register(module)).isFalse();
        assertThat(manager.findOwningPlugin(ENTITY)).isNull();
        assertThat(TabCompletionManager.getInstance().getCompleter(COMPLETER)).isNull();
    }

    @Test
    void duplicateBeanNameRefusesTheModuleAndLeavesNothingBehind() {
        var module = new DuplicateBeanModule(folder);
        var delivered = new AtomicBoolean();
        module.onAssembly = () -> {
            TabCompletionManager.getInstance().register(COMPLETER, context -> List.of());
            events.subscribe(CheckpointEvent.class, event -> delivered.set(true));
        };

        List<String> messages = new ArrayList<>();
        var capture = new Handler() {
            @Override public void publish(LogRecord record) { messages.add(record.getMessage()); }
            @Override public void flush() { /* Messages are captured immediately. */ }
            @Override public void close() { /* No external resources to release. */ }
        };
        Bukkit.getLogger().addHandler(capture);
        try {
            assertThat(manager.register(module)).isFalse();
        } finally {
            Bukkit.getLogger().removeHandler(capture);
        }
        assertThat(messages).filteredOn(line -> line.contains(ErrorCode.DUPLICATE_BEAN.getFormattedCode()))
                .singleElement().asString().contains(module.getPluginName(), "'shared'",
                        DuplicateBeanModule.Config.class.getName() + "#first()",
                        DuplicateBeanModule.Config.class.getName() + "#second()");

        assertThat(module.events).containsExactly("created", "started", "created", "stopped");
        assertThat(manager.getPluginList()).isEmpty();
        assertThat(manager.findOwningPlugin(ENTITY)).isNull();
        assertRefusedBeforeResourceRegistration(delivered);
        verify(commands, never()).registerAll(module);
        verify(listeners, never()).registerAll(module);

        var other = new AssemblyModule(folder);
        assertThat(manager.register(other)).isTrue();
        assertThat(manager.findOwningPlugin(ENTITY)).isEqualTo(other.getPluginName());
        manager.unregister(other);
    }

    @Test
    void duplicateBeanNameRefusesTheConnectionAndLeavesNothingBehind() {
        var plugin = MockBukkit.loadSimple(DuplicateBeanPlugin.class);
        var delivered = new AtomicBoolean();
        plugin.onAssembly = () -> {
            TabCompletionManager.getInstance().register(COMPLETER, context -> List.of());
            events.subscribe(CheckpointEvent.class, event -> delivered.set(true));
        };

        assertThatThrownBy(() -> UltiToolsAPI.connect(plugin, ENTITY))
                .hasMessageStartingWith("Failed to connect plugin DuplicateBeanPlugin to UltiTools: [ULTI-2004]")
                .hasMessageEndingWith("both use bean name 'shared'.")
                .hasMessageContaining(DuplicateBeanPlugin.Config.class.getName() + "#first()")
                .hasMessageContaining(DuplicateBeanPlugin.Config.class.getName() + "#second()");

        assertThat(plugin.events).containsExactly("created", "started", "created", "stopped");
        assertThat(UltiToolsAPI.isConnected(plugin)).isFalse();
        assertThat(manager.findOwningPlugin(ENTITY)).isNull();
        assertThat(manager.findScopeForDataFolder(plugin.getDataFolder())).isNull();
        assertRefusedBeforeResourceRegistration(delivered);
        verify(commands, never()).registerAllExternal(any());
        verify(listeners, never()).registerAllExternal(any());

        var other = MockBukkit.loadSimple(AssemblyPlugin.class);
        UltiToolsAPI.connect(other);
        assertThat(UltiToolsAPI.isConnected(other)).isTrue();
        UltiToolsAPI.disconnect(other);
    }

    private void assertRefusedBeforeResourceRegistration(AtomicBoolean delivered) {
        assertThat(TabCompletionManager.getInstance().getCompleter(COMPLETER)).isNull();
        events.publish(new CheckpointEvent());
        assertThat(delivered).isFalse();
        verify(tasks, never()).registerScheduledMethods(any(UltiToolsPlugin.class), any());
        verify(tasks, never()).registerScheduledMethods(any(ConfigOwner.class), any());
    }

    static Stream<Arguments> attachmentCheckpoints() {
        return Arrays.stream(HostAssembly.Step.values())
                .flatMap(step -> Stream.of(Arguments.of(step, false), Arguments.of(step, true)));
    }

    private static final class CheckpointEvent extends ModuleEvent {}

    @Test
    void disconnectReleasesNamedEventBusSubscriptionsMadeAfterConnecting() {
        var plugin = MockBukkit.loadSimple(AssemblyPlugin.class);
        var received = new AtomicBoolean();
        UltiToolsAPI.connect(plugin);
        try {
            events.subscribe(CheckpointEvent.class, EventPriority.NORMAL, false,
                    plugin.getName(), event -> received.set(true));
            events.publish(new CheckpointEvent());
            assertThat(received.getAndSet(false)).isTrue();
        } finally {
            UltiToolsAPI.disconnect(plugin);
        }
        events.publish(new CheckpointEvent());
        assertThat(received.get()).isFalse();
    }

    @Test
    void disconnectReleasesNamedEventBusSubscriptionMadeBeforeConnect() {
        var plugin = MockBukkit.loadSimple(AssemblyPlugin.class);
        var received = new AtomicBoolean();
        events.subscribe(CheckpointEvent.class, EventPriority.NORMAL, false,
                plugin.getName(), event -> received.set(true));

        UltiToolsAPI.connect(plugin);
        try {
            events.publish(new CheckpointEvent());
            assertThat(received.getAndSet(false)).isTrue();
        } finally {
            UltiToolsAPI.disconnect(plugin);
        }
        events.publish(new CheckpointEvent());
        assertThat(received.get()).as("subscription made before connect").isFalse();
    }

    @Test
    void disconnectReleasesNamedEventBusSubscriptionMadeDuringBeanDestruction() {
        var plugin = MockBukkit.loadSimple(AssemblyPlugin.class);
        var earlyDelivery = new AtomicBoolean();
        var lateDelivery = new AtomicBoolean();
        var destroyed = new AtomicBoolean();
        plugin.product = new DestructionHook(() -> {
            destroyed.set(true);
            events.publish(new CheckpointEvent());
            events.subscribe(CheckpointEvent.class, EventPriority.NORMAL, false,
                    plugin.getName(), event -> lateDelivery.set(true));
        });

        UltiToolsAPI.connect(plugin);
        try {
            events.subscribe(CheckpointEvent.class, EventPriority.NORMAL, false,
                    plugin.getName(), event -> earlyDelivery.set(true));
        } finally {
            UltiToolsAPI.disconnect(plugin);
        }
        assertThat(destroyed.get()).isTrue();
        assertThat(earlyDelivery.get()).as("EventBus cleanup precedes bean destruction").isFalse();
        events.publish(new CheckpointEvent());
        assertThat(lateDelivery.get()).as("subscription made during bean destruction").isFalse();
    }

    public record DestructionHook(Runnable onDestroy) {
        @PreDestroy
        public void destroy() {
            onDestroy.run();
        }
    }

    @Test
    void claimedDataFolderKeepsOnlyTheStillAttachedScopes() {
        var plugin = MockBukkit.loadSimple(AssemblyPlugin.class);
        var oldScope = DataScope.forExternal(plugin.getName(), plugin.getDataFolder(), Set.of());
        var newScope = DataScope.forExternal(plugin.getName(), plugin.getDataFolder(), Set.of());
        var oldLifetime = new RegistrationLedger();
        var newLifetime = new RegistrationLedger();
        var failure = new IllegalStateException("replacement failed");
        manager.registerExternalScope(plugin.getDataFolder(), oldScope, oldLifetime);
        manager.registerExternalScope(plugin.getDataFolder(), newScope, newLifetime);
        assertThat(manager.findScopeForDataFolder(plugin.getDataFolder())).isSameAs(newScope);

        newLifetime.unwind(failure);
        assertThat(manager.findScopeForDataFolder(plugin.getDataFolder())).isSameAs(oldScope);

        manager.registerExternalScope(plugin.getDataFolder(), newScope, newLifetime);
        oldLifetime.unwind(failure, new ArrayList<>());
        assertThat(manager.findScopeForDataFolder(plugin.getDataFolder())).isSameAs(newScope);
        newLifetime.unwind(failure);
        assertThat(manager.findScopeForDataFolder(plugin.getDataFolder())).isNull();
        assertThat(failure.getSuppressed()).isEmpty();
    }

    @Test
    void oldExternalTeardownKeepsSameNameReplacementRegistrations() {
        var framework = UltiTools.getInstance();
        CommandTestSupport.lifecycle(framework);
        var engine = new CommandEngine();
        when(framework.getCommandManager()).thenReturn(new CommandManager(engine));
        when(framework.getListenerManager()).thenReturn(new ListenerManager());
        var plugin = MockBukkit.loadSimple(AssemblyPlugin.class);
        when(framework.getPluginLoader()).thenReturn(plugin.getPluginLoader());
        var oldProbe = new ConnectionProbe("oldconnection");
        var replacement = new ExternalPluginAdapter(plugin);
        var newProbe = new ConnectionProbe("newconnection");
        plugin.product = oldProbe;
        UltiToolsAPI.connect(plugin);
        try {
            assertThat(engine.ownerByLabel("oldconnection")).isNotNull();
            var joined = new PlayerJoinEvent(mock(Player.class), Component.empty());
            Bukkit.getPluginManager().callEvent(joined);
            events.publish(new CheckpointEvent());
            assertThat(oldProbe.joins).isOne();
            assertThat(oldProbe.deliveries).isOne();

            doAnswer(call -> {
                plugin.product = newProbe;
                manager.registerExternal(replacement, new Class<?>[0]);
                return null;
            }).doNothing().when(tasks).cancelAll(externalOwnerOf(plugin));
            UltiToolsAPI.disconnect(plugin);

            Bukkit.getPluginManager().callEvent(joined);
            events.publish(new CheckpointEvent());
            assertThat(List.of(engine.ownerByLabel("oldconnection") == null, oldProbe.joins == 1,
                    oldProbe.deliveries == 1, engine.ownerByLabel("newconnection") != null,
                    newProbe.joins == 1, newProbe.deliveries == 1,
                    replacement.getDataScope() != null
                            && manager.findScopeForDataFolder(plugin.getDataFolder()) == replacement.getDataScope()))
                    .as("old command, listener and EventBus released; new command, listener, EventBus and folder retained")
                    .containsOnly(true);
        } finally {
            UltiToolsAPI.disconnect(plugin);
            manager.unregisterExternal(replacement);
        }
    }

    @Test
    @ExtendWith(CommandTestExtension.class)
    void parserComponentsServeOnlyTheirOwnerAndFollowAReconnect() throws Exception {
        var framework = UltiTools.getInstance();
        var lifecycle = CommandTestSupport.lifecycle(framework);
        when(framework.getCommandManager()).thenReturn(new CommandManager(new CommandEngine()));
        var shop = MockBukkit.loadSimple(ShopPlugin.class);
        var bank = new BankModule(folder);
        var source = CommandTestSupport.source(mock(CommandSender.class));
        assertThat(manager.register(bank)).isTrue();
        UltiToolsAPI.connect(shop);
        try {
            var dispatcher = lifecycle.fire().getDispatcher();
            dispatcher.execute("shop price gold", source);
            dispatcher.execute("shop unit Seconds", source);
            dispatcher.execute("bank open gold copper", source);
            assertThat(shop.received).containsExactly(new Currency("shop", "gold"), TimeUnit.SECONDS);
            assertThat(bank.received).containsExactly(new Currency("bank", "gold"), new Currency("bank", "copper"));

            UltiToolsAPI.disconnect(shop);
            shop.stocked = List.of("emerald");
            shop.received.clear();
            UltiToolsAPI.connect(shop);

            // No new commands event: Paper still holds the nodes of the first connection.
            assertThat(CommandTestSupport.clientSuggestions(dispatcher, "shop price ", source)).containsExactly("emerald");
            dispatcher.execute("shop price emerald", source);
            assertThat(shop.received).containsExactly(new Currency("shop", "emerald"));
        } finally {
            UltiToolsAPI.disconnect(shop);
            manager.unregister(bank);
        }
    }

    @EventListener
    public static class ConnectionProbe implements Listener, BrigadierCommand {
        private final String label;
        private int deliveries;
        private int joins;

        ConnectionProbe(String label) {
            this.label = label;
        }

        @Override
        public LiteralCommandNode<CommandSourceStack> node() {
            return LiteralArgumentBuilder.<CommandSourceStack>literal(label).executes(context -> 1).build();
        }

        @EventHandler
        public void onJoin(PlayerJoinEvent event) { joins++; }

        @ModuleEventHandler
        public void onCheckpoint(CheckpointEvent event) { deliveries++; }
    }

    @ParameterizedTest
    @MethodSource("attachmentCheckpoints")
    void rollbackAfterEverySharedAssemblyStep(HostAssembly.Step failedStep, boolean module) throws Exception {
        var fixture = module ? null : MockBukkit.loadSimple(AssemblyPlugin.class);
        var adapter = module ? null : new ExternalPluginAdapter(fixture);
        var modulePlugin = module ? new AssemblyModule(folder) : null;
        var configManager = new ConfigManager();
        when(UltiTools.getInstance().getConfigManager()).thenReturn(configManager);
        var owner = module ? UltiToolsPlugin.configOwner(modulePlugin)
                : ConfigOwnerStubs.plugin(adapter, adapter.getPluginName(), adapter.getDataFolder().toPath());
        if (module) {
            configManager.register(modulePlugin, new CheckpointConfig());
        }
        var context = spy(new SimpleContainer());
        PluginHost host = module ? new ModuleHost(manager, modulePlugin, AssemblyModule.class, AssemblyModule.class.getClassLoader())
                : new ExternalHost(manager, adapter, new Class<?>[]{ENTITY});
        String responderType = "host-assembly-test.response";
        var eventReceived = new AtomicBoolean();
        Runnable configure = () -> {
            TabCompletionManager.getInstance().register(COMPLETER, completion -> List.of());
            events.subscribe(CheckpointEvent.class, event -> eventReceived.set(true));
            responders.registerResponder(responderType, request -> CompletableFuture.completedFuture(request), host.name());
            events.publish(new CheckpointEvent());
            assertThat(eventReceived.getAndSet(false)).isTrue();
            assertThat(responders.hasResponder(responderType)).isTrue();
        };
        if (module) {
            modulePlugin.configure = configure;
        } else {
            fixture.configure = configure;
        }
        var failure = new IllegalStateException("injected after " + failedStep);
        var assembly = new HostAssembly(host, context, step -> {
            if (step == failedStep) {
                if (step.compareTo(HostAssembly.Step.BEFORE_SCAN) >= 0) {
                    assertThat(configManager.getAllConfigEntitiesForOwner(owner)).containsKey("checkpoint.yml");
                }
                throw failure;
            }
        });

        assertThat(catchThrowable(assembly::attach)).isSameAs(failure);
        assertThat(configManager.getAllConfigEntitiesForOwner(owner)).isNull();
        verify(context).close();
        assertThat(context.getSingletonValues()).isEmpty();
        assertThat(manager.findOwningPlugin(ENTITY)).isNull();
        assertThat(TabCompletionManager.getInstance().getCompleter(COMPLETER)).isNull();
        events.publish(new CheckpointEvent());
        assertThat(eventReceived).isFalse();
        assertThat(responders.hasResponder(responderType)).isFalse();
        assertThat(manager.getPluginList()).isEmpty();
        assertThat(manager.getConnectedExternalScanPackages()).isEmpty();
        assertResourceRollback(failedStep, modulePlugin, adapter, module ? modulePlugin.product : fixture.product);
        assertScopeRollback(modulePlugin, adapter);
    }

    private void assertScopeRollback(AssemblyModule modulePlugin, ExternalPluginAdapter adapter) throws Exception {
        if (modulePlugin != null) {
            var dataScope = UltiToolsPlugin.class.getDeclaredField("dataScope");
            dataScope.setAccessible(true);
            assertThat(dataScope.get(modulePlugin)).isNull();
        } else {
            assertThat(adapter.getDataScope()).isNull();
            assertThat(adapter.getContext()).isNull();
            assertThat(manager.findScopeForDataFolder(adapter.getDataFolder())).isNull();
        }
    }

    private void assertResourceRollback(HostAssembly.Step failedStep, AssemblyModule module,
            ExternalPluginAdapter adapter, Object product) {
        Object ownerToken = module != null ? module : adapter;
        if (failedStep.compareTo(HostAssembly.Step.HOST_SERVICES) >= 0) {
            verify(tasks).cancelAll(ownerToken);
        } else {
            verify(tasks, never()).cancelAll(ownerToken);
        }
        if (failedStep.compareTo(HostAssembly.Step.TASKS) >= 0) {
            if (module != null) {
                verify(tasks).registerScheduledMethods(module, product);
            } else {
                verify(tasks).registerScheduledMethods(argThat((ConfigOwner owner) -> owner.key() == adapter), eq(product));
            }
        }
        if (failedStep.compareTo(HostAssembly.Step.CACHES) >= 0) {
            verify(caches).registerBean(product);
            verify(caches).unregisterBean(product);
        }
        if (failedStep.compareTo(HostAssembly.Step.COMMANDS) >= 0) {
            if (module != null) {
                verify(commands).registerAll(module);
                verify(commands).unregisterAll(module);
            } else {
                verify(commands).registerAllExternal(adapter);
                verify(commands).unregisterExternalOwner(adapter);
            }
        }
        if (failedStep.compareTo(HostAssembly.Step.LISTENERS) >= 0) {
            if (module != null) {
                verify(listeners).registerAll(module);
                verify(listeners).unregisterAll(module);
            } else {
                verify(listeners).registerAllExternal(adapter);
                verify(listeners).unregisterExternalOwner(adapter);
            }
        }
    }

    @Test
    void reloadHooksRunOnBeansAndNotOnTheMainClass() {
        var module = new MainHookModule(folder);
        assertThat(manager.register(module)).isTrue();

        module.reloadSelf();

        assertThat(module.calls).containsExactly("bean", "main");
    }

    @Test
    void bothHostKindsProvidePlaceholdersUntilTheyAreGone() throws Exception {
        MockBukkit.createMockPlugin("PlaceholderAPI");
        try (var papi = new PlaceholderApiStandIn(folder.toFile())) {
            var module = new ShopModule(folder);
            var plugin = MockBukkit.loadSimple(com.ultikits.testfixtures.placeholders.external.ShopPlugin.class);
            assertThat(manager.register(module)).isTrue();
            UltiToolsAPI.connect(plugin);
            String text = "%shopmodule_coins% %shopplugin_coins%";
            assertThat(papi.show(null, text)).isEqualTo("1200 1200");

            var whenTasksStop = new ArrayList<String>();
            doAnswer(call -> whenTasksStop.add(papi.show(null, text))).when(tasks).cancelAll((Object) any());
            manager.unregister(module);
            UltiToolsAPI.disconnect(plugin);

            assertThat(whenTasksStop).containsExactly("%shopmodule_coins% 1200", text);
            assertThat(papi.registry.getExpansions()).isEmpty();
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void placeholdersAreWithdrawnWhenALaterStepFails(boolean moduleHost) {
        MockBukkit.createMockPlugin("PlaceholderAPI");
        try (var papi = new PlaceholderApiStandIn(folder.toFile())) {
            PluginHost host = moduleHost
                    ? new ModuleHost(manager, new ShopModule(folder), ShopModule.class, ShopModule.class.getClassLoader())
                    : new ExternalHost(manager, new ExternalPluginAdapter(MockBukkit.loadSimple(
                            com.ultikits.testfixtures.placeholders.external.ShopPlugin.class)), new Class<?>[0]);
            var registered = new ArrayList<Integer>();
            var failure = new IllegalStateException("after registration");
            var assembly = new HostAssembly(host, new SimpleContainer(), step -> {
                registered.add(papi.registry.getExpansions().size());
                if (step == HostAssembly.Step.PLACEHOLDERS) {
                    throw failure;
                }
            });
            assertThat(catchThrowable(assembly::attach)).isSameAs(failure);
            assertThat(registered.getLast()).isEqualTo(1);
            assertThat(registered.subList(0, registered.size() - 1)).containsOnly(0);
            assertThat(papi.registry.getExpansions()).isEmpty();
        }
    }

    /** Without PlaceholderAPI, so that the author sees the mistake on any server. */
    @Test
    void aPlaceholderOnTheMainClassRefusesBothHostKinds() {
        var plugin = MockBukkit.loadSimple(MainPlaceholderPlugin.class);
        assertThatThrownBy(() -> UltiToolsAPI.connect(plugin)).hasStackTraceContaining(
                "@Placeholder method 'coins' on " + MainPlaceholderPlugin.class.getName() + " is on the main class");
        var host = new ModuleHost(manager, new MainPlaceholderModule(folder), MainPlaceholderModule.class,
                MainPlaceholderModule.class.getClassLoader());
        assertThatThrownBy(() -> new HostAssembly(host, new SimpleContainer()).assemble())
                .isInstanceOf(PluginModuleException.class).hasMessageContaining(
                        "@Placeholder method 'coins' on " + MainPlaceholderModule.class.getName() + " is on the main class");
    }

    private static ExternalPluginAdapter externalOwnerOf(JavaPlugin plugin) {
        return argThat(adapter -> adapter.getJavaPlugin().equals(plugin));
    }
}
