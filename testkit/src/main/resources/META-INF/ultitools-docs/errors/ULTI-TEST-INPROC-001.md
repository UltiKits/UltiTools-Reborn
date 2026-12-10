# ULTI-TEST-INPROC-001 — Invalid in-process test configuration

## What happened

An empty module and external plugin list, a duplicate class, an already active Bukkit server, a shadowed registry mapping,
or a module loaded from a JAR prevents an isolated start.

Depending on a published UltiTools module JAR is a permanent limitation of
`@UltiToolsTest`. The in-process layer uses one class loader. It does not exercise
production JAR admission, isolated module class loaders, dependency ordering, or
shutdown ordering. Accepting a module from a dependency JAR here could make a
test pass even though Paper behaves differently.

## How to fix

In `@UltiToolsTest`, list at least one compiled module or external plugin class,
and do not list the same class twice. Use
`@UltiToolsServerTest` when a module must be loaded from a JAR; list each dependency
JAR there in `alsoInstall`, for example
`@UltiToolsServerTest(alsoInstall = "com.example:other-module")`. Do not start a
Bukkit server yourself in the test class. Declare `ultitools-testkit` before any
direct MockBukkit dependency, or remove that dependency, so the kit’s mapping wins.

## Where to read

See [In-process testing](../testing/in-process.md).
