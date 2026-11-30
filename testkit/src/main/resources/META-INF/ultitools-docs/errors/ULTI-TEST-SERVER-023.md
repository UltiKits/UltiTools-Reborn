# ULTI-TEST-SERVER-023: Additional dependency is already staged

## What happened

An `alsoInstall` entry resolved to the same file as the project JAR or the UltiTools-API JAR.

## How to fix

Remove the entry. The test kit stages these two JARs automatically.

## Where to read

See [Real-server tests: alsoInstall](../server-tests.md#alsoinstall) for this version of the test kit.
