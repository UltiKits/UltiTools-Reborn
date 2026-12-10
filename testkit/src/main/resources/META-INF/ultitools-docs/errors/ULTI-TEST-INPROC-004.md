# ULTI-TEST-INPROC-004 — Bootstrap content requires real Paper

## What happened

A module declared bootstrap content, such as a data pack, that MockBukkit cannot install. The class is aborted, not passed. An early hook that declares no content does not trigger this abort.

No test method in the class runs. Test runners may display the individual tests
as skipped under the aborted class. `ultitools.test.failOnSkip` does not turn
this class abort into a failure.

## How to fix

Move the content-dependent check to `@UltiToolsServerTest` using the built module JAR.

## Where to read

See [In-process testing](../testing/in-process.md).
