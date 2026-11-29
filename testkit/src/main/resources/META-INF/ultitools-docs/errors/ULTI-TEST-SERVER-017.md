# ULTI-TEST-SERVER-017: Console command could not be dispatched

## What happened

Paper did not accept the console command, or the command threw while dispatching.

## How to fix

Use an exact command label and valid arguments. `console` returns synchronous plain-text feedback to Paper's privileged feedback sender; a command that requires the physical stdin console instance is outside this API's scope. Inspect `console.log` for the server-side cause.

## Where to read

See the `RealServer` Javadoc for this version of the test kit.
