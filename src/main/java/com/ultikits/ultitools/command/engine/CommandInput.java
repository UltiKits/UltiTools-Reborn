package com.ultikits.ultitools.command.engine;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.tree.ArgumentCommandNode;
import com.mojang.brigadier.tree.CommandNode;
import com.mojang.brigadier.tree.LiteralCommandNode;

/** Command-local text and the absolute starts of that text and its completion label. */
record CommandInput(String text, int start, int labelStart) {
    static CommandInput from(CommandContext<?> context) {
        // Follow any remaining redirects to the context that owns the mapped command.
        var command = context.getLastChild();
        int start = command.getRange().getStart();
        String input = command.getInput();
        // An alias redirects directly to the registered literal, leaving its spelling
        // in the preceding context and only the arguments in this one.
        if (start > 0 && command.getRootNode() instanceof LiteralCommandNode<?>) {
            start = input.lastIndexOf(' ', start - 2) + 1;
            // Player requests retain the slash that Paper skipped. The child context
            // cannot distinguish a literal slash parsed at cursor zero (see #1654).
            if (start == 0 && input.startsWith("/")) return new CommandInput(input, start, 1);
        }
        return new CommandInput(input.substring(start), start, start);
    }

    String completionLabel() {
        return executionLabel().substring(labelStart - start);
    }

    // Execution has already consumed the command prefix. Any remaining slash is literal.
    String executionLabel() {
        return text.split("\\s+", 2)[0];
    }

    /** The typed text split at whitespace, quotes included. The panel blocklist depends on this form. */
    String[] rawArgs() {
        int separator = text.indexOf(' ');
        if (separator < 0) return new String[0];
        return text.substring(separator + 1).split("\\s+", -1);
    }

    /**
     * Like {@link #rawArgs()}, but a quoted argument parsed before the one that starts at {@code cursor}
     * is one entry without its quotes.
     */
    String[] completionArgs(CommandContext<?> context, int cursor) {
        List<String> args = new ArrayList<>();
        int from = text.indexOf(' ');
        for (var parsed : context.getLastChild().getNodes()) {
            var range = parsed.getRange();
            if (range.getStart() >= cursor) break;
            String value = quotedValue(parsed.getNode(), text.substring(range.getStart() - start, range.getEnd() - start));
            if (value == null) continue;
            List<String> between = split(text.substring(from, range.getStart() - start));
            args.addAll(between.subList(1, between.size() - 1));
            args.add(value);
            from = range.getEnd() - start;
        }
        if (args.isEmpty()) return rawArgs();
        List<String> rest = split(text.substring(from));
        args.addAll(rest.subList(1, rest.size()));
        return args.toArray(String[]::new);
    }

    /** Splits text that starts at a separator, so the first entry is always empty. */
    private static List<String> split(String text) { return Arrays.asList(text.split("\\s+", -1)); }

    /** In a raw argument, quotes are ordinary characters. */
    private static String quotedValue(CommandNode<?> node, String typed) {
        return node instanceof ArgumentCommandNode<?, ?> argument && !ArgumentMapping.raw(argument.getType())
                ? TokenArgumentType.unquote(typed) : null;
    }
}
