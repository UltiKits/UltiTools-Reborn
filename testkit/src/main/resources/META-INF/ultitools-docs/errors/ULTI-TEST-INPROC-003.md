# ULTI-TEST-INPROC-003 — In-process framework boot failed

## What happened

UltiTools could not prepare or complete startup on MockBukkit.

## How to fix

Check the cause and bootstrap log. Check each module’s root `plugin.yml`, compiled classes, bootstrap hook and declared API level.

## Where to read

See [In-process module testing](../testing/in-process.md).
