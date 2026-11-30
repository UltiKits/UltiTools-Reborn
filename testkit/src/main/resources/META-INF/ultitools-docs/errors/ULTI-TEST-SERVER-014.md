# ULTI-TEST-SERVER-014: Command not registered

## What happened

Paper did not have the requested root label in its live command tree.

## How to fix

Pass the exact root label, including its namespace if you want the namespaced entry. Verify that the module loaded or the external plugin enabled and that its command registration was enabled.

## Where to read

See the `RealServer` Javadoc for this version of the test kit.
