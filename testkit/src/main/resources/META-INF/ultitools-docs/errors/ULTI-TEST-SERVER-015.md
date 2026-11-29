# ULTI-TEST-SERVER-015: Unexpected server log errors

## What happened

The test found a SEVERE/ERROR entry or Java exception stack trace before the assertion's log barrier.

## How to fix

Open `console.log` and fix the cause. If a diagnostic is expected, allow a narrow case-sensitive literal substring of its opening line with `@UltiToolsServerTest(allowedErrors = ...)` or `assertNoErrors(...)`. The match permits that event and its attached stack trace, not other events.

## Where to read

See the `RealServer` Javadoc for this version of the test kit.
