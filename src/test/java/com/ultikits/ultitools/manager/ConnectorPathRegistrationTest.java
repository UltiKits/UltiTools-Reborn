package com.ultikits.ultitools.manager;

import com.ultikits.ultitools.abstracts.command.CommandTestExtension;
import org.junit.jupiter.api.extension.ExtendWith;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.File;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import com.ultikits.ultitools.command.engine.CommandTestSupport.CommandsEvent;
import com.ultikits.ultitools.command.engine.CommandTestSupport.PluginLifecycle;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockExpEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockbukkit.mockbukkit.MockBukkit;
import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.command.engine.CommandTestSupport;
import com.ultikits.ultitools.events.EventBus;
import com.ultikits.ultitools.events.EventPriority;
import com.ultikits.ultitools.events.ModuleEvent;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.abstracts.command.BaseCommandExecutor;
import com.ultikits.ultitools.annotations.UltiToolsModule;
import com.ultikits.ultitools.annotations.command.CmdExecutor;
import com.ultikits.ultitools.command.engine.RecordingCommands;
import com.ultikits.ultitools.context.SimpleContainer;
import com.ultikits.ultitools.utils.MockBukkitHelper;
import com.ultikits.ultitools.utils.TestHelper;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import io.papermc.paper.plugin.lifecycle.event.handler.LifecycleEventHandler;
import io.papermc.paper.plugin.lifecycle.event.registrar.ReloadableRegistrarEvent;
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;

/** Real connector -> manager -> lifecycle registrar regression; no legacy Bukkit executor cast. */
@Timeout(value = 30, unit = TimeUnit.SECONDS)
@ExtendWith(CommandTestExtension.class)
@ExtendWith(TestHelper.UltiToolsStateExtension.class)
class ConnectorPathRegistrationTest {
    private static final String LABEL = "connectorpathbasecmd";
    private PluginManager pluginManager;
    private final AtomicReference<LifecycleEventHandler<ReloadableRegistrarEvent<Commands>>> handler = new AtomicReference<>();

    @UltiToolsModule(scanBasePackages = "example.connector.empty")
    abstract static class ModuleFixture extends UltiToolsPlugin { /* Mock module identity. */ }
    @CmdExecutor(alias = LABEL, permission = "test.connectorpath.base")
    static class BaseCommandFixture extends BaseCommandExecutor {
        @Override protected void handleHelp(CommandSender sender) { sender.sendMessage("base command help"); }
    }

    @BeforeEach void setUp() {
        MockBukkitHelper.ensureCleanState();
        MockBukkit.mock();
        pluginManager = new PluginManager();
        PluginLifecycle lifecycle = mock(PluginLifecycle.class);
        doAnswer(call -> {
            handler.set(call.getArgument(1));
            return null;
        }).when(lifecycle).registerEventHandler(eq(LifecycleEvents.COMMANDS), any());
        CommandManager manager = new CommandManager();
        TestHelper.mockUltiToolsInstance(plugin -> {
            ModuleRegistrationFixture.framework(plugin, new java.io.File("."));
            when(plugin.getCommandManager()).thenReturn(manager);
            when(plugin.getListenerManager()).thenReturn(mock(ListenerManager.class));
            when(plugin.getLifecycleManager()).thenReturn(lifecycle);
        });
    }

    @AfterEach void tearDown() { MockBukkitHelper.safeUnmock(); }

    @Test void aBaseCommandRegistersThroughTheConnectorAndExecutesAfterTheCommandsEvent() throws Exception {
        UltiToolsPlugin module = module();
        ModuleRegistrationFixture.configureContainer(module,
                context -> context.registerSingleton("command", new BaseCommandFixture()));
        assertDoesNotThrow(() -> register(module));
        var commands = fireCommands();
        assertThat(commands.getDispatcher().getRoot().getChild(LABEL)).isNotNull();
        var sender = mock(CommandSender.class);
        when(sender.hasPermission("test.connectorpath.base")).thenReturn(true);
        var source = mock(CommandSourceStack.class);
        when(source.getSender()).thenReturn(sender);
        assertThat(commands.getDispatcher().execute(LABEL + " help", source)).isEqualTo(1);
        verify(sender).sendMessage("base command help");
    }

    @Test void anEmptyContainerRegistersNothingWithoutThrowing() {
        assertDoesNotThrow(() -> register(module()));
        assertThat(handler.get()).isNull();
    }

    @UltiToolsModule(scanBasePackages = "example.connector.empty", config = false)
    static class VersionedModule extends UltiToolsPlugin {
        private boolean activated;

        VersionedModule(String version, File folder) {
            super("Versioned", version, List.of(), List.of(), 760, VersionedModule.class.getName(), folder.getPath());
        }

        @Override public boolean registerSelf() {
            activated = true;
            getBeanRegistry().registerSingleton("command", new BaseCommandFixture());
            return true;
        }
    }

    @UltiToolsModule(scanBasePackages = "example.connector.empty", config = false)
    static class ConnectorModule extends UltiToolsPlugin {
        ConnectorModule(String main, File folder) {
            super("Connector", "1.0.0", List.of(), List.of(), 760, main, folder.getPath());
        }
    }

    // Value equality must not turn cleanup of one copy into cleanup of the other.
    public record ManualListener() implements Listener {
        @EventHandler public void onExp(BlockExpEvent event) { event.setExpToDrop(2); }
    }

    @UltiToolsModule(scanBasePackages = "example.connector.empty", config = false,
            cmdExecutor = false, eventListener = false)
    static class ManualModule extends UltiToolsPlugin {
        final ManualListener listener = new ManualListener();
        final String label;
        final boolean failByThrowing;
        boolean registered;
        int unloads;

        ManualModule(String version, String label, boolean failByThrowing, File folder) {
            super("Manual", version, List.of(), List.of(), 760, ManualModule.class.getName(), folder.getPath());
            this.label = label;
            this.failByThrowing = failByThrowing;
        }

        void registerBindings() {
            getBeanRegistry().registerSingleton("command", new BaseCommandFixture());
            getBeanRegistry().registerSingleton("listener", listener);
            getCommandManager().register(this, BaseCommandFixture.class, "test.manual", "Probe", label, label + "alias");
            getListenerManager().register(this, ManualListener.class);
            registered = getCommandManager().getPluginByLabel(label) == this
                    && getCommandManager().getPluginByLabel(label + "alias") == this && listening();
        }

        @Override public boolean registerSelf() {
            registerBindings();
            if (!label.equals("live") && getCommandManager().getPluginByLabel("live") != null) {
                getCommandManager().register(this, BaseCommandFixture.class, "test.manual", "Conflict", "live");
            }
            if (failByThrowing) throw new IllegalStateException("manual registration failed");
            return label.equals("live");
        }

        boolean listening() {
            return java.util.Arrays.stream(BlockExpEvent.getHandlerList().getRegisteredListeners())
                    .anyMatch(entry -> entry.getListener() == listener);
        }

        @Override protected void onUnregister() { unloads++; }
        @Override public boolean equals(Object other) { return other instanceof ManualModule; }
        @Override public int hashCode() { return ManualModule.class.hashCode(); }
    }

    @Test
    void assemblyFailureReleasesManualRegistrationsBeforeActivation(@TempDir File folder) {
        var framework = UltiTools.getInstance();
        var loader = MockBukkit.createMockPlugin().getPluginLoader();
        when(framework.getPluginLoader()).thenReturn(loader);
        when(framework.getListenerManager()).thenReturn(new ListenerManager());
        var commands = framework.getCommandManager();
        var incoming = new ManualModule("1.0.0", "early", false, folder) {
            @Override public void setContext(SimpleContainer context) {
                super.setContext(context);
                if (context == null) return;
                registerBindings();
                throw new IllegalStateException("assembly failed");
            }
        };
        try {
            assertThat(ModuleRegistrationFixture.register(pluginManager, incoming)).isFalse();
            assertThat(incoming.registered).isTrue();
            assertAll(() -> assertThat(incoming.unloads).isZero(),
                    () -> assertThat(commands.getPluginByLabel("early")).isNull(),
                    () -> assertThat(commands.getPluginByLabel("earlyalias")).isNull(),
                    () -> assertThat(incoming.listening()).isFalse());
        } finally {
            BlockExpEvent.getHandlerList().unregister(incoming.listener);
            commands.close();
        }
    }

    @ParameterizedTest
    @CsvSource({"false,false", "false,true", "true,false", "true,true"})
    void failedActivationReleasesOnlyItsManualRegistrations(
            boolean replacing, boolean throwing, @TempDir File folder) {
        var framework = UltiTools.getInstance();
        var loader = MockBukkit.createMockPlugin().getPluginLoader();
        when(framework.getPluginLoader()).thenReturn(loader);
        when(framework.getConfigManager()).thenReturn(mock(ConfigManager.class));
        when(framework.getListenerManager()).thenReturn(new ListenerManager());
        var commands = framework.getCommandManager();
        var live = new ManualModule("1.0.0", "live", false, folder);
        var incoming = new ManualModule("2.0.0", "rejected", throwing, folder);
        try {
            if (replacing) {
                register(live);
                assertThat(live.registered).isTrue();
            }
            assertThat(ModuleRegistrationFixture.register(pluginManager, incoming)).isFalse();
            assertThat(incoming.registered).as("both registrations were live inside registerSelf").isTrue();
            assertAll(
                    () -> assertThat(incoming.unloads).isZero(),
                    () -> assertThat(commands.getPluginByLabel("rejected")).isNull(),
                    () -> assertThat(commands.getPluginByLabel("rejectedalias")).isNull(),
                    () -> assertThat(incoming.listening()).isFalse(),
                    () -> assertThat(live.unloads).isZero(),
                    () -> assertThat(commands.getPluginByLabel("live")).isSameAs(replacing ? live : null),
                    () -> assertThat(live.listening()).isEqualTo(replacing));
            if (replacing) {
                assertThat(pluginManager.getPluginList()).singleElement().isSameAs(live);
            } else {
                assertThat(pluginManager.getPluginList()).isEmpty();
            }
        } finally {
            if (replacing) pluginManager.unregister(live);
            BlockExpEvent.getHandlerList().unregister(incoming.listener);
            commands.close();
        }
    }

    @Test
    void failedHookLeavesAnExistingRegistrationOfTheSameListenerIntact(@TempDir File folder) throws java.io.IOException {
        var framework = UltiTools.getInstance();
        var loader = MockBukkit.createMockPlugin().getPluginLoader();
        when(framework.getPluginLoader()).thenReturn(loader);
        when(framework.getConfigManager()).thenReturn(mock(ConfigManager.class));
        when(framework.getListenerManager()).thenReturn(new ListenerManager());
        var incoming = new ManualModule("2.0.0", "rejected", false, folder);
        var owner = module();
        ModuleRegistrationFixture.configureContainer(owner,
                context -> context.registerSingleton("shared", incoming.listener));
        register(owner);
        var listeners = framework.getListenerManager();
        listeners.register(owner, ManualListener.class);
        var handlers = BlockExpEvent.getHandlerList();
        var original = java.util.Arrays.stream(handlers.getRegisteredListeners())
                .filter(entry -> entry.getListener() == incoming.listener).findFirst().orElseThrow();
        try {
            assertThat(ModuleRegistrationFixture.register(pluginManager, incoming)).isFalse();
            assertThat(incoming.registered).isTrue();
            assertThat(handlers.getRegisteredListeners()).filteredOn(entry -> entry.getListener() == incoming.listener)
                    .containsExactly(original);
        } finally {
            listeners.unregisterAll(owner);
            pluginManager.unregister(owner);
            framework.getCommandManager().close();
        }
        assertThat(incoming.listening()).isFalse();
    }

    @Test void declaredMainTakesPrecedenceOverDifferentImplementationClasses(@TempDir File folder) {
        when(UltiTools.getInstance().getConfigManager()).thenReturn(mock(ConfigManager.class));
        var live = new VersionedModule("1.0.0", folder);
        register(live);
        var incoming = new ConnectorModule(live.getMainClass(), folder);
        assertThat(ModuleRegistrationFixture.register(pluginManager, incoming)).isFalse();
        assertThat(incoming.getBeanRegistry()).isNull();
        assertThat(pluginManager.getPluginList()).containsExactly(live);
    }

    @Test void nullConnectorMainDoesNotBlockUnrelatedRegistrations(@TempDir File folder) {
        when(UltiTools.getInstance().getConfigManager()).thenReturn(mock(ConfigManager.class));
        var first = new ConnectorModule(null, folder);
        var other = new VersionedModule("1.0.0", folder);
        register(first);
        assertThat(first.getMainClass()).isNull();
        register(other);
        assertThat(ModuleRegistrationFixture.register(pluginManager, new ConnectorModule(null, folder))).isFalse();
        assertThat(pluginManager.getPluginList()).containsExactly(first, other);
    }

    @Test void refusingTheLiveInstanceDoesNotReleaseItsConfiguration(@TempDir File folder) {
        var configs = mock(ConfigManager.class);
        when(UltiTools.getInstance().getConfigManager()).thenReturn(configs);
        var live = new VersionedModule("1.0.0", folder);
        register(live);
        assertThat(ModuleRegistrationFixture.register(pluginManager, live)).isFalse();
        assertThat(pluginManager.getPluginList()).containsExactly(live);
        verify(configs, never()).unregisterAll(live);
    }

    @ParameterizedTest
    @CsvSource(nullValues = "null", value = {
            "2.0.0, 1.0.0, a newer copy",
            "1.0.0, 1.0.0, the same version",
            "1.0.0, v1.0, the same version",
            "1.0.0, null, missing version",
            "null, 1.0.0, missing version",
            "null, null, missing version"
    })
    void refusesReplacementBeforeAssemblyAndKeepsLiveRegistrations(
            String current, String candidate, String reason, @TempDir File folder) throws Exception {
        var framework = UltiTools.getInstance();
        var events = new EventBus();
        when(framework.getEventBus()).thenReturn(events);
        when(framework.getConfigManager()).thenReturn(mock(ConfigManager.class));
        var original = new VersionedModule(current, folder);
        var messages = new ArrayList<String>();
        Handler capture = new Handler() {
            @Override public void publish(LogRecord record) { messages.add(record.getMessage()); }
            @Override public void flush() { /* Messages are captured immediately. */ }
            @Override public void close() { /* No external resources to release. */ }
        };
        Bukkit.getLogger().addHandler(capture);
        try {
            register(original);
            var dispatcher = fireCommands().getDispatcher();
            var subscription = events.subscribe(ModuleEvent.class, EventPriority.NORMAL,
                    false, original.getPluginName(), original, event -> { });
            var incoming = new VersionedModule(candidate, folder);
            messages.clear();
            assertThat(ModuleRegistrationFixture.register(pluginManager, incoming)).as(messages.toString()).isFalse();
            assertThat(incoming.getBeanRegistry()).isNull();
            assertThat(incoming.activated).isFalse();
            assertThat(pluginManager.getPluginList()).containsExactly(original);
            verify(framework.getConfigManager()).unregisterAll(incoming);
            verify(framework.getConfigManager(), never()).unregisterAll(original);
            assertThat(original.activated).isTrue();
            assertThat(subscription.isActive()).isTrue();
            assertThat(framework.getCommandManager().getPluginByLabel(LABEL)).isSameAs(original);
            var sender = mock(CommandSender.class);
            when(sender.hasPermission("test.connectorpath.base")).thenReturn(true);
            assertThat(dispatcher.execute(LABEL + " help", CommandTestSupport.source(sender))).isEqualTo(1);
            verify(sender).sendMessage("base command help");
            assertThat(messages).noneMatch(message -> message.contains("ULTI-4017"));
            assertThat(messages).filteredOn(message -> message.contains("ULTI-6021"))
                    .singleElement().asString().contains("Versioned", reason, "strictly higher");
        } finally {
            Bukkit.getLogger().removeHandler(capture);
            events.shutdown();
            framework.getCommandManager().close();
        }
    }

    private UltiToolsPlugin module() throws java.io.IOException {
        var module = mock(ModuleFixture.class);
        ModuleRegistrationFixture.configureContainer(module, context -> { /* No user beans by default. */ });
        when(module.getPluginName()).thenReturn("module");
        when(module.registerSelf()).thenReturn(true);
        return module;
    }

    private void register(UltiToolsPlugin module) {
        assertThat(ModuleRegistrationFixture.register(pluginManager, module)).isTrue();
    }

    private RecordingCommands fireCommands() {
        assertThat(handler.get()).isNotNull();
        var commands = new RecordingCommands();
        CommandsEvent event = mock(CommandsEvent.class);
        when(event.registrar()).thenReturn(commands);
        handler.get().run(event);
        return commands;
    }
}
