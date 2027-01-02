package com.ultikits.ultitools.command.engine;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiFunction;
import java.util.function.Predicate;
import java.util.logging.Level;
import java.util.logging.Logger;
import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import com.ultikits.ultitools.abstracts.command.BaseCommandExecutor;
import com.ultikits.ultitools.abstracts.command.parser.TypeParser;
import com.ultikits.ultitools.abstracts.command.CommandRuntime;
import com.ultikits.ultitools.commands.tabcomplete.MethodInvocationCompleter;
import com.ultikits.ultitools.commands.tabcomplete.TabCompletionContext;
import com.ultikits.ultitools.commands.tabcomplete.TabCompletionManager;
import com.ultikits.ultitools.compat.ServerInternals;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.argument.CustomArgumentType;
import org.bukkit.command.CommandSender;

/** Bridges the existing provider registry, method providers and executor hook to Brigadier. */
final class SuggestionBridge {
    private static final Logger LOGGER = Logger.getLogger(SuggestionBridge.class.getName());
    private final BaseCommandExecutor executor;
    SuggestionBridge(BaseCommandExecutor executor) { this.executor = executor; }

    private record Provider(CommandAccess access, String key, MethodInvocationCompleter.Compiled invocation) {
        boolean shouldInvoke(Set<Method> invoked) {
            if (key == null || key.isEmpty()) return false;
            return invocation == null || invocation.method() == null || invoked.add(invocation.method());
        }

        /** Without a method, a plain name is a message shown to the player rather than a value. */
        boolean suppliesValues() { return invocation == null || invocation.method() != null; }
    }

    SuggestionProvider<CommandSourceStack> provider(List<CommandAccess> methods, String parameter,
            ArgumentType<?> nativeType, ArgumentMapping mapping) {
        List<Provider> providers = compileProviders(methods, parameter);
        return (context, builder) -> {
            List<Provider> allowed = new ArrayList<>();
            for (var provider : providers) {
                if (provider.access().suggestible(context.getSource())) allowed.add(provider);
            }
            if (allowed.isEmpty() || !CommandRuntime.switchOf(executor).getAsBoolean()) return builder.buildFuture();
            var invoked = new HashSet<Method>();
            int start = builder.getStart() + mapping.completionOffset(builder.getRemaining(), context.getSource());
            Predicate<String> singleElement = value -> mapping.completionOffset(value, context.getSource()) == 0;
            List<CompletableFuture<Suggestions>> results = new ArrayList<>();
            for (var provider : allowed) {
                if (!provider.shouldInvoke(invoked)) continue;
                results.add(explicit(context, builder.createOffset(builder.getStart()), start,
                        singleElement, provider, parameter, mapping.quotable()));
            }
            if (results.isEmpty()) {
                var fallbackType = mapping.elementSyntax() instanceof OfflinePlayerArgumentType players ? players : nativeType;
                return fallback(context, builder, start, singleElement, fallbackType, mapping.quotable(), mapping.parser());
            }
            if (results.size() == 1) return results.getFirst();
            return CompletableFuture.allOf(results.toArray(CompletableFuture[]::new)).thenApply(ignored ->
                    Suggestions.merge(builder.getInput(), results.stream().map(CompletableFuture::join).toList()));
        };
    }

    private List<Provider> compileProviders(List<CommandAccess> methods, String parameter) {
        List<Provider> providers = new ArrayList<>();
        for (var access : methods) {
            String key = TabCompletionManager.resolveSuggestValue(access.method(), parameter);
            var invocation = key == null || key.isEmpty() || key.startsWith("@") ? null
                    : new MethodInvocationCompleter.Compiled(executor, key);
            providers.add(new Provider(access, key, invocation));
        }
        return providers;
    }

    private CompletableFuture<Suggestions> explicit(CommandContext<CommandSourceStack> context, SuggestionsBuilder builder,
            int start, Predicate<String> singleElement, Provider provider, String parameter,
            boolean quotable) {
        String suggest = provider.key();
        var input = CommandInput.from(context);
        String[] args = input.completionArgs(context, builder.getStart());
        var completion = TabCompletionContext.builder().sender(context.getSource().getSender())
                .commandName(input.completionLabel()).args(args).currentArgIndex(Math.max(0, args.length - 1))
                .matchedMethod(provider.access().method()).parameterName(parameter).executorInstance(executor);
        var manager = TabCompletionManager.getInstance();
        if (quotable && provider.suppliesValues()) {
            return completeQuotable(builder, input, args, (tokens, partial) -> {
                var request = completion.args(tokens).currentArgIndex(Math.max(0, tokens.length - 1)).partialArg(partial).build();
                return provider.invocation() == null ? manager.suggest(request, suggest) : provider.invocation().complete(request);
            });
        }
        // Preserve named providers that filter full replacements before returning candidates.
        var request = completion.partialArg(builder.getRemaining()).build();
        List<String> candidates = provider.invocation() == null
                ? manager.suggest(request, suggest) : provider.invocation().complete(request);
        if (start != builder.getStart() && suggest.startsWith("@") && candidates != null && candidates.isEmpty()) {
            candidates = manager.suggest(completion.partialArg(builder.getInput().substring(start)).build(), suggest);
        }
        return complete(candidates, builder, start, singleElement);
    }

    private CompletableFuture<Suggestions> fallback(CommandContext<CommandSourceStack> context, SuggestionsBuilder builder,
            int start, Predicate<String> singleElement, ArgumentType<?> nativeType, boolean quotable, TypeParser<?> parser) {
        var input = CommandInput.from(context);
        String[] args = input.completionArgs(context, builder.getStart());
        if (quotable) {
            var answered = new AtomicBoolean();
            var values = completeQuotable(builder, input, args, (tokens, partial) -> {
                List<String> custom = executor.suggestions(context.getSource().getSender(), input.completionLabel(), tokens);
                if (custom != null) answered.set(true);
                return custom;
            });
            // Without a parser this is a String, which has no suggestions of its own.
            if (answered.get() || parser == null) return values;
            offerValues(suggestions(parser, context.getSource().getSender()), builder);
            return builder.buildFuture();
        }
        List<String> custom = executor.suggestions(context.getSource().getSender(), input.completionLabel(), args);
        if (custom != null) return complete(custom, builder, start, singleElement);
        if (parser != null) return complete(suggestions(parser, context.getSource().getSender()), builder, start, singleElement);
        if (nativeType instanceof OfflinePlayerArgumentType) {
            return nativeType.listSuggestions(context, builder.createOffset(start));
        }
        // A custom type is written for Paper's command source. The server's own types want what the server gives them.
        CommandContext<?> asked = nativeType instanceof CustomArgumentType<?, ?> ? context : ServerInternals.completing(context);
        return nativeType.listSuggestions(asked, builder);
    }

    /**
     * Offers values for an argument that accepts quotes. Inside an open quote the source first sees the
     * value typed so far as one argument. If that offers nothing, it sees all arguments split at whitespace
     * with the quotes kept, for sources that filter values they quoted themselves.
     */
    private static CompletableFuture<Suggestions> completeQuotable(SuggestionsBuilder builder, CommandInput input,
            String[] args, BiFunction<String[], String, List<String>> source) {
        String typed = builder.getRemaining();
        String value = TokenArgumentType.unquotePartial(typed);
        String[] typedArgs = args;
        if (value != null) {
            String[] tokens = Arrays.copyOf(args, args.length - typed.split("\\s+", -1).length + 1);
            tokens[tokens.length - 1] = value;
            if (offerValues(source.apply(tokens, value), builder)) return builder.buildFuture();
            typedArgs = input.rawArgs();
        }
        offerValues(source.apply(typedArgs, typed), builder);
        return builder.buildFuture();
    }

    private static boolean offerValues(Collection<String> values, SuggestionsBuilder builder) {
        if (values == null) return false;
        String typed = builder.getRemaining().toLowerCase(Locale.ROOT);
        boolean insideQuote = typed.startsWith("\"");
        String quotedPrefix = insideQuote ? typed : TokenArgumentType.openQuote(typed);
        boolean offered = false;
        for (String value : values) {
            if (value == null || value.isEmpty()) continue;
            String quoted = quotedText(value, insideQuote);
            boolean matches = quoted == null ? matches(value, typed) : matches(quoted, quotedPrefix);
            if (!matches) continue;
            builder.suggest(quoted == null ? TokenArgumentType.write(value) : quoted);
            offered = true;
        }
        return offered;
    }

    /** The value in quotes if its author or the player already chose them, otherwise null. */
    private static String quotedText(String value, boolean insideQuote) {
        if (TokenArgumentType.unquote(value) != null) return value;
        return insideQuote ? TokenArgumentType.quote(value) : null;
    }

    /** A failing parser must not break the client's completion request. */
    private static Collection<String> suggestions(TypeParser<?> parser, CommandSender sender) {
        try {
            return parser.suggestions(sender);
        } catch (RuntimeException failure) {
            LOGGER.log(Level.WARNING, failure, () -> "Failed to get suggestions from " + parser.getClass().getName());
            return List.of();
        }
    }

    private static CompletableFuture<Suggestions> complete(Collection<String> suggestions, SuggestionsBuilder builder,
            int start, Predicate<String> singleElement) {
        if (suggestions == null) return builder.buildFuture();
        SuggestionsBuilder current = start == builder.getStart() ? builder : builder.createOffset(start);
        // Lowercasing can change the length of text before a replacement range.
        String fullPrefix = builder.getRemaining().toLowerCase(Locale.ROOT);
        String elementPrefix = current == builder ? fullPrefix : current.getRemaining().toLowerCase(Locale.ROOT);
        for (String suggestion : suggestions) {
            if (suggestion == null) continue;
            // Prefer a deliberate full replacement when both prefixes match.
            if (matches(suggestion, fullPrefix)) builder.suggest(suggestion);
            else if (current != builder && matches(suggestion, elementPrefix) && singleElement.test(suggestion)) {
                current.suggest(suggestion);
            }
        }
        if (current == builder) return builder.buildFuture();
        return CompletableFuture.completedFuture(Suggestions.merge(builder.getInput(), List.of(builder.build(), current.build())));
    }

    private static boolean matches(String value, String lowerPrefix) {
        for (int i = 0; i < lowerPrefix.length(); i++) {
            if (i >= value.length()) return false;
            char c = value.charAt(i);
            // Preserve ROOT expansions and contextual casing for non-ASCII suggestions.
            if (c > 127) return value.toLowerCase(Locale.ROOT).startsWith(lowerPrefix);
            if (Character.toLowerCase(c) != lowerPrefix.charAt(i)) return false;
        }
        return true;
    }
}
