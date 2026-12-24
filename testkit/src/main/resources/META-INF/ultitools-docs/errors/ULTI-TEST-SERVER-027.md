# ULTI-TEST-SERVER-027: Additional JAR could not be downloaded

## What happened

An `alsoInstall` URL could not be downloaded, or the received bytes do not have the SHA-256 in the test. The test kit keeps no unverified bytes.

## How to fix

- **No connection or an HTTP error:** check the URL in a browser and the network access of the machine that runs the tests. After one successful download the JAR stays in `also-install` below the Paper cache directory (default `~/.cache/ultitools-testkit/paper/`), and later runs need no network for it. Keep that directory between CI runs, or use a JAR path to work offline.
- **A different SHA-256:** the file behind the URL changed, or the checksum was copied incorrectly. Find out which before you change the expected value. Prefer a URL that names one release.

`-Dultitools.test.paperDownloadIdleTimeoutSeconds=30` also limits the wait for these downloads.

## Where to read

See [Real-server tests: alsoInstall](../server-tests.md#alsoinstall) for this version of the test kit.
