# ULTI-TEST-SERVER-028: Unusable seed directory

## What happened

`seed` does not name an existing directory, or the directory contains something the test kit cannot use:

- a JAR directly in `plugins/`, `plugins/update/` or `plugins/UltiTools/plugins/`, which would be loaded next to the JAR under test or replace it;
- `.ultikits` at its root, where a server keeps its UltiCloud credentials and queued module changes. UltiTools would install a queued module before it loads the JAR under test;
- `console.log` or `results.jsonl` at its root, which the test kit writes itself;
- the test run directory, for example with `seed = "."`.

## How to fix

Give a path relative to the project directory, such as `src/test/resources/v1-server`. Keep only server data in it, and do not copy `.ultikits` from the old server. Install additional plugins and modules with `alsoInstall`.

## Where to read

See [Real-server tests: seed](../server-tests.md#seed) for this version of the test kit.
