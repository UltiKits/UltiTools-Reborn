# ULTI-TEST-INPROC-020 — Duplicate bean replacement

## What happened

Two calls to `BeanOverrides.replace` used the same module class and dependency type. No replacement wins by declaration order.

## How to fix

Keep a single replacement for that pair. Check both the test class and its inherited configuration methods.

## Where to read

See [Replace a module bean](../testing/in-process.md#replace-a-module-bean).
