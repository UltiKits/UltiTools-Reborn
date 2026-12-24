package com.ultikits.ultitools.scheduling;

import java.time.Duration;
import java.util.Collection;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.stream.Collectors;

/**
 * A repeating task that announces itself: it counts an interval down, reports the chosen remaining times,
 * runs the task at zero and starts over.
 *
 * <pre>{@code
 * Countdown cleanup = Countdown.start(scheduler.global(), Duration.ofMinutes(10),
 *         List.of(Duration.ofSeconds(60), Duration.ofSeconds(30), Duration.ofSeconds(10)),
 *         left -> warn(left.toSeconds()), this::cleanUp);
 *
 * cleanup.remaining(); // for a status command or placeholder
 * cleanup.restart();   // after a manual run
 * }</pre>
 *
 * <p>The countdown moves once per second. On a tick context a second is 20 ticks, so it stretches when
 * the server lags, like every other delay there. On an entity context, seconds in which the entity is
 * unavailable are not counted. On the async context, a callback that runs for longer than a second can
 * hold the count until it returns, so hand long work to another task.
 *
 * <p>A failure in either callback is logged by the scheduler with the owner's name and does not stop
 * the countdown. Configuration reloads do not affect a countdown: to apply changed times, cancel it and
 * start another. Unloading the module or disconnecting the external plugin that owns the scheduler ends
 * it. Works with the injected {@link Scheduler} of a module and of a connected external plugin alike.
 * The methods of a started countdown may be called from any thread.
 *
 * @since 7.10.0
 */
public final class Countdown {
    private static final Duration SECOND = Duration.ofSeconds(1);

    private final long interval;
    private final Set<Long> reminders;
    private final Consumer<? super Duration> onReminder;
    private final Runnable onZero;
    private final AtomicLong remaining;
    private final TaskHandle handle;

    private Countdown(TaskContext context, long interval, Set<Long> reminders,
            Consumer<? super Duration> onReminder, Runnable onZero) {
        this.interval = interval;
        this.reminders = reminders;
        this.onReminder = onReminder;
        this.onZero = onZero;
        this.remaining = new AtomicLong(interval);
        this.handle = context.runRepeating(SECOND, SECOND, ignored -> second());
    }

    /**
     * Starts counting down from the full interval.
     *
     * <p>Reminders may be in any order. One that is not shorter than the interval is skipped, so a
     * default list of reminders also works with a short interval chosen by a server owner.
     *
     * @param interval the time between two runs of {@code onZero}
     * @param reminders the remaining times to report
     * @param onReminder receives the remaining time each time one of the reminders is reached
     * @param onZero the task to announce; the next countdown has already begun when it runs
     * @throws IllegalArgumentException if the interval or a reminder is not a positive number of whole
     *         seconds
     * @throws java.util.concurrent.RejectedExecutionException if the owner is unloaded
     */
    public static Countdown start(TaskContext context, Duration interval, Collection<Duration> reminders,
            Consumer<? super Duration> onReminder, Runnable onZero) {
        Objects.requireNonNull(context, "context");
        Objects.requireNonNull(onReminder, "onReminder");
        Objects.requireNonNull(onZero, "onZero");
        return new Countdown(context, wholeSeconds(interval, "interval"), reminders.stream()
                .map(reminder -> wholeSeconds(reminder, "reminder")).collect(Collectors.toUnmodifiableSet()),
                onReminder, onZero);
    }

    private static long wholeSeconds(Duration duration, String name) {
        Objects.requireNonNull(duration, name);
        if (duration.getSeconds() < 1 || duration.getNano() != 0) {
            throw new IllegalArgumentException(name + " must be a positive number of whole seconds: " + duration);
        }
        return duration.getSeconds();
    }

    private void second() {
        long left = remaining.updateAndGet(before -> before == 1 ? interval : before - 1);
        // Counting down never yields the full interval, so that value means zero was reached.
        if (left == interval) {
            onZero.run();
        } else if (reminders.contains(left)) {
            onReminder.accept(Duration.ofSeconds(left));
        }
    }

    /**
     * Returns the time left until the next run, in whole seconds from one second to the full interval.
     * Keeps its last value once the countdown has ended.
     */
    public Duration remaining() {
        return Duration.ofSeconds(remaining.get());
    }

    /**
     * Starts over from the full interval without running the task, for example after a manual run. The
     * second in progress counts, so the next run comes up to one second early. Reminders are reported
     * again. An ended countdown does not start again.
     */
    public void restart() {
        remaining.set(interval);
    }

    /** Returns whether the countdown has not been cancelled or ended with its owner or entity. */
    public boolean isRunning() {
        TaskState state = handle.state();
        return state == TaskState.SCHEDULED || state == TaskState.RUNNING;
    }

    /**
     * Ends the countdown for good. A callback in progress is not interrupted.
     *
     * @return {@code true} only for the call that ended it
     */
    public boolean cancel() {
        return handle.cancel();
    }
}
