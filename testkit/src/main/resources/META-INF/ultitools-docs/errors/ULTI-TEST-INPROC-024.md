# ULTI-TEST-INPROC-024 — Planned storage failure did not happen

## What happened

The test planned a failure with `StorageFaults`, but no matching write ran before the test method (or the last `@AfterAll` method) ended. The message lists each unused plan. Without this error the test would pass without ever seeing the failure.

## How to fix

- Check that the code under test writes to that entity's table, and with that kind of write.
- If it writes on another thread, wait for that work before the test ends.
- `applyThenFailWith` on `insert()`, `update()` or `delete()` waits for a write outside a transaction. Use `commit().applyThenFailWith(...)` for `@Transactional` methods, `DataOperator.transaction` and `writeTransaction`, `insertAll`, `updateAll` and `Query.delete`.
- `commit()` needs a transaction that writes to the table after the failure was planned. A single write outside a transaction has no commit.

## Where to read

See [Make storage fail](../testing/in-process.md#make-storage-fail).
