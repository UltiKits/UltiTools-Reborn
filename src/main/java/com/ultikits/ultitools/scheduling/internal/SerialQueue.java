package com.ultikits.ultitools.scheduling.internal;

import com.ultikits.ultitools.scheduling.TaskState;
import java.util.ArrayDeque;
import java.util.Queue;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.Consumer;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

/**
 * One owner's named queue. Tasks run one at a time, in the order they joined, on a daemon thread
 * that exists only while the queue has work.
 *
 * <p>The thread is not Paper's: Paper refuses async tasks of a disabled plugin, and UltiTools is
 * already disabled while a server stop unloads modules. It is not a ThreadPoolExecutor with an idle
 * timeout either: when its worker times out just as a task is queued, the next task can start first.
 */
@ApiStatus.Internal
final class SerialQueue {
    private final String owner;
    private final String name;
    private final Consumer<Thread> starter;
    /** Guarded by this, like the two fields below. */
    private final Queue<Entry> waiting = new ArrayDeque<>();
    /** Null exactly when nothing is waiting or running. */
    private @Nullable Thread worker;
    private boolean closed;

    SerialQueue(String owner, String name, Consumer<Thread> starter) {
        this.owner = owner;
        this.name = name;
        this.starter = starter;
    }

    synchronized void checkOpen() {
        if (closed) {
            throw new RejectedExecutionException("Queue '" + name + "' no longer accepts work, owner unloading: " + owner);
        }
    }

    synchronized void add(TaskRecord task, Runnable body) {
        checkOpen();
        if (worker == null) {
            Thread thread = new Thread(this::runWaiting, "UltiTools-serial-" + owner + "-" + name);
            thread.setDaemon(true);
            // Blocks on this monitor until the task below is queued. If it cannot start, nothing was queued.
            starter.accept(thread);
            worker = thread;
        }
        waiting.add(new Entry(task, body));
    }

    synchronized boolean isCurrentThread() {
        return Thread.currentThread().equals(worker);
    }

    synchronized void close() {
        closed = true;
    }

    /** Waits until every accepted task has finished, the allowance is used up or the caller is interrupted. */
    synchronized void awaitIdle(UnloadWait wait) {
        try {
            while (worker != null && wait.await(this)) {
                // Woken by the worker's end, by the allowance's end or spuriously.
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    /** Drops what has not started and reports the lost work once; retiring the owner cancels its records. */
    synchronized void discard(Logger logger) {
        if (worker == null) {
            return;
        }
        long dropped = waiting.stream().filter(entry -> entry.task.state() == TaskState.SCHEDULED).count();
        waiting.clear();
        logger.log(Level.WARNING, "[UltiTools-API] Ordered background work of " + owner
                + " did not finish before unload: queue '" + name + "' dropped " + dropped
                + " task(s) that had not started; 1 running task was not waited for any longer");
    }

    private void runWaiting() {
        for (Entry entry = next(); entry != null; entry = next()) {
            try {
                entry.body.run();
            } catch (RuntimeException | Error failure) {
                // The record handles task failures; this is a failure to report one, such as a broken log handler.
                reportUncaught(failure);
            }
            // One task's interrupt must not reach the next task.
            Thread.interrupted();
        }
    }

    private static void reportUncaught(Throwable failure) {
        Thread current = Thread.currentThread();
        try {
            current.getUncaughtExceptionHandler().uncaughtException(current, failure);
        } catch (RuntimeException | Error ignored) {
            // As in Thread itself, a handler's own failure is ignored; the tasks behind this one must still run.
        }
    }

    private synchronized @Nullable Entry next() {
        Entry entry = waiting.poll();
        if (entry == null) {
            worker = null;
            notifyAll();
        }
        return entry;
    }

    private record Entry(TaskRecord task, Runnable body) { }
}
