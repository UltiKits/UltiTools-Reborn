# ULTI-TEST-SERVER-019: External plugin not enabled and connected

## What happened

Paper does not have the external plugin enabled under the name from its packaged descriptor, or UltiTools does not currently report that plugin connected. A startup log message is not sufficient for this assertion.

## How to fix

Inspect `console.log` for Paper loading and enable errors or a failure from `UltiToolsAPI.connect(this)`. Call `connect` in the external `JavaPlugin.onEnable()` after declaring the required server dependency on UltiTools (see [ULTI-TEST-SERVER-018](ULTI-TEST-SERVER-018.md)). The project JAR is staged in Paper's `plugins/` when `projectKind = ProjectKind.EXTERNAL_PLUGIN`.

## Where to read

See the `RealServer.assertExternalPluginConnected()` Javadoc for this version of the test kit.
