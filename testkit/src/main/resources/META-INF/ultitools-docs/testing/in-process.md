# In-process testing

The experimental `ultitools-testkit` artifact runs real UltiTools on MockBukkit.
Declare it in test scope and use it with UltiTools-API on the same major.minor line.
Keep the explicit `provided` Paper API dependency; the test kit does not
supply it transitively. In Gradle, add the same `io.papermc.paper:paper-api`
version to both `compileOnly` and `testImplementation`. Without Paper, a test
with a `ServerMock` parameter can fail to compile or JUnit discovery can report
`NoClassDefFoundError: org/bukkit/Server` before [error 018](../errors/ULTI-TEST-INPROC-018.md)
can run. Both errors have the same dependency fix.
Use it for UltiTools modules, ordinary Paper plugins that connect to UltiTools, or both.

```java
import com.ultikits.ultitools.annotations.Autowired;

@UltiToolsTest(MyModule.class)
class MyModuleTest {
    @Autowired private MyService service;

    @Test void loadsMyService(ServerMock server) {
        assertNotNull(service);
    }
}
```

- Each annotated class gets one server and isolated temporary server root. Use a
  supported Jupiter version; let the extension own MockBukkit start and cleanup.
  Framework startup skips automatic update checks, UltiCloud connections, and metrics.
- The module descriptor and bundled resources belong at the root of the class
  directory containing its compiled classes (normally Maven’s `target/classes`).
  List class-directory modules in dependency order. If a required module is
  available only as a dependency JAR, use `@UltiToolsServerTest` instead and list
  that JAR in `alsoInstall` (a Maven coordinate `groupId:artifactId` or a JAR path). Do not
  register modules from a test or dispatch commands from module startup: MockBukkit
  triggers the Paper command-registration event once, on the first dispatch.
- A test field can receive a bean resolved by the listed modules' containers.
  If multiple listed modules resolve different beans for the same field type,
  request a more specific type. `ServerMock` is available in test and lifecycle
  methods, not constructors.
- Bootstrap hooks run. A module that actually declares bootstrap content must
  be checked on real Paper (`@UltiToolsServerTest`); the in-process class aborts.
- Unsupported operations that propagate to JUnit abort the test. If every test
  aborts for this reason, the kit prints a class notice. Unsupported operations
  logged by framework command bodies are counted in a notice, not treated as
  aborts. Set `-Dultitools.test.failOnSkip=true` to fail on either; see
  [error 007](../errors/ULTI-TEST-INPROC-007.md) for scheduler limits.
- The test kit includes the registry mapping for its pinned MockBukkit and Paper
  versions. In Maven, declare `ultitools-testkit` before any direct MockBukkit
  dependency, or remove that dependency and use the one the kit brings.

## External plugins

List the main class of your ordinary `JavaPlugin` in `externalPlugins`. It must
have a matching `plugin.yml` or `paper-plugin.yml` alongside its compiled classes.
Declare `depend: [UltiTools]` in `plugin.yml`, or a required server dependency
with `load: BEFORE` and classpath access in `paper-plugin.yml`. The kit starts
UltiTools and then any listed modules before loading and enabling your plugin.
Your plugin calls `UltiToolsAPI.connect(this)` in `onEnable()` and
`UltiToolsAPI.disconnect(this)` in `onDisable()`; the kit does not connect it for you.

```java
import static com.ultikits.ultitools.testkit.UltiToolsTestAssertions.assertExternalPluginConnected;

@UltiToolsTest(externalPlugins = MyPaperPlugin.class)
class MyPaperPluginTest {
    @Test void connects(ServerMock server) {
        var plugin = (MyPaperPlugin) server.getPluginManager().getPlugin("MyPaperPlugin");
        assertExternalPluginConnected(plugin);
    }
}
```

To test both project types, set `value` as well, for example
`@UltiToolsTest(value = MyModule.class, externalPlugins = MyPaperPlugin.class)`.
Field injection in the test still resolves beans from the listed modules only.
The external plugin's data and configuration use its own `plugins/<name>/`
folder in the temporary test server root, not an UltiTools module folder.

UltiTools reads bundled `messages/<locale>.yml` files and discovers `@Table`
entities in the external plugin's own JAR. For a compiled class directory, entity
discovery is limited to the plugin entry point's package and its subpackages so
plugins sharing an output directory do not claim entities from sibling packages.
If your own `@Table` class is outside that package, ULTI-3010 names the entity and
scan package. Add the class to your existing connection call, for example
`UltiToolsAPI.connect(plugin, SiblingEntry.class)`, or move it under the entry
point's package. An entry point in the unnamed package scans the whole class directory.
In the standard Maven layout, bundled resources and classes share that directory.
Other classpath roots are not searched for bundled messages or entities.

MockBukkit's class-based loader requires a non-final plugin main class with a public
no-argument constructor; use the real-server layer for a plugin that needs its
packaged JAR, Paper loader or bootstrap behavior.
