package com.ultikits.ultitools.command.engine;

import com.mojang.brigadier.context.CommandContext;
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

    String[] rawArgs() {
        int separator = text.indexOf(' ');
        if (separator < 0) return new String[0];
        return text.substring(separator + 1).split("\\s+", -1);
    }
}
