# ULTI-TEST-SERVER-020: Additional dependency not found

## What happened

An `alsoInstall` entry did not identify an existing JAR on disk or a matching test classpath JAR, or its URL does not have the required form.

## How to fix

For a Maven artifact, declare it as a `test` or `provided` dependency and use `groupId:artifactId` without a version or classifier. Otherwise, give the existing JAR path relative to the project directory. Use `/` as the path separator on all platforms; backslashes are accepted only on Windows.

For a JAR that is only available for download, use `https://host/plugin.jar#sha256=<64 hex digits>`. The SHA-256 is required, and the URL must not contain credentials.

## Where to read

See [Real-server tests: alsoInstall](../server-tests.md#alsoinstall) for this version of the test kit.
