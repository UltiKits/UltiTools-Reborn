# UltiTools demo module

This is a standalone Maven project for authors of UltiTools modules. It has no
parent project. Paper API and UltiTools-API are `provided` dependencies, and the
optional `ultitools-testkit` is a test dependency. The module does not bundle
Paper, UltiTools or their libraries.

## Build and test

The module compiles against Paper 1.21.8 and Java 21, so its JAR runs on every Paper version that UltiTools
supports. If a module uses something that a server does not have, UltiTools 7.19.0 and later warns the server owner when
the module has started. It only reads the class files, so the warning also names what your code calls only after asking
whether the server has it. The tests of this module use the newest Paper version, which needs JDK 25. With JDK 25 and Maven, run from this directory:

```sh
mvn -B -U verify
```

The POM resolves Paper API from the PaperMC repository. When `ultitools.version`
ends in `-SNAPSHOT`, the POM also declares Central's snapshot repository
(`central-snapshots`) for the UltiTools artifacts. A released version does not
need this repository, and this project's version check rejects it in the demo POM.

The in-process tests use `@UltiToolsTest` to start UltiTools in MockBukkit. They need neither
Paper nor EULA acceptance.

| Look at | To see |
| --- | --- |
| `report/` and `ReportCommandTest` | The `/report` example from the project README: storage, cooldown, staff permission, confirmation dialog, and replies in English and Chinese |
| `GreetCommand`, `GreetingService` and `DemoModuleTest` | `@Autowired` by interface, a row written and read on SQLite, a join listener, a `@Scheduled` task |
| `NoticeConfig`, `NoticeService` and `NoticeTest` | Typed settings with translated comments and limits, and a reminder whose timing follows a setting. An invalid interval on reload keeps the previous timing |
| `DemoOverridesTest` | `BeanOverrides.replace` (modules only). It replaces the whole `GreetingService` bean, so its heartbeat does not run, and injecting the concrete class fails with `ULTI-2003` |
| `DemoConfigOverrideTest` | A setting changed for one test with `@ConfigOverride` (modules only) |
| `MessageFilesTest` | Both message files have the same keys and arguments, and every value parses |
| `NoticePurchase` | `/ultidemo buy` takes 10 units through Vault if an economy is installed. It grants nothing, and the tests do not perform a real withdrawal |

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
not checked. This real-server test does not exercise storage or either scheduled task.
It does not log in as a player, run the player-only greeting handler, or install the
JAR in `plugins/`.

For both in-process and real-server tests, review the logs and the `target`
directory before publishing either, even when the tests pass. Output from modules,
other plugins, or the server is not masked by the test kit or by this project.
This applies to external plugin authors using the test kit as well as module authors.

## Install the JAR

Put the built JAR in one of these folders, then restart the server:

- `plugins/UltiTools/plugins/`, the modules folder. This also works with
  UltiTools versions before 7.19.0, and `/upm` can update and uninstall the module.
- `plugins/`, like an ordinary plugin. This needs UltiTools 7.19.0 or later.
  `/upm` does not change files there, so replace or delete the JAR yourself while
  the server is stopped.

The configuration and data are the same in both. If the JAR is in both folders,
the one in the modules folder runs, and the log and `/ul list` name the other.
This also holds for two versions of your module with different main classes, as long
as the `name` or the `identify-string` in `plugin.yml` stays the same.

Two files make the second folder work. Without them, a module runs only from the
modules folder:

- `plugin/DemoPlugin.java`, an empty subclass of `ModulePlugin`. It is not in the
  `demo` package, because UltiTools scans that package. UltiTools versions before
  7.19.0 do not have `ModulePlugin` and would log a warning for the subclass there.
- `paper-plugin.yml`, which names `DemoPlugin` as `main` and UltiTools as a
  required dependency. Keep its `name` and `version` the same as in `plugin.yml`,
  which still describes the module.

If your module requires another module or uses classes of another plugin, list that
plugin under `dependencies.server` in `paper-plugin.yml` too, with `load: BEFORE`
and `join-classpath: true`. Modules that need each other have to be in the same
folder. A module with a `bootstrapper:` in its `plugin.yml` runs only from the
modules folder.

## Using a released framework version

In this project's `pom.xml`, set `<ultitools.version>` to the desired release
version. If the POM declares `central-snapshots`, remove that repository entry.
Keep the PaperMC repository and the three dependency declarations. Both UltiTools
artifacts then resolve from Maven Central's release repository.
