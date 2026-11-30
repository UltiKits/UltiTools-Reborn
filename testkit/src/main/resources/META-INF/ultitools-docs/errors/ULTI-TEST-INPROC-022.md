# ULTI-TEST-INPROC-022 — Replacement module is not listed

## What happened

The replacement targeted a module other than those listed in this test's `@UltiToolsTest` annotation.

## How to fix

Pass the listed module's main class to `replace`, or list the intended module in `@UltiToolsTest`. `externalPlugins` enables ordinary Paper plugins; it does not make their beans eligible for module replacement.

## Where to read

See [Replace a module bean](../testing/in-process.md#replace-a-module-bean).
