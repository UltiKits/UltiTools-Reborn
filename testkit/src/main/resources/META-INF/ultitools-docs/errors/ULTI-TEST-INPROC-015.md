# ULTI-TEST-INPROC-015 — Could not prepare test configuration

## What happened

The test kit could not read the bundled default YAML or create a new YAML file
in the mock plugin data folder. An existing file is never overwritten by an override.

## How to fix

Check that the compiled module's resources contain valid YAML and that the test
process can write to its temporary directory. Do not pre-create the target file
or link the test directory to a real server's data.

## Where to read

See [Override a module setting](../testing/in-process.md#override-a-module-setting).
