# ULTI-TEST-INPROC-006 — Test field injection failed

## What happened

An `@Autowired` field had no required bean, resolved to different beans in different modules, or could not be assigned.

## How to fix

Use a writable instance field whose type resolves to one bean in the listed modules. Use `@Autowired(required = false)` only when absence is expected.

## Where to read

See [In-process module testing](../testing/in-process.md).
