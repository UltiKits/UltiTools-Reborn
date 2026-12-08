# ULTI-TEST-INPROC-008 — In-process server cleanup failed

## What happened

The test kit could not fully shut down and reset the in-process server, or could not confirm that MockBukkit removed its temporary server root. The latter is a warning and does not by itself fail the test.

## How to fix

Check the cause and associated logs for failures in plugin shutdown or MockBukkit cleanup. If the warning names a directory that remains after shutdown, check its permissions and remove it once no test is using it.

## Where to read

See [In-process testing](../testing/in-process.md).
