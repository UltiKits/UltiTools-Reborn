package com.ultikits.ultitools.testkit.server;

import io.papermc.paper.command.brigadier.CommandSourceStack;
import net.kyori.adventure.text.Component;
import org.bukkit.Server;
import org.bukkit.command.CommandException;
import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.scheduler.BukkitScheduler;
import org.junit.jupiter.api.Test;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.logging.Logger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ProbePluginTest {
    private static final String ID = "12345678-1234-1234-1234-123456789abc";

    @Test
    void consoleRepliesOnlyAfterPaperRunsTheCommandOutsideTheProbeContext() {
        var probe = mock(ProbePlugin.class, CALLS_REAL_METHODS);
        var server = mock(Server.class);
        var source = mock(CommandSourceStack.class);
        var console = mock(ConsoleCommandSender.class);
        var scheduler = mock(BukkitScheduler.class);
        var logger = mock(Logger.class);
        doReturn(server).when(probe).getServer();
        doReturn(logger).when(probe).getLogger();
        when(source.getSender()).thenReturn(console);
        when(server.getConsoleSender()).thenReturn(console);
        when(server.getScheduler()).thenReturn(scheduler);

        var nestedDispatches = new ArrayDeque<Runnable>();
        var scheduled = new ArrayDeque<Runnable>();
        var executed = new ArrayList<String>();
        var replies = new ArrayList<String>();
        doAnswer(call -> {
            replies.add(call.getArgument(0));
            return null;
        }).when(logger).info(anyString());
        when(scheduler.runTask(eq(probe), any(Runnable.class))).thenAnswer(call -> {
            scheduled.add(call.getArgument(1));
            return null;
        });
        when(server.createCommandSender(any())).thenAnswer(call -> {
            Consumer<Component> feedback = call.getArgument(0);
            CommandSender sender = mock(CommandSender.class);
            doAnswer(message -> {
                feedback.accept(message.getArgument(0));
                return null;
            }).when(sender).sendMessage(any(Component.class));
            return sender;
        });

        // Dispatch inside the probe returns before the nested command runs; after a tick it runs inline.
        var inProbe = new AtomicBoolean();
        when(server.dispatchCommand(any(), anyString())).thenAnswer(call -> {
            CommandSender sender = call.getArgument(0);
            String command = call.getArgument(1);
            Runnable execute = () -> {
                executed.add(command);
                if (command.equals("throw")) {
                    throw new CommandException("fixture command threw");
                }
                sender.sendMessage(Component.text("fixture feedback"));
            };
            if (inProbe.get()) {
                nestedDispatches.add(execute);
            } else {
                execute.run();
            }
            return true;
        });
        inProbe.set(true);
        probe.execute(source, consoleArgs("echo"));
        nestedDispatches.forEach(Runnable::run);
        inProbe.set(false);
        assertThat(replies).as("replies before the next tick").isEmpty();
        assertThat(executed).isEmpty();
        assertThat(scheduled).hasSize(1);
        scheduled.remove().run();
        assertThat(executed).containsExactly("echo");
        assertThat(replies).containsExactly(reply("OK", "fixture feedback"));

        inProbe.set(true);
        probe.execute(source, consoleArgs("throw"));
        inProbe.set(false);
        assertThat(replies).hasSize(1);
        assertThat(nestedDispatches).isEmpty();
        assertThat(scheduled).hasSize(1);
        scheduled.remove().run();
        assertThat(executed).containsExactly("echo", "throw");
        assertThat(replies).containsExactly(reply("OK", "fixture feedback"),
                reply("FAIL", "org.bukkit.command.CommandException: fixture command threw"));
    }

    private static String[] consoleArgs(String command) {
        return new String[]{ID, "console", ProbeProtocol.encode(command)};
    }

    private static String reply(String status, String payload) {
        return ProbeProtocol.TAG + " " + ID + " " + status + " " + ProbeProtocol.encode(payload);
    }
}
