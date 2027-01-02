# ULTI-TEST-SERVER-008: Paper exited unexpectedly

Check the exit code in the diagnostic and read `console.log` in the test run directory. Verify that the deployed framework and project artifacts target the pinned Paper build. A process that exits before the readiness line or before the test kit requests shutdown is not considered successful, even if its exit code was zero.

There is one exception. Some servers write their configuration on the first start in a new directory and exit with code zero before they create `logs`. The test kit then starts the server once more. This error means that the second start failed too; `console.log` holds the output of both.
