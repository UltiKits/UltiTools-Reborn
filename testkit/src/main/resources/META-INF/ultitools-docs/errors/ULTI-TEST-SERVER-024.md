# ULTI-TEST-SERVER-024: Duplicate additional dependency

## What happened

An `alsoInstall` entry was repeated or referred to the same JAR as an earlier entry.

## How to fix

List the JAR once. Do not give both its Maven coordinate and its filename.

## Where to read

See [Real-server tests: alsoInstall](../server-tests.md#alsoinstall) for this version of the test kit.
