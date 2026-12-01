# UltiTools demo module

This is a standalone Maven project for authors of UltiTools modules. It has no
parent project. Paper API and UltiTools-API are `provided` dependencies, and the
optional `ultitools-testkit` is a test dependency. The module does not bundle
Paper, UltiTools or their libraries.

## Build and test

With JDK 25 and Maven, run from this directory:

```sh
mvn -B -U verify
```

The POM resolves Paper API from the PaperMC repository. When `ultitools.version`
ends in `-SNAPSHOT`, the POM also declares Central's snapshot repository
(`central-snapshots`) for the UltiTools artifacts. A released version does not
need this repository, and this project's version check rejects it in the demo POM.

The in-process tests use `@UltiToolsTest`
to start real UltiTools in MockBukkit without starting Paper or requiring EULA
acceptance. They cover the following:

- `GreetingService` and `@Autowired`, including the module's typed `greetings.yml`.
- Replacing `GreetingService` with a test-owned instance using `@ConfigureTestBeans` (modules only).
- Overriding `greeting` with `@ConfigOverride` and checking the command reply (modules only).
- `/ultidemo greet <recipient>` and its message from `messages/en.yml`.
- Writing and reading a greeting with `DataOperator` on the default SQLite backend.
- A repeating `@Scheduled` task advanced by simulated server ticks.
- An auto-registered listener that greets players when they join.
- A generated `config/notice.yml` with localized comments, a multiline notice,
  and a repeat count from 1 to 5. `/dnotice` shows the current title and text to
  a player or the console, including after a reload.
- A reminder whose delay and period both follow `reminder.seconds`. An invalid
  interval on reload leaves the previous timing in effect.
- The player-only `/ultidemo buy` reply when the economy is unavailable. With
  Vault and an economy provider installed, the command charges 10 units for a
  premium greeting. The in-process tests do not perform a real withdrawal.

## Real-server test (optional)

Maven Failsafe discovers `DemoServerIT` during `verify`, after packaging the
module JAR. The test kit starts and stops a temporary Paper server using that
JAR and the resolved UltiTools-API JAR. It skips the server test by default.

Before opting in, read the [Mojang EULA](https://aka.ms/MinecraftEULA). If you
personally accept it, set the Maven system property
`ultitools.test.acceptMojangEula` to `true` or set the environment variable
`ULTITOOLS_ACCEPT_MOJANG_EULA` to `true` for your run, then run `verify` as above.
Use `mvn test` to run only the in-process tests.

On Paper, the test checks that UltiTools loads `UltiToolsDemo`, registers
`ultidemo`, lists the module in `ul list`, and returns the command help from
`ul help`. The final `assertNoErrors()` runs before shutdown; later errors are
not checked. This real-server test does not exercise storage or the scheduled task.
It does not log in as a player, run the player-only greeting handler, or test a
standalone Paper plugin that connects to UltiTools.

For both in-process and real-server tests, review the logs and the `target`
directory before publishing either, even when the tests pass. Output from modules,
other plugins, or the server is not masked by the test kit or by this project.
This applies to external plugin authors using the test kit as well as module authors.

On a real server, UltiTools loads the built module JAR from
`plugins/UltiTools/plugins/`; this JAR is not a standalone Paper plugin.

## Using a released framework version

In this project's `pom.xml`, set `<ultitools.version>` to the desired release
version. If the POM declares `central-snapshots`, remove that repository entry.
Keep the PaperMC repository and the three dependency declarations. Both UltiTools
artifacts then resolve from Maven Central's release repository.
