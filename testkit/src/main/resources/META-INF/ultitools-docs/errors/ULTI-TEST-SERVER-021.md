# ULTI-TEST-SERVER-021: Additional dependency matches several JARs

## What happened

An `alsoInstall` coordinate matched more than one JAR on the test classpath. The test kit does not pick a version.

## How to fix

Keep just one matching artifact on the test classpath or supply the exact JAR path.

## Where to read

See [Real-server tests: alsoInstall](../server-tests.md#alsoinstall) for this version of the test kit.
