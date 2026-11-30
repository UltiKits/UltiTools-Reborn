# ULTI-TEST-INPROC-021 — Incompatible bean replacement instance

## What happened

The requested type or stand-in was null, or the stand-in was not an instance of that type.

## How to fix

Use a concrete instance, stub or mock assignable to the dependency type. Pass a parameterized `Class<T>` so Java can catch mismatches before the test runs.

## Where to read

See [Replace a module bean](../testing/in-process.md#replace-a-module-bean).
