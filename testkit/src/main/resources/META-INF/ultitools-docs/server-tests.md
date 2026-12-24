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
