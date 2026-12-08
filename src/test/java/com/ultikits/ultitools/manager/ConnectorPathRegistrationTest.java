package com.ultikits.ultitools.manager;

import com.ultikits.ultitools.abstracts.command.CommandTestExtension;
import org.junit.jupiter.api.extension.ExtendWith;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import com.ultikits.ultitools.command.engine.CommandTestSupport.CommandsEvent;
import com.ultikits.ultitools.command.engine.CommandTestSupport.PluginLifecycle;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.bukkit.command.CommandSender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.mockbukkit.mockbukkit.MockBukkit;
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
