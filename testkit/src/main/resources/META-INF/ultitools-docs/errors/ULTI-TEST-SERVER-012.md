# ULTI-TEST-SERVER-012: Could not write the real-server test report

Check permissions and disk space under `target/ultitools-server/` in the module project. `results.jsonl` contains test results and a separate lifecycle record for startup or shutdown issues and class-level skips. Maven Failsafe still writes its usual JUnit report.
