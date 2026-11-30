# ULTI-TEST-INPROC-007 — MockBukkit operation not implemented

## What happened

An unsupported MockBukkit operation that reaches JUnit aborts the test. If every
test aborts this way, the kit prints a class notice. The framework may catch the
exception in a command body: severe command error logs are counted in a separate
class notice, and do not turn those tests into aborts.

## How to fix

Use a supported operation or move the affected check to real Paper. Set
`-Dultitools.test.failOnSkip=true` to fail on aborts and on unsupported operations
logged by framework command bodies before the test ends. For asynchronous commands,
wait for command completion before returning. Scheduled-task bodies handle failures
separately and are not covered by the command log check: assert task completion or
its expected result explicitly.

## Where to read

See [In-process module testing](../testing/in-process.md).
