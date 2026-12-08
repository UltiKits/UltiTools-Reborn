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

`load: BEFORE` is mandatory in the current format. `required` and `join-classpath` default to `true` when omitted. For a legacy Paper descriptor, use both declarations:

```yaml
dependencies: [{name: UltiTools, required: true}]
load-after: [{name: UltiTools}]
```

In the legacy format, `required: true` must be explicit. Paper does not infer load order from the legacy dependency list. Do not add a conflicting server `load-before` entry. A `softdepend` or a Paper bootstrap-only dependency does not satisfy this check. Paper reads `paper-plugin.yml` when both descriptors are packaged. Rebuild the JAR and rerun the tests.

## Where to read

See the `UltiToolsServerTest` Javadoc for this version of the test kit.
