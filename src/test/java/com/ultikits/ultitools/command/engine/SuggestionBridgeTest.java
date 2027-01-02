package com.ultikits.ultitools.command.engine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.Suggestion;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.UnaryOperator;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.ultikits.ultitools.commands.tabcomplete.TabCompletionContext;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.CommandSourceStackSuggestionContext;
import java.util.logging.Logger;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import com.ultikits.ultitools.abstracts.command.BaseCommandExecutor;
import com.ultikits.ultitools.annotations.command.CmdExecutor;
import com.ultikits.ultitools.annotations.command.CmdMapping;
import com.ultikits.ultitools.annotations.command.CmdParam;
import com.ultikits.ultitools.commands.tabcomplete.TabCompletionManager;

class SuggestionBridgeTest {
    @AfterEach void cleanup() { TabCompletionManager.getInstance().unregister("@cmd1-test"); }
    @Test void namedProviderUsesTheAnnotationKeyAndFiltersThePrefix() throws Exception {
        TabCompletionManager.getInstance().register("@cmd1-test", context -> List.of("alpha", "beta"));
        assertThat(complete(new Fixture(), "test named a")).containsExactly("alpha");
    }
    @ParameterizedTest
    @ValueSource(strings = {"run short", "/short"})
    void redirectedNamedProviderReceivesLocalArgumentsAndReplacesThePartialToken(String prefix) {
        var calls = new ArrayList<TabCompletionContext>();
        TabCompletionManager.getInstance().register("@cmd1-test", context -> {
            calls.add(context);
            return List.of("choice");
        });
        var dispatcher = CommandTestSupport.dispatcher(new Fixture(), "test");
        dispatcher.register(LiteralArgumentBuilder.<CommandSourceStack>literal("run").redirect(dispatcher.getRoot()));
        dispatcher.register(LiteralArgumentBuilder.<CommandSourceStack>literal("short")
                .redirect(dispatcher.getRoot().getChild("test")));
        String input = prefix + " named ch";
        var reader = new StringReader(input);
        if (reader.peek() == '/') reader.skip();
        var parsed = dispatcher.parse(reader, CommandTestSupport.source(mock(CommandSender.class)));
        var suggestions = dispatcher.getCompletionSuggestions(parsed).join();

        assertThat(suggestions.getList()).singleElement().satisfies(suggestion -> {
            assertThat(suggestion.getRange().getStart()).isEqualTo(input.indexOf("ch"));
            assertThat(suggestion.apply(input)).isEqualTo(prefix + " named choice");
        });
        assertThat(calls).singleElement().satisfies(context -> {
            assertThat(context.getCommandName()).isEqualTo("short");
            assertThat(context.getArgs()).containsExactly("named", "ch");
            assertThat(context.getCurrentArgIndex()).isOne();
            assertThat(context.getPartialArg()).isEqualTo("ch");
        });
    }
    @Test void methodProviderReceivesTheCurrentSenderAndInput() throws Exception {
        assertThat(complete(new Fixture(), "test method b")).containsExactly("beta");
    }
    @Test void executorHookIsUsedOnlyWhenTheParameterHasNoExplicitProvider() throws Exception {
        assertThat(complete(new Fixture(), "test fallback c")).containsExactly("custom");
    }
    @Test void greedyArrayCompletesOnlyTheCurrentElement() throws Exception {
        TabCompletionManager.getInstance().register("@cmd1-test", context ->
                List.of("alice", "bob").stream().filter(name -> name.startsWith(context.getPartialArg())).toList());
        assertThat(applied("test many a")).containsExactly("test many alice");
        assertThat(applied("test many alice ")).containsExactly("test many alice alice", "test many alice bob");
        assertThat(applied("test many alice b")).containsExactly("test many alice bob");
        assertThat(applied("test many alice bob  a")).containsExactly("test many alice bob  alice");
    }

    @Test void greedyArrayDoesNotAppendAnotherFullReplacement() throws Exception {
        TabCompletionManager.getInstance().register("@cmd1-test", context -> List.of("alice bob", "carol dave"));
        assertThat(applied("test many alice c")).isEmpty();
        assertThat(applied("test many alice ")).containsExactly("test many alice bob");
        assertThat(applied("test worlds Paris c")).isEmpty();

        TabCompletionManager.getInstance().register("@cmd1-test", context -> List.of("\"New York\""));
        assertThat(applied("test worlds Paris \"New Y")).containsExactly("test worlds Paris \"New York\"");
    }

    @Test void greedyArrayPreservesProvidersFilteringFullReplacements() throws Exception {
        TabCompletionManager.getInstance().register("@cmd1-test", context ->
                List.of("alice bob", "carol dave").stream()
                        .filter(value -> value.startsWith(context.getPartialArg())).toList());
        assertThat(applied("test many alice b")).containsExactly("test many alice bob");
        assertThat(applied("test many alice ")).containsExactly("test many alice bob");
        assertThat(applied("test many alice c")).isEmpty();
    }

    @Test void greedyArrayMatchesAfterLengthChangingLowercase() throws Exception {
        TabCompletionManager.getInstance().register("@cmd1-test", context -> List.of("bob"));
        assertThat(applied("test many Istanbul B")).containsExactly("test many Istanbul bob");
        assertThat(applied("test many \u0130stanbul B")).containsExactly("test many \u0130stanbul bob");
    }

    @Test void greedyArrayKeepsFullReplacementsAndScalarCompletion() throws Exception {
        TabCompletionManager.getInstance().register("@cmd1-test", context -> List.of("alice bob", "bill"));
        assertThat(applied("test many alice b")).containsExactlyInAnyOrder("test many alice bob", "test many alice bill");
        assertThat(applied("test text alice b")).containsExactly("test text alice bob");
    }

    @Test void greedyArrayUsesElementSyntaxAndSupportsExecutorSuggestions() throws Exception {
        TabCompletionManager.getInstance().register("@cmd1-test", context -> List.of("\"New York\"", "York"));
        assertThat(applied("test worlds \"New Y")).containsExactly("test worlds \"New York\"");
        assertThat(applied("test worlds \"New York\" Y")).containsExactly("test worlds \"New York\" York");
        assertThat(applied("test more alice c")).containsExactly("test more alice custom");
    }

    @Test void unbindingDoesNotCallTheOldProvider() throws Exception {
        var executor = new Fixture();
        var command = new CommandTreeCompiler(new StringNativeArgumentTypes()).compile(executor, "test", (c,m,v) -> 1, c -> 1);
        var bindings = new CommandBindings(Logger.getAnonymousLogger(), () -> {});
        bindings.bind(executor, "test", executor, command);
        var commands = new RecordingCommands();
        bindings.onCommands(commands);
        bindings.unbind(executor);
        var dispatcher = commands.getDispatcher();
        assertThat(dispatcher.getCompletionSuggestions(dispatcher.parse("test method ", CommandDispatchTest.source(mock(CommandSender.class))))
                .get().getList()).isEmpty();
        assertThat(executor.providerCalls).isZero();
    }
    /** From Paper 26.4. */
    @Test void argumentTypesOfTheServerCompleteForTheSourceTheServerMakes() throws Exception {
        record Completing(Object source) { }
        ArgumentType<String> serverType = new ArgumentType<>() {
            @Override public String parse(StringReader reader) { return reader.readUnquotedString(); }
            @Override public <S> CompletableFuture<Suggestions> listSuggestions(CommandContext<S> context, SuggestionsBuilder builder) {
                if (context.getSource() instanceof Completing) return builder.suggest("world").buildFuture();
                throw new UnsupportedOperationException("Invalid context: " + context.getSource());
            }
        };
        CommandSourceStackSuggestionContext.conversion = Completing::new;
        try {
            assertThat(suggestions(new NoSuggestions(), "test visit w", type -> serverType)).extracting(Suggestion::getText)
                    .containsExactly("world");
        } finally {
            CommandSourceStackSuggestionContext.conversion = UnaryOperator.identity();
        }
    }

    private static List<String> complete(Fixture executor, String input) throws Exception {
        return suggestions(executor, input).stream().map(Suggestion::getText).toList();
    }
    private static List<String> applied(String input) throws Exception {
        return suggestions(new Fixture(), input).stream().map(s -> s.apply(input)).toList();
    }
    private static List<Suggestion> suggestions(Fixture executor, String input) throws Exception {
        return suggestions(executor, input, new StringNativeArgumentTypes());
    }
    private static List<Suggestion> suggestions(BaseCommandExecutor executor, String input, NativeArgumentTypes types) throws Exception {
        var command = new CommandTreeCompiler(types).compile(executor, "test", (c,m,v) -> 1, c -> 1);
        var commands = new RecordingCommands();
        commands.register(command.tree());
        var dispatcher = commands.getDispatcher();
        return dispatcher.getCompletionSuggestions(dispatcher.parse(input, CommandDispatchTest.source(mock(CommandSender.class))))
                .get().getList();
    }
    @CmdExecutor(alias = "test") static class NoSuggestions extends BaseCommandExecutor {
        @CmdMapping(format = "visit <world>") public void visit(@CmdParam("world") World world) { /* Fixture. */ }
        @Override protected void handleHelp(CommandSender sender) { /* Fixture. */ }
    }
    @CmdExecutor(alias = "test") static class Fixture extends BaseCommandExecutor {
        int providerCalls;
        @CmdMapping(format = "many <names...>")
        public void many(@CmdParam(value = "names", suggest = "@cmd1-test") String[] names) { /* Fixture. */ }
        @CmdMapping(format = "text <text...>")
        public void text(@CmdParam(value = "text", suggest = "@cmd1-test") String text) { /* Fixture. */ }
        @CmdMapping(format = "worlds <worlds...>")
        public void worlds(@CmdParam(value = "worlds", suggest = "@cmd1-test") World[] worlds) { /* Fixture. */ }
        @CmdMapping(format = "more <names...>")
        public void more(@CmdParam("names") String[] names) { /* Fixture. */ }
        @CmdMapping(format = "named <name>") public void named(@CmdParam(value = "name", suggest = "@cmd1-test") String name) { /* Fixture. */ }
        @CmdMapping(format = "method <name>") public void method(@CmdParam(value = "name", suggest = "names") String name) { /* Fixture. */ }
        @CmdMapping(format = "fallback <name>") public void fallback(@CmdParam("name") String name) { /* Fixture. */ }
        public List<String> names(CommandSender sender, String input) { providerCalls++; return List.of("alpha", "beta"); }
        @Override protected List<String> suggest(CommandSender sender, String label, String[] args) { return List.of("custom"); }
        @Override protected void handleHelp(CommandSender sender) { /* Fixture. */ }
    }
}
