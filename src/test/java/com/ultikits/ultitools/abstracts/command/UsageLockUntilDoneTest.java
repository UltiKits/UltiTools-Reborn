package com.ultikits.ultitools.abstracts.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.command.validation.CommandValidator;
import com.ultikits.ultitools.abstracts.command.validation.ValidatorChain;
import com.ultikits.ultitools.abstracts.command.validation.validators.UsageLockValidator;
import com.ultikits.ultitools.annotations.command.AsyncCommand;
import com.ultikits.ultitools.annotations.command.CmdMapping;
import com.ultikits.ultitools.annotations.command.RunAsync;
import com.ultikits.ultitools.annotations.command.UsageLimit;
import com.ultikits.ultitools.command.engine.CommandTestSupport;
import com.ultikits.ultitools.context.SimpleContainer;
import com.ultikits.ultitools.manager.PlayerCacheManager;
import com.ultikits.ultitools.manager.PluginManager;
import com.ultikits.ultitools.scheduling.TaskHandle;
import com.ultikits.ultitools.text.Text;
import java.io.IOException;
import java.lang.reflect.Method;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;

/** A usage lock lasts until the call that took it is done, and never longer. */
@ExtendWith(CommandTestExtension.class)
class UsageLockUntilDoneTest {
    private final UUID id = UUID.randomUUID();
    private final PlayerCacheManager caches = new PlayerCacheManager();
    private final List<Submission> async = new ArrayList<>();
    private final List<Submission> global = new ArrayList<>();
    private MockedStatic<UltiTools> plugin;

    /** One accepted body: the test decides whether and when it runs. */
    private record Submission(Runnable body, CompletableFuture<Void> completion) {
        void run() {
            try {
                body.run();
                completion.complete(null);
            } catch (Throwable failure) {
                completion.completeExceptionally(failure);
            }
        }

        void cancel() {
            cancel(new CancellationException("cancelled before it started"));
        }

        void cancel(CancellationException reason) {
            completion.completeExceptionally(reason);
        }
    }

    @BeforeEach
    void setUp() {
        var framework = mock(UltiTools.class);
        var manager = mock(PluginManager.class);
        lenient().when(framework.getPluginManager()).thenReturn(manager);
        lenient().when(manager.getPlayerCacheManager()).thenReturn(caches);
        plugin = mockStatic(UltiTools.class);
        plugin.when(UltiTools::getInstance).thenReturn(framework);
        lenient().when(CommandRuntime.scheduler().async().run(any(Runnable.class)))
                .thenAnswer(call -> accept(async, call.getArgument(0)));
        lenient().when(CommandRuntime.scheduler().global().run(any(Runnable.class)))
                .thenAnswer(call -> accept(global, call.getArgument(0)));
    }

    private static TaskHandle accept(List<Submission> queue, Runnable body) {
        var submission = new Submission(body, new CompletableFuture<>());
        queue.add(submission);
        TaskHandle handle = mock(TaskHandle.class);
        lenient().when(handle.completion()).thenReturn(submission.completion());
        return handle;
    }

    @AfterEach
    void tearDown() {
        plugin.close();
    }

    @ParameterizedTest
    @CsvSource({"sender, false", "all, false", "sender, true", "all, true"})
    void quittingKeepsTheLockUntilTheBodyIsDone(String mapping, boolean failing) {
        var executor = new Fixture();
        executor.failing = failing;
        dispatch(executor, id, mapping);

        caches.onPlayerQuit(id);
        dispatch(executor, id, mapping);
        assertThat(async).as("the first body is not done").hasSize(1);

        async.get(0).run();
        dispatch(executor, id, mapping);
        assertThat(async).as("the first body is done").hasSize(2);
    }

    @Test
    void serverWideLockStillRefusesOtherPlayersAfterItsHolderQuit() {
        var executor = new Fixture();
        dispatch(executor, id, "all");
        caches.onPlayerQuit(id);

        dispatch(executor, UUID.randomUUID(), "all");
        assertThat(async).hasSize(1);

        async.get(0).run();
        dispatch(executor, UUID.randomUUID(), "all");
        assertThat(async).as("the holder is still offline").hasSize(2);
    }

    @Test
    void aBodyThatRemovesItsOwnPlayerKeepsTheLock() {
        var executor = new Fixture();
        List<Boolean> lockedAfterQuit = new ArrayList<>();
        executor.duringBody = () -> {
            caches.onPlayerQuit(id);
            lockedAfterQuit.add(executor.getLockValidator().isLocked(id, executor.key("inline")));
        };

        dispatch(executor, id, "inline");

        assertThat(lockedAfterQuit).containsExactly(true);
        assertThat(executor.getLockValidator().isLocked(id, executor.key("inline"))).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"timed-sender", "timed-all"})
    void timeoutNoticeDoesNotReleaseTheLock(String mapping) {
        var executor = new Fixture();
        Player player = session(id);
        CommandTestSupport.dispatch(executor, player, null, "fixture", new String[]{mapping});
        var watcher = ArgumentCaptor.forClass(Runnable.class);
        verify(CommandRuntime.scheduler().entity(player)).runLater(any(Duration.class), watcher.capture());
        watcher.getValue().run();
        verify(CommandRuntime.messages()).send(player, Text.of(CommandKeys.TIMEOUT));

        dispatch(executor, id, mapping);
        assertThat(async).as("the body is still running").hasSize(1);

        async.get(0).run();
        dispatch(executor, id, mapping);
        assertThat(async).hasSize(2);
    }

    @ParameterizedTest
    @CsvSource({"sender, false", "all, false", "sender, true", "all, true"})
    void refusedSubmissionReleasesTheLock(String mapping, boolean quit) {
        var executor = new Fixture();
        when(CommandRuntime.scheduler().async().run(any(Runnable.class))).thenAnswer(call -> {
            if (quit) caches.onPlayerQuit(id);
            throw new RejectedExecutionException("retired");
        });

        assertThatThrownBy(() -> dispatch(executor, id, mapping)).isInstanceOf(RejectedExecutionException.class);

        assertThat(executor.getLockValidator().isLocked(id, executor.key(mapping))).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"sender", "all"})
    void bodyCancelledBeforeItStartsReleasesTheLock(String mapping) {
        var executor = new Fixture();
        dispatch(executor, id, mapping);
        caches.onPlayerQuit(id);

        async.get(0).cancel();

        dispatch(executor, id, mapping);
        assertThat(async).hasSize(2);
        assertThat(executor.runs).isZero();
    }

    @Test
    void synchronousBodyCancelledInTheQueueReleasesTheLock() {
        var executor = new Fixture();
        when(CommandRuntime.scheduler().global().isCurrentThread()).thenReturn(false);
        dispatch(executor, id, "inline");
        caches.onPlayerQuit(id);
        assertThat(executor.getLockValidator().isLocked(id, executor.key("inline"))).isTrue();

        global.get(0).cancel();

        assertThat(executor.getLockValidator().isLocked(id, executor.key("inline"))).isFalse();
    }

    @Test
    void unloadDoesNotWaitForACancelledBody() {
        var executor = new Fixture();
        dispatch(executor, id, "sender");
        async.get(0).cancel();

        assertNothingToWaitFor(executor);
    }

    @ParameterizedTest
    @CsvSource({"sender, false", "all, false", "sender, true", "all, true"})
    void unloadReleasesTheLockOfABodyThatIsStillRunning(String mapping, boolean serverStop) throws Exception {
        var executor = new Fixture();
        var module = new SimpleContainer();
        module.registerSingleton("executor", executor);
        dispatch(executor, id, mapping);
        caches.onPlayerQuit(id);

        try (var timing = expiredWaits()) {
            if (serverStop) CommandRuntime.beginShutdown();
            module.close();
        }

        assertThat(executor.getLockValidator().isLocked(id, executor.key(mapping))).isFalse();
        async.get(0).run();
        assertThat(executor.getLockValidator().isLocked(id, executor.key(mapping))).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"sender", "all"})
    void unloadReleasesOnlyItsOwnLocksOnASharedValidator(String mapping) throws Exception {
        var leaving = new Fixture();
        var staying = new OtherFixture(leaving.getValidatorChain());
        var module = new SimpleContainer();
        module.registerSingleton("executor", leaving);
        dispatch(leaving, id, mapping);
        dispatch(staying, id, "other");
        caches.onPlayerQuit(id);

        try (var timing = expiredWaits()) {
            module.close();
        }

        UsageLockValidator shared = leaving.getLockValidator();
        assertThat(shared.isLocked(id, leaving.key(mapping))).as("its body may never return").isFalse();
        assertThat(shared.isLocked(id, staying.getMappings().get("other").toString())).isTrue();
        async.get(1).run();
        assertThat(shared.isLocked(id, staying.getMappings().get("other").toString())).isFalse();
    }

    /** Executors may override executeCommand and pass on a context of their own. */
    enum Copy {
        DERIVED(context -> context.withParsedParams(Map.of("extra", 1))),
        BUILT_ANEW(context -> CommandContext.builder().sender(context.getSender())
                .commandName(context.getCommandName()).executorClass(context.getExecutorClass())
                .matchedMethod(context.getMatchedMethod()).build()),
        ANOTHER_METHOD(context -> context.withMatchedMethod(
                Object.class.getMethods()[0], "elsewhere")),
        WITHOUT_METHOD(context -> CommandContext.builder().sender(context.getSender()).build()),
        ANOTHER_SENDER(context -> context.toBuilder().sender(session(UUID.randomUUID())).build()),
        CONSOLE(context -> context.toBuilder().sender(mock(CommandSender.class)).build());

        final UnaryOperator<CommandContext> copy;

        Copy(UnaryOperator<CommandContext> copy) {
            this.copy = copy;
        }
    }

    @ParameterizedTest
    @CsvSource({
        "DERIVED, sender", "DERIVED, all", "BUILT_ANEW, sender", "BUILT_ANEW, all",
        "ANOTHER_METHOD, sender", "ANOTHER_METHOD, all", "WITHOUT_METHOD, sender", "WITHOUT_METHOD, all",
        "ANOTHER_SENDER, sender", "ANOTHER_SENDER, all", "CONSOLE, sender", "CONSOLE, all"})
    void copiedContextStillHoldsAndReleasesTheLockOfItsCall(Copy copy, String mapping) {
        var executor = new Fixture();
        executor.copy = copy.copy;
        dispatch(executor, id, mapping);
        caches.onPlayerQuit(id);
        dispatch(executor, id, mapping);
        assertThat(async).as("held while the body runs").hasSize(1);

        async.get(0).run();

        assertThat(executor.getLockValidator().isLocked(id, executor.key(mapping))).isFalse();
        dispatch(executor, id, mapping);
        async.get(1).cancel();
        assertThat(executor.getLockValidator().isLocked(id, executor.key(mapping))).isFalse();
    }

    @Test
    void copiedContextDoesNotReleaseALaterCallsLock() {
        var executor = new Fixture();
        executor.copy = Copy.BUILT_ANEW.copy;
        dispatch(executor, id, "sender");
        executor.getLockValidator().clearPlayerLocks(id);
        dispatch(executor, id, "sender");
        assertThat(async).hasSize(2);

        async.get(0).run();

        assertThat(executor.getLockValidator().isLocked(id, executor.key("sender"))).isTrue();
    }

    /** Nothing tells the framework when such a call ends, so quitting remains what releases its lock. */
    @ParameterizedTest
    @ValueSource(strings = {"sender", "all"})
    void quittingReleasesTheLockOfACallThatNeverReachedTheFramework(String mapping) {
        var executor = new Fixture();
        executor.handlesItself = true;
        dispatch(executor, id, mapping);
        assertThat(executor.getLockValidator().isLocked(id, executor.key(mapping))).isTrue();

        caches.onPlayerQuit(id);

        assertThat(executor.getLockValidator().isLocked(id, executor.key(mapping))).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"sender", "all"})
    void checkedExceptionFromACompletionHookDoesNotSkipLaterHooks(String mapping) {
        var executor = new Fixture();
        var failure = new IOException("completion hook failed");
        var later = new Hooks(400, null);
        executor.addValidator(new Hooks(0, failure));
        executor.addValidator(later);
        dispatch(executor, id, mapping);

        async.get(0).run();

        assertThat(async.get(0).completion().exceptionNow()).isSameAs(failure);
        assertThat(later.completions).isOne();
        assertThat(executor.getLockValidator().isLocked(id, executor.key(mapping))).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"sender", "all"})
    void checkedExceptionFromARefusalHookOfACancelledBodyDoesNotSkipLaterHooks(String mapping) {
        var executor = new Fixture();
        var failure = new IOException("refusal hook failed");
        var later = new Hooks(400, null);
        executor.addValidator(new Hooks(0, failure));
        executor.addValidator(later);
        dispatch(executor, id, mapping);
        var reason = new CancellationException("cancelled before it started");

        async.get(0).cancel(reason);

        assertThat(reason.getSuppressed()).containsExactly(failure);
        assertThat(later.refusals).isOne();
        assertThat(executor.getLockValidator().isLocked(id, executor.key(mapping))).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"sender", "all"})
    void checkedExceptionFromARefusalHookIsRethrownAfterLaterHooks(String mapping) {
        var executor = new Fixture();
        var failure = new IOException("refusal hook failed");
        var later = new Hooks(400, null);
        var refusing = new Hooks(500, null);
        refusing.result = () -> CommandValidator.ValidationResult.failure("refused");
        executor.addValidator(new Hooks(0, failure));
        executor.addValidator(later);
        executor.addValidator(refusing);

        assertThatThrownBy(() -> dispatch(executor, id, mapping)).isSameAs(failure);

        assertThat(later.refusals).isOne();
        assertThat(executor.getLockValidator().isLocked(id, executor.key(mapping))).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"sender", "all"})
    void checkedExceptionFromALaterValidatorReleasesTheLock(String mapping) {
        var executor = new Fixture();
        var failure = new IOException("validation failed");
        var throwing = new Hooks(400, null);
        throwing.result = () -> { throw Hooks.<RuntimeException>unchecked(failure); };
        executor.addValidator(throwing);

        assertThatThrownBy(() -> dispatch(executor, id, mapping)).isSameAs(failure);

        assertThat(executor.getLockValidator().isLocked(id, executor.key(mapping))).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"sender", "all"})
    void checkedExceptionWhileValidatingAllReleasesTheLock(String mapping) {
        var executor = new Fixture();
        var failure = new IOException("validation failed");
        var throwing = new Hooks(400, null);
        throwing.result = () -> { throw Hooks.<RuntimeException>unchecked(failure); };
        executor.addValidator(throwing);
        var context = CommandContext.builder().sender(session(id)).executorClass(Fixture.class)
                .matchedMethod(executor.getMappings().get(mapping)).build();

        assertThatThrownBy(() -> executor.getValidatorChain().validateAll(context)).isSameAs(failure);

        assertThat(executor.getLockValidator().isLocked(id, executor.key(mapping))).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"sender", "all"})
    void checkedExceptionFromParameterBindingReleasesTheLock(String mapping) {
        var executor = new Fixture();
        executor.bindingFailure = new IOException("binding failed");

        assertThatThrownBy(() -> dispatch(executor, id, mapping)).isSameAs(executor.bindingFailure);

        assertThat(executor.getLockValidator().isLocked(id, executor.key(mapping))).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"sender", "all"})
    void checkedExceptionFromTheSubmissionReleasesTheLockAndTheUnloadWait(String mapping) {
        var executor = new Fixture();
        var failure = new IOException("submission failed");
        when(CommandRuntime.scheduler().async().run(any(Runnable.class))).thenAnswer(call -> {
            throw Hooks.<RuntimeException>unchecked(failure);
        });

        assertThatThrownBy(() -> dispatch(executor, id, mapping)).isSameAs(failure);

        assertThat(executor.getLockValidator().isLocked(id, executor.key(mapping))).isFalse();
        assertNothingToWaitFor(executor);
    }

    private static void assertNothingToWaitFor(BaseCommandExecutor executor) {
        try (var timing = CommandRuntime.overrideWaitBudgets(() -> new CommandWaitBudget(Duration.ofSeconds(10), System::nanoTime,
                (monitor, nanos) -> { throw new AssertionError("nothing left to wait for"); }))) {
            executor.awaitAsyncCommands();
        } catch (Exception impossible) {
            throw new AssertionError(impossible);
        }
    }

    private static AutoCloseable expiredWaits() {
        long[] now = {0};
        return CommandRuntime.overrideWaitBudgets(() -> new CommandWaitBudget(Duration.ofSeconds(10), () -> now[0],
                (monitor, nanos) -> now[0] += nanos));
    }

    private static void dispatch(BaseCommandExecutor executor, UUID player, String mapping) {
        CommandTestSupport.dispatch(executor, session(player), null, "fixture", new String[]{mapping});
    }

    /** Paper creates a new Player object for every session of one account. */
    private static Player session(UUID id) {
        Player player = mock(Player.class);
        lenient().when(player.getUniqueId()).thenReturn(id);
        lenient().when(player.isOnline()).thenReturn(true);
        return player;
    }

    /** A validator whose hooks count their calls and may throw an exception they do not declare. */
    static final class Hooks implements CommandValidator {
        private final int order;
        private final Exception failure;
        Supplier<ValidationResult> result = ValidationResult::success;
        int completions;
        int refusals;

        Hooks(int order, Exception failure) {
            this.order = order;
            this.failure = failure;
        }

        @SuppressWarnings("unchecked")
        static <T extends Throwable> T unchecked(Throwable failure) throws T {
            throw (T) failure;
        }

        @Override public int getOrder() { return order; }

        @Override public ValidationResult validate(CommandContext context) { return result.get(); }

        @Override public void onComplete(CommandContext context, boolean commandSucceeded) {
            completions++;
            if (failure != null) throw Hooks.<RuntimeException>unchecked(failure);
        }

        @Override public void onRefused(CommandContext context) {
            refusals++;
            if (failure != null) throw Hooks.<RuntimeException>unchecked(failure);
        }
    }

    static class Fixture extends BaseCommandExecutor {
        Exception bindingFailure;
        UnaryOperator<CommandContext> copy = UnaryOperator.identity();
        Runnable duringBody = () -> { /* Nothing by default. */ };
        boolean failing;
        boolean handlesItself;
        int runs;

        @RunAsync
        @UsageLimit(UsageLimit.LimitType.SENDER)
        @CmdMapping(format = "sender")
        public void sender() { body(); }

        @RunAsync
        @UsageLimit(UsageLimit.LimitType.ALL)
        @CmdMapping(format = "all")
        public void all() { body(); }

        @AsyncCommand(timeout = 5, showProcessing = false)
        @UsageLimit(UsageLimit.LimitType.SENDER)
        @CmdMapping(format = "timed-sender")
        public void timedSender() { body(); }

        @AsyncCommand(timeout = 5, showProcessing = false)
        @UsageLimit(UsageLimit.LimitType.ALL)
        @CmdMapping(format = "timed-all")
        public void timedAll() { body(); }

        @UsageLimit(UsageLimit.LimitType.SENDER)
        @CmdMapping(format = "inline")
        public void inline() { body(); }

        private void body() {
            runs++;
            duringBody.run();
            if (failing) throw new IllegalStateException("body failed");
        }

        @Override
        protected Object[] buildMethodParams(CommandContext context, Method method) {
            if (bindingFailure != null) throw Hooks.<RuntimeException>unchecked(bindingFailure);
            return super.buildMethodParams(context, method);
        }

        String key(String mapping) {
            return getMappings().get(mapping).toString();
        }

        @Override
        protected void executeCommand(CommandContext context, Method method, Object[] params,
                                      ValidatorChain.ChainValidationResult validationResult) {
            if (!handlesItself) super.executeCommand(copy.apply(context), method, params, validationResult);
        }

        @Override
        protected void handleHelp(CommandSender sender) { /* Not exercised. */ }
    }

    static class OtherFixture extends BaseCommandExecutor {
        OtherFixture(ValidatorChain shared) { super(shared); }

        @RunAsync
        @UsageLimit(UsageLimit.LimitType.SENDER)
        @CmdMapping(format = "other")
        public void other() { /* Held by the test. */ }

        @Override
        protected void handleHelp(CommandSender sender) { /* Not exercised. */ }
    }
}
