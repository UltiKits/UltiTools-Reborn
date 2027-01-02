# In-process testing

The experimental `ultitools-testkit` artifact runs real UltiTools on MockBukkit.
Declare it in test scope and use it with UltiTools-API on the same major.minor line.
Keep the explicit `provided` Paper API dependency; the test kit does not
supply it transitively. In Gradle, add `io.papermc.paper:paper-api` to both
`compileOnly` and `testImplementation`, in the same version unless you
[compile against an older one](#compile-against-an-older-paper-api). Without Paper, a test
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
- Place the descriptor beside the compiled module classes (normally Maven’s
  `target/classes`) or, as of v7.5.0, put one `plugin.yml` with the matching `main:`
  in a separate resource directory on the test classpath. Config overrides read
  from the selected descriptor's directory.
  List class-directory modules in dependency order. The in-process layer permanently
  excludes dependencies on published UltiTools module JARs: it has one class loader
  and does not exercise production JAR admission, isolated module class loaders,
  dependency ordering, or shutdown ordering. Results for a dependency JAR could
  therefore differ from production. Use `@UltiToolsServerTest` instead and list the
  dependency JAR in `alsoInstall` (a Maven coordinate `groupId:artifactId`, a JAR path, or a URL with a SHA-256). Do not
  register modules from a test or dispatch commands from module startup: MockBukkit
  triggers the Paper command-registration event once, on the first dispatch.
- A test field can receive a bean resolved by the listed modules' containers.
  If multiple listed modules resolve different beans for the same field type,
  request a more specific type. A bean that a module supplies itself wins over the
  one the framework provides to every module, such as `Clock`. `ServerMock` is available in test and lifecycle
  methods, not constructors.
- Bootstrap hooks run. A module that actually declares bootstrap content must
  be checked on real Paper (`@UltiToolsServerTest`); the entire in-process class
  aborts with [error 004](../errors/ULTI-TEST-INPROC-004.md). None of its test methods
  run; runners may display them as skipped under that abort. `ultitools.test.failOnSkip`
  does not turn this class abort into a failure.
- Unsupported operations that propagate to JUnit abort the test. If every test
  aborts for this reason, the kit prints a class notice. Unsupported operations
  logged by framework command bodies are counted in a notice, not treated as
  aborts. Set `-Dultitools.test.failOnSkip=true` to fail on either; see
  [error 007](../errors/ULTI-TEST-INPROC-007.md) for scheduler limits.
- The test kit brings the libraries that UltiTools itself needs in process, including the SQLite driver and
  `commons-dbutils`. It does not bring the Vault API: that is published only on JitPack, and a transitive
  dependency would break every build without that repository. UltiTools does not need it: without a `Vault`
  plugin the economy helpers report that no economy is available. If your own code or test uses Vault classes, declare
  `com.github.MilkBowl:VaultAPI:1.7.1` with `provided` scope and add `https://jitpack.io` as a repository.
- The test kit includes the registry mapping for its pinned MockBukkit and Paper
  versions. In Maven, declare `ultitools-testkit` before any direct MockBukkit
  dependency, or remove that dependency and use the one the kit brings.

## Compile against an older Paper API

The in-process server simulates only the newest supported Minecraft version. If your project compiles against an older
Paper API, such as 1.21.8, startup fails with [error 003](../errors/ULTI-TEST-INPROC-003.md) and the cause
`IncompatiblePaperVersionException` or a missing Paper class or field. Keep compiling against the old API and give only
the test run the new one. In Maven, this needs Surefire 3.2 or later; older versions ignore the second list and run
without Paper:

```xml
<plugin>
    <groupId>org.apache.maven.plugins</groupId>
    <artifactId>maven-surefire-plugin</artifactId>
    <configuration>
        <classpathDependencyExcludes>
            <classpathDependencyExclude>io.papermc.paper:paper-api</classpathDependencyExclude>
            <classpathDependencyExclude>net.kyori:*</classpathDependencyExclude>
        </classpathDependencyExcludes>
        <additionalClasspathDependencies>
            <additionalClasspathDependency>
                <groupId>io.papermc.paper</groupId>
                <artifactId>paper-api</artifactId>
                <version>26.3.build.258-stable</version>
            </additionalClasspathDependency>
        </additionalClasspathDependencies>
    </configuration>
</plugin>
```

In Gradle, use the old version for `compileOnly` and the new one for `testImplementation`. Gradle also keeps resources
apart from classes, but the test kit looks for `plugin.yml` beside the main class, so the last line puts them together:

```groovy
dependencies {
    compileOnly 'io.papermc.paper:paper-api:1.21.8-R0.1-SNAPSHOT'
    testImplementation 'io.papermc.paper:paper-api:26.3.build.258-stable'
}
tasks.named('compileJava') { options.release = 21 }
sourceSets.main.output.resourcesDir = sourceSets.main.java.destinationDirectory
```

This shows that your code works on the newest version, not on the old one. To test the old version, run
`@UltiToolsServerTest` classes with `ultitools.test.paperServer`; see "Choose the server" in
[server-tests.md](../server-tests.md).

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

Modules load before the plugins in `externalPlugins`, so a module component with
`@ConditionalOnPlugin` is skipped in in-process tests. Create the component directly
in the test, or test it with the named plugin on a real server.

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
For a connected external plugin, put `messages/<locale>.yml` in its own JAR or
compiled class directory, as described under [External plugins](#external-plugins).

## Check that message files agree

As of v7.10.0, `CatalogueAssertions` compares the bundled `messages/<locale>.yml` files
of a module or of an external plugin. It needs no server, so use it in a plain JUnit
test without `@UltiToolsTest`:

```java
import com.ultikits.ultitools.testkit.text.CatalogueAssertions;

class MessageFilesTest {
    @Test void messageFilesAgree() {
        CatalogueAssertions.of(MyModule.class).requireLocales("en", "zh")
                .sameKeysInEveryLocale().sameArgumentsInEveryLocale().everyValueParses();
    }
}
```

Pass the module's main class or the `JavaPlugin` main class. If classes and resources are
in separate directories, the files are read from beside the `plugin.yml`, or an external
plugin's `paper-plugin.yml`, that names this class as `main`. `of` fails if there are no
messages or if UltiTools would log a warning for a file, for example malformed YAML or a
`zh_TW.yml` without `zh.yml`. Each check lists every problem it finds.

- `requireLocales` fails if a named file is missing. Call it, because the other checks
  compare only the files that exist: a single file always agrees with itself.
- `sameKeysInEveryLocale` lets a regional file omit keys that its base language defines.
- `sameArgumentsInEveryLocale` compares argument names, including those in hover text and
  in the branches of a `choice` format, but not their formats. Where the framework replaces
  arguments, a tag that MiniMessage does not know counts as one, so escape literal text
  there as `\<name>`. The command, text or URL inside a `click` or `insert` tag is
  different: arguments are not replaced there and the check ignores them, so write
  `<click:suggest_command:'/msg <player> '>` without a backslash, which players would
  otherwise see. An argument named after a built-in tag that works on its own, such as
  `<gold>` or `<newline>`, looks like that tag and is not compared.
- `everyValueParses` renders each value with the framework's renderer and reports a legacy
  code such as `§a`, a built-in tag with a value it does not accept such as
  `<color:nope>`, or a format that is valid neither for a number nor for a date and time.
  MiniMessage accepts unclosed tags, so they are not reported.

Source code is not read: a key that your code uses but no file defines is not reported.

## Assert log output

As of v7.10.0, request `CapturedLog` as a test or lifecycle method parameter,
like `ServerMock`. It works for modules and connected external plugins.

```java
@Test void warnsAboutAnUnknownKit(CapturedLog log) {
    kits.give(player, "missing");
    log.assertWarning(messages.key("kit.unknown"), Arg.string("kit", "missing"));
}
```

`assertWarning` and `assertError` look for a WARNING or SEVERE line that is the
message rendered without styles in the server's language, which is what
`messages.render(key, Audience.empty(), args)` gives as plain text. The `[name]`
prefix of a module logger is ignored; any other extra text is a mismatch. A key
without a translation fails with
[ULTI-TEST-INPROC-014](../errors/ULTI-TEST-INPROC-014.md). For an external plugin,
use the key from its own `Messages` as shown above. For any other line, such as
literal text or an attached exception, use `log.entries()` with your assertion library.

A test method sees the lines logged while the class's modules and plugins
started and the lines logged since its own setup began, not those of another
test method. `assertNoWarnings()` covers everything visible, the framework's own
lines included, so call `log.clear()` right before the action under test.

Only `java.util.logging` is captured, which includes `getLogger()` of a module or
a `JavaPlugin`. SLF4J output (`getSLF4JLogger()`, `getComponentLogger()`) and text
sent to the console sender are not. For a line written by background work, wait
for that work first.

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
As of v7.10.0, a task with only `enabledKey` is config-bound too, so its literal
delay and period count server ticks.

The overload `advanceTicksAndAwait(ticks, completion, timeout)`, `advanceTicks`
and `advance` do not take an annotation and cannot validate the target schedule.
MockBukkit may approximate wall-clock delays with ticks through these raw clock
helpers. That does not verify Paper's wall-clock cadence or set the system clock.

As of v7.10.0 the framework provides a `java.time.Clock` that managed beans of modules and connected external
plugins can inject. On a server it is the system clock. In an in-process test it starts at the system time of
the server start and moves 50 ms with each tick, so code that compares `clock.instant()` with a deadline sees the
time that `TestTime` advanced:

```java
@UltiToolsTest(MyModule.class)
class SessionTest {
    @Autowired private Clock clock;
    @Autowired private SessionService sessions; // receives the same Clock through its constructor

    @Test void sessionExpires(ServerMock server) {
        var session = sessions.open();
        new TestTime(server).advance(Duration.ofMinutes(5));
        assertTrue(session.isExpiredAt(clock.instant()));
    }
}
```

A `Clock` bean declared by the module or plugin itself is used instead of the framework's and is not moved.
`System.currentTimeMillis()` and `Instant.now()` without a clock are not moved either.
The injected `Cooldowns` service does not follow the ticks: a cooldown ends only after its duration has really passed.

Pass a fresh completion stage and signal it after the async work being asserted.
For config-bound async tasks, advance through the trigger tick and one more tick
for MockBukkit to dispatch the body. The helper rejects an already completed
signal before advancing and waits only for the new signal, without advancing
more ticks or cancelling other tasks. For repeated work, advance to each fire
and use a new signal each time.

As of v7.7.0, a timeout includes any asynchronous `@Scheduled` exceptions the
framework logged during the call. They explain failures observed in that
interval, not which task was responsible for the completion signal.

As of v7.10.0, use `advanceUntil(stage, timeout)` for work that goes to the
background and returns to the server thread. It alternates between advancing one
tick and waiting briefly, stops when the stage completes, and returns its result:

```java
Profile profile = new TestTime(server).advanceUntil(profiles.load(id), Duration.ofSeconds(5));
```

A stage that is already complete returns without a tick. A failed, cancelled or
late stage fails the test. The number of ticks depends on how long the background
work takes, and they pass faster than on a server, so other scheduled work may run
too. Use `advanceTicks` to assert an exact tick.

One MockBukkit server serves the entire test class. The tick clock and the phase
of already-registered schedules carry over between test methods. For exact-tick
assertions on work scheduled by the test, capture the current tick with
`server.getScheduler().getCurrentTick()` at registration and assert offsets from
that tick, not from zero. To assert exact boundaries of a schedule registered
at startup, put that assertion in a test class of its own with one test method
so it starts with a fresh server and does not depend on method order.

### When a player leaves

As of v7.10.1, a player who leaves takes the waiting entity tasks along, as on Paper.
After `player.disconnect()`, `player.kick()` or a ban, every waiting task of that player
is `RETIRED` and never runs, whether it was submitted through the injected `Scheduler`
or through Paper's `player.getScheduler()`:

```java
var player = server.addPlayer();
var handle = scheduler.entity(player).runLater(Duration.ofSeconds(5), () -> greet(player));
player.disconnect();
assertEquals(TaskState.RETIRED, handle.state());
```

A listener of `PlayerQuitEvent` can still submit a task, which retires right after the
event. New tasks are accepted again once the player is back: call `player.reconnect()`
after `disconnect()`, or `server.addPlayer(player)` after a kick, because MockBukkit's
`reconnect()` returns `false` then. MockBukkit fires no `PlayerQuitEvent` for a kick and
ignores a cancelled `PlayerKickEvent`; both differ from Paper.

Do not use `player.isOnline()` in the callback of a task that a quit ended, such as the
second argument of `runOrElse`, to decide whether to give the player an item. In process
it is `false` there. On a server it is still `true`, but the player's data has already
been saved, so an item added then is lost. Record what the player is owed instead.

This covers players created by `server.addPlayer()`, `server.addPlayer(name)` and
`server.setPlayers(count)`. A `new PlayerMock(...)` that the test adds itself, and the
player that `OfflinePlayerMock.join(server)` creates, keep MockBukkit's scheduler: their
tasks still run or wait after they leave. The same goes for players removed by calling
`server.getPlayerList().clearOnlinePlayers()` directly; use `server.setPlayers(0)`.

## Test scheduled work without a server

As of v7.10.0, `com.ultikits.ultitools.testkit.doubles.TestScheduler` gives a
service that you construct yourself a real `Scheduler` whose clock moves only when
the test advances it. No server or running UltiTools is needed, and it works the
same for modules and ordinary plugins.

```java
var time = new TestScheduler();
var reminder = new Reminder(time.scheduler());
reminder.start();
time.advance(Duration.ofMinutes(5));
```

One `advance` runs everything that becomes due, in order, including tasks submitted
along the way. Within a tick, global and region tasks run before entity tasks, as on
Paper, and otherwise in the order they were submitted. An entity task that a global
task submits runs on the next tick here; Paper can run it in the same tick.

Nothing runs before the clock moves, not even `async().run(...)`; `advanceTicks(0)`
runs async work that has no delay. `removeEntity(player)` ends a player's tasks as a
quit does, and `unload()` ends all of them.

The clock also drives the queues of `scheduler.serial(name)`. Their work starts when
the clock moves, and `advance` waits until each queue is empty. `unload()` first
finishes the work a queue has accepted, for up to ten seconds, as a real unload does.
Unlike on a server, async work does not run during `unload()`, so a queued task that
waits for it cannot finish: `unload()` gives up on it after the ten seconds and warns.

Async tasks run on another thread, one at a time, so races do not show. The clock
waits for each one: an async task that blocks on later work, such as
`global().supply(...).join()`, fails the test after ten seconds. For a queue, the ten
seconds cover all its work until it is empty, not each task. After such a failure, the
rest of that queue may run while the clock stands still. An async task that keeps
resubmitting itself needs a delay; without one, `advance` never returns. Advancing does
not change the system clock. For `@Scheduled` methods and anything started by
`@UltiToolsTest`, use `TestTime`.

## Replace a module bean

Declare `@ConfigureTestBeans` on the `@UltiToolsTest` class. Nested tests share its server and cannot add replacements. Use each `BeanOverrides` only inside the callback that receives it. Neither bean nor configuration overrides apply to real Paper tests.

To test a module with a fixed clock, replace the dependency before the framework wires its consumers. The module must already declare a single scanned component or `@Bean` factory supplying `Clock`; the `Clock` that the framework provides as of v7.10.0 cannot be replaced this way, only [moved with ticks](#advance-server-ticks).

```java
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import com.ultikits.ultitools.testkit.UltiToolsTest;
import com.ultikits.ultitools.testkit.beans.BeanOverrides;
import com.ultikits.ultitools.testkit.beans.ConfigureTestBeans;

@UltiToolsTest(MyModule.class)
class MyModuleTest {
    @ConfigureTestBeans
    static void configure(BeanOverrides b) {
        b.replace(MyModule.class, Clock.class, Clock.fixed(Instant.EPOCH, ZoneOffset.UTC));
    }
}
```

The extension collects the static callbacks once per annotated test class. Commands and services in the named module receive the stand-in through normal injection. Each request is keyed by the exact module class and requested dependency type. A missing or ambiguous definition fails setup with [error 019](../errors/ULTI-TEST-INPROC-019.md), rather than picking by priority. Repeating the same key gives [error 020](../errors/ULTI-TEST-INPROC-020.md); a null or incompatible instance gives [error 021](../errors/ULTI-TEST-INPROC-021.md).

The test owns the stand-in: the framework does not inject into it, proxy it, invoke lifecycle callbacks, or register it as a command, listener or scheduled task. Other modules keep their own bindings. Ordinary plugins listed in `externalPlugins` can use the test kit but not this module-only hook. The target must be listed in `@UltiToolsTest` ([error 022](../errors/ULTI-TEST-INPROC-022.md)).

If the stand-in replaces a `@Configuration` class, the framework still calls its `@Bean` methods, except for a bean type you replace separately. Its `@Autowired` fields are `null` at that time. Set up everything those methods need in the test, for example through the constructor of the stand-in.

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
  bundled YAML, or `entity` with a key declared by `@ConfigEntry`. `entity`
  uses the Java field's type and the framework's built-in conversion, even if
  the bundled value looks different: `speed: 1` can be overridden with `1.5`
  for a `double`, and an `int` can accept numeric text. `file` checks only the
  YAML kind. For a custom-converted setting, use `file` with its encoded default.
  Entity mode writes the path declared by `@ConfigEntity`; it cannot follow a
  path chosen by manual configuration registration.
- Supply one YAML flow value, such as `true`, `2`, `"\"true\""` (a string in
  Java source), `[one, two]` or `{enabled: true}`. Untouched values stay at
  their defaults. Unknown, ambiguous or overlapping keys fail class setup
  with [error 015](../errors/ULTI-TEST-INPROC-015.md); invalid values use
  [error 016](../errors/ULTI-TEST-INPROC-016.md). If the kit cannot prepare
  the temporary file, see [error 017](../errors/ULTI-TEST-INPROC-017.md).
- The overrides only create YAML inside the class's fresh mock plugin data
  folder. As of v7.5.0, reading a bundled default does not clean up backup or
  temporary files in its source directory. Overrides never update bundled resources,
  an existing config file or a real server. They apply to UltiTools modules, not to a standalone Paper
  plugin's own configuration or a module's bootstrap hook.

## Test one class without starting UltiTools

As of v7.10.0, the package `com.ultikits.ultitools.testkit.doubles` has stand-ins
for a test that constructs a service itself. They work the same for UltiTools
modules and ordinary plugins. Your code receives the ordinary UltiTools or Vault
types and does not change.

```java
class HomeServiceTest {
    @Test void refundsWhenTheHomeCannotBeSaved() {
        var server = MockBukkit.mock();
        try (var database = new TestDatabase(); var texts = TestMessages.of(MyModule.class)) {
            var economy = new TestEconomy().install(server);
            var player = server.addPlayer();
            economy.setBalance(player, 100);
            var service = new HomeService(database.operator(Home.class), texts.messages());
            // Call the service, then check economy.balanceOf(player) and the stored rows.
        } finally {
            MockBukkit.unmock();
        }
    }
}
```

- `TestEconomy` is an economy plugin with balances in memory. Pass it to code that
  takes Vault's `Economy`, or call `install(server)` for code that uses
  `EconomyUtils` or Bukkit's services manager. `rule(...)` refuses or breaks chosen
  calls, for example deposits to one player. `format(amount -> null)` imitates
  economy plugins that return no text. It needs `com.github.MilkBowl:VaultAPI:1.7.1`
  from `https://jitpack.io` in test (or `provided`) scope; the test kit does not
  bring it. The other stand-ins do not need Vault.
- `TestDatabase` is the framework's own SQLite store on a file in a new temporary
  folder, which `close()` deletes. It does not show how JSON or MySQL behaves.
- `TestMessages` reads the project's real `messages/<locale>.yml` files from the
  directory of the compiled main class. UltiTools' own messages are not loaded.

Dependency injection, `@Transactional`, `@Scheduled`, commands and events need the
running framework: use `@UltiToolsTest` for them.

## Use real SQLite in tests

Use the module's public `getDataOperator(MyEntity.class)` as usual. The data
operator runs against the framework's default SQLite backend, with files under
the test class's temporary server root. As on a server, each module gets its
own SQLite file. Each annotated class starts with empty storage, so two
classes loading the same module get different files. The extension closes the
framework after the class finishes and tries to remove the directory; cleanup is
best effort and files can remain. As of v7.5.0, [warning 008](../errors/ULTI-TEST-INPROC-008.md)
names the root when its removal cannot be confirmed.

For a module loaded from a class directory, the framework discovers `@Table`
entities in that directory under the module's scan packages and their subpackages.
On a server the module JAR is scanned in full, so a class-directory test can be
stricter: ULTI-3010 explains when an unclaimed table in the same directory is
outside those packages. For your own entity, add it to
`@UltiToolsModule(additionalEntities = {MyEntity.class})` without removing existing
entries, or move it under a listed scan package. For an ordinary `JavaPlugin`, see
[External plugins](#external-plugins) for its directory scan and explicit registration.

A class shares its database across test methods (and with nested tests using
that class's server). Arrange or clear rows through the data API when individual
methods need independent state. This tests SQLite behavior in process, not a
production server's MySQL or JSON configuration.

## Make storage fail

As of v7.10.0, request `StorageFaults` as a test method parameter to make a chosen
write fail once. The test can then check that the plugin keeps the player's item or
money when a row was not stored, or was stored although the call failed.

```java
import static com.ultikits.ultitools.testkit.data.StorageFaults.connectionLost;

@UltiToolsTest(MyModule.class)
class BackupTest {
    @Autowired private BackupService backups;

    @Test void reportsABackupThatWasNotStored(StorageFaults faults) {
        faults.on(BackupMetadata.class).insert().failWith(connectionLost());
        assertFalse(backups.create("daily"));
    }

    @Test void keepsABackupWhoseCommitWasNotConfirmed(StorageFaults faults) {
        faults.on(BackupMetadata.class).commit().applyThenFailWith(connectionLost());
        assertThrows(CommitOutcomeUnknownException.class, () -> backups.createAll(List.of("daily", "weekly")));
        // Both rows are stored here although createAll failed.
    }
}
```

- `insert()`, `update()`, `delete()` and `commit()` choose the write. `commit()` is the
  commit of a transaction that writes to that table, also one begun by `writeTransaction`.
  `insertAll`, `updateAll` and `Query.delete` run in a transaction too. A single write outside
  a transaction has no commit. A failed commit reaches the caller as
  `CommitOutcomeUnknownException`, for both `failWith` and `applyThenFailWith`.
- `failWith` writes nothing. `applyThenFailWith` performs the write and still fails. On
  `insert()`, `update()` and `delete()` it waits for a write outside a transaction,
  because only the commit stores what a transaction wrote.
- `connectionLost()` ends the connection, so an open transaction loses everything it
  wrote, and `insertIfAbsent` outside a transaction returns `UNKNOWN`. Pass your own
  `SQLException` for another cause, such as a full disk. The framework's error leaves out
  the message of a driver's exception, also of yours, because it can contain row values.
  Check the SQLState or error code of the first `SQLException` in the `getCause()` chain instead.
  `commit()` is the exception: the cause of the `CommitOutcomeUnknownException` is the
  exception you passed, with its message.
- Each call plans one failure. Plan two for two failures. A plan that is still unused
  when the test method ends fails the test with
  [error 024](../errors/ULTI-TEST-INPROC-024.md).
- The entity also identifies the plugin, because only one module or connected external
  plugin can own it. An entity nobody owns is refused with
  [error 023](../errors/ULTI-TEST-INPROC-023.md).

The failure replaces the answer of the SQLite connection, so the framework's own error
handling runs. Reads never fail, and JSON storage is not covered.
