# ULTI-TEST-INPROC-007 — MockBukkit operation not implemented

## What happened

MockBukkit aborts on unsupported operations. When all tests abort for this reason the test kit prints a class notice.

## How to fix

Use a supported operation or move the affected check to real Paper. Set `-Dultitools.test.failOnSkip=true` to fail rather than abort on unsupported MockBukkit operations.

## Where to read

See [In-process module testing](../testing/in-process.md).
