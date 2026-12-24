package com.ultikits.ultitools.scheduling;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;

class TaskContextDefaultsTest {
    private final RecordingContext context = new RecordingContext();

    @Test
    void runLaterTicks_convertsToDuration() {
        Runnable task = () -> { };
        context.runLater(20, task);
        assertThat(context.delay).isEqualTo(Duration.ofSeconds(1));
        assertThat(context.singleTask).isSameAs(task);
    }

    @Test
    void runRepeatingPeriod_usesNoInitialDelay() {
        Consumer<TaskHandle> task = handle -> { };
        context.runRepeating(Ticks.seconds(2), task);
        assertThat(context.initialDelay).isEqualTo(Duration.ZERO);
        assertThat(context.period).isEqualTo(Duration.ofSeconds(2));
        assertThat(context.repeatingTask).isSameAs(task);
    }

    @Test
    void runRepeatingTicks_convertsDelayAndPeriod() {
        Consumer<TaskHandle> task = handle -> { };
        context.runRepeating(10, 20, task);
        assertThat(context.initialDelay).isEqualTo(Duration.ofMillis(500));
        assertThat(context.period).isEqualTo(Duration.ofSeconds(1));
        assertThat(context.repeatingTask).isSameAs(task);
    }

    @Test
    void negativeTicks_areRejected() {
        assertThatThrownBy(() -> context.runLater(-1, () -> { }))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> context.runRepeating(-1, 20, handle -> { }))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> context.runRepeating(0, -1, handle -> { }))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void nullArguments_areRejectedByName() {
        assertThatNullPointerException().isThrownBy(() -> context.runLater(20, null)).withMessage("task");
        assertThatNullPointerException().isThrownBy(() -> context.runRepeating((Duration) null, handle -> { }))
                .withMessage("period");
        assertThatNullPointerException().isThrownBy(() -> context.runRepeating(Ticks.seconds(1), null))
                .withMessage("task");
        assertThatNullPointerException().isThrownBy(() -> context.runRepeating(10, 20, null))
                .withMessage("task");
    }

    @Test
    void methodsThatNeedTheEngine_areRefusedByAForeignContext() {
        assertThatThrownBy(() -> context.runLater(Duration.ZERO, WhenUnavailable.DEFER, () -> { }))
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> context.runOrElse(() -> { }, reason -> { }))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    private static final class RecordingContext implements TaskContext {
        private Duration delay;
        private Duration initialDelay;
        private Duration period;
        private Runnable singleTask;
        private Consumer<? super TaskHandle> repeatingTask;

        @Override
        public TaskHandle run(Runnable task) {
            return null;
        }

        @Override
        public TaskHandle runLater(Duration delay, Runnable task) {
            this.delay = delay;
            this.singleTask = task;
            return null;
        }

        @Override
        public TaskHandle runRepeating(Duration initialDelay, Duration period,
                                       Consumer<? super TaskHandle> task) {
            this.initialDelay = initialDelay;
            this.period = period;
            this.repeatingTask = task;
            return null;
        }

        @Override
        public <T> CompletableFuture<T> supply(Supplier<? extends T> task) {
            return new CompletableFuture<>();
        }

        @Override
        public boolean isCurrentThread() {
            return false;
        }

        @Override
        public void execute(Runnable command) {
            // The default methods under test never reach this submission path.
        }
    }
}
