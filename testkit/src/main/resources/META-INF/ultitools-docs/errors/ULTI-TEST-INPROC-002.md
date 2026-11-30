# ULTI-TEST-INPROC-002 — Incompatible test kit and API

## What happened

The loaded version is missing, unreadable, or on a different major.minor line. Patch and snapshot variants on the same line are accepted.

## How to fix

Use an `ultitools-testkit` version on the major.minor line printed for `UltiTools-API`. Check the test dependency tree for conflicting versions.

## Where to read

See [In-process module testing](../testing/in-process.md).
