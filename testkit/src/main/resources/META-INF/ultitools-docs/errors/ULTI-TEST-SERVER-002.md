# ULTI-TEST-SERVER-002: Invalid real-server configuration

Set `startupTimeoutSeconds` and `shutdownTimeoutSeconds` to positive values. Use `projectKind = ProjectKind.EXTERNAL_PLUGIN` with `RealServer.assertExternalPluginConnected()`. If you override `ultitools.test.paperContact`, use a public HTTP(S) contact URL without credentials or spaces. The default is the test kit home page.
