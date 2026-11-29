# ULTI-TEST-SERVER-003: Could not locate the framework or module JAR

Use `mvn verify` with Maven Failsafe and declare `com.ultikits:UltiTools-API` as a provided dependency. Failsafe normally adds the packaged module JAR to the test classpath. If your build passes a classes directory, uses a nonstandard artifact location, or exposes multiple candidate JARs, point `ultitools.test.moduleJar` to the exact packaged module JAR. It must contain a root `plugin.yml`. The framework dependency must be a JAR, not a classes directory.
