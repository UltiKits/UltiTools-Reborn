package com.ultikits.ultitools.abstracts.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.ultikits.ultitools.abstracts.command.validation.CommandValidator;
import com.ultikits.ultitools.abstracts.command.validation.ValidatorChain;
import com.ultikits.ultitools.abstracts.command.validation.validators.CooldownValidator;
import com.ultikits.ultitools.annotations.command.AsyncCommand;
import com.ultikits.ultitools.annotations.command.CmdCD;
import com.ultikits.ultitools.annotations.command.CmdMapping;
import com.ultikits.ultitools.annotations.command.RunAsync;
import com.ultikits.ultitools.annotations.command.UsageLimit;
import com.ultikits.ultitools.command.engine.CommandTestSupport;
import com.ultikits.ultitools.scheduling.TaskHandle;
import com.ultikits.ultitools.testutil.BindingTimingConfig;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.RejectedExecutionException;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** The cooldown of an asynchronous mapping runs from the moment its checks pass, not from the end of its body. */
@ExtendWith(CommandTestExtension.class)
class AsyncCommandCooldownTest {
    private final UUID id = UUID.randomUUID();
    private final Player player = mock(Player.class);
    private final Fixture executor = new Fixture();
    private final CooldownValidator cooldowns = executor.getCooldownValidator();
    /** Bodies the asynchronous scheduler has accepted and not started, with the handle that cancels each. */
    private final List<Runnable> bodies = new ArrayList<>();
    private final List<CompletableFuture<Void>> handles = new ArrayList<>();

    @BeforeEach
    void setUp() {
        lenient().when(player.getUniqueId()).thenReturn(id);
        lenient().when(CommandRuntime.scheduler().async().run(any(Runnable.class))).thenAnswer(call -> {
            var completion = new CompletableFuture<Void>();
            Runnable body = call.getArgument(0);
            handles.add(completion);
            bodies.add(() -> {
                body.run();
                completion.complete(null);
            });
            TaskHandle handle = mock(TaskHandle.class);
            when(handle.completion()).thenReturn(completion);
            return handle;
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"run-async", "async-command", "locked", "sync"})
    void fiveSendsRunTheBodyOnce(String mapping) {
        for (int i = 0; i < 5; i++) send(mapping);
        runBodies();
        send(mapping);
        runBodies();

        assertThat(executor.runs).isOne();
    }

    @Test
    void theRemainingTimeIsReportedWhileTheBodyRuns() {
        send("run-async");
        assertThat(remaining("run-async")).isBetween(59L, 61L);
        runBodies();
        assertThat(remaining("run-async")).isBetween(59L, 61L);
    }

    /** The usage lock (order 250) is released before the cooldown (order 300) hears of the completion. */
    @ParameterizedTest
    @ValueSource(ints = {260, 310})
    void aCallSentAfterTheLockIsReleasedAndBeforeTheCooldownRestartsIsRefused(int order) {
        executor.addValidator(new Hook(order) {
            @Override public void onComplete(CommandContext context, boolean commandSucceeded) { send("locked"); }
        });

        send("locked");
        runBodies();

        assertThat(executor.runs).isOne();
        assertThat(bodies).isEmpty();
    }

    @Test
    void aCallRefusedByALaterCheckLeavesNoCooldown() {
        var refusing = new Hook(400) {
            @Override public ValidationResult validate(CommandContext context) { return ValidationResult.failure("no"); }
        };
        executor.addValidator(refusing);
        send("run-async");
        assertThat(remaining("run-async")).isZero();

        executor.removeValidator(refusing);
        send("run-async");
        runBodies();
        assertThat(executor.runs).isOne();
    }

    @Test
    void aBodyTheSchedulerRefusesLeavesNoCooldown() {
        when(CommandRuntime.scheduler().async().run(any(Runnable.class))).thenThrow(new RejectedExecutionException());

        assertThatThrownBy(() -> send("run-async")).isInstanceOf(RejectedExecutionException.class);

        assertThat(remaining("run-async")).isZero();
    }

    @Test
    void aBodyCancelledBeforeItStartsLeavesNoCooldown() {
        send("run-async");
        handles.get(0).completeExceptionally(new CancellationException());

        assertThat(remaining("run-async")).isZero();
    }

    /** An override may pass on a context it built itself; the refusal must still find this call's cooldown. */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void anOverrideThatFailsLeavesNoCooldown(boolean ownContext) {
        executor.ownContext = ownContext;
        executor.failure = new IllegalStateException("override failed");
        assertThatThrownBy(() -> send("run-async")).isSameAs(executor.failure);
        assertThat(remaining("run-async")).isZero();

        executor.failure = null;
        when(CommandRuntime.scheduler().async().run(any(Runnable.class))).thenThrow(new RejectedExecutionException());
        assertThatThrownBy(() -> send("run-async")).isInstanceOf(RejectedExecutionException.class);
        assertThat(remaining("run-async")).isZero();
    }

    @Test
    void anOverrideThatPassesOnItsOwnContextStillRunsTheBodyOnce() {
        executor.ownContext = true;
        for (int i = 0; i < 3; i++) {
            send("run-async");
            runBodies();
        }

        assertThat(executor.runs).isOne();
    }

    /** Neither hook runs in these cases, so the cooldown taken by the check has to end on its own. */
    @ParameterizedTest
    @CsvSource({"true, false", "false, true"})
    void aCallWhoseHooksNeverRunBlocksOnlyForTheCooldown(boolean dropped, boolean withoutResult) throws Exception {
        executor.dropped = dropped;
        executor.withoutResult = withoutResult;
        send("short");
        send("short");
        runBodies();
        int first = executor.runs;
        assertThat(first).isEqualTo(dropped ? 0 : 1);

        executor.dropped = false;
        Thread.sleep(1_100);
        send("short");
        runBodies();

        assertThat(executor.runs).isEqualTo(first + 1);
    }

    @Test
    void refusingOneCallKeepsTheCooldownOfAnother() {
        send("run-async");
        cooldowns.clearCooldown(id, executor, key("run-async"));
        send("run-async");

        handles.get(0).completeExceptionally(new CancellationException());

        assertThat(remaining("run-async")).as("held by the second call").isPositive();
        bodies.remove(0);
        send("run-async");
        runBodies();
        assertThat(executor.runs).isOne();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aBodyThatEndsAfterItsCooldownWasClearedStartsItAgain(boolean quit) {
        send("run-async");
        if (quit) cooldowns.savePlayerData(id);
        else cooldowns.clearCooldown(id, key("run-async"));
        assertThat(remaining("run-async")).isZero();

        runBodies();

        assertThat(remaining("run-async")).isPositive();
    }

    @Test
    void aSweepKeepsTheCooldownOfARunningBody() {
        send("run-async");
        cooldowns.cleanupExpired();
        send("run-async");
        runBodies();

        assertThat(executor.runs).isOne();
    }

    /** When the body ends, the cooldown starts again with the value that is configured then. */
    @ParameterizedTest
    @CsvSource({"60, 0, 0, 0", "60, 5, 4, 6", "5, 60, 59, 61", "0, 60, 59, 61"})
    void aBoundCooldownChangedWhileTheBodyRunsAppliesAtTheEnd(int before, int after, long atLeast, long atMost) {
        bind(before);
        send("bound");
        bind(after);
        assertThat(remaining("bound")).as("the running cooldown keeps its end").isBetween(
                Math.max(0L, before - 1L), before == 0 ? 0L : before + 1L);

        runBodies();

        assertThat(remaining("bound")).isBetween(atLeast, atMost);
    }

    /** A validator of the module's own may decide in {@code applyCooldown} that a call costs no cooldown. */
    @Test
    void aSubclassThatAppliesNoCooldownLeavesNone() {
        var exempting = new CooldownValidator() {
            @Override public void applyCooldown(CommandContext context) { /* This player is exempt. */ }
        };
        var custom = new Fixture(ValidatorChain.builder().add(exempting).build());
        CommandTestSupport.dispatch(custom, player, null, "fixture", new String[]{"run-async"});
        assertThat(exempting.getRemainingCooldown(id, key("run-async"))).isPositive();

        runBodies();

        assertThat(exempting.getRemainingCooldown(id, key("run-async"))).isZero();
    }

    /** Documented for subclasses: {@code super.onRefused} gives the cooldown back where the framework cannot know. */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aSubclassMayGiveTheCooldownBack(boolean refusing) {
        var own = new CooldownValidator() {
            @Override public ValidationResult validate(CommandContext context) {
                var result = super.validate(context);
                if (!refusing || !result.isValid()) return result;
                super.onRefused(context);
                return ValidationResult.failure("not now");
            }

            @Override public void onComplete(CommandContext context, boolean commandSucceeded) {
                if (commandSucceeded) super.onComplete(context, true);
                else super.onRefused(context);
            }
        };
        var custom = new Fixture(ValidatorChain.builder().add(own).build());
        custom.bodyFailure = new IllegalStateException("body failed");
        CommandTestSupport.dispatch(custom, player, null, "fixture", new String[]{"run-async"});
        assertThat(bodies).hasSize(refusing ? 0 : 1);

        runBodies();

        assertThat(own.getRemainingCooldown(id, key("run-async"))).isZero();
    }

    /** Unchanged: a synchronous body that dispatches its own command meets the cooldown only afterwards. */
    @Test
    void aSynchronousBodyMayStillDispatchItsOwnCommand() {
        executor.insideSync = () -> {
            executor.insideSync = () -> { /* Only once. */ };
            assertThat(remaining("sync")).isZero();
            send("sync");
        };

        send("sync");
        send("sync");

        assertThat(executor.runs).isEqualTo(2);
    }

    private void send(String mapping) {
        CommandTestSupport.dispatch(executor, player, null, "fixture", new String[]{mapping});
    }

    private void runBodies() {
        while (!bodies.isEmpty()) bodies.remove(0).run();
    }

    private String key(String mapping) {
        return executor.getMappings().get(mapping).toString();
    }

    private long remaining(String mapping) {
        return cooldowns.getRemainingCooldown(id, executor, key(mapping));
    }

    private void bind(int seconds) {
        String binding = CooldownValidator.bindingKey(executor.getMappings().get("bound").getAnnotation(CmdCD.class));
        ConfigBoundCooldownState.setSeconds(executor, Map.of(binding, seconds));
    }

    private static class Hook implements CommandValidator {
        private final int order;

        Hook(int order) { this.order = order; }

        @Override public int getOrder() { return order; }

        @Override public ValidationResult validate(CommandContext context) { return ValidationResult.success(); }
    }

    static class Fixture extends BaseCommandExecutor {
        Runnable insideSync = () -> { /* Nothing by default. */ };
        RuntimeException failure;
        RuntimeException bodyFailure;
        boolean ownContext;
        boolean dropped;
        boolean withoutResult;
        int runs;

        Fixture() { /* The default validators. */ }

        Fixture(ValidatorChain chain) { super(chain); }

        @Override
        protected void executeCommand(CommandContext context, Method method, Object[] params,
                                      ValidatorChain.ChainValidationResult validationResult) {
            if (failure != null) throw failure;
            if (dropped) return;
            var passedOn = ownContext ? CommandContext.builder().sender(context.getSender())
                    .commandName(context.getCommandName()).matchedMethod(method).build() : context;
            super.executeCommand(passedOn, method, params, withoutResult ? null : validationResult);
        }

        @Override protected void handleHelp(CommandSender sender) { /* No help in this fixture. */ }

        @CmdCD(60) @RunAsync @CmdMapping(format = "run-async")
        public void runAsync() {
            runs++;
            if (bodyFailure != null) throw bodyFailure;
        }

        @CmdCD(60) @AsyncCommand(timeout = 0, showProcessing = false) @CmdMapping(format = "async-command")
        public void asyncCommand() { runs++; }

        @CmdCD(60) @UsageLimit(UsageLimit.LimitType.SENDER) @RunAsync @CmdMapping(format = "locked")
        public void locked() { runs++; }

        @CmdCD(1) @RunAsync @CmdMapping(format = "short")
        public void shortCooldown() { runs++; }

        @CmdCD(config = BindingTimingConfig.class, key = "cooldown.wild") @RunAsync @CmdMapping(format = "bound")
        public void bound() { runs++; }

        @CmdCD(60) @CmdMapping(format = "sync")
        public void sync() {
            runs++;
            insideSync.run();
        }
    }
}
