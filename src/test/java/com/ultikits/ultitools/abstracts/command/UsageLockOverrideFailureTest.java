package com.ultikits.ultitools.abstracts.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.ultikits.ultitools.abstracts.command.validation.CommandValidator;
import com.ultikits.ultitools.abstracts.command.validation.ValidatorChain;
import com.ultikits.ultitools.annotations.command.AsyncCommand;
import com.ultikits.ultitools.annotations.command.CmdCD;
import com.ultikits.ultitools.annotations.command.CmdMapping;
import com.ultikits.ultitools.annotations.command.UsageLimit;
import com.ultikits.ultitools.command.engine.CommandTestSupport;
import com.ultikits.ultitools.scheduling.TaskHandle;
import java.io.IOException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.UnaryOperator;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * An {@code executeCommand} override that throws (#2042): before it calls {@code super}, the call never
 * ran and its validators are told so; afterwards the framework is in charge of the call, and its
 * validators hear of it exactly once, when it is done.
 */
@ExtendWith(CommandTestExtension.class)
class UsageLockOverrideFailureTest {
    private final UUID id = UUID.randomUUID();
    private final Player player = player(id);
    private final List<Runnable> queued = new ArrayList<>();
    private final RuntimeException failure = new IllegalStateException("override failed");
    private final Recorder recorder = new Recorder(400);
    private final Fixture executor = new Fixture();

    @BeforeEach
    void setUp() {
        executor.addValidator(recorder);
        lenient().when(CommandRuntime.scheduler().async().run(any(Runnable.class)))
                .thenAnswer(call -> accept(call.getArgument(0)));
        lenient().when(CommandRuntime.scheduler().global().run(any(Runnable.class)))
                .thenAnswer(call -> accept(call.getArgument(0)));
    }

    private TaskHandle accept(Runnable body) {
        var completion = new CompletableFuture<Void>();
        queued.add(() -> {
            body.run();
            completion.complete(null);
        });
        TaskHandle handle = mock(TaskHandle.class);
        lenient().when(handle.completion()).thenReturn(completion);
        return handle;
    }

    @ParameterizedTest
    @CsvSource({"sync-sender, true", "sync-all, true", "async-sender, true", "async-all, true",
        "sync-sender, false", "sync-all, false"})
    void throwingBeforeSuperRefusesTheCallOnce(String mapping, boolean serverThread) {
        lenient().when(CommandRuntime.scheduler().global().isCurrentThread()).thenReturn(serverThread);
        executor.beforeSuper = () -> { throw failure; };

        assertThatThrownBy(() -> dispatch(player, mapping)).isSameAs(failure);

        assertThat(recorder.events).containsExactly("refused");
        assertThat(locked(mapping)).isFalse();
        assertThat(executor.runs).isZero();
    }

    @Test
    void anotherPlayerCanUseAServerWideCommandAfterTheOverrideThrew() {
        executor.beforeSuper = () -> { throw failure; };
        assertThatThrownBy(() -> dispatch(player, "sync-all")).isSameAs(failure);
        executor.beforeSuper = () -> { /* Works again. */ };

        dispatch(player(UUID.randomUUID()), "sync-all");

        assertThat(executor.runs).isOne();
    }

    @Test
    void aCheckedExceptionTheOverrideDoesNotDeclareAlsoRefusesTheCall() {
        var checked = new IOException("override failed");
        executor.beforeSuper = () -> { throw UsageLockOverrideFailureTest.<RuntimeException>unchecked(checked); };

        assertThatThrownBy(() -> dispatch(player, "sync-sender")).isSameAs(checked);

        assertThat(recorder.events).containsExactly("refused");
        assertThat(locked("sync-sender")).isFalse();
    }

    @Test
    void aFailingRefusalHookIsSuppressedAndDoesNotSkipLaterHooks() {
        var hookFailure = new IllegalArgumentException("hook failed");
        var first = new Recorder(0);
        first.failure = hookFailure;
        executor.addValidator(first);
        executor.beforeSuper = () -> { throw failure; };

        assertThatThrownBy(() -> dispatch(player, "sync-sender")).isSameAs(failure);

        assertThat(failure.getSuppressed()).containsExactly(hookFailure);
        assertThat(recorder.events).containsExactly("refused");
        assertThat(locked("sync-sender")).isFalse();
    }

    @Test
    void throwingBeforeSuperRecordsNoCooldown() {
        executor.beforeSuper = () -> { throw failure; };
        assertThatThrownBy(() -> dispatch(player, "cooled")).isSameAs(failure);
        executor.beforeSuper = () -> { /* Works again. */ };

        dispatch(player, "cooled");
        dispatch(player, "cooled");

        assertThat(executor.runs).as("the first call left no lock and no cooldown, the second a cooldown").isOne();
    }

    @ParameterizedTest
    @CsvSource({"sync-sender, false", "sync-all, false", "sync-sender, true", "sync-all, true"})
    void throwingAfterASynchronousBodyDoesNotRefuseIt(String mapping, boolean ownContext) {
        if (ownContext) executor.copy = UsageLockOverrideFailureTest::builtAnew;
        executor.afterSuper = () -> { throw failure; };

        assertThatThrownBy(() -> dispatch(player, mapping)).isSameAs(failure);

        assertThat(recorder.events).containsExactly("completed");
        assertThat(executor.runs).isOne();
        assertThat(locked(mapping)).isFalse();
    }

    @ParameterizedTest
    @CsvSource({"async-sender, true, false", "async-all, true, false", "async-sender, true, true",
        "async-all, true, true", "sync-sender, false, false", "sync-all, false, true"})
    void throwingAfterAQueuedBodyKeepsTheLockUntilTheBodyIsDone(String mapping, boolean serverThread,
            boolean ownContext) {
        lenient().when(CommandRuntime.scheduler().global().isCurrentThread()).thenReturn(serverThread);
        if (ownContext) executor.copy = UsageLockOverrideFailureTest::builtAnew;
        executor.afterSuper = () -> { throw failure; };

        assertThatThrownBy(() -> dispatch(player, mapping)).isSameAs(failure);
        assertThat(recorder.events).isEmpty();
        assertThat(locked(mapping)).isTrue();

        queued.get(0).run();

        assertThat(recorder.events).containsExactly("completed");
        assertThat(locked(mapping)).isFalse();
    }

    /** An override may hand the call to another instance of its class, which then passes it to super. */
    @Test
    void anotherExecutorInstanceMayTakeTheCallOver() {
        var delegate = new Fixture();
        executor.delegate = delegate;
        executor.afterSuper = () -> { throw failure; };

        assertThatThrownBy(() -> dispatch(player, "async-sender")).isSameAs(failure);

        assertThat(recorder.events).isEmpty();
        assertThat(locked("async-sender")).isTrue();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aSubmissionTheSchedulerRefusedIsRefusedOnlyOnce(boolean replaced) {
        var refusedSubmission = new RejectedExecutionException("retired");
        when(CommandRuntime.scheduler().async().run(any(Runnable.class))).thenThrow(refusedSubmission);
        if (replaced) executor.replacement = failure;

        assertThatThrownBy(() -> dispatch(player, "async-sender")).isSameAs(replaced ? failure : refusedSubmission);

        assertThat(recorder.events).containsExactly("refused");
        assertThat(locked("async-sender")).isFalse();
    }

    @Test
    void superFailingBeforeItTakesTheCallOverRefusesTheCall() {
        executor.withoutMethod = true;

        assertThatThrownBy(() -> dispatch(player, "sync-sender")).isInstanceOf(NullPointerException.class);

        assertThat(recorder.events).containsExactly("refused");
        assertThat(locked("sync-sender")).isFalse();
    }

    @Test
    void aNestedCallThatFailsDoesNotReleaseTheOuterCallsLock() {
        List<Boolean> locked = new ArrayList<>();
        executor.beforeSuper = () -> {
            executor.beforeSuper = () -> { throw failure; };
            assertThatThrownBy(() -> dispatch(player, "sync-all")).isSameAs(failure);
            locked.add(locked("sync-all"));
            locked.add(locked("sync-sender"));
        };

        dispatch(player, "sync-sender");

        assertThat(locked).as("nested call, outer call").containsExactly(false, true);
        assertThat(recorder.events).containsExactly("refused", "completed");
        assertThat(locked("sync-sender")).isFalse();
    }

    @Test
    void anOverrideThatFailsAfterANestedCallRefusesOnlyItsOwnCall() {
        executor.beforeSuper = () -> {
            executor.beforeSuper = () -> { /* The nested call runs normally. */ };
            dispatch(player, "async-all");
            throw failure;
        };

        assertThatThrownBy(() -> dispatch(player, "sync-sender")).isSameAs(failure);

        assertThat(recorder.events).containsExactly("refused");
        assertThat(locked("sync-sender")).isFalse();
        assertThat(locked("async-all")).as("its body is still queued").isTrue();
    }

    /** Documented: a call passed to super after it was refused runs without the lock, and is completed too. */
    @Test
    void aCallPassedOnAfterTheOverrideThrewDoesNotReleaseALaterCallsLock() {
        executor.postponed = true;
        executor.afterSuper = () -> { throw failure; };
        assertThatThrownBy(() -> dispatch(player, "async-sender")).isSameAs(failure);
        assertThat(locked("async-sender")).isFalse();
        var late = executor.passOn;
        executor.postponed = false;
        executor.afterSuper = () -> { /* The later call is an ordinary one. */ };
        dispatch(player, "async-sender");

        late.run();
        queued.get(1).run();

        assertThat(recorder.events).containsExactly("refused", "completed");
        assertThat(executor.runs).isOne();
        assertThat(locked("async-sender")).as("the later call's body is still queued").isTrue();
    }

    private void dispatch(Player sender, String mapping) {
        CommandTestSupport.dispatch(executor, sender, null, "fixture", new String[]{mapping});
    }

    private boolean locked(String mapping) {
        return executor.getLockValidator().isLocked(id, executor.getMappings().get(mapping).toString());
    }

    private static CommandContext builtAnew(CommandContext context) {
        return CommandContext.builder().sender(context.getSender()).commandName(context.getCommandName())
                .matchedMethod(context.getMatchedMethod()).build();
    }

    private static Player player(UUID id) {
        Player player = mock(Player.class);
        lenient().when(player.getUniqueId()).thenReturn(id);
        lenient().when(player.isOnline()).thenReturn(true);
        return player;
    }

    @SuppressWarnings("unchecked")
    private static <T extends Throwable> T unchecked(Throwable failure) throws T {
        throw (T) failure;
    }

    /** Records which hook a validator that passed received. */
    private static final class Recorder implements CommandValidator {
        private final int order;
        private final List<String> events = new ArrayList<>();
        private RuntimeException failure;

        Recorder(int order) {
            this.order = order;
        }

        @Override public int getOrder() { return order; }

        @Override public ValidationResult validate(CommandContext context) { return ValidationResult.success(); }

        @Override public void onComplete(CommandContext context, boolean commandSucceeded) {
            events.add("completed");
        }

        @Override public void onRefused(CommandContext context) {
            events.add("refused");
            if (failure != null) throw failure;
        }
    }

    static class Fixture extends BaseCommandExecutor {
        Runnable beforeSuper = () -> { /* Nothing by default. */ };
        Runnable afterSuper = () -> { /* Nothing by default. */ };
        UnaryOperator<CommandContext> copy = UnaryOperator.identity();
        Fixture delegate;
        RuntimeException replacement;
        boolean withoutMethod;
        boolean postponed;
        Runnable passOn;
        int runs;

        @Override
        protected void executeCommand(CommandContext context, Method method, Object[] params,
                                      ValidatorChain.ChainValidationResult validationResult) {
            beforeSuper.run();
            passOn = () -> passOn(copy.apply(context), withoutMethod ? null : method, params, validationResult);
            if (!postponed) passOn.run();
            afterSuper.run();
        }

        private void passOn(CommandContext context, Method method, Object[] params,
                            ValidatorChain.ChainValidationResult validationResult) {
            try {
                if (delegate == null) super.executeCommand(context, method, params, validationResult);
                else delegate.executeCommand(context, method, params, validationResult);
            } catch (RejectedExecutionException refused) {
                throw replacement == null ? refused : replacement;
            }
        }

        @UsageLimit(UsageLimit.LimitType.SENDER)
        @CmdMapping(format = "sync-sender")
        public void syncSender() { runs++; }

        @UsageLimit(UsageLimit.LimitType.ALL)
        @CmdMapping(format = "sync-all")
        public void syncAll() { runs++; }

        @AsyncCommand(timeout = 0, showProcessing = false)
        @UsageLimit(UsageLimit.LimitType.SENDER)
        @CmdMapping(format = "async-sender")
        public void asyncSender() { runs++; }

        @AsyncCommand(timeout = 0, showProcessing = false)
        @UsageLimit(UsageLimit.LimitType.ALL)
        @CmdMapping(format = "async-all")
        public void asyncAll() { runs++; }

        @CmdCD(60)
        @UsageLimit(UsageLimit.LimitType.SENDER)
        @CmdMapping(format = "cooled")
        public void cooled() { runs++; }

        @Override
        protected void handleHelp(CommandSender sender) { /* Not exercised. */ }
    }
}
