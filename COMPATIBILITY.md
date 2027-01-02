# Compatibility and Versioning Policy

This guide covers the UltiTools-API 7.x line. For compatibility between earlier releases, see
[COMPATIBILITY.md on the `6.x` branch](https://github.com/UltiKits/UltiTools-Reborn/blob/6.x/COMPATIBILITY.md).

Read the notes for each version you cross, oldest first. Include [7.0](compatibility/7.0.md) when upgrading from 6.x.
Continue with [7.1](compatibility/7.1.md), [7.2](compatibility/7.2.md), [7.3](compatibility/7.3.md), [7.4](compatibility/7.4.md), [7.5](compatibility/7.5.md), [7.6](compatibility/7.6.md), [7.7](compatibility/7.7.md), [7.8](compatibility/7.8.md), [7.9](compatibility/7.9.md), [7.10](compatibility/7.10.md), [7.11](compatibility/7.11.md), [7.12](compatibility/7.12.md), [7.13](compatibility/7.13.md), [7.14](compatibility/7.14.md), [7.15](compatibility/7.15.md), [7.16](compatibility/7.16.md), [7.17](compatibility/7.17.md), [7.18](compatibility/7.18.md) and [7.19](compatibility/7.19.md).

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
| [7.19](compatibility/7.19.md) | Changes in 7.19 |
| [7.18](compatibility/7.18.md) | Changes in 7.18 |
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
As of `7.17.0`, `mvn -B clean verify` compares against `7.16.0` from Maven Central.
As of `7.18.0`, `mvn -B clean verify` compares against `7.17.0` from Maven Central.
As of `7.19.0`, `mvn -B clean verify` compares against `7.18.0` from Maven Central.
As of `7.19.1-SNAPSHOT`, `mvn -B clean verify` compares against `7.19.0` from Maven Central.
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
and its page under `compatibility/` name the library's removals. A module that calls such a library directly declares it itself and checks those notes when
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

[Runtime behavior](compatibility/behavior.md#changes-made-without-a-migration-period) lists such changes since 6.3.0 that still apply, including later 7.x corrections.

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

One JAR runs on every Paper version in this table (as of 7.19.0; 7.0 to 7.18 run only on Paper 26.3 build 258 with Java 25).

| Paper | Tested build | Server Java |
|---|---|---|
| 1.21.8 | 60 | 21 or newer |
| 1.21.10 | 130 | 21 or newer |
| 1.21.11 | 132 | 21 or newer |
| 26.1.2 | 74 | 25 |
| 26.2 | 135 | 25 |
| 26.3 | 258 | 25 |

For each of them, the vanilla client of the same version is supported. Other clients through ViaVersion or Geyser may
work but are not tested. A newer build of a listed version should work too. Other versions are not promised.

| Item | Value |
|---|---|
| Server | Paper (plain Spigot is not supported — the code uses Adventure `Component` throughout) |
| Build JDK | 25 |
| Bytecode target | Java 21 (`--release 21`, class major 65) |
| `api-version` in the framework's `paper-plugin.yml` | `1.21.8` (Paper API level, not a module's integer UltiTools API level) |
| `api-version` in a module's `plugin.yml` | An integer UltiTools API level, not the Paper version; 7.0 requires `700` through the running framework API level, inclusive. A declaration outside that range, missing, empty or non-integer is refused before main-class resolution and excluded from the shared class path; `/upm` uses the same minimum rule |
| Compiled against | `paper-api:1.21.8-R0.1-SNAPSHOT`, the oldest version in the table above |
| Modules | 6.x modules declaring levels such as `630` are refused. Rebuild against UltiTools-API 7.0 and declare `api-version: 700`; changing only the declaration does not repair old bytecode. The server rows are the framework's own requirements |

### Module loading on 7.0

See [Module API floor 700 and plain module loading](compatibility/7.0.md#module-api-floor-700-and-plain-module-loading-as-of-700) for admission, duplicate copies and the pending-update upgrade limitation.

The shared module loader uses ordinary parent-first `URLClassLoader` behavior. Module bytecode is
not adapted to a different server API. As of 7.19.0, UltiTools reads the class files of each module that
has started, and logs one warning if they use a class, method or field that this server or this UltiTools
version does not have. The module still runs. The check cannot see everything, for example names used
through reflection. [Modules (7.19)](compatibility/7.19.md#modules-719) says what it covers. Before 7.19.0,
nothing looked for missing names. Compile against the target Paper and UltiTools-API versions. A missing
class or method still produces the JVM's normal `NoClassDefFoundError` or `NoSuchMethodError` when
resolution reaches it; merely increasing `api-version` does not repair a module compiled against removed APIs.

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

These sections used to be in this file. Each heading keeps the old link working and leads to the new place.

### [7.16](compatibility/7.16.md)

#### [Forms and confirmations (7.16)](compatibility/7.16.md#forms-and-confirmations-716)

#### [Panel appearance (7.16)](compatibility/7.16.md#panel-appearance-716)

#### [Icons and resource packs (7.16)](compatibility/7.16.md#icons-and-resource-packs-716)

#### [Pages and actions (7.16)](compatibility/7.16.md#pages-and-actions-716)

#### [User interfaces and messages (7.16)](compatibility/7.16.md#user-interfaces-and-messages-716)

#### [Test kit (7.16)](compatibility/7.16.md#test-kit-716)

### [7.15](compatibility/7.15.md)

#### [Storage (7.15)](compatibility/7.15.md#storage-715)

#### [User interfaces and messages (7.15)](compatibility/7.15.md#user-interfaces-and-messages-715)

#### [Module loading and components (7.15)](compatibility/7.15.md#module-loading-and-components-715)

### [7.14](compatibility/7.14.md)

#### [Additional changes in 7.14.1](compatibility/7.14.md#additional-changes-in-7141)

##### [Players (7.14.1)](compatibility/7.14.md#players-7141)

##### [Storage (7.14.1)](compatibility/7.14.md#storage-7141)

##### [Configuration (7.14.1)](compatibility/7.14.md#configuration-7141)

##### [Events and listeners (7.14.1)](compatibility/7.14.md#events-and-listeners-7141)

##### [Commands and economy (7.14.1)](compatibility/7.14.md#commands-and-economy-7141)

##### [Messages (7.14.1)](compatibility/7.14.md#messages-7141)

##### [Module loading and components (7.14.1)](compatibility/7.14.md#module-loading-and-components-7141)

##### [Error reports and utilities (7.14.1)](compatibility/7.14.md#error-reports-and-utilities-7141)

##### [Test kit (7.14.1)](compatibility/7.14.md#test-kit-7141)

#### [Placeholders (7.14)](compatibility/7.14.md#placeholders-714)

#### [Players (7.14)](compatibility/7.14.md#players-714)

#### [Storage (7.14)](compatibility/7.14.md#storage-714)

##### [Data snapshots (7.14)](compatibility/7.14.md#data-snapshots-714)

#### [Test kit (7.14)](compatibility/7.14.md#test-kit-714)

### [7.13](compatibility/7.13.md)

#### [Additional changes in 7.13.1](compatibility/7.13.md#additional-changes-in-7131)

##### [Commands (7.13.1)](compatibility/7.13.md#commands-7131)

##### [User interfaces and messages (7.13.1)](compatibility/7.13.md#user-interfaces-and-messages-7131)

##### [Recipes (7.13.1)](compatibility/7.13.md#recipes-7131)

##### [Placeholders (7.13.1)](compatibility/7.13.md#placeholders-7131)

##### [UltiCloud and mail (7.13.1)](compatibility/7.13.md#ulticloud-and-mail-7131)

#### [Commands (7.13)](compatibility/7.13.md#commands-713)

##### [`/ul list` also shows what did not start (7.13)](compatibility/7.13.md#ul-list-also-shows-what-did-not-start-713)

#### [User interfaces and messages (7.13)](compatibility/7.13.md#user-interfaces-and-messages-713)

#### [Configuration (7.13)](compatibility/7.13.md#configuration-713)

#### [Scheduling (7.13)](compatibility/7.13.md#scheduling-713)

#### [Module loading and components (7.13)](compatibility/7.13.md#module-loading-and-components-713)

### [7.12](compatibility/7.12.md)

#### [Additional changes in 7.12.2](compatibility/7.12.md#additional-changes-in-7122)

##### [Commands (7.12.2)](compatibility/7.12.md#commands-7122)

##### [Module loading (7.12.2)](compatibility/7.12.md#module-loading-7122)

##### [Configuration (7.12.2)](compatibility/7.12.md#configuration-7122)

##### [User interfaces (7.12.2)](compatibility/7.12.md#user-interfaces-7122)

#### [Additional changes in 7.12.1](compatibility/7.12.md#additional-changes-in-7121)

##### [Data and storage (7.12.1)](compatibility/7.12.md#data-and-storage-7121)

##### [Commands (7.12.1)](compatibility/7.12.md#commands-7121)

##### [Module loading (7.12.1)](compatibility/7.12.md#module-loading-7121)

##### [Start-up (7.12.1)](compatibility/7.12.md#start-up-7121)

##### [Events and panel (7.12.1)](compatibility/7.12.md#events-and-panel-7121)

##### [Services and helpers (7.12.1)](compatibility/7.12.md#services-and-helpers-7121)

#### [Commands (7.12)](compatibility/7.12.md#commands-712)

##### [`/ul schedule` (7.12)](compatibility/7.12.md#ul-schedule-712)

#### [Scheduling (7.12)](compatibility/7.12.md#scheduling-712)

##### [Tasks the server runs on a schedule (7.12)](compatibility/7.12.md#tasks-the-server-runs-on-a-schedule-712)

##### [Managing the scheduled tasks from the panel (7.12)](compatibility/7.12.md#managing-the-scheduled-tasks-from-the-panel-712)

#### [Events and panel (7.12)](compatibility/7.12.md#events-and-panel-712)

##### [Entities and block entities by chunk (7.12)](compatibility/7.12.md#entities-and-block-entities-by-chunk-712)

##### [Command output with colours (7.12)](compatibility/7.12.md#command-output-with-colours-712)

##### [Sensitive commands: the output is redacted too (7.12)](compatibility/7.12.md#sensitive-commands-the-output-is-redacted-too-712)

##### [New reserved panel message names (7.12)](compatibility/7.12.md#new-reserved-panel-message-names-712)

##### [Transferring files with the panel (7.12)](compatibility/7.12.md#transferring-files-with-the-panel-712)

##### [New `Capability` constant and the limit on capability names (7.12)](compatibility/7.12.md#new-capability-constant-and-the-limit-on-capability-names-712)

#### [Module loading and components (7.12)](compatibility/7.12.md#module-loading-and-components-712)

### [7.11](compatibility/7.11.md)

#### [Data and storage (7.11)](compatibility/7.11.md#data-and-storage-711)

#### [Events and panel (7.11)](compatibility/7.11.md#events-and-panel-711)

##### [New reserved panel message names (7.11)](compatibility/7.11.md#new-reserved-panel-message-names-711)

### [7.10](compatibility/7.10.md)

#### [Additional changes in 7.10.1](compatibility/7.10.md#additional-changes-in-7101)

##### [Data and storage (7.10.1)](compatibility/7.10.md#data-and-storage-7101)

##### [Commands (7.10.1)](compatibility/7.10.md#commands-7101)

##### [User interfaces (7.10.1)](compatibility/7.10.md#user-interfaces-7101)

##### [Configuration (7.10.1)](compatibility/7.10.md#configuration-7101)

##### [Module loading (7.10.1)](compatibility/7.10.md#module-loading-7101)

##### [Start-up (7.10.1)](compatibility/7.10.md#start-up-7101)

##### [Services and helpers (7.10.1)](compatibility/7.10.md#services-and-helpers-7101)

##### [Test kit (7.10.1)](compatibility/7.10.md#test-kit-7101)

#### [Data and storage (7.10)](compatibility/7.10.md#data-and-storage-710)

#### [Commands (7.10)](compatibility/7.10.md#commands-710)

#### [User interfaces (7.10)](compatibility/7.10.md#user-interfaces-710)

#### [Configuration (7.10)](compatibility/7.10.md#configuration-710)

#### [Scheduling (7.10)](compatibility/7.10.md#scheduling-710)

#### [Events and panel (7.10)](compatibility/7.10.md#events-and-panel-710)

#### [Module loading and components (7.10)](compatibility/7.10.md#module-loading-and-components-710)

#### [Services and helpers (7.10)](compatibility/7.10.md#services-and-helpers-710)

#### [Test kit (7.10)](compatibility/7.10.md#test-kit-710)

### [7.9](compatibility/7.9.md)

#### [Data and storage (7.9)](compatibility/7.9.md#data-and-storage-79)

#### [Commands (7.9)](compatibility/7.9.md#commands-79)

#### [User interfaces and shutdown messages (7.9)](compatibility/7.9.md#user-interfaces-and-shutdown-messages-79)

#### [Events and panel (7.9)](compatibility/7.9.md#events-and-panel-79)

#### [Module loading (7.9)](compatibility/7.9.md#module-loading-79)

#### [Security and logging (7.9)](compatibility/7.9.md#security-and-logging-79)

### [7.8](compatibility/7.8.md)

#### [Data and storage (7.8)](compatibility/7.8.md#data-and-storage-78)

#### [Commands (7.8)](compatibility/7.8.md#commands-78)

#### [User interfaces and messages (7.8)](compatibility/7.8.md#user-interfaces-and-messages-78)

#### [Configuration (7.8)](compatibility/7.8.md#configuration-78)

#### [Events and panel (7.8)](compatibility/7.8.md#events-and-panel-78)

#### [Module loading (7.8)](compatibility/7.8.md#module-loading-78)

### [7.7](compatibility/7.7.md)

#### [Additional changes in 7.7.2](compatibility/7.7.md#additional-changes-in-772)

#### [SQLite and MySQL string IDs (#1441)](compatibility/7.7.md#sqlite-and-mysql-string-ids-1441)

#### [JSON conditions and row identity](compatibility/7.7.md#json-conditions-and-row-identity)

#### [Relational existence checks](compatibility/7.7.md#relational-existence-checks)

#### [Stored nulls in mapped entities (#1456)](compatibility/7.7.md#stored-nulls-in-mapped-entities-1456)

#### [Declarative GUI render nodes (experimental)](compatibility/7.7.md#declarative-gui-render-nodes-experimental)

#### [Concurrent data operator lookups](compatibility/7.7.md#concurrent-data-operator-lookups)

#### [Adding mapped SQL columns (#1447)](compatibility/7.7.md#adding-mapped-sql-columns-1447)

#### [Storage returns and item delivery](compatibility/7.7.md#storage-returns-and-item-delivery)

#### [Configuration maps and directory registration](compatibility/7.7.md#configuration-maps-and-directory-registration)

#### [Scanned components](compatibility/7.7.md#scanned-components)

#### [Gson tree fields in SQL text columns (#1602)](compatibility/7.7.md#gson-tree-fields-in-sql-text-columns-1602)

#### [Bean registry lifetime and instantiation extensions](compatibility/7.7.md#bean-registry-lifetime-and-instantiation-extensions)

#### [Render node ownership (experimental)](compatibility/7.7.md#render-node-ownership-experimental)

#### [Framework diagnostics](compatibility/7.7.md#framework-diagnostics)

#### [Module activation and listener ownership](compatibility/7.7.md#module-activation-and-listener-ownership)

#### [Live module registration](compatibility/7.7.md#live-module-registration)

#### [Command alias completion](compatibility/7.7.md#command-alias-completion)

#### [Embedded data packs](compatibility/7.7.md#embedded-data-packs)

#### [Pending module changes](compatibility/7.7.md#pending-module-changes)

#### [Selection and UI lifecycle](compatibility/7.7.md#selection-and-ui-lifecycle)

#### [Panel runtime](compatibility/7.7.md#panel-runtime)

#### [Player-link completion delivery](compatibility/7.7.md#player-link-completion-delivery)

#### [Real-server test kit (experimental)](compatibility/7.7.md#real-server-test-kit-experimental)

#### [In-process test kit diagnostics](compatibility/7.7.md#in-process-test-kit-diagnostics)

### [7.6](compatibility/7.6.md)

#### [Public bean registry](compatibility/7.6.md#public-bean-registry)

#### [Selection API (experimental)](compatibility/7.6.md#selection-api-experimental)

#### [Player-link completion delivery](compatibility/7.6.md#player-link-completion-delivery)

#### [Chest UI: storage container gestures](compatibility/7.6.md#chest-ui-storage-container-gestures)

#### [Framework diagnostics](compatibility/7.6.md#framework-diagnostics)

#### [Bean creation and lifecycle ownership](compatibility/7.6.md#bean-creation-and-lifecycle-ownership)

### [7.5](compatibility/7.5.md)

#### [Shutdown errors](compatibility/7.5.md#shutdown-errors)

#### [Bean instantiation extensions](compatibility/7.5.md#bean-instantiation-extensions)

#### [Ancestor-owned singleton aliases](compatibility/7.5.md#ancestor-owned-singleton-aliases)

### [7.4](compatibility/7.4.md)

#### [Chest UI: repeated clicks](compatibility/7.4.md#chest-ui-repeated-clicks)

#### [Chest UI: storage container gestures](compatibility/7.4.md#chest-ui-storage-container-gestures)

#### [Commands: verbatim arguments and permission diagnosis](compatibility/7.4.md#commands-verbatim-arguments-and-permission-diagnosis)

#### [Commands: error handling and failure reports](compatibility/7.4.md#commands-error-handling-and-failure-reports)

#### [Error reports, notifications and message references](compatibility/7.4.md#error-reports-notifications-and-message-references)

#### [Player-link event handlers](compatibility/7.4.md#player-link-event-handlers)

#### [Container re-registration](compatibility/7.4.md#container-re-registration)

#### [Documentation-only notes](compatibility/7.4.md#documentation-only-notes)

### [7.3](compatibility/7.3.md)

#### [Scheduling](compatibility/7.3.md#scheduling)

#### [External plugin connections](compatibility/7.3.md#external-plugin-connections)

#### [Configuration](compatibility/7.3.md#configuration)

#### [Chest UI and items](compatibility/7.3.md#chest-ui-and-items)

#### [Lifecycle and services](compatibility/7.3.md#lifecycle-and-services)

#### [Diagnostics and error pages](compatibility/7.3.md#diagnostics-and-error-pages)

#### [Documentation-only notes](compatibility/7.3.md#documentation-only-notes)

#### [Commands](compatibility/7.3.md#commands)

#### [Module uninstall](compatibility/7.3.md#module-uninstall)

#### [Player-link expiry](compatibility/7.3.md#player-link-expiry)

### [7.2](compatibility/7.2.md)

#### [Demo module](compatibility/7.2.md#demo-module)

#### [Build verification](compatibility/7.2.md#build-verification)

#### [Scheduled task registration](compatibility/7.2.md#scheduled-task-registration)

#### [Configuration ownership](compatibility/7.2.md#configuration-ownership)

#### [External plugin reloads](compatibility/7.2.md#external-plugin-reloads)

#### [External plugin player links](compatibility/7.2.md#external-plugin-player-links)

#### [Module and external plugin loading](compatibility/7.2.md#module-and-external-plugin-loading)

#### [Container assembly diagnostics](compatibility/7.2.md#container-assembly-diagnostics)

#### [Automatic discovery stays inside the plugin's own code source](compatibility/7.2.md#automatic-discovery-stays-inside-the-plugins-own-code-source)

#### [UltiCloud capability declarations](compatibility/7.2.md#ulticloud-capability-declarations)

#### [Release metadata](compatibility/7.2.md#release-metadata)

### [7.1](compatibility/7.1.md)

### [7.0](compatibility/7.0.md)

#### [Chest backend known limitations (as of 7.0.0)](compatibility/7.0.md#chest-backend-known-limitations-as-of-700)

#### [Paper and Java baseline (as of 7.0.0)](compatibility/7.0.md#paper-and-java-baseline-as-of-700)

#### [Module API floor 700 and plain module loading (as of 7.0.0)](compatibility/7.0.md#module-api-floor-700-and-plain-module-loading-as-of-700)

#### [Command engine (as of 7.0.0)](compatibility/7.0.md#command-engine-as-of-700)

##### [Source and binary migration](compatibility/7.0.md#source-and-binary-migration)

##### [Argument mapping](compatibility/7.0.md#argument-mapping)

##### [Replies, ownership and lifecycle](compatibility/7.0.md#replies-ownership-and-lifecycle)

##### [Command feedback and asynchronous unload (as of 7.0.0)](compatibility/7.0.md#command-feedback-and-asynchronous-unload-as-of-700)

#### [Legacy text system removed (as of 7.0.0)](compatibility/7.0.md#legacy-text-system-removed-as-of-700)

#### [Legacy chest pages and confirmation widgets removed (as of 7.0.0)](compatibility/7.0.md#legacy-chest-pages-and-confirmation-widgets-removed-as-of-700)

##### [Module-owned clickable chat prompts](compatibility/7.0.md#module-owned-clickable-chat-prompts)

#### [Native item and sound APIs (as of 7.0.0)](compatibility/7.0.md#native-item-and-sound-apis-as-of-700)

#### [Item descriptions and storage (as of 7.0.0)](compatibility/7.0.md#item-descriptions-and-storage-as-of-700)

##### [Item construction migration](compatibility/7.0.md#item-construction-migration)

##### [Item text styles](compatibility/7.0.md#item-text-styles)

##### [Stored item arrays](compatibility/7.0.md#stored-item-arrays)

###### [Stored-item limitations and backups](compatibility/7.0.md#stored-item-limitations-and-backups)

#### [Removed data-store overloads (as of 6.5.0)](compatibility/7.0.md#removed-data-store-overloads-as-of-650)

#### [Class-name filter audit and no-op SecurityPolicy methods removed (as of 7.0.0)](compatibility/7.0.md#class-name-filter-audit-and-no-op-securitypolicy-methods-removed-as-of-700)

#### [Message catalogues and automatic fallback (as of 7.0.0)](compatibility/7.0.md#message-catalogues-and-automatic-fallback-as-of-700)

##### [External plugin messages (as of 7.0.0)](compatibility/7.0.md#external-plugin-messages-as-of-700)

#### [Two-stage Paper startup and known limitations (as of 7.0.0)](compatibility/7.0.md#two-stage-paper-startup-and-known-limitations-as-of-700)

#### [Module bootstrap content channels (as of 7.0.0)](compatibility/7.0.md#module-bootstrap-content-channels-as-of-700)

#### [Module changes wait for a restart (as of 7.0.0)](compatibility/7.0.md#module-changes-wait-for-a-restart-as-of-700)

#### [UI storage waits at shutdown (as of 7.0.0)](compatibility/7.0.md#ui-storage-waits-at-shutdown-as-of-700)

##### [Live-unload waits and Paper watchdog warnings](compatibility/7.0.md#live-unload-waits-and-paper-watchdog-warnings)

#### [Game-interrupted screens (as of 7.0.0)](compatibility/7.0.md#game-interrupted-screens-as-of-700)

#### [Declarative screens use the UI service (as of 7.0.0)](compatibility/7.0.md#declarative-screens-use-the-ui-service-as-of-700)

#### [Adventure chat confirmation callbacks (as of 7.0.0)](compatibility/7.0.md#adventure-chat-confirmation-callbacks-as-of-700)

#### [Notifications, toasts and holograms (as of 7.0.0)](compatibility/7.0.md#notifications-toasts-and-holograms-as-of-700)

##### [Notification service migration](compatibility/7.0.md#notification-service-migration)

### [Configuration files](compatibility/configuration.md)

#### [Config layer (6.3.0)](compatibility/configuration.md#config-layer-630)

##### [The write contract (read this first)](compatibility/configuration.md#the-write-contract-read-this-first)

##### [Rendering and save fallback](compatibility/configuration.md#rendering-and-save-fallback)

###### [Layouts the write gate cannot keep](compatibility/configuration.md#layouts-the-write-gate-cannot-keep)

###### [Known limitations: shared directories and reserved map keys](compatibility/configuration.md#known-limitations-shared-directories-and-reserved-map-keys)

###### [Layouts the reader cannot read](compatibility/configuration.md#layouts-the-reader-cannot-read)

##### [Declared types, whole map keys and persistence](compatibility/configuration.md#declared-types-whole-map-keys-and-persistence)

##### [Removed mutable configuration accessor](compatibility/configuration.md#removed-mutable-configuration-accessor)

##### [Registration batches](compatibility/configuration.md#registration-batches)

##### [Superseded-copy configuration ordering](compatibility/configuration.md#superseded-copy-configuration-ordering)

##### [Configuration registry server-thread confinement](compatibility/configuration.md#configuration-registry-server-thread-confinement)

##### [Configuration release; nothing written at stop](compatibility/configuration.md#configuration-release-nothing-written-at-stop)

##### [Configuration init and reload thread contract](compatibility/configuration.md#configuration-init-and-reload-thread-contract)

##### [Reload merge rule](compatibility/configuration.md#reload-merge-rule)

##### [Panel edits inside map entries](compatibility/configuration.md#panel-edits-inside-map-entries)

##### [Multi-file panel persistence](compatibility/configuration.md#multi-file-panel-persistence)

##### [Writing operator files a module manages](compatibility/configuration.md#writing-operator-files-a-module-manages)

##### [Strict single-file module YAML publication (6.4.0, opt-in)](compatibility/configuration.md#strict-single-file-module-yaml-publication-640-opt-in)

##### [Migrating legacy parsers to converters](compatibility/configuration.md#migrating-legacy-parsers-to-converters)

##### [Shutdown and known limits](compatibility/configuration.md#shutdown-and-known-limits)

#### [Default keys after YAML block scalars (as of 6.5.0)](compatibility/configuration.md#default-keys-after-yaml-block-scalars-as-of-650)

### [UltiCloud and the panel](compatibility/ulticloud.md)

#### [UltiCloud: re-pair with a code (as of 6.4.0)](compatibility/ulticloud.md#ulticloud-re-pair-with-a-code-as-of-640)

#### [UltiCloud v2 on 7.0](compatibility/ulticloud.md#ulticloud-v2-on-70)

##### [Cut-over: the protocol v1 cloud stops](compatibility/ulticloud.md#cut-over-the-protocol-v1-cloud-stops)

##### [New public API](compatibility/ulticloud.md#new-public-api)

##### [Module responders: result shapes and two source-level changes](compatibility/ulticloud.md#module-responders-result-shapes-and-two-source-level-changes)

##### [Module identifiers and the `module.request` key convention](compatibility/ulticloud.md#module-identifiers-and-the-modulerequest-key-convention)

##### [New configuration keys](compatibility/ulticloud.md#new-configuration-keys)

##### [Message classes the framework supports](compatibility/ulticloud.md#message-classes-the-framework-supports)

##### [Connection outcomes an operator sees](compatibility/ulticloud.md#connection-outcomes-an-operator-sees)

##### [Module downloads](compatibility/ulticloud.md#module-downloads)

##### [Remote action log under protocol 2.1.0](compatibility/ulticloud.md#remote-action-log-under-protocol-210)

##### [Sensitive commands in the remote console's local records (as of 6.4.0)](compatibility/ulticloud.md#sensitive-commands-in-the-remote-consoles-local-records-as-of-640)

##### [Shutdown window](compatibility/ulticloud.md#shutdown-window)

##### [Smaller UltiCloud client changes (as of 6.5.0)](compatibility/ulticloud.md#smaller-ulticloud-client-changes-as-of-650)

##### [Known limitations (6.3.1)](compatibility/ulticloud.md#known-limitations-631)

#### [UltiCloud client replies and panel-command boundaries (as of 6.5.0)](compatibility/ulticloud.md#ulticloud-client-replies-and-panel-command-boundaries-as-of-650)

##### [Remote command defaults (as of 6.5.0)](compatibility/ulticloud.md#remote-command-defaults-as-of-650)

##### [Known limitations of panel command hardening](compatibility/ulticloud.md#known-limitations-of-panel-command-hardening)

### [Runtime behavior](compatibility/behavior.md)

#### [Declarative GUI known limitations and author guidance](compatibility/behavior.md#declarative-gui-known-limitations-and-author-guidance)

#### [Other command and task runtime changes (6.3.0) that need no migration period](compatibility/behavior.md#other-command-and-task-runtime-changes-630-that-need-no-migration-period)

#### [Panel log stream and panel reply changes (6.3.0) that need no migration period](compatibility/behavior.md#panel-log-stream-and-panel-reply-changes-630-that-need-no-migration-period)

#### [JSON transactions (6.3.0) — staged, atomic and durable](compatibility/behavior.md#json-transactions-630--staged-atomic-and-durable)

#### [A failing joined `@Transactional` method rolls back the whole transaction (6.3.0) — changed without a migration period](compatibility/behavior.md#a-failing-joined-transactional-method-rolls-back-the-whole-transaction-630--changed-without-a-migration-period)

#### [A failed nested `DataOperator#transaction(...)` marks the whole transaction rollback-only (6.3.0)](compatibility/behavior.md#a-failed-nested-dataoperatortransaction-marks-the-whole-transaction-rollback-only-630)

#### [Error-report ownership and text bounds (as of 6.5.0)](compatibility/behavior.md#error-report-ownership-and-text-bounds-as-of-650)

#### [Player cache save declarations (as of 6.5.0)](compatibility/behavior.md#player-cache-save-declarations-as-of-650)

#### [SQLite lock waits under native profiling (planned for 6.3.2)](compatibility/behavior.md#sqlite-lock-waits-under-native-profiling-planned-for-632)
