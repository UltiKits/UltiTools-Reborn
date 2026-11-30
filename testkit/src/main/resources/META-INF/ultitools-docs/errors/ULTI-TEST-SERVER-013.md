# ULTI-TEST-SERVER-013: Module not loaded

## What happened

UltiTools did not list the requested module in its loaded-module registry.

## How to fix

Pass the exact `name` from the staged module JAR's `plugin.yml`. Inspect `console.log` for admission, dependency, and enable failures. For a standalone Paper plugin use [the external plugin assertion](ULTI-TEST-SERVER-019.md) instead.

## Where to read

See the `RealServer` Javadoc for this version of the test kit.
