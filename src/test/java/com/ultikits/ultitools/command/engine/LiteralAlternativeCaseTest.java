package com.ultikits.ultitools.command.engine;

import com.ultikits.ultitools.abstracts.command.CommandTestExtension;
import com.ultikits.ultitools.abstracts.command.CommandMessageTestSupport;
import org.junit.jupiter.api.extension.ExtendWith;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.doAnswer;
import java.util.ArrayList;
import java.lang.reflect.Method;
import com.ultikits.ultitools.abstracts.command.CommandContext;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.logging.Logger;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.event.command.UnknownCommandEvent;
import org.bukkit.plugin.PluginManager;
import org.mockito.ArgumentCaptor;
import net.kyori.adventure.text.Component;
import com.ultikits.ultitools.manager.CommandManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.MockedStatic;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.command.BaseCommandExecutor;
import com.ultikits.ultitools.abstracts.command.validation.ValidatorChain;
import com.ultikits.ultitools.annotations.command.CmdExecutor;
import com.ultikits.ultitools.annotations.command.CmdMapping;
import com.ultikits.ultitools.annotations.command.CmdParam;
import com.ultikits.ultitools.annotations.command.CmdSender;
import io.papermc.paper.command.brigadier.CommandSourceStack;

@ExtendWith(CommandTestExtension.class)
class LiteralAlternativeCaseTest {
    private MockedStatic<Bukkit> bukkit;
    private MockedStatic<UltiTools> ulti;
    private Fixture executor;
    private CommandDispatcher<CommandSourceStack> dispatcher;
    private CommandSourceStack source;
    private final List<Component> replies = new ArrayList<>();

    @BeforeEach void setUp() {
        bukkit = mockStatic(Bukkit.class);
        bukkit.when(Bukkit::isPrimaryThread).thenReturn(true);
        ulti = mockStatic(UltiTools.class);
        var plugin = mock(UltiTools.class);
        ulti.when(UltiTools::getInstance).thenReturn(plugin);
        executor = new Fixture();
        dispatcher = CommandTestSupport.dispatcher(executor, "test");
        var sender = mock(CommandSender.class);
        doAnswer(call -> replies.add(Component.text(call.getArgument(0, String.class)))).when(sender).sendMessage(anyString());
        doAnswer(call -> replies.add(call.getArgument(0))).when(sender).sendMessage(any(Component.class));
        source = CommandDispatchTest.source(sender);
    }
    @AfterEach void tearDown() {
        ulti.close();
        bukkit.close();
    }

    private void registerRedirects() {
        dispatcher.register(LiteralArgumentBuilder.<CommandSourceStack>literal("execute")
                .then(LiteralArgumentBuilder.<CommandSourceStack>literal("run").redirect(dispatcher.getRoot())));
        dispatcher.register(LiteralArgumentBuilder.<CommandSourceStack>literal("short")
                .redirect(dispatcher.getRoot().getChild("test")));
        dispatcher.register(LiteralArgumentBuilder.<CommandSourceStack>literal("/short")
                .redirect(dispatcher.getRoot().getChild("test")));
    }

    @Test void redirectedLiteralRunsOnceWithLocalArguments() throws Exception {
        registerRedirects();
        assertThat(dispatcher.execute("execute run test info all", source)).isEqualTo(1);
        assertThat(executor.route).isEqualTo("all");
        assertThat(executor.bodies).isOne();
        assertThat(executor.context.getAlias()).isEqualTo("test");
        assertThat(executor.context.getRawArgs()).containsExactly("info", "all");
    }

    @Test void executionPreservesASlashThatBelongsToTheAlias() throws Exception {
        registerRedirects();
        // The client already removed the command slash from "//short info all".
        dispatcher.execute("/short info all", source);
        assertThat(executor.context.getAlias()).isEqualTo("/short");
    }

    @Test void redirectedAliasKeepsRootGreedyArgumentAndLiteralPriority() throws Exception {
        registerRedirects();
        dispatcher.execute("execute run short MiXeD words", source);
        assertThat(executor.route).isEqualTo("words:MiXeD words");
        assertThat(executor.context.getAlias()).isEqualTo("short");
        assertThat(executor.context.getRawArgs()).containsExactly("MiXeD", "words");
        dispatcher.execute("execute run short INFO all", source);
        assertThat(executor.route).isEqualTo("all");
        assertThat(executor.bodies).isEqualTo(2);
        dispatcher.execute("execute run short SECRET", source);
        assertPermissionReply();
        assertThat(executor.bodies).isEqualTo(2);
    }

    @Test void redirectedForkRunsOncePerSource() throws Exception {
        registerRedirects();
        var second = CommandTestSupport.source(mock(CommandSender.class));
        dispatcher.register(LiteralArgumentBuilder.<CommandSourceStack>literal("both")
                .fork(dispatcher.getRoot(), c -> List.of(source, second)));
        assertThat(dispatcher.execute("both execute run test info all", source)).isEqualTo(2);
        assertThat(executor.senders).hasSize(2)
                .anyMatch(sender -> sender == source.getSender())
                .anyMatch(sender -> sender == second.getSender());
    }

    @ParameterizedTest
    @CsvSource({
            "short, 0, short, short, 0",
            "/short, 1, short, short, 0",
            "//short, 1, /short, /short, 0",
            // Known limitation (#1654): at cursor zero the hook loses the alias's literal slash.
            "/short, 0, /short, short, 0",
            "execute run test, 0, execute, test, 12",
            "execute run short, 0, execute, short, 12",
            "/execute run short, 1, execute, short, 13"
    })
    void aliasCompletionKeepsTheInputOffsets(String prefix, int cursor, String parsedRoot, String label, int start) {
        registerRedirects();
        String input = prefix + " info ch";
        var reader = new StringReader(input);
        reader.setCursor(cursor);
        var parsed = dispatcher.parse(reader, source);
        assertThat(parsed.getContext().getNodes().getFirst().getNode().getName()).isEqualTo(parsedRoot);
        var local = CommandInput.from(parsed.getContext().build(input));
        assertThat(local.start()).isEqualTo(start);
        assertThat(local.text()).isEqualTo(input.substring(start));
        assertThat(local.rawArgs()).containsExactly("info", "ch");

        var suggestions = dispatcher.getCompletionSuggestions(parsed).join();
        assertThat(suggestions.getList()).singleElement().satisfies(suggestion -> {
            assertThat(suggestion.getRange().getStart()).isEqualTo(input.indexOf("ch"));
            assertThat(suggestion.getRange().getEnd()).isEqualTo(input.length());
            assertThat(suggestion.apply(input)).isEqualTo(prefix + " info choice");
        });
        assertThat(executor.completionArgs).containsExactly("info", "ch");
        assertThat(executor.completionLabel).isEqualTo(label);
        assertThat(local.completionLabel()).isEqualTo(label);
    }

    @Test void aliasInputPreservesEmptyAndRepeatedSeparators() {
        registerRedirects();
        assertThat(aliasInput("/short", 1).rawArgs()).isEmpty();
        assertThat(aliasInput("/short ", 0).rawArgs()).containsExactly("");
        assertThat(aliasInput("/short   info  ch ", 0).rawArgs()).containsExactly("", "info", "ch", "");
    }

    private CommandInput aliasInput(String input, int start) {
        var reader = new StringReader(input);
        reader.skip();
        var local = CommandInput.from(dispatcher.parse(reader, source).getContext().build(input));
        assertThat(local.start()).isEqualTo(start);
        assertThat(local.completionLabel()).isEqualTo("short");
        return local;
    }

    @Test void uppercaseLiteralWinsOverAnOtherwiseValidStringArgument() throws Exception {
        assertThat(dispatcher.execute("test info ALL", source)).isEqualTo(1);
        assertThat(executor.route).isEqualTo("all");
        assertThat(executor.bodies).isEqualTo(1);
    }
    @Test void uppercaseLiteralAfterAnArgumentWinsOverAnotherArgument() throws Exception {
        assertThat(dispatcher.execute("test after MiXeD ADD", source)).isEqualTo(1);
        assertThat(executor.route).isEqualTo("literal:MiXeD");
        assertThat(executor.bodies).isEqualTo(1);
    }
    @Test void uppercaseFirstLiteralWinsOverARootGreedyArgument() throws Exception {
        assertThat(dispatcher.execute("test INFO all", source)).isEqualTo(1);
        assertThat(executor.route).isEqualTo("all");
        assertThat(executor.bodies).isEqualTo(1);
    }
    @Test void automaticHelpWinsOverARootGreedyArgumentIgnoringCase() throws Exception {
        assertThat(dispatcher.execute("test HELP", source)).isEqualTo(1);
        assertThat(executor.route).isEqualTo("help");
        assertThat(executor.bodies).isEqualTo(1);
    }
    @Test void anUnavailableLiteralDoesNotFallThroughToTheRootGreedyBody() throws Exception {
        assertThat(dispatcher.execute("test SECRET", source)).isEqualTo(1);
        assertThat(executor.secretBodies).isZero();
        assertThat(executor.greedyBodies).isZero();
        assertPermissionReply();
        replies.clear();

        when(source.getSender().hasPermission("probe.secret")).thenReturn(true);
        assertThat(dispatcher.execute("test SECRET", source)).isEqualTo(1);
        assertThat(executor.secretBodies).isEqualTo(1);
        assertThat(executor.greedyBodies).isZero();
        assertThat(replies).isEmpty();

        when(source.getSender().hasPermission("probe.secret")).thenReturn(false);
        assertThat(dispatcher.execute("test MISSING", source)).isEqualTo(1);
        assertThat(executor.route).isEqualTo("words:MISSING");
        assertThat(executor.secretBodies).isEqualTo(1);
        assertThat(executor.greedyBodies).isEqualTo(1);
        assertThat(replies).isEmpty();
    }
    @Test void anUnavailableExactLiteralWithRootGreedyUsesTheRegisteredListener() throws Exception {
        var plugin = UltiTools.getInstance();
        var plugins = mock(PluginManager.class);
        bukkit.when(Bukkit::getPluginManager).thenReturn(plugins);
        var lifecycle = CommandTestSupport.lifecycle(plugin);
        var engine = new CommandEngine(new StringNativeArgumentTypes(), Logger.getAnonymousLogger());
        assertThat(engine.register(executor, "fixture", executor, "fixture", "", false, List.of("test"))).isTrue();
        new CommandManager(engine).registerInternalListeners();
        var registeredListener = ArgumentCaptor.forClass(HiddenCommandListener.class);
        verify(plugins).registerEvents(registeredListener.capture(), eq(plugin));
        var registeredDispatcher = lifecycle.fire().getDispatcher();

        assertThatThrownBy(() -> registeredDispatcher.execute("test secret", source))
                .isInstanceOf(CommandSyntaxException.class);
        assertThat(replies).isEmpty();
        var event = new UnknownCommandEvent(source, "test secret", Component.text("vanilla syntax error"));
        registeredListener.getValue().onUnknownCommand(event);

        assertThat(event.message()).isNull();
        assertPermissionReply();
        assertThat(executor.secretBodies).isZero();
        assertThat(executor.greedyBodies).isZero();
    }
    @Test void anUnavailableExactLiteralIsRejectedByBrigadierBeforeAnyCallback() {
        assertThatThrownBy(() -> dispatcher.execute("test secret", source)).isInstanceOf(CommandSyntaxException.class);
        assertThat(executor.route).isNull();
        assertThat(executor.bodies).isZero();
        assertThat(replies).isEmpty();
    }
    @Test void unrelatedArgumentValuesAndOrdinaryLowercaseLiteralsStillExecute() throws Exception {
        assertThat(dispatcher.execute("test info all", source)).isEqualTo(1);
        assertThat(executor.route).isEqualTo("all");
        assertThat(dispatcher.execute("test info Data", source)).isEqualTo(1);
        assertThat(executor.route).isEqualTo("argument:Data");
        assertThat(dispatcher.execute("test free Words", source)).isEqualTo(1);
        assertThat(executor.route).isEqualTo("words:free Words");
        assertThat(executor.bodies).isEqualTo(3);
    }
    @Test void tradeStyleLiteralWinsOverASingleStringParameterForEveryCase() throws Exception {
        for (String spelling : List.of("accept", "ACCEPT", "Accept")) {
            Trade trade = new Trade();
            var commands = CommandTestSupport.dispatcher(trade, "trade");
            assertThat(commands.execute("trade " + spelling, source)).isEqualTo(1);
            assertThat(trade.route).isEqualTo("accepted");
            assertThat(trade.calls).isEqualTo(1);
        }
        Trade quoted = new Trade();
        assertThat(CommandTestSupport.dispatcher(quoted, "trade").execute("trade \"Accept\"", source)).isEqualTo(1);
        assertThat(quoted.route).isEqualTo("player:Accept");
    }

    @Test void handWrittenTreesKeepTheirOwnCaseSensitiveRouting() throws Exception {
        var raw = LiteralArgumentBuilder.<CommandSourceStack>literal("raw")
                .then(LiteralArgumentBuilder.<CommandSourceStack>literal("all").executes(context -> 11))
                .then(RequiredArgumentBuilder.<CommandSourceStack, String>argument("value", StringArgumentType.word())
                        .executes(context -> 12)).build();
        var bindings = new CommandBindings(Logger.getAnonymousLogger(), () -> { /* No client in this unit fixture. */ });
        var owner = new Object();
        bindings.bind(owner, "raw", owner, new CompiledCommand("raw", List.of(), null, raw, "raw"));
        var commands = new RecordingCommands();
        bindings.onCommands(commands);
        assertThat(commands.getDispatcher().execute("raw ALL", source)).isEqualTo(12);
        assertThat(commands.getDispatcher().execute("raw all", source)).isEqualTo(11);
    }

    private void assertPermissionReply() {
        assertThat(replies).singleElement().satisfies(reply ->
                assertThat(CommandMessageTestSupport.plain(reply)).contains("probe.secret"));
    }

    @CmdExecutor(alias = "trade") static class Trade extends BaseCommandExecutor {
        String route;
        int calls;
        Trade() { super(ValidatorChain.builder().build()); }
        @CmdMapping(format = "<player>") public void player(@CmdParam("player") String player) {
            route = "player:" + player;
            calls++;
        }
        @CmdMapping(format = "accept") public void accept() {
            route = "accepted";
            calls++;
        }
        @Override protected void handleHelp(CommandSender sender) { sender.sendMessage("help"); }
    }

    @CmdExecutor(alias = "test") static class Fixture extends BaseCommandExecutor {
        String route;
        int bodies;
        int secretBodies;
        int greedyBodies;
        final List<CommandSender> senders = new ArrayList<>();
        CommandContext context;
        String completionLabel;
        String[] completionArgs;
        @Override protected Object[] buildMethodParams(CommandContext context, Method method) {
            this.context = context;
            return super.buildMethodParams(context, method);
        }
        @Override protected List<String> suggest(CommandSender sender, String label, String[] args) {
            completionLabel = label;
            completionArgs = args;
            return List.of("choice");
        }
        Fixture() { super(ValidatorChain.builder().build()); }
        @CmdMapping(format = "info all") public void all(@CmdSender CommandSender sender) {
            senders.add(sender);
            route = "all";
            bodies++; }
        @CmdMapping(format = "secret", permission = "probe.secret") public void secret() { route = "secret";
            secretBodies++;
            bodies++; }
        @CmdMapping(format = "info <text>") public void argument(@CmdParam("text") String text) {
            route = "argument:" + text;
            bodies++;
        }
        @CmdMapping(format = "after <name> add") public void literalAfter(@CmdParam("name") String name) {
            route = "literal:" + name;
            bodies++;
        }
        @CmdMapping(format = "after <name> <action>") public void argumentAfter(@CmdParam("name") String name,
                @CmdParam("action") String action) { route = "argument:" + action;
            bodies++; }
        @CmdMapping(format = "<words...>") public void words(@CmdParam("words") String[] words) {
            route = "words:" + String.join(" ", words);
            greedyBodies++;
            bodies++;
        }
        @Override protected void handleHelp(CommandSender sender) { route = "help";
            bodies++; }
    }
}
