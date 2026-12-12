package com.ultikits.ultitools.command.engine;

import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.FloatArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.LongArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.tree.ArgumentCommandNode;
import com.mojang.brigadier.tree.CommandNode;
import com.ultikits.ultitools.command.BrigadierCommand;
import io.papermc.paper.command.brigadier.CommandSourceStack;

/** Describes hand-written shapes without capturing their command callbacks in a signature. */
final class HandWrittenCommands {
    private static final AtomicLong CUSTOM_PARSER_ID = new AtomicLong();

    private HandWrittenCommands() { /* Static tree compiler. */ }

    static CompiledCommand compile(BrigadierCommand command) {
        var root = command.node();
        var aliases = List.copyOf(command.aliases());
        Map<CommandNode<CommandSourceStack>, String> paths = new IdentityHashMap<>();
        index(root, "", paths);
        StringBuilder signature = new StringBuilder(command.getClass().getName()).append('|').append(aliases);
        append(root, signature, paths);
        return new CompiledCommand(root.getLiteral(), aliases, command.description(), root, signature.toString());
    }

    private static void index(CommandNode<CommandSourceStack> node, String path,
            Map<CommandNode<CommandSourceStack>, String> paths) {
        paths.put(node, path);
        for (var child : node.getChildren()) index(child, path + '/' + child.getName(), paths);
    }

    // ProxyTreeFactory keeps the parser itself. Unknown parsers must wait for fresh registration.
    static boolean hasCustomParser(CommandNode<CommandSourceStack> node) {
        if (node instanceof ArgumentCommandNode<CommandSourceStack, ?> argument
                && builtInSignature(argument.getType()) == null) return true;
        return node.getChildren().stream().anyMatch(HandWrittenCommands::hasCustomParser);
    }

    private static String builtInSignature(ArgumentType<?> type) {
        return switch (type) {
            case IntegerArgumentType value -> "int:" + value.getMinimum() + ':' + value.getMaximum();
            case LongArgumentType value -> "long:" + value.getMinimum() + ':' + value.getMaximum();
            case FloatArgumentType value -> "float:" + value.getMinimum() + ':' + value.getMaximum();
            case DoubleArgumentType value -> "double:" + value.getMinimum() + ':' + value.getMaximum();
            case StringArgumentType value -> "string:" + value.getType();
            case BoolArgumentType ignored -> "bool";
            default -> null;
        };
    }

    private static void append(CommandNode<CommandSourceStack> node, StringBuilder signature,
            Map<CommandNode<CommandSourceStack>, String> paths) {
        signature.append('(').append(node.getName()).append(':').append(node.getClass().getName())
                .append(':').append(node.getCommand() != null).append(':').append(node.isFork())
                .append(':').append(node.getRedirectModifier() != null);
        if (node instanceof ArgumentCommandNode<CommandSourceStack, ?> argument) {
            String parser = builtInSignature(argument.getType());
            signature.append(':').append(parser == null ? "custom:" + CUSTOM_PARSER_ID.incrementAndGet() : parser)
                    .append(':').append(argument.getCustomSuggestions() != null);
        }
        var redirect = node.getRedirect();
        if (redirect != null) {
            String path = paths.get(redirect);
            signature.append("->").append(path == null
                    ? "external:" + redirect.getName() + ':' + System.identityHashCode(redirect) : path);
        }
        node.getChildren().forEach(child -> append(child, signature, paths));
        signature.append(')');
    }
}
