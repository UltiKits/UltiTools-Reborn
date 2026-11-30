# ULTI-TEST-SERVER-022: Unrecognisable additional dependency descriptor

## What happened

An `alsoInstall` entry resolved to a file, but the test kit could not recognise a root plugin descriptor.

## How to fix

Use the built runtime JAR, not a sources JAR or an ordinary library. The descriptor must declare a non-blank `name` and `main`.

## Where to read

See [Real-server tests: alsoInstall](../server-tests.md#alsoinstall) for this version of the test kit.
