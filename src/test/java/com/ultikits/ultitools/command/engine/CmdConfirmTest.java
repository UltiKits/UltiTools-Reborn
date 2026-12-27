package com.ultikits.ultitools.command.engine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Logger;
import java.util.stream.Stream;

import org.bukkit.Bukkit;
import org.bukkit.command.BlockCommandSender;
import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.command.RemoteConsoleCommandSender;
import org.bukkit.entity.Player;
import org.bukkit.entity.minecart.CommandMinecart;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.command.BaseCommandExecutor;
import com.ultikits.ultitools.abstracts.command.CommandContext;
import com.ultikits.ultitools.abstracts.command.CommandOrigin;
import com.ultikits.ultitools.abstracts.command.CommandRuntime;
import com.ultikits.ultitools.abstracts.command.CommandTestExtension;
import com.ultikits.ultitools.abstracts.command.parser.TypeParser;
import com.ultikits.ultitools.annotations.command.CmdConfirm;
import com.ultikits.ultitools.annotations.command.CmdExecutor;
import com.ultikits.ultitools.annotations.command.CmdMapping;
import com.ultikits.ultitools.annotations.command.CmdParam;
import com.ultikits.ultitools.annotations.command.UsageLimit;
import com.ultikits.ultitools.api.ExternalPluginAdapter;
import com.ultikits.ultitools.context.SimpleContainer;
import com.ultikits.ultitools.exceptions.Refusal;
import com.ultikits.ultitools.manager.CommandExecutionManager;
import com.ultikits.ultitools.text.MessageKey;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.CloseReason;
import com.ultikits.ultitools.ui.Confirm;
import com.ultikits.ultitools.ui.ShowOptions;
import com.ultikits.ultitools.ui.UiResult;
import com.ultikits.ultitools.ui.UiService;
import com.ultikits.ultitools.ui.UiSession;
import io.papermc.paper.command.brigadier.CommandSourceStack;

/** {@code @CmdConfirm} on commands registered by a connected external plugin. */
@ExtendWith(CommandTestExtension.class)
class CmdConfirmTest {
    private static final String QUESTION = "ultitools:command.confirm.question";
    private static final String REPEAT = "ultitools:command.confirm.repeat";
    private static final String NOT_RUN = "ultitools:command.confirm.not_run";
    private static final String UNSUPPORTED = "ultitools:command.confirm.unsupported";

    private static final String FEATURE_OFF = "ultitools:command.error.feature_off";

    private final World world = new World();
    private final UltiTools framework = mock(UltiTools.class);
    private final ExternalPluginAdapter owner = mock(ExternalPluginAdapter.class);
    private final UiService ui = mock(UiService.class);
    private final CompletableFuture<UiResult<Boolean>> answer = new CompletableFuture<>();
    private final ConsoleCommandSender console = mock(ConsoleCommandSender.class);
    private final Player player = mock(Player.class);
    private MockedStatic<Bukkit> bukkit;
    private MockedStatic<UltiTools> plugin;
    private CommandEngine engine;
    private CommandDispatcher<CommandSourceStack> dispatcher;
    private int tick;

    @BeforeEach void register() {
        bukkit = mockStatic(Bukkit.class);
        bukkit.when(Bukkit::getCurrentTick).thenAnswer(call -> tick);
        plugin = mockStatic(UltiTools.class);
        plugin.when(UltiTools::getInstance).thenReturn(framework);
        when(framework.isEnabled()).thenReturn(true);
        var javaPlugin = mock(JavaPlugin.class);
        when(javaPlugin.isEnabled()).thenReturn(true);
        when(owner.isConnected()).thenReturn(true);
        when(owner.getJavaPlugin()).thenReturn(javaPlugin);
        var container = mock(SimpleContainer.class);
        when(owner.getContext()).thenReturn(container);
        when(container.getBean(UiService.class)).thenReturn(ui);
        when(container.getBeanNamesForType(TypeParser.class)).thenReturn(new String[0]);
        UiSession<Boolean> session = mock();
        when(session.result()).thenReturn(answer);
        when(ui.show(any(), any(Confirm.class), any())).thenReturn(session);
        when(player.locale()).thenReturn(Locale.ENGLISH);
        when(player.getUniqueId()).thenReturn(UUID.randomUUID());
        when(player.hasPermission("world.admin")).thenReturn(true);
        when(console.hasPermission("world.admin")).thenReturn(true);
        var lifecycle = CommandTestSupport.lifecycle(framework);
        engine = new CommandEngine(new StringNativeArgumentTypes(), Logger.getAnonymousLogger());
        // The permission is given at registration, so only the command's root knows it.
        assertThat(engine.register(owner, "fixture", world, "", "world.admin", false, List.of("world", "w"))).isTrue();
        dispatcher = lifecycle.fire().getDispatcher();
    }

    @AfterEach void close() {
        plugin.close();
        bukkit.close();
    }

    /** One input in a server tick of its own. */
    private void dispatch(CommandSender sender, String input) throws Exception {
        tick++;
        assertThat(dispatcher.execute(input, CommandTestSupport.source(sender))).isOne();
    }

    /** One input that runs the command twice, as {@code execute as} does for two targets. */
    private void dispatchTwice(CommandSender sender, String input) throws Exception {
        tick++;
        dispatcher.register(LiteralArgumentBuilder.<CommandSourceStack>literal("twice")
                .fork(dispatcher.getRoot(), call -> List.of(call.getSource(), call.getSource())));
        assertThat(dispatcher.execute("twice " + input, CommandTestSupport.source(sender))).isEqualTo(2);
    }

    private static List<String> sentTo(CommandSender sender) {
        var texts = ArgumentCaptor.forClass(Text.class);
        verify(CommandRuntime.messages(), org.mockito.Mockito.atLeast(0)).send(org.mockito.ArgumentMatchers.eq(sender), texts.capture());
        return texts.getAllValues().stream().map(text -> ((Text.Translated) text).key().toString()).toList();
    }

    @Test void consoleRunsTheCommandOnlyWhenItIsRepeated() throws Exception {
        dispatch(console, "world delete alpha");
        assertThat(world.deleted).isEmpty();
        assertThat(sentTo(console)).containsExactly(QUESTION, REPEAT);
        dispatch(console, "world delete alpha");
        assertThat(world.deleted).containsExactly("alpha");
        // One confirmation covers one run.
        dispatch(console, "world delete alpha");
        assertThat(world.deleted).containsExactly("alpha");
    }

    @ParameterizedTest @ValueSource(classes = {ConsoleCommandSender.class, RemoteConsoleCommandSender.class})
    void oneInputCannotAskAndConfirm(Class<? extends CommandSender> type) throws Exception {
        var sender = mock(type);
        when(sender.hasPermission("world.admin")).thenReturn(true);
        dispatchTwice(sender, "world delete alpha");
        assertThat(world.deleted).isEmpty();
        assertThat(sentTo(sender)).containsExactly(QUESTION, REPEAT, QUESTION, REPEAT);
        dispatch(sender, "world delete alpha");
        assertThat(world.deleted).containsExactly("alpha");
    }

    @Test void onePanelRequestCannotAskAndConfirm() throws Exception {
        try (var panel = mockStatic(CommandExecutionManager.class)) {
            bukkit.when(Bukkit::getServer).thenReturn(mock(org.bukkit.Server.class, org.mockito.Answers.RETURNS_DEEP_STUBS));
            panel.when(CommandExecutionManager::isPanelDispatch).thenReturn(true);
            var sender = mock(CommandSender.class);
            when(sender.hasPermission("world.admin")).thenReturn(true);
            dispatchTwice(sender, "world delete alpha");
            assertThat(world.deleted).isEmpty();
            dispatch(sender, "world delete alpha");
            assertThat(world.deleted).containsExactly("alpha");
        }
    }

    @Test void differentArgumentsOrMappingAskAgain() throws Exception {
        dispatch(console, "world delete alpha");
        dispatch(console, "world delete beta");
        dispatch(console, "world delete alpha");
        dispatch(console, "world reset alpha");
        dispatch(console, "world delete alpha");
        assertThat(world.deleted).isEmpty();
        assertThat(world.reset).isEmpty();
    }

    @Test void commandsWithoutTheAnnotationRunAtOnceAndKeepTheWaitingOne() throws Exception {
        dispatch(console, "world delete alpha");
        dispatch(console, "world list");
        dispatch(console, "world delete alpha");
        assertThat(world.lists).isOne();
        assertThat(world.deleted).containsExactly("alpha");
    }

    static Stream<Class<? extends CommandSender>> refusedSenders() {
        return Stream.of(BlockCommandSender.class, CommandMinecart.class, CommandSender.class);
    }

    @ParameterizedTest @MethodSource("refusedSenders")
    void otherSendersAreRefusedHoweverOftenTheyRepeat(Class<? extends CommandSender> type) throws Exception {
        var sender = mock(type);
        when(sender.hasPermission("world.admin")).thenReturn(true);
        dispatch(sender, "world delete alpha");
        dispatch(sender, "world delete alpha");
        assertThat(world.deleted).isEmpty();
        assertThat(sentTo(sender)).containsExactly(UNSUPPORTED, UNSUPPORTED);
    }

    @Test void consoleRemoteConsoleAndPanelDoNotConfirmForEachOther() throws Exception {
        var remote = mock(RemoteConsoleCommandSender.class);
        when(remote.hasPermission("world.admin")).thenReturn(true);
        dispatch(console, "world delete alpha");
        dispatch(remote, "world delete alpha");
        assertThat(world.deleted).isEmpty();
        dispatch(remote, "world delete alpha");
        assertThat(world.deleted).containsExactly("alpha");
        try (var panel = mockStatic(CommandExecutionManager.class)) {
            bukkit.when(Bukkit::getServer).thenReturn(mock(org.bukkit.Server.class, org.mockito.Answers.RETURNS_DEEP_STUBS));
            panel.when(CommandExecutionManager::isPanelDispatch).thenReturn(true);
            // Every panel request has its own sender object.
            for (int request = 1; request <= 2; request++) {
                var sender = mock(CommandSender.class);
                when(sender.hasPermission("world.admin")).thenReturn(true);
                dispatch(sender, "world delete beta");
                assertThat(world.deleted).hasSize(request);
            }
            var block = mock(BlockCommandSender.class);
            when(block.hasPermission("world.admin")).thenReturn(true);
            dispatch(block, "world delete gamma");
            assertThat(sentTo(block)).containsExactly(UNSUPPORTED);
        }
        assertThat(world.deleted).containsExactly("alpha", "beta");
    }

    private void call(long timestamp, Object value) throws Exception {
        call(timestamp, value, ++tick);
    }

    private void call(long timestamp, Object value, int arrivedIn) throws Exception {
        var method = World.class.getMethod("delete", String.class);
        CommandRuntime.invoke(world, CommandContext.builder().sender(console).commandName("world").alias("world")
                .rawArgs(new String[]{"delete", "x"}).matchedMethod(method).matchedFormat("delete <name>")
                .parsedParams(java.util.Map.of("name", "x", "target", value)).executorClass(World.class)
                .executor(world).timestamp(timestamp).build(), java.util.Map.of(),
                new CommandOrigin(() -> true, () -> true, () -> null, false, arrivedIn));
    }

    @Test void repeatingTooLateAsksAgain() throws Exception {
        call(1_000, "x");
        call(31_001, "x");
        assertThat(world.deleted).isEmpty();
        call(61_001, "x");
        assertThat(world.deleted).containsExactly("x");
        // A clock set back must not extend the window.
        call(100_000, "x");
        call(99_999, "x");
        assertThat(world.deleted).containsExactly("x");
    }

    @Test void aCallThatArrivedBeforeTheQuestionDoesNotConfirmIt() throws Exception {
        // Two calls from one input reach the question several ticks later, after their player lookups.
        tick = 5;
        call(1, "x", 1);
        tick = 6;
        call(1, "x", 1);
        assertThat(world.deleted).isEmpty();
        call(2, "x", 7);
        assertThat(world.deleted).containsExactly("x");
    }

    @Test void aSelectorThatPicksAnotherPlayerAsksAgain() throws Exception {
        var other = mock(Player.class);
        when(other.getUniqueId()).thenReturn(UUID.randomUUID());
        call(1, player);
        call(2, other);
        call(3, new Player[]{other, player});
        call(4, new Player[]{player, other});
        assertThat(world.deleted).isEmpty();
        call(5, new Player[]{player, other});
        assertThat(world.deleted).containsExactly("x");
    }

    @Test void playerSeesADialogWithTheCommandAndTheTimeLimit() throws Exception {
        dispatch(player, "w wipe alpha");
        var intent = ArgumentCaptor.forClass(Confirm.class);
        var options = ArgumentCaptor.forClass(ShowOptions.class);
        verify(ui).show(org.mockito.ArgumentMatchers.eq(player), intent.capture(), options.capture());
        assertThat(options.getValue().timeout()).contains(java.time.Duration.ofSeconds(5));
        assertThat(intent.getValue().body()).singleElement().satisfies(text ->
                assertThat(((Text.Translated) text).key()).isEqualTo(MessageKey.parse("fixture:wipe.question")));
        assertThat(intent.getValue().toString()).contains("/w wipe alpha");
        assertThat(world.deleted).isEmpty();
    }

    @Test void playerCommandRunsAfterYes() throws Exception {
        dispatch(player, "world delete alpha");
        assertThat(world.deleted).isEmpty();
        answer.complete(new UiResult.Completed<>(true));
        assertThat(world.deleted).containsExactly("alpha");
        assertThat(sentTo(player)).isEmpty();
    }

    /** No dispatcher is left after the answer, so the executor itself must deliver what an override refuses. */
    @ParameterizedTest @ValueSource(booleans = {true, false})
    void aRefusalAfterYesReachesThePlayer(boolean fromTheOverride) throws Exception {
        Text no = Text.plain("The world is in use");
        dispatch(player, "world delete alpha");
        if (fromTheOverride) world.overrideRefusal = Refusal.of(no);
        else world.validatorRefusal = Refusal.of(no);
        answer.complete(new UiResult.Completed<>(true));
        assertThat(world.deleted).isEmpty();
        verify(CommandRuntime.messages()).send(player, no);
        String key = World.class.getMethod("delete", String.class).toString();
        assertThat(world.getLockValidator().isLocked(player.getUniqueId(), key)).isFalse();
    }

    @Test void playerRepeatingTheCommandOnlyOpensAnotherDialog() throws Exception {
        dispatch(player, "world delete alpha");
        dispatch(player, "world delete alpha");
        assertThat(world.deleted).isEmpty();
    }

    @Test void playerWhoSaysNoIsToldNothingRan() throws Exception {
        dispatch(player, "world delete alpha");
        answer.complete(new UiResult.Completed<>(false));
        assertThat(world.deleted).isEmpty();
        assertThat(sentTo(player)).containsExactly(NOT_RUN);
    }

    @ParameterizedTest @EnumSource(CloseReason.class)
    void aDialogThatClosesWithoutAnAnswerRunsNothing(CloseReason reason) throws Exception {
        dispatch(player, "world delete alpha");
        answer.complete(new UiResult.Closed<>(reason));
        assertThat(world.deleted).isEmpty();
        assertThat(sentTo(player)).isEqualTo(reason == CloseReason.DISCONNECTED ? List.of() : List.of(NOT_RUN));
    }

    @Test void anUnansweredQuestionHoldsNoLockAndYesTakesIt() throws Exception {
        dispatch(player, "world delete alpha");
        String key = World.class.getMethod("delete", String.class).toString();
        assertThat(world.getLockValidator().isLocked(player.getUniqueId(), key)).isFalse();
        world.lockKey = key;
        answer.complete(new UiResult.Completed<>(true));
        assertThat(world.lockedDuringBody).isTrue();
    }

    @Test void permissionLostWhileTheDialogIsOpenStopsTheCommand() throws Exception {
        dispatch(player, "world delete alpha");
        when(player.hasPermission("world.admin")).thenReturn(false);
        answer.complete(new UiResult.Completed<>(true));
        assertThat(world.deleted).isEmpty();
        assertThat(sentTo(player)).containsExactly(NOT_RUN);
    }

    @Test void validatorsRunAgainAfterYes() throws Exception {
        dispatch(player, "world delete alpha");
        world.closed = true;
        answer.complete(new UiResult.Completed<>(true));
        assertThat(world.deleted).isEmpty();
        verify(player).sendMessage("closed");
    }

    @Test void turningTheFeatureOffWhileTheDialogIsOpenAnswersOnlyThatItIsOff() throws Exception {
        dispatch(player, "world delete alpha");
        CommandRuntime.bindSwitch(world, () -> false);
        world.closed = true; // A custom validator that runs would answer "closed".
        answer.complete(new UiResult.Completed<>(true));
        assertThat(world.deleted).isEmpty();
        assertThat(sentTo(player)).containsExactly(FEATURE_OFF);
        verify(player, never()).sendMessage("closed");
    }

    @Test void aCommandThatIsOffAsksNothing() throws Exception {
        CommandRuntime.bindSwitch(world, () -> false);
        dispatch(player, "world delete alpha");
        dispatch(console, "world delete alpha");
        dispatch(console, "world delete alpha");
        assertThat(world.deleted).isEmpty();
        assertThat(sentTo(player)).containsExactly(FEATURE_OFF);
        assertThat(sentTo(console)).containsExactly(FEATURE_OFF, FEATURE_OFF);
        verify(ui, never()).show(any(), any(Confirm.class), any());
    }

    @Test void unregisteringTheCommandStopsAnOpenDialog() throws Exception {
        dispatch(player, "world delete alpha");
        engine.unregister(owner);
        answer.complete(new UiResult.Completed<>(true));
        assertThat(world.deleted).isEmpty();
    }

    @Test void withoutAUiServiceThePlayerCommandDoesNotRun() throws Exception {
        when(owner.getContext()).thenReturn(null);
        dispatch(player, "world delete alpha");
        assertThat(world.deleted).isEmpty();
        assertThat(sentTo(player)).containsExactly(NOT_RUN);
        verify(ui, never()).show(any(), any(Confirm.class), any());
    }

    @Test void invalidDeclarationsAreRefusedAtRegistration() {
        assertThatThrownBy(() -> engine.register(owner, "fixture", new NoTime(), "", "", false, List.of("bad")))
                .isInstanceOf(CommandCompilationException.class).hasMessageContaining("from 1 to 43200, not 0");
        assertThatThrownBy(() -> engine.register(owner, "fixture", new TooLong(), "", "", false, List.of("bad")))
                .isInstanceOf(CommandCompilationException.class).hasMessageContaining("not 43201");
        assertThatThrownBy(() -> engine.register(owner, "fixture", new BareKey(), "", "", false, List.of("bad")))
                .isInstanceOf(CommandCompilationException.class).hasMessageContaining("'world.delete.confirm'");
    }

    @CmdExecutor(alias = "world")
    static class World extends BaseCommandExecutor {
        final List<String> deleted = new ArrayList<>();
        final List<String> reset = new ArrayList<>();
        int lists;
        boolean closed;
        String lockKey;
        boolean lockedDuringBody;
        Refusal overrideRefusal;
        Refusal validatorRefusal;

        World() {
            addValidator(context -> {
                if (validatorRefusal != null) throw validatorRefusal;
                return com.ultikits.ultitools.abstracts.command.validation.CommandValidator.ValidationResult.success();
            });
            addValidator(context -> closed
                    ? com.ultikits.ultitools.abstracts.command.validation.CommandValidator.ValidationResult.failure("closed")
                    : com.ultikits.ultitools.abstracts.command.validation.CommandValidator.ValidationResult.success());
        }

        @Override protected void executeCommand(CommandContext context, java.lang.reflect.Method method, Object[] params,
                com.ultikits.ultitools.abstracts.command.validation.ValidatorChain.ChainValidationResult validationResult) {
            if (overrideRefusal != null) throw overrideRefusal;
            super.executeCommand(context, method, params, validationResult);
        }

        @CmdConfirm @UsageLimit(UsageLimit.LimitType.ALL) @CmdMapping(format = "delete <name>")
        public void delete(@CmdParam("name") String name) {
            deleted.add(name);
            lockedDuringBody = lockKey != null && getLockValidator().isLocked(new UUID(0, 0), lockKey);
        }
        @CmdConfirm @CmdMapping(format = "reset <name>")
        public void reset(@CmdParam("name") String name) { reset.add(name); }
        @CmdConfirm(seconds = 5, message = "fixture:wipe.question") @CmdMapping(format = "wipe <name>")
        public void wipe(@CmdParam("name") String name) { deleted.add(name); }
        @CmdMapping(format = "list") public void list() { lists++; }
        @Override protected void handleHelp(CommandSender sender) { /* Not dispatched. */ }
    }

    abstract static class Bad extends BaseCommandExecutor {
        @Override protected void handleHelp(CommandSender sender) { /* Never registered. */ }
    }
    static class NoTime extends Bad {
        @CmdConfirm(seconds = 0) @CmdMapping(format = "") public void run() { /* Never registered. */ }
    }
    static class TooLong extends Bad {
        @CmdConfirm(seconds = 43_201) @CmdMapping(format = "") public void run() { /* Never registered. */ }
    }
    static class BareKey extends Bad {
        @CmdConfirm(message = "world.delete.confirm") @CmdMapping(format = "") public void run() { /* Never registered. */ }
    }
}
