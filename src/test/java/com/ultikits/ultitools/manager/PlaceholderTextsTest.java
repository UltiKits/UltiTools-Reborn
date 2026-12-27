package com.ultikits.ultitools.manager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.ultikits.ultitools.scheduling.TaskContext;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.bukkit.plugin.IllegalPluginAccessException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class PlaceholderTextsTest {
    private final ConcurrentLinkedQueue<Runnable> nextTick = new ConcurrentLinkedQueue<>();
    private final TaskContext serverThread = mock(TaskContext.class);

    private PlaceholderTexts withLimit(int limit) {
        when(serverThread.run(any())).thenAnswer(call -> {
            nextTick.add(call.getArgument(0));
            return null;
        });
        return new PlaceholderTexts(serverThread, limit);
    }

    private static PlaceholderTexts.Request request(Object argument) {
        return new PlaceholderTexts.Request(null, null, List.of(argument));
    }

    private void tick() {
        for (Runnable task = nextTick.poll(); task != null; task = nextTick.poll()) {
            task.run();
        }
    }

    private void compute(PlaceholderTexts texts, String name) {
        texts.lastAndRefresh(request(name), () -> name);
        tick();
    }

    @Test
    void theLeastRecentlyUsedTextIsDropped() {
        PlaceholderTexts texts = withLimit(2);
        compute(texts, "a");
        compute(texts, "b");
        compute(texts, "a");
        compute(texts, "c");
        assertThat(texts.lastAndRefresh(request("a"), () -> null)).isEqualTo("a");
        assertThat(texts.lastAndRefresh(request("c"), () -> null)).isEqualTo("c");
        assertThat(texts.lastAndRefresh(request("b"), () -> null)).isEmpty();
    }

    @Test
    void requestsBeyondTheLimitWaitForALaterTick() {
        PlaceholderTexts texts = withLimit(2);
        AtomicInteger computed = new AtomicInteger();
        for (int name = 0; name < 5; name++) {
            texts.lastAndRefresh(request(name), () -> "" + computed.incrementAndGet());
        }
        tick();
        assertThat(computed).hasValue(2);
    }

    @Test
    void aTextThatNoOtherThreadAskedForIsNotKept() {
        PlaceholderTexts texts = withLimit(2);
        texts.update(request("a"), "a");
        assertThat(texts.lastAndRefresh(request("a"), () -> null)).isEmpty();
    }

    /** Paper refuses the tasks of a disabled UltiTools before the framework has closed its schedulers. */
    static Stream<RuntimeException> refusals() {
        return Stream.of(new RejectedExecutionException("unloaded"), new IllegalPluginAccessException("disabled"));
    }

    @ParameterizedTest
    @MethodSource("refusals")
    void aStoppedSchedulerGivesTheLastText(RuntimeException refusal) {
        PlaceholderTexts texts = withLimit(2);
        compute(texts, "a");
        doThrow(refusal).when(serverThread).run(any());
        assertThat(texts.lastAndRefresh(request("a"), () -> "new")).isEqualTo("a");
        assertThat(texts.lastAndRefresh(request("b"), () -> "new")).isEmpty();
    }

    @Test
    void manyThreadsAskWhileTheServerThreadComputes() {
        PlaceholderTexts texts = withLimit(50);
        CompletableFuture<?>[] threads = IntStream.range(0, 4).mapToObj(thread -> CompletableFuture.runAsync(() -> {
            for (int count = 0; count < 5_000; count++) {
                String name = "name" + count % 100;
                assertThat(texts.lastAndRefresh(request(name), () -> name)).isIn("", name);
            }
        })).toArray(CompletableFuture[]::new);
        CompletableFuture<Void> all = CompletableFuture.allOf(threads);
        while (!all.isDone()) {
            tick();
        }
        all.join();
        tick();
        compute(texts, "last");
        assertThat(texts.lastAndRefresh(request("last"), () -> null)).isEqualTo("last");
    }
}
