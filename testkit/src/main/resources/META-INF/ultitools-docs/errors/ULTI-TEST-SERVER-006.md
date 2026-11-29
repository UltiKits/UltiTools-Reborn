# ULTI-TEST-SERVER-006: Could not stage, run or capture the Paper process

Check that the JDK running the tests has a working `bin/java` and that the run directory is writable. If it exists, `console.log` in the run directory contains the combined Paper output. Each test run stages files in a fresh directory; the kit does not edit a server outside it.
