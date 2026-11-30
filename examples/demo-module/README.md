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

The POM resolves the UltiTools artifacts from Central's snapshot repository and
Paper API from the PaperMC repository. The tests use `@UltiToolsTest` to start
real UltiTools in MockBukkit; they do not start a Paper server or require EULA
acceptance. They cover the following:

- `GreetingService` and `@Autowired`, including the module's typed `greetings.yml`.
- `/ultidemo greet <recipient>` and its message from `messages/en.yml`.
- Writing and reading a greeting with `DataOperator` on the default SQLite backend.
- A repeating `@Scheduled` task advanced by simulated server ticks.
- An auto-registered listener that greets players when they join.

On a real server, UltiTools loads the built module JAR from
`plugins/UltiTools/plugins/`; this JAR is not a standalone Paper plugin.

## Using a released framework version

In this project's `pom.xml`, set `<ultitools.version>` to the desired release version and remove the `central-snapshots` repository entry. Keep the PaperMC
repository and the three dependency declarations. Both UltiTools artifacts then
resolve from Maven Central's release repository.
