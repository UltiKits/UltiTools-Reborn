package com.ultikits.ultitools.command.engine;

import com.ultikits.ultitools.abstracts.command.CommandTestExtension;
import com.ultikits.ultitools.abstracts.command.CommandMessageTestSupport;
import org.junit.jupiter.api.extension.ExtendWith;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Logger;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.command.BaseCommandExecutor;
import com.ultikits.ultitools.abstracts.command.parser.TypeParser;
import com.ultikits.ultitools.abstracts.command.parser.TypeParseException;
import com.ultikits.ultitools.abstracts.command.parser.TypeParserRegistry;
import com.ultikits.ultitools.abstracts.command.validation.ValidatorChain;
import com.ultikits.ultitools.annotations.command.CmdExecutor;
import com.ultikits.ultitools.annotations.command.CmdMapping;
import com.ultikits.ultitools.annotations.command.CmdParam;
import com.ultikits.ultitools.annotations.command.CmdTarget;
import com.ultikits.ultitools.manager.CommandManager;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.command.UnknownCommandEvent;
import org.bukkit.plugin.PluginManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.MockedStatic;

@ExtendWith(CommandTestExtension.class)
class HiddenCommandRepliesTest {
    private static final Component VANILLA_ERROR = Component.text("Incorrect argument for command", NamedTextColor.RED);
    private MockedStatic<Bukkit> bukkit;
    private MockedStatic<UltiTools> ulti;
    private Fixture executor;
    private Player player;
    private CommandSourceStack source;
    private CommandDispatcher<CommandSourceStack> dispatcher;
    private CommandDispatcher<CommandSourceStack> eventDispatcher;
    private HiddenCommandListener listener;
    private CommandEngine engine;
    private PluginManager plugins;
    private UltiTools plugin;
    private final List<Component> replies = new ArrayList<>();
    private final AtomicInteger redispatches = new AtomicInteger();
    private final CountingParser parser = new CountingParser();

    @BeforeEach void setUp() {
        bukkit = mockStatic(Bukkit.class);
        bukkit.when(Bukkit::isPrimaryThread).thenReturn(true);
        bukkit.when(Bukkit::getOnlinePlayers).thenReturn(List.of());
        ulti = mockStatic(UltiTools.class);
        plugin = mock(UltiTools.class);
        ulti.when(UltiTools::getInstance).thenReturn(plugin);
        TypeParserRegistry.getInstance().register(parser);
        executor = new Fixture();
        player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(new UUID(0, 1));
        when(player.locale()).thenReturn(Locale.ENGLISH);
        when(player.hasPermission("fixture.use")).thenReturn(true);
        doAnswer(call -> replies.add(Component.text(call.getArgument(0, String.class)))).when(player).sendMessage(anyString());
        doAnswer(call -> replies.add(call.getArgument(0))).when(player).sendMessage(any(Component.class));
        source = CommandTestSupport.source(player);
        var invocation = new CommandInvocation(executor, "hidden");
        var compiled = new CommandTreeCompiler(new StringNativeArgumentTypes()).compile(executor,
                "fixture", invocation::run, invocation::help);
        var bindings = new CommandBindings(Logger.getAnonymousLogger(), () -> { /* No client synchronization. */ });
        var frameworkReplies = new FrameworkReplies(executor, compiled.tree(), (input, stack) -> {
            redispatches.incrementAndGet();
            return bindings.dispatch("hidden", input, stack);
        });
        bindings.bind(executor, "fixture", executor,
                new CompiledCommand("hidden", List.of(), "fixture", frameworkReplies.tree(), compiled.signature()), frameworkReplies);
        var commands = new RecordingCommands();
        bindings.onCommands(commands);
        dispatcher = commands.getDispatcher();
        installEventEngine();
    }

    private void installEventEngine() {
        plugins = mock(PluginManager.class);
        bukkit.when(Bukkit::getPluginManager).thenReturn(plugins);
        doAnswer(call -> {
            listener = call.getArgument(0);
            return null;
        }).when(plugins).registerEvents(any(HiddenCommandListener.class), eq(plugin));
        var lifecycle = CommandTestSupport.lifecycle(plugin);
        engine = new CommandEngine(new StringNativeArgumentTypes(), Logger.getAnonymousLogger());
        engine.register(executor, "fixture", executor, "fixture", "fixture.use", false, List.of("hidden", "alternate"));
        engine.register(executor, "fixture", new Locked(), "locked", "fixture.root", false, List.of("locked"));
        verify(plugins, never()).registerEvents(any(HiddenCommandListener.class), eq(plugin));
        var manager = new CommandManager(engine);
        manager.registerInternalListeners();
        manager.registerInternalListeners();
        verify(plugins).registerEvents(any(HiddenCommandListener.class), eq(plugin));
        eventDispatcher = lifecycle.fire("ultitools").getDispatcher();
        var unrelated = LiteralArgumentBuilder.<CommandSourceStack>literal("hidden")
                .then(LiteralArgumentBuilder.<CommandSourceStack>literal("secret").requires(stack -> false)).build();
        eventDispatcher.register(LiteralArgumentBuilder.<CommandSourceStack>literal("other").redirect(unrelated));
        eventDispatcher.register(LiteralArgumentBuilder.<CommandSourceStack>literal("foreign")
                .then(LiteralArgumentBuilder.<CommandSourceStack>literal("secret").requires(stack -> false)));
    }

    @AfterEach void tearDown() {
        TypeParserRegistry.getInstance().unregister(parser);
        ulti.close();
        bukkit.close();
    }

    @ParameterizedTest
    @CsvSource({
        "secret extra arguments, missing extra arguments, 0, true",
        "SECRET extra arguments, MISSING extra arguments, 0, false",
        "shared secret extra arguments, shared missing extra arguments, 0, true",
        "number not-a-number, missing not-a-number, 0, true",
        "NUMBER not-a-number, MISSING not-a-number, 0, false",
        "console, missing, 0, true",
        "CONSOLE, MISSING, 0, false",
        "console extra arguments, missing extra arguments, 0, true",
        "operator, missing, 0, true",
        "SHARED secret extra, SHARED missing extra, 1, false"
    })
    void hiddenAndMissingCommandsSendIdenticalOrderedReplies(String hidden, String missing, int retries,
            boolean nativeRefusal) throws Exception {
        assertThat(dispatcher.execute("hidden " + missing, source)).isEqualTo(1);
        List<Component> expected = List.copyOf(replies);
        assertThat(expected).isNotEmpty().noneMatch(message -> CommandMessageTestSupport.plain(message).contains("secret")
                || CommandMessageTestSupport.plain(message).contains("console")
                || CommandMessageTestSupport.plain(message).contains("number")
                || CommandMessageTestSupport.plain(message).contains("operator"));
        assertThat(redispatches.get()).isEqualTo(retries);
        replies.clear();
        redispatches.set(0);

        if (nativeRefusal) {
            assertThatThrownBy(() -> dispatcher.execute("hidden " + hidden, source)).isInstanceOf(CommandSyntaxException.class);
            assertThat(replies).isEmpty();
            UnknownCommandEvent event = event("hidden " + hidden);
            listener.onUnknownCommand(event);
            assertThat(event.message()).isNull();
        } else {
            assertThat(dispatcher.execute("hidden " + hidden, source)).isEqualTo(1);
        }

        assertThat(replies).containsExactlyElementsOf(expected);
        assertThat(redispatches.get()).isEqualTo(retries);
        assertThat(executor.hiddenCalls).isZero();
        assertThat(executor.visibleCalls).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"4", "SECRET", "SHARED SECRET", "typed 4 SECRET", "typed 4 secret"})
    void fallbackNamesTheMissingPermissionWithoutExecutingTheMapping(String input) throws Exception {
        assertThat(eventDispatcher.execute("hidden " + input, source)).isEqualTo(1);

        assertThat(replies).extracting(CommandMessageTestSupport::plain)
                .containsExactly("Executing this command requires fixture.secret permission");
        assertThat(executor.hiddenCalls).isZero();
        assertThat(executor.visibleCalls).isZero();
    }

    @ParameterizedTest
    @CsvSource(value = {"custom \"two words\" | true", "restricted \"two words\" | false", "raw \"unclosed\\quote | false"},
            delimiter = '|')
    void missingPermissionConsumesTokensWithoutCallingTheCustomParser(String arguments, boolean fallback) throws Exception {
        String input = "hidden " + arguments;
        if (fallback) {
            assertThat(eventDispatcher.execute(input, source)).isEqualTo(1);
        } else {
            assertThatThrownBy(() -> eventDispatcher.execute(input, source)).isInstanceOf(CommandSyntaxException.class);
            UnknownCommandEvent event = event(input);
            listener.onUnknownCommand(event);
            assertThat(event.message()).isNull();
        }

        assertThat(parser.calls).isZero();
        assertThat(replies).extracting(CommandMessageTestSupport::plain)
                .containsExactly("Executing this command requires fixture.secret permission");
        assertThat(executor.hiddenCalls).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"missing", "4 extra"})
    void invalidInputStillGetsUnknownCommandAndHelp(String input) throws Exception {
        assertThat(eventDispatcher.execute("hidden " + input, source)).isEqualTo(1);

        assertThat(replies).extracting(CommandMessageTestSupport::plain)
                .containsExactly("Unknown command, please enter /hidden help for help", "help: shared open");
        assertThat(executor.hiddenCalls).isZero();
    }

    @Test void theRegisteredTreeStillHidesBranchesFromTheClient() {
        var root = eventDispatcher.getRoot().getChild("hidden");
        assertThat(root.canUse(source)).isTrue();
        assertThat(root.getChild("value").canUse(source)).isFalse();
        assertThat(root.getChild("secret").canUse(source)).isFalse();
        assertThat(root.getChild("shared").canUse(source)).isTrue();

        when(player.hasPermission("fixture.secret")).thenReturn(true);

        assertThat(root.getChild("value").canUse(source)).isTrue();
        assertThat(root.getChild("secret").canUse(source)).isTrue();
    }

    @ParameterizedTest
    @CsvSource({"hidden, secret", "alternate, secret", "ultitools:hidden, secret", "ultitools:alternate, secret",
        "hidden, number 4"})
    void exactHiddenLiteralUsesTheRegisteredListenerForEveryDeliveredLabel(String label, String suffix) throws Exception {
        String input = label + " " + suffix;
        assertThatThrownBy(() -> eventDispatcher.execute(input, source)).isInstanceOf(CommandSyntaxException.class);
        assertThat(replies).isEmpty();
        UnknownCommandEvent event = event(input);

        assertThat(listener).isNotNull();
        listener.onUnknownCommand(event);

        assertThat(event.message()).isNull();
        assertThat(replies).extracting(CommandMessageTestSupport::plain)
                .containsExactly("Executing this command requires fixture.secret permission");
        assertThat(executor.hiddenCalls).isZero();
        verify(plugins).registerEvents(any(HiddenCommandListener.class), eq(plugin));
    }

    @ParameterizedTest
    @ValueSource(strings = {"hidden number not-a-number", "hidden secret extra", "hidden typed not-a-number secret"})
    void authorizedSyntaxAndArgumentFailuresKeepTheirOriginalEventMessage(String input) throws Exception {
        when(player.hasPermission("fixture.secret")).thenReturn(true);
        assertThat(eventDispatcher.execute(input, source)).isEqualTo(1);
        replies.clear();
        UnknownCommandEvent event = event(input);

        listener.onUnknownCommand(event);

        assertThat(event.message()).isEqualTo(VANILLA_ERROR);
        assertThat(replies).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"foreign secret", "other secret", "foreign:hidden secret", "locked secret", "ultitools:locked secret"})
    void foreignOrUnavailableRootsKeepTheirOriginalEventMessage(String input) throws Exception {
        assertThatThrownBy(() -> eventDispatcher.execute(input, source)).isInstanceOf(CommandSyntaxException.class);
        UnknownCommandEvent event = event(input);

        listener.onUnknownCommand(event);

        assertThat(event.message()).isEqualTo(VANILLA_ERROR);
        assertThat(replies).isEmpty();
    }

    private void registerRedirects() {
        eventDispatcher.register(LiteralArgumentBuilder.<CommandSourceStack>literal("run")
                .redirect(eventDispatcher.getRoot()));
        eventDispatcher.register(LiteralArgumentBuilder.<CommandSourceStack>literal("short")
                .redirect(eventDispatcher.getRoot().getChild("hidden")));
        eventDispatcher.register(LiteralArgumentBuilder.<CommandSourceStack>literal("sub")
                .redirect(eventDispatcher.getRoot().getChild("hidden").getChild("shared")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"hidden shared leaf", "run hidden shared leaf", "short shared leaf",
            "sub leaf", "run sub leaf"})
    void permittedConsoleRunsTheLeafExactlyOnce(String input) throws Exception {
        var console = mock(ConsoleCommandSender.class);
        when(console.hasPermission(anyString())).thenReturn(true);
        when(console.isOp()).thenReturn(true);
        registerRedirects();

        eventDispatcher.execute(input, CommandTestSupport.source(console));

        assertThat(executor.leafCalls).as(input).isOne();
        verify(console, never()).sendMessage(anyString());
        verify(console, never()).sendMessage(any(Component.class));
    }

    @ParameterizedTest
    @CsvSource({
        "hidden shared lock bar, bar",
        "short shared lock bar, bar",
        "run hidden shared lock bar, bar",
        "execute run hidden shared lock bar, bar",
        "leaf lock bar, bar",
        "run leaf lock bar, bar",
        "execute run leaf lock bar, bar",
        "leaf lock, ''",
        "shortcut bar, bar",
        "leaf deep nested lock bar, bar",
        "deep lock bar, bar",
        "deep lock, ''",
        "deep say, ''",
        "deep say two words, two words",
        "execute run deep say two words, two words"
    })
    void permittedRedirectPreservesArguments(String input, String expected) throws Exception {
        var console = mock(ConsoleCommandSender.class);
        when(console.hasPermission(anyString())).thenReturn(true);
        when(console.isOp()).thenReturn(true);
        registerRedirects();
        var root = eventDispatcher.getRoot();
        var shared = root.getChild("hidden").getChild("shared");
        eventDispatcher.register(LiteralArgumentBuilder.<CommandSourceStack>literal("leaf").redirect(shared));
        eventDispatcher.register(LiteralArgumentBuilder.<CommandSourceStack>literal("shortcut")
                .redirect(shared.getChild("lock")));
        eventDispatcher.register(LiteralArgumentBuilder.<CommandSourceStack>literal("deep")
                .redirect(shared.getChild("deep").getChild("nested")));
        eventDispatcher.register(LiteralArgumentBuilder.<CommandSourceStack>literal("execute")
                .then(LiteralArgumentBuilder.<CommandSourceStack>literal("run").redirect(root)));

        var parsed = eventDispatcher.parse(input, CommandTestSupport.source(console));
        if (!expected.isEmpty()) {
            var arguments = parsed.getContext().getLastChild().getArguments();
            assertThat(arguments.get("value").getResult()).as(input).isEqualTo(expected);
        }
        eventDispatcher.execute(parsed);

        assertThat(executor.received).as(input).containsExactly(expected);
        verify(console, never()).sendMessage(anyString());
        verify(console, never()).sendMessage(any(Component.class));
    }

    @ParameterizedTest
    @ValueSource(strings = {"run hidden secret", "run alternate secret", "short secret", "sub secret", "run sub secret"})
    void redirectedHiddenLiteralReportsTheMissingPermission(String input) throws Exception {
        registerRedirects();
        assertThatThrownBy(() -> eventDispatcher.execute(input, source)).isInstanceOf(CommandSyntaxException.class);
        UnknownCommandEvent event = event(input);

        listener.onUnknownCommand(event);

        assertThat(event.message()).isNull();
        assertThat(replies).extracting(CommandMessageTestSupport::plain)
                .containsExactly("Executing this command requires fixture.secret permission");
        assertThat(executor.hiddenCalls).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"alternate secret", "run alternate secret", "short secret"})
    void replacedAliasDoesNotClaimAnotherCommandsError(String input) throws Exception {
        var root = eventDispatcher.getRoot();
        assertThat(root.getChildren().remove(root.getChild("alternate"))).isTrue();
        var replacement = eventDispatcher.register(LiteralArgumentBuilder.<CommandSourceStack>literal("alternate")
                .then(LiteralArgumentBuilder.<CommandSourceStack>literal("secret").requires(stack -> false)));
        eventDispatcher.register(LiteralArgumentBuilder.<CommandSourceStack>literal("run").redirect(root));
        eventDispatcher.register(LiteralArgumentBuilder.<CommandSourceStack>literal("short").redirect(replacement));
        assertThatThrownBy(() -> eventDispatcher.execute(input, source)).isInstanceOf(CommandSyntaxException.class);
        var event = event(input);

        listener.onUnknownCommand(event);

        assertThat(event.message()).isEqualTo(VANILLA_ERROR);
        assertThat(replies).isEmpty();
    }

    @Test void unrelatedSyntaxErrorDoesNotRepeatPermissionChecks() throws Exception {
        var checks = new AtomicInteger();
        eventDispatcher.register(LiteralArgumentBuilder.<CommandSourceStack>literal("colors")
                .then(LiteralArgumentBuilder.<CommandSourceStack>literal("red")
                        .requires(stack -> checks.incrementAndGet() > 0)
                        .then(LiteralArgumentBuilder.<CommandSourceStack>literal("ok"))));
        String input = "colors red missing";
        assertThatThrownBy(() -> eventDispatcher.execute(input, source)).isInstanceOf(CommandSyntaxException.class);
        assertThat(checks.get()).isOne();
        var event = event(input);

        listener.onUnknownCommand(event);

        assertThat(checks.get()).isOne();
        assertThat(event.message()).isEqualTo(VANILLA_ERROR);
    }

    @Test void invalidArgumentBeforeAHiddenLiteralIsNotTakenOver() throws Exception {
        String input = "hidden typed not-a-number secret";
        assertThat(eventDispatcher.execute(input, source)).isEqualTo(1);
        replies.clear();
        UnknownCommandEvent event = event(input);

        listener.onUnknownCommand(event);

        assertThat(event.message()).isEqualTo(VANILLA_ERROR);
        assertThat(replies).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void visibleParserFailureWinsRegardlessOfHiddenSiblingOrder(boolean hiddenFirst) throws Exception {
        String failureMessage = "fixture rejected the visible argument";
        var visibleParser = new CountingParser();
        visibleParser.failureMessage = failureMessage;
        var visible = RequiredArgumentBuilder.<CommandSourceStack, CustomValue>argument("visible",
                new TypeParserArgumentType<>(visibleParser, new TokenArgumentType()));
        var hidden = RequiredArgumentBuilder.<CommandSourceStack, CustomValue>argument("hidden",
                new TypeParserArgumentType<>(parser, new TokenArgumentType())).requires(stack -> false);
        var root = LiteralArgumentBuilder.<CommandSourceStack>literal("hidden");
        if (hiddenFirst) {
            root.then(hidden).then(visible);
        } else {
            root.then(visible).then(hidden);
        }
        var repliesDispatcher = new CommandDispatcher<CommandSourceStack>();
        var framework = new FrameworkReplies(executor, root.build(), repliesDispatcher::execute);
        repliesDispatcher.getRoot().addChild(framework.tree());

        assertThat(repliesDispatcher.execute("hidden invalid", source)).isEqualTo(1);

        assertThat(replies).extracting(CommandMessageTestSupport::plain).containsExactly(failureMessage);
        assertThat(visibleParser.calls).isPositive();
        assertThat(parser.calls).isZero();
    }

    @Test void anUnloadedBindingDoesNotClaimItsFormerRegisteredLabels() throws Exception {
        engine.unregister(executor);
        assertThatThrownBy(() -> eventDispatcher.execute("ultitools:hidden secret", source))
                .isInstanceOf(CommandSyntaxException.class);
        UnknownCommandEvent event = event("ultitools:hidden secret");

        listener.onUnknownCommand(event);

        assertThat(event.message()).isEqualTo(VANILLA_ERROR);
        assertThat(replies).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({"secret, 0", "SECRET, 1", "shared secret, 0", "SHARED SECRET, 1", "4, 0", "number 4, 0", "typed 4 SECRET, 1"})
    void authorizedSenderStillExecutesTheHiddenMappingOnce(String input, int retries) throws Exception {
        when(player.hasPermission("fixture.secret")).thenReturn(true);

        assertThat(dispatcher.execute("hidden " + input, source)).isEqualTo(1);

        assertThat(executor.hiddenCalls).isEqualTo(1);
        assertThat(executor.visibleCalls).isZero();
        assertThat(redispatches.get()).isEqualTo(retries);
        assertThat(replies).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"shared open", "SHARED OPEN"})
    void visibleCommandKeepsCaseRecoveryAndExecutesOnce(String input) throws Exception {
        assertThat(dispatcher.execute("hidden " + input, source)).isEqualTo(1);

        assertThat(executor.visibleCalls).isEqualTo(1);
        assertThat(executor.hiddenCalls).isZero();
        assertThat(redispatches.get()).isEqualTo(input.equals("shared open") ? 0 : 1);
        assertThat(replies).isEmpty();
    }

    private UnknownCommandEvent event(String input) {
        return new UnknownCommandEvent(source, input, VANILLA_ERROR);
    }

    @CmdExecutor(alias = "hidden", permission = "fixture.use")
    static class Fixture extends BaseCommandExecutor {
        int hiddenCalls;
        final List<String> received = new ArrayList<>();
        int leafCalls;
        int visibleCalls;
        Fixture() { super(ValidatorChain.builder().build()); }
        @CmdMapping(format = "secret", permission = "fixture.secret")
        public void secret() { hiddenCalls++; }
        @CmdMapping(format = "<value>", permission = "fixture.secret")
        public void value(@CmdParam("value") int value) { hiddenCalls++; }
        @CmdMapping(format = "shared secret", permission = "fixture.secret")
        public void sharedSecret() { hiddenCalls++; }
        @CmdMapping(format = "shared leaf", permission = "fixture.secret")
        public void leaf() { leafCalls++; }
        @CmdMapping(format = "shared lock", permission = "fixture.secret")
        public void lock() { received.add(""); }
        @CmdMapping(format = "shared lock <value>", permission = "fixture.secret")
        public void lock(@CmdParam("value") String value) { received.add(value); }
        @CmdMapping(format = "shared deep nested lock", permission = "fixture.secret")
        public void deepLock() { received.add(""); }
        @CmdMapping(format = "shared deep nested lock <value>", permission = "fixture.secret")
        public void deepLock(@CmdParam("value") String value) { received.add(value); }
        @CmdMapping(format = "shared deep nested say <value...>", permission = "fixture.secret")
        public void say(@CmdParam("value") String value) { received.add(value); }
        @CmdMapping(format = "number <value>", permission = "fixture.secret")
        public void number(@CmdParam("value") int value) { hiddenCalls++; }
        @CmdTarget(CmdTarget.CmdTargetType.CONSOLE)
        @CmdMapping(format = "console", permission = "fixture.secret")
        public void console() { hiddenCalls++; }
        @CmdMapping(format = "operator", requireOp = true)
        public void operator() { hiddenCalls++; }
        @CmdMapping(format = "shared")
        public void shared() { visibleCalls++; }
        @CmdMapping(format = "shared open")
        public void open() { visibleCalls++; }
        @CmdMapping(format = "typed <value> secret", permission = "fixture.secret")
        public void typedSecret(@CmdParam("value") int value) { hiddenCalls++; }
        @CmdMapping(format = "typed <value> open")
        public void typedOpen(@CmdParam("value") int value) { visibleCalls++; }
        @CmdMapping(format = "custom open")
        public void customOpen() { visibleCalls++; }
        @CmdMapping(format = "custom <value>", permission = "fixture.secret")
        public void custom(@CmdParam("value") CustomValue value) { hiddenCalls++; }
        @CmdMapping(format = "restricted <value>", permission = "fixture.secret")
        public void restricted(@CmdParam("value") CustomValue value) { hiddenCalls++; }
        @CmdMapping(format = "raw <value>", permission = "fixture.secret")
        public void raw(@CmdParam(value = "value", raw = true) CustomValue value) { hiddenCalls++; }
        @Override protected void handleHelp(CommandSender sender) { sender.sendMessage("help: shared open"); }
    }

    private record CustomValue(String text) {}

    private static final class CountingParser implements TypeParser<CustomValue> {
        int calls;
        String failureMessage;
        @Override public Class<CustomValue> getPrimaryType() { return CustomValue.class; }
        @Override public List<Class<?>> getSupportedTypes() { return List.of(CustomValue.class); }
        @Override public CustomValue parse(String value) {
            calls++;
            if (failureMessage != null) {
                throw new TypeParseException(failureMessage);
            }
            return new CustomValue(value);
        }
    }

    @CmdExecutor(alias = "locked", permission = "fixture.root")
    static class Locked extends BaseCommandExecutor {
        @CmdMapping(format = "secret", permission = "fixture.secret")
        public void secret() { /* Rejected by the root requirement. */ }
        @Override protected void handleHelp(CommandSender sender) { sender.sendMessage("locked help"); }
    }
}
