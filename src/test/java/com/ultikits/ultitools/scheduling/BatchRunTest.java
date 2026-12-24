package com.ultikits.ultitools.scheduling;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.InstanceOfAssertFactories.throwable;
import static org.mockito.Mockito.mock;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.LogRecord;
import java.util.stream.IntStream;
import org.bukkit.entity.Entity;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

@Timeout(10)
class BatchRunTest {
    private static final List<Integer> SEVEN = IntStream.rangeClosed(1, 7).boxed().toList();
    private final ManualScheduler.Engine engine = new ManualScheduler.Engine();
    private final Scheduler scheduler = engine.scheduler("Cleaner");
    private final List<Integer> handled = new ArrayList<>();

    @AfterEach
    void close() {
        engine.close();
    }

    @Test
    void handlesAtMostOneBatchPerTickInOrderAndReportsProgress() {
        BatchRun<Integer> run = BatchRun.start(scheduler.global(), SEVEN, 3, handled::add);
        List<Integer> announced = new ArrayList<>();
        run.completion().thenRun(() -> announced.add(run.processed()));
        assertThat(handled).isEmpty();
        assertThat(run.total()).isEqualTo(7);

        engine.advanceTicks(1);
        assertThat(handled).containsExactly(1, 2, 3);
        assertThat(run.processed()).isEqualTo(3);
        assertThat(run.isRunning()).isTrue();
        engine.advanceTicks(1);
        assertThat(handled).hasSize(6);
        assertThat(announced).isEmpty();
        engine.advanceTicks(1);
        assertThat(handled).isEqualTo(SEVEN);
        assertThat(announced).containsExactly(7);
        assertThat(run.isRunning()).isFalse();
        assertThat(run.cancel()).isFalse();
        engine.advanceTicks(5);
        assertThat(handled).hasSize(7);
        assertThat(engine.warnings()).isEmpty();
    }

    @Test
    void anEmptyListCompletesWithoutCallingTheAction() {
        BatchRun<Integer> run = BatchRun.start(scheduler.global(), List.of(), 3, handled::add);
        engine.advanceTicks(1);
        assertThat(run.completion().toCompletableFuture()).isCompleted();
        assertThat(handled).isEmpty();
    }

    @Test
    void theListIsCopiedAtTheStart() {
        List<Integer> source = new ArrayList<>(SEVEN);
        BatchRun.start(scheduler.global(), source, 7, handled::add);
        source.clear();
        engine.advanceTicks(1);
        assertThat(handled).isEqualTo(SEVEN);
    }

    @Test
    void failingItemsDoNotStopTheOthersAndOnlyTheFirstIsLogged() {
        BatchRun<Integer> run = BatchRun.start(scheduler.global(), SEVEN, 2, item -> {
            handled.add(item);
            if (item != 4) {
                throw new IllegalStateException("item " + item);
            }
        });
        engine.advanceTicks(10);
        assertThat(handled).isEqualTo(SEVEN);
        assertThat(run.failed()).isEqualTo(6);
        assertThat(run.completion().toCompletableFuture()).isCompleted();
        assertThat(engine.warnings()).extracting(LogRecord::getThrown).singleElement()
                .asInstanceOf(throwable(IllegalStateException.class)).hasMessage("item 1");
    }

    @Test
    void aFailureOfTheLastItemStillCompletesTheRunInTheSameTick() {
        BatchRun<Integer> run = BatchRun.start(scheduler.global(), List.of(1), 5, item -> {
            throw new AssertionError("last item");
        });
        engine.advanceTicks(1);
        assertThat(run.cancel()).isFalse();
        assertThat(run.completion().toCompletableFuture()).isCompleted();
        assertThat(run.failed()).isOne();
        assertThat(engine.warnings()).hasSize(1);
    }

    @Test
    void theRepeatingTaskBehindARunEndsWithIt() {
        AtomicReference<TaskHandle> handle = new AtomicReference<>();
        TaskContext context = mock(TaskContext.class, call -> {
            Object result = call.getMethod().invoke(scheduler.global(), call.getArguments());
            handle.set((TaskHandle) result);
            return result;
        });
        BatchRun.start(context, SEVEN, 7, handled::add);
        assertThat(handle.get().state()).isEqualTo(TaskState.SCHEDULED);
        engine.advanceTicks(1);
        assertThat(handled).isEqualTo(SEVEN);
        assertThat(handle.get().state()).isEqualTo(TaskState.CANCELLED);

        BatchRun<Integer> stopped = BatchRun.start(context, SEVEN, 7, handled::add);
        assertThat(handle.get().state()).isEqualTo(TaskState.SCHEDULED);
        stopped.cancel();
        assertThat(handle.get().state()).isEqualTo(TaskState.CANCELLED);
    }

    @Test
    void theActionCanCancelBeforeTheNextItem() {
        AtomicReference<BatchRun<Integer>> run = new AtomicReference<>();
        run.set(BatchRun.start(scheduler.global(), SEVEN, 5, item -> {
            handled.add(item);
            if (item == 2) {
                assertThat(run.get().cancel()).isTrue();
            }
        }));
        engine.advanceTicks(5);
        assertThat(handled).containsExactly(1, 2);
        assertThat(run.get().cancel()).isFalse();
        assertEndedWith(run.get(), CancellationException.class);
        assertThat(engine.warnings()).isEmpty();
    }

    @Test
    void unloadStopsTheRunAndRefusesANewOne() {
        BatchRun<Integer> run = BatchRun.start(scheduler.global(), SEVEN, 2, handled::add);
        engine.advanceTicks(1);
        engine.unload("Cleaner");
        engine.advanceTicks(5);
        assertThat(handled).containsExactly(1, 2);
        assertThat(run.isRunning()).isFalse();
        assertEndedWith(run, CancellationException.class);
        assertThatThrownBy(() -> BatchRun.start(scheduler.global(), SEVEN, 2, handled::add))
                .isInstanceOf(RejectedExecutionException.class);
    }

    @Test
    void removalOfTheContextEntityEndsTheRunAsRetired() {
        Entity entity = mock(Entity.class);
        BatchRun<Integer> run = BatchRun.start(scheduler.entity(entity), SEVEN, 2, handled::add);
        engine.advanceTicks(1);
        engine.retire(entity);
        engine.advanceTicks(5);
        assertThat(handled).containsExactly(1, 2);
        assertEndedWith(run, TaskRetiredException.class);
        assertEndedWith(BatchRun.start(scheduler.entity(entity), SEVEN, 2, handled::add), TaskRetiredException.class);
    }

    @Test
    void worksOnTheAsyncContext() {
        BatchRun<Integer> run = BatchRun.start(scheduler.async(), SEVEN, 3, item -> {
            assertThat(scheduler.global().isCurrentThread()).isFalse();
            handled.add(item);
        });
        engine.elapseAsync(Duration.ofSeconds(1));
        assertThat(handled).isEqualTo(SEVEN);
        assertThat(run.failed()).isZero();
        assertThat(run.isRunning()).isFalse();
    }

    @Test
    void refusesABatchSizeBelowOne() {
        assertThatThrownBy(() -> BatchRun.start(scheduler.global(), SEVEN, 0, handled::add))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static void assertEndedWith(BatchRun<?> run, Class<? extends Throwable> type) {
        AtomicReference<Throwable> seen = new AtomicReference<>();
        CompletableFuture<Void> stage = run.completion().toCompletableFuture();
        assertThat(stage).isDone();
        stage.whenComplete((ignored, failure) -> seen.set(failure.getCause() == null ? failure : failure.getCause()));
        assertThat(seen.get()).isInstanceOf(type);
    }
}
