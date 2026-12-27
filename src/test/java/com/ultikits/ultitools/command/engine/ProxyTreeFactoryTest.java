package com.ultikits.ultitools.command.engine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Logger;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.context.CommandContextBuilder;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.suggestion.Suggestion;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import com.mojang.brigadier.tree.ArgumentCommandNode;
import com.mojang.brigadier.tree.LiteralCommandNode;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.argument.CustomArgumentType;
import org.bukkit.command.CommandSender;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import com.ultikits.ultitools.abstracts.command.BaseCommandExecutor;
import com.ultikits.ultitools.annotations.command.CmdExecutor;
import com.ultikits.ultitools.annotations.command.CmdMapping;
import com.ultikits.ultitools.annotations.command.CmdParam;

class ProxyTreeFactoryTest {
    @Test void executionSuggestionsAndVisibilityReadTheCurrentBinding() throws Exception {
        var bindings = new CommandBindings(Logger.getAnonymousLogger(), () -> {});
        Object owner = new Object();
        bindings.bind(owner, "test", owner, suggested("old", 1));
        RecordingCommands commands = new RecordingCommands();
        bindings.onCommands(commands);
        var source = mock(CommandSourceStack.class);
        var dispatcher = commands.getDispatcher();
        assertThat(dispatcher.execute("test old", source)).isEqualTo(1);
        assertThat(dispatcher.getCompletionSuggestions(dispatcher.parse("test ", source)).get().getList())
                .extracting(s -> s.getText()).contains("old");
        bindings.unbind(owner);
        bindings.bind(owner, "test", new Object(), suggested("new", 2));
        assertThat(dispatcher.execute("test new", source)).isEqualTo(2);
        assertThat(dispatcher.getCompletionSuggestions(dispatcher.parse("test ", source)).get().getList())
                .extracting(s -> s.getText()).containsExactly("new");
        bindings.unbind(owner);
        assertThat(dispatcher.getCompletionSuggestions(dispatcher.parse("test ", source)).get().getList()).isEmpty();
    }

    @Test void redirectInsideTheTreeTargetsAProxyAndExternalTargetsRemainUnchanged() {
        var target = LiteralArgumentBuilder.<CommandSourceStack>literal("target").executes(c -> 1).build();
        var external = LiteralArgumentBuilder.<CommandSourceStack>literal("external").executes(c -> 2).build();
        var root = LiteralArgumentBuilder.<CommandSourceStack>literal("test").then(target)
                .then(LiteralArgumentBuilder.<CommandSourceStack>literal("again").redirect(target))
                .then(LiteralArgumentBuilder.<CommandSourceStack>literal("outside").redirect(external)).build();
        var bindings = new CommandBindings(Logger.getAnonymousLogger(), () -> {});
        var proxy = new ProxyTreeFactory(bindings).create("test", root);
        assertThat(proxy.getChild("again").getRedirect()).isSameAs(proxy.getChild("target"));
        assertThat(proxy.getChild("again").getRedirect()).isNotSameAs(target);
        assertThat(proxy.getChild("outside").getRedirect()).isSameAs(external);
    }

    @Test void aRedirectBackToTheRootDoesNotRecurseWhileCloning() {
        var root = LiteralArgumentBuilder.<CommandSourceStack>literal("test").build();
        root.addChild(LiteralArgumentBuilder.<CommandSourceStack>literal("again").redirect(root).build());
        var bindings = new CommandBindings(Logger.getAnonymousLogger(), () -> {});
        var proxy = new ProxyTreeFactory(bindings).create("test", root);
        assertThat(proxy.getChild("again").getRedirect()).isSameAs(proxy);
    }

    @Test void aPathMissingFromTheCurrentTreeIsUnavailableAndDoesNotSuggest() throws Exception {
        var bindings = new CommandBindings(Logger.getAnonymousLogger(), () -> {});
        var root = suggested("old", 1).tree();
        var proxy = new ProxyTreeFactory(bindings).create("test", root);
        Object owner = new Object();
        bindings.bind(owner, "test", owner, CommandBindingsTest.command("test", "other", 2));
        bindings.onCommands(new RecordingCommands());
        var source = mock(CommandSourceStack.class);
        var value = proxy.getChild("value");
        assertThat(value.canUse(source)).isFalse();
        var dispatcher = new RecordingCommands().getDispatcher();
        var context = new CommandContextBuilder<>(dispatcher, source, dispatcher.getRoot(), 0).build("test ");
        assertThat(value.listSuggestions(context, new SuggestionsBuilder("test ", 5)).get().getList()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"\n", "\r", "\t", "\u0000", "\u007f"})
    void inputWithAControlCharacterHasNoSuggestions(String control) throws Exception {
        List<String> asked = new ArrayList<>();
        var root = LiteralArgumentBuilder.<CommandSourceStack>literal("test")
                .then(RequiredArgumentBuilder.<CommandSourceStack, String>argument("value", StringArgumentType.greedyString())
                        .suggests((context, builder) -> {
                            asked.add(builder.getRemaining());
                            return builder.suggest("choice").buildFuture();
                        })).build();
        var bindings = new CommandBindings(Logger.getAnonymousLogger(), () -> {});
        Object owner = new Object();
        bindings.bind(owner, "test", owner, new CompiledCommand("test", List.of(), "test", root, "same"));
        var commands = new RecordingCommands();
        bindings.onCommands(commands);
        assertThat(completions(commands.getDispatcher(), "test a b")).containsExactly("choice");
        assertThat(completions(commands.getDispatcher(), "test a" + control + "b")).isEmpty();
        assertThat(asked).containsExactly("a b");
    }

    @Test void anAnnotationCommandIsNotAskedForInputWithAControlCharacter() throws Exception {
        var executor = new Probe();
        var dispatcher = CommandTestSupport.dispatcher(executor, "test");
        assertThat(completions(dispatcher, "test pick a")).containsExactly("alpha");
        assertThat(completions(dispatcher, "test hook c")).containsExactly("custom");
        assertThat(executor.asked).containsExactly("a", "c");
        for (String input : List.of("test pick \"a\nb", "test pick a\n", "test hook \"c\nd", "test many x a\nb")) {
            assertThat(completions(dispatcher, input)).as(input).isEmpty();
        }
        assertThat(executor.asked).containsExactly("a", "c");
    }

    @Test void aParserThatSuggestsIsNotAskedForInputWithAControlCharacter() throws Exception {
        List<String> asked = new ArrayList<>();
        var suggesting = new CustomArgumentType<String, String>() {
            @Override public String parse(StringReader reader) throws CommandSyntaxException { return getNativeType().parse(reader); }
            @Override public ArgumentType<String> getNativeType() { return StringArgumentType.greedyString(); }
            @Override public <S> CompletableFuture<Suggestions> listSuggestions(CommandContext<S> context, SuggestionsBuilder builder) {
                asked.add(builder.getRemaining());
                return builder.suggest("choice").buildFuture();
            }
        };
        var silent = new CustomArgumentType<String, String>() {
            @Override public String parse(StringReader reader) throws CommandSyntaxException { return getNativeType().parse(reader); }
            @Override public ArgumentType<String> getNativeType() { return StringArgumentType.word(); }
        };
        var root = LiteralArgumentBuilder.<CommandSourceStack>literal("test")
                .then(RequiredArgumentBuilder.<CommandSourceStack, String>argument("value", suggesting))
                .then(LiteralArgumentBuilder.<CommandSourceStack>literal("silent")
                        .then(RequiredArgumentBuilder.<CommandSourceStack, String>argument("other", silent))).build();
        var bindings = new CommandBindings(Logger.getAnonymousLogger(), () -> {});
        Object owner = new Object();
        bindings.bind(owner, "test", owner, new CompiledCommand("test", List.of(), "test", root, "same"));
        var commands = new RecordingCommands();
        bindings.onCommands(commands);
        assertThat(completions(commands.getDispatcher(), "test a b")).containsExactly("choice");
        assertThat(completions(commands.getDispatcher(), "test a\nb")).isEmpty();
        assertThat(asked).containsExactly("a b");
        var proxy = commands.getDispatcher().getRoot().getChild("test");
        assertThat(((ArgumentCommandNode<?, ?>) proxy.getChild("silent").getChild("other")).getCustomSuggestions())
                .as("A parser without suggestions stays without a provider").isNull();
    }

    private static List<String> completions(CommandDispatcher<CommandSourceStack> dispatcher, String input) throws Exception {
        var source = CommandTestSupport.source(mock(CommandSender.class));
        return dispatcher.getCompletionSuggestions(dispatcher.parse(input, source)).get().getList().stream()
                .map(Suggestion::getText).toList();
    }

    @CmdExecutor(alias = "test") static class Probe extends BaseCommandExecutor {
        final List<String> asked = new ArrayList<>();
        @CmdMapping(format = "pick <name>")
        public void pick(@CmdParam(value = "name", suggest = "names") String name) { /* Fixture. */ }
        @CmdMapping(format = "hook <name>") public void hook(@CmdParam("name") String name) { /* Fixture. */ }
        @CmdMapping(format = "many <names...>")
        public void many(@CmdParam(value = "names", suggest = "names") String[] names) { /* Fixture. */ }
        public List<String> names(CommandSender sender, String input) {
            asked.add(input);
            return List.of("alpha", "beta");
        }
        @Override protected List<String> suggest(CommandSender sender, String label, String[] args) {
            asked.add(args[args.length - 1]);
            return List.of("custom");
        }
        @Override protected void handleHelp(CommandSender sender) { /* Fixture. */ }
    }

    private static CompiledCommand suggested(String suggestion, int result) {
        LiteralCommandNode<CommandSourceStack> root = LiteralArgumentBuilder.<CommandSourceStack>literal("test")
                .then(RequiredArgumentBuilder.<CommandSourceStack, String>argument("value", StringArgumentType.word())
                        .suggests((context, builder) -> builder.suggest(suggestion).buildFuture())
                        .executes(context -> result)).build();
        return new CompiledCommand("test", List.of(), "test", root, "same");
    }
}
