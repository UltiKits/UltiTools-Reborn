# ULTI-TEST-SERVER-002: Invalid real-server configuration

Set `startupTimeoutSeconds` and `shutdownTimeoutSeconds` to positive values. Use non-blank, single-line assertion inputs. If you override `ultitools.test.paperContact`, use a public HTTP(S) contact URL without credentials or spaces. The default is the test kit home page.

If `assertExternalPluginConnected()` reports that the test is not an external plugin test, set `projectKind = ProjectKind.EXTERNAL_PLUGIN`.
