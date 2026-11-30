# ULTI-TEST-INPROC-008 — In-process server cleanup failed

## What happened

The test kit could not fully shut down and reset the in-process server.

## How to fix

Check the cause and associated logs for failures in plugin shutdown or MockBukkit cleanup. Fix the reported shutdown problem before retrying.

## Where to read

See [In-process module testing](../testing/in-process.md).
