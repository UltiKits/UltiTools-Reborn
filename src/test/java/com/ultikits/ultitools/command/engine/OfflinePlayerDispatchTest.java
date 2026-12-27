package com.ultikits.ultitools.command.engine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.lang.reflect.Method;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.FutureTask;
import java.util.logging.Logger;

import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.command.BaseCommandExecutor;
import com.ultikits.ultitools.abstracts.command.CommandContext;
import com.ultikits.ultitools.abstracts.command.CommandKeys;
import com.ultikits.ultitools.abstracts.command.CommandMessageTestSupport;
import com.ultikits.ultitools.abstracts.command.CommandRuntime;
import com.ultikits.ultitools.abstracts.command.CommandTestExtension;
import com.ultikits.ultitools.abstracts.command.validation.CommandValidator.ValidationResult;
import com.ultikits.ultitools.abstracts.command.validation.ValidatorChain;
import com.ultikits.ultitools.abstracts.command.validation.validators.PermissionValidator;
import com.ultikits.ultitools.annotations.command.AsyncCommand;
import com.ultikits.ultitools.annotations.command.CmdCD;
import com.ultikits.ultitools.annotations.command.CmdMapping;
import com.ultikits.ultitools.annotations.command.CmdParam;
import com.ultikits.ultitools.annotations.command.RunAsync;
import com.ultikits.ultitools.annotations.command.UsageLimit;
import com.ultikits.ultitools.api.ExternalPluginAdapter;
import com.ultikits.ultitools.exceptions.Refusal;
import com.ultikits.ultitools.manager.CommandExecutionManager;
import com.ultikits.ultitools.scheduling.TaskHandle;
import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.text.MessageKey;
import com.ultikits.ultitools.text.Text;
import io.papermc.paper.command.brigadier.CommandSourceStack;

@ExtendWith(CommandTestExtension.class)
class OfflinePlayerDispatchTest {
    private final Fixture fixture = new Fixture();
    private final Player sender = mock(Player.class);
    private final UUID id = UUID.randomUUID();
    private final OfflinePlayer cached = mock(OfflinePlayer.class);
    private final OfflinePlayer remote = mock(OfflinePlayer.class);
    private final Queue<Runnable> workers = new ArrayDeque<>();
    private final Queue<Runnable> global = new ArrayDeque<>();
    private final List<String> requests = new ArrayList<>();
    private final CompletableFuture<Void> lookupTask = new CompletableFuture<>();
    private final Thread dispatchThread = Thread.currentThread();
    private final UltiTools framework = mock(UltiTools.class);
    private MockedStatic<Bukkit> bukkit;
    private MockedStatic<UltiTools> plugin;
    private CommandDispatcher<CommandSourceStack> dispatcher;
    private CommandEngine engine;

    @BeforeEach void register() {
        bukkit = mockStatic(Bukkit.class);
        plugin = mockStatic(UltiTools.class);
        plugin.when(UltiTools::getInstance).thenReturn(framework);
        when(framework.isEnabled()).thenReturn(true);
        when(sender.getUniqueId()).thenReturn(id);
        when(sender.isOnline()).thenReturn(true);
        when(sender.getName()).thenReturn("Alex");
        when(sender.locale()).thenReturn(Locale.ENGLISH);
        bukkit.when(Bukkit::getOnlinePlayers).thenReturn(List.of(sender));
        bukkit.when(() -> Bukkit.getPlayerExact("Alex")).thenReturn(sender);
        bukkit.when(() -> Bukkit.getOfflinePlayerIfCached("Cached")).thenReturn(cached);
        bukkit.when(() -> Bukkit.getOfflinePlayer(anyString())).thenReturn(remote);
        var handle = mock(TaskHandle.class);
        when(handle.completion()).thenReturn(lookupTask);
        var asyncContext = CommandRuntime.scheduler().async();
        var globalContext = CommandRuntime.scheduler().global();
        doAnswer(call -> { workers.add(call.getArgument(0)); return handle; })
                .when(asyncContext).run(any(Runnable.class));
        doAnswer(call -> { global.add(call.getArgument(0)); return handle; })
                .when(globalContext).run(any(Runnable.class));
        var lifecycle = CommandTestSupport.lifecycle(framework);
        engine = new CommandEngine(new PaperNativeArgumentTypes(), Logger.getAnonymousLogger());
        bind(fixture);
        dispatcher = lifecycle.fire().getDispatcher();
    }

    private void bind(Fixture target) {
        assertThat(engine.register(target, "fixture", target, "", "", false, List.of("profiles"))).isTrue();
    }

    @AfterEach void close() {
        plugin.close();
        bukkit.close();
    }

    private void dispatch(String input) throws Exception {
        assertThat(dispatcher.execute("profiles " + input, CommandTestSupport.source(sender))).isOne();
    }

    private void worker() throws Exception {
        Runnable next = workers.remove();
        var task = new FutureTask<Void>(() -> {
            try (var server = mockStatic(Bukkit.class)) {
                server.when(() -> Bukkit.getOfflinePlayer(anyString())).thenAnswer(call -> {
                    String name = call.getArgument(0);
                    requests.add(name);
                    if ("Broken".equals(name)) throw new IllegalArgumentException("lookup failed");
                    return "Cached".equals(name) ? cached : remote;
                });
                next.run();
            }
            return null;
        });
        Thread.ofPlatform().start(task);
        task.get();
    }

    private void finish() throws Exception {
        while (!workers.isEmpty() || !global.isEmpty()) {
            if (!workers.isEmpty()) worker();
            if (!global.isEmpty()) global.remove().run();
        }
    }

    @Test void syncUsesOnlyExactOnlineOrCachedPlayersAndKeepsEmptyArrays() throws Exception {
        dispatch("show Alex");
        dispatch("show Cached");
        dispatch("list Alex Cached");
        fixture.getCooldownValidator().clearCooldowns(id);
        dispatch("list");
        assertThat(fixture.seen).containsExactly(sender, cached, sender, cached);
        assertThat(fixture.calls).isEqualTo(4);
        assertThat(fixture.bodyThread).isSameAs(dispatchThread);
        bukkit.verify(() -> Bukkit.getOfflinePlayer(anyString()), never());
    }

    @Test void missRejectsWholeArrayWithoutCooldownAndNamesThePlayerInBothLocales() throws Exception {
        dispatch("list Cached Missing Alex");
        assertThat(fixture.calls).isZero();
        bukkit.verify(() -> Bukkit.getOfflinePlayer(anyString()), never());
        Text text = Text.of(MessageKey.of("ultitools", "command.error.player_not_found"), Arg.string("name", "Missing"));
        var messages = CommandRuntime.messages();
        verify(messages).send(sender, text);
        assertThat(CommandMessageTestSupport.plain(messages.render(text, Locale.ENGLISH))).isEqualTo("Player not found: Missing");
        assertThat(CommandMessageTestSupport.plain(messages.render(text, Locale.CHINESE))).isEqualTo("没找到这个玩家：Missing");
        dispatch("list Alex");
        assertThat(fixture.seen).containsExactly(sender);
    }

    @Test void synchronousDispatchDoesNotRequireAListedSender() throws Exception {
        when(sender.isOnline()).thenReturn(false);
        dispatch("show Cached");
        assertThat(fixture.seen).containsExactly(cached);
    }

    @Test void oneLookupPerSenderEvenWithoutUsageLimit() throws Exception {
        for (int i = 0; i < 60; i++) dispatch("reward Remote");
        dispatch("find Other");
        assertUnlocked();
        assertThat(workers).hasSize(1);
        finish();
        dispatch("reward Cooling");
        assertThat(workers).isEmpty();
        assertThat(requests).containsExactly("Remote");
        assertThat(fixture.calls).isOne();
    }

    /** After the lookup no dispatcher is left, so the executor itself must deliver what an override refuses. */
    @ParameterizedTest @ValueSource(booleans = {true, false})
    void aRefusalAfterTheLookupReachesTheSenderAndLeavesNoCooldown(boolean fromTheOverride) throws Exception {
        Text no = Text.plain("This player hides their profile");
        if (fromTheOverride) fixture.overrideRefusal = Refusal.of(no);
        else fixture.validatorRefusal = Refusal.of(no);
        dispatch("find Remote");
        finish();
        verify(CommandRuntime.messages()).send(sender, no);
        assertThat(fixture.calls).isZero();
        assertUnlocked();

        fixture.overrideRefusal = null;
        fixture.validatorRefusal = null;
        dispatch("find Remote");
        finish();
        assertThat(fixture.calls).isOne();
    }

    @Test void aSubmittedBodyRefusesTheNextCallBeforeItsLookup() throws Exception {
        dispatch("reward First");
        worker();
        global.remove().run(); // First body submitted but has not ended yet.
        dispatch("reward Second");
        verifyCooldownMessage();
        assertThat(workers).hasSize(1);
        finish();
        assertThat(requests).containsExactly("First");
        assertThat(fixture.calls).isOne();
    }

    @Test void cooldownStartingDuringLookupRefusesBeforeBodySubmission() throws Exception {
        dispatch("reward First");
        worker();
        var other = CommandContext.builder().sender(sender).executor(fixture).executorClass(Fixture.class)
                .matchedMethod(Fixture.class.getMethod("reward", OfflinePlayer.class)).build();
        fixture.getCooldownValidator().applyCooldown(other); // As an earlier, longer body does when it ends.
        finish();
        verifyCooldownMessage();
        assertThat(fixture.calls).isZero();
        assertThat(fixture.getCooldownValidator().validate(other).isValid()).as("the other cooldown stays").isFalse();
    }

    private void verifyCooldownMessage() {
        var message = ArgumentCaptor.forClass(Text.class);
        verify(CommandRuntime.messages()).send(any(CommandSender.class), message.capture());
        assertThat(((Text.Translated) message.getValue()).key()).isEqualTo(CommandKeys.COOLDOWN);
    }

    @Test void globalLimitIncludesConsoleAndPanelAndRecoversAfterCompletion() throws Exception {
        var console = mock(org.bukkit.command.ConsoleCommandSender.class);
        var server = mock(org.bukkit.Server.class);
        bukkit.when(Bukkit::getServer).thenReturn(server);
        when(server.getCommandMap()).thenReturn(mock(org.bukkit.command.CommandMap.class));
        for (int i = 0; i < 2; i++) dispatcher.execute("profiles reward Remote", CommandTestSupport.source(console));
        verify(CommandRuntime.messages()).send(console, Text.of(CommandKeys.SENDER_LOCKED));
        try (var panel = mockStatic(CommandExecutionManager.class)) {
            panel.when(CommandExecutionManager::isPanelDispatch).thenReturn(true);
            for (int i = 0; i < 2; i++) {
                var feedback = mock(CommandSender.class);
                dispatcher.execute("profiles reward Remote", CommandTestSupport.source(feedback));
                if (i == 1) verify(CommandRuntime.messages()).send(feedback, Text.of(CommandKeys.SENDER_LOCKED));
            }
        }
        for (int i = 0; i < 2; i++) {
            var other = mock(Player.class);
            when(other.getUniqueId()).thenReturn(UUID.randomUUID());
            when(other.isOnline()).thenReturn(true);
            dispatcher.execute("profiles reward Remote", CommandTestSupport.source(other));
        }
        dispatch("find Refused");
        verify(CommandRuntime.messages()).send(sender, Text.of(MessageKey.of("ultitools", "command.error.player_lookup_busy")));
        assertUnlocked();
        assertThat(workers).hasSize(4);
        finish();
        dispatch("find Retry");
        finish();
        assertThat(requests).containsExactly("Remote", "Remote", "Remote", "Remote", "Retry");
        assertThat(fixture.calls).isEqualTo(5);
    }

    @Test void completionNeverResolvesProfiles() {
        var source = CommandTestSupport.source(sender);
        assertThat(CommandTestSupport.clientSuggestions(dispatcher, "profiles show Al", source)).contains("Alex");
        assertThat(CommandTestSupport.clientSuggestions(dispatcher, "profiles list Missing Al", source)).contains("Alex");
        bukkit.verify(() -> Bukkit.getOfflinePlayer(anyString()), never());
        bukkit.verify(() -> Bukkit.getOfflinePlayerIfCached(anyString()), never());
        assertThat(workers).isEmpty();
    }

    @Test void runAsyncChecksLockThenCooldownBeforeLookingUpAndValidatesTypedValues() throws Exception {
        var validated = new ArrayList<Object>();
        fixture.addValidator(context -> {
            assertThat(Thread.currentThread()).isSameAs(dispatchThread);
            validated.add(context.getParam("name"));
            return ValidationResult.success();
        });
        dispatch("find Remote");
        dispatch("find Locked");
        verify(CommandRuntime.messages()).send(sender, Text.of(CommandKeys.SENDER_LOCKED));
        bukkit.verify(() -> Bukkit.getOfflinePlayer(anyString()), never());
        assertThat(workers).hasSize(1);
        finish();
        assertThat(requests).containsExactly("Remote");
        assertThat(fixture.seen).containsExactly(remote);
        assertThat(fixture.bodyThread).isNotSameAs(dispatchThread);
        assertThat(validated).containsExactly(remote);
        dispatch("find Cooling");
        assertThat(workers).isEmpty();
        bukkit.verify(() -> Bukkit.getOfflinePlayer(anyString()), never());
        var method = Fixture.class.getMethod("find", OfflinePlayer.class);
        assertThat(fixture.getLockValidator().isLocked(id, method.toString())).isFalse();
        assertThat(fixture.getCooldownValidator().getRemainingCooldown(id, fixture, method.toString())).isPositive();
    }

    @Test void asyncCommandResolvesArrayInOrderAndOnlyAfterPermission() throws Exception {
        assertThatThrownBy(() -> dispatch("batch 4 Remote Cached")).isInstanceOf(CommandSyntaxException.class);
        assertThat(workers).isEmpty();
        when(sender.hasPermission("profiles.batch")).thenReturn(true);
        dispatch("batch 4 Remote Cached");
        assertThat(fixture.calls).isZero();
        finish();
        assertThat(requests).containsExactly("Remote", "Cached");
        assertThat(fixture.seen).containsExactly(remote, cached);
        assertThat(fixture.number).isEqualTo(4);
        assertThat(fixture.bodyThread).isNotSameAs(dispatchThread);
        bukkit.verify(() -> Bukkit.getOfflinePlayer(anyString()), never());
    }

    @Test void aPermissionValidatorCanRejectAfterBrigadierMatchesWithoutLookingUp() throws Exception {
        fixture.addValidator(new PermissionValidator("profiles.use", false));
        dispatch("find Remote");
        dispatch("show Cached");
        assertThat(workers).isEmpty();
        assertThat(fixture.calls).isZero();
        bukkit.verify(() -> Bukkit.getOfflinePlayer(anyString()), never());
        bukkit.verify(() -> Bukkit.getOfflinePlayerIfCached(anyString()), never());
        assertUnlocked();
    }

    @Test void failedLookupRefusesWithoutCooldownAndReleasesTheLock() throws Exception {
        dispatch("find Broken");
        finish();
        assertThat(requests).containsExactly("Broken");
        verify(CommandRuntime.messages()).send(sender, Text.of(MessageKey.of("ultitools", "command.error.player_lookup_failed")));
        assertThat(fixture.calls).isZero();
        assertUnlocked();
        dispatch("find Retry");
        finish();
        assertThat(fixture.seen).containsExactly(remote);
    }

    @Test void leavingBeforeResolutionFinishesDiscardsTheResult() throws Exception {
        dispatch("find Remote");
        when(sender.isOnline()).thenReturn(false);
        finish();
        assertThat(fixture.calls).isZero();
        assertUnlocked();
    }

    @Test void aLateReplyCannotUnlockANewSessionWithTheSameUuid() throws Exception {
        dispatch("find Old");
        worker();
        CommandRuntime.playerQuit(sender);
        assertUnlocked();

        Player replacement = mock(Player.class);
        when(replacement.getUniqueId()).thenReturn(id);
        when(replacement.isOnline()).thenReturn(true);
        when(replacement.getName()).thenReturn("Alex");
        var source = CommandTestSupport.source(replacement);
        dispatcher.execute("profiles find New", source);
        global.remove().run();
        dispatcher.execute("profiles find Locked", source);
        assertThat(workers).hasSize(1);
        finish();
        assertThat(requests).containsExactly("Old", "New");
        assertThat(fixture.calls).isOne();
    }

    @Test void quitDuringBukkitCallRetainsCapacityUntilReturn() throws Exception {
        dispatch("reward Old");
        bukkit.when(() -> Bukkit.getOfflinePlayer("Old")).thenAnswer(call -> {
            CommandRuntime.playerQuit(sender);
            dispatch("reward WhileResolving");
            return remote;
        });
        workers.remove().run();
        verify(CommandRuntime.messages()).send(sender, Text.of(CommandKeys.SENDER_LOCKED));
        assertThat(workers).isEmpty();
        assertThat(global).isEmpty();
        dispatch("reward Retry");
        finish();
        assertThat(requests).containsExactly("Retry");
        assertThat(fixture.calls).isOne();
    }

    @Test void unloadDoesNotWaitForOrSubmitAQueuedLookup() throws Exception {
        dispatch("find Remote");
        CommandRuntime.awaitAsyncCommands(List.of(fixture));
        assertUnlocked();
        finish();
        assertThat(requests).isEmpty();
        assertThat(fixture.calls).isZero();
    }

    @Test void cancellationBeforeTheWorkerStartsReleasesTheLock() throws Exception {
        dispatch("find Remote");
        lookupTask.cancel(false);
        assertUnlocked();
        finish();
        assertThat(requests).isEmpty();
        assertThat(fixture.calls).isZero();
    }

    @Test void rejectionByACustomValidatorSeesTheResolvedPlayerAndReleasesTheLock() throws Exception {
        fixture.addValidator(context -> {
            assertThat(context.getParam("name")).isSameAs(remote);
            return ValidationResult.failure("rejected");
        });
        dispatch("find Remote");
        finish();
        assertThat(requests).containsExactly("Remote");
        assertThat(fixture.calls).isZero();
        assertUnlocked();
    }

    @ParameterizedTest
    @ValueSource(strings = {"Remote", "Broken"})
    void turningTheFeatureOffDuringTheLookupAnswersOnlyThatItIsOff(String name) throws Exception {
        var validated = new ArrayList<Object>();
        fixture.addValidator(context -> {
            validated.add(context.getParam("name"));
            return ValidationResult.failure("rejected");
        });
        dispatch("find " + name);
        CommandRuntime.bindSwitch(fixture, () -> false);
        finish();
        verify(CommandRuntime.messages()).send(sender, Text.of(MessageKey.of("ultitools", "command.error.feature_off")));
        verify(CommandRuntime.messages(), never())
                .send(sender, Text.of(MessageKey.of("ultitools", "command.error.player_lookup_failed")));
        verify(sender, never()).sendMessage("rejected");
        assertThat(validated).isEmpty();
        assertThat(fixture.calls).isZero();
        assertUnlocked();
    }

    @Test void disableDuringResolutionDiscardsTheResult() throws Exception {
        dispatch("find Remote");
        when(framework.isEnabled()).thenReturn(false);
        finish();
        assertThat(fixture.calls).isZero();
        assertUnlocked();
    }

    @Test void disablingTheConnectedPluginRejectsItsResultWhileTheFrameworkIsEnabled() throws Exception {
        engine.unregister(fixture);
        var adapter = mock(ExternalPluginAdapter.class);
        var owner = mock(JavaPlugin.class);
        when(adapter.isConnected()).thenReturn(true);
        when(adapter.getJavaPlugin()).thenReturn(owner);
        when(owner.isEnabled()).thenReturn(true);
        assertThat(engine.register(adapter, "external", fixture, "", "", false, List.of("profiles"))).isTrue();
        dispatch("find Old");
        worker();
        when(owner.isEnabled()).thenReturn(false);
        finish();
        assertThat(fixture.calls).isZero();
        assertUnlocked();
        when(owner.isEnabled()).thenReturn(true);
        dispatch("find Next");
        finish();
        assertThat(fixture.calls).isOne();
    }

    @Test void disableAfterTheWorkerReturnsCanClearTheFrameworkInstance() throws Exception {
        dispatch("find Remote");
        worker();
        plugin.when(UltiTools::getInstance).thenReturn(null);
        finish();
        assertThat(fixture.calls).isZero();
        assertUnlocked();
    }

    @Test void reregisteringTheSameObjectStillInvalidatesTheOldLookup() throws Exception {
        dispatch("find Remote");
        worker();
        engine.unregister(fixture);
        bind(fixture);
        finish();
        assertThat(fixture.calls).isZero();
        assertUnlocked();
    }

    @Test void sameShapeReplacementCannotInheritAnInFlightLookup() throws Exception {
        dispatch("find Remote");
        engine.unregister(fixture);
        var replacement = new Fixture();
        bind(replacement);
        finish();
        assertThat(fixture.calls).isZero();
        assertThat(replacement.calls).isZero();
        assertUnlocked();
        dispatch("find Next");
        finish();
        assertThat(replacement.seen).containsExactly(remote);
    }

    private void assertUnlocked() throws Exception {
        var method = Fixture.class.getMethod("find", OfflinePlayer.class);
        assertThat(fixture.getLockValidator().isLocked(id, method.toString())).isFalse();
        assertThat(fixture.getCooldownValidator().getRemainingCooldown(id, fixture, method.toString())).isZero();
    }

    static class Fixture extends BaseCommandExecutor {
        final List<OfflinePlayer> seen = new ArrayList<>();
        Thread bodyThread;
        int calls;
        int number;
        Refusal overrideRefusal;
        Refusal validatorRefusal;

        Fixture() {
            addValidator(context -> {
                if (validatorRefusal != null) throw validatorRefusal;
                return ValidationResult.success();
            });
        }

        @Override protected void executeCommand(CommandContext context, Method method, Object[] params,
                ValidatorChain.ChainValidationResult validationResult) {
            if (overrideRefusal != null) throw overrideRefusal;
            super.executeCommand(context, method, params, validationResult);
        }

        @CmdMapping(format = "show <name>")
        public void show(@CmdParam("name") OfflinePlayer name) { record(name); }

        @CmdMapping(format = "list <names...>") @CmdCD(60) @UsageLimit(UsageLimit.LimitType.SENDER)
        public void list(@CmdParam("names") OfflinePlayer[] names) { record(names); }

        @CmdMapping(format = "reward <name>") @RunAsync @CmdCD(60)
        public void reward(@CmdParam("name") OfflinePlayer name) { record(name); }

        @CmdMapping(format = "find <name>") @RunAsync @CmdCD(60) @UsageLimit(UsageLimit.LimitType.SENDER)
        public void find(@CmdParam("name") OfflinePlayer name) { record(name); }

        @CmdMapping(format = "batch <number> <names...>", permission = "profiles.batch")
        @AsyncCommand(timeout = 0, showProcessing = false)
        public void batch(@CmdParam("number") int amount, @CmdParam("names") OfflinePlayer[] names) {
            number = amount;
            record(names);
        }

        private void record(OfflinePlayer... players) {
            calls++;
            bodyThread = Thread.currentThread();
            seen.addAll(List.of(players));
        }
        @Override protected void handleHelp(CommandSender sender) { /* No help in this fixture. */ }
    }
}
