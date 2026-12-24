package com.ultikits.ultitools.abstracts.command;

import java.lang.reflect.Method;
import java.time.Duration;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;
import java.util.logging.Logger;

import com.ultikits.ultitools.annotations.command.CmdConfirm;
import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.text.MessageKey;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.CloseReason;
import com.ultikits.ultitools.ui.Confirm;
import com.ultikits.ultitools.ui.ShowOptions;
import com.ultikits.ultitools.ui.UiResult;
import com.ultikits.ultitools.ui.UiService;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.BlockCommandSender;
import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.command.RemoteConsoleCommandSender;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

/** One executor's {@link CmdConfirm} questions; lives and dies with the executor. */
final class CommandConfirmations {
    /** Senders that confirm by repeating. Constants, because the panel gets a new sender object per command. */
    private enum Repeater { CONSOLE, REMOTE_CONSOLE, PANEL }

    /** The typed arguments, and which player each selector picked: the text alone does not say. */
    private record Request(Method method, List<String> arguments, Map<String, List<UUID>> players) {
        static Request of(CommandContext context) {
            Map<String, List<UUID>> players = new HashMap<>();
            context.getParsedParams().forEach((name, value) -> players.put(name,
                    Arrays.stream(value instanceof Object[] values ? values : new Object[]{value})
                            .filter(OfflinePlayer.class::isInstance)
                            .map(player -> ((OfflinePlayer) player).getUniqueId()).toList()));
            return new Request(context.getMatchedMethod(), List.of(context.getRawArgs()), players);
        }
    }

    private record Asked(Request request, long at, int tick) { }

    private final Map<Repeater, Asked> waiting = new ConcurrentHashMap<>();

    /**
     * Whether this call repeats the sender's waiting one in time. Uses that one up either way, unless this
     * call arrived no later than the question's tick: one input can run a command many times, for example
     * {@code execute as} with several targets, and those calls neither confirm nor use up anything.
     */
    boolean confirmedByRepeating(CommandContext context, CmdConfirm confirm, CommandOrigin origin) {
        Repeater repeater = repeater(context.getSender(), origin);
        Asked asked = repeater == null ? null : waiting.get(repeater);
        if (asked == null || origin.tick() <= asked.tick() || !waiting.remove(repeater, asked)) return false;
        long elapsed = context.getTimestamp() - asked.at();
        return elapsed >= 0 && elapsed <= Duration.ofSeconds(confirm.seconds()).toMillis()
                && asked.request().equals(Request.of(context));
    }

    void ask(BaseCommandExecutor executor, CommandContext context, CmdConfirm confirm, CommandOrigin origin) {
        Text question = Text.of(confirm.message().isEmpty() ? CommandKeys.CONFIRM_QUESTION
                : MessageKey.parse(confirm.message()), command(context));
        if (context.getPlayer() != null) {
            askPlayer(executor, context, question, confirm.seconds(), origin);
            return;
        }
        Repeater repeater = repeater(context.getSender(), origin);
        if (repeater == null) {
            CommandRuntime.messages().send(context.getSender(), Text.of(CommandKeys.CONFIRM_UNSUPPORTED));
            return;
        }
        CommandRuntime.messages().send(context.getSender(), question);
        CommandRuntime.messages().send(context.getSender(),
                Text.of(CommandKeys.CONFIRM_REPEAT, Arg.number("seconds", confirm.seconds())));
        waiting.put(repeater, new Asked(Request.of(context), context.getTimestamp(), Bukkit.getCurrentTick()));
    }

    private static void askPlayer(BaseCommandExecutor executor, CommandContext context, Text question, int seconds,
            CommandOrigin origin) {
        UiService ui = origin.ui().get();
        if (ui == null) {
            notRun(context);
            return;
        }
        ui.show(context.getPlayer(), Confirm.builder(Text.of(CommandKeys.CONFIRM_TITLE)).addBody(question).build(),
                ShowOptions.builder().timeout(Duration.ofSeconds(seconds)).build())
                .result().thenAccept(result -> {
                    if (result.isCompleted() && result.value() && origin.permitted().getAsBoolean()) {
                        executor.invokeConfirmed(context, origin);
                    } else if (!result.equals(new UiResult.Closed<Boolean>(CloseReason.DISCONNECTED))) {
                        notRun(context);
                    }
                }).exceptionally(failure -> {
                    // No dispatcher is left to report what a validator or its hook threw.
                    Logger.getLogger(CommandConfirmations.class.getName()).log(Level.SEVERE,
                            "Confirmed command failed: " + context.getMatchedMethod(), failure);
                    return null;
                });
    }

    private static void notRun(CommandContext context) {
        CommandRuntime.messages().send(context.getSender(), Text.of(CommandKeys.CONFIRM_NOT_RUN, command(context)));
    }

    private static Arg command(CommandContext context) {
        String arguments = String.join(" ", context.getRawArgs());
        return Arg.string("command", "/" + context.getAlias() + (arguments.isEmpty() ? "" : " " + arguments));
    }

    @Nullable
    private static Repeater repeater(CommandSender sender, CommandOrigin origin) {
        if (sender instanceof BlockCommandSender || sender instanceof Entity) return null;
        if (origin.panel()) return Repeater.PANEL;
        if (sender instanceof RemoteConsoleCommandSender) return Repeater.REMOTE_CONSOLE;
        return sender instanceof ConsoleCommandSender ? Repeater.CONSOLE : null;
    }
}
