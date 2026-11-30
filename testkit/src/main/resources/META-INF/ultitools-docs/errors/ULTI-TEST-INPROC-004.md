# ULTI-TEST-INPROC-004 — Bootstrap content requires real Paper

## What happened

A module declared bootstrap content, such as a data pack, that MockBukkit cannot install. The class is aborted, not passed. An early hook that declares no content does not trigger this abort.

## How to fix

Move the content-dependent check to `@UltiToolsServerTest` using the built module JAR.

## Where to read

See [In-process module testing](../testing/in-process.md).
