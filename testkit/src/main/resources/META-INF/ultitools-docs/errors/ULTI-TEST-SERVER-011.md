# ULTI-TEST-SERVER-011: Could not verify that all owned processes stopped

Check the process IDs in the diagnostic before rerunning. If any owned test process is still running, terminate that specific process. The kit can guard normal JVM shutdown but cannot run cleanup hooks if the operating system kills the test JVM without allowing shutdown.
