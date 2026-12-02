package com.ultikits.ultitools.manager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.ultikits.testfixtures.externalscan.ScanLifecyclePlugin;
import com.ultikits.testfixtures.externalunwind.UnwindOwnedEntity;
import com.ultikits.testfixtures.hostassembly.external.AssemblyPlugin;
import com.ultikits.testfixtures.hostassembly.module.AssemblyModule;
import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.annotations.EventListener;
import com.ultikits.ultitools.annotations.PlayerCache;
import com.ultikits.ultitools.aop.ProxyOf;
import com.ultikits.ultitools.api.ExternalPluginAdapter;
import com.ultikits.ultitools.api.UltiToolsAPI;
import com.ultikits.ultitools.commands.tabcomplete.TabCompletionManager;
import com.ultikits.ultitools.context.SimpleContainer;
import com.ultikits.ultitools.events.EventBus;
import com.ultikits.ultitools.events.ModuleEvent;
import com.ultikits.ultitools.exceptions.ErrorCode;
import com.ultikits.ultitools.exceptions.PluginModuleException;
import com.ultikits.ultitools.interfaces.DataStore;
import com.ultikits.ultitools.scheduling.Scheduler;
import com.ultikits.ultitools.utils.MockBukkitHelper;
import com.ultikits.ultitools.utils.TestHelper;
import com.ultikits.ultitools.websocket.PanelResponderRegistry;
import java.lang.reflect.Field;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.Arrays;
import java.util.stream.Stream;
import org.bukkit.Bukkit;
import org.bukkit.Server;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.TabCompleter;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.plugin.PluginDescriptionFile;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockito.MockedStatic;

@SuppressWarnings("PMD.AvoidAccessibilityAlteration")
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
        when(tasks.schedulerFor(any())).thenReturn(mock(Scheduler.class));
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
        events.shutdown();
        responders.shutdown();
        frameworkStatic.close();
        Field singleton = UltiTools.class.getDeclaredField("ultiTools");
        singleton.setAccessible(true);
        singleton.set(null, null);
        MockBukkitHelper.safeUnmock();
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
            assertThat(refusal.get()).hasCauseInstanceOf(PluginModuleException.class);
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
        @EventHandler public void onJoin(PlayerJoinEvent event) {}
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
        doThrow(diagnostic).when(failing).registerExternal(org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any());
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

    static Stream<Arguments> attachmentCheckpoints() {
        return Arrays.stream(HostAssembly.Step.values())
                .flatMap(step -> Stream.of(Arguments.of(step, false), Arguments.of(step, true)));
    }

    private static final class CheckpointEvent extends ModuleEvent {}

    @ParameterizedTest
    @MethodSource("attachmentCheckpoints")
    void rollbackAfterEverySharedAssemblyStep(HostAssembly.Step failedStep, boolean module) throws Exception {
        var fixture = module ? null : MockBukkit.loadSimple(AssemblyPlugin.class);
        var adapter = module ? null : new ExternalPluginAdapter(fixture);
        var modulePlugin = module ? new AssemblyModule(folder) : null;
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
                throw failure;
            }
        });

        assertThat(catchThrowable(assembly::attach)).isSameAs(failure);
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
        if (module) {
            var dataScope = UltiToolsPlugin.class.getDeclaredField("dataScope");
            dataScope.setAccessible(true);
            assertThat(dataScope.get(modulePlugin)).isNull();
        } else {
            assertThat(adapter.getDataScope()).isNull();
            assertThat(adapter.getContext()).isNull();
            assertThat(manager.findScopeForDataFolder(fixture.getDataFolder())).isNull();
        }
    }

    private void assertResourceRollback(HostAssembly.Step failedStep, AssemblyModule module,
            ExternalPluginAdapter adapter, Object product) {
        if (failedStep.compareTo(HostAssembly.Step.TASKS) >= 0) {
            if (module != null) {
                verify(tasks).registerScheduledMethods(module, product);
                verify(tasks).cancelAll(module);
            } else {
                verify(tasks).registerScheduledMethodsExternal(adapter.getPluginName(), product);
                verify(tasks).cancelAllExternal(adapter.getPluginName());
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
                verify(commands).unregisterAllExternal(adapter.getPluginName());
            }
        }
        if (failedStep.compareTo(HostAssembly.Step.LISTENERS) >= 0) {
            if (module != null) {
                verify(listeners).registerAll(module);
                verify(listeners).unregisterAll(module);
            } else {
                verify(listeners).registerAllExternal(adapter);
                verify(listeners).unregisterAllExternal(adapter.getPluginName());
            }
        }
    }
}
