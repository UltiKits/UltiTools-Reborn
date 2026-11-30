# ULTI-TEST-INPROC-013 — Tick advancement cannot verify this schedule

## What happened

`TestTime.advanceTicksFor(ticks, annotation)` or
`TestTime.advanceTicksAndAwait(ticks, annotation, completion, timeout)` was asked
to advance a literal `async = true` `@Scheduled` method. Paper measures these delays and periods in wall-clock
time. MockBukkit can approximate those delays with ticks, but that does not
verify the same timing contract. The schedule-aware helper did not advance any
ticks. The raw helpers (`advanceTicks`, `advance` and `advanceTicksAndAwait`
without an annotation) do not check the schedule and cannot verify wall-clock
timing.

## How to fix

Use tick advancement for synchronous schedules and for the tick-based trigger
of a config-bound task. If a tick trigger submits async work, signal completion
from the work under test and wait for that signal. To verify actual wall-clock
cadence, test on Paper instead of advancing MockBukkit ticks.

## Where to read

See [Advance server ticks](../testing/in-process.md#advance-server-ticks).
