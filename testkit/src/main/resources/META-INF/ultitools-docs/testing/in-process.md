# In-process module testing

The experimental `ultitools-testkit` artifact runs real UltiTools on MockBukkit.
Declare it in test scope and use it with UltiTools-API on the same major.minor line.
This layer tests modules, not standalone Paper plugins that connect to UltiTools.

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

## Override a module setting

Set `config` on `@UltiToolsTest` to override individual settings before the module
loads. The test kit starts from the module's bundled YAML. For a key whose only
default is a Java field initializer, select its `@ConfigEntity` via `entity`
instead of selecting a `file`. The framework still binds, validates and fills in
untouched defaults as usual. The override is visible to startup conditions such
as `@ConditionalOnConfig`, not just to code that reads the loaded entity.

```java
import com.ultikits.ultitools.testkit.UltiToolsTest;
import com.ultikits.ultitools.testkit.config.ConfigOverride;

@UltiToolsTest(value = MyModule.class, config = {
    @ConfigOverride(module = MyModule.class, file = "config/features.yml",
                    key = "features.greeting", value = "true"),
    @ConfigOverride(module = MyModule.class, entity = GreetingSettings.class,
                    key = "max-retries", value = "2")
})
class MyModuleTest {
    // Tests use MyModule's ordinary configuration API.
}
```

- List the target module in `@UltiToolsTest`. Use `file` for an existing key in
  bundled YAML, or `entity` with a key declared by `@ConfigEntry`. For a
  custom-converted setting without a built-in YAML type mapping, provide its
  YAML default in the bundled file and use `file`.
- Supply one YAML flow value, such as `true`, `2`, `"\"true\""` (a string in
  Java source), `[one, two]` or `{enabled: true}`. Untouched values stay at
  their defaults. Unknown, ambiguous or overlapping keys fail class setup
  with [error 013](../errors/ULTI-TEST-INPROC-013.md); invalid values use
  [error 014](../errors/ULTI-TEST-INPROC-014.md).
- The overrides only create YAML inside the class's fresh mock plugin data
  folder. They never update bundled resources, an existing config file or a
  real server. They apply to UltiTools modules, not to a standalone Paper
  plugin's own configuration or a module's bootstrap hook.

## Use real SQLite in tests

List the entities used by an in-process test in
`@UltiToolsModule(additionalEntities = MyEntity.class)`: classes loaded from a
compiled directory do not go through the framework's JAR-based entity scan.
Use the module's public `getDataOperator(MyEntity.class)` as usual. This runs
against the framework's default SQLite backend, with files under the test
class's temporary server root. As on a server, each module gets its own SQLite
file. Each annotated class starts with empty storage, so two classes loading
the same module get different files. The extension closes the framework and
removes the directory after the class finishes.

A class shares its database across test methods (and with nested tests using
that class's server). Arrange or clear rows through the data API when individual
methods need independent state. This tests SQLite behavior in process, not a
production server's MySQL or JSON configuration.
