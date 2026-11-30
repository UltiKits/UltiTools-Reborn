# In-process testing

The experimental `ultitools-testkit` artifact runs real UltiTools on MockBukkit.
Declare it in test scope and use it with UltiTools-API on the same major.minor line.
Use it for UltiTools modules and for supported operations of external Paper
plugins that connect to UltiTools. To test an external plugin, load its
`JavaPlugin` with MockBukkit (for example, `MockBukkit.loadWith` and the plugin
metadata) after the extension has booted the framework. The plugin should call
`UltiToolsAPI.connect(this)` on enable and `UltiToolsAPI.disconnect(this)` on
disable, as it does on Paper.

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
  request a more specific type. This test-field injection does not look in external
  plugin containers. `ServerMock` is available in test and lifecycle methods,
  not constructors.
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

For a module, inject its `Messages` in the test field. `MessageAssertions`
compares the full next captured chat component, including formatting, after
rendering the expected text for the same player. It does not inspect the key
used by the sender.

```java
new MessageAssertions(messages).assertMessage(player, messages.key("greet.hello"),
        Arg.string("player", player.getName()));
```

For an external plugin, inject `Messages` into a scanned `@Service` in that
plugin. Have the service pass it to the plugin instance (which the service can
receive as a `JavaPlugin` constructor parameter) or expose it through a
fixture accessor. Read it after the plugin is enabled. For example, with a
`messages()` accessor on the fixture plugin:

```java
Messages messages = plugin.messages();
MessageAssertions.forExternalPlugin(plugin, messages)
        .assertMessage(player, messages.key("greet.hello"), Arg.string("player", player.getName()));
```

If the expected rendering is the bare namespaced key, the assertion fails with
[ULTI-TEST-INPROC-014](../errors/ULTI-TEST-INPROC-014.md) without consuming the
inbox entry. A translation found via the catalogue fallback chain still works.
External plugins' bundled catalogues are not yet loaded in-process
([issue #1098](https://github.com/UltiKits/UltiTools-Reborn/issues/1098)); the
injected bean then inherits framework messages. Verify plugin-owned
translations on real Paper until that limitation is fixed.

## Advance server ticks

`new TestTime(server).advanceTicks(20)` drives the tick callbacks through
MockBukkit. `advance(Duration.ofSeconds(1))` is equivalent; durations must be
whole multiples of 50 ms. Both calls run on the test's server thread.

Synchronous `@Scheduled` delays and periods advance, including config-bound
triggers and synchronous schedules registered by a connected external plugin.
Use `advanceTicksFor(ticks, annotation)` when asserting a synchronous annotated
schedule. To await a tick-triggered async annotated body, use
`advanceTicksAndAwait(ticks, annotation, completion, timeout)`. Both schedule-aware
helpers reject literal async `@Scheduled` before advancing, with
[ULTI-TEST-INPROC-013](../errors/ULTI-TEST-INPROC-013.md).

The overload `advanceTicksAndAwait(ticks, completion, timeout)`, `advanceTicks`
and `advance` do not take an annotation and cannot validate the target schedule.
MockBukkit may approximate wall-clock delays with ticks through these raw clock
helpers. That does not verify Paper's wall-clock cadence or set the system clock.

Pass a fresh completion stage and signal it after the async work being asserted.
For config-bound async tasks, advance through the trigger tick and one more tick
for MockBukkit to dispatch the body. The helper rejects an already completed
signal before advancing and waits only for the new signal, without advancing
more ticks or cancelling other tasks. For repeated work, advance to each fire
and use a new signal each time.

One MockBukkit server serves the entire test class. The tick clock and the phase
of already-registered schedules carry over between test methods. For exact-tick
assertions on work scheduled by the test, capture the current tick with
`server.getScheduler().getCurrentTick()` at registration and assert offsets from
that tick, not from zero. To assert exact boundaries of a schedule registered
at startup, put that assertion in a test class of its own with one test method
so it starts with a fresh server and does not depend on method order.
