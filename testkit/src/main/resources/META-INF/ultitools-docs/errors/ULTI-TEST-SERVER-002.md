# ULTI-TEST-SERVER-002: Invalid real-server configuration

Set `startupTimeoutSeconds` and `shutdownTimeoutSeconds` to positive values. Use non-blank, single-line assertion inputs. If you override `ultitools.test.paperContact`, use a public HTTP(S) contact URL without credentials or spaces. The default is the test kit home page.

`ultitools.test.paperServer` takes a supported Minecraft version, a version with a build such as `26.3-258`, `https://host/server.jar#sha256=<64 hex digits>`, or the path of an existing JAR. `ultitools.test.paperJava` takes a Java installation directory that contains `bin/java`. See "Choose the server" in `server-tests.md`.

If `assertExternalPluginConnected()` reports that the test is not an external plugin test, set `projectKind = ProjectKind.EXTERNAL_PLUGIN`.
