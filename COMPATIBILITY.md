# Compatibility and Versioning Policy

This guide covers the UltiTools-API 7.x line. For compatibility between earlier releases, see
[COMPATIBILITY.md on the `6.x` branch](https://github.com/UltiKits/UltiTools-Reborn/blob/6.x/COMPATIBILITY.md).

Read the notes for each version you cross, oldest first. Include [7.0](compatibility/7.0.md) when upgrading from 6.x.
Continue with [7.1](compatibility/7.1.md), [7.2](compatibility/7.2.md), [7.3](compatibility/7.3.md), [7.4](compatibility/7.4.md), [7.5](compatibility/7.5.md), [7.6](compatibility/7.6.md), [7.7](compatibility/7.7.md), [7.8](compatibility/7.8.md), [7.9](compatibility/7.9.md), [7.10](compatibility/7.10.md), [7.11](compatibility/7.11.md), [7.12](compatibility/7.12.md), [7.13](compatibility/7.13.md), [7.14](compatibility/7.14.md), [7.15](compatibility/7.15.md) and [7.16](compatibility/7.16.md).

Upgrading from 6.x? Start with the [Paper and Java baseline](compatibility/7.0.md#paper-and-java-baseline-as-of-700)
and [module API floor](compatibility/7.0.md#module-api-floor-700-and-plain-module-loading-as-of-700), then check the migrations for
[commands](compatibility/7.0.md#command-engine-as-of-700), [messages](compatibility/7.0.md#legacy-text-system-removed-as-of-700),
[GUI and confirmation widgets](compatibility/7.0.md#legacy-chest-pages-and-confirmation-widgets-removed-as-of-700),
[items and sounds](compatibility/7.0.md#native-item-and-sound-apis-as-of-700), and [stored items](compatibility/7.0.md#item-descriptions-and-storage-as-of-700).

For APIs removed or changed in 7.0, see the command, text, GUI and item migrations above, plus
[notifications, toasts and holograms](compatibility/7.0.md#notification-service-migration),
[removed data-store overloads](compatibility/7.0.md#removed-data-store-overloads-as-of-650), and
[removed class-name audit and security APIs](compatibility/7.0.md#class-name-filter-audit-and-no-op-securitypolicy-methods-removed-as-of-700).

## Notes by version and topic

Each minor version has its own page. Three more pages cover rules that apply across 7.x.
Links to sections that moved still work: they lead to the matching entry under [Moved sections](#moved-sections).

| Page | Covers |
|---|---|
| [7.17](compatibility/7.17.md) | Changes in 7.17 |
| [7.16](compatibility/7.16.md) | Changes in 7.16 |
| [7.15](compatibility/7.15.md) | Changes in 7.15 and its patches |
| [7.14](compatibility/7.14.md) | Changes in 7.14 and its patches |
| [7.13](compatibility/7.13.md) | Changes in 7.13 and its patches |
| [7.12](compatibility/7.12.md) | Changes in 7.12 and its patches |
| [7.11](compatibility/7.11.md) | Changes in 7.11 |
| [7.10](compatibility/7.10.md) | Changes in 7.10 and its patches |
| [7.9](compatibility/7.9.md) | Changes in 7.9 |
| [7.8](compatibility/7.8.md) | Changes in 7.8 |
| [7.7](compatibility/7.7.md) | Changes in 7.7 and its patches |
| [7.6](compatibility/7.6.md) | Changes in 7.6 |
| [7.5](compatibility/7.5.md) | Changes in 7.5 |
| [7.4](compatibility/7.4.md) | Changes in 7.4 |
| [7.3](compatibility/7.3.md) | Changes in 7.3 |
| [7.2](compatibility/7.2.md) | Changes in 7.2 |
| [7.1](compatibility/7.1.md) | Changes in 7.1 |
| [7.0](compatibility/7.0.md) | Upgrading from 6.x and everything changed in 7.0.0 |
| [Configuration files](compatibility/configuration.md) | How the framework reads and writes configuration files |
| [UltiCloud and the panel](compatibility/ulticloud.md) | UltiCloud, the panel connection and remote commands |
| [Runtime behavior](compatibility/behavior.md) | Storage, transactions, module loading and other runtime behavior that started in 6.x |

## What the version number means

### New public API baseline: 7.0.0

**7.0.0 establishes a new baseline and does not compare against 6.x.** The japicmp check was
intentionally skipped only for `7.0.0-SNAPSHOT` and the `7.0.0` release. The `7.1.0-SNAPSHOT` build restored comparison against
the published `7.0.0` artifact. As of `7.2.0-SNAPSHOT`, `mvn -B clean verify` compares against
`7.1.0` from Maven Central.
As of `7.3.0-SNAPSHOT`, `mvn -B clean verify` compares against `7.2.0` from Maven Central.
As of `7.4.0-SNAPSHOT`, `mvn -B clean verify` compares against `7.3.0` from Maven Central.
As of `7.5.0-SNAPSHOT`, `mvn -B clean verify` compares against `7.4.0` from Maven Central.
As of `7.6.0-SNAPSHOT`, `mvn -B clean verify` compares against `7.5.0` from Maven Central.
As of `7.7.0-SNAPSHOT`, `mvn -B clean verify` compares against `7.6.0` from Maven Central.
As of `7.7.1-SNAPSHOT`, `mvn -B clean verify` compares against `7.7.0` from Maven Central.
As of `7.7.2-SNAPSHOT`, `mvn -B clean verify` compares against `7.7.1` from Maven Central.
As of `7.7.3-SNAPSHOT`, `mvn -B clean verify` compares against `7.7.2` from Maven Central.
As of `7.7.4-SNAPSHOT`, `mvn -B clean verify` compares against `7.7.3` from Maven Central.
As of `7.8.0-SNAPSHOT`, `mvn -B clean verify` compares against `7.7.4` from Maven Central.
As of `7.9.0-SNAPSHOT`, `mvn -B clean verify` compares against `7.8.0` from Maven Central.
As of `7.10.0-SNAPSHOT`, `mvn -B clean verify` compares against `7.9.0` from Maven Central.
As of `7.10.1-SNAPSHOT`, `mvn -B clean verify` compares against `7.10.0` from Maven Central.
As of `7.11.0`, `mvn -B clean verify` compares against `7.10.1` from Maven Central.
As of `7.12.0`, `mvn -B clean verify` compares against `7.11.0` from Maven Central.
As of `7.12.1`, `mvn -B clean verify` compares against `7.12.0` from Maven Central.
As of `7.12.2`, `mvn -B clean verify` compares against `7.12.1` from Maven Central.
As of `7.13.0`, `mvn -B clean verify` compares against `7.12.2` from Maven Central.
As of `7.13.1`, `mvn -B clean verify` compares against `7.13.0` from Maven Central.
As of `7.14.0`, `mvn -B clean verify` compares against `7.13.1` from Maven Central.
As of `7.14.1`, `mvn -B clean verify` compares against `7.14.0` from Maven Central.
As of `7.15.0`, `mvn -B clean verify` compares against `7.14.1` from Maven Central.
As of `7.15.1`, `mvn -B clean verify` compares against `7.15.0` from Maven Central.
As of `7.15.2`, `mvn -B clean verify` compares against `7.15.1` from Maven Central.
As of `7.16.0`, `mvn -B clean verify` compares against `7.15.2` from Maven Central.
As of `7.16.1-SNAPSHOT`, `mvn -B clean verify` compares against `7.16.0` from Maven Central.
Default build tests and the registry generator reject later versions with comparison disabled or a
baseline older than 7.0.0. Subsequent releases compare against the previous released baseline.

The five compatibility rules for non-experimental public API continue unchanged in 7.x, with
**“published” starting at 7.0.0**:

1. Do not change a published public API signature.
2. Add parameters through overloads, retaining the old signature.
3. Deprecate cautiously.
4. Mark deprecations with `@Deprecated(since = "…", forRemoval = true)`.
5. Remove an API only on that annotation's authority and after at least one MINOR release has
   passed since the warning first shipped (no earlier than 7.0.0 for this baseline).

The 6.x registry and removal records are frozen in [`compatibility/archive/6.x/`](compatibility/archive/6.x/).
They are read-only history, not input to the active generator. The active `compatibility/deprecations.json`
and `compatibility/DEPRECATIONS.md` started from the 7.0.0 source declarations. With the comparison
restored, the generator cross-checks the active ledger against the japicmp report.
The remaining 6.x deprecation annotations keep their original metadata; their presence does not
implicitly authorize deleting those APIs in 7.0. The [historical 6.x examples and exceptions](https://github.com/UltiKits/UltiTools-Reborn/blob/6.x/COMPATIBILITY.md)
explain that release line, not an exception to these five 7.x rules.

**This project's version numbers are a product-stage signal, not a strict semver contract.**

- **PATCH**: small updates and urgent fixes. No public API is removed.
- **MINOR**: feature evolution. **May include removal of public API.**
- **MAJOR**: reserved for a change of direction at the framework level. It will not be issued
  merely to clean up deprecated API.

Runtime libraries (the Paper loader) follow their own versioning,
not this framework's version-number contract.

Packages and types marked `@ApiStatus.Internal` are not part of the removal list even when
japicmp's exclusion list carries an entry for them — japicmp does not act on `@ApiStatus` here,
so an internal-only removal still needs an exclusion entry to keep the binary-compatibility gate
green, but it was never public API and its removal is not a compatibility event.

APIs marked `@ApiStatus.Experimental` may change or be removed in any 7.x minor release.
A patch may correct experimental behavior under the [behavioral exceptions](#behavioral-changes-that-need-no-migration-period) without removing the API or changing its signature.
Each change is listed in that release's compatibility notes. Japicmp still checks these APIs,
and every breaking change must be declared individually; the annotation is not an exclusion.

The 6.x removal list is frozen in [`compatibility/archive/6.x/DEPRECATIONS.md`](compatibility/archive/6.x/DEPRECATIONS.md)
(machine-readable: `compatibility/archive/6.x/deprecations.json`), outside the active generator's inputs.
The active registry is generated at `mvn verify` from current source deprecation annotations;
when japicmp is enabled, disagreements with its binary-compatibility report fail the build.
During the 7.0.0 baseline reset it is source-only; after comparison is re-enabled, history accumulates
within the new baseline. `DeprecationRegistryGenerator` remains mandatory and is compiled into
`target/buildtools-classes` independently of test compilation. Both `mvn verify -DskipTests` and
`mvn verify -Dmaven.test.skip=true` still generate `compatibility/DEPRECATIONS.md` and
`compatibility/deprecations.json`: neither flag skips registry generation or the post-7.0.0 re-enable guard.

- [`compatibility/DEPRECATIONS.md`](compatibility/DEPRECATIONS.md) — the active generated registry,
  starting from current declarations at 7.0.0. The frozen 6.x registry is
  [`compatibility/archive/6.x/DEPRECATIONS.md`](compatibility/archive/6.x/DEPRECATIONS.md).
  Historical replacements may themselves have been removed later; use the 7.0 migration sections for the current migration target.

- [`compatibility/archive/6.x/records/6.3.0.md`](compatibility/archive/6.x/records/6.3.0.md) — the 6.3.0 cycle's
  behavioural record: what each removal actually deletes, its replacement, and — per this
  document's own downstream-diagnostic design — exactly what an un-recompiled downstream JAR
  sees.

### When a public API becomes eligible for removal

An API is placed on the removal list only when both of the following hold:

1. It carries `@Deprecated(since = "…", forRemoval = true)` in the source;
2. At least one MINOR release has passed since **the first release that carried that annotation**.

The clock in condition 2 starts at the version where the warning actually reached you, not at the
value written in `since`. `since` expresses when we consider the API to have become deprecated and
can be backfilled; the starting point cannot. The registry (`compatibility/DEPRECATIONS.md`) records each entry's `since` value as written in the source. It does
not record the first release that carried the annotation; that release is the one the clock counts from.

These two conditions are the complete basis for removal. Downstream usage counts are not part
of it. The usage figures recorded for each removal (in `compatibility/archive/6.x/records/6.3.0.md`) are
informational: they tell you which removals carried real migration cost, but "zero references"
only proves that nobody in the repositories we can see uses it, not that no third party outside
the organization does.

`forRemoval` is used rather than a bare `@Deprecated` because javac's `-Xlint:removal` has been **on
by default since JDK 9**, while `-Xlint:deprecation` is **off by default**. An API marked
`forRemoval` is reported by name at every use site in your build; one marked only `@Deprecated`
produces a single summary line with no API name and no line number. We therefore treat "you were
warned by name" as a precondition for removal.

### Two deliberate deviations from semver

The `MAJOR.MINOR.PATCH` format invites [semver](https://semver.org/spec/v2.0.0.html) expectations.
Two of ours differ from the specification, and we name them here:

- **Timing of removal.** Semver waits for the next MAJOR after deprecation; this project removes in
  a MINOR once one MINOR has passed. If you need a strict binary compatibility guarantee, pin an
  exact PATCH version.
- **Runtime changes.** A bug fix alone does not justify skipping the migration period.
  The [behavioral policy](#behavioral-changes-that-need-no-migration-period) lists the exceptions.

### This section covers the framework's own version number only

The rules above apply to `UltiTools-API` itself. Versioning your own module is a separate contract,
decided by whether a server owner has to do anything after dropping in the new JAR. See
[Module versioning](https://dev.ultikits.com/guide/advanced/module-versioning.html)
([Chinese translation](https://dev.ultikits.com/zh/guide/advanced/module-versioning.html)).

The two are intentionally different, and should not be unified. The difference lies in what the
version number is used for:

- The framework's version number is **resolved and linked against**. Maven uses it to select an
  artifact, and already-compiled downstream plugins link against its classes at runtime. Both are
  compatibility questions.
- A module's version number is also machine-read, but **only for ordering**.
  `PluginManager.register(...)` compares versions for live replacement of a loaded module.
  At startup, file-name order determines which admitted JAR supplies a duplicate main class.
  `UpdateManager.checkModuleUpdates` compares versions to report available updates. Both version
  checks use `VersionComparatorUtil.compare`. **Neither inspects whether the difference is MAJOR,
  MINOR or PATCH.** Modules are also not published to Maven and are not linked against by anything.

So: the *ordering* of module version numbers is consumed by machines, while the *meaning* of
MAJOR/MINOR/PATCH is not — that part is addressed to server owners. On the framework side both are
machine-consumed, which is why its version number does not have the same freedom.

Libraries the framework delivers at runtime through its Paper loader (see [Where runtime dependencies come from](#where-runtime-dependencies-come-from))
are not covered by the framework's version number either. They keep their own versioning, and a
framework MINOR or PATCH release may move one of them to a new major version; that release's notes
and its entry in this file name the library's removals. A module that calls such a library directly declares it itself and checks those notes when
the framework moves it.

## Declaring the dependency

Replace `VERSION` in either example with the exact [Maven Central release](https://central.sonatype.com/artifact/com.ultikits/UltiTools-API)
you build against. Check the [Paper and Java baseline](compatibility/7.0.md#paper-and-java-baseline-as-of-700).
For the earlier `6.5.0` release, use the [6.x compatibility guide](https://github.com/UltiKits/UltiTools-Reborn/blob/6.x/COMPATIBILITY.md).

Maven:

```xml
<dependency>
    <groupId>com.ultikits</groupId>
    <artifactId>UltiTools-API</artifactId>
    <version>VERSION</version>
    <scope>provided</scope>
</dependency>
```

Gradle:

```groovy
compileOnly 'com.ultikits:UltiTools-API:VERSION'
```

**Use `provided` / `compileOnly`.** The POM published to Maven Central is processed by
flatten-maven-plugin and carries no dependency declarations, so placing UltiTools-API in any scope
beyond compile time (Maven `compile`, Gradle `implementation`) gains you no transitive dependencies.
What it does do, if your build has a shade or shadow step, is bundle the framework into
your module or plugin JAR, where it conflicts at runtime with the UltiTools already installed on the server.
Declare the matching `paper-api` separately for code that uses Paper types.

## Behavioral changes

Some changes leave every method signature untouched yet alter how a module or external plugin behaves at runtime: a
method that used to return silently starts throwing, a default value flips, a missing optional
dependency turns from degraded operation into a failed load. Signature comparison tools cannot detect
these. This section explains how we handle them.

### Three kinds of compatibility

Following the taxonomy used by
[OpenJDK CSR](https://wiki.openjdk.org/display/csr/Kinds+of+Compatibility) and
[dotnet/runtime](https://github.com/dotnet/runtime/blob/main/docs/coding-guidelines/breaking-change-definitions.md):

- **Source compatibility** — whether your code still compiles. Removing a type, changing a method's
  parameter list, or adding an abstract method to an interface all break it. Note that **changing a
  return type often does not**: callers usually do not spell out the return type's name, and a
  recompile resolves it.
- **Binary compatibility** — whether your **already-compiled** JAR still loads and runs against the
  new framework. The typical symptom of breaking it is `NoSuchMethodError` or
  `NoClassDefFoundError`. The kind of change that "a recompile resolves" in the previous point is
  fatal to a JAR that is not recompiled.
- **Behavioral compatibility** — it compiles, it loads, but **it does something different**.

The versioning rules govern the *intentional* part of the first two kinds.
This section governs the third kind.

### Behavioral changes that need no migration period

A patch may reject a previously accepted operation or change a default without a migration period when keeping the old behavior could compromise security, corrupt data or act on the wrong rows, repeat a one-time action, silently lose or duplicate registrations, or stall the calling thread for a long time or indefinitely.
For experimental APIs this also covers broken equality contracts and inconsistent ownership of tree nodes.
Each such change must identify the affected version, explain the risk and tell callers how to adapt.

- Correcting behaviour that plainly contradicts the documentation (the docs say it returns
  `Optional.empty()`, the code throws an NPE).
- Tightening the handling of previously undefined input (passing `null` used to be undefined
  behaviour, now it throws `IllegalArgumentException`).
- Changes in performance, memory footprint, log wording, or exception message text.
- Security fixes. These may land in a PATCH without prior notice.

[Runtime behavior](compatibility/behavior.md#changes-made-without-a-migration-period) lists such changes from 6.x that still apply.

### Behavioral changes that do need one

Outside the exceptions above, these changes require a two-step migration period.

- A documented default value flipping.
- Moving from silent degradation to failure (for example, a missing optional dependency was
  previously skipped and is now rejected at load time).
- A change in return-value semantics (previously an empty collection, now `null`, or the reverse).
- A change in the timing or thread of a side effect (previously synchronous, now asynchronous).

The migration period runs in two steps:

- **Version N**: keep the old behaviour, but emit a **one-shot** WARNING when the path is taken. The
  warning text must name the target version and a feedback issue link, for example:

  ```
  [UltiTools] Module <name> relies on the old behaviour of X (<one-line description>).
  This behaviour will change to <new behaviour> in <target version>. See <issue link> to migrate.
  This warning is printed once per startup.
  ```

- **Version N+1**: switch to the new behaviour and remove the warning.

This section follows [PEP 387](https://peps.python.org/pep-0387/); the principle is the same one:
tell people which floor they are standing on before removing it.

## Binary incompatibilities the removal list cannot cover

The removal list only covers changes where somebody knew they were changing an API. Both of its
preconditions — carrying `@Deprecated(forRemoval = true)` and having crossed one MINOR — require the
author to recognise the change as an API change in the first place. One class of change does not meet
that precondition: to its author it is not an API change at all, yet it alters the **JVM method
descriptor** of a public method. Such a change necessarily breaks binary compatibility while
possibly not breaking source compatibility at all, and therefore bypasses every process that assumes
somebody will notice.

A second, narrower class also cannot go on the removal list, for a different reason: the method is
not removed at all, so there is no eventual deletion event to annotate with `@Deprecated(forRemoval =
true)` and no descriptor change either. Adding `final` to a public method is exactly this — the
method's name, return type and parameter types are all unchanged, so the removal list's two
preconditions have no target, yet japicmp still reports it (`METHOD_NOW_FINAL`) because a subclass
that overrode the method can no longer be loaded at all. The removal-list mechanism still cannot express it, because nothing was
removed for the annotation to describe.

### What this means for you

**Pinning low is not the same as being safe.**
[Module versioning](https://dev.ultikits.com/guide/advanced/module-versioning) states that compiling
against an older API will not produce a `NoSuchMethodError` by reaching something newer. That
statement still holds, but it only rules out one direction of cause. The reverse direction — the
framework changing its own descriptors — produces the same exception.

**Raising the pin does only half of the job, and it is the half nobody checks.** These are two
independent numbers and should not be treated as one:

| Number | Determines | Who checks it |
|---|---|---|
| The `UltiTools-API` version in `pom.xml` | Which version's descriptors your bytecode records | Nobody. It is `provided`, does not enter the JAR, and the framework cannot see it at runtime |
| `api-version` in `plugin.yml` | The declared runtime floor | On 7.0, `PluginManager.loadPluginMainClass` refuses a declared integer below `700` before loading the main class; `isUltiToolsVersionCompatible` still refuses a higher level than the installed framework. `/upm` installs only integer levels from `700` through the framework's level and rejects missing declarations. Manual loading also rejects missing, empty and non-integer declarations before main-class resolution and excludes their JARs from the shared class path. Of the two numbers, this is the only one checked |

So "the pin is the floor" is wrong: raising the pin does not raise the floor. An artifact compiled
against a new framework while still declaring an old `api-version` is **let through** by an old
server, and then fails on the first call into a new descriptor — the same `NoSuchMethodError`, in the
opposite direction. **Both numbers must move together.**

To check this yourself, the question is **which symbols the artifact actually references**, not what
the POM says. Unpack your module JAR and the framework JAR for the version you declare in
`api-version`, export the `com/ultikits/ultitools/**` methods and descriptors your module references
with `javap -p -c`, and compare them against `javap -p -s` output from the framework JAR. A ready-made
script is linked from [issue #284](https://github.com/UltiKits/UltiTools-Reborn/issues/284).

**A mismatch does not automatically mean "`api-version` is too low". There are two causes, and the
fixes are opposite.** Look at which version's types the missing symbol mentions:

| The missing symbol references | What it indicates | Fix |
|---|---|---|
| A **new** type (such as `BaseDataEntity`) | The artifact is newer than the floor it declares | **Raise `api-version`**; leave the pin alone |
| An **old** type (such as `AbstractDataEntity`) | The artifact is older than the floor it declares; the pin has not kept up | **Raise the pin and recompile.** Raising `api-version` does not help and makes it worse |

The complete fix is therefore: raise the pin, recompile, **raise `api-version` to the corresponding
API level as well**, and accept the consequences that follow.

What cannot span both sides is, precisely, **the artifact that statically calls the method**.
Descriptors are written into the call site at compile time, so one call site can only match one side.
Three options follow, in increasing cost:

1. **Accept the raised floor** (the default choice). Old servers stay on the old JAR; the new JAR
   serves the new framework only.
2. **Ship separate artifacts per framework range.** This means maintaining two release lines.

In other words, the guidance elsewhere in this document — that a lagging pin is a normal state and
does not need to be changed for its own sake — **does not apply here**. That guidance says not to move
the pin without a reason; a descriptor change is a reason.

Re-verify your module whenever you raise its pin or its `api-version`.

### A floor no linker enforces: config-bound `@Scheduled` and `@CmdCD` (6.3.0)

`@Scheduled(config = ..., periodKey = ..., delayKey = ...)` and `@CmdCD(config = ..., key = ...)`
read an interval or cooldown from a module config key (#531).

**Config-bound async scheduling (#535).** `async = true` can be combined with a binding. A synchronous
trigger records its fire tick on the main thread, where `/ul reload` also runs, before dispatching the
method body with a one-tick async delay (50 ms of wall-clock time, not a server tick). Reload preserves the trigger's cycle (last observed fire + new period, or next
tick if overdue), not the worker's start/completion time, and leaves work already dispatched alone.
Slow async bodies may overlap and must not use thread-unsafe Bukkit APIs. Unload cancels the trigger
and queued workers; a body already executing may finish.

**A bound field must not also carry a module `@Range`.** The binding's own range is the field's
range: 1 to `Integer.MAX_VALUE / 20` seconds for a period or delay, and 0 (no cooldown) to
`Integer.MAX_VALUE` for a cooldown. A panel write outside it is refused like a `@Range` violation.
An out-of-range value on `/ul reload` keeps the running value and logs a WARNING. A `@Range` on the
same field would instead make the configuration reload itself fail, which stops the rest of that
module's reload and reports it as failed (a full `/ul reload` still continues with the
next module). A module that already had a `@Range` on a field it now binds should drop it; the binding’s range takes
over.

A failure part-way through a config-bound timing refresh is reported honestly: updates applied
before the failure remain in effect, and the remaining updates did not complete. Tasks and executors are still
updated individually; no rollback or lifecycle reordering is introduced. The framework-owned timer/cooldown rules
and incomplete-config reasons in reload reports follow the server's language, including Chinese; arbitrary exception
messages supplied by other code are not translated.

**Known limitation — internal cooldown state.** Modules must not modify `ConfigBoundCooldownState` or separate its
paired source and running-seconds maps. They are framework-internal state initialized together. If an extension
breaks that pairing, a refusal report can display `null` seconds instead of a running value; the framework does not
repair this unsupported state or invent a fallback cooldown. A normal reload of a null or invalid configured value
retains its already-initialized running cooldown instead.

## Support matrix

The server and Java requirements below were introduced in **7.0.0**. Each framework version targets one latest Paper version;
older servers are not promised compatibility.

| Item | Value |
|---|---|
| Server | Paper (plain Spigot is not supported — the code uses Adventure `Component` throughout) |
| Build JDK | 25 |
| Bytecode target | Java 25 (`--release 25`, class major 69) |
| `api-version` in the framework's `paper-plugin.yml` | `26.3` (Paper API level, not a module's integer UltiTools API level) |
| `api-version` in a module's `plugin.yml` | An integer UltiTools API level, not the Paper version; 7.0 requires `700` through the running framework API level, inclusive. A declaration outside that range, missing, empty or non-integer is refused before main-class resolution and excluded from the shared class path; `/upm` uses the same minimum rule |
| Target server | Paper 26.3 build 258 (`paper-api:26.3.build.258-stable`); not a minimum-version range |
| Server Java | Java 25, matching the framework bytecode target |
| Modules | 6.x modules declaring levels such as `630` are refused. Rebuild against UltiTools-API 7.0 and declare `api-version: 700`; changing only the declaration does not repair old bytecode. The server rows are the framework's own requirements |

### Module loading on 7.0

See [Module API floor 700 and plain module loading](compatibility/7.0.md#module-api-floor-700-and-plain-module-loading-as-of-700) for admission, duplicate copies and the pending-update upgrade limitation.

The shared module loader uses ordinary parent-first `URLClassLoader` behavior. Module bytecode is
not adapted to a different server API, and neither startup nor an offline launcher audits unresolved
references. Compile against the target Paper and UltiTools-API versions. A missing class or method
produces the JVM's normal `NoClassDefFoundError` or `NoSuchMethodError` when resolution reaches it;
merely increasing `api-version` does not repair a module compiled against removed APIs.

**Observed bean failures still have diagnostics.** If the container actually skips a bean because it
references an absent server class, a warning names the module, bean, missing class and all lost event
handlers, including inherited handlers. Those handlers remain unregistered; unrelated beans continue
loading. Missing-method failures observed during bean creation likewise retain their module/class
summary and exact linkage failure. This does not predict failures in code paths that have not run.
The framework neither substitutes missing capabilities nor renames events, and it does not isolate
individual handlers inside one class.

**Module-author pattern for optional events.** Keep required handlers in a class whose signatures do
not refer to optional server types. Put optional handlers in separate classes outside **every**
`@UltiToolsModule.scanBasePackages` root. Check all declared roots. Probe the optional
event with `Class.forName` before loading/constructing and explicitly registering its listener; do not
make it an automatically scanned IoC component. Unregister manually registered listeners on module
unload. One absent parameter type can prevent reflection of the entire class, so a probe does not
protect required handlers left in that same class.

**Relocate shaded libraries outside the scan roots.** Relocate shaded libraries outside every `scanBasePackages` root (for example
`com.example.libs.gson`), which also keeps the component scan from loading their classes.

For the earlier server support matrix, see the [6.x branch](https://github.com/UltiKits/UltiTools-Reborn/blob/6.x/COMPATIBILITY.md#support-matrix).

### Where runtime dependencies come from

As of 7.0.0 the framework JAR bundles no third-party library.
Every runtime dependency arrives by one of two routes:

| Delivery route | Version decided by | Examples |
|---|---|---|
| The Paper `UltiToolsLoader`, using the coordinates in `ultitools-libraries.txt` | **This repository** | commons-dbutils, Java-WebSocket, ByteBuddy, JavaMail (`com.sun.mail:javax.mail`), HikariCP |
| Shipped by the Paper server itself | **The Paper build the server owner installed** | Gson, MySQL Connector/J, protobuf, slf4j, the SQLite driver, native Adventure, log4j, the Maven resolver Paper uses internally for `libraries:` and its dependencies |

In 7.0, XSeries is no longer supplied by the framework; modules that use it must shade and relocate their own copy.

This boundary determines who fixes a third-party security advisory. For anything in the first
category, pinning a version in this repository is an effective fix. For anything in the second, the
only fix is **upgrading Paper** — no change in `pom.xml` will alter the jar actually loaded on the
server; it only creates the impression that the problem has been fixed.

Note that Maven's `provided` scope is **not** this boundary: the dependencies of both routes that the
framework compiles against are declared `provided` in `pom.xml` (for example HikariCP from the first, Gson from the
second), and the Paper-shipped libraries it does not compile against are not declared at all. What decides the
category is whether the dependency appears in the Paper loader's coordinate list, not the scope.

Server owners are advised to keep up with Paper builds, security builds in particular.

## Feedback

If you disagree with this policy, or your module or external plugin is affected by an API removed or changed in 7.0 (see the [command](compatibility/7.0.md#command-engine-as-of-700), [text](compatibility/7.0.md#legacy-text-system-removed-as-of-700),
[GUI](compatibility/7.0.md#legacy-chest-pages-and-confirmation-widgets-removed-as-of-700), [item and sound](compatibility/7.0.md#native-item-and-sound-apis-as-of-700),
[stored item](compatibility/7.0.md#item-descriptions-and-storage-as-of-700), [notification](compatibility/7.0.md#notification-service-migration),
[data store](compatibility/7.0.md#removed-data-store-overloads-as-of-650), and [security](compatibility/7.0.md#class-name-filter-audit-and-no-op-securitypolicy-methods-removed-as-of-700) migrations), please open a
[GitHub issue](https://github.com/UltiKits/UltiTools-Reborn/issues).

## Moved sections

These sections used to be in this file. Each entry keeps the old link working.

### Sections in 7.16

- <a id="716"></a>[7.16](compatibility/7.16.md#716)
- <a id="forms-and-confirmations-716"></a>[Forms and confirmations (7.16)](compatibility/7.16.md#forms-and-confirmations-716)
- <a id="panel-appearance-716"></a>[Panel appearance (7.16)](compatibility/7.16.md#panel-appearance-716)
- <a id="icons-and-resource-packs-716"></a>[Icons and resource packs (7.16)](compatibility/7.16.md#icons-and-resource-packs-716)
- <a id="pages-and-actions-716"></a>[Pages and actions (7.16)](compatibility/7.16.md#pages-and-actions-716)
- <a id="user-interfaces-and-messages-716"></a>[User interfaces and messages (7.16)](compatibility/7.16.md#user-interfaces-and-messages-716)
- <a id="test-kit-716"></a>[Test kit (7.16)](compatibility/7.16.md#test-kit-716)

### Sections in 7.15

- <a id="715"></a>[7.15](compatibility/7.15.md#715)
- <a id="storage-715"></a>[Storage (7.15)](compatibility/7.15.md#storage-715)
- <a id="user-interfaces-and-messages-715"></a>[User interfaces and messages (7.15)](compatibility/7.15.md#user-interfaces-and-messages-715)
- <a id="module-loading-and-components-715"></a>[Module loading and components (7.15)](compatibility/7.15.md#module-loading-and-components-715)

### Sections in 7.14

- <a id="714"></a>[7.14](compatibility/7.14.md#714)
- <a id="additional-changes-in-7141"></a>[Additional changes in 7.14.1](compatibility/7.14.md#additional-changes-in-7141)
  - <a id="players-7141"></a>[Players (7.14.1)](compatibility/7.14.md#players-7141)
  - <a id="storage-7141"></a>[Storage (7.14.1)](compatibility/7.14.md#storage-7141)
  - <a id="configuration-7141"></a>[Configuration (7.14.1)](compatibility/7.14.md#configuration-7141)
  - <a id="events-and-listeners-7141"></a>[Events and listeners (7.14.1)](compatibility/7.14.md#events-and-listeners-7141)
  - <a id="commands-and-economy-7141"></a>[Commands and economy (7.14.1)](compatibility/7.14.md#commands-and-economy-7141)
  - <a id="messages-7141"></a>[Messages (7.14.1)](compatibility/7.14.md#messages-7141)
  - <a id="module-loading-and-components-7141"></a>[Module loading and components (7.14.1)](compatibility/7.14.md#module-loading-and-components-7141)
  - <a id="error-reports-and-utilities-7141"></a>[Error reports and utilities (7.14.1)](compatibility/7.14.md#error-reports-and-utilities-7141)
  - <a id="test-kit-7141"></a>[Test kit (7.14.1)](compatibility/7.14.md#test-kit-7141)
- <a id="placeholders-714"></a>[Placeholders (7.14)](compatibility/7.14.md#placeholders-714)
- <a id="players-714"></a>[Players (7.14)](compatibility/7.14.md#players-714)
- <a id="storage-714"></a>[Storage (7.14)](compatibility/7.14.md#storage-714)
  - <a id="data-snapshots-714"></a>[Data snapshots (7.14)](compatibility/7.14.md#data-snapshots-714)
- <a id="test-kit-714"></a>[Test kit (7.14)](compatibility/7.14.md#test-kit-714)

### Sections in 7.13

- <a id="713"></a>[7.13](compatibility/7.13.md#713)
- <a id="additional-changes-in-7131"></a>[Additional changes in 7.13.1](compatibility/7.13.md#additional-changes-in-7131)
  - <a id="commands-7131"></a>[Commands (7.13.1)](compatibility/7.13.md#commands-7131)
  - <a id="user-interfaces-and-messages-7131"></a>[User interfaces and messages (7.13.1)](compatibility/7.13.md#user-interfaces-and-messages-7131)
  - <a id="recipes-7131"></a>[Recipes (7.13.1)](compatibility/7.13.md#recipes-7131)
  - <a id="placeholders-7131"></a>[Placeholders (7.13.1)](compatibility/7.13.md#placeholders-7131)
  - <a id="ulticloud-and-mail-7131"></a>[UltiCloud and mail (7.13.1)](compatibility/7.13.md#ulticloud-and-mail-7131)
- <a id="commands-713"></a>[Commands (7.13)](compatibility/7.13.md#commands-713)
  - <a id="ul-list-also-shows-what-did-not-start-713"></a>[`/ul list` also shows what did not start (7.13)](compatibility/7.13.md#ul-list-also-shows-what-did-not-start-713)
- <a id="user-interfaces-and-messages-713"></a>[User interfaces and messages (7.13)](compatibility/7.13.md#user-interfaces-and-messages-713)
- <a id="configuration-713"></a>[Configuration (7.13)](compatibility/7.13.md#configuration-713)
- <a id="scheduling-713"></a>[Scheduling (7.13)](compatibility/7.13.md#scheduling-713)
- <a id="module-loading-and-components-713"></a>[Module loading and components (7.13)](compatibility/7.13.md#module-loading-and-components-713)

### Sections in 7.12

- <a id="712"></a>[7.12](compatibility/7.12.md#712)
- <a id="additional-changes-in-7122"></a>[Additional changes in 7.12.2](compatibility/7.12.md#additional-changes-in-7122)
  - <a id="commands-7122"></a>[Commands (7.12.2)](compatibility/7.12.md#commands-7122)
  - <a id="module-loading-7122"></a>[Module loading (7.12.2)](compatibility/7.12.md#module-loading-7122)
  - <a id="configuration-7122"></a>[Configuration (7.12.2)](compatibility/7.12.md#configuration-7122)
  - <a id="user-interfaces-7122"></a>[User interfaces (7.12.2)](compatibility/7.12.md#user-interfaces-7122)
- <a id="additional-changes-in-7121"></a>[Additional changes in 7.12.1](compatibility/7.12.md#additional-changes-in-7121)
  - <a id="data-and-storage-7121"></a>[Data and storage (7.12.1)](compatibility/7.12.md#data-and-storage-7121)
  - <a id="commands-7121"></a>[Commands (7.12.1)](compatibility/7.12.md#commands-7121)
  - <a id="module-loading-7121"></a>[Module loading (7.12.1)](compatibility/7.12.md#module-loading-7121)
  - <a id="start-up-7121"></a>[Start-up (7.12.1)](compatibility/7.12.md#start-up-7121)
  - <a id="events-and-panel-7121"></a>[Events and panel (7.12.1)](compatibility/7.12.md#events-and-panel-7121)
  - <a id="services-and-helpers-7121"></a>[Services and helpers (7.12.1)](compatibility/7.12.md#services-and-helpers-7121)
- <a id="commands-712"></a>[Commands (7.12)](compatibility/7.12.md#commands-712)
  - <a id="ul-schedule-712"></a>[`/ul schedule` (7.12)](compatibility/7.12.md#ul-schedule-712)
- <a id="scheduling-712"></a>[Scheduling (7.12)](compatibility/7.12.md#scheduling-712)
  - <a id="tasks-the-server-runs-on-a-schedule-712"></a>[Tasks the server runs on a schedule (7.12)](compatibility/7.12.md#tasks-the-server-runs-on-a-schedule-712)
  - <a id="managing-the-scheduled-tasks-from-the-panel-712"></a>[Managing the scheduled tasks from the panel (7.12)](compatibility/7.12.md#managing-the-scheduled-tasks-from-the-panel-712)
- <a id="events-and-panel-712"></a>[Events and panel (7.12)](compatibility/7.12.md#events-and-panel-712)
  - <a id="entities-and-block-entities-by-chunk-712"></a>[Entities and block entities by chunk (7.12)](compatibility/7.12.md#entities-and-block-entities-by-chunk-712)
  - <a id="command-output-with-colours-712"></a>[Command output with colours (7.12)](compatibility/7.12.md#command-output-with-colours-712)
  - <a id="sensitive-commands-the-output-is-redacted-too-712"></a>[Sensitive commands: the output is redacted too (7.12)](compatibility/7.12.md#sensitive-commands-the-output-is-redacted-too-712)
  - <a id="new-reserved-panel-message-names-712"></a>[New reserved panel message names (7.12)](compatibility/7.12.md#new-reserved-panel-message-names-712)
  - <a id="transferring-files-with-the-panel-712"></a>[Transferring files with the panel (7.12)](compatibility/7.12.md#transferring-files-with-the-panel-712)
  - <a id="new-capability-constant-and-the-limit-on-capability-names-712"></a>[New `Capability` constant and the limit on capability names (7.12)](compatibility/7.12.md#new-capability-constant-and-the-limit-on-capability-names-712)
- <a id="module-loading-and-components-712"></a>[Module loading and components (7.12)](compatibility/7.12.md#module-loading-and-components-712)

### Sections in 7.11

- <a id="711"></a>[7.11](compatibility/7.11.md#711)
- <a id="data-and-storage-711"></a>[Data and storage (7.11)](compatibility/7.11.md#data-and-storage-711)
- <a id="events-and-panel-711"></a>[Events and panel (7.11)](compatibility/7.11.md#events-and-panel-711)
  - <a id="new-reserved-panel-message-names-711"></a>[New reserved panel message names (7.11)](compatibility/7.11.md#new-reserved-panel-message-names-711)

### Sections in 7.10

- <a id="710"></a>[7.10](compatibility/7.10.md#710)
- <a id="additional-changes-in-7101"></a>[Additional changes in 7.10.1](compatibility/7.10.md#additional-changes-in-7101)
  - <a id="data-and-storage-7101"></a>[Data and storage (7.10.1)](compatibility/7.10.md#data-and-storage-7101)
  - <a id="commands-7101"></a>[Commands (7.10.1)](compatibility/7.10.md#commands-7101)
  - <a id="user-interfaces-7101"></a>[User interfaces (7.10.1)](compatibility/7.10.md#user-interfaces-7101)
  - <a id="configuration-7101"></a>[Configuration (7.10.1)](compatibility/7.10.md#configuration-7101)
  - <a id="module-loading-7101"></a>[Module loading (7.10.1)](compatibility/7.10.md#module-loading-7101)
  - <a id="start-up-7101"></a>[Start-up (7.10.1)](compatibility/7.10.md#start-up-7101)
  - <a id="services-and-helpers-7101"></a>[Services and helpers (7.10.1)](compatibility/7.10.md#services-and-helpers-7101)
  - <a id="test-kit-7101"></a>[Test kit (7.10.1)](compatibility/7.10.md#test-kit-7101)
- <a id="data-and-storage-710"></a>[Data and storage (7.10)](compatibility/7.10.md#data-and-storage-710)
- <a id="commands-710"></a>[Commands (7.10)](compatibility/7.10.md#commands-710)
- <a id="user-interfaces-710"></a>[User interfaces (7.10)](compatibility/7.10.md#user-interfaces-710)
- <a id="configuration-710"></a>[Configuration (7.10)](compatibility/7.10.md#configuration-710)
- <a id="scheduling-710"></a>[Scheduling (7.10)](compatibility/7.10.md#scheduling-710)
- <a id="events-and-panel-710"></a>[Events and panel (7.10)](compatibility/7.10.md#events-and-panel-710)
- <a id="module-loading-and-components-710"></a>[Module loading and components (7.10)](compatibility/7.10.md#module-loading-and-components-710)
- <a id="services-and-helpers-710"></a>[Services and helpers (7.10)](compatibility/7.10.md#services-and-helpers-710)
- <a id="test-kit-710"></a>[Test kit (7.10)](compatibility/7.10.md#test-kit-710)

### Sections in 7.9

- <a id="79"></a>[7.9](compatibility/7.9.md#79)
- <a id="data-and-storage-79"></a>[Data and storage (7.9)](compatibility/7.9.md#data-and-storage-79)
- <a id="commands-79"></a>[Commands (7.9)](compatibility/7.9.md#commands-79)
- <a id="user-interfaces-and-shutdown-messages-79"></a>[User interfaces and shutdown messages (7.9)](compatibility/7.9.md#user-interfaces-and-shutdown-messages-79)
- <a id="events-and-panel-79"></a>[Events and panel (7.9)](compatibility/7.9.md#events-and-panel-79)
- <a id="module-loading-79"></a>[Module loading (7.9)](compatibility/7.9.md#module-loading-79)
- <a id="security-and-logging-79"></a>[Security and logging (7.9)](compatibility/7.9.md#security-and-logging-79)

### Sections in 7.8

- <a id="78"></a>[7.8](compatibility/7.8.md#78)
- <a id="data-and-storage-78"></a>[Data and storage (7.8)](compatibility/7.8.md#data-and-storage-78)
- <a id="commands-78"></a>[Commands (7.8)](compatibility/7.8.md#commands-78)
- <a id="user-interfaces-and-messages-78"></a>[User interfaces and messages (7.8)](compatibility/7.8.md#user-interfaces-and-messages-78)
- <a id="configuration-78"></a>[Configuration (7.8)](compatibility/7.8.md#configuration-78)
- <a id="events-and-panel-78"></a>[Events and panel (7.8)](compatibility/7.8.md#events-and-panel-78)
- <a id="module-loading-78"></a>[Module loading (7.8)](compatibility/7.8.md#module-loading-78)

### Sections in 7.7

- <a id="77"></a>[7.7](compatibility/7.7.md#77)
- <a id="additional-changes-in-772"></a>[Additional changes in 7.7.2](compatibility/7.7.md#additional-changes-in-772)
- <a id="sqlite-and-mysql-string-ids-1441"></a>[SQLite and MySQL string IDs (#1441)](compatibility/7.7.md#sqlite-and-mysql-string-ids-1441)
- <a id="json-conditions-and-row-identity"></a>[JSON conditions and row identity](compatibility/7.7.md#json-conditions-and-row-identity)
- <a id="relational-existence-checks"></a>[Relational existence checks](compatibility/7.7.md#relational-existence-checks)
- <a id="stored-nulls-in-mapped-entities-1456"></a>[Stored nulls in mapped entities (#1456)](compatibility/7.7.md#stored-nulls-in-mapped-entities-1456)
- <a id="declarative-gui-render-nodes-experimental"></a>[Declarative GUI render nodes (experimental)](compatibility/7.7.md#declarative-gui-render-nodes-experimental)
- <a id="concurrent-data-operator-lookups"></a>[Concurrent data operator lookups](compatibility/7.7.md#concurrent-data-operator-lookups)
- <a id="adding-mapped-sql-columns-1447"></a>[Adding mapped SQL columns (#1447)](compatibility/7.7.md#adding-mapped-sql-columns-1447)
- <a id="storage-returns-and-item-delivery"></a>[Storage returns and item delivery](compatibility/7.7.md#storage-returns-and-item-delivery)
- <a id="configuration-maps-and-directory-registration"></a>[Configuration maps and directory registration](compatibility/7.7.md#configuration-maps-and-directory-registration)
- <a id="scanned-components"></a>[Scanned components](compatibility/7.7.md#scanned-components)
- <a id="gson-tree-fields-in-sql-text-columns-1602"></a>[Gson tree fields in SQL text columns (#1602)](compatibility/7.7.md#gson-tree-fields-in-sql-text-columns-1602)
- <a id="bean-registry-lifetime-and-instantiation-extensions"></a>[Bean registry lifetime and instantiation extensions](compatibility/7.7.md#bean-registry-lifetime-and-instantiation-extensions)
- <a id="render-node-ownership-experimental"></a>[Render node ownership (experimental)](compatibility/7.7.md#render-node-ownership-experimental)
- <a id="framework-diagnostics"></a>[Framework diagnostics](compatibility/7.7.md#framework-diagnostics)
- <a id="module-activation-and-listener-ownership"></a>[Module activation and listener ownership](compatibility/7.7.md#module-activation-and-listener-ownership)
- <a id="live-module-registration"></a>[Live module registration](compatibility/7.7.md#live-module-registration)
- <a id="command-alias-completion"></a>[Command alias completion](compatibility/7.7.md#command-alias-completion)
- <a id="embedded-data-packs"></a>[Embedded data packs](compatibility/7.7.md#embedded-data-packs)
- <a id="pending-module-changes"></a>[Pending module changes](compatibility/7.7.md#pending-module-changes)
- <a id="selection-and-ui-lifecycle"></a>[Selection and UI lifecycle](compatibility/7.7.md#selection-and-ui-lifecycle)
- <a id="panel-runtime"></a>[Panel runtime](compatibility/7.7.md#panel-runtime)
- <a id="player-link-completion-delivery"></a>[Player-link completion delivery](compatibility/7.7.md#player-link-completion-delivery)
- <a id="real-server-test-kit-experimental"></a>[Real-server test kit (experimental)](compatibility/7.7.md#real-server-test-kit-experimental)
- <a id="in-process-test-kit-diagnostics"></a>[In-process test kit diagnostics](compatibility/7.7.md#in-process-test-kit-diagnostics)

### Sections in 7.6

- <a id="76"></a>[7.6](compatibility/7.6.md#76)
- <a id="public-bean-registry"></a>[Public bean registry](compatibility/7.6.md#public-bean-registry)
- <a id="selection-api-experimental"></a>[Selection API (experimental)](compatibility/7.6.md#selection-api-experimental)
- <a id="player-link-completion-delivery-1"></a>[Player-link completion delivery](compatibility/7.6.md#player-link-completion-delivery)
- <a id="chest-ui-storage-container-gestures"></a>[Chest UI: storage container gestures](compatibility/7.6.md#chest-ui-storage-container-gestures)
- <a id="framework-diagnostics-1"></a>[Framework diagnostics](compatibility/7.6.md#framework-diagnostics)
- <a id="bean-creation-and-lifecycle-ownership"></a>[Bean creation and lifecycle ownership](compatibility/7.6.md#bean-creation-and-lifecycle-ownership)

### Sections in 7.5

- <a id="75"></a>[7.5](compatibility/7.5.md#75)
- <a id="shutdown-errors"></a>[Shutdown errors](compatibility/7.5.md#shutdown-errors)
- <a id="bean-instantiation-extensions"></a>[Bean instantiation extensions](compatibility/7.5.md#bean-instantiation-extensions)
- <a id="ancestor-owned-singleton-aliases"></a>[Ancestor-owned singleton aliases](compatibility/7.5.md#ancestor-owned-singleton-aliases)

### Sections in 7.4

- <a id="74"></a>[7.4](compatibility/7.4.md#74)
- <a id="chest-ui-repeated-clicks"></a>[Chest UI: repeated clicks](compatibility/7.4.md#chest-ui-repeated-clicks)
- <a id="chest-ui-storage-container-gestures-1"></a>[Chest UI: storage container gestures](compatibility/7.4.md#chest-ui-storage-container-gestures)
- <a id="commands-verbatim-arguments-and-permission-diagnosis"></a>[Commands: verbatim arguments and permission diagnosis](compatibility/7.4.md#commands-verbatim-arguments-and-permission-diagnosis)
- <a id="commands-error-handling-and-failure-reports"></a>[Commands: error handling and failure reports](compatibility/7.4.md#commands-error-handling-and-failure-reports)
- <a id="error-reports-notifications-and-message-references"></a>[Error reports, notifications and message references](compatibility/7.4.md#error-reports-notifications-and-message-references)
- <a id="player-link-event-handlers"></a>[Player-link event handlers](compatibility/7.4.md#player-link-event-handlers)
- <a id="container-re-registration"></a>[Container re-registration](compatibility/7.4.md#container-re-registration)
- <a id="documentation-only-notes"></a>[Documentation-only notes](compatibility/7.4.md#documentation-only-notes)

### Sections in 7.3

- <a id="73"></a>[7.3](compatibility/7.3.md#73)
- <a id="scheduling"></a>[Scheduling](compatibility/7.3.md#scheduling)
- <a id="external-plugin-connections"></a>[External plugin connections](compatibility/7.3.md#external-plugin-connections)
- <a id="configuration"></a>[Configuration](compatibility/7.3.md#configuration)
- <a id="chest-ui-and-items"></a>[Chest UI and items](compatibility/7.3.md#chest-ui-and-items)
- <a id="lifecycle-and-services"></a>[Lifecycle and services](compatibility/7.3.md#lifecycle-and-services)
- <a id="diagnostics-and-error-pages"></a>[Diagnostics and error pages](compatibility/7.3.md#diagnostics-and-error-pages)
- <a id="documentation-only-notes-1"></a>[Documentation-only notes](compatibility/7.3.md#documentation-only-notes)
- <a id="commands"></a>[Commands](compatibility/7.3.md#commands)
- <a id="module-uninstall"></a>[Module uninstall](compatibility/7.3.md#module-uninstall)
- <a id="player-link-expiry"></a>[Player-link expiry](compatibility/7.3.md#player-link-expiry)

### Sections in 7.2

- <a id="72"></a>[7.2](compatibility/7.2.md#72)
- <a id="demo-module"></a>[Demo module](compatibility/7.2.md#demo-module)
- <a id="build-verification"></a>[Build verification](compatibility/7.2.md#build-verification)
- <a id="scheduled-task-registration"></a>[Scheduled task registration](compatibility/7.2.md#scheduled-task-registration)
- <a id="configuration-ownership"></a>[Configuration ownership](compatibility/7.2.md#configuration-ownership)
- <a id="external-plugin-reloads"></a>[External plugin reloads](compatibility/7.2.md#external-plugin-reloads)
- <a id="external-plugin-player-links"></a>[External plugin player links](compatibility/7.2.md#external-plugin-player-links)
- <a id="module-and-external-plugin-loading"></a>[Module and external plugin loading](compatibility/7.2.md#module-and-external-plugin-loading)
- <a id="container-assembly-diagnostics"></a>[Container assembly diagnostics](compatibility/7.2.md#container-assembly-diagnostics)
- <a id="automatic-discovery-stays-inside-the-plugins-own-code-source"></a>[Automatic discovery stays inside the plugin's own code source](compatibility/7.2.md#automatic-discovery-stays-inside-the-plugins-own-code-source)
- <a id="ulticloud-capability-declarations"></a>[UltiCloud capability declarations](compatibility/7.2.md#ulticloud-capability-declarations)
- <a id="release-metadata"></a>[Release metadata](compatibility/7.2.md#release-metadata)

### Sections in 7.1

- <a id="71"></a>[7.1](compatibility/7.1.md#71)

### Sections in 7.0

- <a id="70"></a>[7.0](compatibility/7.0.md#70)
- <a id="chest-backend-known-limitations-as-of-700"></a>[Chest backend known limitations (as of 7.0.0)](compatibility/7.0.md#chest-backend-known-limitations-as-of-700)
- <a id="paper-and-java-baseline-as-of-700"></a>[Paper and Java baseline (as of 7.0.0)](compatibility/7.0.md#paper-and-java-baseline-as-of-700)
- <a id="module-api-floor-700-and-plain-module-loading-as-of-700"></a>[Module API floor 700 and plain module loading (as of 7.0.0)](compatibility/7.0.md#module-api-floor-700-and-plain-module-loading-as-of-700)
- <a id="command-engine-as-of-700"></a>[Command engine (as of 7.0.0)](compatibility/7.0.md#command-engine-as-of-700)
  - <a id="source-and-binary-migration"></a>[Source and binary migration](compatibility/7.0.md#source-and-binary-migration)
  - <a id="argument-mapping"></a>[Argument mapping](compatibility/7.0.md#argument-mapping)
  - <a id="replies-ownership-and-lifecycle"></a>[Replies, ownership and lifecycle](compatibility/7.0.md#replies-ownership-and-lifecycle)
  - <a id="command-feedback-and-asynchronous-unload-as-of-700"></a>[Command feedback and asynchronous unload (as of 7.0.0)](compatibility/7.0.md#command-feedback-and-asynchronous-unload-as-of-700)
- <a id="legacy-text-system-removed-as-of-700"></a>[Legacy text system removed (as of 7.0.0)](compatibility/7.0.md#legacy-text-system-removed-as-of-700)
- <a id="legacy-chest-pages-and-confirmation-widgets-removed-as-of-700"></a>[Legacy chest pages and confirmation widgets removed (as of 7.0.0)](compatibility/7.0.md#legacy-chest-pages-and-confirmation-widgets-removed-as-of-700)
  - <a id="module-owned-clickable-chat-prompts"></a>[Module-owned clickable chat prompts](compatibility/7.0.md#module-owned-clickable-chat-prompts)
- <a id="native-item-and-sound-apis-as-of-700"></a>[Native item and sound APIs (as of 7.0.0)](compatibility/7.0.md#native-item-and-sound-apis-as-of-700)
- <a id="item-descriptions-and-storage-as-of-700"></a>[Item descriptions and storage (as of 7.0.0)](compatibility/7.0.md#item-descriptions-and-storage-as-of-700)
  - <a id="item-construction-migration"></a>[Item construction migration](compatibility/7.0.md#item-construction-migration)
  - <a id="item-text-styles"></a>[Item text styles](compatibility/7.0.md#item-text-styles)
  - <a id="stored-item-arrays"></a>[Stored item arrays](compatibility/7.0.md#stored-item-arrays)
    - <a id="stored-item-limitations-and-backups"></a>[Stored-item limitations and backups](compatibility/7.0.md#stored-item-limitations-and-backups)
- <a id="removed-data-store-overloads-as-of-650"></a>[Removed data-store overloads (as of 6.5.0)](compatibility/7.0.md#removed-data-store-overloads-as-of-650)
- <a id="class-name-filter-audit-and-no-op-securitypolicy-methods-removed-as-of-700"></a>[Class-name filter audit and no-op SecurityPolicy methods removed (as of 7.0.0)](compatibility/7.0.md#class-name-filter-audit-and-no-op-securitypolicy-methods-removed-as-of-700)
- <a id="message-catalogues-and-automatic-fallback-as-of-700"></a>[Message catalogues and automatic fallback (as of 7.0.0)](compatibility/7.0.md#message-catalogues-and-automatic-fallback-as-of-700)
  - <a id="external-plugin-messages-as-of-700"></a>[External plugin messages (as of 7.0.0)](compatibility/7.0.md#external-plugin-messages-as-of-700)
- <a id="two-stage-paper-startup-and-known-limitations-as-of-700"></a>[Two-stage Paper startup and known limitations (as of 7.0.0)](compatibility/7.0.md#two-stage-paper-startup-and-known-limitations-as-of-700)
- <a id="module-bootstrap-content-channels-as-of-700"></a>[Module bootstrap content channels (as of 7.0.0)](compatibility/7.0.md#module-bootstrap-content-channels-as-of-700)
- <a id="module-changes-wait-for-a-restart-as-of-700"></a>[Module changes wait for a restart (as of 7.0.0)](compatibility/7.0.md#module-changes-wait-for-a-restart-as-of-700)
- <a id="ui-storage-waits-at-shutdown-as-of-700"></a>[UI storage waits at shutdown (as of 7.0.0)](compatibility/7.0.md#ui-storage-waits-at-shutdown-as-of-700)
  - <a id="live-unload-waits-and-paper-watchdog-warnings"></a>[Live-unload waits and Paper watchdog warnings](compatibility/7.0.md#live-unload-waits-and-paper-watchdog-warnings)
- <a id="game-interrupted-screens-as-of-700"></a>[Game-interrupted screens (as of 7.0.0)](compatibility/7.0.md#game-interrupted-screens-as-of-700)
- <a id="declarative-screens-use-the-ui-service-as-of-700"></a>[Declarative screens use the UI service (as of 7.0.0)](compatibility/7.0.md#declarative-screens-use-the-ui-service-as-of-700)
- <a id="adventure-chat-confirmation-callbacks-as-of-700"></a>[Adventure chat confirmation callbacks (as of 7.0.0)](compatibility/7.0.md#adventure-chat-confirmation-callbacks-as-of-700)
- <a id="notifications-toasts-and-holograms-as-of-700"></a>[Notifications, toasts and holograms (as of 7.0.0)](compatibility/7.0.md#notifications-toasts-and-holograms-as-of-700)
  - <a id="notification-service-migration"></a>[Notification service migration](compatibility/7.0.md#notification-service-migration)

### Sections in Configuration files

- <a id="config-layer-630"></a>[Config layer (6.3.0)](compatibility/configuration.md#config-layer-630)
  - <a id="the-write-contract-read-this-first"></a>[The write contract (read this first)](compatibility/configuration.md#the-write-contract-read-this-first)
  - <a id="rendering-and-save-fallback"></a>[Rendering and save fallback](compatibility/configuration.md#rendering-and-save-fallback)
    - <a id="layouts-the-write-gate-cannot-keep"></a>[Layouts the write gate cannot keep](compatibility/configuration.md#layouts-the-write-gate-cannot-keep)
    - <a id="known-limitations-shared-directories-and-reserved-map-keys"></a>[Known limitations: shared directories and reserved map keys](compatibility/configuration.md#known-limitations-shared-directories-and-reserved-map-keys)
    - <a id="layouts-the-reader-cannot-read"></a>[Layouts the reader cannot read](compatibility/configuration.md#layouts-the-reader-cannot-read)
  - <a id="declared-types-whole-map-keys-and-persistence"></a>[Declared types, whole map keys and persistence](compatibility/configuration.md#declared-types-whole-map-keys-and-persistence)
  - <a id="removed-mutable-configuration-accessor"></a>[Removed mutable configuration accessor](compatibility/configuration.md#removed-mutable-configuration-accessor)
  - <a id="registration-batches"></a>[Registration batches](compatibility/configuration.md#registration-batches)
  - <a id="superseded-copy-configuration-ordering"></a>[Superseded-copy configuration ordering](compatibility/configuration.md#superseded-copy-configuration-ordering)
  - <a id="configuration-registry-server-thread-confinement"></a>[Configuration registry server-thread confinement](compatibility/configuration.md#configuration-registry-server-thread-confinement)
  - <a id="configuration-release-nothing-written-at-stop"></a>[Configuration release; nothing written at stop](compatibility/configuration.md#configuration-release-nothing-written-at-stop)
  - <a id="configuration-init-and-reload-thread-contract"></a>[Configuration init and reload thread contract](compatibility/configuration.md#configuration-init-and-reload-thread-contract)
  - <a id="reload-merge-rule"></a>[Reload merge rule](compatibility/configuration.md#reload-merge-rule)
  - <a id="panel-edits-inside-map-entries"></a>[Panel edits inside map entries](compatibility/configuration.md#panel-edits-inside-map-entries)
  - <a id="multi-file-panel-persistence"></a>[Multi-file panel persistence](compatibility/configuration.md#multi-file-panel-persistence)
  - <a id="writing-operator-files-a-module-manages"></a>[Writing operator files a module manages](compatibility/configuration.md#writing-operator-files-a-module-manages)
  - <a id="strict-single-file-module-yaml-publication-640-opt-in"></a>[Strict single-file module YAML publication (6.4.0, opt-in)](compatibility/configuration.md#strict-single-file-module-yaml-publication-640-opt-in)
  - <a id="migrating-legacy-parsers-to-converters"></a>[Migrating legacy parsers to converters](compatibility/configuration.md#migrating-legacy-parsers-to-converters)
  - <a id="shutdown-and-known-limits"></a>[Shutdown and known limits](compatibility/configuration.md#shutdown-and-known-limits)
- <a id="default-keys-after-yaml-block-scalars-as-of-650"></a>[Default keys after YAML block scalars (as of 6.5.0)](compatibility/configuration.md#default-keys-after-yaml-block-scalars-as-of-650)

### Sections in UltiCloud and the panel

- <a id="ulticloud-re-pair-with-a-code-as-of-640"></a>[UltiCloud: re-pair with a code (as of 6.4.0)](compatibility/ulticloud.md#ulticloud-re-pair-with-a-code-as-of-640)
- <a id="ulticloud-v2-on-70"></a>[UltiCloud v2 on 7.0](compatibility/ulticloud.md#ulticloud-v2-on-70)
  - <a id="cut-over-the-protocol-v1-cloud-stops"></a>[Cut-over: the protocol v1 cloud stops](compatibility/ulticloud.md#cut-over-the-protocol-v1-cloud-stops)
  - <a id="new-public-api"></a>[New public API](compatibility/ulticloud.md#new-public-api)
  - <a id="module-responders-result-shapes-and-two-source-level-changes"></a>[Module responders: result shapes and two source-level changes](compatibility/ulticloud.md#module-responders-result-shapes-and-two-source-level-changes)
  - <a id="module-identifiers-and-the-modulerequest-key-convention"></a>[Module identifiers and the `module.request` key convention](compatibility/ulticloud.md#module-identifiers-and-the-modulerequest-key-convention)
  - <a id="new-configuration-keys"></a>[New configuration keys](compatibility/ulticloud.md#new-configuration-keys)
  - <a id="message-classes-the-framework-supports"></a>[Message classes the framework supports](compatibility/ulticloud.md#message-classes-the-framework-supports)
  - <a id="connection-outcomes-an-operator-sees"></a>[Connection outcomes an operator sees](compatibility/ulticloud.md#connection-outcomes-an-operator-sees)
  - <a id="module-downloads"></a>[Module downloads](compatibility/ulticloud.md#module-downloads)
  - <a id="remote-action-log-under-protocol-210"></a>[Remote action log under protocol 2.1.0](compatibility/ulticloud.md#remote-action-log-under-protocol-210)
  - <a id="sensitive-commands-in-the-remote-consoles-local-records-as-of-640"></a>[Sensitive commands in the remote console's local records (as of 6.4.0)](compatibility/ulticloud.md#sensitive-commands-in-the-remote-consoles-local-records-as-of-640)
  - <a id="shutdown-window"></a>[Shutdown window](compatibility/ulticloud.md#shutdown-window)
  - <a id="smaller-ulticloud-client-changes-as-of-650"></a>[Smaller UltiCloud client changes (as of 6.5.0)](compatibility/ulticloud.md#smaller-ulticloud-client-changes-as-of-650)
  - <a id="known-limitations-631"></a>[Known limitations (6.3.1)](compatibility/ulticloud.md#known-limitations-631)
- <a id="ulticloud-client-replies-and-panel-command-boundaries-as-of-650"></a>[UltiCloud client replies and panel-command boundaries (as of 6.5.0)](compatibility/ulticloud.md#ulticloud-client-replies-and-panel-command-boundaries-as-of-650)
  - <a id="remote-command-defaults-as-of-650"></a>[Remote command defaults (as of 6.5.0)](compatibility/ulticloud.md#remote-command-defaults-as-of-650)
  - <a id="known-limitations-of-panel-command-hardening"></a>[Known limitations of panel command hardening](compatibility/ulticloud.md#known-limitations-of-panel-command-hardening)

### Sections in Runtime behavior

- <a id="declarative-gui-known-limitations-and-author-guidance"></a>[Declarative GUI known limitations and author guidance](compatibility/behavior.md#declarative-gui-known-limitations-and-author-guidance)
- <a id="other-command-and-task-runtime-changes-630-that-need-no-migration-period"></a>[Other command and task runtime changes (6.3.0) that need no migration period](compatibility/behavior.md#other-command-and-task-runtime-changes-630-that-need-no-migration-period)
- <a id="panel-log-stream-and-panel-reply-changes-630-that-need-no-migration-period"></a>[Panel log stream and panel reply changes (6.3.0) that need no migration period](compatibility/behavior.md#panel-log-stream-and-panel-reply-changes-630-that-need-no-migration-period)
- <a id="json-transactions-630--staged-atomic-and-durable"></a>[JSON transactions (6.3.0) — staged, atomic and durable](compatibility/behavior.md#json-transactions-630--staged-atomic-and-durable)
- <a id="a-failing-joined-transactional-method-rolls-back-the-whole-transaction-630--changed-without-a-migration-period"></a>[A failing joined `@Transactional` method rolls back the whole transaction (6.3.0) — changed without a migration period](compatibility/behavior.md#a-failing-joined-transactional-method-rolls-back-the-whole-transaction-630--changed-without-a-migration-period)
- <a id="a-failed-nested-dataoperatortransaction-marks-the-whole-transaction-rollback-only-630"></a>[A failed nested `DataOperator#transaction(...)` marks the whole transaction rollback-only (6.3.0)](compatibility/behavior.md#a-failed-nested-dataoperatortransaction-marks-the-whole-transaction-rollback-only-630)
- <a id="error-report-ownership-and-text-bounds-as-of-650"></a>[Error-report ownership and text bounds (as of 6.5.0)](compatibility/behavior.md#error-report-ownership-and-text-bounds-as-of-650)
- <a id="player-cache-save-declarations-as-of-650"></a>[Player cache save declarations (as of 6.5.0)](compatibility/behavior.md#player-cache-save-declarations-as-of-650)
- <a id="sqlite-lock-waits-under-native-profiling-planned-for-632"></a>[SQLite lock waits under native profiling (planned for 6.3.2)](compatibility/behavior.md#sqlite-lock-waits-under-native-profiling-planned-for-632)
