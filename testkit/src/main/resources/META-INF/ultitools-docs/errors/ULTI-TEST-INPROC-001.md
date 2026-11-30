# ULTI-TEST-INPROC-001 — Invalid in-process test configuration

## What happened

A missing or duplicate module, an already active Bukkit server, a shadowed registry mapping,
or a module loaded from a JAR prevents an isolated start.

## How to fix

List at least one distinct compiled module class in `@UltiToolsTest` and use
`@UltiToolsServerTest` when a module must be loaded from a JAR; list each dependency
JAR there in `alsoInstall`, for example
`@UltiToolsServerTest(alsoInstall = "com.example:other-module")`. Do not start a
Bukkit server yourself in the test class. Declare `ultitools-testkit` before any
direct MockBukkit dependency, or remove that dependency, so the kit’s mapping wins.

## Where to read

See [In-process module testing](../testing/in-process.md).
