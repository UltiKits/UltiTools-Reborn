package com.ultikits.ultitools.command;

import com.ultikits.ultitools.scheduling.Scheduler;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandException;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

/**
 * Runs commands that a server owner wrote in a configuration file and reports which ones did not run.
 *
 * <pre>{@code
 * ConfiguredCommands.of(config.getRewardCommands())       // - "give {player} diamond 3"
 *         .with("player", player.getName())
 *         .runAsConsole(scheduler)
 *         .thenAccept(report -> report.notRun().forEach(entry ->
 *                 logger.warning("Reward command '" + entry.command() + "' did not run: " + entry.message())));
 * }</pre>
 *
 * <p>Module authors and external plugin developers pass their own injected {@link Scheduler}. The
 * commands run in order on the server thread on the next tick, never inside the calling event or
 * command handler, and a command that does not run does not stop the ones after it. Blank and missing
 * entries are skipped. One leading {@code /} is optional.
 *
 * <p><b>Values are not trusted.</b> A player name can hold a selector such as {@code @a} on a server
 * without online mode, and other values can hold spaces that add arguments. A command is therefore
 * not run, and is reported, when the value of one of its placeholders is anything but a number or
 * letters, digits, {@code _}, {@code .} and {@code -} without a leading {@code -}, or when a
 * placeholder is part of the command name. This cannot protect a command line that gives an ordinary
 * word a special meaning: do not put a placeholder directly after {@code @} or where a nested command
 * name belongs, as in {@code execute run {name}}, and prefer the player's unique ID for commands that
 * accept it and treat a word such as {@code all} as every player.
 *
 * <p>Only {@code {name}} placeholders are known here. Text in another form, such as {@code %name%},
 * is passed on unchanged. Resolve it first, and pass the result through {@link #with}, not as part
 * of the command.
 *
 * <p>An instance is not safe for use by several threads. It can run more than once, and a run is not
 * affected by later {@link #with} calls.
 *
 * @since 7.10.0
 */
public final class ConfiguredCommands {
    private static final Pattern NAME = Pattern.compile("[A-Za-z][A-Za-z0-9_]*");
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{(" + NAME + ")}");
    /** A number, or a word that is neither an option such as {@code -s} nor holds any other symbol. */
    private static final Pattern PLAIN_VALUE =
            Pattern.compile("-?[0-9]+(\\.[0-9]+)?|[\\p{L}\\p{Nd}_.][\\p{L}\\p{Nd}_.-]*");

    /** What the server folds into one space before it reads a command line. */
    private static final Pattern SPACES = Pattern.compile("[\\p{javaWhitespace}\\u00a0]+");

    private final List<String> commands;
    private final Map<String, String> values = new HashMap<>();

    private ConfiguredCommands(Collection<String> commands) {
        this.commands = commands.stream().filter(command -> command != null && !command.isBlank()).toList();
    }

    /**
     * Prepares the commands of a configuration list. The list is copied.
     *
     * @param commands command lines, which may contain {@code {name}} placeholders
     */
    public static ConfiguredCommands of(Collection<String> commands) {
        return new ConfiguredCommands(Objects.requireNonNull(commands, "commands"));
    }

    /**
     * Sets the value of the placeholder {@code {name}}, replacing an earlier value. Any value is
     * accepted here; commands that would use an unsafe one are reported instead of run.
     *
     * @param name  a letter followed by letters, digits and {@code _}; case matters
     * @param value the text to insert
     * @return this instance
     * @throws IllegalArgumentException if the name has another form
     */
    public ConfiguredCommands with(String name, String value) {
        if (!NAME.matcher(Objects.requireNonNull(name, "name")).matches()) {
            throw new IllegalArgumentException("Invalid placeholder name: " + name);
        }
        values.put(name, Objects.requireNonNull(value, "value"));
        return this;
    }

    /**
     * Runs the commands as the server console on the next tick.
     *
     * @param scheduler the scheduler of the calling module or external plugin
     * @return the report, completed on the server thread. It fails with a
     *         {@link java.util.concurrent.CancellationException} and no command runs if the owner of
     *         the scheduler is unloaded or disconnected before that tick
     * @throws java.util.concurrent.RejectedExecutionException if that owner is already unloaded
     */
    public CompletableFuture<Report> runAsConsole(Scheduler scheduler) {
        return run(scheduler, Bukkit::getConsoleSender);
    }

    /**
     * Runs the commands as a player, with the permissions of that player, on the next tick. Commands
     * that are due after the player left the server are reported as {@link Reason#PLAYER_LEFT}.
     *
     * @param scheduler the scheduler of the calling module or external plugin
     * @param player    the player who runs the commands
     * @return the report, as described for {@link #runAsConsole}
     * @throws java.util.concurrent.RejectedExecutionException if the owner of the scheduler is already unloaded
     */
    public CompletableFuture<Report> runAsPlayer(Scheduler scheduler, Player player) {
        Objects.requireNonNull(player, "player");
        return run(scheduler, () -> player);
    }

    private CompletableFuture<Report> run(Scheduler scheduler, Supplier<? extends CommandSender> sender) {
        Map<String, String> snapshot = Map.copyOf(values);
        return scheduler.global().supply(() -> {
            List<String> accepted = new ArrayList<>();
            List<NotRun> notRun = new ArrayList<>();
            for (String command : commands) {
                NotRun failure = dispatch(command, snapshot, sender.get());
                if (failure == null) {
                    accepted.add(command);
                } else {
                    notRun.add(failure);
                }
            }
            return new Report(accepted, notRun);
        });
    }

    private static @Nullable NotRun dispatch(String command, Map<String, String> values, CommandSender sender) {
        // Not isOnline(): that is also true for the old player object after the player joined again.
        if (sender instanceof Player player && Bukkit.getPlayer(player.getUniqueId()) != player) { // NOPMD - identity
            return new NotRun(command, Reason.PLAYER_LEFT, "the player has left the server", null);
        }
        // Check the line as the server will read it: "/ {name}" still puts the value in the command name.
        String line = SPACES.matcher(command).replaceAll(" ").trim();
        if (line.startsWith("/")) {
            line = line.substring(1).trim();
        }
        NotRun refusal = refusePlaceholders(command, line, values);
        // A value that passed the check holds no character with a meaning in a replacement string.
        return refusal != null ? refusal : execute(command,
                PLACEHOLDER.matcher(line).replaceAll(match -> values.get(match.group(1))), sender);
    }

    private static @Nullable NotRun refusePlaceholders(String command, String line, Map<String, String> values) {
        Matcher placeholder = PLACEHOLDER.matcher(line);
        while (placeholder.find()) {
            String value = values.get(placeholder.group(1));
            if (value == null) {
                return new NotRun(command, Reason.UNKNOWN_PLACEHOLDER,
                        "nothing provides a value for " + placeholder.group(), null);
            }
            if (line.lastIndexOf(' ', placeholder.start()) < 0) {
                return new NotRun(command, Reason.UNSAFE_PLACEHOLDER,
                        placeholder.group() + " must not be part of the command name", null);
            }
            if (!PLAIN_VALUE.matcher(value).matches()) {
                // The value stays out of the message: it can hold line breaks and formatting codes.
                return new NotRun(command, Reason.UNSAFE_PLACEHOLDER, "the value of " + placeholder.group()
                        + " is empty or contains characters that are not allowed in a command", null);
            }
        }
        return null;
    }

    private static @Nullable NotRun execute(String command, String line, CommandSender sender) {
        try {
            if (!line.isEmpty() && Bukkit.dispatchCommand(sender, line)) {
                return null;
            }
            return new NotRun(command, Reason.NOT_ACCEPTED,
                    "the command is unknown or its sender has no permission for it", null);
        } catch (CommandException failure) {
            // The server wraps what the command threw.
            return failed(command, failure, Objects.requireNonNullElse(failure.getCause(), failure));
        } catch (Exception | LinkageError failure) {
            return failed(command, failure, failure);
        }
    }

    private static NotRun failed(String command, Throwable failure, Throwable shown) {
        String description;
        try {
            description = shown.toString();
        } catch (RuntimeException | LinkageError unreadable) { // the command's own exception class can fail here
            description = shown.getClass().getName();
        }
        return new NotRun(command, Reason.FAILED, "it failed with " + description, failure);
    }

    /**
     * What became of the commands, each list in configured order.
     *
     * @param accepted the commands that the server accepted, as configured. This does not mean that
     *                 they did what they were meant to do: a command that prints its usage, finds no
     *                 matching player or finishes its work later is accepted too. So is a command with
     *                 {@link com.ultikits.ultitools.annotations.command.CmdConfirm @CmdConfirm}, although
     *                 it only asks its question when it is run as the console
     * @param notRun   the commands that did not run or that failed
     * @since 7.10.0
     */
    public record Report(List<String> accepted, List<NotRun> notRun) {
        /** Copies both lists. */
        public Report {
            accepted = List.copyOf(accepted);
            notRun = List.copyOf(notRun);
        }
    }

    /**
     * A command that did not run or that failed.
     *
     * @param command the command as configured, with its placeholders
     * @param reason  why it did not run
     * @param message the reason in English for the server log. It never contains a placeholder's
     *                value, except where the text of a failure repeats the command
     * @param cause   what the command threw for {@link Reason#FAILED}, otherwise {@code null}
     * @since 7.10.0
     */
    public record NotRun(String command, Reason reason, String message, @Nullable Throwable cause) {
        /** Requires everything except the cause. */
        public NotRun {
            Objects.requireNonNull(command, "command");
            Objects.requireNonNull(reason, "reason");
            Objects.requireNonNull(message, "message");
        }
    }

    /**
     * Why a command did not run. A later release may add reasons, so a {@code switch} needs a default.
     *
     * @since 7.10.0
     */
    public enum Reason {
        /** The server knows no such command, or the sender has no permission for it. */
        NOT_ACCEPTED,
        /** The command threw an exception, for example because of an argument it cannot read. */
        FAILED,
        /** The line contains a {@code {name}} for which no value was set. */
        UNKNOWN_PLACEHOLDER,
        /** The value of a placeholder is unsafe, or a placeholder is part of the command name. */
        UNSAFE_PLACEHOLDER,
        /** The player who should run the command left the server first. */
        PLAYER_LEFT
    }
}
