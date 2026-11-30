# In-process module testing

The experimental `ultitools-testkit` artifact runs real UltiTools on MockBukkit.
Declare it in test scope and use it with UltiTools-API on the same major.minor line.
This layer tests modules, not standalone Paper plugins that connect to UltiTools.

```java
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
- The module descriptor and bundled resources belong at the root of the class
  directory containing its compiled classes (normally Maven’s `target/classes`).
  List every required module in dependency order. Do not register a module from
  a test or dispatch commands from module startup: MockBukkit triggers the Paper
  command-registration event on the first dispatch, and only once per server.
- A test field can receive a bean resolved by the listed modules' containers.
  If multiple listed modules resolve different beans for the same field type,
  request a more specific type. `ServerMock` is available in test and lifecycle
  methods, not constructors.
- Bootstrap hooks run. A module that actually declares bootstrap content must
  be checked on real Paper (`@UltiToolsServerTest`); the in-process class aborts.
- MockBukkit aborts tests that call an unsupported method. If every test aborts
  this way, the test kit prints a class-level notice. Set
  `-Dultitools.test.failOnSkip=true` to turn these aborts into failures.
- The test kit includes the registry mapping for its pinned MockBukkit and Paper
  versions. Avoid shadowing it with a different copy of the same resource.
