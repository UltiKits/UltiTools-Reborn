# ULTI-TEST-SERVER-018: External plugin must declare an UltiTools dependency

## What happened

The effective descriptor does not declare a required server dependency on UltiTools with the needed load order and classpath access. The test kit reports the first unmet requirement and refuses the JAR before starting Paper.

## How to fix

In `plugin.yml`, use `depend: [UltiTools]`. In `paper-plugin.yml`, declare the UltiTools dependency under `dependencies.server`:

```yaml
dependencies:
  server:
    UltiTools: {load: BEFORE, required: true, join-classpath: true}
```

`load: BEFORE` is mandatory. `required` and `join-classpath` default to `true` when omitted. A `softdepend` or a Paper bootstrap-only dependency does not satisfy this check. Paper reads `paper-plugin.yml` when both descriptors are packaged. Rebuild the JAR and rerun the tests.

## Where to read

See the `UltiToolsServerTest` Javadoc for this version of the test kit.
