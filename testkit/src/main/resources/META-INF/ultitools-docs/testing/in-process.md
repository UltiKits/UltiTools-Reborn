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

## Assert a rendered message

Use the `Messages` bean from the module or connected plugin that owns the key.
`MessageAssertions` consumes the next captured chat component, not an arbitrary
match in the inbox. It compares formatting and rendered contents for the
player's locale; it does not inspect the key used by the sender.

```java
new MessageAssertions(messages).assertMessage(player, messages.key("greet.hello"),
        Arg.string("player", player.getName()));
```

## Advance server ticks

`new TestTime(server).advanceTicks(20)` drives the real tick callbacks through
MockBukkit. `advance(Duration.ofSeconds(1))` is equivalent; durations must be
whole multiples of 50 ms. Both calls run on the test's server thread.

Synchronous `@Scheduled` delays and periods advance, including config-bound
triggers and schedules registered by a connected external plugin on that server.
Advancing ticks does not set the system clock. Use `advanceTicksFor(ticks,
annotation)` when asserting an annotated schedule: it rejects literal async
schedules with [ULTI-TEST-INPROC-013](../errors/ULTI-TEST-INPROC-013.md), even
though MockBukkit can approximate their delays with ticks. `@Scheduled` has no
cron or time-of-day expression.

For a tick-triggered async body, pass a completion stage to
`advanceTicksAndAwait(ticks, completion, timeout)` and signal it after the work
you are asserting. Include enough ticks for MockBukkit to dispatch the worker.
The helper waits only for that signal, without advancing more ticks or cancelling
other tasks. For repeated async work, advance to each fire and await a fresh
signal. This checks the work, not Paper's wall-clock cadence.
