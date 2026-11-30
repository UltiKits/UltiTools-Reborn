# ULTI-TEST-INPROC-001 — Invalid in-process test configuration

## What happened

No module, duplicate modules, or an already active Bukkit server prevents an isolated start.

## How to fix

List distinct module classes in `@UltiToolsTest` in dependency order. Do not start MockBukkit or a different Bukkit server yourself in this test class.

## Where to read

See [In-process module testing](../testing/in-process.md).
