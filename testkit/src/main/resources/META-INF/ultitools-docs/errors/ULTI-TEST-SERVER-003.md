# ULTI-TEST-SERVER-003: Could not use the framework or project JAR

Use `mvn verify` with Maven Failsafe and declare `com.ultikits:UltiTools-API` as a provided dependency. Failsafe normally adds the packaged project JAR to the test classpath. If your build passes a classes directory, uses a nonstandard artifact location, or exposes multiple candidate JARs, point `ultitools.test.moduleJar` to the exact packaged project JAR, even for an external plugin. The framework dependency must be a JAR, not a classes directory.

If the diagnostic names a version mismatch, align `ultitools-testkit` and the resolved `UltiTools-API` to the same major.minor release line. The patch version and use of a snapshot suffix do not have to match.

By default the project is an UltiTools module and must contain a root `plugin.yml`. With `projectKind = ProjectKind.EXTERNAL_PLUGIN`, the JAR must contain a root `plugin.yml` or `paper-plugin.yml` with a valid `name`. Paper uses `paper-plugin.yml` when both exist. A required UltiTools dependency is checked separately (see [ULTI-TEST-SERVER-018](ULTI-TEST-SERVER-018.md)).
