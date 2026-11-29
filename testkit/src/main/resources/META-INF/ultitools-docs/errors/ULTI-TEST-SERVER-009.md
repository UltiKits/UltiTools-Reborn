# ULTI-TEST-SERVER-009: Paper did not stop within the shutdown timeout

The test kit sends `stop` to stdin and then terminates a process that does not exit. Read `console.log` for shutdown work that is blocked. Increase `@UltiToolsServerTest(shutdownTimeoutSeconds = …)` only if shutdown needs extra time and is making progress.
