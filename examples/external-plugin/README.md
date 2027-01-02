# UltiTools external plugin example

This project is an ordinary Paper plugin, not an UltiTools module. Its `plugin.yml` declares
`depend: [UltiTools]`. The plugin connects in `onEnable()` and disconnects in `onDisable()`.
Paper and the UltiTools API are provided by the server; the published UltiTools test kit is a test dependency only.

The plugin compiles against Paper 1.21.8 and Java 21, so its JAR runs on every Paper version that UltiTools
supports. Its test uses the newest one, which needs JDK 25. With JDK 25, run from this directory:

```sh
mvn -B clean verify -Dultitools.test.failOnSkip=true
```

`ExternalExamplePluginTest` uses `@UltiToolsTest(externalPlugins = …)` to start UltiTools in-process
and verify that the example plugin enables and connects. `ReportCommandTest` runs the same
`/report` command as the demo module. Only two lines of the command class differ, besides the package
and imports: the injected plugin type and the call that gets the stored data. No Paper server or Mojang EULA opt-in is needed for this test.
Maven resolves the framework and test kit by version, without building UltiTools from source.
The default version matches this checkout. Pass `-Dultitools.version=<version>` to test a different
published version that supports the same APIs and Paper baseline. If you copy this POM into your own
project, set a release version as its default. If the POM declares `central-snapshots`, remove that repository entry.

To try the resulting `target/external-plugin-1.0.0.jar` on Paper, put it in `plugins/` alongside the
UltiTools JAR, not in `plugins/UltiTools/plugins/`.
