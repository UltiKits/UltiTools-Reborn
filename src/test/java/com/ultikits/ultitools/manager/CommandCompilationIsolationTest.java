package com.ultikits.ultitools.manager;

import static com.ultikits.ultitools.exceptions.DiagnosticAssertions.assertSingleLineDiagnostic;
import static com.ultikits.ultitools.exceptions.ErrorCode.*;

import com.ultikits.ultitools.abstracts.command.CommandTestExtension;
import org.junit.jupiter.api.extension.ExtendWith;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.abstracts.command.BaseCommandExecutor;
import com.ultikits.ultitools.annotations.EnableAutoRegister;
import com.ultikits.ultitools.annotations.command.CmdExecutor;
import com.ultikits.ultitools.annotations.command.CmdMapping;
import com.ultikits.ultitools.annotations.command.CmdParam;
import com.ultikits.ultitools.command.engine.CommandCompilationException;
import com.ultikits.ultitools.command.engine.CommandTestSupport;
import com.ultikits.ultitools.context.SimpleContainer;
import com.ultikits.ultitools.events.EventBus;
import com.ultikits.ultitools.utils.MockBukkitHelper;
import com.ultikits.ultitools.utils.TestHelper;

@ExtendWith(CommandTestExtension.class)
@ExtendWith(TestHelper.UltiToolsStateExtension.class)
class CommandCompilationIsolationTest {
    @BeforeEach void setUp() {
        MockBukkitHelper.ensureCleanState();
        MockBukkit.mock();
    }

    @AfterEach void tearDown() { MockBukkitHelper.safeUnmock(); }

    @Test void rejectedExecutorRollsBackOnlyItsModuleAndReportsAnActionableSevere() throws Throwable {
        CommandManager commands = new CommandManager();
        ListenerManager listeners = mock(ListenerManager.class);
        var framework = TestHelper.mockUltiToolsInstance(plugin -> {
            ModuleRegistrationFixture.framework(plugin, new java.io.File("."));
            when(plugin.getCommandManager()).thenReturn(commands);
            when(plugin.getListenerManager()).thenReturn(listeners);
            when(plugin.getEventBus()).thenReturn(mock(EventBus.class));
        });
        var lifecycle = CommandTestSupport.lifecycle(framework);
        var manager = new PluginManager();
        Module failed = module("rejected-module", null);
        ModuleRegistrationFixture.configureContainer(failed, context -> {
            context.registerSingleton("first", new Earlier());
            context.registerSingleton("rejected", new Rejected());
        });
        Module good = module("good-module", new SimpleContainer());
        List<LogRecord> records = new ArrayList<>();
        Handler capture = new Handler() {
            @Override public void publish(LogRecord record) { records.add(record); }
            @Override public void flush() { /* In-memory handler. */ }
            @Override public void close() { /* In-memory handler. */ }
        };
        Bukkit.getLogger().addHandler(capture);
        try {
            assertThat(ModuleRegistrationFixture.register(manager, failed)).isFalse();
            assertThat(ModuleRegistrationFixture.register(manager, good)).isTrue();
            commands.registerCoreCommand(new Earlier());
            assertThat(manager.getPluginList()).contains(good).doesNotContain(failed);
            assertThat(commands.getPluginByLabel("rejected")).isNull();
            assertThat(commands.getPluginByLabel("earlier")).isNull();
            assertThat(failed.getContext().getSingletonValues()).isEmpty();
            verify(listeners).unregisterAll(failed);
            var registered = lifecycle.fire();
            assertThat(registered.getDispatcher().getRoot().getChild("rejected")).isNull();
            assertThat(registered.getDispatcher().getRoot().getChild("earlier")).isNotNull();
            assertThat(records.stream().filter(record -> record.getLevel() == Level.SEVERE).map(LogRecord::getMessage))
                    .singleElement().satisfies(message -> assertSingleLineDiagnostic(message, COMMAND_MAPPING_NODE_CONFLICT,
                            "rejected-module", Rejected.class.getName(), "tp <", "competing"));
        } finally {
            Bukkit.getLogger().removeHandler(capture);
            commands.close();
        }
    }

    @Test void frameworkCoreCompilationFailureRemainsAHardFailure() {
        var framework = TestHelper.mockUltiToolsInstance();
        CommandTestSupport.lifecycle(framework);
        assertThatThrownBy(() -> new CommandManager().registerCoreCommand(new Rejected()))
                .isInstanceOf(CommandCompilationException.class);
    }

    @Test void ownedCompilationExceptionCarriesTheSpecificCodeAndCause() throws Exception {
        var commands = new CommandManager();
        var framework = TestHelper.mockUltiToolsInstance();
        CommandTestSupport.lifecycle(framework);
        var context = new SimpleContainer();
        context.registerSingleton("rejected", new Rejected());
        try {
            var failure = org.junit.jupiter.api.Assertions.assertThrows(
                    com.ultikits.ultitools.exceptions.PluginModuleException.class,
                    () -> commands.registerAll(module("fixture", context)));
            assertThat(failure.getErrorCode()).isEqualTo(COMMAND_MAPPING_NODE_CONFLICT);
            assertSingleLineDiagnostic(failure.getMessage(), COMMAND_MAPPING_NODE_CONFLICT,
                    "Cannot register command for fixture; every command of fixture was unregistered: ",
                    Rejected.class.getName() + "#player", "[tp <player>]", "competing", "coordinates");
            String prefix = "[" + COMMAND_MAPPING_NODE_CONFLICT.getFormattedCode() + "]";
            assertThat(failure.getMessage()).containsOnlyOnce(prefix);
            assertThat(failure.getFormattedMessage()).containsOnlyOnce(prefix);
            assertThat(failure.toString()).containsOnlyOnce(prefix);
            assertThat(failure.getCause()).isInstanceOf(CommandCompilationException.class);
        } finally {
            commands.close();
        }
    }

    @Test void legacyTreeFailureUsesRegistrationCodeAndRetainsCause() throws Exception {
        var commands = new CommandManager();
        var framework = TestHelper.mockUltiToolsInstance();
        CommandTestSupport.lifecycle(framework);
        var cause = new CommandCompilationException("hand-written tree detail");
        com.ultikits.ultitools.command.BrigadierCommand tree = () -> { throw cause; };
        var context = new SimpleContainer();
        context.registerSingleton("earlier", new Earlier());
        context.registerSingleton("tree", tree);
        Module owner = module("fixture", context);
        try {
            commands.register(owner, Earlier.class);
            assertThat(commands.getPluginByLabel("earlier")).isSameAs(owner);
            var failure = org.junit.jupiter.api.Assertions.assertThrows(
                    com.ultikits.ultitools.exceptions.PluginModuleException.class,
                    () -> commands.registerAll(owner));
            assertThat(failure.getCause()).isSameAs(cause);
            assertThat(failure.getErrorCode().getCode()).isEqualTo(4022);
            assertSingleLineDiagnostic(failure.getMessage(), failure.getErrorCode(),
                    "Cannot register command for fixture; every command of fixture was unregistered:",
                    "executor " + tree.getClass().getName() + ": hand-written tree detail");
            assertThat(commands.getPluginByLabel("earlier")).isNull();
        } finally {
            commands.close();
        }
    }

    @Test void missingAnnotationIsLoggedWithoutThrowing() {
        var commands = new CommandManager();
        List<LogRecord> records = new ArrayList<>();
        Handler capture = new Handler() {
            @Override public void publish(LogRecord record) { records.add(record); }
            @Override public void flush() { /* In-memory handler. */ }
            @Override public void close() { /* No resource. */ }
        };
        Bukkit.getLogger().addHandler(capture);
        try {
            commands.registerCoreCommand(new NoAnnotation());
            assertThat(records).filteredOn(record -> record.getLevel() == Level.SEVERE).singleElement()
                    .satisfies(record -> assertSingleLineDiagnostic(record.getMessage(), COMMAND_EXECUTOR_ANNOTATION_MISSING,
                            NoAnnotation.class.getName(), "@CmdExecutor"));
        } finally {
            Bukkit.getLogger().removeHandler(capture);
        }
    }

    private static class NoAnnotation extends BaseCommandExecutor {
        @Override protected void handleHelp(CommandSender sender) { /* Not dispatched. */ }
    }

    private static Module module(String name, SimpleContainer context) throws IOException {
        Module module = mock(Module.class);
        when(module.getPluginName()).thenReturn(name);
        when(module.getMainClass()).thenReturn(name);
        if (context != null) {
            when(module.getContext()).thenReturn(context);
        }
        when(module.registerSelf()).thenReturn(true);
        doCallRealMethod().when(module).unregisterSelf();
        return module;
    }

    @com.ultikits.ultitools.annotations.UltiToolsModule(scanBasePackages = "example.command.empty")
    abstract static class Module extends UltiToolsPlugin { }

    @CmdExecutor(alias = "earlier") static class Earlier extends BaseCommandExecutor {
        @CmdMapping(format = "ping") public void ping() { /* Registration control. */ }
        @Override protected void handleHelp(CommandSender sender) { /* Registration control. */ }
    }

    @CmdExecutor(alias = "rejected") static class Rejected extends BaseCommandExecutor {
        @CmdMapping(format = "tp <player>") public void player(@CmdParam("player") String player) { /* Rejected fixture. */ }
        @CmdMapping(format = "tp <x> <y> <z>") public void coordinates(@CmdParam("x") int x,
                @CmdParam("y") int y, @CmdParam("z") int z) { /* Rejected fixture. */ }
        @Override protected void handleHelp(CommandSender sender) { /* Rejected fixture. */ }
    }
}
