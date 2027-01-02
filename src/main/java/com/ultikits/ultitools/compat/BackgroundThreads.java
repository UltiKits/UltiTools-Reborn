package com.ultikits.ultitools.compat;

import java.util.concurrent.Executor;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.ForkJoinWorkerThread;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.jetbrains.annotations.ApiStatus;

/**
 * Threads for blocking work that a stopping server does not wait for. Before Java 24 a virtual thread that blocks
 * inside {@code synchronized} keeps its carrier thread, and there are only as many of those as processors: on a
 * one-processor machine a single one stops every virtual thread of every plugin. Those versions get platform threads.
 */
@ApiStatus.Internal
public final class BackgroundThreads {

    private static final boolean PINNING = Runtime.version().feature() < 24;
    /** Containers often limit the number of threads, so there is not one for each waiting task. */
    private static final int PLATFORM_THREADS = 32;
    private static final int WAITING_TASKS = 64;

    private BackgroundThreads() { }

    /** One thread for one task. Interrupting a platform thread does not end its socket reads. */
    public static Thread.Builder named(String name) {
        return named(name, PINNING);
    }

    static Thread.Builder named(String name, boolean pinning) {
        return pinning ? Thread.ofPlatform().daemon().name(name) : Thread.ofVirtual().name(name);
    }

    /**
     * Runs any number of tasks that block inside {@code synchronized}, like those of JavaMail. Platform threads take
     * them in turn, so a task must not wait for another one, except through its {@code CompletableFuture}.
     */
    public static Executor many(String prefix) {
        return many(prefix, PINNING);
    }

    static Executor many(String prefix, boolean pinning) {
        if (!pinning) {
            ThreadFactory threads = Thread.ofVirtual().name(prefix, 0).inheritInheritableThreadLocals(false).factory();
            return task -> threads.newThread(task).start();
        }
        var started = new AtomicLong();
        ForkJoinPool.ForkJoinWorkerThreadFactory threads = pool -> {
            var thread = new ForkJoinWorkerThread(null, pool, false) { };
            thread.setName(prefix + started.getAndIncrement());
            return thread;
        };
        // A task that waits for the future of another one must not hold the thread that one needs: while all threads
        // wait in that way, the pool adds one.
        var platform = new ForkJoinPool(PLATFORM_THREADS, threads, null, true, 0, Short.MAX_VALUE, 1, pool -> true,
                5, TimeUnit.SECONDS);
        return task -> platform.execute(() -> keepingClassLoader(task));
    }

    /**
     * Runs thousands of tasks at once, of which some may wait for anything. Before Java 24, up to 64 waiting tasks
     * have a platform thread, which ends after 5 idle seconds. Further ones wait on virtual threads, which is free
     * unless they hold a monitor: with more than 64 plus the number of processors of those, all waiting for the server
     * thread, that thread and they can still wait for each other.
     */
    public static Executor each(String name) {
        return each(name, PINNING);
    }

    static Executor each(String name, boolean pinning) {
        ThreadFactory virtual = Thread.ofVirtual().name(name).factory();
        if (!pinning) {
            return task -> virtual.newThread(task).start();
        }
        // Tasks come faster than they end, so one that finds no free thread waits for one before it goes without.
        var platform = new ThreadPoolExecutor(0, WAITING_TASKS, 5, TimeUnit.SECONDS, new SynchronousQueue<>(),
                named(name, true).factory(), (task, pool) -> virtual.newThread(() -> {
                    if (!handOver(task, pool)) {
                        task.run();
                    }
                }).start());
        return task -> platform.execute(() -> keepingClassLoader(task));
    }

    private static boolean handOver(Runnable task, ThreadPoolExecutor pool) {
        try {
            return pool.getQueue().offer(task, 1, TimeUnit.SECONDS);
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    /** The thread runs other tasks after this one. */
    private static void keepingClassLoader(Runnable task) {
        Thread thread = Thread.currentThread();
        ClassLoader loader = thread.getContextClassLoader();
        try {
            task.run();
        } finally {
            thread.setContextClassLoader(loader);
        }
    }
}
