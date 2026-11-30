# ULTI-TEST-INPROC-014 — Expected message rendered as its key

## What happened

`MessageAssertions.assertMessage(...)` rendered the expected message for the
player and got back only the plain namespaced key. This is the value returned
when no translation is found, even after catalogue fallback. Comparing two
copies of that value would not check the translation or its arguments. The
player's next message was not consumed.

## How to fix

Check the key, its namespace, and the translations in the owning plugin's
`messages/<locale>.yml` files. Use a translated template rather than a value
that renders as the bare key. If this is a connected external plugin, its
bundled catalogue is not yet loaded in-process. Verify its translations with
`@UltiToolsServerTest` until [issue #1098](https://github.com/UltiKits/UltiTools-Reborn/issues/1098)
is resolved.

## Where to read

See [Assert a rendered message](../testing/in-process.md#assert-a-rendered-message).
