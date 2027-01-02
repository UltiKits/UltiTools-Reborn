# Real-server tests

Use `@UltiToolsServerTest` on a Maven Failsafe test class to start a headless Paper server with the
resolved UltiTools-API JAR and your packaged project. Request `RealServer` as a test method parameter.
Read the [Mojang EULA](https://aka.ms/MinecraftEULA) and opt in only if you agree. A class skipped before
launch does not create a server run directory. Other run directories remain for diagnosis until `mvn clean`.

If the test JVM is killed before its shutdown hooks run, the Paper child can outlive it. Check the Java
command and working directory under `target/ultitools-server/` to identify the exact leftover process,
then terminate it before cleaning the run directory.

## alsoInstall

Use `alsoInstall` to stage additional runtime JARs in the same test server. It accepts three forms:

- **Maven coordinate:** `groupId:artifactId` (no version). Declare the artifact with `test` or `provided`
  scope. Exactly one JAR on the test classpath must contain
  `META-INF/maven/<groupId>/<artifactId>/pom.properties`, with dots in the group ID kept literally.
  The kit does not download coordinates or infer versions from filenames. Use a path if the artifact lacks
  this Maven metadata or several JARs match.
- **JAR path:** a value containing a path separator or ending in `.jar` is treated as a file path.
  Relative paths are based on the Maven project directory, not the temporary server directory.
- **URL with a checksum** (as of v7.10.0): `https://host/plugin.jar#sha256=<64 hex digits>`, for a plugin that is
  in no Maven repository. The kit downloads the JAR, checks its SHA-256 and keeps it in `also-install` below the
  Paper cache directory. Later runs verify that copy and send no request. Without a usable copy or a connection,
  the class fails with [ULTI-TEST-SERVER-027](errors/ULTI-TEST-SERVER-027.md). Plain `http` URLs and redirects are
  accepted, because only the checksum decides whether the bytes are used. A redirect from `https` to `http` is
  not followed. Credentials in the URL are refused.
  The JAR is installed as `<sha256>.jar`.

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

## seed

As of v7.10.0, `seed` names a directory that is copied into the new server directory before Paper starts. Use it to
test that data written by an earlier release still loads. Module authors and external plugin developers use it alike:

```java
@UltiToolsServerTest(seed = "src/test/resources/v1-server")
class UpgradeFromV1IT {
    @Test
    void loadsOldData(RealServer server) {
        server.assertModuleLoaded("MyModule");
        server.assertNoErrors();
    }
}
```

```text
src/test/resources/v1-server/
├── plugins/UltiTools/...      data and configuration as the earlier release left them
├── plugins/MyPaperPlugin/...  an external plugin's own folder
└── world/...                  optional
```

- The path is based on the project directory. Every run gets its own copy, so the originals never change.
- Copy the directories from a stopped server that ran the earlier release. Leave out player data and credentials
  that do not belong in a repository.
- JARs directly in `plugins/`, `plugins/update/` or `plugins/UltiTools/plugins/` are refused with
  [ULTI-TEST-SERVER-028](errors/ULTI-TEST-SERVER-028.md). The packaged project, UltiTools and the `alsoInstall`
  JARs are the only ones the test loads from there.
- `.ultikits` at the root is refused too. It holds a server's UltiCloud credentials and queued module changes, which
  UltiTools applies at startup. It is a hidden directory, so check for it when you copy a whole server.
- Known limit: if a seeded `bukkit.yml` sets `settings.update-folder` to another name, the kit does not check the
  JARs in that folder, and Paper still installs them.
- Settings in a seeded `server.properties` apply, for example `level-name`. The kit always sets `server-ip` and
  `server-port` itself, and accepting the Mojang EULA still follows the rule above, whatever `eula.txt` says.

## Choose the server

As of 7.19.0, two system properties choose the server. Module authors and external plugin developers can run the same
tests on several servers without changing them. Both properties are experimental.

```bash
mvn verify -Dultitools.test.paperServer=1.21.8 -Dultitools.test.paperJava=/path/to/jdk-21
```

`ultitools.test.paperServer` takes one of these values. Without it, the newest supported Paper build runs.

| Value | Server |
|---|---|
| `1.21.8` | The Paper build that the framework supports for this Minecraft version |
| `26.3-258` | This Paper build, also of a version the framework does not support |
| `https://host/server.jar#sha256=<64 hex digits>` | Any server based on Paper, such as a Purpur build |
| `servers/paper.jar` | A JAR on this computer; a relative path starts at the project directory |

`ultitools.test.paperJava` is the directory of a Java installation, the one that contains `bin/java`. Without it, the
server runs on the Java that runs the tests. Writing and running tests with the kit needs JDK 25, whichever server you
test. The server itself may run on Java 21: Minecraft 1.21 servers do, and Minecraft 26 servers need Java 25. Compile
your project for the oldest Java you test.

Some servers write a configuration file on the first start in a new directory and exit before the server itself begins.
The kit starts such a server once more in the same directory. `console.log` shows both starts.

A value that cannot be used fails the class with [ULTI-TEST-SERVER-002](errors/ULTI-TEST-SERVER-002.md) before anything
is downloaded.

## Restart the server

As of 7.14.0, module authors and external plugin developers can test that data survives a restart or a crash:

```java
@Test
void aConfirmedGuildSurvivesACrash(RealServer server) {
    server.console("guild create Owls");
    server.kill();
    server.start();
    assertTrue(server.console("guild list").contains("Owls"));
    server.assertNoErrors();
}
```

- `stop()` is a normal stop, `kill()` a crash without any cleanup, and `restart()` is `stop()` and `start()`.
  `start()` keeps the server directory as it is; the test can read or change files while the server is stopped.
- Call `stop()` and then `assertNoErrors()` to find exceptions from `onDisable` or `onUnregister`. Nothing checks
  the log after the automatic stop at the end of the class.
- As of 7.15.0, `assertNoErrors()` ignores one Paper error that can appear in `console.log` while the server stops:
  `Thread failed main thread check: Accessing poi chunk off-main`, and the `Error executing task on Server` that
  it causes. It does so only between `Stopping server` and the end of that shutdown, and only if every frame of the
  stack trace belongs to a server or JDK class the test kit recognizes. An error with a frame from a plugin is
  still reported.
- As of 7.19.0, `assertNoErrors()` also ignores the three lines that older Paper builds log at every start because you
  accepted the Mojang EULA. The first is `You have used the Spigot command line EULA agreement flag.`
- On a normal stop, plugins receive no `PlayerQuitEvent` for players who are still online.
- To crash at an exact line, call `Runtime.getRuntime().halt(1)` in a test-only command, then `start()`.
  As in a real crash, processes your plugin started itself keep running; end them in the test.
- Add a control: a value your code deliberately does not save must be gone after the restart.
- Start the server again before the test ends, and `join` players again. Do not run such tests in parallel, and do
  not let them depend on their order: use a different value in each test and look for it with `contains`.
- `console(...)` does not wait for a command marked `@RunAsync`. Right after it returns, `kill()` can come before the
  command has stored anything; wait for a visible result first.
- `kill()` is not a power failure. Paper's last log lines before it can be missing, also errors: call
  `assertNoErrors()` before `kill()` to find those. The separating lines in
  `console.log` may change; do not assert them.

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
refusal. If a [seeded](#seed) `server.properties` sets `white-list`, that value applies instead; with `true`, `join` is
refused unless the seed also whitelists the player.

Test players are experimental. They join through Paper's in-memory connection, so they do not cover the real
network, encryption, compression, account verification or anything the client draws. They do not move, acknowledge
teleports or answer resource pack requests, and messages sent to them are not captured. Test those with a real client.

`join` uses Paper's internal classes. It works on every Paper version the framework supports. On another version it
can fail with `ULTI-TEST-SERVER-025`, which names the Paper
version and every missing server member. Server tests that do not call `join` are unaffected.
