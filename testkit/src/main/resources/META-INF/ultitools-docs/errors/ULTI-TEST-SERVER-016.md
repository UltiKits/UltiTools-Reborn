# ULTI-TEST-SERVER-016: Test probe did not answer

## What happened

The built-in probe returned an invalid or rejected state response, its reply timed out, or the server console closed.

## How to fix

Check `console.log` to confirm `UltiToolsTestProbe` loaded, UltiTools enabled, and Paper did not crash or stall. Keep the generated probe JAR in the isolated test run; it is not a plugin to deploy separately.

## Where to read

See the `RealServer` Javadoc for this version of the test kit.
