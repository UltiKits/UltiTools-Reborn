package com.ultikits.ultitools.manager;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.ParseResults;
import com.mojang.brigadier.context.CommandContextBuilder;
import com.mojang.brigadier.suggestion.Suggestion;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandMap;
import org.bukkit.command.CommandSender;
import org.bukkit.util.StringUtil;

/**
 * What the server suggests for an unfinished command line, asked the way Paper's console asks it: command names from
 * the command map, a Bukkit command's own completer, and Brigadier for vanilla commands and commands registered
 * through Paper's API. Server thread only.
 * <p>
 * Bukkit completers are called here and not through Brigadier or {@link CommandMap#tabComplete}: on a failing
 * completer Paper writes the typed text into its log or into a {@code ServerExceptionEvent}. Every failure leaves
 * this class as an exception instead, which the caller reports without its text.
 */
final class CommandCompleter {

    private static final String VANILLA_WRAPPER = "org.bukkit.craftbukkit.command.VanillaCommandWrapper";

    private final CommandExecutionManager policy;
    private final Map<String, String> blocked;
    private final CommandSender sender;

    /**
     * Suggestions before the policy filter and the contract's limits.
     *
     * @param start  where in the line a chosen suggestion replaces the text up to the end
     * @param before the (nested) command line in front of the suggestion, which the policy is checked with
     * @param texts  the suggestions; other plugins may supply {@code null}, empty or overlong ones
     */
    record Found(int start, String before, Collection<String> texts) {
        static Found none(String line) {
            return new Found(line.length(), line, List.of());
        }

        private Found nestedAt(int offset) {
            return new Found(start + offset, before, texts);
        }
    }

    /** Paper's live dispatcher and the sender as Brigadier sees it. */
    record Brigadier(CommandDispatcher<Object> dispatcher, Object source) { }

    /** Names the registered command whose completer failed; the cause's text can quote the input. */
    static final class CompleterFailure extends RuntimeException {
        private static final long serialVersionUID = 1L;

        private CompleterFailure(String command, Throwable cause) {
            super("the completer of /" + command, cause);
        }
    }

    CommandCompleter(CommandExecutionManager policy, CommandSender sender) {
        this.policy = policy;
        this.blocked = policy.blockedSpellings();
        this.sender = sender;
    }

    /** Whether the panel may not run this line, so nothing is suggested for it. */
    boolean refuses(String line) {
        return policy.refuses(CommandExecutionManager.canonicalCommandLine("/" + line), blocked);
    }

    /**
     * @param line a command line without its optional slash, with single spaces and at most one at its end
     * @return the suggestions; complete already unless a Brigadier command computes them on another thread
     */
    CompletableFuture<Found> complete(String line) throws ReflectiveOperationException {
        CommandMap commands = Bukkit.getServer().getCommandMap();
        int space = line.indexOf(' ');
        if (space < 0) {
            return CompletableFuture.completedFuture(new Found(0, "", names(commands, line)));
        }
        String label = line.substring(0, space);
        Command command = refuses(line) ? null : commands.getCommand(label);
        if (command == null || !command.testPermissionSilent(sender)) {
            return CompletableFuture.completedFuture(Found.none(line));
        }
        if (isBrigadier(command)) {
            return complete(line, brigadier());
        }
        try {
            List<String> texts = command.tabComplete(sender, label, line.substring(space + 1).split(" ", -1), null);
            return CompletableFuture.completedFuture(lastWord(line, texts));
        } catch (RuntimeException | LinkageError failure) {
            throw new CompleterFailure(command.getName(), failure);
        }
    }

    /** Asks Brigadier; a command line nested by {@code execute ... run} is completed, and refused, as its own line. */
    CompletableFuture<Found> complete(String typed, Brigadier brigadier) throws ReflectiveOperationException {
        // The command map ignores the case of a command name, Brigadier does not.
        int name = Math.max(0, typed.indexOf(' '));
        String line = typed.substring(0, name).toLowerCase(Locale.ROOT) + typed.substring(name);
        CommandDispatcher<Object> dispatcher = brigadier.dispatcher();
        ParseResults<Object> parsed = dispatcher.parse(line, brigadier.source());
        int nested = 0;
        for (CommandContextBuilder<Object> context = parsed.getContext(); context != null; context = context.getChild()) {
            if (context.getRootNode() == dispatcher.getRoot()) {
                nested = context.getRange().getStart();
            }
        }
        if (nested > 0) {
            int offset = nested;
            return complete(line.substring(offset)).thenApply(found -> found.nestedAt(offset));
        }
        return dispatcher.getCompletionSuggestions(parsed).thenApply(suggestions -> {
            // Brigadier has already widened every suggestion to one common range.
            int start = suggestions.isEmpty() ? line.length() : suggestions.getRange().getStart();
            return new Found(start, line.substring(0, start),
                    suggestions.getList().stream().map(Suggestion::getText).toList());
        });
    }

    /**
     * Command names from an event for the first word. The event's buffer starts with a slash that is not part of the
     * name, and a listener may answer with it; a name that is registered with a slash, such as {@code /wand}, stays.
     */
    static List<String> namesFromEvent(List<String> texts) {
        CommandMap commands = Bukkit.getServer().getCommandMap();
        List<String> names = new ArrayList<>();
        for (String text : texts) {
            String name = text;
            while (name != null && name.startsWith("/") && commands.getCommand(name) == null) {
                name = name.substring(1);
            }
            names.add(name);
        }
        return names;
    }

    /** Suggestions from a completer or an event, which replace the last word and may not be filtered by it. */
    static Found lastWord(String line, Collection<String> texts) {
        int start = line.lastIndexOf(' ') + 1;
        return new Found(start, line.substring(0, start), matching(texts, line.substring(start)));
    }

    /** Paper's console keeps what starts with the word, or else what contains it, ignoring case. */
    private static Collection<String> matching(Collection<String> texts, String word) {
        if (texts == null || word.isEmpty()) {
            return texts == null ? List.of() : texts;
        }
        String wanted = word.toLowerCase(Locale.ROOT);
        List<String> starting = new ArrayList<>();
        List<String> containing = new ArrayList<>();
        for (String text : texts) {
            String lower = text == null ? "" : text.toLowerCase(Locale.ROOT);
            if (lower.isEmpty() || lower.startsWith(wanted)) {
                starting.add(text);
            } else if (lower.contains(wanted)) {
                containing.add(text);
            }
        }
        return starting.stream().allMatch(text -> text == null || text.isEmpty()) && !containing.isEmpty()
                ? containing : starting;
    }

    /** The names the sender may use that start with {@code prefix}; the policy filter runs on the way out. */
    private Collection<String> names(CommandMap commands, String prefix) {
        List<String> names = new ArrayList<>();
        for (Map.Entry<String, Command> entry : commands.getKnownCommands().entrySet()) {
            if (StringUtil.startsWithIgnoreCase(entry.getKey(), prefix)
                    && entry.getValue().testPermissionSilent(sender)) {
                names.add(entry.getKey());
            }
        }
        names.sort(String.CASE_INSENSITIVE_ORDER);
        return names;
    }

    private static boolean isBrigadier(Command command) {
        for (Class<?> type = command.getClass(); type != null; type = type.getSuperclass()) {
            if (VANILLA_WRAPPER.equals(type.getName())) {
                return true;
            }
        }
        return false;
    }

    /**
     * Paper's API offers no way to complete vanilla commands with their replacement range, so the public accessors
     * of the server itself are used, as its console does.
     */
    @SuppressWarnings("unchecked")
    private Brigadier brigadier() throws ReflectiveOperationException {
        Object server = call(Bukkit.getServer(), "getServer");
        Object dispatcher = call(call(server, "getCommands"), "getDispatcher");
        return new Brigadier((CommandDispatcher<Object>) dispatcher, call(sender, "asVanilla"));
    }

    private static Object call(Object target, String method) throws ReflectiveOperationException {
        return target.getClass().getMethod(method).invoke(target);
    }
}
