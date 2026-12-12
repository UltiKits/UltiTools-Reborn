package com.ultikits.ultitools.command.engine;

import static com.ultikits.ultitools.exceptions.ErrorCode.COMMAND_REGISTRATION_DEFERRED;
import static com.ultikits.ultitools.exceptions.DiagnosticAssertions.assertSingleLineDiagnostic;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.junit.jupiter.api.Test;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.tree.LiteralCommandNode;
import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.command.BrigadierCommand;
import com.ultikits.ultitools.context.SimpleContainer;
import com.ultikits.ultitools.manager.CommandManager;
import io.papermc.paper.command.brigadier.CommandSourceStack;

class LateCommandRegistrationTest {
    @Test void actualContainerRegistrationAfterTheFirstEventDefersOnlyTheNewRoot() throws Exception {
        try (var bukkit = mockStatic(Bukkit.class); var ulti = mockStatic(UltiTools.class)) {
            var plugin = mock(UltiTools.class);
            ulti.when(UltiTools::getInstance).thenReturn(plugin);
            var lifecycle = BrigadierCommandRegistrationTest.lifecycle(plugin);
            Logger logger = Logger.getAnonymousLogger();
            logger.setUseParentHandlers(false);
            List<String> messages = new ArrayList<>();
            logger.addHandler(new Handler() {
                @Override public void publish(LogRecord record) { messages.add(record.getMessage()); }
                @Override public void flush() { /* In-memory capture. */ }
                @Override public void close() { /* No resource. */ }
            });
            var manager = new CommandManager(new CommandEngine(new StringNativeArgumentTypes(), logger));
            var module = mock(UltiToolsPlugin.class);
            var container = new SimpleContainer();
            when(module.getContext()).thenReturn(container);
            when(module.getPluginName()).thenReturn("module");
            container.registerSingleton("initial", new Raw("initial"));
            manager.registerAll(module);
            var firstEvent = BrigadierCommandRegistrationTest.fire(lifecycle);
            var source = CommandDispatchTest.source(mock(CommandSender.class));
            assertThat(firstEvent.getDispatcher().execute("initial ping", source)).isEqualTo(13);
            container.registerSingleton("late", new Raw("late"));
            // This is a real registration call after the event, not a configuration reload.
            manager.registerAll(module);
            assertThat(messages).singleElement().satisfies(message -> assertSingleLineDiagnostic(message,
                    COMMAND_REGISTRATION_DEFERRED, "/late", "module", Raw.class.getName(), "after start-up"));
            assertThat(firstEvent.getDispatcher().execute("initial ping", source)).isEqualTo(13);
            assertThatThrownBy(() -> firstEvent.getDispatcher().execute("late ping", source))
                    .isInstanceOf(CommandSyntaxException.class);
            var secondEvent = BrigadierCommandRegistrationTest.fire(lifecycle);
            assertThat(secondEvent.getDispatcher().execute("late ping", source)).isEqualTo(13);
            assertThat(secondEvent.registrations).isEqualTo(2);
        }
    }

    @Test void rescanKeepsCustomParserActiveButReconnectWaitsForRegistration() throws Exception {
        try (var bukkit = mockStatic(Bukkit.class); var ulti = mockStatic(UltiTools.class)) {
            var plugin = mock(UltiTools.class);
            ulti.when(UltiTools::getInstance).thenReturn(plugin);
            var lifecycle = BrigadierCommandRegistrationTest.lifecycle(plugin);
            var manager = new CommandManager(new CommandEngine(new StringNativeArgumentTypes(), Logger.getAnonymousLogger()));
            var module = mock(UltiToolsPlugin.class);
            var container = new SimpleContainer();
            when(module.getContext()).thenReturn(container);
            when(module.getPluginName()).thenReturn("module");
            BrigadierCommand initial = () -> LiteralArgumentBuilder.<CommandSourceStack>literal("initial")
                    .then(RequiredArgumentBuilder.<CommandSourceStack, Integer>argument("value", reader -> reader.readInt())
                            .executes(context -> 13)).build();
            container.registerSingleton("initial", initial);
            manager.registerAll(module);
            var dispatcher = BrigadierCommandRegistrationTest.fire(lifecycle).getDispatcher();
            var source = CommandDispatchTest.source(mock(CommandSender.class));
            assertThat(dispatcher.execute("initial 1", source)).isEqualTo(13);

            container.registerSingleton("late", new Raw("late"));
            manager.registerAll(module);
            assertThat(dispatcher.execute("initial 1", source)).isEqualTo(13);
            assertThatThrownBy(() -> dispatcher.execute("late ping", source)).isInstanceOf(CommandSyntaxException.class);

            manager.unregisterAll(module);
            manager.registerAll(module);
            assertThatThrownBy(() -> dispatcher.execute("initial 1", source)).isInstanceOf(CommandSyntaxException.class);
            var fresh = BrigadierCommandRegistrationTest.fire(lifecycle).getDispatcher();
            assertThat(fresh.execute("initial 1", source)).isEqualTo(13);
            assertThat(fresh.execute("late ping", source)).isEqualTo(13);
        }
    }

    @Test void rescanStillRefreshesHandlersForCompatibleTrees() throws Exception {
        var bindings = new CommandBindings(Logger.getAnonymousLogger(), () -> {});
        var owner = new Object();
        var result = new AtomicInteger(1);
        BrigadierCommand bean = () -> {
            int captured = result.get();
            return LiteralArgumentBuilder.<CommandSourceStack>literal("initial").executes(context -> captured).build();
        };
        bindings.bind(owner, "module", bean, HandWrittenCommands.compile(bean));
        var commands = new RecordingCommands();
        bindings.onCommands(commands);
        var source = mock(CommandSourceStack.class);
        assertThat(commands.getDispatcher().execute("initial", source)).isEqualTo(1);
        result.set(2);
        bindings.bind(owner, "module", bean, HandWrittenCommands.compile(bean));
        assertThat(commands.getDispatcher().execute("initial", source)).isEqualTo(2);
    }

    record Raw(String label) implements BrigadierCommand {
        @Override public LiteralCommandNode<CommandSourceStack> node() {
            return LiteralArgumentBuilder.<CommandSourceStack>literal(label)
                    .then(LiteralArgumentBuilder.<CommandSourceStack>literal("ping").executes(context -> 13)).build();
        }
    }
}
