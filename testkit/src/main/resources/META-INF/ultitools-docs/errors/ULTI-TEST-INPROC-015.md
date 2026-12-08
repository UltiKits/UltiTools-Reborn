# ULTI-TEST-INPROC-015 — Configuration override target not found or ambiguous

## What happened

The override does not select one setting on a module listed in `@UltiToolsTest`,
or another override already covers the same setting.
An unlisted module targeted by a bean replacement has a separate [error 022](ULTI-TEST-INPROC-022.md).

## How to fix

Choose either a `file` and a dotted key present in its bundled defaults, or an
`entity` and a key declared by its `@ConfigEntry` fields. Use module-relative paths
and remove any duplicate or overlapping overrides.

## Where to read

See [Override a module setting](../testing/in-process.md#override-a-module-setting).
