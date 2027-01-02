package com.ultikits.ultitools.compat;

import java.util.concurrent.Executor;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.jetbrains.annotations.ApiStatus;

/**
 * Threads for blocking work that a stopping server does not wait for. Before Java 24 a virtual thread that blocks
 * inside {@code synchronized} keeps its carrier thread, and there are only as many of those as processors: on a
 * one-processor machine a single one stops every virtual thread of every plugin. Those versions get platform threads.
 */
@ApiStatus.Internal
public final class BackgroundThreads {

    private static final boolean PINNING = Runtime.version().feature() < 24;
    /** Containers often limit the number of threads, so there is never one for each waiting task. */
    private static final int MOST_PLATFORM_THREADS = 32;

    private BackgroundThreads() { }

    /** One thread for one task. Interrupting a platform thread does not end its socket reads. */
    public static Thread.Builder named(String name) {
        return named(name, PINNING);
    }

    static Thread.Builder named(String name, boolean pinning) {
        return pinning ? Thread.ofPlatform().daemon().name(name) : Thread.ofVirtual().name(name);
    }

    /** Runs any number of tasks that may wait for a long time. Platform threads take them in turn. */
    public static Executor many(String prefix) {
        return many(prefix, PINNING);
    }

    static Executor many(String prefix, boolean pinning) {
        if (!pinning) {
            ThreadFactory threads = Thread.ofVirtual().name(prefix, 0).inheritInheritableThreadLocals(false).factory();
            return task -> threads.newThread(task).start();
        }
        var pool = new ThreadPoolExecutor(MOST_PLATFORM_THREADS, MOST_PLATFORM_THREADS, 5, TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(),
                Thread.ofPlatform().daemon().name(prefix, 0).inheritInheritableThreadLocals(false).factory());
        pool.allowCoreThreadTimeOut(true);
        return pool;
    }
}
