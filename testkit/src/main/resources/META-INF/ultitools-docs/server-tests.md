# Real-server tests

Use `@UltiToolsServerTest` on a Maven Failsafe test class to start a headless Paper server with the
resolved UltiTools-API JAR and your packaged project. Request `RealServer` as a test method parameter.
Read the [Mojang EULA](https://aka.ms/MinecraftEULA) and opt in only if you agree. A class skipped before
launch does not create a server run directory. Other run directories remain for diagnosis until `mvn clean`.

If the test JVM is killed before its shutdown hooks run, the Paper child can outlive it. Check the Java
command and working directory under `target/ultitools-server/` to identify the exact leftover process,
then terminate it before cleaning the run directory.

## alsoInstall

Use `alsoInstall` to stage additional runtime JARs in the same test server. It accepts two forms:

- **Maven coordinate:** `groupId:artifactId` (no version). Declare the artifact with `test` or `provided`
  scope. Exactly one JAR on the test classpath must contain
  `META-INF/maven/<groupId>/<artifactId>/pom.properties`, with dots in the group ID kept literally.
  The kit does not download JARs or infer versions from filenames. Use a path if the artifact lacks
  this Maven metadata or several JARs match.
- **JAR path:** a value containing a path separator or ending in `.jar` is treated as a file path.
  Relative paths are based on the Maven project directory, not the temporary server directory.

For a module that uses `@PluginDependency(depends = "ExampleSharedModule")` and declares the dependency
under `example.tools:shared-module` in Maven:

```java
@UltiToolsServerTest(alsoInstall = "example.tools:shared-module")
class MyModuleIT {
    @Test
    void moduleLoads(RealServer server) {
        server.assertModuleLoaded("ExampleSharedModule");
        server.assertModuleLoaded("MyModule");
    }
}
```

For an external `JavaPlugin` with `depend: [UltiTools, ExampleHelper]` in its `plugin.yml`, where the
helper JAR is not available from a Maven repository:

```java
@UltiToolsServerTest(projectKind = UltiToolsServerTest.ProjectKind.EXTERNAL_PLUGIN,
                    alsoInstall = "test-libs/example-helper.jar")
class MyExternalPluginIT {
    @Test
    void pluginConnects(RealServer server) {
        server.assertExternalPluginConnected();
    }
}
```

A JAR with a root `plugin.yml` declaring an integer `api-version` goes to `plugins/UltiTools/plugins/`,
even if its level is unsupported. The same applies when the entry point in `plugin.yml` extends `UltiToolsPlugin`
directly or through classes in the same JAR, even without a valid `api-version`. UltiTools reports any module
admission error itself. Other recognised Bukkit or Paper plugins go to `plugins/`. Use `/` in JAR paths
for portability; backslashes are accepted only on Windows. The kit does not control load order. Keep the required dependency declarations in your own project:
UltiTools orders module dependencies, and Paper orders plugin dependencies. Only the listed JARs are added;
the project and framework JARs are already installed.

## Test players

As of 7.10.0, `RealServer.join` adds a player that runs commands, clicks screens and disconnects. It works the same
for module authors and external plugin developers and needs no extra dependency:

```java
@Test
void refundsAPlayerWhoLeavesInTheTickOfTheClick(RealServer server) {
    TestPlayer player = server.join("Alex");
    player.command("shop");
    player.awaitScreen("Shop");
    player.clickAndDisconnect(4);
    server.assertNoErrors();
}
```

`click` and `disconnect` are handled in different ticks. Use `clickAndDisconnect` to have the server handle the click
and remove the player in the same tick: work the click defers, even with `runTask`, then finds the player gone.
`offersCommand` reads the command tree the client received.

A player who is not an operator is kicked for spam after about ten commands in quick succession; run
`server.console("op Alex")` first. The server may refuse commands that need a signed chat message, such as `/msg`, and
then reports an error, which `assertNoErrors` finds.

The test server starts with its whitelist off, so players can join. Run `server.console("whitelist on")` to test a
refusal.

Test players are experimental. They join through Paper's in-memory connection, so they do not cover the real
network, encryption, compression, account verification or anything the client draws. They do not move, acknowledge
teleports or answer resource pack requests, and messages sent to them are not captured. Test those with a real client.

`join` uses Paper's internal classes. When the framework moves to another Paper version, `join` may return one
release later than the rest of the test kit. Until then it fails with `ULTI-TEST-SERVER-025`, which names the Paper
version and every missing server member. Server tests that do not call `join` are unaffected.
