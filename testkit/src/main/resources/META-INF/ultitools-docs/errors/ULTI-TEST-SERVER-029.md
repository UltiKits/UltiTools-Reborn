# ULTI-TEST-SERVER-029: The test server is stopped, or already running

## What happened

The test used or stopped a server that it had already stopped, or called `start()` while the server was running. If
the last `start()` or `restart()` failed, that failure is the cause of this one; fix it first.

## How to fix

Call `start()` before the next command, player or state assertion, also at the end of a test: all tests of a class
share one server. Only `assertNoErrors()`, `directory()` and `consoleLog()` work while it is stopped.

## Where to read

See [Real-server tests: Restart the server](../server-tests.md#restart-the-server) for this version of the test kit.
