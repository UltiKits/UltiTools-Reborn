package com.ultikits.ultitools.command.engine;

import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.Predicate;
import com.mojang.brigadier.Command;
import com.mojang.brigadier.Message;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.ArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.context.CommandContextBuilder;
import com.mojang.brigadier.context.ParsedCommandNode;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import com.mojang.brigadier.tree.ArgumentCommandNode;
import com.mojang.brigadier.tree.CommandNode;
import com.mojang.brigadier.tree.LiteralCommandNode;
import com.ultikits.ultitools.abstracts.command.BaseCommandExecutor;
import com.ultikits.ultitools.abstracts.command.CommandKeys;
import com.ultikits.ultitools.abstracts.command.CommandRuntime;
import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.text.Text;
import io.papermc.paper.command.brigadier.MessageComponentSerializer;
import com.ultikits.ultitools.annotations.command.CmdMapping;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import org.bukkit.command.CommandSender;

/** Shared framework replies for Paper-retained callbacks and unavailable-literal syntax events. */
final class FrameworkReplies {
    private final BaseCommandExecutor executor;
    private final LiteralCommandNode<CommandSourceStack> original;
    private final Redispatch redispatch;
    private final ThreadLocal<Boolean> retrying = new ThreadLocal<>();

    @FunctionalInterface interface Redispatch {
        int run(String input, CommandSourceStack source) throws CommandSyntaxException;
    }

    FrameworkReplies(BaseCommandExecutor executor, LiteralCommandNode<CommandSourceStack> original, Redispatch redispatch) {
        this.executor = executor;
        this.original = original;
        this.redispatch = redispatch;
    }

    LiteralCommandNode<CommandSourceStack> tree() {
        return (LiteralCommandNode<CommandSourceStack>) decorate(original, null, Set.of());
    }

    private CommandNode<CommandSourceStack> decorate(CommandNode<CommandSourceStack> node,
            CommandNode<CommandSourceStack> parent, Set<String> above) {
        Command<CommandSourceStack> body = node.getCommand();
        boolean replyOnly = body == null || (parent == null && !(body instanceof CommandTreeCompiler.MappingCommand));
        ArgumentBuilder<CommandSourceStack, ?> builder;
        Set<String> path = new HashSet<>(above);
        if (node instanceof ArgumentCommandNode<CommandSourceStack, ?> argument) {
            path.add(node.getName());
            builder = argument.createBuilder().suggests(this::suggestFromTree);
            // Case recovery can dispatch a matching literal even when an argument parsed first.
            if (parent.getChildren().stream().anyMatch(child ->
                    child instanceof LiteralCommandNode && containsRestricted(child))) {
                builder.requires(new CommandTreeCompiler.Requirement(true, node.getRequirement()));
            }
        } else {
            builder = node.createBuilder();
        }
        builder.executes(context -> execute(context, body, replyOnly));
        node.getChildren().forEach(child -> builder.then(decorate(child, node, path)));
        addFallback(node, builder, path);
        return builder.build();
    }

    private static boolean containsRestricted(CommandNode<CommandSourceStack> node) {
        return node.getRequirement() instanceof CommandTreeCompiler.Requirement requirement && requirement.restricted()
                || node.getChildren().stream().anyMatch(FrameworkReplies::containsRestricted);
    }

    private void addFallback(CommandNode<CommandSourceStack> node,
            ArgumentBuilder<CommandSourceStack, ?> builder, Set<String> path) {
        if (greedy(node)) return;
        String name = "args";
        while (node.getChild(name) != null || path.contains(name)) name += "_";
        // No custom suggestions: a fallback must not create an ask-server completion node.
        var fallback = RequiredArgumentBuilder.<CommandSourceStack, String>argument(name, StringArgumentType.greedyString())
                .executes(this::reply);
        // The client can reparse a restricted argument through the greedy sibling at any ancestor.
        if (node.getChildren().stream().anyMatch(FrameworkReplies::containsRestricted)) {
            fallback.requires(new CommandTreeCompiler.Requirement(true, source -> true));
        }
        builder.then(fallback);
    }

    private int execute(CommandContext<CommandSourceStack> context, Command<CommandSourceStack> body, boolean replyOnly)
            throws CommandSyntaxException {
        if (replyOnly) return reply(context);
        if (!Boolean.TRUE.equals(retrying.get()) && needsRewrite(context)) return reply(context);
        try {
            return body.run(context);
        } catch (CommandSyntaxException failure) {
            return invocationFailure(context, failure);
        }
    }

    private boolean needsRewrite(CommandContext<CommandSourceStack> context) {
        if (context.getRange().getStart() > 0) return redirectedArgumentMatchesLiteral(context);
        CommandNode<CommandSourceStack> parent = original;
        int start = CommandInput.from(context).start();
        for (var parsed : context.getNodes()) {
            if (parsed.getRange().getStart() == start) continue;
            CommandNode<CommandSourceStack> node = parent.getChild(parsed.getNode().getName());
            if (node == null) return true;
            if (argumentMatchesLiteral(parent, parsed, context.getInput())) return true;
            parent = node;
        }
        return false;
    }

    /** A redirect can start at any depth. Follow the parsed path from its actual target. */
    private static boolean redirectedArgumentMatchesLiteral(CommandContext<CommandSourceStack> context) {
        var parent = context.getRootNode();
        for (var parsed : context.getNodes()) {
            if (argumentMatchesLiteral(parent, parsed, context.getInput())) return true;
            parent = parsed.getNode();
        }
        return false;
    }

    private static boolean argumentMatchesLiteral(CommandNode<CommandSourceStack> parent,
            ParsedCommandNode<CommandSourceStack> parsed, String input) {
        if (!(parsed.getNode() instanceof ArgumentCommandNode<?, ?>)) return false;
        StringReader reader = new StringReader(input);
        reader.setCursor(parsed.getRange().getStart());
        return literal(parent, token(reader)) != null;
    }

    private CompletableFuture<Suggestions> suggestFromTree(CommandContext<CommandSourceStack> context, SuggestionsBuilder builder) {
        if (!original.canUse(context.getSource())) return builder.buildFuture();
        var input = CommandInput.from(context);
        var dispatcher = new CommandDispatcher<CommandSourceStack>();
        var root = new LiteralCommandNode<CommandSourceStack>(input.completionLabel(), original.getCommand(), original.getRequirement(),
                original.getRedirect(), original.getRedirectModifier(), original.isFork());
        visibleChildren(original, root, context.getSource());
        dispatcher.getRoot().addChild(root);
        var reader = new StringReader(builder.getInput());
        reader.setCursor(input.labelStart());
        return dispatcher.getCompletionSuggestions(dispatcher.parse(reader, context.getSource()));
    }

    // Brigadier selects exact literals before checking canUse. Filter siblings before
    // selection, but only expand a node once its token parsed and more input follows.
    private static void visibleChildren(CommandNode<CommandSourceStack> node,
            CommandNode<CommandSourceStack> view, CommandSourceStack source) {
        for (var child : node.getChildren()) {
            if (!child.canUse(source)) continue;
            if (child.getChildren().isEmpty()) view.addChild(child);
            else if (child instanceof ArgumentCommandNode<CommandSourceStack, ?> argument) {
                view.addChild(argumentView(argument));
            } else {
                view.addChild(new LiteralCommandNode<>(child.getName(), child.getCommand(), child.getRequirement(),
                        child.getRedirect(), child.getRedirectModifier(), child.isFork()) {
                    @Override public void parse(StringReader reader, CommandContextBuilder<CommandSourceStack> context)
                            throws CommandSyntaxException {
                        super.parse(reader, context);
                        if (reader.canRead()) visibleChildren(child, this, context.getSource());
                    }
                });
            }
        }
    }

    private static <T> ArgumentCommandNode<CommandSourceStack, T> argumentView(
            ArgumentCommandNode<CommandSourceStack, T> argument) {
        return new ArgumentCommandNode<>(argument.getName(), argument.getType(), argument.getCommand(),
                argument.getRequirement(), argument.getRedirect(), argument.getRedirectModifier(),
                argument.isFork(), argument.getCustomSuggestions()) {
            @Override public void parse(StringReader reader, CommandContextBuilder<CommandSourceStack> context)
                    throws CommandSyntaxException {
                super.parse(reader, context);
                if (reader.canRead()) visibleChildren(argument, this, context.getSource());
            }
        };
    }

    private static boolean greedy(CommandNode<CommandSourceStack> node) {
        return node instanceof ArgumentCommandNode<CommandSourceStack, ?> argument
                && argument.getType() instanceof StringArgumentType string
                && string.getType() == StringArgumentType.StringType.GREEDY_PHRASE;
    }

    private int invocationFailure(CommandContext<CommandSourceStack> context, CommandSyntaxException failure)
            throws CommandSyntaxException {
        if (!(failure.getType() instanceof TypeParserArgumentType.ParserFailure)) return reply(context);
        var invocation = new CommandInvocation(executor, original.getLiteral());
        if (!invocation.refused(context) && !executor.refuseWhileOff(invocation.context(context))) {
            sendArgumentError(context.getSource().getSender(), failure.getRawMessage());
        }
        return Command.SINGLE_SUCCESS;
    }

    int reply(String input, CommandSourceStack source) throws CommandSyntaxException {
        return reply(new CommandContextBuilder<>(new CommandDispatcher<>(), source, original, 0).build(input));
    }

    private int reply(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
        if (new CommandInvocation(executor, original.getLiteral()).refused(context)) return Command.SINGLE_SUCCESS;
        String input = CommandInput.from(context).text();
        Walk walk = walk(input, context.getSource());
        if (walk.missingPermission() == null && !walk.canonical().equals(input) && !Boolean.TRUE.equals(retrying.get())) {
            return redispatchCanonical(context, walk);
        }
        sendReply(context, walk);
        return Command.SINGLE_SUCCESS;
    }

    /** A syntax failure is ours only when a usable prefix reaches an unavailable literal. */
    boolean unavailableLiteral(String input, CommandSourceStack source) {
        if (!original.canUse(source)) return false;
        StringReader reader = new StringReader(input);
        token(reader);
        reader.skipWhitespace();
        CommandNode<CommandSourceStack> parent = original;
        try {
            while (reader.canRead()) {
                Step step = next(parent, reader, source);
                if (step == null) return false;
                if (!step.node().canUse(source)) return step.literal() != null;
                parent = step.node();
                reader.setCursor(step.end());
                reader.skipWhitespace();
            }
        } catch (CommandSyntaxException failure) {
            return false;
        }
        return false;
    }

    private int redispatchCanonical(CommandContext<CommandSourceStack> context, Walk walk) throws CommandSyntaxException {
        retrying.set(true);
        try {
            return redispatch.run(walk.canonical(), context.getSource());
        } catch (CommandSyntaxException failure) {
            // A normalized prefix may expose the same unavailable exact literal before a callback.
            sendReply(context, walk);
            return Command.SINGLE_SUCCESS;
        } finally {
            retrying.remove();
        }
    }

    private void sendReply(CommandContext<CommandSourceStack> context, Walk walk) {
        var sender = context.getSource().getSender();
        if (walk.missingPermission() != null) {
            CommandRuntime.messages().send(sender, Text.of(CommandKeys.NO_PERMISSION,
                    Arg.string("permission", walk.missingPermission())));
        } else if (executor.refuseWhileOff(new CommandInvocation(executor, original.getLiteral()).context(context))) {
            return;
        } else if (walk.parseError() != null) {
            sendArgumentError(sender, walk.parseError());
        } else if (walk.depth() == 0) {
            CommandRuntime.messages().send(sender, Text.of(CommandKeys.UNKNOWN,
                    Arg.string("label", original.getLiteral()), Arg.string("help", executor.helpCommand())));
            executor.handleGatedHelp(new CommandInvocation(executor, original.getLiteral()).context(context));
        } else {
            sendUsages(context, walk, sender);
        }
    }

    private void sendUsages(CommandContext<CommandSourceStack> context, Walk walk, CommandSender sender) {
        Set<String> formats = new LinkedHashSet<>();
        collectUsages(walk.deepest(), context.getSource(), formats);
        if (formats.isEmpty() && walk.deepest().getName().equalsIgnoreCase(executor.helpCommand())) {
            formats.add(executor.helpCommand());
        }
        for (String format : formats) {
            CommandRuntime.messages().send(sender, Text.of(CommandKeys.USAGE,
                    Arg.string("label", original.getLiteral()), Arg.string("format", format)));
        }
    }

    private static void sendArgumentError(CommandSender sender, Message message) {
        if (message instanceof TextMessage reply) {
            CommandRuntime.messages().send(sender, reply.text());
            return;
        }
        CommandRuntime.messages().send(sender, Text.of(CommandKeys.ARGUMENT_ERROR, argumentError(message)));
    }

    private static Arg argumentError(Message message) {
        if (message instanceof TypeParserArgumentType.LocalizedMessage localized) return Arg.text("error", localized.text());
        if (message instanceof DurationTypeParser.LocalizedMessage localized) return Arg.text("error", localized.text());
        try {
            return Arg.component("error", MessageComponentSerializer.message().deserialize(message));
        } catch (RuntimeException unavailable) {
            return Arg.string("error", message.getString());
        }
    }

    /** The recovery walk uses the compiled tree's argument parsers and preserves quoted/greedy argument contents. */
    private Walk walk(String input, CommandSourceStack source) {
        StringReader reader = new StringReader(input);
        StringBuilder canonical = new StringBuilder(token(reader));
        reader.skipWhitespace();
        CommandNode<CommandSourceStack> deepest = original;
        int depth = 0;
        while (reader.canRead()) {
            int start = reader.getCursor();
            Step step;
            try {
                step = next(deepest, reader, source);
            } catch (CommandSyntaxException failure) {
                return new Walk(deepest, depth, input, failure.getRawMessage(), null);
            }
            if (step == null || !step.node().canUse(source)) {
                canonical.append(' ').append(input.substring(start));
                return new Walk(deepest, depth, canonical.toString(), null, missingPermission(deepest, step, reader, source));
            }
            canonical.append(' ').append(step.literal() == null ? input.substring(start, step.end()) : step.literal());
            deepest = step.node();
            reader.setCursor(step.end());
            reader.skipWhitespace();
            depth++;
        }
        return new Walk(deepest, depth, canonical.toString(), null, null);
    }

    private String missingPermission(CommandNode<CommandSourceStack> parent, Step unavailable,
            StringReader reader, CommandSourceStack source) {
        if (!original.canUse(source)) return null;
        try {
            Step step = unavailable == null ? next(parent, reader, source, child -> !child.canUse(source), true) : unavailable;
            while (step != null) {
                var node = step.node();
                reader.setCursor(step.end());
                reader.skipWhitespace();
                if (!reader.canRead()) {
                    return node.getCommand() instanceof CommandTreeCompiler.MappingCommand mapping
                            ? mapping.access().missingMappingPermission(source) : null;
                }
                step = next(node, reader, source, child -> true, true);
            }
        } catch (CommandSyntaxException | RuntimeException invalid) {
            return null;
        }
        return null;
    }

    private static Step next(CommandNode<CommandSourceStack> parent, StringReader reader, CommandSourceStack source)
            throws CommandSyntaxException {
        return next(parent, reader, source, child -> child.canUse(source), false);
    }

    private static Step next(CommandNode<CommandSourceStack> parent, StringReader reader, CommandSourceStack source,
            Predicate<CommandNode<CommandSourceStack>> includeArgument, boolean diagnosePermission)
            throws CommandSyntaxException {
        StringReader word = new StringReader(reader);
        LiteralCommandNode<CommandSourceStack> literal = literal(parent, token(word));
        if (literal != null) return new Step(literal, word.getCursor(), literal.getLiteral());
        for (var child : parent.getChildren()) {
            if (child instanceof ArgumentCommandNode<CommandSourceStack, ?> argument && includeArgument.test(child)) {
                Step step = argument(argument, reader, source, diagnosePermission);
                if (step != null) return step;
            }
        }
        return null;
    }

    private static Step argument(ArgumentCommandNode<CommandSourceStack, ?> node, StringReader reader,
            CommandSourceStack source, boolean diagnosePermission)
            throws CommandSyntaxException {
        StringReader trial = new StringReader(reader);
        ArgumentType<?> type = node.getType();
        if (diagnosePermission && type instanceof TypeParserArgumentType<?> custom) type = custom.tokenType();
        try {
            type.parse(trial, source);
            if (trial.getCursor() > reader.getCursor() && (!trial.canRead() || Character.isWhitespace(trial.peek()))) {
                return new Step(node, trial.getCursor(), null);
            }
        } catch (CommandSyntaxException failure) {
            if (type instanceof TypeParserArgumentType<?>) throw failure;
        }
        return null;
    }

    private static String token(StringReader reader) {
        int start = reader.getCursor();
        while (reader.canRead() && !Character.isWhitespace(reader.peek())) reader.skip();
        return reader.getString().substring(start, reader.getCursor());
    }

    private static LiteralCommandNode<CommandSourceStack> literal(CommandNode<CommandSourceStack> parent, String token) {
        for (var child : parent.getChildren()) {
            if (child instanceof LiteralCommandNode<CommandSourceStack> literal && literal.getLiteral().equalsIgnoreCase(token)) return literal;
        }
        return null;
    }

    private void collectUsages(CommandNode<CommandSourceStack> node, CommandSourceStack source, Set<String> usages) {
        if (!node.canUse(source)) return;
        collectOwnUsage(node, source, usages);
        node.getChildren().forEach(child -> collectUsages(child, source, usages));
    }

    private void collectOwnUsage(CommandNode<CommandSourceStack> node, CommandSourceStack source, Set<String> usages) {
        if (node.getCommand() instanceof CommandTreeCompiler.MappingCommand mapping
                && mapping.access().suggestible(source)) {
            usages.add(mapping.method().getAnnotation(CmdMapping.class).format());
        }
    }

    private record Walk(CommandNode<CommandSourceStack> deepest, int depth, String canonical, Message parseError,
                        String missingPermission) { }
    private record Step(CommandNode<CommandSourceStack> node, int end, String literal) { }
}
