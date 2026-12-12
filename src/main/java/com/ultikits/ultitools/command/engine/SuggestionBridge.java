package com.ultikits.ultitools.command.engine;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.function.Predicate;
import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import com.ultikits.ultitools.abstracts.command.BaseCommandExecutor;
import com.ultikits.ultitools.commands.tabcomplete.TabCompletionContext;
import com.ultikits.ultitools.commands.tabcomplete.TabCompletionManager;
import io.papermc.paper.command.brigadier.CommandSourceStack;

/** Bridges the existing provider registry, method providers and executor hook to Brigadier. */
final class SuggestionBridge {
    private final BaseCommandExecutor executor;
    SuggestionBridge(BaseCommandExecutor executor) { this.executor = executor; }

    SuggestionProvider<CommandSourceStack> provider(List<Method> methods, String parameter,
            ArgumentType<?> nativeType, ArgumentMapping mapping) {
        return (context, builder) -> {
            List<Method> allowed = methods.stream().filter(method ->
                    CommandAccess.suggestible(executor.getClass(), method, context.getSource())).toList();
            if (allowed.isEmpty()) return builder.buildFuture();
            int start = builder.getStart() + mapping.completionOffset(builder.getRemaining(), context.getSource());
            Predicate<String> singleElement = value -> mapping.completionOffset(value, context.getSource()) == 0;
            List<CompletableFuture<Suggestions>> results = new ArrayList<>();
            for (Method method : allowed) {
                String suggest = TabCompletionManager.resolveSuggestValue(method, parameter);
                if (suggest != null && !suggest.isEmpty()) {
                    results.add(explicit(context, builder.createOffset(builder.getStart()), start,
                            singleElement, method, parameter, suggest));
                }
            }
            if (results.isEmpty()) return fallback(context, builder, start, singleElement, nativeType);
            return CompletableFuture.allOf(results.toArray(CompletableFuture[]::new)).thenApply(ignored ->
                    Suggestions.merge(builder.getInput(), results.stream().map(CompletableFuture::join).toList()));
        };
    }

    private CompletableFuture<Suggestions> explicit(CommandContext<CommandSourceStack> context, SuggestionsBuilder builder,
            int start, Predicate<String> singleElement, Method method, String parameter, String suggest) {
        String[] args = CommandInvocation.rawArgs(builder.getInput());
        String label = context.getInput().split("\\s+", 2)[0];
        var completion = TabCompletionContext.builder().sender(context.getSource().getSender())
                .commandName(label).args(args).currentArgIndex(Math.max(0, args.length - 1))
                .matchedMethod(method).parameterName(parameter).executorInstance(executor);
        var manager = TabCompletionManager.getInstance();
        // Preserve named providers that filter full replacements before returning candidates.
        List<String> candidates = manager.suggest(completion.partialArg(builder.getRemaining()).build(), suggest);
        if (start != builder.getStart() && suggest.startsWith("@") && candidates != null && candidates.isEmpty()) {
            candidates = manager.suggest(completion.partialArg(builder.getInput().substring(start)).build(), suggest);
        }
        return complete(candidates, builder, start, singleElement);
    }

    private CompletableFuture<Suggestions> fallback(CommandContext<CommandSourceStack> context, SuggestionsBuilder builder,
            int start, Predicate<String> singleElement, ArgumentType<?> nativeType) {
        String label = context.getInput().split("\\s+", 2)[0];
        List<String> custom = executor.suggestions(context.getSource().getSender(), label, CommandInvocation.rawArgs(builder.getInput()));
        return custom == null ? nativeType.listSuggestions(context, builder) : complete(custom, builder, start, singleElement);
    }

    private static CompletableFuture<Suggestions> complete(List<String> suggestions, SuggestionsBuilder builder,
            int start, Predicate<String> singleElement) {
        if (suggestions == null) return builder.buildFuture();
        SuggestionsBuilder current = start == builder.getStart() ? builder : builder.createOffset(start);
        // Lowercasing can change the length of text before a replacement range.
        String fullPrefix = builder.getRemaining().toLowerCase(Locale.ROOT);
        String elementPrefix = current == builder ? fullPrefix : current.getRemaining().toLowerCase(Locale.ROOT);
        for (String suggestion : suggestions) {
            if (suggestion == null) continue;
            String lower = suggestion.toLowerCase(Locale.ROOT);
            // Prefer a deliberate full replacement when both prefixes match.
            if (lower.startsWith(fullPrefix)) builder.suggest(suggestion);
            else if (lower.startsWith(elementPrefix) && singleElement.test(suggestion)) {
                current.suggest(suggestion);
            }
        }
        if (current == builder) return builder.buildFuture();
        return CompletableFuture.completedFuture(Suggestions.merge(builder.getInput(), List.of(builder.build(), current.build())));
    }
}
