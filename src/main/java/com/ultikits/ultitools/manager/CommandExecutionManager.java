package com.ultikits.ultitools.manager;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.IntFunction;
import java.util.function.LongSupplier;

import net.kyori.adventure.text.Component;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandMap;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.annotations.command.CmdExecutor;
import com.ultikits.ultitools.commands.CloudLoginCommand;
import com.ultikits.ultitools.entities.AccessDecision;
import com.ultikits.ultitools.entities.Capability;
import com.ultikits.ultitools.text.internal.FrameworkMessages;
import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.websocket.SensitiveCommandRegistry;
import org.jetbrains.annotations.ApiStatus;

/**
 * Command execution manager.
 * Handles command execution requests received over the WebSocket connection.
 */
@ApiStatus.Internal
public class CommandExecutionManager {
    /** Panel origin exists only inside synchronous main-thread dispatch, including nested commands. */
    private static final ThreadLocal<Dispatch> PANEL_DISPATCH = new ThreadLocal<>();
    /** Set while completers run for a {@code command.complete} request, whose input must never be recorded. */
    private static final ThreadLocal<Boolean> PANEL_COMPLETION = new ThreadLocal<>();

    /** The outer request: whose policy applies, and who a nested refusal is recorded for (null for the panel). */
    private record Dispatch(CommandExecutionManager manager, String actor) { }

    private final Gson gson = new GsonBuilder().disableHtmlEscaping().create();

    /**
     * The literal config path {@link #loadConfiguration()} reads and every configurable refusal
     * this class produces names — {@code ultipanel.commands.blocklist}.
     */
    private static final String BLOCKLIST_CONFIG_KEY = "ultipanel.commands.blocklist";

    /**
     * The {@link RemoteActionLog.Entry#getAction()} literal for every entry this class records.
     */
    private static final String ACTION_EXECUTE_COMMAND = "execute_command";

    /**
     * {@code command.result.data.output} maxItems in the frozen 2.1.0 contract.
     */
    private static final int MAX_OUTPUT_LINES = 1000;

    /**
     * {@code command.result.data.output} items maxLength, counted in Unicode code points as the
     * schema and {@link com.ultikits.ultitools.utils.PayloadReader} count it.
     */
    private static final int MAX_OUTPUT_LINE_CHARS = 4096;

    /**
     * {@code command.result} payload message maxLength, counted in Unicode code points.
     */
    private static final int MAX_RESULT_MESSAGE_CHARS = 500;

    /**
     * {@code command.result.data.executionMs} maximum in the frozen contract.
     */
    private static final long MAX_EXECUTION_MS = 86400000L;

    /**
     * How long after a v2 command's result was taken its late output is still written to the
     * server console — see {@link CapturedFeedback}. Long enough for asynchronous command bodies
     * that wait on a database or the network; it bounds how long the framework answers for a
     * capturing sender that a command or another plugin kept.
     */
    static final long LATE_OUTPUT_WINDOW_NANOS = TimeUnit.MINUTES.toNanos(10);

    /**
     * The {@code command_result} text for a command the server console accepted. A panel command
     * is typed into the server console (maintainer decision, 6.3.0): it runs as the console sender,
     * and Paper sends a console command's replies to the console itself, never to a sender the
     * framework could read, so the result cannot carry them. They reach the panel through the log
     * stream, which mirrors the console ({@code ConsoleMirror}).
     */
    static final String DISPATCHED_OUTPUT = "Command dispatched to the server console. "
            + "Its output appears in the server log stream.";

    /**
     * The v1 {@code command_result} text for a command the server console did not accept
     * ({@code Bukkit.dispatchCommand} returned {@code false}: an unknown command, or a command
     * whose executor reported a usage error). The v1 path still dispatches as the real console, so
     * Paper writes the reply to the console and this sentence stays true there. The v2 path
     * captures that reply instead and sends it — see {@link #executeCaptured} and
     * {@link #NOT_ACCEPTED_WITHOUT_REPLY}.
     */
    static final String NOT_ACCEPTED_OUTPUT = "The server console did not accept the command. "
            + "Any message it printed appears in the server log stream.";

    /**
     * The v2 {@code command_result} text for a command the server did not accept while printing
     * nothing the capturing sender could read — an unknown command whose refusal goes elsewhere,
     * or an executor that reports a usage error silently. When the server did print something,
     * {@link #rejectionMessage} sends those lines instead of this sentence.
     */
    static final String NOT_ACCEPTED_WITHOUT_REPLY = "The server console did not accept the command.";

    /**
     * Blocklist of dangerous commands that should not be executed remotely. This is the shipped
     * default, kept when {@code ultipanel.commands.blocklist} is absent from config.yml or when
     * its present value is rejected as not a list of strings — see {@link #loadConfiguration()}.
     */
    private Set<String> blockedCommands = new HashSet<>(Arrays.asList(
        "op", "deop", "stop", "restart", "reload", "ban-ip",
        "pardon-ip", "whitelist", "save-off", "save-all", "execute", "return", "function"
    ));

    public CommandExecutionManager() {
        loadConfiguration();
    }

    /**
     * Loads {@code ultipanel.commands.blocklist} from config.yml, copying
     * {@code ErrorReportCollector.loadConfiguration()}'s exact shape: a null-guard on
     * {@link UltiTools#getInstance()}, one try/catch whose failure branch keeps the current
     * blocklist and logs a warning naming the key.
     * <p>
     * Distinguishes an absent key from an explicit empty list via {@code isSet(path)} — Bukkit's
     * {@code getStringList} returns an empty list for both, and collapsing that distinction would
     * make D-03's honest "block nothing" escape value silently impossible (T-06-12). The shipped
     * default blocklist applies only when the key is absent; an explicit empty list is honored
     * as the operator deliberately granting every command.
     * <p>
     * A present value is validated as a whole before anything is installed: it must be a list
     * whose every element is a string. The raw value is read, not Bukkit's converting
     * {@code getStringList}, because that getter turns a non-list into an empty list, drops
     * mapping, nested-list and null elements, and stringifies numbers and booleans — so its output
     * cannot show what the operator wrote, and installing it would silently replace the policy
     * with an empty or partial one. Any other shape (a scalar, a map, or a list with any
     * non-string element) rejects the whole value: one warning naming the key and the rejected
     * shape (the value's type, or the first offending element's position and type) is logged,
     * never the value itself, and the current in-memory blocklist is kept — the shipped default on
     * a newly constructed manager, the previous valid list on a repeated call. A valid list is
     * trimmed and lower-cased with {@link Locale#ROOT} into one new set, installed through a single
     * {@link #setBlockedCommands(Set)} call.
     * <p>
     * This method never writes config.yml or the loaded configuration: it neither saves nor repairs
     * an invalid value, so the operator's file and the in-memory section keep exactly what the
     * operator wrote.
     */
    public final void loadConfiguration() {
        try {
            UltiTools instance = UltiTools.getInstance();
            if (instance == null) {
                return;
            }
            if (!instance.getConfig().isSet(BLOCKLIST_CONFIG_KEY)) {
                // Absent key — keep the shipped default blocklist this field was constructed with.
                return;
            }
            Object raw = instance.getConfig().get(BLOCKLIST_CONFIG_KEY);
            String rejection = describeInvalidBlocklist(raw);
            if (rejection != null) {
                instance.getLogger().log(Level.WARNING,
                        "Ignoring " + BLOCKLIST_CONFIG_KEY + " in config.yml: " + rejection
                                + "; keeping the current blocklist");
                return;
            }
            Set<String> normalized = new HashSet<>();
            for (Object entry : (List<?>) raw) {
                normalized.add(((String) entry).trim().toLowerCase(Locale.ROOT));
            }
            setBlockedCommands(normalized);
        } catch (Exception e) {
            UltiTools instance = UltiTools.getInstance();
            if (instance != null) {
                instance.getLogger().log(Level.WARNING,
                        "Failed to load " + BLOCKLIST_CONFIG_KEY + ", keeping current blocklist: "
                                + e.getMessage());
            }
        }
    }

    /**
     * Describes why a raw blocklist value is not a list of strings, naming only its shape.
     *
     * @param raw the raw value at {@code ultipanel.commands.blocklist}
     * @return {@code null} for a list whose every element is a string; otherwise the value's type,
     *         or the first non-string element's 1-based position and type — never the value itself
     */
    private static String describeInvalidBlocklist(Object raw) {
        if (!(raw instanceof List)) {
            return "the value is " + describeShape(raw) + ", expected a list of strings";
        }
        List<?> elements = (List<?>) raw;
        for (int i = 0; i < elements.size(); i++) {
            Object element = elements.get(i);
            if (!(element instanceof String)) {
                return "element " + (i + 1) + " is " + describeShape(element) + ", expected a string";
            }
        }
        return null;
    }

    /**
     * Names a raw configuration value's type for a diagnostic, without its content.
     */
    private static String describeShape(Object value) {
        if (value == null) {
            return "null";
        }
        if (value instanceof String) {
            return "a string";
        }
        if (value instanceof Map || value instanceof ConfigurationSection) {
            return "a map";
        }
        if (value instanceof List) {
            return "a list";
        }
        if (value instanceof Number) {
            return "a number";
        }
        if (value instanceof Boolean) {
            return "a boolean";
        }
        return "a value of type " + value.getClass().getSimpleName();
    }

    /**
     * Set the blocklist of commands that should not be executed remotely. This is now
     * {@link #loadConfiguration()}'s config-load target, not just a test-only seam — it has zero
     * production call sites of its own, but every operator-configured blocklist reaches this
     * class through it.
     *
     * @param commands Set of command names to block (case-insensitive)
     */
    public void setBlockedCommands(Set<String> commands) {
        this.blockedCommands = commands;
    }

    /**
     * Whether a command is allowed for remote execution.
     * <p>
     * Extracts the base command (the first word) and strips any namespace prefix (e.g.
     * {@code bukkit:op} -> {@code op}, {@code minecraft:stop} -> {@code stop}) BEFORE checking it
     * against the operator-configured blocklist at {@code ultipanel.commands.blocklist} in
     * {@code plugins/UltiTools/config.yml} — so both the bare command and its namespaced form are
     * blocked; the stripping order is what makes that true. The blocklist is editable in both
     * directions — an operator may remove any of the thirteen shipped defaults, add to them, or clear
     * the list entirely. Separately, direct forms of UltiCloud's own {@code login} and {@code logout}
     * subcommands are refused with {@code command_blocked}, regardless of the configured blocklist.
     * Command names come from {@link CloudLoginCommand}'s {@link CmdExecutor} aliases, the same
     * metadata used for registration. Indirect synchronous forms (an alias or a command that
     * dispatches another command) are refused by the authentication handler while
     * {@link #isPanelDispatch()} is true; that refusal is normal command output, not a
     * {@code command_blocked} result. The fixed rule does not refuse the root command,
     * {@code status}, {@code reconnect} or {@code help}.
     *
     * @param command The command to check (with or without leading slash)
     * @return an {@link AccessDecision} naming why a refused command was refused
     */
    public AccessDecision isCommandAllowed(String command) {
        return canonicalCommandDecision(canonicalCommandLine(command));
    }

    /**
     * Asks the blocklist and the fixed rules about a command without running it. On the server thread this also
     * resolves the command's other registered names, as {@link #execute} does before it dispatches.
     *
     * @param commandLine the command, with or without a leading slash
     * @return the name that is refused, or null when the command may run
     * @since 7.12.0
     */
    public String blockedCommand(String commandLine) {
        String command = canonicalCommandLine(commandLine);
        if (!canonicalCommandDecision(command).isAllowed()) {
            return baseCommandName(command);
        }
        return Bukkit.isPrimaryThread() ? blocklistedTarget(command, blockedSpellings()) : null;
    }

    /** Checks text already normalized at the request boundary; dispatch receives that same text. */
    private AccessDecision canonicalCommandDecision(String command) {
        if (command.isEmpty()) {
            return AccessDecision.deniedNonConfigurable("command is empty");
        }
        String[] tokens = command.split(" ");
        String baseCommand = baseCommandName(command);

        if (tokens.length > 1 && ("login".equalsIgnoreCase(tokens[1]) || "logout".equalsIgnoreCase(tokens[1]))) {
            for (String alias : CloudLoginCommand.class.getAnnotation(CmdExecutor.class).alias()) {
                if (alias.equalsIgnoreCase(baseCommand)) {
                    return AccessDecision.deniedNonConfigurable(
                            "UltiCloud login/logout must be run from the server console");
                }
            }
        }

        if (blockedCommands.stream().anyMatch(entry -> baseCommandName(entry).equals(baseCommand))) {
            return AccessDecision.deniedConfigurable(
                    "command '" + baseCommand + "' is on the remote command blocklist",
                    BLOCKLIST_CONFIG_KEY);
        }
        return AccessDecision.allowed();
    }
    
    /**
     * Receives one v2 command outcome, independently of the transport framing.
     * Framework failures propagate to the caller; only dispatch failures call {@link #failed(String)}.
     * Messages are non-empty and at most
     * {@value CommandExecutionManager#MAX_RESULT_MESSAGE_CHARS} code points, the
     * {@code command.result} payload bound.
     *
     * @since 6.3.1
     */
    @ApiStatus.Internal
    public interface CommandResultSink {
        /** Reports a blocklist refusal with the normalized matched entry and existing policy message. */
        void blocked(String matched, String message);

        /**
         * Reports synchronous feedback captured before dispatch returned, and main-thread execution
         * time. Feedback the command prints later is not part of the result: it is written to the
         * server console, and so reaches the log stream.
         */
        void completed(List<String> lines, boolean truncated, long executionMs);

        /**
         * Reports the same as {@link #completed(List, boolean, long)}, with a way to get the lines with their
         * colours, hover text and click actions. The default ignores it.
         *
         * @param formatted takes the most bytes the JSON may use and returns the {@code formatted} value of
         *                  {@code command.result} for exactly these lines, or {@code null} when it does not fit;
         *                  only valid during this call
         * @since 7.12.0
         */
        default void completed(List<String> lines, IntFunction<JsonArray> formatted, boolean truncated,
                               long executionMs) {
            completed(lines, truncated, executionMs);
        }

        /**
         * Reports an empty command, a disabled capability, a refused command's captured reply or a
         * dispatch exception's message — never a stack trace.
         */
        void failed(String message);
    }

    /**
     * Executes a v2 request using Paper's console-permission feedback sender.
     * The caller owns acknowledgement, deduplication, lifecycle checks and transport byte limits.
     * The 6.3.0 validation order runs on the calling thread, so a refusal is answered without
     * waiting for the main thread; only the dispatch and its feedback capture are handed to the
     * injected executor, which must enqueue work onto the server main thread in arrival order.
     * Output is cut to the {@code command.result} schema bounds — {@value #MAX_OUTPUT_LINES} lines
     * of {@value #MAX_OUTPUT_LINE_CHARS} code points — and the flag reports that cut.
     * Only feedback printed before the dispatch returns is in the result. A line the command prints
     * later, for example from an asynchronous body, is written to the server console instead, as
     * 6.3.0 printed every panel command's output there; the log stream carries it from there,
     * redacted like every other console line (see {@link CapturedFeedback}).
     * This method only reads operator configuration and never rewrites it.
     * <p>
     * As of 6.4.0 the echo line, the refusal line and the remote-action log entry show a command
     * registered in the {@link SensitiveCommandRegistry} without its arguments (see
     * {@link #loggedCommandLine(String, String)}); the command itself is dispatched unchanged. As of 7.12.0 the
     * captured output and a refusal's reply show {@code ***} for the arguments they repeat
     * ({@link SensitiveArguments}).
     *
     * @param commandLine command text, optionally prefixed with a slash
     * @param actor audit actor, or null for the panel
     * @param mainThread ordered server-main-thread executor
     * @param sink receives the command outcome
     * @since 6.3.1
     */
    public void execute(String commandLine, String actor, Executor mainThread, CommandResultSink sink) {
        String command = canonicalCommandLine(commandLine);
        if (command.isEmpty()) {
            sink.failed("Command cannot be empty");
            return;
        }
        String shown = loggedCommandLine(commandLine, command);
        AccessDecision decision = canonicalCommandDecision(command);
        if (!decision.isAllowed()) {
            // Keep this WARNING line: it is the operator's record of a refused remote command.
            frameworkLogger().log(Level.WARNING,
                    FrameworkMessages.plain(ManagerKeys.REMOTE_COMMAND_BLOCKED, Arg.string("command", String.valueOf(shown))));
            recordCommandDecision(shown, actor, decision.getMessage());
            sink.blocked(baseCommandName(command), resultMessage(decision.getMessage()));
            return;
        }
        // Defensive: the router gates the capability before this handler runs. A wiring mistake
        // must not turn into an execution path, so the switch is checked here as well.
        if (!Capability.COMMANDS.isEnabled()) {
            String refusal = resultMessage(Capability.COMMANDS.refusalMessage());
            recordCommandDecision(shown, actor, refusal);
            sink.failed(refusal);
            return;
        }
        frameworkLogger().log(Level.INFO,
                FrameworkMessages.plain(ManagerKeys.REMOTE_COMMAND_ECHO, Arg.string("command", String.valueOf(shown))));
        recordCommandDecision(shown, actor, null);
        mainThread.execute(() -> executeCaptured(command, shown, actor, sink));
    }

    /**
     * Normalizes a panel request once, before both policy and dispatch. Retains the framework's
     * optional leading-slash removal and Paper's trim semantics. Paper 1.21.11 uses
     * {@code StringUtils.normalizeSpace}: {@link Character#isWhitespace(char)} plus U+00A0,
     * not all {@code isSpaceChar} characters. Collapse their combined runs to make the result
     * stable when Paper normalizes it again (adjacent NBSPs otherwise become adjacent spaces).
     */
    public static String canonicalCommandLine(String raw) {
        if (raw == null) {
            return "";
        }
        String text = raw.trim();
        if (text.startsWith("/")) {
            text = text.substring(1).trim();
        }
        StringBuilder normalized = new StringBuilder(text.length());
        boolean separator = false;
        for (int index = 0; index < text.length(); index++) {
            char value = text.charAt(index);
            if (Character.isWhitespace(value) || value == ' ') {
                separator = normalized.length() > 0;
            } else {
                if (separator) {
                    normalized.append(' ');
                    separator = false;
                }
                normalized.append(value);
            }
        }
        return normalized.toString();
    }

    /**
     * The command line as the framework's own records show it: the remote-command echo and refusal
     * lines in the server log (and so in {@code latest.log} and the panel's log stream), and the
     * {@code target} of the remote-action log.
     * <p>
     * A command a module registered in the {@link SensitiveCommandRegistry} is shown as its canonical
     * command followed by {@code ***} in place of its arguments, for example {@code logadmin ***} for
     * {@code /logadmin reset Steve hunter2}. The canonical form is matched, not the raw text, because
     * that is what is dispatched: a leading {@code "/ "} or a no-break space between the command and
     * its arguments must not hide a registered command. Any other command line is shown exactly as
     * received, as before 6.4.0. Without a framework instance or registry nothing can be registered,
     * so the raw line is returned.
     *
     * @param raw       the command line as received
     * @param canonical the same line after {@link #canonicalCommandLine(String)}
     * @return the text to log and record
     * @since 6.4.0
     */
    public static String loggedCommandLine(String raw, String canonical) {
        UltiTools instance = UltiTools.getInstance();
        SensitiveCommandRegistry registry = instance == null ? null : instance.getSensitiveCommandRegistry();
        if (registry == null || canonical == null) {
            return raw;
        }
        // The canonical form has lost its one optional slash, so a name that starts with a slash needs it back.
        for (String slash : List.of("/", "")) {
            String line = slash + canonical;
            String redacted = registry.redactCommandLine(line);
            if (registry.isSensitive(line) || !redacted.equals(line)) {
                return redacted.substring(slash.length());
            }
        }
        return raw;
    }

    /**
     * The name of an already canonical command line for a log line. Unlike {@link #baseCommandName(String)} it also
     * ends at characters the server does not split a command at, so no argument can be taken for part of the name.
     */
    private static String loggedName(String canonical) {
        // The canonical form has lost its one optional slash; commandName would strip another.
        return SensitiveCommandRegistry.commandName("/" + canonical);
    }

    /** The lower-case, namespace-free name of a canonical command line as the server's dispatch splits it. */
    private static String baseCommandName(String commandLine) {
        int separator = commandLine.indexOf(' ');
        String name = (separator < 0 ? commandLine : commandLine.substring(0, separator)).toLowerCase(Locale.ROOT);
        return name.substring(name.indexOf(':') + 1);
    }

    /**
     * Whether a synchronous command is running inside a panel dispatch on this thread.
     * Authentication handlers use this at execution, so nested aliases cannot bypass the direct
     * text refusal. Their refusal reaches the panel as normal command output.
     *
     * @return true only during a panel dispatch, including synchronous nested dispatches
     */
    public static boolean isPanelDispatch() {
        return PANEL_DISPATCH.get() != null;
    }

    /**
     * Whether completers are running for a panel completion request on this thread. Its input may hold a password,
     * so a framework log line about a failing completer must then leave out the exception's own text.
     *
     * @return true only while such completers run
     */
    public static boolean isPanelCompletion() {
        return PANEL_COMPLETION.get() != null;
    }

    /** Runs {@code completers} with {@link #isPanelCompletion()} true on this thread. */
    static void duringPanelCompletion(Runnable completers) {
        PANEL_COMPLETION.set(Boolean.TRUE);
        try {
            completers.run();
        } finally {
            PANEL_COMPLETION.remove();
        }
    }

    /**
     * Whether {@link #execute} would refuse this line, asked by command completion. Server thread only.
     *
     * @param canonical the line after {@link #canonicalCommandLine(String)}
     * @param spellings {@link #blockedSpellings()}, read once for a whole list of lines
     */
    boolean refuses(String canonical, Map<String, String> spellings) {
        return !canonicalCommandDecision(canonical).isAllowed() || blocklistedTarget(canonical, spellings) != null;
    }

    /**
     * Checks an actual framework command reached during synchronous panel dispatch, rather than
     * attempting to predict how arbitrary aliases or third-party wrappers expand. Called before a
     * BaseCommandExecutor runs help, validators or a body. The outer request's manager supplies the
     * policy, including when the nested command changes sender. No origin is inherited by later tasks.
     *
     * @param sender receives a refusal as ordinary command feedback
     * @param commandLine the resolved command name or invoked alias, followed by its arguments
     * @return whether this panel-originated command was refused; false outside panel dispatch
     * @since 6.5.0
     */
    public static boolean refusePanelCommand(CommandSender sender, String commandLine) {
        return refusePanelCommand(sender, null, commandLine);
    }

    /**
     * Also checks registered names, labels and aliases in both directions. The executor supplies
     * the actual command; the reverse check resolves blocklist entries on the same server thread.
     * Neither check parses wrapper expansion.
     *
     * @param sender receives a refusal as ordinary command feedback
     * @param command the actual command entering the executor, or null for a text-only check
     * @param commandLine the invoked label or resolved name followed by its arguments
     * @return whether the synchronous panel command was refused
     * @since 6.5.0
     */
    public static boolean refusePanelCommand(CommandSender sender, Command command, String commandLine) {
        Dispatch outer = PANEL_DISPATCH.get();
        if (outer == null) {
            return false;
        }
        CommandExecutionManager manager = outer.manager();
        String canonical = canonicalCommandLine(commandLine);
        AccessDecision decision = manager.canonicalCommandDecision(canonical);
        if (decision.isAllowed() && command != null) {
            String matched = manager.blocklistedLabel(command, canonical, manager.blockedSpellings());
            if (matched != null) {
                decision = manager.canonicalCommandDecision(matched + argumentsOf(canonical));
            }
        }
        if (decision.isAllowed()) {
            return false;
        }
        String shown = loggedCommandLine(commandLine, canonical);
        manager.recordCommandDecision(shown, outer.actor(), decision.getMessage());
        frameworkLogger().log(Level.WARNING,
                "[Remote command] Blocked a nested panel command: " + loggedName(canonical));
        sender.sendMessage(resultMessage(decision.getMessage()));
        return true;
    }

    /** Restores the caller's origin even when a nested dispatch throws. */
    private boolean dispatchPanelCommand(CommandSender sender, String command, String actor) {
        Dispatch previous = PANEL_DISPATCH.get();
        PANEL_DISPATCH.set(new Dispatch(this, actor));
        try {
            return Bukkit.dispatchCommand(sender, command);
        } finally {
            if (previous == null) {
                PANEL_DISPATCH.remove();
            } else {
                PANEL_DISPATCH.set(previous);
            }
        }
    }

    /**
     * Fits a result message inside the schema bound and never returns a blank one.
     */
    private static String resultMessage(String message) {
        if (message == null || message.trim().isEmpty()) {
            return "The command could not be completed.";
        }
        if (message.codePointCount(0, message.length()) <= MAX_RESULT_MESSAGE_CHARS) {
            return message;
        }
        return message.substring(0, message.offsetByCodePoints(0, MAX_RESULT_MESSAGE_CHARS));
    }

    private void recordCommandDecision(String command, String actor, String refusal) {
        UltiTools framework = UltiTools.getInstance();
        RemoteActionLog log = framework == null ? null : framework.getRemoteActionLog();
        if (log != null) {
            log.record(refusal == null
                    ? RemoteActionLog.Entry.allowed(Capability.COMMANDS, ACTION_EXECUTE_COMMAND,
                            command, resolveActor(actor))
                    : RemoteActionLog.Entry.denied(Capability.COMMANDS, ACTION_EXECUTE_COMMAND,
                            command, resolveActor(actor), refusal));
        }
    }

    private void executeCaptured(String commandLine, String shown, String actor, CommandResultSink sink) {
        String matched = blocklistedTarget(commandLine, blockedSpellings());
        if (matched != null) {
            // Admission is text-only on the calling thread. Resolve registered spellings on the
            // server thread, including a listed sibling alias, and report the spelling that matched.
            AccessDecision decision = canonicalCommandDecision(matched + argumentsOf(commandLine));
            frameworkLogger().log(Level.WARNING,
                    FrameworkMessages.plain(ManagerKeys.REMOTE_COMMAND_BLOCKED, Arg.string("command", String.valueOf(shown))));
            recordCommandDecision(shown, actor, decision.getMessage());
            sink.blocked(matched, resultMessage(decision.getMessage()));
            return;
        }
        // Paper's feedback sender shares the console's PermissibleBase, so the command runs with
        // console-equivalent permissions; both sendMessage(String) and sendMessage(Component)
        // arrive at the feedback object, which splits a component into one entry per printed line.
        // That sender never echoes to the console, so the feedback object writes whatever arrives
        // after the result was taken to the console itself.
        CapturedFeedback feedback = new CapturedFeedback(loggedName(commandLine),
                LATE_OUTPUT_WINDOW_NANOS, System::nanoTime, CommandExecutionManager::writeToConsole);
        CommandSender sender = Bukkit.getServer().createCommandSender(feedback);
        long started = System.nanoTime();
        boolean accepted;
        try {
            accepted = dispatchPanelCommand(sender, commandLine, actor);
        } catch (Exception | LinkageError ex) {
            commandFailed(commandLine, feedback, sink, ex);
            return;
        } catch (Error fatal) {
            // Answer first, but never swallow a VM failure or other non-linkage Error.
            commandFailed(commandLine, feedback, sink, fatal);
            throw fatal;
        }
        CommandOutput output = new CommandOutput(feedback.take(), sensitiveArguments(commandLine));
        long elapsed = Math.min(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started), MAX_EXECUTION_MS);
        List<String> lines = output.lines();
        if (!accepted) {
            sink.failed(rejectionMessage(lines));
            return;
        }
        BoundedLines bounded = boundLines(lines);
        sink.completed(bounded.lines, maxBytes -> output.formatted(bounded.lines, maxBytes), bounded.truncated,
                elapsed);
    }

    /** What the output of a canonical command line must not repeat: the text its own records replace. */
    private static SensitiveArguments sensitiveArguments(String commandLine) {
        String shown = loggedCommandLine(commandLine, commandLine);
        return shown.equals(commandLine) ? SensitiveArguments.NONE
                : new SensitiveArguments(commandLine, shown.length() - " ***".length());
    }

    /**
     * Resolves the outer label on the server thread and checks every registered spelling against
     * the same text policy as admission. On Paper 1.21.11 {@code bukkit:rl} resolves to
     * {@code reload}; bare {@code rl} does not exist. A listed sibling alias also refuses the
     * command's other spellings. Unknown labels keep their admission decision.
     * <p>
     * Neither lookup expands wrappers, {@code execute run}, functions or {@code commands.yml}
     * aliases into their eventual targets. This is a command-line guard, not a sandbox.
     *
     * @param commandLine the canonical command line, dispatched unchanged
     * @param spellings {@link #blockedSpellings()}
     * @return the normalized name or alias that was refused, or null when the line may run
     */
    private String blocklistedTarget(String commandLine, Map<String, String> spellings) {
        for (Command target : resolvedTargets(commandLine)) {
            String matched = blocklistedLabel(target, commandLine, spellings);
            if (matched != null) {
                return matched;
            }
        }
        return null;
    }

    /** Uses symmetric Bukkit alias metadata, never predictions of wrapper expansion. */
    private String blocklistedLabel(Command target, String commandLine, Map<String, String> spellings) {
        String arguments = argumentsOf(commandLine);
        for (String candidate : registeredLabels(target)) {
            String normalized = baseCommandName(candidate);
            if (!canonicalCommandDecision(normalized + arguments).isAllowed()) {
                return normalized;
            }
        }
        return spellings.get(baseCommandName(commandLine));
    }

    /**
     * Every registered spelling of every blocked command, mapped to the list entry that blocks it. Paper can split a
     * primary command and its aliases into different wrappers, with alias metadata only on the primary, so the
     * configured entry is resolved as well as the typed label. Server thread only.
     */
    Map<String, String> blockedSpellings() {
        Map<String, String> spellings = new HashMap<>();
        for (String entry : blockedCommands) {
            String normalized = baseCommandName(entry);
            for (Command blocked : resolvedTargets(normalized)) {
                for (String candidate : registeredLabels(blocked)) {
                    spellings.putIfAbsent(baseCommandName(candidate), normalized);
                }
            }
        }
        return spellings;
    }

    /** A third-party command may return null instead of an empty alias list. */
    private static List<String> registeredLabels(Command command) {
        List<String> labels = new ArrayList<>();
        labels.add(command.getName());
        labels.add(command.getLabel());
        List<String> aliases = command.getAliases();
        if (aliases != null) {
            labels.addAll(aliases);
        }
        return labels;
    }

    /**
     * Every command the server's command map resolves this line's label to, at most two and at most
     * one per distinct resolved name.
     *
     * @param commandLine the canonical command line
     * @return the resolved commands, empty when there is no server or no command map
     */
    private static List<Command> resolvedTargets(String commandLine) {
        if (Bukkit.getServer() == null) {
            return Collections.emptyList();
        }
        CommandMap commandMap = Bukkit.getServer().getCommandMap();
        if (commandMap == null) {
            return Collections.emptyList();
        }
        List<Command> targets = new ArrayList<>(2);
        addResolvedTarget(targets, commandMap.getCommand(label(commandLine)));
        addResolvedTarget(targets, commandMap.getCommand(baseCommandName(commandLine)));
        return targets;
    }

    /** Adds {@code resolved} unless an already-added command carries the same name. */
    private static void addResolvedTarget(List<Command> targets, Command resolved) {
        if (resolved == null) {
            return;
        }
        for (Command known : targets) {
            if (known.getName().equalsIgnoreCase(resolved.getName())) {
                return;
            }
        }
        targets.add(resolved);
    }

    /** The first token of a canonical command line, namespace included, or "" for an empty line. */
    private static String label(String commandLine) {
        int separator = commandLine.indexOf(' ');
        return separator < 0 ? commandLine : commandLine.substring(0, separator);
    }

    /** The arguments of a canonical command line including the leading space, or "" without any. */
    private static String argumentsOf(String commandLine) {
        int separator = commandLine.indexOf(' ');
        return separator < 0 ? "" : commandLine.substring(separator);
    }

    private static void commandFailed(String commandLine, CapturedFeedback feedback, CommandResultSink sink,
                                      Throwable failure) {
        feedback.take();
        // Paper puts the whole command line into the exception, and a cause can quote an argument. When the line has
        // something to hide, no message is logged or answered: the exception types and stack frames stay.
        boolean sensitive = !loggedCommandLine(commandLine, commandLine).equals(commandLine);
        Throwable logged = sensitive ? withoutMessages(failure, Collections.newSetFromMap(new IdentityHashMap<>()))
                : failure;
        frameworkLogger().log(Level.WARNING,
                FrameworkMessages.plain(ManagerKeys.REMOTE_COMMAND_FAILED, Arg.string("command", loggedName(commandLine))), logged);
        sink.failed(resultMessage(sensitive ? "The command threw " + rootType(logged) : failure.getMessage()));
    }

    /** The type name of the innermost cause of an exception made by {@link #withoutMessages(Throwable, Set)}. */
    private static String rootType(Throwable outline) {
        Throwable root = outline;
        while (root.getCause() != null) {
            root = root.getCause();
        }
        return root.toString();
    }

    /** A copy of {@code failure} with its causes and suppressed exceptions that keeps only types and stack frames. */
    private static Throwable withoutMessages(Throwable failure, Set<Throwable> seen) {
        if (failure == null || !seen.add(failure)) {
            return null;
        }
        FailureOutline outline = new FailureOutline(failure, withoutMessages(failure.getCause(), seen));
        for (Throwable suppressed : failure.getSuppressed()) {
            Throwable copy = withoutMessages(suppressed, seen);
            if (copy != null) {
                outline.addSuppressed(copy);
            }
        }
        return outline;
    }

    /** Prints as the original exception without its message. */
    private static final class FailureOutline extends Exception {
        private static final long serialVersionUID = 1L;

        private FailureOutline(Throwable original, Throwable cause) {
            super(original.getClass().getName(), cause);
            setStackTrace(original.getStackTrace());
        }

        @Override
        public String toString() {
            return getMessage();
        }
    }

    private static Logger frameworkLogger() {
        UltiTools framework = UltiTools.getInstance();
        return framework == null ? Logger.getLogger("UltiTools") : framework.getLogger();
    }

    /**
     * Writes one late output line of a panel command to the server console: the server's own
     * logger, at {@code INFO}, with the text unchanged. The local console and log files keep the
     * text as printed, like every console line; the log stream picks the record up from the
     * {@code java.util.logging} root logger and redacts registered sensitive commands
     * ({@link com.ultikits.ultitools.websocket.SensitiveCommandRegistry}) on its way to UltiCloud,
     * exactly as for any other console line.
     */
    static void writeToConsole(String line) {
        Bukkit.getLogger().log(Level.INFO, line);
    }

    /**
     * The feedback of one v2 panel command, handed to Paper's capturing sender.
     * <p>
     * Until {@link #take()} every printed line is kept for the {@code command.result}. From then on
     * a line is written to the console through {@code console} instead, so output a command prints
     * after its dispatch returned (an asynchronous body, a scheduled reply) is not lost: it lands in
     * the result or on the console, exactly once, whichever thread prints it. The lock makes the
     * hand-over atomic; the console is written outside it.
     * <p>
     * <b>Bounded lifetime.</b> Taking the result releases the captured lines, so a sender that a
     * command or another plugin keeps holds only this small object. Late lines are forwarded for
     * {@code windowNanos} after the result was taken; after that they are dropped, and one WARNING
     * names the command (never its arguments, which can carry a secret) so the operator knows why.
     */
    static final class CapturedFeedback implements Consumer<Component> {
        private final String commandName;
        private final long windowNanos;
        private final LongSupplier clock;
        private final Consumer<String> console;
        private final Object lock = new Object();
        /** The lines kept for the result, or {@code null} once taken. Guarded by {@link #lock}. */
        private List<CommandOutput.Line> captured = new ArrayList<>();
        /** The {@link #clock} reading when the result was taken. Guarded by {@link #lock}. */
        private long takenAt;
        /** Whether the dropped-output warning was logged. Guarded by {@link #lock}. */
        private boolean expiryReported;

        CapturedFeedback(String commandName, long windowNanos, LongSupplier clock, Consumer<String> console) {
            this.commandName = commandName;
            this.windowNanos = windowNanos;
            this.clock = clock;
            this.console = console;
        }

        @Override
        public void accept(Component component) {
            List<CommandOutput.Line> lines = CommandOutput.split(component);
            if (lines.isEmpty()) {
                return;
            }
            boolean reportExpiry = false;
            synchronized (lock) {
                if (captured != null) {
                    captured.addAll(lines);
                    return;
                }
                if (clock.getAsLong() - takenAt > windowNanos) {
                    if (expiryReported) {
                        return;
                    }
                    expiryReported = true;
                    reportExpiry = true;
                }
            }
            if (reportExpiry) {
                UltiTools instance = UltiTools.getInstance();
                if (instance != null) {
                    instance.getLogger().log(Level.WARNING,
                            "[Remote command] Output of the panel command '" + commandName + "' arrived more than "
                                    + TimeUnit.NANOSECONDS.toMinutes(windowNanos) + " minutes after it returned and "
                                    + "was not written to the console.");
                }
                return;
            }
            for (CommandOutput.Line line : lines) {
                console.accept(line.text());
            }
        }

        /**
         * Takes the lines printed so far for the result and switches later lines to the console.
         *
         * @return the captured lines; empty when they were already taken
         */
        List<CommandOutput.Line> take() {
            synchronized (lock) {
                List<CommandOutput.Line> taken = captured;
                if (taken == null) {
                    return new ArrayList<>();
                }
                captured = null;
                takenAt = clock.getAsLong();
                return taken;
            }
        }
    }

    /**
     * Turns the feedback a refused command printed into the failure message.
     * <p>
     * With the capturing sender the server's own reply — Paper's unknown-command line, a Bukkit
     * command's usage text — arrives here instead of reaching the console, so it is the only reply
     * the panel can get and it must not be dropped. The lines are bounded exactly as successful
     * output is ({@value #MAX_OUTPUT_LINE_CHARS} code points per line, at most
     * {@value #MAX_OUTPUT_LINES} lines) and then cut to the message bound, which is the schema
     * slot they travel in.
     *
     * @param lines feedback captured before {@code dispatchCommand} returned
     * @return the joined reply, or {@link #NOT_ACCEPTED_WITHOUT_REPLY} when nothing was printed
     */
    private static String rejectionMessage(List<String> lines) {
        if (lines.isEmpty()) {
            return NOT_ACCEPTED_WITHOUT_REPLY;
        }
        return resultMessage(String.join("\n", boundLines(lines).lines));
    }

    /**
     * Copies {@code lines} under the {@code command.result} output caps: every line cut to
     * {@value #MAX_OUTPUT_LINE_CHARS} code points and the list to {@value #MAX_OUTPUT_LINES}
     * entries, reporting whether anything was cut.
     */
    private static BoundedLines boundLines(List<String> lines) {
        boolean truncated = false;
        List<String> bounded = new ArrayList<>(lines.size());
        for (String line : lines) {
            if (line.codePointCount(0, line.length()) > MAX_OUTPUT_LINE_CHARS) {
                bounded.add(line.substring(0, line.offsetByCodePoints(0, MAX_OUTPUT_LINE_CHARS)));
                truncated = true;
            } else {
                bounded.add(line);
            }
        }
        if (bounded.size() > MAX_OUTPUT_LINES) {
            return new BoundedLines(new ArrayList<>(bounded.subList(0, MAX_OUTPUT_LINES)), true);
        }
        return new BoundedLines(bounded, truncated);
    }

    /** Output lines inside the schema caps, plus whether the caps forced a cut. */
    private static final class BoundedLines {
        private final List<String> lines;
        private final boolean truncated;

        private BoundedLines(List<String> lines, boolean truncated) {
            this.lines = lines;
            this.truncated = truncated;
        }
    }
    
    /**
     * The action-log {@code actor} field — the inbound {@code executor} field verbatim, or the
     * literal {@code "panel"} when absent. Mirrors
     * {@code PluginInitiationUtils.resolveActor(JsonObject)} exactly: the framework cannot
     * attribute a remote command to an individual panel operator today (see
     * {@link RemoteActionLog.Entry}'s javadoc), so this never invents a per-operator identity.
     */
    private static String resolveActor(String executor) {
        return executor != null ? executor : "panel";
    }
}
