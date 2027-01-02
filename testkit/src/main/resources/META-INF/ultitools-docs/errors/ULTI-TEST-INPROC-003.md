# ULTI-TEST-INPROC-003 — In-process framework boot failed

## What happened

UltiTools could not prepare or complete startup on MockBukkit.

## How to fix

Check the cause and bootstrap log. Check each module’s root `plugin.yml`, compiled classes, bootstrap hook and declared API level.
In-process boot supports compiled class directories only. If a required module is available as a JAR rather than a class directory, use `@UltiToolsServerTest` and list it in `alsoInstall` (configuration error 001).

## Where to read

See [In-process testing](../testing/in-process.md).

If the cause is `IncompatiblePaperVersionException`, your project uses another Paper API than the simulated server. See "Compile against an older Paper API" in `testing/in-process.md`.
