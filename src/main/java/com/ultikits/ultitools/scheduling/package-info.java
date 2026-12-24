/**
 * Thread-affine scheduling for UltiTools 7, shaped after Paper's global, region, entity and
 * async schedulers so call sites remain correct if Folia support is declared later.
 * Services are injected per module; all types are non-null by default.
 *
 * <p>Three helpers build on {@link com.ultikits.ultitools.scheduling.TaskContext}:
 * {@link com.ultikits.ultitools.scheduling.BatchRun} spreads a long list over ticks,
 * {@link com.ultikits.ultitools.scheduling.Countdown} repeats a task with reminders before each run, and
 * {@link com.ultikits.ultitools.scheduling.RetryingTask} retries background work with growing delays.
 */
@org.jetbrains.annotations.NotNullByDefault
package com.ultikits.ultitools.scheduling;
