package com.ultikits.ultitools.command.engine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;
import java.util.concurrent.atomic.AtomicReference;
import org.bukkit.Bukkit;
import org.bukkit.Server;
import org.bukkit.command.Command;
import org.bukkit.command.CommandMap;
import org.bukkit.command.CommandSender;
import org.junit.jupiter.api.Test;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.ultikits.ultitools.abstracts.command.BaseCommandExecutor;
import com.ultikits.ultitools.abstracts.command.validation.ValidatorChain;
import com.ultikits.ultitools.annotations.command.CmdExecutor;
import com.ultikits.ultitools.annotations.command.CmdMapping;
import com.ultikits.ultitools.annotations.command.CmdParam;
import com.ultikits.ultitools.manager.CommandExecutionManager;

class PanelRefusalTest {
    @Test void checksBothPublicBlocklistOverloadsBeforeInvokingTheBody() throws Exception {
        try (var bukkit = mockStatic(Bukkit.class); var panel = mockStatic(CommandExecutionManager.class)) {
            var sender = mock(CommandSender.class);
            var server = mock(Server.class);
            var map = mock(CommandMap.class);
            var command = mock(Command.class);
            bukkit.when(Bukkit::getServer).thenReturn(server);
            when(server.getCommandMap()).thenReturn(map);
            when(map.getCommand("test")).thenReturn(command);
            panel.when(CommandExecutionManager::isPanelDispatch).thenReturn(true);
            panel.when(() -> CommandExecutionManager.refusePanelCommand(sender, "test count 5")).thenReturn(true);
            var executor = new CommandDispatchTest.Fixture();
            assertThat(CommandDispatchTest.dispatcher(executor).execute("test count 5",
                    CommandDispatchTest.source(sender))).isEqualTo(1);
            assertThat(executor.count).isNull();
            panel.verify(() -> CommandExecutionManager.refusePanelCommand(sender, command, "test count 5"));
            panel.verify(() -> CommandExecutionManager.refusePanelCommand(sender, "test count 5"));
        }
    }

    /** Completion reads a quoted argument as one entry; the blocklist must keep reading the typed text. */
    @Test void theBlocklistStillReadsQuotedArgumentsAsTyped() throws CommandSyntaxException {
        try (var bukkit = mockStatic(Bukkit.class); var panel = mockStatic(CommandExecutionManager.class)) {
            var sender = mock(CommandSender.class);
            var server = mock(Server.class);
            var command = mock(Command.class);
            var map = mock(CommandMap.class);
            bukkit.when(Bukkit::getServer).thenReturn(server);
            when(server.getCommandMap()).thenReturn(map);
            when(map.getCommand("test")).thenReturn(command);
            panel.when(CommandExecutionManager::isPanelDispatch).thenReturn(true);
            panel.when(() -> CommandExecutionManager.refusePanelCommand(sender, "test pair \"my  home\" x")).thenReturn(true);
            var executor = new QuotedFixture();
            CommandDispatchTest.dispatcher(executor).execute("test pair \"my  home\" x", CommandDispatchTest.source(sender));
            assertThat(executor.received).isNull();
            panel.verify(() -> CommandExecutionManager.refusePanelCommand(sender, command, "test pair \"my home\" x"));
            panel.verify(() -> CommandExecutionManager.refusePanelCommand(sender, "test pair \"my  home\" x"));
        }
    }

    @Test void theInvocationContextStillSplitsRawArgumentsAtWhitespace() throws CommandSyntaxException {
        var executor = new QuotedFixture();
        var raw = new AtomicReference<String[]>();
        var compiled = new CommandTreeCompiler(new StringNativeArgumentTypes()).compile(executor, "test",
                (context, method, values) -> {
                    raw.set(new CommandInvocation(executor).context(context).getRawArgs());
                    return 1;
                }, context -> 1);
        var commands = new RecordingCommands();
        commands.register(compiled.tree());
        commands.getDispatcher().execute("test pair \"my home\" x", CommandDispatchTest.source(mock(CommandSender.class)));
        assertThat(raw.get()).containsExactly("pair", "\"my", "home\"", "x");
    }

    @CmdExecutor(alias = "test") static class QuotedFixture extends BaseCommandExecutor {
        String received;
        QuotedFixture() { super(ValidatorChain.builder().build()); }
        @CmdMapping(format = "pair <first> <second>")
        public void pair(@CmdParam("first") String first, @CmdParam("second") String second) { received = first + "|" + second; }
        @Override protected void handleHelp(CommandSender sender) { /* Not used. */ }
    }
}
