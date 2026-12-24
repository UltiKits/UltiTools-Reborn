# ULTI-TEST-INPROC-014 — Expected message rendered as its key

## What happened

`MessageAssertions.assertMessage(...)` rendered the expected message for the
player and got back only the plain namespaced key. This is the value returned
when no translation is found, even after catalogue fallback. Comparing two
copies of that value would not check the translation or its arguments. The
player's next message was not consumed. As of v7.10.0,
`CapturedLog.assertWarning(...)` and `assertError(...)` report the same problem
for a log line, rendered in the server's language.

## How to fix

Check the key, its namespace, and the owning plugin's bundled catalogue and locale fallbacks.
Use a translated template in `messages/<locale>.yml` rather than a value that
renders as the bare key. For a connected external plugin tested from a class
directory, put the catalogue in that directory alongside the compiled classes.

## Where to read

See [Assert a rendered message](../testing/in-process.md#assert-a-rendered-message)
and [Assert log output](../testing/in-process.md#assert-log-output).
