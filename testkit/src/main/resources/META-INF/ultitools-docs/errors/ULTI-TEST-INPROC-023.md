# ULTI-TEST-INPROC-023 — No table to break

## What happened

`StorageFaults.on(...)` did not find a SQLite table for the entity. Either no listed module or connected external plugin owns the entity, or it is not stored in SQLite.

## How to fix

Pass an entity that a plugin listed in `@UltiToolsTest` owns. If the cause is ULTI-3010, register the entity as that error describes.

## Where to read

See [Make storage fail](../testing/in-process.md#make-storage-fail).
