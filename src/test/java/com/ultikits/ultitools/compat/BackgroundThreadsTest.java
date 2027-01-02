package com.ultikits.ultitools.compat;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Both kinds of thread are tested on every Java version; {@code true} is what Java 21 to 23 get. */
@DisplayName("background threads: virtual where blocking is cheap, else a few platform threads")
class BackgroundThreadsTest {

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void oneThreadForOneTask(boolean pinning) throws Exception {
        var ran = new CompletableFuture<Thread>();
        Thread thread = BackgroundThreads.named("one", pinning).start(() -> ran.complete(Thread.currentThread()));
        assertThat(ran.get(10, TimeUnit.SECONDS)).isSameAs(thread);
        assertThat(thread.getName()).isEqualTo("one");
        assertThat(thread.isVirtual()).isNotEqualTo(pinning);
        assertThat(thread.isDaemon()).as("a stopping server does not wait for it").isTrue();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void threadsOfManyTasks(boolean pinning) throws Exception {
        var local = new InheritableThreadLocal<String>();
        local.set("the caller's");
        var ran = new CompletableFuture<Thread>();
        var seen = new CompletableFuture<String>();
        BackgroundThreads.many("work-", pinning).execute(() -> {
            seen.complete(String.valueOf(local.get()));
            ran.complete(Thread.currentThread());
        });
        assertThat(ran.get(10, TimeUnit.SECONDS).getName()).startsWith("work-");
        assertThat(ran.get().isVirtual()).isNotEqualTo(pinning);
        assertThat(ran.get().isDaemon()).as("a stopping server does not wait for it").isTrue();
        assertThat(ran.get().getContextClassLoader()).isSameAs(ClassLoader.getSystemClassLoader());
        assertThat(seen.get(10, TimeUnit.SECONDS)).isEqualTo("null");
    }

    /** What a callback does that sends another email and waits for it. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void tasksCanWaitForOtherTasks(boolean pinning) throws Exception {
        var executor = BackgroundThreads.many("waiting-", pinning);
        var everyoneWaits = new CountDownLatch(100);
        List<CompletableFuture<Integer>> outer = IntStream.range(0, 100).mapToObj(i -> CompletableFuture.supplyAsync(
                () -> CompletableFuture.supplyAsync(() -> i, executor).join(), executor)
                .whenComplete((done, failure) -> everyoneWaits.countDown())).toList();
        assertThat(everyoneWaits.await(20, TimeUnit.SECONDS)).as("no task waits for a thread forever").isTrue();
        assertThat(outer).extracting(CompletableFuture::join).containsExactlyElementsOf(IntStream.range(0, 100).boxed().toList());
    }

    /** A virtual thread ends with its task. A platform thread runs the next one. */
    @Test
    void theNextTaskDoesNotGetTheClassLoaderOfTheLast() throws Exception {
        var ran = new CompletableFuture<Thread>();
        BackgroundThreads.many("loader-", true).execute(() -> {
            Thread.currentThread().setContextClassLoader(new ClassLoader() { });
            ran.complete(Thread.currentThread());
        });
        Thread thread = ran.get(10, TimeUnit.SECONDS);
        for (int i = 0; i < 100 && !ClassLoader.getSystemClassLoader().equals(thread.getContextClassLoader()); i++) {
            Thread.sleep(20);
        }
        assertThat(thread.getContextClassLoader()).isSameAs(ClassLoader.getSystemClassLoader());
    }

    @Test
    void fewPlatformThreadsForManyBlockedTasks() throws Exception {
        var executor = BackgroundThreads.many("blocked-", true);
        var release = new CountDownLatch(1);
        var twoBlocked = new CountDownLatch(2);
        var done = new CountDownLatch(500);
        for (int i = 0; i < 500; i++) {
            executor.execute(() -> {
                twoBlocked.countDown();
                awaitQuietly(release);
                done.countDown();
            });
        }
        assertThat(twoBlocked.await(10, TimeUnit.SECONDS)).as("two tasks have a thread").isTrue();
        Thread.sleep(200); // Time for a pool without a limit to start more than 32.
        assertThat(Thread.getAllStackTraces().keySet()).extracting(Thread::getName)
                .filteredOn(name -> name.startsWith("blocked-")).hasSizeBetween(2, 32).doesNotHaveDuplicates();
        release.countDown();
        assertThat(done.await(20, TimeUnit.SECONDS)).isTrue();
    }

    /** Thousands of tasks come at once, and a few of them wait while they hold a monitor. */
    @Test
    void tasksThatHoldMonitorsGetPlatformThreads() throws Exception {
        var executor = BackgroundThreads.each("each", true);
        var release = new CountDownLatch(1);
        var holders = new CopyOnWriteArrayList<Thread>();
        var holding = new CountDownLatch(60);
        var others = new CountDownLatch(3_000);
        for (int i = 0; i < 3_000; i++) {
            if (i % 50 == 0) {
                executor.execute(() -> {
                    holders.add(Thread.currentThread());
                    synchronized (new Object()) {
                        holding.countDown();
                        awaitQuietly(release);
                    }
                });
            }
            executor.execute(others::countDown);
        }
        boolean ended = others.await(10, TimeUnit.SECONDS);
        boolean allHold = holding.await(10, TimeUnit.SECONDS);
        release.countDown();
        assertThat(ended).as("the other tasks end").isTrue();
        assertThat(allHold).as("every task that holds a monitor has started").isTrue();
        assertThat(holders).hasSize(60).noneMatch(Thread::isVirtual).allMatch(Thread::isDaemon);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void moreTasksThanThreadsCanWait(boolean pinning) throws Exception {
        var executor = BackgroundThreads.each("waits " + pinning, pinning);
        var release = new CountDownLatch(1);
        var waiting = new CountDownLatch(500);
        for (int i = 0; i < 500; i++) {
            executor.execute(() -> {
                waiting.countDown();
                awaitQuietly(release);
            });
        }
        var last = new CompletableFuture<String>();
        executor.execute(() -> last.complete(Thread.currentThread().getName()));
        assertThat(last.get(10, TimeUnit.SECONDS)).isEqualTo("waits " + pinning);
        assertThat(waiting.await(10, TimeUnit.SECONDS)).isTrue();
        assertThat(platformThreads("waits " + pinning)).isLessThanOrEqualTo(64);
        release.countDown();
        for (int i = 0; i < 200 && platformThreads("waits " + pinning) > 0; i++) {
            Thread.sleep(50);
        }
        assertThat(platformThreads("waits " + pinning)).as("threads that nobody needs any more end").isZero();
    }

    private static long platformThreads(String name) {
        return Thread.getAllStackTraces().keySet().stream().filter(thread -> thread.getName().equals(name)).count();
    }

    private static void awaitQuietly(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
        }
    }
}
