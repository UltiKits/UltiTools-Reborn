package com.ultikits.ultitools.abstracts.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.command.validation.CommandValidator;
import com.ultikits.ultitools.abstracts.command.validation.ValidatorChain;
import com.ultikits.ultitools.abstracts.command.validation.validators.CooldownValidator;
import com.ultikits.ultitools.annotations.command.AsyncCommand;
import com.ultikits.ultitools.annotations.command.CmdCD;
import com.ultikits.ultitools.annotations.command.CmdMapping;
import com.ultikits.ultitools.annotations.command.RunAsync;
import com.ultikits.ultitools.annotations.command.UsageLimit;
import com.ultikits.ultitools.command.engine.CommandTestSupport;
import com.ultikits.ultitools.exceptions.Refusal;
import com.ultikits.ultitools.manager.ErrorReportCollector;
import com.ultikits.ultitools.scheduling.TaskHandle;
import com.ultikits.ultitools.text.Text;
import java.lang.reflect.Method;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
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

/** A command body that throws a {@link Refusal}: the sender reads its sentence and nothing else happened. */
@ExtendWith(CommandTestExtension.class)
class CommandRefusalTest {
    private static final Text NO = Text.plain("You may only have 3 homes");

    private final UUID id = UUID.randomUUID();
    private final Player player = mock(Player.class);
    private final Recorder recorder = new Recorder();
    private final Fixture executor = new Fixture();
    private final CooldownValidator cooldowns = executor.getCooldownValidator();
    private final List<Runnable> bodies = new ArrayList<>();
    private final List<CompletableFuture<Void>> handles = new ArrayList<>();
    private final List<Runnable> watchers = new ArrayList<>();
    private final ErrorReportCollector reports = mock(ErrorReportCollector.class);
    private final List<LogRecord> logged = new ArrayList<>();
    private final Logger root = Logger.getLogger("com.ultikits.ultitools");
    private final Handler capture = new Handler() {
        @Override public void publish(LogRecord record) {
            if (record.getLevel().intValue() >= Level.WARNING.intValue()) logged.add(record);
        }
        @Override public void flush() { /* Records are captured synchronously. */ }
        @Override public void close() { /* No resources. */ }
    };
    private MockedStatic<UltiTools> singleton;

    @BeforeEach
    void setUp() {
        var framework = mock(UltiTools.class);
        when(framework.getErrorReportCollector()).thenReturn(reports);
        singleton = mockStatic(UltiTools.class);
        singleton.when(UltiTools::getInstance).thenReturn(framework);
        root.addHandler(capture);
        executor.addValidator(recorder);
        lenient().when(player.getUniqueId()).thenReturn(id);
        lenient().when(CommandRuntime.scheduler().async().run(any(Runnable.class)))
                .thenAnswer(call -> accept(call.getArgument(0)));
        lenient().when(CommandRuntime.scheduler().global().run(any(Runnable.class)))
                .thenAnswer(call -> accept(call.getArgument(0)));
        lenient().when(CommandRuntime.scheduler().entity(player).runLater(any(Duration.class), any(Runnable.class)))
                .thenAnswer(call -> {
                    watchers.add(call.getArgument(1));
                    return mock(TaskHandle.class);
                });
    }

    @AfterEach
    void tearDown() {
        root.removeHandler(capture);
        singleton.close();
    }

    private TaskHandle accept(Runnable body) {
        var completion = new CompletableFuture<Void>();
        handles.add(completion);
        bodies.add(() -> {
            body.run();
            completion.complete(null);
        });
        TaskHandle handle = mock(TaskHandle.class);
        lenient().when(handle.completion()).thenReturn(completion);
        return handle;
    }

    @ParameterizedTest
    @CsvSource({"sync, true", "sync, false", "run-async, true", "async-command, true"})
    void theSenderReadsTheSentenceAndNothingIsLogged(String mapping, boolean serverThread) {
        lenient().when(CommandRuntime.scheduler().global().isCurrentThread()).thenReturn(serverThread);
        executor.body = refusing();

        send(mapping);

        assertThat(sent()).containsExactly(NO);
        assertThat(logged).isEmpty();
        verify(reports, never()).reportErrorFromClass(any(), any(), any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"sync", "run-async", "async-command"})
    void theNextCallRunsAtOnceAndASuccessStillStartsTheCooldown(String mapping) {
        executor.body = refusing();
        send(mapping);
        assertThat(remaining(mapping)).isZero();

        executor.body = () -> null;
        send(mapping);
        send(mapping);

        assertThat(executor.runs).as("the refused call and one more").isEqualTo(2);
        assertThat(remaining(mapping)).isPositive();
    }

    @ParameterizedTest
    @ValueSource(strings = {"sync", "run-async"})
    void validatorsReceiveOneRefusalInsteadOfACompletion(String mapping) {
        executor.body = refusing();

        send(mapping);

        assertThat(recorder.events).containsExactly("refused");
    }

    @ParameterizedTest
    @ValueSource(strings = {"locked", "locked-async"})
    void theUsageLockIsReleased(String mapping) {
        executor.body = () -> {
            assertThat(executor.getLockValidator().isLocked(id, key(mapping))).isTrue();
            throw Refusal.of(NO);
        };

        send(mapping);

        assertThat(sent()).containsExactly(NO);
        assertThat(executor.getLockValidator().isLocked(id, key(mapping))).isFalse();
    }

    /** The control for everything above: any other failure is reported and cools down as before. */
    @ParameterizedTest
    @ValueSource(strings = {"sync", "run-async", "async-command"})
    void anOrdinaryFailureIsStillLoggedReportedAndCooledDown(String mapping) {
        var failure = new IllegalStateException("broken");
        executor.body = () -> { throw failure; };

        send(mapping);

        assertThat(keys()).containsExactly(CommandKeys.EXECUTION_FAILED.toString());
        assertThat(logged).singleElement().satisfies(record -> {
            assertThat(record.getLevel()).isEqualTo(Level.SEVERE);
            assertThat(record.getThrown()).isSameAs(failure);
        });
        verify(reports).reportErrorFromClass(eq(failure), any(), any());
        assertThat(recorder.events).containsExactly("completed false");
        assertThat(remaining(mapping)).isPositive();
    }

    @Test
    void aRefusalPassedOnByAFutureIsRecognized() {
        executor.body = () -> CompletableFuture.failedFuture(Refusal.of(NO)).join();
        send("sync");
        executor.body = () -> CompletableFuture.failedFuture(Refusal.of(NO)).get();
        send("sync");

        assertThat(sent()).containsExactly(NO, NO);
        assertThat(logged).isEmpty();
    }

    /** Documented on {@link Refusal}: the framework ignores what a command method returns, a future included. */
    @ParameterizedTest
    @ValueSource(strings = {"sync", "future"})
    void aRefusalInAFutureThatNobodyJoinsIsLost(String mapping) {
        executor.body = () -> CompletableFuture.completedFuture("home").thenAccept(home -> { throw Refusal.of(NO); });

        send(mapping);

        assertThat(sent()).isEmpty();
        assertThat(logged).isEmpty();
        assertThat(recorder.events).containsExactly("completed true");
        assertThat(remaining(mapping)).isPositive();
    }

    @Test
    void aRefusalTheAuthorWrappedIsAFailure() {
        executor.body = () -> { throw new IllegalStateException("broken", Refusal.of(NO)); };

        send("sync");

        assertThat(keys()).containsExactly(CommandKeys.EXECUTION_FAILED.toString());
        assertThat(remaining("sync")).isPositive();
    }

    /** A second call may start while a body outlasts its cooldown; the first call's refusal leaves it alone. */
    @Test
    void refusingOneCallKeepsTheCooldownOfAnother() {
        enqueue("run-async");
        cooldowns.clearCooldown(id, executor, key("run-async"));
        enqueue("run-async");
        executor.body = refusing();

        bodies.remove(0).run();

        assertThat(sent()).containsExactly(NO);
        assertThat(remaining("run-async")).as("held by the second call").isPositive();
        enqueue("run-async");
        assertThat(bodies).as("only the second call is waiting").hasSize(1);
    }

    @Test
    void anotherPlayersCooldownStays() {
        var other = mock(Player.class);
        var otherId = UUID.randomUUID();
        when(other.getUniqueId()).thenReturn(otherId);
        CommandTestSupport.dispatch(executor, other, null, "fixture", new String[]{"sync"});
        executor.body = refusing();

        send("sync");

        assertThat(cooldowns.getRemainingCooldown(otherId, executor, key("sync"))).isPositive();
        assertThat(remaining("sync")).isZero();
    }

    @Test
    void aRefusalAfterTheTimeoutNoticeIsStillSent() {
        enqueue("slow");
        watchers.remove(0).run();
        assertThat(keys()).containsExactly(CommandKeys.TIMEOUT.toString());
        executor.body = refusing();

        bodies.remove(0).run();

        assertThat(sent()).hasSize(2).endsWith(NO);
        assertThat(recorder.events).containsExactly("refused");
        assertThat(remaining("slow")).isZero();
    }

    @Test
    void aRefusalBeforeTheTimeoutLeavesNothingToReportLater() {
        executor.body = refusing();
        send("slow");

        watchers.remove(0).run();

        assertThat(sent()).containsExactly(NO);
    }

    @Test
    void aBodyCancelledBeforeItStartsIsRefusedOnceAndSaysNothing() {
        executor.body = refusing();
        enqueue("run-async");

        handles.get(0).completeExceptionally(new CancellationException());

        assertThat(recorder.events).containsExactly("refused");
        assertThat(remaining("run-async")).isZero();
        assertThat(sent()).isEmpty();
    }

    /** Unload cancels after its wait; a body that was already running ends by itself and is told apart once. */
    @Test
    void aBodyThatRefusesAndIsThenCancelledIsRefusedOnce() {
        executor.body = refusing();
        enqueue("run-async");
        bodies.remove(0).run();
        handles.get(0).completeExceptionally(new CancellationException());

        assertThat(recorder.events).containsExactly("refused");
        assertThat(sent()).containsExactly(NO);
    }

    @ParameterizedTest
    @ValueSource(strings = {"locked", "locked-async"})
    void anOverrideMayRefuseBeforeItPassesTheCallOn(String mapping) {
        executor.beforeSuper = refusing();

        send(mapping);

        assertThat(sent()).containsExactly(NO);
        assertThat(logged).isEmpty();
        assertThat(executor.runs).isZero();
        assertThat(recorder.events).containsExactly("refused");
        assertThat(executor.getLockValidator().isLocked(id, key(mapping))).isFalse();
        assertThat(remaining(mapping)).isZero();
    }

    /** The method has run and its validators know: the later sentence changes nothing for them. */
    @Test
    void anOverrideThatRefusesAfterTheBodyKeepsItsCooldown() {
        executor.afterSuper = refusing();

        send("sync");

        assertThat(sent()).containsExactly(NO);
        assertThat(recorder.events).containsExactly("completed true");
        assertThat(remaining("sync")).isPositive();
    }

    @Test
    void aFailingRefusalHookIsNotHiddenAndDoesNotSkipLaterHooks() {
        var hookFailure = new IllegalStateException("refund failed");
        executor.addValidator(new Recorder() {
            @Override public int getOrder() { return 0; }
            @Override public void onRefused(CommandContext context) { throw hookFailure; }
        });
        executor.body = refusing();

        assertThatThrownBy(() -> send("locked")).isSameAs(hookFailure);

        assertThat(sent()).containsExactly(NO);
        assertThat(recorder.events).containsExactly("refused");
        assertThat(executor.getLockValidator().isLocked(id, key("locked"))).isFalse();
    }

    private static Callable<Object> refusing() {
        return () -> { throw Refusal.of(NO); };
    }

    /** Sends the command and runs whatever it handed to a scheduler. */
    private void send(String mapping) {
        enqueue(mapping);
        while (!bodies.isEmpty()) bodies.remove(0).run();
    }

    private void enqueue(String mapping) {
        CommandTestSupport.dispatch(executor, player, null, "fixture", new String[]{mapping});
    }

    /** Texts sent to the player, without the cooldown refusals that the tests provoke on purpose. */
    private List<Text> sent() {
        var texts = ArgumentCaptor.forClass(Text.class);
        verify(CommandRuntime.messages(), atLeast(0)).send(eq(player), texts.capture());
        return texts.getAllValues().stream().filter(text -> !(text instanceof Text.Translated translated)
                || !translated.key().equals(CommandKeys.COOLDOWN)).toList();
    }

    private List<String> keys() {
        return sent().stream().map(text -> ((Text.Translated) text).key().toString()).toList();
    }

    private String key(String mapping) {
        return executor.getMappings().get(mapping).toString();
    }

    private long remaining(String mapping) {
        return cooldowns.getRemainingCooldown(id, executor, key(mapping));
    }

    private static class Recorder implements CommandValidator {
        private final List<String> events = new ArrayList<>();

        @Override public int getOrder() { return 400; }

        @Override public ValidationResult validate(CommandContext context) { return ValidationResult.success(); }

        @Override public void onComplete(CommandContext context, boolean commandSucceeded) {
            events.add("completed " + commandSucceeded);
        }

        @Override public void onRefused(CommandContext context) { events.add("refused"); }
    }

    static class Fixture extends BaseCommandExecutor {
        private static final Callable<Object> NOTHING = () -> null;
        Callable<Object> body = NOTHING;
        Callable<Object> beforeSuper = NOTHING;
        Callable<Object> afterSuper = NOTHING;
        int runs;

        @Override
        protected void executeCommand(CommandContext context, Method method, Object[] params,
                                      ValidatorChain.ChainValidationResult validationResult) {
            call(beforeSuper);
            super.executeCommand(context, method, params, validationResult);
            call(afterSuper);
        }

        private static void call(Callable<Object> step) {
            try {
                step.call();
            } catch (RuntimeException failure) {
                throw failure;
            } catch (Exception failure) {
                throw new AssertionError(failure);
            }
        }

        private void run() throws Exception {
            runs++;
            body.call();
        }

        @Override protected void handleHelp(CommandSender sender) { /* No help in this fixture. */ }

        @CmdCD(60) @CmdMapping(format = "sync")
        public void sync() throws Exception { run(); }

        @CmdCD(60) @CmdMapping(format = "future")
        public Object future() throws Exception { return body.call(); }

        @CmdCD(60) @RunAsync @CmdMapping(format = "run-async")
        public void runAsync() throws Exception { run(); }

        @CmdCD(60) @AsyncCommand(timeout = 0, showProcessing = false) @CmdMapping(format = "async-command")
        public void asyncCommand() throws Exception { run(); }

        @CmdCD(60) @AsyncCommand(timeout = 5, showProcessing = false) @CmdMapping(format = "slow")
        public void slow() throws Exception { run(); }

        @CmdCD(60) @UsageLimit(UsageLimit.LimitType.SENDER) @CmdMapping(format = "locked")
        public void locked() throws Exception { run(); }

        @CmdCD(60) @UsageLimit(UsageLimit.LimitType.SENDER) @RunAsync @CmdMapping(format = "locked-async")
        public void lockedAsync() throws Exception { run(); }
    }
}
