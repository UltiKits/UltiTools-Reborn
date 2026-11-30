# ULTI-TEST-INPROC-012 — External plugin shutdown failed

## What happened

MockBukkit propagated a shutdown failure, still reported the plugin enabled, or UltiTools still held its adapter after disable. UltiTools disconnects when it receives the plugin disable event; omitting `disconnect` alone is not what triggers this code.

## How to fix

Inspect the cause and make sure your plugin does not reconnect in `onDisable()`. Paper logs exceptions from `onDisable()` rather than propagating them to its caller; use `@UltiToolsServerTest` and `assertNoErrors()` to check real-server logs for those failures.

## Where to read

[External plugins](../testing/in-process.md#external-plugins).
