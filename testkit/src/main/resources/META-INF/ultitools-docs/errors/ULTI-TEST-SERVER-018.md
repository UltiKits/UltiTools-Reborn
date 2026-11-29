# ULTI-TEST-SERVER-018: External plugin must declare an UltiTools dependency

## What happened

The packaged external plugin does not declare UltiTools as a required server dependency in its effective descriptor. The test kit refuses the JAR before starting Paper.

## How to fix

In `plugin.yml`, add `UltiTools` to `depend`. In `paper-plugin.yml`, declare `dependencies.server.UltiTools` with `load: BEFORE`, `required: true` and `join-classpath: true` (`required` and `join-classpath` default to `true`). A `softdepend` or a Paper bootstrap-only dependency does not satisfy this test kit check. Paper reads `paper-plugin.yml` when both descriptors are packaged. Rebuild the JAR and rerun the tests.

## Where to read

See the `UltiToolsServerTest` Javadoc for this version of the test kit.
