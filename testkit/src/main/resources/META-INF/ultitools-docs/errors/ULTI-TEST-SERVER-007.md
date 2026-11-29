# ULTI-TEST-SERVER-007: Paper did not declare readiness within the timeout

Read `console.log` in the test run directory and check for startup errors or slow Paper library downloads. Increase `@UltiToolsServerTest(startupTimeoutSeconds = …)` only if the server is still making progress. The timed-out process is terminated.
