# ULTI-TEST-SERVER-020: Additional dependency not found

## What happened

An `alsoInstall` entry did not identify an existing JAR on disk or a matching test classpath JAR.

## How to fix

For a Maven artifact, declare it as a `test` or `provided` dependency and use `groupId:artifactId` without a version or classifier. Otherwise, give the existing JAR path relative to the project directory. Use `/` as the path separator on all platforms; backslashes are accepted only on Windows.

## Where to read

See [Real-server tests: alsoInstall](../server-tests.md#alsoinstall) for this version of the test kit.
