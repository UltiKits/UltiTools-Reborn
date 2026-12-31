# Compatibility and Versioning Policy

This guide covers the UltiTools-API 7.x line. For compatibility between earlier releases, see
[COMPATIBILITY.md on the `6.x` branch](https://github.com/UltiKits/UltiTools-Reborn/blob/6.x/COMPATIBILITY.md).

Read the notes for each version you cross, oldest first. Include [7.0](#70) when upgrading from 6.x.
Continue with [7.1](#71), [7.2](#72), [7.3](#73), [7.4](#74), [7.5](#75), [7.6](#76), [7.7](#77), [7.8](#78), [7.9](#79), [7.10](#710), [7.11](#711), [7.12](#712), [7.13](#713), [7.14](#714), [7.15](#715) and [7.16](#716).

Upgrading from 6.x? Start with the [Paper and Java baseline](#paper-and-java-baseline-as-of-700)
and [module API floor](#module-api-floor-700-and-plain-module-loading-as-of-700), then check the migrations for
[commands](#command-engine-as-of-700), [messages](#legacy-text-system-removed-as-of-700),
[GUI and confirmation widgets](#legacy-chest-pages-and-confirmation-widgets-removed-as-of-700),
[items and sounds](#native-item-and-sound-apis-as-of-700), and [stored items](#item-descriptions-and-storage-as-of-700).

For APIs removed or changed in 7.0, see the command, text, GUI and item migrations above, plus
[notifications, toasts and holograms](#notification-service-migration),
[removed data-store overloads](#removed-data-store-overloads-as-of-650), and
[removed class-name audit and security APIs](#class-name-filter-audit-and-no-op-securitypolicy-methods-removed-as-of-700).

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
you build against. Check the [Paper and Java baseline](#paper-and-java-baseline-as-of-700).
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

## Paper and Java baseline (as of 7.0.0)

The baseline is **Paper 26.3 build 258 with Java 25**. The build pins
`paper-api:26.3.build.258-stable`, compiles with `--release 25` (class major 69), and the
framework's `paper-plugin.yml` declares `api-version: '26.3'`. Each framework version targets
one latest Paper version; compatibility with older servers is not promised.

The former older-Paper API fixture, its retrieval/skip settings and the Java 8 API-signature
check have been removed from the build. Packaged-runtime checks remain; they do not certify
compatibility with an older Paper release. The historical 6.x notes elsewhere in this document are not a 7.0 support promise.

**Editing saved locations.** Paper 26.3 writes a location's world as `world_key`, not `world`.
The value is a namespaced key of the form `namespace:path`, **not a world name**; reading still
accepts the legacy `world` name. If both fields exist, `world_key` takes precedence. When editing
by hand, **copy `world_key` from a location already saved in the target world**, rather than
constructing it from the world name, and update any existing `world` to the same world's name.
Changing only `world` is ignored if `world_key` remains. An invalid `world_key`, or one whose world
is missing or not loaded, does not fall back to `world`: Paper's `Location.deserialize` throws
`unknown world`; its serialization layer logs the failure and returns null, and the framework's
Bukkit converter rejects the configuration value with a `ConversionException`.

## Module API floor 700 and plain module loading (as of 7.0.0)

7.0 removes load-time bytecode adaptation, server-API probing, and both startup and offline
linkage audits. The shared module loader remains a parent-first `URLClassLoader`; compile modules
against the target Paper and UltiTools-API versions rather than relying on bytecode rewriting.
Observed container skips still name the module, bean and missing symbol; those diagnostics are not
an audit or a promise to recover an unavailable capability.

Every module must declare an **integer `api-version` of at least `700`** in its own root
`plugin.yml`. Missing, empty and non-integer values (including `'26.3'`, `1.21` and `abc`) are refused
before main-class resolution, with one translated SEVERE line showing the actual value or a
missing-value placeholder: `<missing>` in English and `<缺失>` in Chinese. Quoted integers such
as `'700'` are accepted. A declaration below `700` gets a separate refusal naming the level and
minimum. Both messages use the running framework
version, not a hard-coded release name. A module declaring more than the installed framework's
level still follows the existing newer-framework refusal. Unreadable or missing `plugin.yml`,
or a missing `main:`, keeps the existing no-readable-plugin.yml/no-main refusal.

Class-path collection and module discovery reuse one per-start metadata/admission snapshot, read
after recorded updates are applied. An API-refused module JAR is **not on the shared class path**,
so it supplies neither its main class nor helper classes to another module. Each refusal is counted
once in `Failed`, while unrelated modules continue loading. If `m-6.3.0.jar` (630) and
`m-7.0.0.jar` (700) declare the same main class, the older copy is refused once and the new copy's
classes come from the new JAR, even though its file name sorts later. The duplicate warning names
the actual accepted supplier; the JAR index still records both declarations for file management.
Among admitted copies, ordinary file-name ordering is unchanged.

`/upm install` and `/upm update` use the same integer parser and minimum predicate, with
`MIN_INSTALLABLE_API_LEVEL = 700`; downloads above the framework's level are refused too.
Catalogue version requests carry `apiLevel` and `minApiLevel=700`. An earlier API-refused copy is
not treated as a class-path blocker for a staged update. Installation does not automatically delete
older copies or redo the update transaction protocol.

**Operator action:** obtain a module rebuilt against the current UltiTools-API, declaring `700` or
higher, stop the server, replace the obsolete JAR and restart. Merely editing `api-version` does
not repair removed API references. If old and new copies coexist temporarily, the old copy remains
on disk and is refused; keep only the intended current build. The historical 6.3.0 and 6.4.0 sections
below describe those versions, not 7.0 support promises.

**Known limitation — pending 6.x updates during a framework upgrade.** If a 6.x module update is
still waiting for its confirming start when the framework is upgraded to 7.0, the API refusal can
be accompanied by the existing update rollback to the previous 6.x JAR. The restored copy is also
below the new floor. **Before upgrading the framework, let every pending module update complete
one startup on the old framework.** Then replace the module builds and upgrade. No defensive
transaction rewrite is added for this unusual upgrade sequence.

**Migration guide for module authors.** The fix is a rename or a deletion — never a rewrite:

| Your current override | What to do |
|---|---|
| `unregisterSelf()` doing real cleanup work | Rename the override to `onUnregister()`. Remove every `super.unregisterSelf()` call from the renamed hook, keep the module's real cleanup work, and let the framework unregister commands and listeners after `onUnregister()` returns. Keeping the old superclass call would re-enter the hook recursively. |
| `unregisterSelf()` that is empty or log-only | Delete the override outright — the framework's own `onUnregister()` default body already does nothing, and the module's log line (if any) becomes dead weight once removed |
| `reloadSelf()` doing real reload work | Rename the override to `onReload()`, keep the body verbatim. Drop any `super.reloadSelf()` call inside it — it is no longer callable. The framework's own reload steps (configuration reload, config-bound timing refresh, `@ConditionalOnConfig` drift report) always run before `onReload()`, whether or not the old override called `super`; the framework's per-module reload line is logged after `onReload()` returns, or a failure line if it throws |
| `reloadSelf()` that only logs "reloaded" or similar | Delete the override outright — the framework logs its own per-module reload line |
| `reloadSelf()` that already called `super.reloadSelf()` | Rename to `onReload()` and drop the `super` call; no other change needed |

## Command engine (as of 7.0.0)

Rebuild module command code against 7.0. Annotation commands are compiled into Brigadier trees;
Paper receives them only during `LifecycleEvents.COMMANDS`. The framework no longer constructs
`PluginCommand` reflectively or edits Bukkit's private command map.

### Source and binary migration

| Removed or changed API | 7.0 replacement |
|---|---|
| `BaseCommandExecutor implements TabExecutor`, `onCommand`, `onTabComplete` | Keep extending `BaseCommandExecutor`; the framework invokes typed mappings through Brigadier |
| `matchMethod`, `parseParameters`, `validateParameterCount`, `parseParameterValue` | No replacement string matcher; use the compiled tree and its argument types |
| Both old protected `suggest` overloads | `suggest(CommandSender sender, String label, String[] args)`; return `null` to retain native argument suggestions |
| `CommandContext.getCommand()` and its builder field | `getCommandName()` and `commandName(String)` |
| `CommandContext.getParsedParams(): Map<String, String[]>` | `Map<String, Object>` containing typed values; `buildMethodParams` reads those values |
| `CommandContext.getParam(String): String[]`, `getParamValue(String): String` | Both return `Object`; cast to the declared parameter type (or the array component type for `getParamValue`) |
| `CommandManager.register(... Class<? extends CommandExecutor> ...)` | The class parameter is `Class<? extends BaseCommandExecutor>` |
| `registerCoreCommand(CommandExecutor)` | `registerCoreCommand(BaseCommandExecutor)` |
| `CommandManager.unregister(String)` | Unregister the owning module or external plugin, not a global label |
| `getPluginByCommand(Command)` | `getPluginByLabel(String)`; accepts primary, alias and namespaced spellings |
| `AbstractCommand`, `AbstractTabExecutor`, `AbstractPlayerCommandExecutor`, `AbstractConsoleCommandExecutor` | `BaseCommandExecutor` or the new `BrigadierCommand` interface |
| `CommandTabCompletionDispatch` | Brigadier suggestions connected to the existing completion-provider registry |
| `TabCompletionManager.suggest(Player, Command, String[])`, `createContext(Player, Command, String[])`, `suggestFirstArgs` | Context-based provider calls; Brigadier supplies literal suggestions |
| `TabCompletionContext.command` / `getCommand()` | `commandName` / `getCommandName()` |
| `WorldParser`, `GameModeParser`, `LocationParser`, `EnchantmentParser` and implicit built-in registry entries | The argument mappings below; the registry keeps explicitly registered module `TypeParser` implementations |

`getMappings`, custom validators, `handleHelp`, `getHelpCommand`, `createDefaultValidatorChain`,
`executeCommand` and `buildMethodParams` remain. An executor without `@CmdExecutor` is refused;
there is no legacy fallback registration. Existing three-argument suggestion methods may still
receive a Bukkit `Command`, resolved by label through the public command map. The removed Bukkit
completion entry point's `null`/online-player fallback convention does not apply to Brigadier:
no candidates means an empty suggestions result for every sender kind.

For a connected external Bukkit plugin, framework annotation commands do not require a
`commands:` entry in `plugin.yml`. On Paper 26.3 build 258 the plugin's bare annotation label and its
`ultitools:`-qualified form both routed to the annotation handler. The external plugin's
own qualified label was unknown without a native declaration; with a native declaration
for the same label it routed to the native handler, not the annotation handler.

### Argument mapping

| Java type | Argument and result |
|---|---|
| `String` | One whitespace-delimited token, including non-ASCII text; double-quoted strings are accepted |
| `String` / `String[]` with `<name...>` | Remaining text / whitespace-split array; an omitted tail supplies an empty value |
| `int` / `Integer`, `long` / `Long`, `double` / `Double`, `float` / `Float`, `boolean` / `Boolean` | Brigadier's corresponding typed argument |
| `short` / `Short`, `byte` / `Byte` | Integer argument restricted to the Java type's range, then narrowed |
| `Player` | Paper player selector resolved against the command source |
| `OfflinePlayer` | Player-name token with online-name suggestions. As of 7.8.0, synchronous mappings require an online or cached name (see [Commands](#commands-78)). |
| `World`, `GameMode`, `UUID` | Paper's native world, game-mode and UUID arguments. As of 7.10.0, `@CmdParam(byName = true)` reads a `World` by name (see [Commands](#commands-710)). |
| `Enchantment` | Paper's enchantment registry-resource argument |
| `Material` | Namespaced material key, checked with `Material.matchMaterial` |
| `Location` | Paper fine position, resolved in the source's world: **`x y z`**, including relative coordinates, not the old `world,x,y,z` string |
| Other types with a `TypeParser<T>` | One token parsed by that parser; its `TypeParseException` detail is retained. As of 7.10.0, the parser can be a component of the owner |
| `Duration`, as of 7.10.0 | One token such as `1d12h30m`. A `TypeParser` for `Duration` takes its place |
| Other enum types, as of 7.10.0 | One constant name, ignoring case. A `TypeParser` for the enum type takes its place |
| Other arrays with `<name...>` | Remaining text parsed element by element using the component type's mapping |

Competing parameter children at one position, duplicate normalized paths, non-terminal greedy
parameters, unmapped types and unmatched `@CmdParam` names are compilation errors. A literal and
an argument may share a parent. Named and method-based `@CmdParam(suggest=...)` providers remain;
the executor fallback applies only when that parameter has no explicit provider. Native argument
suggestions are used when neither supplies an override.

Additional 6.x migration differences:

- Boolean values accept only `true` and `false`. The old `Boolean.parseBoolean` conversion silently
  converted other input, including `yes`, to `false`.
- Material values use lower-case namespace keys, such as `minecraft:diamond`, rather than enum
  spellings such as `DIAMOND`.
- Double-quoted text such as `"a b"` is one String argument; an unterminated quote is a syntax error.
- An array must use the terminal `<name...>` form; a non-greedy array is refused at compilation.
- The 6.5.0 built-in Player parser used nullable `Bukkit.getPlayer` and did not supply a dedicated
  localized “player offline / not found” reply. Paper selectors now reject a missing player rather
  than passing null into a module method; native resolution failures use the framework usage reply.

### Replies, ownership and lifecycle

- Unmatched input retains the framework's existing unknown-command / usage wording.
  Unknown first tokens retain the gated help fallthrough; deeper failures list usages from the
  typed tree. Every intermediate node and non-greedy path has an `args` fallback (or `args_` if
  a sibling or, as of 7.13.1, an argument before it already uses that name). Such fallbacks can make otherwise-invalid input appear valid to
  the client. They have no custom suggestions and do not ask the server for completion.
  An exact-case unavailable literal is rejected by Brigadier before a framework callback runs;
  the framework handles that syntax event through the same reply path. Through 7.2, unavailable
  subcommands behaved as nonexistent for that sender, including when typed explicitly.
- As of 7.3, when the root is usable and the complete input matches a branch blocked only by its
  `@CmdMapping` permission, the reply names the missing permission. The branch does not execute,
  and the input does not fall through to a competing catch-all argument. Root access, sender-type
  and OP restrictions, and completion filtering are unchanged.
  **Known limitation:** Vanilla `/execute run` keeps the syntax error when a subcommand requires
  a permission the sender lacks. Paper's API hides the child nodes needed to diagnose the denial.
- Every literal position after the root is case-insensitive, including literals following typed arguments.
  Paper resolves the registered root label before the framework's literal matching runs; use the
  registered spelling (`/ul`), not `/UL`, for portable scripts and instructions.
  On Paper 26.3 build 258, `/ul help` printed the framework help for both console and player,
  and `/UL help` was rejected as an unknown or incomplete command for both.
  An argument or fallback callback gives a same-position literal priority regardless of case,
  then re-dispatches at most once through the same live binding and validator chain. Argument
  spelling is not lower-cased. With `<player>` beside `accept`, `Accept` invokes `accept`;
  a quoted `"Accept"` remains a String argument.
- Recovery also normalizes repeated or trailing whitespace when a fallback callback is reached,
  preserving quoted and greedy argument content. **Known limitation:** a native literal followed
  by exactly one trailing space (for example `ul reload `) can fail before any callback runs.
  6.5.0's Bukkit entry point ignored those spaces; trim console/panel input before dispatching.
- Root permissions, operator requirements and sender targets hide unavailable commands in the
  client tree. Exclusive mapping paths hide unavailable subcommands; shared prefixes remain.
  Parameter providers and usage replies filter private mappings and do not invoke their providers.
  **Known limitation:** a real suggesting argument beside a hidden literal can still cause the
  server dispatcher to merge that literal into its completion response; provider-level filtering
  cannot remove sibling literal results. Avoid that tree layout when command-name secrecy matters.
  Execution still performs permission, sender-type, cooldown, lock, asynchronous-dispatch and
  panel-refusal checks; a leaked name does not grant execution permission.
- Modules and external plugins may supply container beans implementing `BrigadierCommand`.
  `node()` is called once per registration; `aliases()` and nullable `description()` supply
  metadata. Bean aliases are deduplicated by identity. These trees do not acquire annotation
  validators, cooldowns or `@CmdParam` completion. Internal redirects point to owned proxies;
  **redirect targets outside the supplied tree are not controlled by module unload**. Such external
  targets are not rebound when a module instance is replaced; refresh the tree through the next
  commands lifecycle event or restart.
- Paper owns a fixed proxy shape; the binding table owns live module instances. Unregistering
  a module hides its proxies and rejects execution. A genuinely registered replacement with the
  same signature rebinds the existing shape. A different owner claiming the same root is refused
  and logged with both owners/classes; the owner's other commands may continue registering.
- As of 7.7.2, when a module or external plugin reconnects, a handwritten command can rebind immediately
  only if its signature still matches and all arguments use Brigadier's `BoolArgumentType`,
  `IntegerArgumentType`, `LongArgumentType`, `FloatArgumentType`, `DoubleArgumentType` or
  `StringArgumentType`. Numeric bounds and string parsing modes must match. Any other parser
  requires the next Paper commands event (`/minecraft:reload`) or a restart, even if the
  replacement reuses the same parser instance. Rescanning the same active bean to add another
  command keeps the original custom parser and handler active.
- **`/ul reload` does not register command trees again.** It does not recreate containers or executors,
  rebind commands, or add/remove conditional commands. A changed conditional-registration key
  still reports that a restart is required. Installing/updating module JARs still needs a restart:
  Paper retains the registered argument-type instances. Before 7.10.0 these included a module's custom
  `TypeParser`, so rebinding an executor did not replace the parser. See [Commands (7.10)](#commands-710).
- Permission changes while a player stays online do not automatically refresh their client command
  tree. Reconnect or run `/minecraft:reload` to refresh it. Execution permissions are always checked
  live, independently of that cached client tree.
- A root first registered after the initial commands event, or a replacement with a different
  signature, waits for the next `/minecraft:reload` or restart. The console names it in one
  `Command /<label> from <owner> was registered after start-up; it becomes available after
  /minecraft:reload or a restart.` warning. This applies to real registration/connection APIs,
  not to toggling a conditional configuration value with `/ul reload`. The engine never triggers
  a global data-pack reload automatically.
- Paper rejects Bukkit plugin reload after a lifecycle handler is installed. This is distinct
  from `/minecraft:reload`, which reloads data packs and delivers another commands event.

**What to check in code that runs or dispatches commands.**

- Code that relied on the one-tick delay — for example a command body that expected the dispatching
  event to have finished first — must schedule that work itself with `runTask`.
- **Paper's rule for inventory clicks.** An `InventoryClickEvent` handler (including a GUI library's
  `onClick` callback) must not open or close an inventory directly, and must not call
  `performCommand` or `Bukkit.dispatchCommand` directly either: an UltiTools command dispatched there
  runs its body — which may open or close an inventory — inside the click event. Defer the call with
  `Bukkit.getScheduler().runTask(...)`.
- **A body that dispatches another command** runs the nested body on the same thread before its own
  has finished. The audit user (`AuditableDataEntity`'s current user, written into `created_by` /
  `updated_by`) is saved before each body and restored after it: the nested body sees its own sender
  (none for a sender that is not a player), the outer body sees its own sender again afterwards, and a
  thread that carried no user before the outermost command carries none after it.
- **`@UsageLimit` and re-entry.** A body that dispatches its own command while holding its lock gets
  the nested dispatch refused with the ordinary lock message (`SENDER`: from the same sender; `ALL`:
  from any sender). Acquiring never waits, so nothing blocks; the outer lock is released when the
  outer body returns, normally or by throwing. Schedule the nested call with `runTask` if it must run.
  A body that dispatches its own command **without** `@UsageLimit` and without a stopping condition
  recurses on the main thread until the stack overflows.
- **Two dispatches in one tick meet the cooldown.** The second of two dispatches of a `@CmdCD` command
  by one player in the same tick is refused.

### Command feedback and asynchronous unload (as of 7.0.0)

Framework command feedback now uses `Messages.send(sender, Text)` rather than sentence-key
`i18n` strings. With `language: auto`, each player receives their current client language;
console, command blocks and panel feedback use `fallback-language`. The wording and colours
of the bundled replies are retained. Help from an overridden `handleHelp` and custom parser exception details remain
module-owned (as of 7.10.0 the framework [generates help](#commands-710) otherwise); the parser helpers' fixed English details are not translated.

All sixteen framework keys use the `ultitools:` namespace:

- `command.error.op_required`, `command.error.no_permission`, `command.error.player_only`,
  `command.error.console_only`, `command.error.sender_locked`, `command.error.server_locked`,
  `command.error.player_lookup_busy`, `command.error.player_lookup_failed` (both 7.8.0+),
  `command.error.cooldown`, `command.error.player_not_found` (7.8.0+), `command.error.execution_failed`;
- `command.async.processing`, `command.async.timeout`;
- `command.reply.unknown`, `command.reply.usage`, `command.reply.argument_error`.

Override them in `plugins/UltiTools/messages/<locale>.yml` using dotted or nested YAML keys and
MiniMessage values. `/ul reload` re-reads framework catalogue overrides as well (as of 7.0.0). Arguments are
literal text or components, not MiniMessage templates: `<target>` and `<words...>` in usages
remain visible. Native translatable argument-error components are retained where Paper supplies
them; plain parser details are passed through literally.

`ValidationResult.failure(Text, String)` and `getErrorText()` provide deferred text for validators.
`ChainValidationResult.getErrorText()` reads the first failure, like `getErrorMessage()`. A
Text-backed failure returns **null** from `getErrorMessage()`; consumers must check `getErrorText()`
first. The existing String factories remain supported and custom String messages are sent unchanged.
`@AsyncCommand.processingMessageKey` now takes `<namespace>:<path>`; its colour comes from that
catalogue. An invalid value warns once per method and value on each executor (as of 7.1.0) and uses `ultitools:command.async.processing`.

`@RunAsync` and `@AsyncCommand` command bodies remain **framework-owned**, not module-owned.
They use `Scheduler.async().run`; synchronous bodies run inline on the global tick thread, or
are handed to `global().run` off that thread. Bodies are not entity tasks: a player leaving must
not skip the body and its completion/lock-release hooks. A timeout notice alone uses that player's
`entity(player)` context, or `global()` for other senders. Completion cancels its timeout task.
Timeout stops waiting and reports once; it never cancels or interrupts the body.

At server shutdown, **all command executors share about ten seconds of waiting in total**, including
accepted async invocations' completion hooks. Framework-owned executors are explicitly registered
and drained at the start of `onDisable`, before any framework service is shut down; module and root
container drains use the same remaining allowance. Only time actually waiting for command bodies
and, as of 7.10.0, for [ordered background queues](#scheduling-710) consumes it, not intervening service cleanup; starting shutdown again does not reset it. A single
module unload outside shutdown gives that module's executors one fresh shared ten-second allowance;
separate module unloads do not consume each other's allowance. Command waiting is independent of
the [UI shutdown allowance](#ui-storage-waits-at-shutdown-as-of-700).
New async submissions to unloading executors are refused. Once the allowance is exhausted, further
executors do not wait. Each executor still running warns once with its name and remaining invocation
count; bodies continue in the background without interruption. Do not block a command waiting for a
global/entity callback during unload: the unloading tick thread cannot run that callback while waiting,
and later framework submissions are refused once its scheduler retires. A module's injected scheduler
has its own retirement rules. Cooldown seconds remain plain integers without locale grouping.

## Legacy text system removed (as of 7.0.0)

7.0 has one text system: `Messages`, with dotted keys and MiniMessage values. It removes the
legacy `Language`, `Localized`, `MessageUtils`, `FrameworkText`, `OfficialLanguageFiles`, and
`@I18n` types, as well as the `i18n` attribute of `@UltiToolsModule`. The framework no longer
implements `Localized`. Remove overrides of `Localized#supported()` when rebuilding a module.

The removed entry points are `UltiToolsPlugin#i18n(String)`, `UltiToolsPlugin#i18n(String, String)`,
`UltiToolsPlugin#getLanguageCode()`, `UltiToolsPlugin#getConfiguredLanguage()`,
`UltiToolsPlugin#getLanguage()`, `UltiToolsPlugin#overrideLostPlaceholders(...)`,
`UltiToolsPlugin#supported()` (inherited from `Localized`),
`UltiToolsPlugin#commitLanguageProvenance()` (internal; renamed to `publishMessageCatalogue()`),
`UltiTools#i18n(String)`, `UltiTools#i18n(String, String)` (inherited from `Localized`),
`UltiTools#getLanguage()`, and `UltiTools#supported()`. Module code that calls
`UltiToolsPlugin#supported()` no longer compiles against 7.0.

| 6.x | 7.0 |
| --- | --- |
| `i18n("original sentence")` | Inject `Messages` and call `messages.send(sender, messages.key("a.b"), args…)`. |
| `String.format(i18n(k), x)` | Put a named tag such as `<name>` in the catalogue and pass `Arg.string("name", x)` (or `Arg.number` for a number). |
| `getLanguageCode()` | Inject `LocaleResolver`; call `fallback()` for the server's fallback `Locale`. Use `Messages` directly for per-recipient text. |
| Override `supported()` or declare `@I18n` / `@UltiToolsModule(i18n = …)` | Remove the override or declaration and ship `messages/<locale>.yml`. |
| `lang/<code>.json`, `.yml`, or `.yaml` | Ship `messages/<code>.yml` with dotted keys instead of sentence keys. |
| `MessageUtils.sendMessage(...)` | `Messages.send(...)` (use `Text.literal(component)` for an already built Adventure component). |
| Text for `@ConfigEntry(comment = "{k}")` | Put `k` in the module's `messages/<locale>.yml`; see **Module annotation text** in the section above for keys and `previousComments`. |

For example, move the translated template out of the Java call site. `recipient` below is a
player or another Adventure `Audience`.

```java
// Before (6.x, in the module)
void greet(Player recipient, String name) {
    recipient.sendMessage(String.format(i18n("Welcome, %s!"), name));
}

// After (7.0, in a managed module component)
@Autowired
private Messages messages;

void greet(Player recipient, String name) {
    messages.send(recipient, messages.key("greeting.welcome"), Arg.string("name", name));
}
```

```yaml
# messages/en.yml
# Supply the same key in messages/zh.yml with a Chinese value.
greeting.welcome: "Welcome, <name>!"
```

Module JARs no longer load or extract `lang/` resources, and the framework no longer ships its
own `lang/` catalogue. At startup, 7.0 checks only `plugins/UltiTools/lang/` and the `lang/`
folder directly inside each module directory under `plugins/UltiTools/pluginConfig/`. If it
finds any, it logs one INFO line with up to 20 paths and only a count for the rest. It does not
recurse or follow symlinked module directories or `lang` entries; the framework data directory
and `pluginConfig` may themselves be symlinks. The check does not run on `/ul reload`. It does
not read, modify, rename, or delete any legacy files or change the directories. Move any
translations you changed to the new override files manually; there is no automatic import.
A configured custom name such as `zh-myserver` still selects its official base (`zh`), and an
unmatched safe name selects `en`, without reading the old file or adding an invalid-locale warning.

## Legacy chest pages and confirmation widgets removed (as of 7.0.0)

7.0 removes `abstracts.gui.BaseInventoryPage`, `abstracts.gui.BasePaginationPage`,
`abstracts.gui.BaseConfirmationPage`, `widgets.Confirm`, `widgets.impl.ChatConfirm`,
`widgets.impl.InventoryConfirm`, `entities.Buttons`, `entities.ViewType` (all under
`com.ultikits.ultitools`), the old `abstracts.gui` package documentation, and
`DependenceManagers#initInventoryAPI`. Rebuild modules against 7.0. The framework no longer bundles
obliviate-invs or UniversalScheduler. Modules using `mc.obliviate.*` or `com.github.Anon8281.*`
directly must package those libraries themselves or rewrite that code; 6.x did not relocate them,
so such modules were using the framework's copies.

| 6.x | 7.0 |
|---|---|
| Extend `BaseInventoryPage`, implement `setupContent`, use `createActionButton` / `addToBottomRow` | Extend `DeclarativeGui`, call `super(ui, scheduler, player, id, Text.plain("Title"), rows)`, return a tree of `Container`, `TextButton` and `ItemDisplay` from `build(BuildContext)`, then call `open()`; see "Declarative screens use the UI service" above |
| Extend `BasePaginationPage`, implement `provideItems()`, call `goToPage(n)` | Keep the current page in a `StatefulWidget`'s `State`; build its data slice with `GridView.builder().startSlot(...).columns(...).items(pageItems, itemBuilder).build()`. Use a `TextButton`'s `onClick(Runnable)` to call `setState(...)` and rebuild the slice. `GridView` has no page-number API. For route navigation, `Navigator.of(context)` may return null; otherwise its state offers `push(route)`, `pop()`, `pushReplacement(route)` and `canPop()`. As of 7.10.0, a list screen outside a `DeclarativeGui` can use [`PagedGrid`](#user-interfaces-710) instead |
| `BaseConfirmationPage`, `BaseConfirmationPage.builder(player)...open()`, or `Confirm.gui(player, title, desc, onConfirm, onCancel)` | `ui.show(player, Confirm.builder(Text.plain(title)).addBody(Text.plain(desc)).build()).result()` using `com.ultikits.ultitools.ui.Confirm`; observe `UiResult.Completed` (`true` = yes, `false` = no) or `UiResult.Closed(reason)`. Labels default to framework keys `ui.yes` / `ui.no`; override with `.yes(Text)` / `.no(Text)` |
| `Confirm.chat(player, title, desc, onConfirm, onCancel)` | Send two clickable Adventure components from the module; see the example below |
| `ViewType`, `Buttons` | No replacement enum; use a `TextButton`'s own label or framework keys `ui.ok` / `ui.cancel` |

### Module-owned clickable chat prompts

Import `java.util.UUID`, `org.bukkit.entity.Player`, `net.kyori.adventure.text.Component`,
`net.kyori.adventure.text.format.NamedTextColor`, and
`net.kyori.adventure.text.event.ClickCallback` / `ClickEvent`. Given a target `Player player` and
`Runnable onConfirm` / `onCancel`, the module can send:

```java
UUID target = player.getUniqueId();
ClickCallback.Options once = ClickCallback.Options.builder().uses(1).build();
Component yes = Component.text("[Confirm]", NamedTextColor.GREEN).clickEvent(ClickEvent.callback(audience -> {
    if (audience instanceof Player clicker && clicker.getUniqueId().equals(target)) {
        onConfirm.run();
    }
}, once));
Component no = Component.text("[Cancel]", NamedTextColor.RED).clickEvent(ClickEvent.callback(audience -> {
    if (audience instanceof Player clicker && clicker.getUniqueId().equals(target)) {
        onCancel.run();
    }
}, once));
player.sendMessage(Component.text("Delete this home?").appendNewline().append(yes).append(Component.space()).append(no));
```

When writing callbacks in a module, account for these properties. Where a bullet mentions 6.x, it
compares with the removed framework chat confirmation (`widgets.impl.ChatConfirm`, which ran its
buttons through the `/ultitools_callback` command), not with callbacks a module wrote itself:

- **Lifetime:** prompts expire on the server after Paper's default callback lifetime (about 12 hours).
  Clicking an expired button does nothing. In 6.x, pending callbacks did not expire.
- **Command pipeline:** clicks do not fire `PlayerCommandPreprocessEvent`, produce the console's
  `issued server command: /ultitools_callback ...` log line, or pass through other plugins' command blockers.
- **Action exceptions:** Paper logs exceptions thrown by a button's action without disconnecting the player;
  the 6.x callback command silently swallowed exceptions.
- **Independent buttons:** clicking confirm and then cancel, or cancel and then confirm, runs each action once
  while both callbacks remain valid. This was also possible in 6.x. Modules that need mutually exclusive
  actions must enforce that condition in their own actions.
- **Module unload:** unloading a module does not revoke its pending callbacks. Until the callback expires
  (by default about 12 hours after registration), clicking an unused old button can still run action code
  from the unloaded module. In 6.x, these callbacks were retained without an expiry.

## Native item and sound APIs (as of 7.0.0)

UltiTools-API 7.0 no longer supplies XSeries or `XVersionUtils`, including the builder overloads
accepting `XMaterial` or `XEnchantment`. Rebuild modules against 7.0 and prefer Paper's native APIs.
A module that keeps XSeries must package and relocate it itself (shade + relocate); Paper's
`libraries:` mechanism is not available to UltiTools modules loaded by the framework.
Do not use a 6.x module build to judge the 7.0 framework: a module must be built against 7.0 and
contain no XSeries or `XVersionUtils` references for the native-material and teleport-sound UAT
rows; without such a build, record the row as blocked, not fail.

```java
// Inject ItemRenderer with @Autowired in the consuming bean.
ItemStack item = itemRenderer.render(ItemSpec.builder(Material.STONE).build(), player);
player.playSound(player.getLocation(), Sound.ENTITY_ENDERMAN_TELEPORT, 1, 0);
ItemStack enchanted = itemRenderer.render(ItemSpec.builder(Material.FISHING_ROD)
        .data(DataComponentTypes.ENCHANTMENTS, ItemEnchantments.itemEnchantments()
                .add(Enchantment.LUCK_OF_THE_SEA, 1).build()).build(), player);
player.sendActionBar(Component.text("Ready"));
```

Call the sound and enchantment APIs during gameplay, not from static initializers or enum constructors.
`ItemStackBuilder` is removed in 7.0; use `ItemSpec` and an injected `ItemRenderer` instead
(see [item construction migration](#item-construction-migration)).
The native `Material`, `ItemStack` and `Enchantment` entrypoints remain available. GUI glass colours,
button materials, teleport sound (volume 1, pitch 0) and notification text remain unchanged.
The unused `Sounds` enum and `Colors.getCode()` are removed; the `Colors` enum itself remains.
`Colors.getGlassPaneMaterial()` is new in 7.0.0 and does not exist in 6.x; code that has to compile on
both lines uses `Material.<COLOR>_STAINED_GLASS_PANE` directly.

## Item descriptions and storage (as of 7.0.0)

`ItemSpec` describes an item without creating a stack or choosing a viewer's language.
Inject `ItemRenderer` with `@Autowired` and call `render(spec, player)` when the viewer is known,
or `render(spec, locale)` when a locale is already available. Rendering needs a running Paper server.
Each call returns a new, independent `ItemStack`; the renderer is a framework singleton.
The framework resolves its `Messages` and `LocaleResolver` dependencies lazily from the root container;
module child containers inherit the same renderer. Creating a description alone needs no running server.
Unknown or block-only item keys fail at render time with `IllegalArgumentException`. Paper validates the
rendered component values, including its own lore-line limit; the renderer propagates Paper's rejection
rather than maintaining a second copy of that limit.

### Item construction migration

Use `ItemSpec` for descriptions that will be rendered for a viewer. Text belongs in the module's
language catalogue as MiniMessage; fixed Adventure components can be supplied through `Text.literal`.
Typed attributes cover names, lore, models, glint and tooltip display; other components use `data` or `remove`.

`ItemStackBuilder` is removed, including its existing-stack and string factories. Recompile callers
against 7.0 and replace them using this table; names and lore belong in language files, not `&` colour codes.

In the replacements below, `builder` is an `ItemSpec.Builder`, `spec` is its built description, and
`stack` is a rendered or existing `ItemStack`. `key`, `key2` and `key3` are catalogue `MessageKey`s.
Apply native stack/meta edits after rendering. The examples are compiled in the test tree's
`item/impl/ItemConstructionMigrationCompileCheck.java`.

| 6.x call | 7.0 replacement |
|---|---|
| `ItemStackBuilder.of(Material.X).name("&aA").lore("&7b").build()` | `ItemSpec.builder(Material.DIAMOND).name(key).addLore(key2).build()` then `itemRenderer.render(spec, player)`; catalogue values use MiniMessage |
| `.lore(String...)` / `.lore(List<String>)` | `builder.lore(List.of(Text.of(key2), Text.of(key3)))` replaces all lore |
| `.addLore(String...)` | `builder.addLore(key2).addLore(key3)` appends lines; fixed components use `builder.addLore(Text.literal(component))` |
| `.amount(n)` | `builder.amount(n)`; accepted range is 1–99, rather than silently clamping |
| `.glow()` | `builder.glint(true)`; no dummy enchantment is added |
| `.enchant(e, lvl)` | `builder.data(DataComponentTypes.ENCHANTMENTS, ItemEnchantments.itemEnchantments().add(e, lvl).build())` |
| `.removeEnchant(e)` | `stack.removeEnchantment(e)` removes only that enchantment; `builder.remove(DataComponentTypes.ENCHANTMENTS)` removes the whole component |
| `.hideAttributes()` | `builder.hiddenInTooltip(Set.of(DataComponentTypes.ATTRIBUTE_MODIFIERS))` |
| `.flags(flags)` | `stack.editMeta(meta -> meta.addItemFlags(flags))` preserves the native flag mapping |
| `.hideAll()` | `stack.editMeta(meta -> meta.addItemFlags(ItemFlag.values()))`; like 6.x, hides the flagged details, **not** the name or lore |
| No equivalent: hide the entire tooltip | `builder.tooltipHidden(true)`; this also hides the name and lore, unlike old `hideAll()` |
| `.unbreakable()` | `builder.data(DataComponentTypes.UNBREAKABLE)`; this is a non-valued flag in Paper 26.3 |
| `.customModelData(n)` | `builder.data(DataComponentTypes.CUSTOM_MODEL_DATA, CustomModelData.customModelData().addFloat(n).build())` |
| `.leatherColor(c)` | `builder.data(DataComponentTypes.DYED_COLOR, DyedItemColor.dyedItemColor(c))` |
| `.leatherColor(r, g, b)` | `builder.data(DataComponentTypes.DYED_COLOR, DyedItemColor.dyedItemColor(Color.fromRGB(r, g, b)))` |
| `.skullOwner(player)` | `builder.data(DataComponentTypes.PROFILE, ResolvableProfile.resolvableProfile(player.getPlayerProfile()))` |
| `.skullOwner(name)` | `builder.data(DataComponentTypes.PROFILE, ResolvableProfile.resolvableProfile().name(name).build())` |
| `.skullOwner(uuid)` | `builder.data(DataComponentTypes.PROFILE, ResolvableProfile.resolvableProfile().uuid(uuid).build())` |
| `.meta(metaModifier)` | `stack.editMeta(metaModifier)` with a `Consumer<ItemMeta>` |
| `.item(itemModifier)` | `itemModifier.accept(stack)` with a `Consumer<ItemStack>` |
| `ItemStackBuilder.of(existingStack)` | `ItemStack stack = existingStack.clone();` then, for example, `stack.setData(DataComponentTypes.MAX_STACK_SIZE, 16)` or `stack.unsetData(DataComponentTypes.MAX_STACK_SIZE)` |
| `.build()` / `.buildClone()` | `itemRenderer.render(spec, player)` already creates a new stack on every call; use `stack.clone()` to copy an existing stack |
| `ItemStackBuilder.of(String)` | `Material matched = Material.matchMaterial(name);` then `matched != null && matched.isItem() && !matched.isAir() ? ItemSpec.builder(matched) : null` |

`Material.matchMaterial` accepts current material names such as `"DIAMOND"`, `"diamond_sword"` and
`"minecraft:stone"`; the replacement above rejects unknown, block-only and air materials.
For an already valid, lowercase namespaced key, `Registry.ITEM.get(Key.key(name))` is another lookup option:
unknown or block-only keys return `null`, but invalid key syntax such as `"DIAMOND"` throws
`InvalidKeyException` in `Key.key`, rather than returning `null`.
The native `ItemFlag` examples deliberately use the same `addItemFlags(ItemFlag.values())` operation as
6.x `hideAll()` instead of maintaining a second flag-to-component mapping.

For changes to an existing stack, use Paper's `setData` and `unsetData` directly.
Pass-through values are applied unchanged, not localized. Patches are applied in insertion order,
followed by persistent-data markers; a later marker for the same key replaces an earlier one.

### Item text styles

Names use `ITEM_NAME`, not the italic custom-name component. The renderer does not restyle names.
Lore lines are rendered through `Messages` in the same locale as the name.
Specify any desired colours in the text rather than relying on a framework colour default.
Lore defaults to non-italic only when italic is unset; explicit italic or non-italic styling, including
styling on part of a line, is preserved and colours are unchanged. This deliberately differs from
vanilla's default italic lore.
The Paper 26.3 client check showed upright unstyled lore in the client's default purple,
while explicit italic and explicit red remained visible.

### Stored item arrays

`ItemStackUtils` keeps its five static entrypoints and returns `null` for absent input or conversion failure.
New writes use `ItemStack.serializeItemsAsBytes` and `java.util.Base64`, rather than a Bukkit Java object stream.
Reading uses the MIME Base64 decoder, so line-wrapped strings are accepted.
Empty decoded stacks become `null` slots, preserving the array's length and empty-slot positions.
Decoded bytes starting with `0xAC 0xED` are read as the legacy Bukkit object stream written by 6.x
`ItemStackUtils`; the old reader is private and no new writes use that format. This does not promise
support for every module-specific serialization scheme. New strings are not a format that 6.x readers understand.
`serializeItem` and `deserializeItem` use the same array format for one item; `deserializeItem` returns the
first slot, or `null` for an empty array or empty slot. `isValidSerialized` reports whether the array can be read.
Conversion failures are logged at SEVERE and return `null`. A captured 6.x string written on Paper 1.21.11
is covered by a legacy-reader regression test; MockBukkit does not prove Paper's cross-version data upgrading.
In the 7.7.0 real-server check, Paper 26.3 build 258 read a nine-slot array written by UltiTools
6.5.0 on Paper 1.21.11. It preserved the named, enchanted and damaged sword and its lore,
the paper's PDC marker, the shulker box and its nested contents, stack amounts, and all five
null slots. The decoded array also matched slot for slot after a new-format round trip.

On that Paper baseline, both a two-count diamond sword with the default stack limit of one
and a one-count diamond sword with `MAX_STACK_SIZE=16` and `MAX_DAMAGE=1561` serialized
successfully and retained their amounts and components after a rejoin. An asynchronous
probe also rendered one `PAPER` stack and looked up `minecraft:paper` in `Registry.ITEM`.
These observations cover the tested values and calls, not all component combinations or general
off-thread safety for item and registry APIs.

#### Stored-item limitations and backups

- `deserializeItem` returns `null` both for a successfully read empty item and for a read failure.
  Do not use that result alone to decide whether a saved value was corrupt. As of 7.10.0, use
  [`deserializeItemOrThrow`](#services-and-helpers-710) when the distinction matters; on earlier versions check
  the conversion log or use the array result from `deserializeItems`.
- Back up stored inventories and item strings **before upgrading**. A downgrade to an older game version
  cannot read item data written by a newer version. If a caller then saves its current or empty inventory
  normally, it can overwrite the unreadable original. Restore a matching backup when rolling back, and
  do not automatically save over item data that failed to load.
- The private 6.x reader depends on Paper's deprecated `BukkitObjectInputStream`. It will be removed
  in the first major UltiTools release after Paper removes that class. On 7.x, back up the store and
  use each module's supported load-and-save workflow to read and re-save all old item records, including
  offline records; just booting does not migrate untouched values. Module and external plugin developers
  can read trusted old arrays with `deserializeItems` and write them back with `serializeItems` after
  checking the read succeeded and the newly encoded value is readable. Preserve the backup and any record
  that could not be read or written successfully.
- `ItemStackUtils` is only for trusted data previously saved by your own server. Do not pass player uploads,
  chat input or externally supplied Java object streams into it. Its readers are not an input-sanitization
  or deserialization security boundary; corrupt or hostile input can exhaust memory, and the legacy reader
  has no class allowlist.

## Removed data-store overloads (as of 6.5.0)

The eight data-store members removed are:
`DataStore#checkOwnership(File, Class)` and `#checkOwnership(UltiToolsPlugin, Class)`, and
`getOperator(UltiToolsPlugin, Class)` / `getOperator(File, Class)` on `JsonStore`, `MysqlDataStore`
and `SQLiteDataStore`. Use `DataStore#getOperator(DataScope, Class)`; modules should call
`UltiToolsPlugin#getDataOperator(Class)`. This is a breaking binary change for third-party callers:
update and recompile before upgrading, or invoking a removed member can throw `NoSuchMethodError`.

## Class-name filter audit and no-op SecurityPolicy methods removed (as of 7.0.0)

The observe-only class-name filter audit and its startup summaries are removed. The deprecated
`SecurityPolicy.isSafeClassName(String)`, `isSafeParameterType(Class<?>)`,
`addTrustedPackage(String)` and `addDangerousClass(String)` no-op methods are removed, as are
`getSecurityPolicySummary()` and the `ClassLoaderUtils.recordClassloadFilterAudit(String, String)` /
`emitClassloadFilterAuditSummary(String)` audit bridges. There is no replacement name filter or
audit configuration. `SecurityPolicy.isValidModuleJar(File)` and
`isSafeFileStructure(long, int)` still reject invalid archives, files above 100 MB and archives
above 10,000 entries; these checks do not sandbox loaded code.

Module-scan diagnostics still report skipped classes through the plugin logger at `SEVERE`,
displayed as `ERROR` in the console and `error` in the panel stream. The 6.3.0 history below
records the audit's behaviour in that release, not its availability in 7.0.0.

## Message catalogues and automatic fallback (as of 7.0.0)

7.0 introduces namespace-bound `Messages` and `LocaleResolver`. Modules ship UTF-8
`messages/<locale>.yml` files containing stable dotted keys and MiniMessage values, optionally
with `source-language` in their own `plugin.yml` (default `en`). Nested mappings and dotted keys
are equivalent. Scalar keys and values are read as literal strings, so unquoted `yes`, `no`,
`Yes`, `true`, `123`, `null` and `~` are not converted to YAML booleans, numbers or nulls.
Lists and non-scalar keys are rejected with warnings; nested mappings still group dotted paths.
Only `.yml` is read (`.yaml` warns), files must be UTF-8, and a UTF-8 BOM is accepted.
`§` and `&` colour codes are not interpreted in these new catalogues.

- **New installations:** `language: auto` follows each player's current client locale.
  `fallback-language: auto` chooses `zh` for the system time-zone IDs `Asia/Shanghai`,
  `Asia/Urumqi`, `Asia/Hong_Kong`, `Asia/Macau` and their listed aliases `PRC`, `Asia/Chongqing`,
  `Asia/Chungking`, `Asia/Harbin`, `Asia/Kashgar`, `Hongkong`, `Asia/Macao`; all other IDs choose
  `en`. UTC offset is deliberately irrelevant: `Asia/Singapore` and `Etc/GMT-8` still choose `en`.
  Startup and a successful full `/ul reload` resolve this once and report the selected language
  and reason. Player locale is never cached.
- **Explicit choices:** `fallback-language: en`, `zh` or another locale always wins, regardless
  of `language`, and bypasses time-zone detection. An automatic, blank or missing fallback first
  inherits a concrete `language`; only an automatic, blank or missing `language` uses the time-zone
  rule. Thus `language: en` with `fallback-language: auto` uses English for both players and console,
  even in China. A custom language such as `zh-myserver` supplies its official base (`zh`).
  To choose Chinese on UTC-based hosts or containers, set `fallback-language: zh`
  in `plugins/UltiTools/config.yml` and execute `/ul reload`.
- **Existing configurations:** operator files are not rewritten. An existing concrete
  `language: zh` or `en` with no fallback keeps that language as its fallback, rather than
  inheriting the newly shipped default through Bukkit defaults. In automatic player mode,
  a missing fallback uses automatic time-zone selection. This means a new UTC installation
  defaults to English, unlike 6.x's shipped Chinese default; Chinese clients still receive
  Chinese whenever their catalogue supplies it. If an operator removed `language` from an existing
  configuration, 7.0 treats it as `auto`, not the former 6.x Chinese default; it does not restore
  that key on disk.
- **Lookup:** requested locale → fallback locale → module source locale → namespaced key;
  regional locales also try their language-only catalogue. Parameters use the requested
  rendering locale, even if the message text came from a fallback catalogue. Missing keys
  warn once per key (before 7.13.1, once per key and requested locale). Ship a base catalogue such as `zh.yml` when supplying
  `zh_CN.yml` or other regional variants; a regional-only language warns on load but is not selected
  for other regions or language-only requests.
- **TPS diagnostic rounding:** in 7.0, `monitor.tps_update` intentionally uses the catalogue renderer's
  half-even rounding (`19.125` → `19.12`), rather than the 6.x `%.2f` half-up result (`19.13`).
- **Operator translations:** put only overrides in
  `plugins/UltiTools/pluginConfig/<module>/messages/<locale>.yml`, or
  `plugins/UltiTools/messages/<locale>.yml` for framework messages. New locale files add
  languages. The framework reads these files but never writes them. It rewrites its own
  `messages/reference/` examples from shipped bytes at startup; editing those examples has no
  effect. `/ul reload <module>` reloads module overrides. `/ul reload` reloads the framework's
  overrides and its locale configuration.
  Log lines, the `/ul reload` summary and module reload reasons are rendered in the server's
  fallback language; chat replies and titles use each player's language.
  If `language` and `fallback-language` are both set and differ, framework logs and reload summaries
  follow `fallback-language`.
  A malformed override file is ignored with a warning; its messages revert to the bundled text, not
  the last valid override. Deleting the override file also restores the bundled text.
  `/ul reload` also re-reads the bundled catalogue from the framework JAR on disk. Replacing or
  partially copying the JAR while the server is running can break framework messages until restart;
  stop the server before replacing the JAR.
- **Migration:** 6.x language files, sentence keys, custom language names and operator edits
  are not automatically converted to the new catalogues. Re-create the required overrides
  with dotted keys and MiniMessage syntax; see [Legacy text system removed](#legacy-text-system-removed-as-of-700).
- **Module annotation text:** `@ConfigEntry(comment = "{path}")`, `@CmdExecutor(description = …)`,
  and `@CmdParam(suggest = …)` without a matching provider method look up names only if they match
  `[a-z0-9_-]+(\.[a-z0-9_-]+)*` and are at most 128 characters. A matching key in the server fallback
  language or the module's source language renders as plain text. Other spellings and missing keys
  stay literal: comments keep their token and warn once per field per configuration load (at startup and on
  each reload); descriptions and hints keep their
  original text. A single lowercase word such as `amount` is also a valid path and resolves if the
  module has a top-level message with that name. Use a full sentence for literal descriptions and
  hints, or an explicit dotted key for translations.
  Move 6.x token translations from `lang/` to `messages/<locale>.yml`. If the wording has changed,
  list the old 6.x text in `@ConfigEntry(previousComments = …)` so the framework recognizes the
  existing comment as its own. Text that only matches an old custom `lang/` file stays as operator content.
  Modules using the legacy connector constructor have no module message catalogue, so their tokens
  do not resolve and descriptions and hints stay literal. Switch to the standard no-argument
  module constructor to use a catalogue.
- **Module config comment limits:** Changing or removing an override, or switching the server
  fallback language, can leave the previous override text in the module's `config.yml`. If it no
  longer matches a known rendering, the framework preserves it as operator content. Delete just that
  comment line (not the setting, and do not leave a bare `#`); if no other comment remains attached to
  the setting, the next successful reload or startup that can write the file inserts the current text.
  The framework itself registers modules only at startup; if third-party code constructs a replacement
  while the old instance is still running, construction-time comments use the old instance's published catalogue.

### External plugin messages (as of 7.0.0)

A connected `JavaPlugin` that ships a top-level `messages/<locale>.yml` in its own JAR
gets an injected `Messages` bound to its plugin name, normalized just like a module name.
The filename before `.yml` must be a locale accepted by the text engine (for example, `en`
or `zh-CN`); other bundled files such as `messages/config.yml` are ignored. The catalogue
format and recipient-locale rules are the same as for modules. The source language comes from
`source-language` in `paper-plugin.yml`, or in `plugin.yml` when there is no `paper-plugin.yml`,
and defaults to `en` when absent or invalid. Without a recognized bundled locale file, no
catalogue is loaded or directory created, and the plugin inherits the framework `Messages`
instance, **with no guarantee about its namespace**. For a framework key, pass an explicit
key such as `MessageKey.of("ultitools", "ul.help")` rather than deriving it from the injected instance.

Put overrides in `plugins/<plugin name>/messages/<locale>.yml`. After a successful connection,
`plugins/<plugin name>/messages/reference/` contains informational copies of the bundled files;
changing those copies does not change messages. A refused connection does not write copies.
Disconnecting withdraws the in-memory catalogue but leaves message files on disk. Before 7.2,
`/ul reload` did not refresh these overrides. A plugin can still call
`UltiToolsAPI.reloadMessages(this)` to refresh only its messages; this is a no-op for a connected
plugin without a bundled catalogue and throws `IllegalStateException` for an unconnected plugin.

A plugin that ships a catalogue cannot connect if its normalized namespace is reserved by
UltiTools, matches a loaded module, or is already published by another external plugin.
If the external plugin publishes first, a later module trying to publish that namespace is
refused instead, even if its name matches exactly. A legacy connector module that does not
publish a catalogue cannot replace an external catalogue either.

## 7.16

If your module depends on 7.16.0 behavior, declare at least `api-version: 71600`
(see [how levels are numbered](#module-loading-79)).
External plugin developers using `UltiToolsAPI.connect(this)` should document the minimum
UltiTools release separately. Paper's `api-version` does not enforce this floor.

### Forms and confirmations (7.16)

As of 7.16.0, module authors and external plugin developers can call `TextInput.Builder.sensitive()`
to leave a field blank on retries and redraws. Omit `initial(...)`. Submission rules and the
submitted answer can read the text. Draft actions receive an empty string for this field.
The vanilla client still shows what the player types and may send it with other clicks.
Use `FormPage.Builder.belowDiscarding(key, node)` for a Back button that sends only its action
and discards all edits. Ordinary fields and existing buttons keep their behavior.
Server operators need no configuration changes.

As of 7.16.0, `Confirm` puts No before Yes for `yesTone(Tone.DANGER)`, including in
`UiPage`. Other tones keep Yes first. Module authors and external plugin developers
can call `cancelFirst(false)` to restore Yes first or `cancelFirst()` to put No first
for any tone. No still returns false and Yes still returns true. In custom button
renderers, use `ControlState.tone()` to highlight danger. Index 0 now denotes No
when No comes first.

In a standalone Paper confirmation, Escape previously did nothing. With Yes first,
Escape now returns `Completed(false)` once, just like clicking No. There is no Leave
button. This also closes a player's `@CmdConfirm` prompt and sends the command's
not-run message. With No first, the dialog adds Leave. Both Leave and Escape return
`Closed(PLAYER)` without an answer. In `UiPage`, Leave and Escape keep that same
close behavior in either order. Server operators need no configuration changes.

Check both the submitted result and the close reason when handling a form or confirmation.
In 7.15.2, a disconnect, replacement or owner unload during shutdown could already
produce `Closed`. Players can now trigger it directly on a standalone dangerous
confirmation with the default order. Calling `value()` on `Closed` throws
`IllegalStateException`, so an unguarded `if (result.value())` skips even the
cancellation branch. Check `isCompleted()` before reading the answer.

```java
ui.show(player, confirm).result().thenAccept(result -> {
    if (!result.isCompleted()) {
        if (result instanceof UiResult.Closed<?> closed) handleClose(closed.reason());
        return;
    }
    if (result.value()) performAction();
    else handleNo();
});
```

For standalone No-first dialogs without the panel pack, both answers move from the
footer into the scrolling body. Only Leave stays in the footer. With the pack and
Yes first, both answers move to the footer on short panels. On paged panels, No
alone occupies the footer.

### Panel appearance (7.16)

As of 7.16.0, `Confirm` and `Notice` use the component page background, fonts and buttons
when the dialog resource pack is active. Long messages wrap across pages. Answer buttons
stay in place as players turn pages. If a part cannot be drawn, only that part falls back.
Body text the panel font cannot render, such as italic text, appears centered in the native
font. Translatable parts of the body, such as item names, occupy separate rows.
To keep a sentence on one line, resolve those parts on the server first.
Players in automatic mode who do not load the pack still see native dialogs.

As of 7.16.0, packed `Confirm` and `Notice` titles default to left alignment.
The `LayoutPart.TITLE` slot changed from 256 × 20 to 288 × 10 pixels. Module
authors and connected plugin developers should check custom title padding,
icons and multi-line renderers. If the title does not fit, the dialog uses its
native title and logs a warning. Packed `Choice` titles still use 256 × 20 pixels
and default to centered text.

As of 7.16.0, a dialog with no explicit theme in a `UiPage` uses the standalone palette
(dark by default) until the first layout appears. Subsequent dialogs inherit the most recent
layout's theme. An explicit dialog theme applies only to that dialog. Standalone defaults
are unchanged.

Module authors and connected plugin developers can keep a fixed theme or use
`Theme.serverOr(Theme.DARK)` to follow the server palette. A valid `dialog-panel.colors`
override selects the server palette on the next display. Otherwise the supplied fallback
applies. Before display, color getters describe the fallback. Theme equality also accounts
for whether the theme follows the server.

### Icons and resource packs (7.16)

Keep the label meaningful when an icon is omitted in the plain view.

As of 7.16.0, module authors and external plugins using `UltiToolsAPI.connect(this)`
get full-size item icons in 16 px panel slots without code changes. Previously,
570 items used a centered 8 px icon there. The panel now uses matching client
textures (for example, a crossbow at rest) or original artwork for chests,
shields, beds, banners and other models. Click areas, 8 px icons and their
substitute warnings, and plain dialogs stay the same. At 16 px,
`UiIcon.item(Material.PLAYER_HEAD)` shows a generic face. `UiIcon.head(UUID)`
still uses the native head object. The server makes no skin lookup.

As of 7.16.0, the panel uses `ultitools-dialog-panel-3.zip` (2,097,868 bytes,
SHA-1 `b5e680c809b622750a01c8aa710ed96a7cd4919f`). The pack ID stays the same
and the new digest lets clients replace cached v2 content. Server owners using
the default automatic source or disabled panels need no changes. Mirrors must
serve the matching v3 ZIP. If you explicitly set `dialog-panel.url` to the
v7.15.0 panel download, clear it or point it to v3. Otherwise the downloaded
ZIP fails the digest check and the client falls back to plain dialogs.
With `dialog-panel.mode: merged`, replace the full `assets/ultitools` tree
with the one from `ultitools-dialog-panel-3.zip`, including license notices,
and update the merged pack digest. Missing assets or the old v2 fonts can
make confirmation and notice text unreadable, including the answer labels.
UltiTools cannot inspect your merged pack. It logs a reminder at startup and
on each configuration reload, even with the correct assets. The optional controls pack
`ultitools-dialog-controls-1.zip` is unchanged.

### Pages and actions (7.16)

As of 7.16.0, module authors and external plugin developers can use the experimental
`PagedBody.of(scope, source, start)` to wrap and page text with label metrics.
Start at zero and pass `nextStart()` back as the UTF-16 offset in the same resolved
text until the optional is empty. Reserve room for navigation with `scope.withSize`.
Leave at least one pixel between the text and a button below it so the button
does not cover descenders. For example, use `Node.column(2, page, nextButton)`.
The area must fit one line and each measured grapheme. The ordinary fallback
estimates unmeasurable text per grapheme and always fits at least one such
grapheme per line. An ancestor line limit does not truncate a page. Save visited
offsets for backward navigation. Resolve translatable item names first to avoid
literal keys. Paging discards click and hover events, custom fonts and obfuscation.
Existing labels and server configuration need no changes.

Use the page session to handle navigation and completion.

As of 7.16.0, module authors and external plugin developers can use
`confirm.mapAnswer(yes -> yes ? Action.BUY : Action.BACK)` to share one action type
across choices and confirmations. The dialog backend keeps the question's appearance,
button order and dismissal behavior. A throwing mapper or a null result interrupts
the session without invoking the action. Ordinary failures show the page error.
Virtual machine errors propagate after interruption. Keep the mapper free of side effects.

As of 7.16.0, the sealed `UiIntent` interface also permits `Confirm.Mapped`.
Switches covering only the previous subtypes no longer compile over `UiIntent<?>`.
Old bytecode still handles the original intents but throws `MatchException` when
passed a mapped confirmation. Include a `default` branch as required since 7.15.

As of 7.16.0, `onAsyncWithContext((state, answer, context) -> ...)` supplies a thread-safe
`context.isCurrent()` snapshot for this action. A waiting screen keeps it current.
Changing pages, closing, disconnecting or unloading the owner invalidates it.
With delayed server ticks, even a current action can time out on a late result.
The existing two-argument `onAsync` keeps its original signature.
Recheck on the server thread immediately before a charge or item grant and still
deduplicate by business ID. A direct `page.on(state, answer)` call has no current session.

As of 7.16.0, `onResult` and `onResultAsync` accept `UiPage.continueWith(state)`
or `UiPage.end(value)`. After `show`, use `result()` for the typed outcome and
`session()` for the original `UiSession<Ack>`. A close keeps its reason even if
the action subsequently returns a value. Existing page definitions need no changes.

### User interfaces and messages (7.16)

The dialog guidance applies to both module authors and connected plugin developers.

As of 7.16.0, a dialog with a single string over 65,535 modified UTF-8 bytes fails
before sending. Previously the packet encoder could disconnect the player. This
applies to plain dialogs, panels, fallback pages and redraws. A standalone dialog
closes as `UNSUPPORTED`. A failed `UiPage` redraw closes as `INTERRUPTED`.
The warning identifies the owner and byte
count and omits the string. Module authors and connected plugin developers should
split long content into separate strings and shorten initial values and labels.
Server owners need no configuration change.

As of 7.16.0, automatic plain layout pages allow up to eight body entries and
eight actions separately. Eight lines and a Save button now fit on one page.
Module authors and connected plugin developers should update tests that depend
on the previous page breaks or call `clickKey` with automatic `Controls.pages`
keys. Replace `pages.Page.NEXT` (English) or `pages.页.NEXT` (Chinese) with
`pages.page.NEXT` and use `pages.page.PREVIOUS` for the previous page.
Explicit `key(...)` values are unchanged. Use a unique key per pager on the
same page. Stepper and quantity keys still depend on the displayed name.

As of 7.16.0, `Choice.Builder<T>.emptyMessage(Text)` lets `build()` return
a `Choice<T>` with no options. Without this setting an empty list still throws
`IllegalArgumentException`. Duplicate option values still fail validation.
With options, the message stays hidden. With none, the message follows the body
and the only button uses the choice's cancel label when set. Otherwise a
`UiPage` keeps its cancel label, just as it does with options. A standalone
empty choice defaults to localized OK.
The button and Escape both return `Closed(PLAYER)` without calling a page action.
Custom button parts receive the exit index (-1). Code that accepts choices from
other callers should check `options().isEmpty()` before reading the first value.

As of 7.16.0, both kinds of developer may use `Choice.Builder.detailLines()`
to move native button details below the body, `Node.icon8` and `Node.icon16`
to select fixed slots and `Card.Builder.compact()` to reduce spacing. The defaults
and the integer icon factory remain available. Server owners need no configuration
change.

### Test kit (7.16)

Use a matching test kit and framework version for in-process tests.

As of 7.16.0, `RealServer.assertNoErrors` recognizes `ImmutableList.forEach` from Paper's `guava-33.6.0-jre.jar` in shutdown POI traces. Plugin and unknown frames still trigger a failure.

As of 7.16.0, module and connected plugin tests can call
`TestLayout.assertTextContrast()` to report text below 3:1 contrast with the
underlying fills. This optional check samples the centerline of each drawn run.
It checks solid circles and skips samples obscured by images or unsupported
graphics. A skipped sample gives no evidence of readable contrast. Native
controls, borders and client effects are outside the check.

As of 7.16.0, `TestDialogs.panelPack(player, false)` exercises ordinary layout
fallback on subsequent renders. `panelPack(false)` applies to all players and
clears overrides. The default remains true. In either presentation, use
`dialogs.clickKey(player, "add", values)` for a button declared with
`below("add", ...)`. Supply all form fields, including for `belowDiscarding`.
These additions are experimental.
Server operators need no configuration changes.

## 7.15

7.15.2 introduces no breaking API changes. Modules that rely on the fixes in this patch
should declare `api-version: 71502`.

If your module depends on 7.15.0 behavior, declare at least `api-version: 71500`
(see [how levels are numbered](#module-loading-79)).
External plugin developers using `UltiToolsAPI.connect(this)` should document the minimum
UltiTools release separately. Paper's `api-version` does not enforce this floor.

### Storage (7.15)

- As of 7.15.2, if a normal server stop cancels a queued delivery before it starts,
  `OwedItems.give` completes with `WAITING` once the items are back on the waiting list.
  Previously, shutdown could leave the record `DELIVERING` and incorrectly report a storage
  failure. If some items were delivered, only the known remainder waits. Operators should
  still check `/ul owed list` for uncertain deliveries after a crash. Module authors and
  connected external plugin developers need no code changes.
- As of 7.15.0, an edit can succeed even if rendering the whole YAML file would change an unrelated
  line. For example, operators can keep `007`, `[minecraft:stone, minecraft:dirt]` and hand-aligned
  comments elsewhere in the file. Earlier versions refused the entire write. The writer copies those
  lines from the original and checks all values again before saving. If it cannot isolate the edit,
  it names the setting and leaves the file alone. See [remaining limits](#layouts-the-write-gate-cannot-keep).
- As of 7.15.0, a Windows file lock during a configuration move can delay a save by up to 150 ms of
  backoff. Previously the first such failure ended the save. The writer checks the destination before
  retrying after 10, 20, 40 and 80 ms. If another editor saved changes, reload and reconcile them.
  A lock that also prevents reading the destination ends the save immediately because the writer
  cannot verify the file. Close the program holding the file and try again.

Module authors and external plugin developers using the framework's configuration writer need no
code changes. Keep handling write refusals and I/O errors. A plugin's own file operations are unaffected.

### User interfaces and messages (7.15)

As of 7.15.0, operators can set `dialog-panel.animations: false` to disable layout motion
while keeping panels enabled. The default is true. Module authors and external plugin
developers can place `Spinner` and `Skeleton` in a layout with localized text for plain
dialogs. Existing dialogs require no changes. In packed layouts, the 8 px indicators
snap to a text line (up to 4 px vertically) and continue from the current client frame
when reopened. Use separate rows for multiple placeholders. Panels fade from the theme background on
first open and when the layout title changes. Same-title updates in a session, forms
and default 18-line pages appear immediately. Set an explicit positive fade on an ordinary 18-line page to add the 11-pixel veil slot. Low frame rates can skip the first opaque frame.

As of 7.15.0, module authors and connected JavaPlugin authors can opt into dialog images.
Put static PNGs in your JAR under `dialog-images/` or `dialog-images/background/` and call
`DialogImages.generate()` once on the server thread at startup. Upload the logged ZIP unchanged
and switch to `offer(httpsUrl, sha1)`. A missing or mismatched download leaves only local assets.
One invalid PNG prevents generation of the entire pack. See the `DialogImages` Javadoc for names and limits.
Earlier versions had no image registration. Existing plugins and server owners need no changes.

As of 7.15.0, eligible players who load the framework pack can receive up to eight additional
image packs (16,000,000 bytes total) in one optional request. This adds a client resource reload.
Downloads are selected by case-sensitive owner name, ignoring the `module:` or `plugin:` prefix.
The full key breaks ties. Merged sources use neither download slots nor download bytes.
Clients connect directly to the download sites chosen by module and connected plugin authors.
Server owners can block a source with `dialog-panel.images.disabled` or copy its generated
`assets/uti_…` directory into their own pack and list it in `dialog-panel.images.merged`.
Copy the exact logged key, including spaces and case, e.g. `"module:Star Bay"` or `"plugin:Harbor"`.
Disabled wins. At the end of startup and on each settings reload, the server warns once per
unmatched key. A typo leaves the intended source unchanged. Invalid lists disable all images
and produce a warning on every reload.
Global merged mode skips the main and image downloads. Set `dialog-panel.controls` to `"off"` to skip the optional shader download too. Copy `assets/ultitools` as well and list each merged owner.
Reload settings and reconnect for new downloads. Both kinds of author can use
`backgroundImage("bay")` with `dialog-images/background/bay.png`. Backgrounds render
at triple scale, centered at the top. Keep essential text and controls in the layout.
For inline images use `Node.image("badge", 24, 24, Text.plain("Badge"))` with the original
PNG dimensions and a localized alternative for the plain dialog. An empty alternative skips
a decorative image without consuming a plain dialog entry. Both image methods validate
the file stem against `[a-z0-9_-]{1,48}` immediately. Use `Node.box` for a border or fill.
Missing images leave the allocated space transparent. The server warns per image and reports
requested and registered dimensions for mismatches. Players can retry on reconnect. Failures
from three distinct players without an intervening success pause downloads for that source
until restart or a source change. Repeated failures from one player count once.

As of 7.15.0, the client can discard every pending pack when a download fails, including packs sent by
other plugins at the same time. Active packs stay loaded. UltiTools retries discarded companions
once when its own image batch reports a failure. If only another plugin's download fails,
discarded images wait for reconnect. Stagger downloads or merge the assets to avoid overlap.

As of 7.15.0, module authors and external plugin developers can return a `Layout`
from a `UiPage` view or open it directly with `ui.show(player, layout)`. Direct display
closes on the first action and returns it through the session result. A direct `FormPage`
validates the inputs and returns its mapped action. Without the pack both entry points
use the plain view. A custom `fallback` must be a `Choice`, `Confirm`, `Notice` or `Form`.
A nested layout or chest grid fails at construction. Earlier versions only offered ordinary dialog pages.
With the pack loaded, a panel covers the native focus outline and retains Escape
and a separate Leave button. Each page accepts one answer. For rapid repeats
on a layout target or a form button below the inputs, keep its unique key and visible
position unchanged and finish the action immediately. A click sent from an earlier
page then runs the current page's action. On panels without form inputs, a change
in the number of rendered text rows preserves the target only if both panels have
at most 13 rows (117 pixels including any alignment shift). If either has 14 or
more rows, changing the row count can move the whole panel on a small screen.
The 300 ms guard then applies even to a stationary accordion header. Changes to
the alignment shift or visible target area also restore the guard. Layout targets
on forms still require the same row count. For form buttons, reuse the same `Form`
instance for that record. A new record needs a new form.
If two clicks arrive in the same tick before a redraw, a layout accepts only the first.
The next target is still unknown. Form buttons can queue up to 64 clicks against the
same form and button identity, processing one per tick. Older drafts cannot overwrite
edits from newer pages. A pending action discards queued clicks, ignores further
answers and restores the 300 ms guard on the next page even for unchanged keys.
Change the key when the operation changes.
On pages 154 to 162 pixels tall, a gap of one to seven pixels above a popup
ignores clicks. Other visible areas outside the popup still dismiss it.
In a custom stack, start an overlapping foreground graphic on the same row as
the graphic underneath or on a lower row. The client draws higher rows first.
The build scope uses the message language, including a server language override.
Labels wrap or truncate after at most 1,024 character clusters per line, even for
invisible text. Truncated labels keep the full text on hover.
With merged panels or an active automatic offer after first use, UltiTools warms up
cards, controls, icons and a native dialog once without showing it to a player.
Server owners need no new setting. For ordinary pages, above 160 KiB of component JSON the server warns
once per owner. Above 256 KiB or if the drawing cannot be rendered safely, the
session uses the plain page. An oversized component is still a layout error.

As of 7.15.0, modules and connected plugins can compose optional Card slots, Badge,
Separator, Alert and EmptyState using existing layout nodes. Set a key or hint on
an Alert or EmptyState after supplying an action. Use labels for essential information
since plain dialogs omit decorative icons, colors and unlabeled rules. In a row,
wrap a horizontal separator in `Node.fill(rule)` to assign its width.

As of 7.15.0, Accordion and ButtonGroup take stable GroupItem IDs. Page state owns
expanded and selected IDs. Pass the clicked ID to toggle on a view constructed from
the latest state. A second click closes an open section and retains a single button
selection. Plain views mark expanded sections and selected buttons in their labels.
Removed IDs are ignored. Keep click keys unique across the page and change the key
when the action changes meaning. The default key is the item ID.

As of 7.15.0, data views use top-level part enums in `ui.layout`, just like controls.
For example, use `TablePart.CELL` for table cells and `ChartPart.MARKER` for chart markers.
Both module authors and connected plugins can import these types directly.
Set table stripes on `TablePart.ROW` and menu backgrounds on `PopupMenuPart.OPTION`.
Explicit cell and card fills take precedence. Tables, trees, card lists and popup menus
accept entries with more specific action types, including rows chained with `.key(...)`.
Custom component builders that call `arrange` must declare `.arrangeable()` to enable
`.layout(...)`. Use `target(title, action, child)` for a single action.
Use `target(title, action, child, suffix, repeatLabel)` for a key suffix or repeated actions.
Pass a repeat label for an automatic key prefix, or null to use only an explicitly set key.

With the panel pack, checkboxes draw a rounded box and a check, radio options draw a
ring and a dot, and tree and accordion chevrons point right when closed and down when open.
Disabled marks use the muted theme color. A vertical bar marks tree selection.
By default, every tree row reserves 14 pixels after indentation and before the label, including leaves. At narrow widths
the label may shorten earlier. Its full name remains available on hover.
Radio, tree and accordion marks follow a changed parent text color. Otherwise they
use the accent when enabled and the muted color when disabled. On `CheckboxPart.MARK`,
`RadioPart.MARK`, `TreeListPart.SELECTION`, `TreeListPart.EXPANDER` and `AccordionPart.MARKER`,
`textColor` controls only the check, dot, bar or arrow. Clearing it restores the state
default (surface for a checked box). Set `border` independently for the outline.
For a red dot and ring use `b.textColor(0xff0000).border(0xff0000)`. Use `fill` for the background.
Symbols center inside the padding. Set `textAlign` to START or END to move them horizontally.
Use `render` for a different symbol and `layout` to move the part.
A four-column grid of 32 radio options with long labels and a tooltip on every option
can exceed the 256 KiB page limit. If smooth curves push an ordinary page or a directly
displayed standalone `Form` over its size limit, the framework tries bitmap curves once
before falling back to the plain view. A `FormPage` over 512 KiB goes straight to the
plain form or its configured fallback.
Default graphics reject `bold` and `fontSize`. Apply those to the label instead.
The panel alone draws the marks in pixels. Plain views keep their localized choice
states and the tree and accordion prefixes (`+` when closed, `-` when open).

Data views are immutable. Use factories such as `Table.of` and `TreeList.Entry.of`.
The methods `style`, `render`, `items`, `layout` and `plain` keep the concrete view type.
A styled card can be passed directly to a list or menu. To arrange cells or weekday
headings use `items(TablePart.CELL, ...)` or `items(DatePickerPart.WEEKDAY, ...)`.
Labels inherit the frame's text color, size and weight unless overridden. A standalone
card rejects direct edits to undeclared parts. A nullable setter declares a part
even when its value is absent. List styles skip missing content. A renderer can
supply either card side. Line chart labels and legends apply in compact layouts.
For new actions in `render`, `layout` or `items`, supply `plain(scope -> ...)` or a
page fallback. Otherwise the framework warns once per callback class and part.

Use `Controls.button(name, action, Tone.PRIMARY)` for a primary button.
Buttons, cards and dropdown triggers take their content width in a row and fill
their column. For example, `Node.row(4, yes, no)` leaves space after the buttons.
Use `Node.fill` to share the remaining space. Setting `ButtonPart.BODY` width to
zero still requests content width even in a column. Use `key` and `hint` to name
action targets and provide hover text. Ordinary `Controls.button` buttons and
actions in `Alert` and `EmptyState` do not preserve rapid clicks by default.
For repeats, set a unique `key` on the built component and change it when the
record changes, even if the caption and action value stay the same.
Pages, steppers and quantity bars assign
stable keys using the control type and displayed name. Explicit keys replace that
prefix. Pages and steppers append the direction. Quantity bars append the value
for numbered segments and the direction for compact controls.
Tabs and radio append the zero-based index to an explicit key, so change the key
when reordering options. Use unique prefixes for controls with identical names.
Buttons passed directly to `FormPage.below` default to a centered, square-cornered
15-pixel face with a 20-pixel click area. Null date selection and browsing actions independently disable
those operations. These changes affect only the experimental 7.15.0 API.

As of 7.15.0, module authors and connected external plugins can opt into experimental
`ui.layout.Controls` for tabs, pagination, steppers, discrete quantity bars, switches,
checkboxes and radio choices. Pass the current value from page state and map available
values to actions. A null action factory disables the whole control. Selected choices
and steps outside the bounds have no action. Page numbers clamp to the available
range starting at one, with at least one page. Choice indices start at zero. Invalid indices
(including -1) leave all choices unselected. Quantities clamp to the given bounds.
Only reversed bounds throw `IllegalArgumentException` for the range.

As of 7.15.0, module authors and external plugin developers can opt into experimental
`TreeList`, `Canvas` and `PixelArt` in dialog layouts. Existing views and operator
settings are unchanged. Supply unique tree IDs, reserve 14 pixels per row and provide
a plain text alternative for RGB images (up to 32 by 32 cells and 513 merged boxes).

As of 7.15.0, module authors and connected external plugins can leave cells unpainted
with `PixelArt.TRANSPARENT`. Use 24-bit RGB for visible cells. Convert a binary-alpha
`getRGB()` result with `(argb >>> 24) == 0 ? PixelArt.TRANSPARENT : argb & 0xffffff`.
Raw ARGB white (-1) is rejected. Transparent images keep their size and text alternative.
They skip the solid base, so complex patterns can reach the 513-box limit sooner.
Use larger areas of one color or a smaller grid. The content plate remains on by default.
Set `Layout.Builder.contentFill(false)` to show the background image through gaps in
FULL or PANEL mode. This also removes the panel border and fade. FULL keeps the screen
color behind the image. A one-pixel line outside the content hides the native focus outline
and stays visible even without focus. Set the theme's `background` close to the image
color to make the line less noticeable.
Both form appearances support background images and transparent gaps. Native controls,
including the masks around their corners, remain opaque. A nonzero fade requires a plate.
Forms reject a nonzero fade because the overlay item is drawn before native fields and cannot cover them.
This version of FormPage has no footer. Use `header` for instructions and
`below(key, button)` for actions after Submit.

As of 7.15.0, module authors and connected external plugins can use experimental
`Shape` builders for layout decorations and `BuildScope.prefix` for styled text.
Use `color(rgb)` for polylines, checks and arrows, and `fill(rgb)` for areas and animated tiles.
Prefer `Node.box` for rectangles with gradients, shadows or independent corner radii.
Both rectangle APIs cap the radius at half the shorter side.
No migration is required. Provide a text alternative in the enclosing component
for clients without the panel pack.

As of 7.15.0, module authors and connected external plugin developers can opt into
`Chart.line`, `Chart.pie` and `Chart.ring` in a layout. Existing pages are unchanged.
Operators need no migration. Without the optional panel pack or with too little
width, charts list the values as text. Lines plot up to 30 points. Pies and rings
plot up to 16 entries. Longer series list every value. Non-finite values become
zero, as do negative slices. Line charts retain negative values.
Circular charts round boundaries to whole
degrees and sample hover areas in eight-unit bands. Hover over legend entries for exact values
at boundaries or for slices too small to draw.

As of 7.15.0, module authors and external plugin developers can compose a dialog page
with the experimental `Layout` and `Node` types. Earlier versions had no pixel layout API.
Use `Layout.<String>builder(title)` and immutable node factories such as `Node.<String>text(name).bold(true)`
and `Node.target(name, action, child)`. Only grids take a column count.
`Layout.contentWidth()` and `Layout.contentHeight()` return 288 and 162 pixels.
Components receive their available width and height through `BuildScope`.
The ordinary content area is 288 by 162 pixels. Form inputs can scroll beyond it. Both appearances put the left-aligned title
on the first line and reserve 14 pixels, leaving 148 for the body and optional footer.
Use `noTitle()` to reclaim those pixels. Style or replace `LayoutPart.TITLE` and
`LayoutPart.LEAVE` on the builder or theme. The plate width is fixed by the framework.
`LayoutPart.PLATE` accepts fill, border, borderWidth, radii of 0 to 7 pixels and shadow.
At GUI scales 1 through 4 with the controls pack, radii 5 to 7 keep the requested
vertical radius and use a horizontal radius of 4 pixels to cover the focus outline.
Oversized components report their path and the required and available space. Colors use 0xRRGGBB.
The default 7-pixel corners and 1-pixel border use the same tiles for a PLATE fill
as for Theme.background. Custom geometry and shadows cost more. In a blank panel
with a title, serialized body size rose from 2,000 to 106,827 bytes with shadow enabled.
Ordinary pages allow 256 KiB of component JSON. Form roots allow 512 KiB including buttons, tooltips and fields.
Drawn labels retain color and bold and show truncated lines on hover. Pages and forms
use native presentation for italic, underlined or struck-through text to preserve its meaning.
This version does not expose arbitrary opacity or replacement of the whole plate.
`Style.builder()` supports margins with `margin` or `marginTop`, `marginRight`, `marginBottom`
and `marginLeft`, size limits with `minWidth`, `maxWidth`, `minHeight` and `maxHeight`,
and two-color fills with `horizontalGradient` or `verticalGradient`.
In custom components use `Style.builder().width(scope.defaultWidth())`. An unweighted
row child gets zero for automatic sizing, even through a column or automatic box.
A grid cell, horizontal fill or fixed-width box assigns a new width. Use
`scope.width()` to check the available limit in either case.
For a 2 to 1 split use `Node.row(0, Node.fill(Node.<String>text(name)).weight(2), Node.fill(Node.<String>text(detail)))`.
Specify the page action type on a factory when chaining options, as above.
Automatic boxes expand within their size limits. Set `crossAxis(Node.Alignment.STRETCH)`
for equal heights in a row or equal widths in a column. Vertical alignment uses the tallest
cell in each row, including grid rows. Box styles pass `textAlign` and `maxLines` to nested
labels. Each line aligns separately. Excess lines become an ellipsis with a hover hint.
Keep a default branch in switches over `UiIntent`, `Node` and layout enums as future
versions may add cases. The same applies to the renderer's internal `DrawCommand`.
The framework supplies the build scope, text metrics and drawing commands.
Existing inventory interfaces and dialogs need no migration. Server owners need no
configuration change to compose layouts.

As of 7.15.0, the optional dialog pack includes the layout fonts, sprites and license
notices in the same download. Version 7.14.1 had no dialog pack. Operators who tested an
earlier preview with a mirror must serve the exact `ultitools-dialog-panel-2.zip`
from the matching build. For merged packs, replace the complete `assets/ultitools` tree,
including the notices. If a texture is missing or corrupt, the client can lose every
graphic in each font that references it. Module authors and external plugin developers
need no code changes. Other resource packs can change the widths of item textures and characters that fall back
to vanilla fonts. Only items with eligible static textures have a 16-pixel variant.
Player heads use the native 8-pixel sprite.

As of 7.15.0, module authors and external plugin developers can add experimental
`PopupMenu`, `SelectCard` and `Tooltip` components to layouts. The page supplies
the open state and handles selection and dismissal. Without the pack an open menu
lists its options inline with a close action. Existing pages and server settings
need no changes.

As of 7.15.0, module authors and external plugin developers can opt into experimental
`Table`, `ProgressBar`, `StepBar` and `BarChart` layout components. Plain dialogs retain
values, selection and row actions. Empty bar charts, step lists, tabs, radio groups,
menus and non-finite progress (including 0/0) display a dash. Customize the
`EMPTY` part for the panel and use `plain` for a text alternative. A finite
zero still shows an empty track and 0%. Blank component names use a dash.
Negative counts become zero. Progress, current steps, date cursors and numeric
controls clamp to their bounds. Reversed bounds remain invalid. An invalid tab
or radio index (including -1) leaves every choice unselected. Crowded tabs wrap,
and quantity ranges too large for a row use decrement and increment actions.
Wrap crowded `tabs` and tables with weighted columns in `Node.fill` inside a row.
The compact quantity control keeps the explicit key prefix, hint and label edits,
with `DECREASE` and `INCREASE` suffixes. It has no `CELL`, `NUMBER` or `TRACK` segments.
Narrow step lists keep `STEP` and `LABEL` edits. Customized narrow bar charts stack
`LABEL` and `VALUE` vertically. Neither text list draws tracks or bars.
Existing pages and operator settings need no changes.

As of 7.15.2, panel icons that used to appear blank now use a vanilla texture from the
item model or a related item. For example, a clock uses its first frame and a chest uses
a chest minecart. A 16 px slot without a large glyph keeps its centered 8 px icon and
the same click target. Air stays empty. Panels measure symbols such as ⚠, ✔ and ★
in titles, buttons, details and body text. A missing standalone glyph appears as □.
Dynamic text and scripts that need special shaping can still use native controls.

Operators can keep the existing packs and configuration. Each substitute item produces
one warning per server run. When a non-form layout falls back to a plain dialog or
keeps only the decorated title, the warning identifies the module or plugin and the
affected part once per owner and limit, up to 64 pairs per run. Module authors and
external plugin developers need no UI changes. The framework's `FormResponse.toString()`
lists field names only. Each form input's summary gives its type and key.
Use `get(input)` to read a typed answer and `input.initial()` on a concrete input to read its default.

As of 7.15.1, the game server offers the two built-in dialog ZIPs over HTTP on the game port by default.
This also applies when an older configuration omits `dialog-panel.self-host`. Module authors and external
plugin developers need no code changes. Author-supplied image packs keep their own hosting.
The vanilla client sends its name and UUID in cleartext HTTP headers. The expected SHA-1 checks the file
contents. It provides no privacy. Operators who require HTTPS can set both URLs to HTTPS mirrors.

The server returns the handshake host and port only to that player. Vanilla can send the resolved SRV
target and port, or a reverse lookup name. The game connection alone cannot prove HTTP reachability.
Velocity or Bungee forwarding, PROXY protocol, unusable addresses and failure to install Paper's internal
`ChannelInitializeListenerHolder` hook bypass self-hosting. In those cases, 7.15.x uses the GitHub assets
from v7.15.0 and 7.16.0 uses those from v7.16.0.
On a self-hosted `FAILED_DOWNLOAD` or `INVALID_URL`, it retries that pack once on GitHub
with the same ID and digest. Declining never triggers a retry. Snapshots can self-host but skip GitHub.
Each explicit URL overrides its own pack without automatic retries. For a game-only filter or proxy,
set `dialog-panel.self-host: false` to restore 7.15.0 delivery, or supply reachable mirrors.
The switch accepts `true`, `false`, `on` and `off` with or without quotes, ignoring case. Other values
produce one warning and default to true. A non-section such as `dialog-panel: off` disables hosting.
A client that reports `FAILED_RELOAD` after loading a pack loses that decoration just as in 7.15.0.
A failed panel reload restores plain dialogs. A failed controls reload restores dark controls.

After the client accepts, the server waits 200 ticks for a GET or a cache hit. This clock waits for
other accepted packs to finish downloading. Only a missing request counts against the join address,
either at that deadline or on an explicit failure. A local interruption such as a busy response can
leave the player unidentified. In that case overlapping attempts are excluded from both the address
count and the final GitHub failure count. Three distinct players without an intervening self-hosted success
disable that address for later connections until restart, a late success or eviction from the 256-entry table.
The username header helps match downloads but cannot authenticate them. A stalled client can keep waiting
and delay other downloads. The server cannot interrupt that wait by sending another URL.
Cold downloads use about 2.1 MB per player. The server caps payloads at 10 Mbit/s in aggregate
(about 34 seconds for 20 players), 32 active requests and four per IPv4 address or IPv6 /64.
IPv4-mapped addresses share their IPv4 limit. Up to four complete requests can wait 250 ms for a slot.
Requests still over the limit receive HTTP 503. Shared networks may hit that limit.
Only two fixed paths are available, with 4 KiB of headers, four seconds to read and 90 seconds to write.
The handler waits for `GET /<pack SHA-1>.zip ` including the space after the filename before reserving
a slot or replying. On the first mismatch it passes every byte to the next handler, including other
plugins' HTTP requests and WebSocket upgrades. An undecided prefix is passed on after four seconds.
Plugins serving files on the game port should reply with `Connection: close` and close the connection.
Otherwise the client can reuse it for a dialog pack and send the request to that plugin. If the download
fails, releases retry on GitHub once. Snapshots have no GitHub fallback.

As of 7.15.0, upgrading from 7.14.1 can add a resource pack prompt when players join
the world. When preparing a `Layout` (including a `FormPage`) or showing a non-form dialog,
the server records that use in
`dialog-used` and offers the optional pack once per subsequent eligible connection.
If offers are enabled when the marker is created, the console logs one INFO message in the
server language explaining that players already online need to reconnect for the prompt.
If Paper times out waiting for the client, the prompt can appear while the world is still loading.
Both `dialog-panel.mode` (panel) and `dialog-panel.controls` default to `auto`. In 7.15.0, empty
`url` and `controls-url` select the matching GitHub release assets, skipped on snapshots.
Both modes also accept `merged` and `"off"`. Only controls accept `"on"`. YAML accepts
`off` and `on` with or without quotes. Each unrecognized mode logs one warning on load
and disables that pack.

Upgrading does not add `dialog-panel` to an existing `config.yml`, but the defaults
still apply. To disable panels, add the following section and run `/ul reload`.

```yaml
dialog-panel:
  mode: "off"
```

As of 7.15.2, a new dialog or page waits for the first reply to the framework's panel
offer, or its controls offer in merged mode. Previously a login form could cover the prompt.
After 200 server ticks from the offer, the wait ends even without a reply. Acceptance
is enough. The framework renders the latest request on the viewer's next turn, without
waiting for downloads. The vanilla client normally remembers acceptance for subsequent
image and controls packs. Other senders' offers do not start this wait. An offer leaves
an already open dialog alone.

The dialog's answer timeout starts on display. A replacement ends the previous session
even while queued. A world change, death, respawn, inventory opening or panel configuration
reload interrupts a waiting dialog. Opening an inventory replaces the vanilla prompt and
ends the wait for subsequent dialogs. The 200-tick limit still applies on the death screen.
A new dialog requested while dead is refused immediately. Closing, disconnect and owner
unload still end the session normally. Operators, module authors and external plugin developers need no changes.

Players can decline. Until the pack loads, including after a download failure, dialogs stay
plain. Three distinct final download failures without a successful load pause offers until a restart
or a change of mode or mirror URL. Either action also lets players whose download failed
receive an offer on their next connection.

Server operators can set `dialog-panel.url` under `auto` to serve the identical ZIP from a
public HTTP(S) URL, use `merged` after copying its complete `assets/ultitools` into their pack,
or set `"off"` for plain dialogs. UltiTools skips offers when the server requires a pack.
Paper stores only the latest resource pack status for each connection. A plugin that kicks players
on refusal or failure without checking the pack ID can act on the dialog pack's result.
Use `merged` or `"off"` if such a plugin enforces downloads. With `merged`, UltiTools can draw
without downloading the panel pack. In 7.15, missing or outdated assets can hide decorations
while leaving panel spacing in place. For the text impact in 7.16, see
[Icons and resource packs](#icons-and-resource-packs-716). After `/ul reload`, colors and mode apply on the next display. A source change
waits for a new connection to offer the pack. Reloading never removes installed packs.
Quote hex colors in `dialog-panel.colors`, for example `panel: "#203040"`. Startup and each
reload name invalid entries in the log and keep the default color for each affected entry.
Three consecutive rendering errors disable panels until restart.

As of 7.15.0, module authors and plugins using `UltiToolsAPI.connect(this)` can call
`.theme(Theme.LIGHT)` or pass a custom `Theme` on a `Choice`, `Confirm`, `Notice`, `Form`,
`Layout` or `FormPage` builder. The plain view uses no panel colors. With the pack loaded,
the first applicable rule wins.

1. The theme set on this view wins. A `FormPage` starts with its form's declaration.
2. The four dialogs inherit the most recent component page's theme in the same
   `UiPage` session. A waiting notice or another dialog does not replace that source.
3. Use the server's valid `dialog-panel.colors` entries. Each standalone dialog key
   overrides its own dark default. Component pages apply the supplied colors to
   `Theme.DARK`. A reload updates implicit colors on the next display.
4. With no valid entries, standalone dialogs keep their original dark palette for
   existing colored text. Component pages use `Theme.LIGHT`.

`explicitTheme()` returns null for an unset theme. On the original layout, `theme()`
returns the declaration or `Theme.LIGHT`. In a component use `scope.theme()` for the
palette selected at display time. A color set directly on text still wins.

| Theme color | Dialog key | Additional dialog key |
|---|---|---|
| `background` | `panel` | |
| `surface` | `button` | |
| `border` | `border` | `default` |
| `text` | `text` | |
| `muted` | `secondary` | `detail` |
| `accent` | `primary` | |
| `success` | `success` | |
| `warning` | `warning` | `status` |
| `danger` | `danger` | `danger-status` |
| `info` | `info` | |

An explicit or inherited theme feeds both keys in each row. When reading configuration
for a component page, the additional key applies only if the main key is missing or
invalid. A standalone dialog keeps both keys independent. Its six tone colors control
the left stripes, while `danger-button` and `danger-status` control the destructive
button background and confirmation status. Short form panels also use `primary` for
toggles, option values and action buttons, and `danger-status` for validation errors.
A configured `danger-button` never sets
card backgrounds. An explicit or inherited theme supplies `surface` to both button
backgrounds. If component text contrast falls below 3:1, the warning identifies
the foreground and the panel or button background. The configured colors still apply.

Packed `Choice`, `Confirm` and `Notice` dialogs use the page theme's `LayoutPart.TITLE`,
`LayoutPart.PLATE`, `ButtonPart.BODY` and `ButtonPart.LABEL`. A separate exit action also
uses `LayoutPart.LEAVE`. As on a component page, returning or wrapping `ctx.content()`
preserves the styled part. A new node replaces the entire part, including its style.
The exit style overrides the shared button style. A replacement exit still has the
theme's surface and border underneath it. Wrap a new label in `Node.align` to center it.
The plate's fill and border continue down the scrolling sheet.
The title band supports the plate's corner radii, shadow and border width.
With the controls pack, rounded title bands use the same smooth edges as component
pages at GUI scales 1 through 4. The default band stays square. Packed titles,
body text, button labels and tooltips suppress the client's default text shadow.
In 7.15 the default title is centered. See [Panel appearance](#panel-appearance-716) for the
7.16 changes to confirmation and notice titles. Each native button keeps its tone stripe and right-aligned detail
unless its content is replaced. Button state carries the original name, tone and
zero-based position (−1 for the exit). Replacing the visual never changes the answer.
If a part fails, cannot be measured or exceeds the slot, the dialog falls back before
display. Without the pack the original dialog bypasses these callbacks entirely.

On a themed panel with native controls, uncolored body lines, summary, status,
text labels and toggle labels take the theme text color. Sliders and single-choice
labels retain the client's default ink on dark buttons. Automatic choice pages
for layouts that cannot be painted retain the layout's theme.

Only recognized Java 26.3 clients qualify. A translating proxy can hide an older protocol
behind 777, which can misalign the panel. Choose `"off"` on such networks. Module authors
and external plugin developers keep using the same dialog API without code changes.

As of 7.15.0, the optional panel renderer assumes the default client font. A player font pack
can shift controls or hide glyphs without notifying the server. Replacing the panel pack while
a dialog is open can leave extra spacing until it reopens. A standalone `Form` does not enable offers.

With a compatible pack, a `Form` within the height and size limits can use the same controls as a `FormPage`.
The icon, status, summary and body appear above the fields. An unthemed standalone
form keeps the dark dialog palette, including any configured status color. Field keys,
initial values, validation, cancel results and Escape behavior follow the original form.
The original native controls open if the header or fields do not fit, a title, button,
field label or option would be shortened, or text is unmeasurable, italic, underlined
or struck through. The title keeps its decoration when possible. Normal fallback logs
at `FINE`. A failing theme callback also restores native controls and logs a warning
once per owner, part and exception type. Without the pack the original dialog opens.
Server operators, module authors and external plugin developers need no code changes.

As of 7.15.0, module authors and external plugin developers can use the experimental
`UiPage.of(state).view(...).on(...).show(ui, player)` or `onAsync` to move between choices,
confirmations, forms and notices without closing the dialog between steps. Existing single dialogs
still close on an answer. Server operators need no configuration changes.
The returned `UiSession<Ack>` exposes `close()`, `closeCause()` and `result()`. Its `intent()`
is the waiting notice. The first page accepts answers immediately. For 300 ms after sending
each subsequent page, including one that follows a waiting screen, the server ignores answers
except for unchanged keyed targets after an immediate action as described above.
The page stays open and players can retry. Escape and Leave work immediately.

Each page accepts one answer and has a fresh ten-minute idle timeout. Escape exits even while
waiting. A choice keeps its cancel label. Confirmations and notices add Leave so exiting cannot
answer No or acknowledge a notice. An action that throws a `Refusal` or returns a stage that
fails with one ends the session and sends the supplied text without a page warning.
Timing starts when the action runs. A pending action shows a waiting screen after about one
second and closes with a reminder to check later after about ten seconds. Closing leaves the
operation running. Deduplicate charges by business ID across retries and reopened sessions.

Before the first page appears, world changes, respawns and inventory opens leave the queued
request intact, as for single dialogs, except during the pack wait described above. Once shown, the framework discards late results
after exit, death, world change, respawn, disconnect, inventory open,
framework replacement, timeout or owner unload. As with single dialogs, the framework does not track another
plugin calling `Player.showDialog` directly. A late result may cover that dialog and a timeout
may dismiss it.

As of 7.15.0, module authors and external plugin developers can opt into experimental
`FormPage` for one column of text, toggles, sliders and single choices. The scrolling canvas allows
540 pixels through the last field. The title, header, introduction and validation message
share the first 162 pixels. Without introductory content or rules, twelve single-line fields
or seventeen toggles fit. Six tall text boxes with a one-line status, summary and validation rules
use 519 pixels. Submit and additional buttons follow the fields and do not count toward height.
With both packs active, the visible part of a field or slider keeps its background color
when scrolling clips the top or bottom.

As of 7.15.0, panel forms with rules or a multiline field whose `maxLength` is at least
`maxLines` reserve at least two eight-pixel lines
for feedback, or more if the status wraps further. An error replaces the status above
the summary, custom header and body without moving the fields, Submit or extra buttons.
Longer errors end with an ellipsis. Count this space even without a status.
Allow two pixels between text entries. Round the heading up to a multiple of nine
(minimum 18) without adding a separate error row. With a title and this space alone,
the heading takes 36 pixels. Eleven single-line fields or sixteen toggles fit under the
540-pixel limit. Without either source of errors the heading needs no feedback space.
Module authors and external plugin developers can use the same builders. Server operators
need no configuration changes.

Both standalone `Form` and `FormPage` roots have a separate 512 KiB component JSON limit.
It includes the drawing, buttons, tooltips, options and field values. With only the panel pack, the default plate
and short labels, twelve single-line fields with four `below` buttons use about 251 KiB.
Ten choices with ten options each use about 288 KiB, seventeen with five each about 277 KiB
and seventeen with ten each about 455 KiB.
Seventeen choices with twelve short options each can exceed the limit even at 528 pixels.
With both packs, the same standalone form can fit because the smooth plate uses fewer bytes.
A standalone form tries the bitmap panel once if smooth drawing exceeds the size limit
or fails to encode a curve. Keep theme callbacks free of side effects as they can run again.
Custom styles or longer values on redraw can also push a form over the limit.
Size fallback logs the measured bytes and limit once per owner at the same level as height overflow.

Both appearances accept multiline text at widths 106, 194 and 282. A limit of 2–3 lines
uses a 38-pixel box and a higher limit uses 56 pixels. Existing text gets extra wrapping space and
excess explicit line breaks prompt correction. Scroll manually if the fourth or sixth
visual line is partly clipped. Without the controls pack, the panel keeps light text on a dark field.
The framework presets the panel width, the 108-pixel Submit and Leave widths and
three widths each for text fields and sliders. Widened sliders still use white value text
even with the controls pack. This version does not recolor it.
At GUI scale 1, a single arrow key press on a native slider with a step of 0.5 can skip a value, as in 7.14.1.
In long runs of sliders, some captions also carry the preceding controls' borders.
When a border would be out of reach, the packed caption repeats its value outside the
visible scrolling area to keep the border stationary. The narrator may read this value
twice. On 110-pixel tracks these rows use a 92-pixel value box instead of 56 to fit
right-aligned numbers, including scientific notation. Their captions stay fixed while
neighboring captions shift with the width of the value. The client still sends one number per slider. The native fallback uses ordinary labels.
On canvas overflow the framework logs all exceeded height limits and measured heights once per owner
(a warning for `FormPage`, `FINE` for `Form`). Without a
compatible pack or when rendering exceeds the layout limits, the original form opens
unless a fallback was supplied for first display or a button redraw. If a retry cannot be drawn, the original
form retains the submitted values and validation error. Hover Leave for shortened labels.
Only Submit validates the form. Each single-action panel button added with `below(key, node)`
retains edits for redraw. Use `below(key, node, response -> action)` to read them directly
in either presentation. The response and its values are non-null, including potentially empty text.
The mapper must return a non-null action. Missing or malformed fields do not invoke it.
Reuse the same `Form` instance across redraws and keep button keys and positions stable. Build a new form for each record, even with shared fields. Click the field
again to type. Long text scrolls to the end and edits made after the click may be lost. Header navigation
requires `allowDiscardOnNavigation()` because it loses unsaved edits. Without consent, the native
fallback shows header actions and their hints as text and logs a warning once per owner. Both presentations include
header text, status, summary and body. A `below` button with a null action keeps its disabled row
on the panel and appears as text without the pack. Java 26.3 gives each disabled panel
button one invisible Tab stop. The dialog protocol has no switch to skip it. Re-enabling it starts a fresh click sequence.
Existing forms and server settings need no changes.

Submit sits inside the plate below the fields. Leave stays in the footer and
Escape leaves without submitting. Without a
header or introductory text, allow 56 pixels (74 with feedback) plus 43 per single-line field, 61 per two- or
three-line field, 79 per taller field and 30 per slider, choice or toggle.
Three text fields (185 pixels) or four toggles (176 pixels) scroll in a 174-pixel viewport.
A single-line text field, slider, toggle and choice need 189 pixels. Scroll 15 pixels to see
the whole Submit button at a logical screen height of 240. Validation reopens the dialog
at the top. The vanilla protocol carries no scroll position.
Each extra button below Submit adds 22 pixels including the two-pixel gap.
The plate ends after the last button. Each button has a 278 by 15 visible slot
and a 278 by 20 native click area. These buttons also return edits in native forms.
With the panel pack, hovering or moving keyboard focus to Submit changes only the top
and parts of the sides on a default form. Adding `below` buttons, changing the border width,
corner radii or shadow of `LayoutPart.PLATE`, or customizing the `FormPart.SUBMIT` face hides
that feedback entirely on Submit and any `below` buttons, though enabled buttons still work.
Submit, Leave and additional buttons inherit `ButtonPart` before slot sizing.
Switches inherit `TogglePart`. More specific page and field overrides take precedence.

Use `style(part, callback)` and `render(part, callback)` on the form builder or theme.
Pass the field as the first argument on the builder to override a single field.
INPUT and TRACK renderers decorate the caption while native editing and dragging remain active.
TRACK accepts fill and width (110, 178 or 266). Only the 110-pixel track has a separate value
box. Its background uses the theme text color if it provides at least 4.5:1 contrast
against the white digits. Otherwise it uses dark blue (`#243651`).
Style TOGGLE and CHOICE to keep their switch and arrows. Replace their content to draw a custom face.
Use page-wide INPUT textColor and THUMB fill for shader colors.
The visible `FormPart.SUBMIT` slot is 108 by 15
pixels. A taller face fails layout. The `LayoutPart.LEAVE` slot is 108 by 20 pixels with
square corners. Use `render` for 278 by 20 choice and toggle faces. Keep nested
actions out of these slots. Panel captions support color and bold. Choose text widths of 106, 194 (default) or 282 pixels and slider widths of
110 (default), 178 or 266. The two wider tracks show the label and value inside the slider.
Fine steps can exceed the number of mouse positions available.

The optional Java Edition 26.3 controls pack selects one of eight text colors and four
slider handle colors per panel. It also smooths rounded boxes, shapes, toggles and charts at GUI
scales 1 through 4. Default form switches keep the 33 by 15 track, 11 by 11 thumb
and native hit area. The hover highlight follows the straight edges of switch and choice
rows and fades before their rounded corners. The rim stays visible against a white row.
On the dark theme, the hover outline on native toggle and choice rows is faint.
Text fields mask the native square corners.
Panel corners extend at most four pixels horizontally to cover the Java 26.3 focus
outline, including on custom plates. The default full-page cover remains square.
At GUI scale 5 or higher, curves fall back to bitmaps. With the controls pack
active, individual rows of a rounded corner on a custom plate or a form's
button area can shift sideways by one screen pixel. The switch and its hit area stay in place.
Both plugin types can use `Shape.spinner().size(24)` (8 to 162) and
`Shape.shimmer().width(101).height(17)` (8 to 288 wide and 8 to 162 high).
Without it, native fields retain their dark base, curves keep their original sprites or
pixel outlines, and custom loading indicators reserve the requested space but use centered
8 px tiles. If a later pack replaces both text shader stages, already encoded curves
show pixel outlines. Replacing just one stage can break linking.
`dialog-panel.controls` defaults to `auto`, which avoids offering the pack when another
server pack is known. The server logs the first unknown pack once per process,
including across configuration reloads. Check that pack and its overlays for text, position_tex_color and gui
shaders in `assets/minecraft/shaders/core/` before using `"on"`. Local or unreported packs
are invisible to the server. A later pack that replaces only `position_tex_color.vsh` may break
shader linking because the fragment stage needs matching geometry and palette outputs.
Snapshots skip the default release URL. After three distinct player download failures,
offers pause until restart or a URL change. Use `controls-url` for an identical mirror
of `ultitools-dialog-controls-1.zip`.
To disable controls, set `controls: "off"`. For `controls: merged`, copy the entire `controls/`
directory and its overlay entry from `pack.mcmeta` into your pack. This enables the controls
on panels immediately without a separate controls offer. A temporary viewer-specific
game-time offset may cause short animations to jump. Extreme network delay can change the selected colors.

As of 7.15.0, module authors and external plugin developers can opt into server-side
validation with `Form.Builder.required`, `range` and `check` (one field or the whole response).
Previously authors had to validate and reopen the form themselves. A standalone form without
rules still closes on a valid submission. Even with prefilled multiline fields, Escape keeps
the standalone form open and preserves edits. Submit and Cancel remain available with
or without the pack, including after a line-limit error. With rules, both `ui.show` and
`UiPage` keep the dialog open and offer Cancel and Escape. The first failed rule replaces the status above the summary and
body. All submitted fields stay filled in. Only a valid answer reaches the result or page action.
Each retry restarts the idle timeout (ten minutes by default). As on a page change, the
server ignores submissions for 300 ms after redisplay. Submit works again after that interval.
Keep predicates fast and free of side effects. If a predicate throws, the framework closes the
dialog, notifies the player and logs the owner. A standalone form ends with `UNSUPPORTED` and
no close cause, just as when it cannot be displayed. An asking grid can resume. A form inside
a `UiPage` ends the page session with `INTERRUPTED`.
Server operators need no configuration changes.

As of 7.15.0, module authors and external plugin developers can override any of eight
texts starting from `UiPage.Labels.DEFAULT.withNext(text)`. Other labels retain their translations. A choice's own cancel label still wins.
Without the pack or when layout, drawing or compilation fails before display, a session tries
the explicit fallback first. A row that no longer fits can still be selected in the plain view.
If that view also fails, the session closes. Direct drawing and test-kit measurements still
report the error to the caller. For automatic conversion, components supply
`buildPlain` (by default `build`). Text and named actions are grouped into pages of eight
entries, excluding graphics and navigation. Turning a page keeps the original idle deadline.
The test kit exposes drawn lines and targets through `TestDialogs.layout`.
`Shown.body()` omits the drawn heading. Use `dialogs.layout(player).orElseThrow().lines()`
to include it. `TestLayout.record` also checks native form fields and buttons and propagates
rendering errors that would trigger a plain form in a session. Use
`clickName` or `clickKey` on a unique visible target in either mode. Plain navigation uses its displayed name. Inspect `TestLayout.plainPages`
separately. Server owners need no configuration change.

As of 7.15.0, both kinds of developers can inject `TestDialogs` into an `@UltiToolsTest`
method to inspect a player's dialog with `current`, select a value with `click`, `submit` a map
by field key or `close` the dialog. After a page change or retry, simulate time to read it
with `time.advance(Duration.ofSeconds(1))` before answering. Use `TestTime.advanceTicks` for
timeouts and `PlayerMock.setHealth(0)` for death. Read the session's `result()` and `closeCause()`.
This in-process helper observes server-side content only. Client rendering requires a real client.

As of 7.15.0, module authors and external plugin developers can add an icon, summary and status
to any dialog, set the confirmation button's tone, and choose one to three columns and a cancel
label for a `Choice`. Plain dialogs show status, summary and body in that order and append
option details with ` · `. They omit icons and tone colors. Keep essential information in text.
Existing dialogs keep their defaults. Server operators need no configuration changes.

As of 7.15.0, `ChoiceOption` has six record components instead of three. The original constructor,
`of`, and accessors remain binary compatible. When recompiling, both kinds of developer must
replace three-component record patterns with accessors or include `tone`, `icon` and `detail`
after `tooltip`. These fields also participate in equality, hashing and string representation.

As of 7.15.0, module authors and external plugin developers can add an experimental
`DatePicker` to a layout. Supply today explicitly and keep the full browse date in page
state, separate from the selected date. The plain view shows one week at a time, split
at month boundaries. Players can jump by month and, for ranges longer than a year,
by year. Jumps stop at the configured bounds. Calendar headings use the viewer locale
and fall back to two-letter English weekdays when localized labels cannot fit distinctly.

Only server operators can override date picker messages in
`plugins/UltiTools/messages/<locale>.yml`. Under `ui.date_picker`, the keys are
`today`, `selected`, `unavailable`, `previous_month`, `next_month`, `previous_year` and
`next_year`. The builder has no per-picker message overrides. Existing dialogs are
unchanged and no configuration is required.

### Module loading and components (7.15)

- As of 7.15.0, the shared `GameMailService` injected into modules and connected external plugins
  checks Bukkit's `ServicesManager` on each call. It used to report mail unavailable even with a
  registered provider. Providers must register their implementation under `GameMailService.class`
  and unregister it on unload. Consumers and server operators need no changes.
- As of 7.15.0, crafters that remember a recipe removed through `RecipeService` check the grid again.
  They used to produce the old item. Now they produce the current result or stop if nothing matches.
  If the new match has no fixed output, as with book copying, crafting stops to protect the original
  items until the cached match expires. Operators can clear it with `/minecraft:reload`.
  Module authors and connected external plugin developers need no changes. If a crafter tried an
  input before its recipe was added, operators should run `/minecraft:reload` to clear the cached miss.
  Players with a crafting table already open should rearrange the ingredients.
- As of 7.15.0, UltiTools treats a missing path as an empty directory when the entity and
  `@ConfigEntity` name the same path, the last component has no dot and neither disk nor staged
  resources contain it at startup. Previously UltiTools created a single
  file and registered one entry. An INFO line identifies the owner and path. Existing files still load.
  - **Operators** can restore the directory and its `.yml` files and run `/ul reload`. Keep directories
    with a dot in their name in place. If removed entirely, they can still become files on restart.
  - **Module authors and external plugin developers** who rely on generating a single extensionless file
    must use a name such as `settings.yml` or put the file in place before registration. Module resource
    extraction rules are unchanged.
- As of 7.15.0, both test kit `RealServer.assertNoErrors` overloads ignore Paper's off-thread POI
  chunk check and associated task failure during shutdown if every frame belongs to a recognized
  server or JDK class. A plugin frame or an unknown frame keeps the error reportable.

## 7.14

If your module depends on 7.14.0 behavior, declare at least `api-version: 71400`
(see [how levels are numbered](#module-loading-79)).
External plugin developers using `UltiToolsAPI.connect(this)` should document the minimum
UltiTools release separately. Paper's `api-version` does not enforce this floor.

### Additional changes in 7.14.1

This patch only fixes defects and adds no API for modules or plugins to call.
If your module depends on 7.14.1 behavior, declare at least `api-version: 71401`.

#### Players (7.14.1)

- As of 7.14.1, what a player chose for the toggles of `PlayerToggles` is read while the player logs in. A listener for
  `PlayerJoinEvent` in a module or in an external plugin connected with `UltiToolsAPI.connect(this)` therefore already
  gets the player's own answer. 7.14.0 starts reading only when the player joins, so there such a listener usually gets
  the answer for an unknown choice.
  - **Operators:** if the database is slow or cannot be reached, a login takes at most 2 seconds longer, and players can
    still join. Without a registered toggle nothing is read. There is no setting for this, and stored data do not change.
  - **Module authors and external plugin developers:** existing code needs no change. Keep `whenUnavailable` where a wrong
    answer could cost the player something, because a choice can still be unknown when the player joins: if the database
    cannot be read or takes longer than 2 seconds, if very many players log in at once, if more than 10 minutes pass
    between login and join, and for players who were online before the first toggle was registered. In all of these cases
    the choice is read after the join, as in 7.14.0.
- As of 7.14.1, `TeleportService.getLastTeleportLocation` returns a copy. Changing it used to change the stored
  location. Module authors and external plugin developers should keep their own adjusted destinations. Operators need
  no changes.

#### Storage (7.14.1)

- As of 7.14.1, SQLite and MySQL read the stored value of a `@Column` field renamed with Gson's
  `@SerializedName` (#2230). Previously, unless the Java field name was an `alternate`, a read could
  return the field's default or another field's value. Saving the row could then overwrite the original.
  As with unrenamed fields, SQL `NULL` now sets a reference field to `null`. If a stored value cannot
  be converted to the field's type, the entire read (including `getAll`) fails with `DataAccessException`.
  Single-column updates now also check that the renamed field can read the value where this check applies.
  JSON storage and the Java field names passed to entity-level `@JsonAdapter` implementations are unchanged.
  If an entity adapter delegates to Gson's default adapter, this fix does not apply. Include the Java
  field name in `alternate` for each renamed field so the delegate can read it.
  - **Operators:** no migration is needed. The update cannot recover values already overwritten.
  - **Module authors and external plugin developers:** keep existing `alternate` names. Check any code
    that relied on the default, as it now receives the stored value. SQL column names stay the same.
- As of 7.14.1, opening a table warns about three previously silent problems. These checks change neither the
  schema nor the stored data.
  - SQLite, MySQL and JSON warn once per entity class about fields without `@Column` (#2111)
    and once about `java.util.Date` fields, including subtypes such as `java.sql.Timestamp` (#2098). Both checks
    include fields inherited from module or plugin classes and name the declaring class. They skip framework
    base classes and static, transient, synthetic and Kotlin delegate fields.
  - SQLite and MySQL also warn once per table about unmapped `NOT NULL` columns without defaults that can
    prevent inserts (#2096). This check needs column metadata and skips generated and auto-increment columns.
    SQLite treats `DEFAULT NULL` as no usable default. JSON has no SQL schema to inspect.
  - **Operators:** send warnings to the module author or external plugin developer. Stop the server and back
    up the database before any manual change. Dropping an old column deletes its values.
  - **Module authors and external plugin developers:** JSON can persist unannotated fields that SQL ignores.
    Add `@Column` for persistence or mark temporary fields `transient`. Default date text can lose milliseconds
    and omit the time zone. Text order can differ from time order. Prefer `long` epoch milliseconds for new
    timestamps. Plan a migration for existing data. After a rename, copy old values before removing the old
    column. Only change or drop a column after checking that no other entity class uses it.
- As of 7.14.1, saving a row keeps an enum name that the running version does not know (#2095). This can happen after
  a downgrade or when a module or plugin removes or renames a constant.
  - The field still reads as `null`. Before, the next save of the whole row replaced the name with `null` without a message.
    On JSON, `update(column, value, id)` of another column did too. Now `update`, `updateCounted`, `updateIf`, `updateAll`
    and `modify` write the stored text back while the field is `null`. So does an `insert` of an entity that was read and
    deleted before. A warning names the table, the row, the field and the text, once per field and text, up to 20 times
    per table until the store closes. If the field has a name like that of a secret, the warning does not contain the text.
  - On SQLite and MySQL this holds for the instance that was read, in the database it was read from. A new instance with
    the same id, including a copy, writes `null` as before.
  - The stores do not keep names inside a list, map or nested object, or when the field, enum or entity uses `@JsonAdapter`.
  - On JSON, a `@Unique` that contains such a field does not check the row, as for any `null`. If the older version stores a
    row that repeats the value, the newer version refuses to open the table until one of the rows is changed.
  - **Operators:** nothing to do. The names are there again when you return to a version that knows them.
  - **Module authors and external plugin developers:** saving a row no longer clears such a field. Call
    `update(column, null, id)` and read the entity again. Also read it again before saving if a write did not take effect
    (including a rollback or a failed condition), or before deleting and reinserting a cleared JSON row. Reusing the old
    instance can lose the original name on SQL or restore it on JSON. After renaming a constant, keep the old name with
    `@SerializedName(value = "NEW_NAME", alternate = "OLD_NAME")`.
- As of 7.14.1, on `datasource.type: json`, a row with a whole number outside the range of its `byte`, `short`, `int` or `long`
  field counts as unreadable (#2218). Before, the number could change silently. An `int` field read 2147483653 as
  -2147483643, and the next save stored that. Now the log names the file and the field, `getById` returns `null`, lists skip
  the row, `unreadableIds()` has its id, an `insert` with that id throws `DataAccessException`, an update writes nothing, and
  the file stays as it is. This includes numbers inside lists, maps and objects. Fractions are truncated toward zero
  before the range check.
  - **Operators:** if the log names such a file, do not delete it. Stop the server and correct the number, or go back to the
    version of the module or plugin that stored it. A number that an earlier version already changed cannot be recovered.
  - **Module authors and external plugin developers:** do not narrow a field, for example from `long` to `int`, while stored
    rows can hold larger numbers. Check `unreadableIds()` before you create a missing row.
- As of 7.14.1, a SQLite or MySQL row whose value does not fit its field throws `DataAccessException` (`ULTI-3007`) that names
  the table, the row and, when identifiable, the field (#2097). The original conversion exception, such as
  `JsonSyntaxException`, is now the cause. Previously it escaped directly. A read that includes the row fails as a whole.
  This also covers mapped `byte` and `short` fields that previously wrapped positive numbers such as 200 and 40000
  to negative values.
  - **Operators:** correct the value in the database.
  - **Module authors and external plugin developers:** catch `DataAccessException` instead of Gson's exceptions.
    `update(column, value, id)` can repair the value, and `del` with a condition on `id` can delete the row, because neither
    reads it. `deleteById` reads the row and fails.
- As of 7.14.1, `update(column, value, id)` and its counted form refuse a value that could not be read back into the field, with
  `DataAccessException` (`ULTI-3007`) and nothing written. Examples are 2147483648 for an `int` field, a name that the enum does
  not have, or a JSON object for a list. Before, SQLite and MySQL stored it, and later reads of the row failed or,
  for an enum name, gave `null`. JSON stored another number or `null`, or threw Gson's exception. The message gives the
  type of the supplied value and omits its contents. On JSON, updating a field renamed by `@SerializedName` now changes
  the field. Before, the counted form returned 1 and changed nothing unless the Java name was one of the alternates.
  - **Operators:** nothing to do.
  - **Module authors and external plugin developers:** pass a value of the field's type. The SQL check skips conversions made
    by the driver or database. For example, on MySQL it checks strings and numbers for variable-length text and JSON
    columns. For other columns it checks only whole numbers passed to numeric fields.

#### Configuration (7.14.1)

- As of 7.14.1, the framework warns when YAML changes unquoted text in a `String` or `ConfigText` setting,
  including list and array items, map values and record components. For example, YAML reads `12:00` as `720`,
  `0123` as `83`, `1.10` as `1.1`, `yes` as `true` and `&aWelcome everyone` as `everyone`. Previously this
  happened silently. The values stay the same. The notice alone never makes a reload partial. At startup the log
  names up to ten affected keys per file and counts the rest. Reloads report only new or changed readings since
  the last successful load. Custom converters are excluded. Operators, module authors and external plugin
  developers should quote these texts in the files they edit or ship.
- As of 7.14.1, UUID settings require the full 36-character form, in either letter case. Previously `1-2-3-4-5`
  became `00000001-0002-0003-0004-000000000005`. Operators should supply the full UUID. Until then the usual
  conversion warning applies and the setting uses its default or skips the affected list item or map entry.
  Module authors and external plugin developers can keep using framework-written UUIDs, which already use the full form.
- As of 7.14.1, configuration warnings identify the module or plugin before a relative file path. Validation refusals
  that named only a Java field also give its file key when different, as in `field 'maxHomes' (key 'home.limit')`.
  Non-numeric text now gets `Expected a number` instead of a precision error. Configuration warnings hide values for names
  containing `passwd` or `pwd` and exact names `pass` or `pin`, ignoring case. Operators should update log filters.
  Module authors and external plugin developers should update tests that compare these messages.
- As of 7.14.1, a value left where a section is now declared gets the startup notice for its `@RemovedKey`.
  Previously this case missed the notice and blocked insertion of unrelated settings. Startup now lists the
  blocked defaults separately and inserts other settings when safe. Operators can remove the old key and restart.
  Module authors and external plugin developers can use `@RemovedKey` to name the replacement.
- As of 7.14.1, `/ul reload` checks registered configuration directories such as `@ConfigEntity("kits")` for added
  and removed files. Previously, a deleted file stayed in the list with its declared defaults and new files went
  unnoticed until a restart or another registration. Single-file configurations work as before.
  - **Operators** can add, rename or remove `.yml` files and run `/ul reload`. The partial reload report names
    removed files and new files that could not be loaded. The console lists successful additions. Each list shows
    up to ten paths and a count of any others. A new file that fails to load stays out of use until you fix it
    and reload. Missing settings are added as at startup. If you remove the directory, reload drops its entries
    without recreating it. Files bundled with a module can return at the next start.
  - **Module authors and external plugin developers** can use `@OnConfigChange` even when a reload only adds or
    removes files. A removed object keeps its last values and stops receiving reloads and change notifications.
    Restoring the file creates a new object. Injected references and bindings such as `@Scheduled` and `@CmdCD`
    still use the old object until restart. Saving the old object can recreate the file.
  - **Module authors** can still register the directory again in `onReload`. Registering the same class again now
    skips new files that fail to load and logs a warning. Refresh lists from `getConfigs` in `onReload` or
    `@OnConfigChange`. To detect additions, compare with a copy from before the reload. For a removed path,
    `getConfig(path, type)` returns `null` and `saveConfig(path, type)` throws `IllegalStateException`.
  - **External plugin developers** see removed and refused paths in the reload report and successful additions
    in the console. The public API does not let a connected plugin list directory entries or retrieve newly
    loaded objects by path.
  - **Known limitation** — A file that cannot be read at startup still produces an entry with the declared defaults.
    Its settings return `false` from `isPresentInFile`.
- As of 7.14.1, a missing class or incompatible library in a configuration change listener logs a warning
  and the remaining listeners run. Previously the reload could stop there. If the module's reload itself
  fails to link after a panel edit, the panel now reports the saved file and the failed reload.
  Operators can check the named dependency. Module authors and connected external plugin developers
  need no code changes. Panel edits apply to modules only.

#### Events and listeners (7.14.1)

- As of 7.14.1, the framework skips repeat requests for a listener it has already registered and that is still active. Previously,
  calling `register(...)` twice for the same instance or registering a scanned `@EventListener` in `registerSelf()`
  without `manualRegister = true` made each event run twice. Calling `getListenerManager().registerAll(this)` there
  affected every scanned listener. Previously silent, duplicate requests now log one warning per object naming
  the owner and listener class. Two hosts sharing one instance still receive no warning for sharing it.
  - **Operators:** rewards, charges and counters that such a module doubled return to the single amount. If you see the
    warning, tell the module author. The listener stays active.
  - **Module authors:** if you see the warning, remove your own call, or set `@EventListener(manualRegister = true)` and
    register the listener once. If you halved an amount to make up for the second call, restore it. To turn a listener
    off and on again, call `getListenerManager().unregister(listener)` before `register`. This releases the object
    for all hosts. If you remove only some handlers of a managed listener through Bukkit, a repeat request
    skips the whole object while any of its handlers under UltiTools remain.
    Direct Bukkit calls still work as in 7.14.0. Even under the UltiTools plugin, calling `registerEvent` for
    one event before scanning leaves the annotated methods to the scanner. Calling `registerEvents` as well
    as scanning the same object still runs those methods twice, in either order, without a duplicate warning.
  - **External plugin developers:** `UltiToolsAPI.connect(this)` registers scanned `@EventListener` classes under the
    UltiTools plugin. The framework does not see a registration under your own plugin. If you also call
    `registerEvents(listener, this)`, each event is still handled twice. Remove that call or set
    `manualRegister = true` and register the listener yourself.
- As of 7.14.1, the entry of a `@PlayerCache` field is removed at priority `MONITOR` of `PlayerQuitEvent`. Before, it was
  removed at `NORMAL`, ahead of every module's and external plugin's listener of that priority, so listeners at `NORMAL`
  or later found nothing. `PlayerCacheSaver#savePlayerData` still runs at `NORMAL`, before those listeners. Values in
  `Cooldowns` and `TeleportService#getLastTeleportLocation` can now be read until `MONITOR` too, and a cooldown that a
  listener at `NORMAL` through `HIGHEST` starts during the quit now ends with it.
  - **Operators:** no action is needed. Stored data does not change.
  - **Module authors and external plugin developers:** a quit listener that needs the entry can use any priority below
    `MONITOR`. Check your quit listeners at `NORMAL`, `HIGH` and `HIGHEST`:
    - Code that was skipped because the entry was missing now runs. If it stores or pays out what `savePlayerData`
      already handles, remove one of the two.
    - A collection still contains the player who is leaving. Skip `event.getPlayer()` when you count who is left.
    - What such a listener adds or changes is not saved, and is removed with the entry. Before, an added entry stayed in
      memory after the quit. Make changes that must be saved at `LOW` or `LOWEST`, and keep what must outlive the quit
      in a field without `@PlayerCache`.
    - If a quit listener unloads the host before eviction, a shutdown saver such as `@PreDestroy` can still see
      and save the same entry again. Avoid unloading during quit or make the shutdown save idempotent.
    - An entry that your `AsyncPlayerPreLoginEvent` listener adds is removed if it arrives before the previous
      connection reaches cache eviction at `MONITOR`. The risk now extends through `HIGHEST`. Load the entry in
      `PlayerJoinEvent` or check there that it exists.
  - `savePlayerData` of a bean with one `saveBeforeRemove = true` field now also finds the player's entries in other
    `@PlayerCache` fields. Before, some of them were already removed. Check that it does not store them a second time.
  - A bean with two or more `saveBeforeRemove = true` fields is still cleaned at `NORMAL`, field by field, so its later
    callbacks find the earlier fields removed, as before. Mark only one field if a quit listener needs the entries. The final
    cleanup at `MONITOR` also removes entries added after these saves. A removal that fails both times logs twice.
- As of 7.14.1, an error in a subscriber registered with `EventBus.subscribe` is logged and later
  subscribers still run. Previously the error could reach the publisher or silently end async delivery.
  This includes `AssertionError`. In tests, capture the result in the subscriber and assert it after dispatch.
  Shutdown now warns once per event class name for rejected deliveries or discarded backlog.
  Publications without subscribers remain silent.
  Module authors and connected external plugin developers should use synchronous `publish` for teardown
  while recipients are registered.
- As of 7.14.1, both kinds of developer get warnings for previously silent mistakes. Make
  `@ModuleEventHandler` methods public, implement Bukkit's `Listener` for Bukkit event handlers and use
  `com.ultikits.ultitools.events.Cancellable` for `ignoreCancelled`. Registration and cancellation rules
  are unchanged. Operators need no configuration changes for either event fix.

#### Commands and economy (7.14.1)

- As of 7.14.1, case-insensitive completion uses `Locale.ROOT`. For example, a Turkish JVM previously omitted
  `IRON_INGOT` for `iron_ing`. The same locale-independent conversion applies to log level names,
  `@ExceptionCatch` default value keywords, the `.jar` suffix check and pre-release labels. Results change only
  where the JVM's default locale maps letters differently, as Turkish does for the `I` in `INFO`.
  Operators, module authors and external plugin developers need no changes.
- As of 7.14.1, when only a VaultUnlocked economy is registered, startup and first-use logs name the registering
  plugin instead of reporting a missing provider. The first-use warning begins `[UltiTools-API] Module '<name>'
  requested the unavailable economy service.` A request before registration still reports the state at that time and
  counts as the caller's one warning for the session. Operators should enable legacy Vault support in that plugin if
  available. Economy access still requires the legacy service. Module authors and external plugin developers need no
  changes.
- As of 7.14.1, the Vault adapter returns `coins` for null singular or plural currency names instead of passing null
  through. Empty names remain empty. Module authors and external plugin developers should use `EconomyUtils.format`
  for amounts and no longer rely on a null name. Operators need no changes.

#### Messages (7.14.1)

As of 7.14.1, a language file with an unknown hover item, entity or
component name, an air item, a count outside 1–99, an invalid web URL,
a `<click:open_file:...>` tag or a control character in a command
shows the affected tag literally instead of losing the message. Other
formatting and arguments still render. Operators and both kinds of
developer get one template warning per key and language.
Item component values are not validated and malformed values can still
prevent delivery.

#### Module loading and components (7.14.1)

- As of 7.14.1, when Paper loads the framework from an external plugin JAR
  with plugin.yml, startup names that plugin. If Paper keeps the standalone
  framework instead, only Paper's `Ambiguous plugin name 'UltiTools'` line
  lists both paths without identifying the winner. An external plugin calling
  `connect` against its own unloaded copy gets a packaging diagnostic.
  Rebuild with provided or compileOnly, replace the plugin JAR and restart.
  Module authors need no packaging change.
- As of 7.14.1, a module declaring a higher `api-version` still runs its early hook and keeps successful
  contributions. When the main class resolves, the loader reports `ULTI-6020` before construction.
  A missing class in the hook also yields `ULTI-6020` at enable. Previously operators could see a
  construction or bootstrap failure instead. Upgrade the framework or install a compatible module build.
  Module authors should declare the oldest API they require. External plugins keep Paper's version rules.

#### Error reports and utilities (7.14.1)

As of 7.14.1, module authors and external plugin developers can rely on
`FileUtils.deleteDirectory` returning false after a failed deletion or traversal
instead of reporting success or throwing an unchecked I/O exception. Check the
result before reusing a directory. Version comparisons, including module
updates, now order large numeric segments such as timestamps numerically
instead of treating them as pre-release text. Neither change requires server
operators to migrate data.

As of 7.14.1, listener error reports now identify the Paper event
when available instead of reporting an unknown uncaught error. No action is required from operators or either kind of developer.

#### Test kit (7.14.1)

As of 7.14.1, new startup warnings about entity mappings, configuration values or duplicate listener
registration can make `log.assertNoWarnings()` fail when testing modules and external plugins in process.
Fix the reported problem first. If the test covers only a later action, check any expected startup warnings,
call `log.clear()` just before that action and then call `log.assertNoWarnings()` after it.

As of 7.14.1, a test player disconnect waits for packets already sent before
closing the connection, avoiding a spurious delivery warning after death.
A stalled network loop can now time out during disconnect. Neither kind of
developer needs a warning exception for this case. Live servers are unaffected.

### Placeholders (7.14)

As of 7.14.0, a bean method annotated with `@Placeholder` provides a PlaceholderAPI placeholder, such as `%shop_coins%`
for `@Placeholder("coins")` in a module named `Shop`. Module authors and developers of external plugins connected with
`UltiToolsAPI.connect(this)` can use it alike, without a dependency on PlaceholderAPI. Nothing changes for code that does
not use the annotation, and an expansion of your own can stay. Releases before 7.14.0 ignore the annotation.

Operators write these names into the settings of other plugins, so the following rules are part of the contract:

- **Prefix.** The default is the module or plugin name in lower case, reduced to `a-z` and `0-9`. If nothing is left, a
  placeholder without a `prefix` of its own is refused at startup. A declared `prefix` consists of ASCII letters, digits,
  `-` and `.`, and its case is ignored. It cannot contain `_`, where PlaceholderAPI ends the prefix. `player`, `server`,
  `math`, `vault`, `localtime`, `rel` and `ultitools` are refused, whether declared or taken from the name.
- **Name.** Fixed text consists of ASCII letters, digits, `_`, `-`, `.` and `:`, and its case is ignored. The word in
  `{parameter}` consists of ASCII letters, digits and `_`. Two parameters need fixed text between them.
- **Values of parameters.** An earlier parameter takes the shortest text that lets the rest of the name match:
  `between_{a}:{b}` takes `x` and `y:z` from `between_x:y:z`, and `{name}_{page}` with an `int` page takes `a_b` and `3`
  from `a_b_3`. An `int` or `long` accepts digits with an optional `-`, but no `+`. Any other text, or a number out of
  range, is not this placeholder and stays as written.
- **Several names match.** One without parameters answers first, then the one with more fixed text, then alphabetical
  order. Two names of one prefix that differ only in the words or types of their parameters are refused at startup.
- **Text.** `null`, NaN, infinity, a missing player and a method that throws give empty text. A `double` is rounded half
  up to at most two decimals, with `.` and without grouping or trailing zeros. A `boolean` becomes the word set in
  PlaceholderAPI.
- **Refused declarations.** A declaration that the framework cannot serve refuses the whole module or connection at
  startup, with or without PlaceholderAPI. The message names the class, the method and the problem.
- **Taken prefix.** The expansion that has the prefix keeps working, and a warning says that the placeholders were not
  registered. PlaceholderAPI refuses a file in its own `expansions` folder that has the prefix of a registered
  placeholder, so remove an old expansion file that the annotation replaces.
- **Lifetime.** The placeholders stay registered after `/papi reload` and are withdrawn when the module or plugin is
  unloaded, disconnected or disabled.
- **Threads.** A method runs on the server thread unless it sets `anyThread = true`. Another thread that asks, which chat,
  scoreboard and tab-list plugins often do, never waits. It gets the text computed when the same placeholder was last
  asked for with the same player, or empty text the first time, and the server thread computes the text again on the next
  tick. A chat prefix, which is asked for once per message, is therefore always the text of the message before, however
  long ago that was. Set `anyThread = true` for titles and chat prefixes, and only read memory in such a method. Each
  module or plugin keeps at most 10,000 of these texts and drops the least recently used first.

**Known limitation (7.14.0):** after PlaceholderAPI is installed, replaced or re-enabled while the server runs, the
placeholders are not registered again. Restart the server.

### Players (7.14)

- As of 7.14.0, modules and connected external plugins can register on/off switches that each player sets for
  themselves, and the framework stores what each player chose. Inject `PlayerToggles` or, in an external plugin, get it
  from `UltiToolsAPI.getBeanRegistry(this)`. Nothing changes for code that does not use it.
  - The first registered toggle creates the table `ultitools_player_toggles` in the configured data store. A server
    without toggles gets no table. Older UltiTools versions ignore the table, and what players chose is still there after
    returning to 7.14.0.
  - Servers that share one database share the choices. If a player is online on two of them at once, a choice made on one
    reaches the other at the latest when the player opens `/settings` or joins there again. Code there gets it at once
    with `PlayerToggle.storedChoice`.
  - A toggle answers with its default value while a player's choice is unknown, for example because the database cannot be
    read. If that could cost the player something, set the safe answer with `whenUnavailable`.
- As of 7.14.0, `/settings` shows a player the registered toggles of all modules and connected external plugins on one
  page. The command exists only if a toggle is registered when the server starts, and leaves its name to any other command
  that uses it. The log then names that command.
  - **Operators:** `player-settings` in `plugins/UltiTools/config.yml` renames the command (`command`), removes the page
    (`enabled`) or sets a toggle for all players who may use it (`fixed`). The first two apply after a restart, `fixed`
    after `/ul reload` too. The log lists the toggle IDs at start-up. Setting a toggle to `on` gives nobody the
    permission that it needs. An existing `config.yml` is not changed; without these keys the defaults apply.
  - **Module authors and external plugin developers:** toggles appear on the page without further code. A toggle that an
    operator has set answers with that value, whatever the player chose, and `PlayerToggle.reason` returns `FIXED`. For
    a player without the permission of the toggle, it stays off and the reason is `NO_PERMISSION`.
- As of 7.14.0, modules and connected external plugins can inject `PlayerHolds` to keep a player's inventory and
  experience for the length of a game. Nothing changes on a server where nobody calls `take`: no table, no command and
  no stored data are added.
  - What you do not take stays the player's own, also when they die during the game. In the death event, clear only what
    belongs to your game: leave the dropped items alone if you took only the experience, and the dropped experience if
    you took only the inventory.
  - While one module or plugin holds a player's inventory, deliveries of every other owner count as undelivered, because
    anything given now would be lost with the inventory of the game. `UiService.canDeliver` returns false, and
    `UiService.deliver` reports every item in `Delivery.undelivered()`: handle this as for a full inventory. A
    `SlotContainer` passes the items it returns to its undelivered handler. `OwedItems` keeps items `WAITING` until the
    player has their own inventory again, and then hands them over; you need not do anything.
  - **Operators:** end every game before you downgrade below 7.14.0, or let all players leave, and stop the server
    normally. An older version does not know the record `ultitools:player_hold` in the player's data. A player who is
    still held then keeps the inventory of the game and does not get their own things back while the older version runs.
    When 7.14.0 or later runs again and the player joins, their own things replace everything they have by then, so all
    items, and the experience if it was held, that they gained under the older version are lost.

### Storage (7.14)

#### Data snapshots (7.14)

- As of 7.14.0, on `datasource.type: sqlite` or `json` UltiTools saves a checked copy of the data it manages in
  `plugins/UltiTools/snapshots`: once a day, and before a changed version of UltiTools, a module or an external plugin
  opens its data. Before, it kept no copy. A daily snapshot has the data of UltiTools itself, of modules and of external
  plugins, as far as the framework has opened it since the start; data that is first used after the daily snapshot is in
  the next one. A `data.db` that a plugin opens itself is not included and not touched.
- Module authors and external plugin developers have nothing to do. A version change is noticed by the `version` in the
  descriptor, so two different builds with the same version, for example of a `-SNAPSHOT`, count as the same. A plugin
  should not open its framework-managed file a second time with its own connection.
- The first start with 7.14.0 saves a snapshot of all data that it opens, because no earlier version is on record. A
  module or plugin whose version changed waits for its snapshot before its data is opened. That start takes about 0.1
  seconds longer for each data file, measured as 4.5 seconds for 40 files, and more on a slow disk. The same happens
  with every new version of UltiTools.
- No snapshot is saved before a version change if a module or plugin is replaced while the server runs, or if a module
  opens its data for the first time while the server stops. The same goes for a return from 7.14.0 to 7.13.1 and back
  with the same module versions, because 7.13.1 does not record versions. Daily snapshots are saved as usual.
- Server owners: 3 daily snapshots stay, and 2 from before a version change for each module or plugin. Of three version
  changes of one module in a row, only the snapshots of the last two stay. All together take 5 times the size of the
  data, for example about 500 MB for 100 MB, and 6 times while one is saved. Good copies that stay longer because newer
  ones failed or are empty, and folders you renamed, come on top of that. UltiTools checks the free space of the disk,
  but it cannot see a limit that a hosting panel sets for one server. No daily snapshot is saved if all data together is
  over 1 GB, and none before a version change if the data of that module or plugin alone is over 1 GB. A database near
  1 GB that is written to all the time can pause for up to about a second once a day.
- After a change of `datasource.type`, the last good copy of the data in the old type stays until you delete it, however
  many newer snapshots there are.
- On JSON, a snapshot has one zip file for each module or plugin. Folders with `.json` files that a plugin keeps in its
  `data` folder beside its tables are copied too; if UltiTools has no right to read one of them, this plugin is missing
  in the snapshot and a warning names the folder. A call of `flush()` waits while the
  data of the same module or plugin is copied.
- MySQL data is not saved. Five minutes after a start with changed versions, the log names them and gives the command
  to export the data by hand.
- Each folder has a `RESTORE.txt` with the steps to restore by hand. The data of UltiTools itself, for example the items
  still owed to players and what players switched on or off, goes back as a whole. Rename a folder to keep it for good.
- The file pages of the panel cannot open the snapshots folder. Copy a snapshot directly on the server.
- To turn the feature off, add `snapshots.enabled: false` to `plugins/UltiTools/config.yml` and run `/ul reload`. An
  existing file does not get the new key. This also turns off the line for MySQL.

### Test kit (7.14)

- As of 7.14.0, `RealServer` (experimental) can end and start its server in a test: `stop()`, `kill()`, `start()` and
  `restart()`, for module authors and external plugin developers alike. Tests that do not call them behave as before;
  no action is needed.
- As of 7.14.0, a test class whose server the test has already stopped or killed ends without a second stop.
- As of 7.14.0, using a test server that the test has stopped or killed fails at once with
  `ULTI-TEST-SERVER-029`. A `TestPlayer` that joined before then reports `ULTI-TEST-SERVER-025`, also after the next
  start: call `join` again. Neither state could occur before.
- As of 7.14.0, `TestPlayer.disconnect()` does nothing once the server process has ended. Previously it failed with
  `ULTI-TEST-SERVER-016` if the server had exited on its own. No action is needed.

## 7.13

If your module depends on 7.13.0 behavior, declare at least `api-version: 71300`
(see [how levels are numbered](#module-loading-79)).
External plugin developers using `UltiToolsAPI.connect(this)` should document the minimum
UltiTools release separately. Paper's `api-version` does not enforce this floor.

### Additional changes in 7.13.1

This patch only fixes defects and adds no API for modules or plugins to call.

#### Commands (7.13.1)

- As of 7.13.1, a `@CmdMapping` format that uses the name of a required parameter more than once, such as
  `swap <key> <count> <key>`, logs one warning at registration for each repeated name. It names the module or external
  plugin, the method and the format. Before, nothing was logged. The command still registers and runs, and the method
  still receives only the last value; the earlier ones are lost. `transfer <player> <amount> <player>` therefore acts on
  the second player only. If you see the warning, give each placeholder its own name and its own `@CmdParam`.
- As of 7.13.1, two arguments on one path of a `@CmdMapping` command never share a name in the command tree that players
  receive. Before, typing such a command could close the player's game. In that tree, and in the output of
  `minecraft:help`, the later one has a trailing underscore, such as `<key_>`. A client that shows the argument name shows
  this one. The `args` entry that the framework adds for surplus text is renamed in the same way after
  a parameter named `args`, also in a correct format such as `over <args> <count>`. Usage replies, generated help and the
  values that methods receive do not change. No action is needed. Trees that you build yourself in a `BrigadierCommand`
  are sent as you wrote them.
- As of 7.13.1, tab completion of a command input that contains a control character returns no suggestions, and your
  suggestion code is not called. This holds for annotation commands and hand-written Brigadier commands, of modules and
  of connected external plugins, but not for a redirect into another command tree. All other completions are unchanged.
  No action is needed.

#### User interfaces and messages (7.13.1)

- As of 7.13.1, a chest screen is drawn once more right after it opens, also when it opens again under a new title.
  Icons and bound slots then show in their own slots, even if another plugin moved them while the screen opened.

- As of 7.13.1, when a slot of an open chest screen was changed by something other than the framework, the framework
  restores that slot before the next redraw and when the screen closes. It logs one warning that names the module or
  plugin the screen belongs to, the player and the number of slots. Each module or plugin gets at most one such warning
  in ten minutes. Previously the slot was overwritten at some later redraw, and nothing was logged.
  - **Operators:** if you see this warning, look for a plugin that sorts or moves items in open inventories, and make
    it skip the screens of the module or plugin that the warning names.
  - **Module authors and external plugin developers:** nothing to do, unless your code writes to the inventory of a
    framework screen directly. Such a change no longer survives the next redraw and now logs this warning. Use
    `GridSession.update` or the bound `SlotContainer` instead.
  - This applies to the screens of modules and of external plugins connected with `UltiToolsAPI.connect(this)`. Screens
    that a plugin opens with `Bukkit.createInventory` are not affected.

- As of 7.13.1, a message key that has no text in the requested, the fallback or the source language logs one warning per
  key, which names the first language in which it was missing. Before, it logged one for each requested language. The
  rendered text is unchanged. No action is needed.
- As of 7.13.1, a message with a malformed format or template logs one warning per key, argument and language file, and
  the warning names the language of that file. Before, it logged one for each language in which it was requested and
  named that language. The rendered text is unchanged. No action is needed, unless you search the log for the requested
  language.
- As of 7.13.1, the answer to a `ChoiceInput` of a `Form` is compared with each option ID that the framework sent.
  The accepted answers are the same as before. An unknown ID still ends the form with `CloseReason.PLAYER`.
  No action is needed.

#### Recipes (7.13.1)

- As of 7.13.1, players keep recently earned advancements when a module or a connected external plugin has registered
  a recipe with `RecipeService`. On Paper 26.3, adding or removing a recipe makes the server reread the advancements of
  all online players from disk without storing them first. Before 7.13.1, a normal server stop, and every recipe change
  while players were online, therefore discarded the advancements earned since the last player save. Authors do not have
  to change anything.
  - When the server stops with players online, the framework no longer removes the recipes; they end with the process.
    During such a stop, `Bukkit.hasRecipe` still returns `true` for the owner's recipe in `@PreDestroy`. Before 7.13.1
    it returned `false`.
  - While the server runs, the framework stores all online players before each recipe it adds or removes. Register
    recipes while the module or plugin loads where possible: with nobody online, nothing is stored. The first such save
    logs Paper's own warning `A manual (plugin-induced) save has been detected while server is configured to auto-save.
    This may affect performance.`, once per server start. With `settings.deprecated-verbose: true` in
    `bukkit.yml` it comes with a stack trace. Server owners can ignore both.
  - Advancements are still lost on a recipe change if the server does not store them, that is with
    `advancements.disable-saving: true` in `spigot.yml` or for a player on whom a plugin called `setPersistent(false)`.
  - Known limitation: if the disk is full when a recipe changes with players online, an online player's advancement file
    can be cut short and the advancements in it lost. The server only logs the failed write, so the framework cannot
    notice it. The server's own player saves have the same limit.
  - The framework does not cover a plugin that calls `Bukkit.addRecipe` or `Bukkit.removeRecipe` itself. Use
    `RecipeService`, or call `Bukkit.savePlayers()` first and do not remove recipes while the server stops.

#### Placeholders (7.13.1)

- As of 7.13.1, UltiTools no longer runs `papi reload` after it downloads a missing `player`, `server`, `math`, `vault` or
  `localtime` expansion when a player joins. It reads PlaceholderAPI's `config.yml` again and runs
  `placeholderapi register <file name>` for each new file as soon as that file has finished. Before, one reload per group of
  downloads also removed the expansions that other plugins had registered in code without overriding `persist()`, and with
  PlaceholderAPI 2.12.1 or later it contacted a website on the server thread. Module authors and external plugin developers
  do not have to change code. Still override `persist()` to return `true`, because an operator's own `/papi reload` removes
  the other expansions as before.
- As of 7.13.1, an expansion file that an operator puts into the `expansions` folder by hand is no longer loaded by these
  downloads. Run `/papi reload` or restart the server. Edited PlaceholderAPI settings are still read when a downloaded
  expansion is registered, as before.
- As of 7.13.1, PlaceholderAPI's `ExpansionsLoadedEvent` is no longer fired after these downloads. Code that waits for an
  expansion can listen to `ExpansionRegisterEvent`, which PlaceholderAPI fires for each one.
- As of 7.13.1, a server without Vault shows one more console line the first time the `vault` expansion has been
  downloaded: PlaceholderAPI's own `Failed to register expansion from Expansion-vault.jar`. It follows the line
  `Cannot load expansion vault due to a missing plugin: Vault`, which was there before. It is not a fault, and nothing
  needs to be done.

#### UltiCloud and mail (7.13.1)

- As of 7.13.1, `sendEmailAsync`, `sendHtmlEmailAsync` and `sendVerificationCodeEmailAsync` of the default
  `EmailService` send on the framework's own threads, at most four emails at the same time. Further emails wait. Before,
  they ran on the JVM's common pool, `ForkJoinPool.commonPool()`. An email that is not finished when the server stops
  may be lost, as before. Module authors and connected external plugins need no code change. A replacement
  `EmailService` implementation is not affected.
  - A waiting email reads the settings when its turn comes. If `email.enable` is `false` by then, it returns `false`.
  - Known limitation: when the mail server stops receiving in the middle of a very large email, that send ends only
    when the connection does. An asynchronous email uses one of the four places until then.
- As of 7.13.1, the delayed close of an UltiCloud connection runs on a thread of its own instead of the JVM's common
  pool. Nothing needs to change.
- As of 7.13.1, email over SSL or STARTTLS uses Java's default certificate settings, as they were fixed when the server
  process first used them. Previously it followed the process-wide settings, which other
  plugins can replace while the server runs. If your mail server uses a certificate that Java does not trust, such as a
  self-signed one, sending and `EmailService#testConnection()` return `false`. Import the certificate into Java's trust
  store, or start the server with `-Djavax.net.ssl.trustStore` naming a store that contains it. That store replaces
  Java's own, so start from a copy of Java's `cacerts`. Module authors and connected external plugins that use
  `EmailService` need no code change. A replacement `EmailService` implementation is not affected.
- As of 7.13.1, the same settings apply to the framework's other encrypted connections: UltiCloud sign-in and the panel
  connection, the module catalogue and module downloads, `HttpDownloadUtils`, and bStats. Most servers need no change.
  Certificates imported into Java's trust store, `-Djavax.net.ssl.trustStore`, `-Djavax.net.ssl.keyStore` and
  `-Dhttps.proxyHost` work as before. A `javax.net.ssl.*` system property that a plugin sets before the process first
  uses Java's default certificate settings still counts.
- As of 7.13.1, `HttpDownloadUtils` no longer follows process-wide certificate settings that your module or external
  plugin replaced. To download from a server whose certificate Java does not trust, open the connection in your own
  code and give it its own settings.
- As of 7.13.1, with `-DsocksProxyHost` the panel connection goes through that proxy, as the framework's other requests
  already did. Previously it connected directly. Without that option nothing changes.

### Commands (7.13)

- As of 7.13.0, a command can say no by throwing `Refusal.of(text)`, from the command method, a service it calls or a
  hand-written Brigadier command. The sender reads the text in their own language, without an error prefix. No error is
  logged or reported, and a refused command leaves no `@CmdCD` cooldown. Existing code does not throw it, so nothing
  changes until you do.
- As of 7.13.0, a `CommandValidator` can receive `onRefused` after the command method has run. Before, `onRefused`
  meant that the method had not run. This happens only when the method, or anything it calls, throws a `Refusal`; the
  validator then does not receive `onComplete`. No action is needed if your `onRefused` only undoes what `validate` did.
  Otherwise, check your validator before a command that uses it throws a `Refusal`:
  - If `onRefused` assumes that the method never ran, for example because it gives back an item the method may have
    used, change it.
  - If your validator takes something in `validate` and gives it back only in `onComplete`, override `onRefused` too and
    give it back there. Otherwise a refused command keeps it.
- Known limitations of a `Refusal`:
  - In a callback of a future it is lost, without a message or a log entry, unless the command calls `join()`. Do that
    in an asynchronous command, or send the text in the callback. Returning the future from the command method is not
    enough.
  - It is not answered when one hand-written Brigadier command redirects into the tree of another.
  - In scheduled tasks, event listeners and the other places that the Javadoc of `Refusal` lists, it is an ordinary
    exception.
  - An `executeCommand` override that throws it after calling `super.executeCommand` is answered, but the method runs
    and its cooldown stays. Refuse before that call, or in the method itself.
  - A refused command can be sent again at once. If the check behind it is expensive, limit it yourself, for example
    with `Cooldowns`.
  - If an asynchronous method refuses only after the unload of its module or plugin has finished, the sender may read
    the key of the text instead of the sentence.

#### `/ul list` also shows what did not start (7.13)

As of 7.13.0, `/ul list` shows more than the loaded modules. The lines of the loaded modules, `<name> <version>`, are
unchanged and still come first. Below them, and only when there is something to show, come:

- one line for each connected external plugin, `<name> <version> (connected external plugin)`;
- the modules and external plugins that did not start, each with its reason and how to fix it;
- the `/upm` changes that did not work at the last start.

| | Before 7.13.0 | As of 7.13.0 |
|---|---|---|
| Every module started, no external plugin called `UltiToolsAPI.connect(this)`, no failed `/upm` change | one line for each loaded module | the same, unchanged |
| An external plugin is connected | not in the output | one line for the plugin |
| A module did not start | not in the output; the reason was only in the start-up log | an indented entry with the reason |
| `UltiToolsAPI.connect(this)` threw an exception | not in the output | an indented entry with the reason; the exception the plugin gets is unchanged. The entry goes away when the plugin connects later |

**What to do.** Module authors and external plugin developers: nothing. A script that reads the output should take only
the lines of the loaded modules from it. Every other line is indented or contains parentheses, which are full-width in
Chinese. The wording of the other lines depends on the language and is not a stable format.

A reason is the first line of the refusal or exception text, at most 400 characters long. The framework masks the login
in an address, the value after a name such as `password=` or `token:`, the server folder and the home folder. It cannot
recognise a password that has neither, so do not put one in an exception message. Operators: delete any passwords and
addresses from an error in the start-up log before you send it to an author.

### User interfaces and messages (7.13)

- As of 7.13.0, the action of a chest icon can throw `Refusal.of(text)` to say no. The viewer reads the text in chat in
  their own language, the screen stays open and no error is logged. Other exceptions are logged as before, and the
  viewer sees nothing. No action is needed.
- As of 7.13.0, the sealed `Text` interface has a new kind, `ConfigText`, for a text that the operator writes in a
  configuration file. Everything in the framework that takes a `Text` takes it. Code that switches over `Text` without a
  `default` branch no longer compiles, and an already compiled switch throws `MatchException` when it meets the new kind;
  add a `default` branch. An existing module or plugin meets one only when it is passed a `ConfigText`.
- As of 7.13.0, `Messages.shared` accepts a `ConfigText` and returns it in the forced language, or in the server's fallback
  language in automatic mode. Unlike a message of the language files, it does not change to each viewer's language: numbers
  and lengths of time in it are the same for everyone. To show them in each viewer's language, send the text to each player.
- As of 7.13.0, a `BigDecimal` given to `Arg.number` or `Arg.of` is shown in scientific notation, such as `1E+400`, when
  it has more than 309 digits before the decimal point. At most 309 significant digits are shown, and a number pattern in
  the translation is not applied to it. Every other number looks the same as before. No action is needed.

### Configuration (7.13)

- As of 7.13.0, a `@ConfigEntry` setting, list element, map value or record component can be declared as
  `java.time.Duration` ([#2137](https://github.com/UltiKits/UltiTools-Reborn/issues/2137)). The file holds text such as
  `30s`, `5m` or `1h30m`. Previously such a declaration refused the host's configuration with `ULTI-5007` unless the
  author had registered a converter for `Duration`. A registered converter still comes first, so nothing changes for a
  module or connected external plugin that has one.
- As of 7.13.0, when an author changes a numeric setting to `Duration`, existing files keep their bytes, but three kinds
  of old values are read differently. Authors who do not change a declaration have nothing to do.
  - A number without a unit, other than `0`, is not used unless the setting declares `@ConfigEntry(bareNumber = ...)`:
    the setting runs on its declared default with one warning. Declare the unit the number had (`MILLISECONDS`, `TICKS`,
    `SECONDS`, `MINUTES`, `HOURS` or `DAYS`) to keep such files working.
  - A key without a value (`cooldown:`) runs on the declared default with one warning, as it does for an `int`. An
    `Integer` or `Long` setting is `null` there instead; declare the default as `null` to keep that.
  - With a unit declared, a fraction such as `30.5` is a length of its own, where an `int` setting ran on its declared
    default. If the setting is bound by `@Scheduled` or `@CmdCD`, which take whole seconds, and the length is not whole
    seconds, the module or plugin is refused at load. The message names the key and the value; the operator writes whole
    seconds.
- As of 7.13.0, a `Duration` setting holds a length that is not negative and is whole milliseconds. A field set to another
  one makes `save()` and a reload of that file fail with `ULTI-5009`, and the file is not changed. Shorten a computed
  length first, with `truncatedTo(ChronoUnit.MILLIS)`.
- As of 7.13.0, `bareNumber` is refused at load on anything but a setting declared as `Duration` itself, and together with
  a converter of the author's own for `Duration`.
- As of 7.13.0, the panel's settings editor lists a module's `Duration` settings as text, and a `List<Duration>` as a
  list of text. A setting that uses an author's own converter for `Duration` is still not listed.
- As of 7.13.0, `@ConfigEntry` has the element `bareNumber`. Annotated settings need no change. If your code has a class
  that implements the annotation interface `ConfigEntry` itself, it no longer compiles until you add the method
  `bareNumber()`.
- As of 7.13.0, a `@ConfigEntry` setting, list element, map value or record component can be declared as
  `com.ultikits.ultitools.text.ConfigText`, a text that the operator writes
  ([#2157](https://github.com/UltiKits/UltiTools-Reborn/issues/2157)). The file holds the same text as for a `String`
  setting, so an author can change a `String` setting to `ConfigText` without a change to existing files. Authors who do
  not change a declaration have nothing to do. An author who does should know these differences:
  - Color codes, tags and `{name}` in existing files now take effect when the text is sent.
  - A key without a value (`join-message:`) is an empty text, where a `String` setting is `null`. A setting whose declared
    default is `null` also starts as an empty text, and a new file holds `''`.
  - An item without a value (`-`) in a list of `ConfigText` is an empty text. The rule of 7.12.2 that an operator change
    to a list with such an item is refused does not apply to these lists, because nothing in them is unread.
  - The panel does not show a `ConfigText` that contains a line break, while it does show such a `String`. This includes
    a text written with `|`, even with one line, because YAML ends it with a line break. For a text of several lines,
    declare a `List<ConfigText>`; the panel shows it as a list of text when every item is one line of text.
  - `@Size`, `@Pattern` and `@NotEmpty` cannot be declared on a single `ConfigText`; the configuration is then refused at
    load. On a list, `@Size` and `@NotEmpty` count the items.
- As of 7.13.0, `changeAndSave` accepts a `Duration` object that the configuration already holds, also when that setting
  has a change that is not saved yet. No action is needed.

### Scheduling (7.13)

- As of 7.13.0, `periodKey` and `delayKey` of `@Scheduled` and `key` of `@CmdCD` can name a `Duration` setting of whole
  seconds. Previously only `int`, `long`, `Integer` and `Long` were accepted. The ranges are unchanged.
- As of 7.13.0, a `@Scheduled` whose `unit` is not `SECONDS` is refused at load when every bound timing is a `Duration`,
  which has its own unit. Remove `unit`. Existing declarations are not affected, because none could bind a `Duration`
  before.

### Module loading and components (7.13)

- As of 7.13.0, `@ExceptionCatch` lets a `Refusal` pass to the caller unless its `value` names `Refusal.class`. If a
  future passed the refusal on, `value` must also name `CompletionException` to catch it. The class is new, so no action
  is needed.

## 7.12

If your module depends on 7.12.0 behavior, declare at least `api-version: 71200`
(see [how levels are numbered](#module-loading-79)).
External plugin developers using `UltiToolsAPI.connect(this)` should document the minimum
UltiTools release separately. Paper's `api-version` does not enforce this floor.

### Additional changes in 7.12.2

This patch only fixes defects and adds no API for modules or plugins to call.

#### Commands (7.12.2)

- As of 7.12.2, the `@CmdCD` cooldown of a mapping with `@RunAsync` or `@AsyncCommand` runs from the moment a call
  passes its checks, and starts again when the body ends. Before, it started only when the body ended. Mappings that run
  on the server thread are not changed. Module authors and external plugin developers need no change, unless they
  override `executeCommand`, or extend, wrap or directly call `CooldownValidator`.
  - **If you override `executeCommand`:** an override that returns without calling `super.executeCommand`, for example
    after a check of its own, now leaves the player waiting for one cooldown. Before, it left none. Move the check into a
    `CommandValidator`, or throw an exception instead of returning; both leave no cooldown. If you pass `null` as the
    validation result, the cooldown also runs from the checks and ends by itself. If the context you pass to
    `super.executeCommand` has another player as its sender, the original sender is also left with one cooldown, which
    ends by itself.
  - **If you extend, wrap or directly call `CooldownValidator`:** `validate` starts the cooldown when it passes, and
    `onRefused` with the same context removes it. Call it, as `super.onRefused(context)` in a subclass, whenever a call
    must leave no cooldown:
    - in an `onComplete` that calls `super.onComplete` only for successful commands, when the command has failed;
    - in a `validate` that refuses the call itself after `super.validate` has passed;
    - after your own call to `validate`, if the command does not run;
    - after `getValidatorChain().validate(context)`, if you call it only to ask whether a command may run: call
      `onRefused(context)` on each validator in `getPassedValidators()` of the result.

    A class that wraps the validator must pass on `onRefused` as well as `validate` and `onComplete`. An override of
    `onRefused` should call `super.onRefused`.
  - A call that the framework refuses or cancels before its body runs leaves no cooldown, as before.
  - The end of the body uses the value that applies then. If a [bound value](#external-plugin-reloads) was reloaded to
    `0` while the body ran, no cooldown is left.
  - If the body, together with a name lookup for an `OfflinePlayer` parameter, takes longer than the cooldown, the next
    call can still overlap with it. Add `@UsageLimit` to prevent that.
  - While the cooldown that started at the checks still runs, `CooldownValidator#getRemainingCooldown` returns more than
    0 although the body has not ended.
  - For a mapping with an `OfflinePlayer` parameter, a repeated call during the name lookup now gets the cooldown message
    instead of `command.error.sender_locked`, as long as that cooldown still runs and the mapping has no `@UsageLimit`.
    With `@UsageLimit`, the lock is checked first, and its message does not change.
- As of 7.12.2, the periodic clean-up of expired `@CmdCD` cooldowns no longer removes a cooldown that is recorded at the
  same moment (#2116). No action is needed.

#### Module loading (7.12.2)

- As of 7.12.2, build metadata in a module version, the first `+` and everything after it, no longer affects which
  version is newer ([#2119](https://github.com/UltiKits/UltiTools-Reborn/issues/2119)). Before, `1.2.1+paper` counted as
  older than `1.2.0`: the update check and `/upm update` offered `1.2.1` or even `1.2.0`, and `PluginManager#register`
  refused to replace a running `1.2.0` with `1.2.1+paper`.
  - Versions that differ only in build metadata are now equal, so `PluginManager#register` refuses to replace `1.2.1+a`
    with `1.2.1+b`, or `1.2.1+paper` with `1.2.1`, and logs `ULTI-6021`. Before, both were accepted. **Module authors:**
    raise the version number itself for a build that must replace a running one.
  - Versions without a `+` compare as before.

#### Configuration (7.12.2)

- As of 7.12.2, an operator command no longer deletes entries of a setting that the last load could not read
  ([#2094](https://github.com/UltiKits/UltiTools-Reborn/issues/2094)).
  - When it applies: a list, set, map or array in the file holds an entry that the load skipped with a warning, for
    example a misspelled material or a location in a world that was not loaded yet. A command then calls
    `saveOperatorChange`, `changeAndSave`, `saveOperatorMapEntry`, `putOperatorEntry` or `removeOperatorEntry`.
  - Before, the setting was written as the module held it, so the skipped entry disappeared from the file and nothing
    reported it. Only a setting that holds records was protected.
  - Now the call throws `ConfigWriteRefusedException` and the file keeps its bytes. The reason names the setting and the
    entry, never a value. A list entry is named by its position, counted from 0, such as `warps.1`.
  - This depends on what the last load could read. If the world loads later, the command is still refused until
    the configuration is reloaded, because the module's list still lacks the entry.
  - One entry of a map can still be written or removed while another entry is unread. It is refused only if something
    inside the named entry was not read, for example one location in its list. A map entry whose key was read but whose
    value was not can be replaced or removed.
  - If the key itself could not be read, for example a misspelled material, correct it in the file. For such a key,
    `putOperatorEntry` and `removeOperatorEntry` throw `IllegalArgumentException`, and `saveOperatorMapEntry` removes the
    entry from the file.
  - This includes a `@NotEmpty` list or map whose every entry was skipped, so that its declared default is in use. If the
    file holds `[]`, the command still writes the default plus the change.
  - Two writes that succeeded before are refused as well:
    - A list of any type but `Object` has an empty item in the file, a line that holds only `-`. Delete that line or
      give it a value, then reload. Before, the command dropped the empty item.
    - Your code puts a new value for the unread entry into the map in memory and then writes the whole map with
      `saveOperatorChange` or `changeAndSave`. Write that entry with `saveOperatorMapEntry` instead, or do not put the
      value into the map first and pass it to `putOperatorEntry`. This replaces it, and the whole map can then be
      written again.
  - A setting whose value could not be read as a whole, such as text where a number or a list belongs, is written as
    before.
  - A plain `save()` and panel edits do not change. `save()` already left such an entry alone. The panel shows and
    writes what the file holds, so it removes only what the operator takes out.
  - **Operators:** correct the entry in the file, or load its world, then run `/ul reload` and repeat the command.
  - **Module authors and external plugin developers:** no code change is needed if your command shows
    `ConfigWriteRefusedException#getReason()` to the sender. If it ignores the exception, the sender does not learn that
    nothing was saved.
- As of 7.12.2, a refused configuration file no longer shows the value of a setting whose key looks like a credential.
  - When it applies: when a module or a connected plugin starts, and on `/ul reload`, a value in the file breaks the
    `@Pattern` or `@Range` of its setting, and the setting's key, such as `mysql.password`, contains `password`,
    `secret`, `token`, `credential`, `key`, `auth`, `private` or `cert` in any letter case.
  - Before, the refusal checked only the name of the Java field. If that name held none of these words, such as `pass`,
    the refusal and the log line showed the value. A number outside its `@Range` was shown whatever the names were.
  - Now the refusal says `<redacted>` in place of the text or number when the key or the field name contains one of
    these words. Refused panel edits and values replaced by `onViolation = USE_DEFAULT` already did this. The refusal
    still names the field and the pattern or range, and it shows the value of every other setting as before.
  - **Operators:** if a refusal says `<redacted>`, look up the value in the file it names.
  - **Module authors and external plugin developers:** nothing to do. A test or tool that reads the value of such a
    setting from the refusal text must expect `<redacted>`.

#### User interfaces (7.12.2)

- As of 7.12.2, a click outside the window with an empty cursor is cancelled in every chest screen the framework shows.
  Previously the framework left this click uncancelled. It does nothing in the unmodified game, so players notice no
  difference. Clicks outside the window with an item on the cursor are unchanged: without a storage binding they still
  drop the item, and with one they are still cancelled.
  - An `InventoryClickEvent` listener registered with `ignoreCancelled = true` no longer receives the empty click
    outside a framework chest screen. A listener that needs it must be registered without `ignoreCancelled = true`.
  - This applies to the screens of modules and of external plugins connected with `UltiToolsAPI.connect(this)`. Screens
    that a plugin opens with `Bukkit.createInventory` are not affected. Module authors and external plugin developers
    need no change for their own screens.

- As of 7.12.2, the class name of the `InventoryHolder` of a framework chest screen contains `Menu`: the internal class
  `ChestScreen` is now called `ChestMenuScreen`. Inventory plugins that recognise the screens of other plugins by such a
  name now leave framework screens alone.
  - The class is internal. To find out whether an inventory is a screen of your own module or plugin, use
    `UiService#owns` instead of the holder's class or its name.

### Additional changes in 7.12.1

This patch only fixes defects and adds no API for modules or plugins to call.

#### Data and storage (7.12.1)

- As of 7.12.1, the storage type `json` keeps one set of rows for each table of a module or connected external plugin,
  however many entity classes use that table (#1981). The rows, the table lock and the staged writes of a
  transaction are shared, as they are in a SQLite or MySQL table. Before, each entity class had its own rows. When a
  copy of a module from another class loader replaced the running copy through `PluginManager#register`, the last
  changes of the old copy could be lost, or the old copy could overwrite those of the new one. The
  earlier advice not to replace a running module with `json` storage no longer applies.
  - Both copies see each other's changes at once. If both store the same field of a row, the value stored last counts.
  - A save of a whole row writes the fields of the saving class. Fields that only the other class has stay as they
    are. `update(column, value, id)` changes only that field. A row that is deleted and inserted again starts
    without the fields of the other class.
  - Fields are kept or replaced as a whole. An update of `settings.color` stores all of `settings` as the updating
    class has it, without what only the other class has inside it.
  - A row that one class cannot read stays hidden from that class and protected from its writes. The log says that the
    file is not damaged and must not be changed or moved. The id is in the `DataOperator#unreadableIds()` of that class
    until the other class repairs or deletes the row.
  - Module authors and external plugin developers need no code change. A table that only one entity class uses is
    stored as before.
- As of 7.12.1, three things are different on `json` while a module is replaced. SQLite and MySQL do not change.
  - What the new copy changes during its start can be overwritten. If the old copy saves a row during its unload, the
    values it still holds replace what the new copy stored in the same fields.
  - What the new copy stored stays, even if the new copy then fails to start. The old copy sees it at once.
  - While the old copy has a transaction open on a table, opening that table or writing to it from the new copy waits
    for that transaction, for up to 5 seconds. After that the call throws `DataAccessException`, and the new copy may
    fail to start. The old copy keeps running. Try the update again later, or restart the server.
    The old copy waits in the same way. If a transaction of the new copy stays open on the table for longer than 5
    seconds, a save that the old copy makes during its unload throws `DataAccessException` and is not stored.
    Each such save waits up to 5 seconds of its own.
- **Do not convert stored values while a running module is replaced.** For example, a new version turns an amount in
  coins into cents during its start, and the old copy then saves its last amount during its unload. If the new version
  converted the field in place and marked the row, the field holds coins again, the mark stays, and the amount is
  never converted. If it wrote the result to a field with a new name, the result lacks what the old copy saved last.
  Stop the server for an update that converts stored values. This applies to every storage type. External plugins are
  not affected, because a plugin of the same name can connect only after the old connection has ended.
- Known limitations of a `json` table that two entity classes use, for example during a replacement:
  - A `@Unique` that only the new class declares does not check what the old copy still writes. If a duplicate value
    was stored, the table refuses to open at the next start. This was the same before.
  - To open a table that the old copy uses, the new copy waits for a running flush and then reads the files one by one.
    Until it has finished, writes of the old copy to this table wait, and so do flushes of the module. A write that
    waits longer than 5 seconds throws `DataAccessException` and is not applied.
  - `json` stores a field under its Java name, not under its column name. If the new class renames the Java field and
    keeps the column, the two classes do not share the value. With `@SerializedName(value = "newName", alternate =
    "oldName")` the new class reads the value stored last by either class. The old class reads the last value stored
    under its own field name. If the new class keeps the Java name and changes the column, both still share one value.
  - After a restart only one class uses the table. Its first save of a row drops the fields it does not have,
    as before.
  - If transactions of both copies overlap, the second one waits for the first. SQLite reports the second one as busy.
  - After a replacement, the server keeps the JSON text of each row of the table in memory until the next restart, and
    each write also merges that text. Each copy that has read the table, unloaded ones included, also keeps its own
    instance of the rows it read. In earlier versions each copy kept all rows as well.
  - Mapping two entity classes of one module to one table is still not recommended. If you do it, get both operators
    before a transaction starts. If a transaction writes the table first and only then gets the second operator for the
    first time, its commit loses the fields that only the second class has. If one transaction writes the table through
    both classes, and a second transaction on the same thread stores the same `@Unique` value while the first is
    suspended, a duplicate can be stored. The table then refuses to open at the next start.
- As of 7.12.1, `PlayerData#change` on SQLite no longer fails when other code or another program holds the write lock
  of the database file for more than about 3 seconds (#2046). The change is repeated from its read on, for about 30
  seconds, and fails only after that, with nothing stored. The changes of one module or external plugin also take turns
  to write, so they do not compete for the lock, and those that wait hold no database connection. Previously a change
  failed with `[SQLITE_BUSY]` after about 3 seconds, also when the other writers held the lock only briefly but took it
  again at once. Module authors and external plugin developers need no change.
  - The function passed to `change` can run again in this case, as its contract has always allowed.
  - A future can take longer to complete, and later changes of the same player wait for it. Do not wait for it on the
    server thread.
  - The limit of an unload or a server stop is still 10 seconds for each module or plugin. Within that limit it now
    waits for such a change. Previously the change failed after about 3 seconds and was lost.
  - Do not wait for another change, or for the server thread, in `onUpdate` or `onCreate` of the entity. These run
    while the change has its turn, so no other player data of the module or plugin is stored meanwhile, for up to 30
    seconds. The function passed to `change` can still wait for a change of another player.
  - Known limitation: SQLite does not queue those who wait, so if another writer frees the lock only to take it again
    at once, a waiting change needs luck to get it, and can still fail after 30 seconds. With another connection that
    held it for 200 ms each time without a pause, 30 changes in a row were all stored, but waited 7 seconds on average
    and up to 24. Leave a pause of a few milliseconds between long transactions.
  - Known limitation: if the lock is still held when the 10 seconds of an unload are over, each change that has begun
    makes its last try, up to ten at a time and for about 3 seconds each. A direct read or write of the same database
    in `@PreDestroy` or `unregisterSelf()` can then wait a few seconds for a free connection.
  - JSON and MySQL do not repeat a change. For `json` while a running module is replaced, see the entry above on the
    three things that are different then.
- As of 7.12.1, every write on SQLite that waits for the lock looks for it every millisecond (#2046). Previously the
  interval grew to 10 ms, so a writer that kept writing with short gaps could make others miss every gap. The wait
  still ends after 3 seconds, and direct `DataOperator` calls are still not repeated. While ten connections wait at
  once, this takes roughly a tenth of one CPU core instead of a fiftieth. No action is needed.

#### Commands (7.12.1)

- As of 7.12.1, `/upm revoke <module>` ignores case when no pending change matches the name exactly
  ([#2021](https://github.com/UltiKits/UltiTools-Reborn/issues/2021)). Before, a name in another case was
  answered with `has no change waiting for a restart.` If the name then fits several changes, they are listed and
  nothing is undone. No action is needed.
- As of 7.12.1, `/upm update <name>` looks at the loaded modules and the pending changes together
  ([#2022](https://github.com/UltiKits/UltiTools-Reborn/issues/2022)). If the name fits different modules, the
  command lists their names and identifiers and changes nothing (`upm.update.ambiguous_pending`). Before, it refreshed
  the pending change of the other module without saying so. Use the identifier to select one of them. A pending change
  of the loaded module itself is refreshed as before.
- As of 7.12.1, `/upm uninstall` says that a module is already waiting to be uninstalled only if the waiting removal
  covers its JARs ([#2023](https://github.com/UltiKits/UltiTools-Reborn/issues/2023)). If that removal belongs to
  another module with the same identifier, or a JAR was added or replaced since, the new reply
  (`upm.uninstall.other_queued`) names the JARs that were not added and the next steps. As before, nothing more is
  queued. If a running module has no JAR that can be identified, the reply says so. Module authors: declare an
  `identify-string` of your own.
- The `/upm` changes above concern module JARs only, so connected external plugins are not affected.
- As of 7.12.1, when an executor's `executeCommand` override throws before it calls `super.executeCommand`, each
  validator that passed receives `onRefused` (#2042). A `@UsageLimit` lock is released, no cooldown is recorded, and the
  exception is still thrown on. Before, neither `onRefused` nor `onComplete` ran, and the lock stayed held until the
  player quit, the module or plugin unloaded, or your code cleared it. With `ALL`, no other player could use the command.
  Modules and connected external plugins need no change.
  - An exception after the call to `super.executeCommand` changes nothing: the lock is released when the body is done.
  - An override that returns normally without calling `super.executeCommand` still keeps the lock, because the framework
    cannot tell whether the call will follow later. To give up a call, throw an exception.
  - If an override leaves the call to `super.executeCommand` to another thread or a later task and throws before that call
    is made, the body still runs, without the lock. The validators then receive `onRefused` first and `onComplete` when
    the body is done, and a cooldown is recorded. A validator that keeps its own count must allow for both.

#### Module loading (7.12.1)

As of 7.12.1, a warning UltiTools logs before the server starts is also in `logs/latest.log` (#2043). An example is the
reason why a module's `plugin.yml` cannot be read. Previously such a line was on the console only, and the log file had
just the later message that the module has no readable `plugin.yml`. On the console the line now has the server's
format, with time, level and `[UltiTools]`, instead of the two-line Java format; update log filters that match the old one.
Loggers of modules and other plugins are not changed. Module authors and external plugin developers need no change.

#### Start-up (7.12.1)

As of 7.12.1, UltiTools logs a warning when `plugins/UltiTools/config.yml` does not exist and cannot be created, for
example in a read-only folder (#2020). Previously the only trace was the server's own line `Could not save config.yml
to ...`, and nothing said that UltiTools was running on its built-in default settings. The warning names the file, the
reason and the data store type in use. UltiTools still starts, as before. Server owners: let the server's user write to the
folder, or put the file back from a backup, then restart. Module authors and external plugin developers need no
change.

- As of 7.12.1, the start warns when it does not find a JAR recorded by `/upm uninstall`
  ([#2024](https://github.com/UltiKits/UltiTools-Reborn/issues/2024)). Before, the JAR was silently counted as
  deleted. If another JAR in the modules folder has the same size and SHA-256, for example because the file was renamed,
  the warning names it, the file is kept, and `/upm pending` says that the change could not be applied. The same holds
  for a JAR of that size that cannot be read. Run `/upm uninstall` again to remove that file. If you deleted the JAR
  yourself, no action is needed. This concerns module JARs only, not connected external plugins.

#### Events and panel (7.12.1)

As of 7.12.1, panel requests that need the server thread are carried out and answered while Paper has paused an empty
server (`pause-when-empty-seconds` in `server.properties`). Before, they waited until the server ran again, for example
until a player joined, although the console already showed `[Remote command] > ...`. This covers commands and their
suggestions, the player directory, player actions, bans, world settings and saves, module configuration, requested
snapshots, and stop and restart. Module authors and external plugin developers: the commands, configuration changes and `PanelMessageEvent`
handlers that the panel triggers now also run during the pause. Work they give to `Scheduler#global()` still waits until
the server runs again, as it does for a command typed at the console. Nothing needs to change in your code.

As of 7.12.1, a panel request to create, write, move, copy or upload a file whose name is longer than 255 bytes in UTF-8,
where the file system cannot hold it, is refused because of the length. Before, the refusal could name UltiTools' own
`config.yml` instead. The code is still `path_not_allowed`, and the same requests are refused as before.

#### Services and helpers (7.12.1)

As of 7.12.1, `/ul reload` applies changed `email.*` settings to sending as well (#2026). Previously the default
`EmailService` kept the server, account and password of its first use until the next restart, while
`testConnection()` already used the new ones, so the test could succeed although every email still went through the old
server. An email that is being sent when the settings change is finished with the settings it started with. The log line
`Email service initialized successfully` no longer appears; the hint about a certificate for another name now says to
run `/ul reload`. Module authors and connected external plugins that use `EmailService` need no code change. A
replacement `EmailService` implementation is not affected.

### Commands (7.12)

#### `/ul schedule` (7.12)

As of 7.12.0, two subcommands of `/ul` manage the [tasks the server runs on a schedule](#scheduling-712). Like the rest
of `/ul` they need operator status, and they work in the console without a panel connection.

- `/ul schedule list` shows each task with its next run and last result.
- `/ul schedule disable all` disables every task and cancels every countdown to a restart. The stop takes effect at
  once, even if the disk cannot be written; the reply then says that the tasks are enabled again after the next restart.
  The reply comes after the write, so it is late when the disk is slow; the stop is not.

The help text of `/ul` has two more lines for them. Module authors and external plugin developers who compare the
message `ul.help` exactly should update the check, and add the lines to a message override to keep the help complete.

### Scheduling (7.12)

#### Tasks the server runs on a schedule (7.12)

As of 7.12.0, the framework can run tasks for the operator at a time of day or at an interval: run commands, announce
a line to the players, and restart the server. The tasks run without a panel connection. They belong to the server and
have nothing to do with `@Scheduled`, `TaskManager` or the scheduler that module authors and external plugin developers
use; there is no API for them.

- **When.** Times are in the server's time zone. A time missed while the server was stopped, or by more than 60 seconds,
  is not made up. A time that daylight saving skips runs at the first moment after the gap; a repeated one runs once. A
  clock set back by up to one day does not repeat a run. After a larger step the schedule starts again from the new time.
- **Checks.** Every run needs the switches of what it does (`ultipanel.capabilities.commands`,
  `ultipanel.capabilities.power-actions`) and obeys `ultipanel.commands.blocklist`. All are checked at every run. A
  switch counts as it is after the last `/ul reload`; a change of the blocklist needs a server restart, as it does for
  commands from the panel. If one check fails, no action of the task is performed. The entries `stop` and `restart` of the blocklist do not affect the
  restart action, which has its own switch and needs an existing `settings.restart-script` in `spigot.yml`.
- **Restarts.** Players are warned during the countdown. The result is saved before the server restarts; if it cannot
  be saved, the server does not restart, and the log says why.
- **Disabling.** `/ul schedule disable all` cancels every countdown. Disabling a single task cancels its countdown
  too, except when somebody started that task by hand while it was already disabled: that restart continues.
- **Creating tasks.** Tasks are created in the panel, as [described below](#managing-the-scheduled-tasks-from-the-panel-712).
  `/ul schedule list` and `/ul schedule disable all` also work without the panel.
- **The file.** The tasks are kept in `.ultikits/schedule.json` in the server root. The file belongs to the framework;
  do not edit it. If it cannot be read at startup, no task runs, one warning names the file, and the framework leaves
  it unchanged. Repair or remove it and restart. If the server process dies during a countdown, that run leaves no
  result and is not made up.
- **Known limitation.** If `/ul schedule disable all` could not be saved and the server restarts, the list has its
  earlier revision number again. A panel page that was open since before that restart may then, after one more change,
  save over that change without a warning. Reload such a page after the restart.

Module authors and external plugin developers: a scheduled command reaches your command with the same kind of sender as
a command from the panel, at any time and possibly with nobody online. Arguments of commands registered in the
`SensitiveCommandRegistry` are hidden in the action log as they are for panel commands.

#### Managing the scheduled tasks from the panel (7.12)

As of 7.12.0, the panel can list, create, change, delete and start the scheduled tasks (capability `schedule`).

- **Switches.** Reading the list follows `ultipanel.capabilities.monitoring`. Everything else needs the new switch
  `ultipanel.capabilities.schedule`, which is `false` by default. The first start after the upgrade inserts
  `schedule: false` with its comments under `ultipanel.capabilities` in an existing `config.yml`; the rest of the file
  stays as it is. If the framework cannot add it without changing other parts of the file, for example because the file
  uses YAML anchors, it leaves the file alone and logs a warning. The switch then counts as off; add the line
  yourself. To manage tasks from the panel, set it to `true` and run `/ul reload`. While it is off, the tasks that
  already exist keep running.
- **What a task may contain.** Saving an enabled task also needs `ultipanel.capabilities.commands` if it runs commands
  and `ultipanel.capabilities.power-actions` if it restarts the server, and none of its commands may be on
  `ultipanel.commands.blocklist`. A disabled task is saved without these checks, so they never prevent turning a task off.
  They are made again before every run.
- **The switches are not in the `hello`.** It declares `schedule` whatever they say. A request whose switch is off is
  answered `disabled_by_config`, with the key in `details.setting`.
- **Two people at once.** Every change names the version of the list it was made from. If the tasks were changed in the
  meantime, nothing is saved and the panel is told `schedule_changed`. The same rule keeps a request that is
  repeated after a lost connection from creating a second task.
- **What others can see.** Whoever may read the list in the panel sees the commands exactly as they were entered,
  including arguments that are hidden elsewhere. Do not put passwords into a scheduled command. The remote action log
  names the action and the task, without the text of its commands and announcements; a command that runs has its own
  entry, as described above.

Existing modules and external plugins need no change.

### Events and panel (7.12)

As of 7.12.0, the panel can show what a linked server runs on, what its plugins depend on, and which files in the
plugin folder did not load and why. Earlier versions sent each plugin's name, version, description and state only.

- `server.info` answers with the Java version, vendor and garbage collectors, the operating system, the number of
  processors, the server software with its Minecraft version, build and channel, and the Paper build this UltiTools
  version was compiled and tested against. The start parameters of the server may contain passwords, so the
  framework neither reads nor sends them.
- `plugins.snapshot` may carry `details` for each plugin (authors, website, required and optional dependencies, and
  the required ones that are not loaded) and `notLoaded`: the JARs directly in the server's `plugins/` folder that
  no loaded plugin came from. The reason is `missing_dependency` with the missing names, `invalid_descriptor` or
  `api_version` when it can be told, and `unknown` otherwise. A file added or changed after the start is always
  `unknown`. Only file names and public descriptor fields are sent, never a path.
- The `hello` always declares the new capabilities `server:info` and `telemetry:plugin-details`. There is no new
  configuration key: while `ultipanel.capabilities.monitoring` (default `true`) is off, `server.info` is answered
  `disabled_by_config` and no snapshot is sent. A gateway that does not accept `telemetry:plugin-details` gets
  `plugins.snapshot` as before.
- UltiTools modules (`plugins/UltiTools/plugins/`) are not Paper plugins and appear in neither list.

Module authors need no change, and nothing new is sent about a module. External plugin developers using
`UltiToolsAPI.connect(this)` need no change either: the authors, website and dependencies in their `plugin.yml` or
`paper-plugin.yml` now appear in the panel.

#### Entities and block entities by chunk (7.12)

As of 7.12.0, the panel can ask a linked server which loaded chunks hold the most entities and block entities, and of
which types (`server.scan`). Earlier versions do not say where the entities are or which types they are.

- The `hello` declares the new capability `server:scan`, whatever the switches say. There is no new configuration key:
  with `ultipanel.capabilities.monitoring` (default `true`) off, a request is answered `disabled_by_config`, with the
  key in `details.setting`. A scan that is running when the switch goes off ends with the same answer.
- Nothing runs until a request arrives. The scan then uses about 2 ms of each tick, and answers after 20 seconds at
  the latest. If it is not finished by then, the answer holds what was counted so far and has `complete: false`.
  Requests that arrive during a scan get its result.
- One tick of a scan is longer: the server lists a world's loaded chunks in a single call. With 10,000 loaded chunks
  that takes about 7 ms, at most some 15 ms, in the first scan after a server start, and about 1 to 2 ms in later ones.
- Only loaded chunks are counted. The scan never loads a chunk.
- The world keeps changing during a scan. An entity that moves to another chunk can be counted twice or not at all,
  and a chunk that unloads before its turn counts as scanned and empty.
- `entities` includes online players, dropped items and other entities that are not animals or monsters.

Neither modules nor external plugins using `UltiToolsAPI.connect(this)` need a change.

#### Command output with colours (7.12)

As of 7.12.0, the result of a panel command keeps the colours, the text decorations, the hover text and the click
actions of what the command printed, next to the plain lines. Earlier versions sent plain lines only, so the panel
showed no colours and a "next page" button could not be clicked. Neither module authors nor external plugin developers
need to change anything: whatever a command sends to its sender, as a component or as a string with `§` codes, is
carried over.

- The `hello` always declares the new capability `commands:formatted`. There is no new configuration key;
  `ultipanel.capabilities.commands` still decides whether commands run. A gateway that does not accept the capability
  gets the plain lines alone, as before, and the console does not report the capability as not accepted.
- The plain lines are always complete first. If both versions together exceed the connection's output limit
  (65,536 bytes), or one line has more than 200 pieces of different style, the result has no colours at all.
- Click actions that open an `http://` or `https://` address, run or suggest a command, or copy text are kept. Others
  (change a page, open a file, show a dialog, custom payloads) are dropped, and so is a value over 1,000 characters or
  an address that is not written in lower-case `http`/`https`. The text itself always stays.
- Hover text is sent as plain text, cut to 1,000 characters. For an item it is the item's ID and count, for an entity
  its name, type and UUID: the box a player sees is drawn by the game client.
- Obfuscated text, fonts and shadow colours are not carried over.

#### Sensitive commands: the output is redacted too (7.12)

As of 7.12.0, when the panel runs a command registered with `UltiTools#getSensitiveCommandRegistry()`, every argument
of that command is replaced with `***` in the output lines, in the reply of a refused command, and in hover text and
click values. Earlier versions sent the output as printed. Output of any other command is sent byte for byte as before.

- Every word after the registered name counts, including a subcommand or a player name: after `logadmin reset Steve pw`
  the panel shows `*** password of ***`. The framework registers its own `ulticloud`, so `ulticloud help` shows
  `***` wherever its output says `help`.
- An argument of one or two characters is hidden together with the whole word it is in. For `pin 7`, `PIN7 is 7, not 17`
  becomes `*** is ***, not ***`. Hiding only the characters would let a reader guess them from the rest of the word.
- Arguments are recognized as they were typed, with or without quotes around them. If the command prints an argument in
  another form (upper case, only a part, encoded), it is not recognized. That includes escaped quotes: for
  `"hun\"ter2"` a command that prints the parsed value `hun"ter2` shows it. The end of an argument that the server quotes
  in front of `<--[HERE]` is.
- Lines the command prints after it returned still go to the server console and the log stream, where only text after a
  registered `/command` is redacted.

Module authors and external plugin developers get this for every command they already register. A command should still
not print a secret.

#### New reserved panel message names (7.12)

As of 7.12.0, the 20 message names that panel protocol 2.5.0 adds belong to the framework:

- `files.download.open`, `files.download.chunk`;
- `files.upload.open`, `files.upload.chunk`, `files.upload.commit`;
- `files.transfer.abort`;
- `schedule.list`, `schedule.save`, `schedule.delete`, `schedule.run`;
- each of these names followed by `.result`.

`PanelResponderRegistry#registerResponder` refuses a responder registered under one of these exact names with
`ULTI-7003`. Earlier versions accepted it. The refusal applies to every module and external plugin, whatever its own
name or identifier is. If a module lets the exception escape from `registerSelf()`, the framework logs it and does not
load that module. If an external plugin lets it escape from `onEnable()`, Paper logs it and disables that plugin.
Rename the action, and have the panel side send the new `action`. Other actions under the same prefix keep working.

#### Transferring files with the panel (7.12)

- As of 7.12.0, the panel can download any unprotected file of up to 10 MiB (10,485,760 bytes) inside the editable roots
  and upload one there as a new file (`files.download.*`, `files.upload.*`, `files.transfer.abort`; capability `files:transfer`).
  Downloads use the existing switch `ultipanel.capabilities.file-read`, which is `true` by default, and uploads
  `ultipanel.capabilities.file-write`, which is `false` by default. A server that already has a switch on allows its
  direction after the upgrade; to keep the panel from it, set the switch to `false` and run `/ul reload`.
  - Because `file-read` is on by default, the panel can download files after the upgrade that it could not open before:
    `files.read` takes only text of up to 384 KiB, a download takes any content. Examples are databases under `plugins/`
    and compressed old logs under `logs/`. A download leaves no entry in the remote action log. If you do not want this,
    set `file-read` to `false`. The panel then can no longer list directories, open files or show the configuration of
    modules either. It therefore cannot edit an existing file or a module setting, even with `file-write` on, because
    such a change names the version that was read.
  - The `hello` declares `files:transfer` whatever the switches say. With one off, a request of its direction is
    answered `disabled_by_config`, with the key in `details.setting`. A transfer can be aborted with both off.
  - An upload never replaces a file: when the target name exists, when the upload starts or when it ends, the answer is
    `already_exists` and nothing changes. The rules of `files.copy` for its target apply, so a `.jar`, any other
    protected file, UltiTools' own `config.yml` and a name the framework cleans up are refused (`path_not_allowed`).
  - An uploaded file appears complete or not at all, with the exception for file systems without hard links below. It is
    kept in memory until the panel ends the upload, and its length and SHA-256 are checked first. A download is the file as it was when the download started.
  - At most two transfers run at a time for one server; a third is answered `rate_limited`. A transfer ends when it is
    aborted, after 60 seconds without a request, and when the connection or the framework stops; nothing is left then,
    and it cannot be continued. The two together hold up to 20 MiB of memory.
  - Known limitations: a crash while a finished upload is being written leaves its temporary file,
    `.ultitools-copy-<number>.tmp` beside the target, which is never deleted by itself; delete it once no upload or copy
    is running. On a file system without hard links, a crash at the moment a file gets its new name can leave an empty
    file of that name, and what another program writes into that file at that moment is lost, as for a copy.
  - The panel's requests for files, `server.properties`, pending module changes and, as of 7.12.0, scheduled tasks are
    handled one after the other, so the last ones also wait while a file is copied or transferred; the tasks themselves
    run on time. When 64 of these requests are already waiting, the next is refused (`rate_limited`). If it was the one
    that ends an upload, the upload stays open; it can be ended again within 60 seconds.
  - Each upload the panel ends is one entry `files.upload.commit` in the remote action log, refused or not. Downloads,
    and uploads that never get that far, are not recorded.
  - Modules and external plugins need no change. They are not told about an uploaded file and see it when they next look,
    as after a change made on disk.

#### New `Capability` constant and the limit on capability names (7.12)

- As of 7.12.0, the public enum `Capability` has one more constant, `SCHEDULE`. In a module or external plugin compiled
  against an earlier version, a `switch` expression over `Capability` without a `default` throws `MatchException` when it
  meets it. Add a `default` branch and recompile; other code needs no change.
- Known limitation: a connection declares at most 64 capability names, the framework's own first. As of 7.12.0 there
  are six more of those, which leaves 41 names for modules and external plugins that answer panel requests with the
  default switches, and 34 with every switch on (47 and 40 in 7.11.0). Those that no longer fit, the last in
  alphabetical order of their identifiers, have no panel functions, and the log does not say which they are.

### Module loading and components (7.12)

As of 7.12.0, UltiTools no longer reads a `plugin.yml` or `paper-plugin.yml` whose YAML anchors stand for more than
100,000 values once every use is written out. Before, a file of a few hundred bytes could use up the server's memory.
For a module, the server console says `its anchors repeat too much` at startup. In 7.12.0, `logs/latest.log` only has the
refusal, `ULTI-6006`, without this reason; [as of 7.12.1](#module-loading-7121) it has both. For comparison, EssentialsX
2.22.0, with 67 KB of commands and permissions, holds 3,718 values.

- A module with such a `plugin.yml` is not loaded, as with any other unreadable descriptor.
- An external plugin still loads if Paper accepts the file. UltiTools then does not know the `softdepend` list of its
  `plugin.yml`, so the log may report entity classes that need an absent optional plugin as classes that failed to load.
  If the plugin ships messages, their source language is `en`, whatever the `source-language` in its `paper-plugin.yml`
  or `plugin.yml` says.

Module authors and external plugin developers: nothing to change, unless a descriptor repeats large anchors; then write
the values once and rebuild.

## 7.11

If your module depends on 7.11.0 behavior, declare at least `api-version: 71100`
(see [how levels are numbered](#module-loading-79)).
External plugin developers using `UltiToolsAPI.connect(this)` should document the minimum
UltiTools release separately. Paper's `api-version` does not enforce this floor.

### Data and storage (7.11)

- As of 7.11.0, `PlayerData#change` and `load` still work while a module is unloaded, an external plugin is
  disconnected or the server stops, until the last change is stored (#1997). Previously they threw
  `RejectedExecutionException` in a `runOrElse` callback that received `OWNER_UNLOADED`, in what depended on an
  `EconomyUtils.purchase` that the unload ended, and in a stage of a change that was still being stored, so a
  refund written with `change` was lost. Module authors and external plugin developers need no change. Code that
  gives something back with `DataOperator.modify` keeps working, except as described below.
  - Open the data before the unload, for example in a constructor. The first `PlayerDataService#of` for an entity
    class is still refused once the unload has started, so a callback that opens it only then stores nothing.
  - These callbacks now run while earlier changes of the player may still be stored. Previously those were stored
    first. `change` queues behind them, but `DataOperator.modify` does not: it can return `MISSING` while the change
    that creates the row is being stored, and an earlier change that sets an absolute value can overwrite it. Prefer
    `change` there. A refund that follows a payment that has succeeded is not affected.
  - Do not wait for the change in such a callback, for example with `join()`. The callback can run inside a stage of
    the change before it, and then the wait lasts until the 10 seconds are over and the refund is dropped.
  - The limit is unchanged: 10 seconds for each module or plugin, now including these callbacks. After that, what has
    not started is dropped and its future fails. If a callback is still running then, the future of a change that is
    being stored fails with `TimeoutException`. Previously it stayed open until the write ended.
  - `TimeoutException` means that nobody knows whether the change was stored. Do not refund or repeat it
    automatically, because a refund for a payment that was never stored gives money away. Log it and check the row. A
    `thenRun` stage does not run after this failure, so a refund that follows from there does not happen, also with
    `DataOperator.modify`, although the payment may still be stored.
  - The unload no longer waits for the stages of the futures that fail at the limit. They run on async threads instead
    of the unloading one, so such a stage may wait for the server thread, but it can still be running after
    `@PreDestroy` or after storage has closed.
  - A stage added with `Async` can still be refused. The unload does not wait for other thread pools, such as the
    default one. The tasks of the owner now end before its last changes are stored, so a stage that such a change
    submits to `scheduler.async()` is refused. Previously it could still run when only one module was unloaded.
    The future of that stage fails with `RejectedExecutionException`, which is not logged. Submit work that must not
    be missed with `runOrElse`, in a stage without `Async`: it reports `OWNER_UNLOADED`.
  - `@PreDestroy` and `unregisterSelf()` run after that, and `change` still throws there.
  - A refused change now logs a warning with the entity and the player's UUID, because the exception may end in a
    future that nobody reads. The warning about storage that did not finish now ends with the players concerned.

### Events and panel (7.11)

- As of 7.11.0, the panel can read the server's own player ban list, ban online and offline players and lift bans
  (`bans.list`, `bans.add`, `bans.remove`; UltiKits/ulticloud#558). Reading follows
  `ultipanel.capabilities.monitoring`. Banning and lifting follow the new switch
  `ultipanel.capabilities.player-bans`, which defaults to `false`. The first start after the update adds it, off and
  with its comment, to an existing `config.yml`; nothing the operator wrote is changed. To allow panel bans, set it to
  `true` and run `/ul reload`. The server always declares the `players:bans` capability; a switched-off request is
  answered `disabled_by_config` with the full key.
- A panel ban is an ordinary server ban, so it is in force without UltiCloud, `/pardon` lifts it, and the panel lifts
  bans made in game. Its source is always `UltiPanel`. IP bans, the whitelist and ban lists that other plugins keep
  themselves are neither read nor changed. A plugin that cancels the kick leaves the player online until they
  disconnect; the ban is in force and the panel is told `kicked: false`.
- Paper changes its ban list in memory before it writes `banned-players.json`, so a ban or lift takes effect even when
  the write fails, as with `/ban`. The framework reads the file back after each panel change. When the change is not
  there, the panel shows a failure whose message says that the change is in force but not saved: a banned player is
  disconnected and refused, a lifted one can join, the remote action log records the change as made, and trying again
  answers `already_banned` or `not_banned`. A restart undoes the change, and a full disk can leave the file cut short,
  so that a restart loses every ban in it. Free disk space or make the file writable, then ban or lift any one player
  before restarting: that write saves the whole list, earlier changes included.
- Known limitation: Paper builds no profile for an offline player whose name is longer than 16 characters, has a
  space or has characters outside printable ASCII. Paper 26.3 lets nobody join under a name outside printable ASCII,
  but older records can still hold one. Such a player is banned under the name the server still remembers in
  `usercache.json`, or by UUID alone when it remembers none. The panel lists every such ban and can lift it, but
  without a name unless the UUID is the offline-mode one of the name.
- Module authors and external plugin developers need no change: bans made through Bukkit's ban list appear in the
  panel with the source they were given.
- As of 7.11.0, the panel can read and change a world's game rules, difficulty, PvP, time and weather, and save one
  world (capability `worlds:settings`). Reading (`world.settings.get`) follows `ultipanel.capabilities.monitoring`.
  Changing (`world.settings.update`) and saving (`world.save`) need the new switch
  `ultipanel.capabilities.world-settings`, which is `false` by default.
  - The first start after the upgrade inserts `world-settings: false` with its comments under `ultipanel.capabilities`
    in an existing `config.yml`; the rest of the file stays as it is. To allow changes, set it to `true` and run
    `/ul reload`.
  - The `hello` declares `worlds:settings` whatever the two switches say, so its presence does not mean that changes
    are allowed. A request whose switch is off is answered `disabled_by_config`, with the key in `details.setting`.
  - The panel lists the true/false and whole-number rules the server has registered, with their defaults. The range of
    a whole-number rule is shown when the server limits it.
  - A world without a clock, such as the Nether, has no time setting, and a world the server runs no weather in has
    no weather setting. In a hardcore world the only accepted difficulty is `hard`.
  - Each change of a request is applied on its own. A refused change does not stop the others and
    keeps its old value, unless another plugin replaced the value with its own; then that value stays.
  - While `time.affects-all-worlds` is on in Paper's `config/paper-global.yml`, changing the time of one world also
    changes it in every world that uses the same clock.
  - A save is answered `ok` when the server has finished the save call. A write error, for example on a full disk,
    appears only in the console. The save occupies the server thread meanwhile; how long depends on how much of the
    world is loaded and changed. If it takes longer than 25 seconds, the panel is told that it did not finish in time;
    the save itself continues. If it takes longer than `timeout-time` in `spigot.yml` (60 seconds by default), the
    server's watchdog treats the server as hung and shuts it down. While automatic saving is on, the server logs its
    warning about a manual save the first time.
  - Changes, saves and refused attempts are written to the remote action log with the world and the names of the
    settings, without the values. Rule ids the server does not know are only counted. Reads are not recorded.
- As of 7.11.0, a plugin that cancels or replaces a change of a game rule, the time or the weather is respected when the
  change comes from the panel: the panel shows the change as refused by another plugin (`managed_by_plugin`). This
  covers listeners of modules and of external plugins; neither needs a change. The events are the server's own, such
  as `WorldGameRuleChangeEvent`, `TimeSkipEvent`, `WeatherChangeEvent` and `ThunderChangeEvent`, and are called
  on the server thread.
- As of 7.11.0, the panel can create an empty file or a directory, move (rename) a file and copy a file inside the
  editable roots (`files.create`, `files.move`, `files.copy`; capability `files:manage`). They use the existing switch
  `ultipanel.capabilities.file-write`, which is `false` by default. A server that already has it on allows them after
  the upgrade; to keep the panel from changing files, set it to `false` and run `/ul reload`.
  - The `hello` declares `files:manage` whatever the switch says. With it off a request is answered
    `disabled_by_config`, with the key in `details.setting`.
  - Nothing is ever overwritten: when the target name exists, the answer is `already_exists` and nothing changes. On a
    file system that ignores case, a rename that changes only the case is refused the same way.
  - Source and target are both checked against the editable roots and the protected files, so `a.txt` cannot become
    `a.jar`. A directory cannot be moved or copied (`is_directory`), and a symbolic link cannot be moved. A copy of a
    link inside the roots is a copy of the file it leads to.
  - A move to another file system is refused; copy the file, then delete the original.
  - A move needs only `file-write`. `ultipanel.capabilities.file-delete: false` does not keep the panel from moving a
    file to another place in the editable roots; its content is kept.
  - A copy keeps the permissions of its source. It is written to a file named `.ultitools-copy-<number>.tmp` beside the
    target first and gets its name when it is complete. It is given up after 25 seconds, when the server stops, when
    there is not enough free space, or when the source changes meanwhile; nothing is left then. A source above the
    panel's file limit may grow, as a log does: the copy ends where the file ended when copying began. Other file
    requests of the panel wait until a copy has ended, and so do its requests for `server.properties` and for pending
    module changes.
  - Nothing new can be put where the framework deletes files by their name: a name that ends in `.tmp-` and 16
    hexadecimal digits or in `.jar.part`, and the directories `plugins/UltiTools/bootstrap`, `messages/reference` and
    those whose name ends in `.ultitools-journal`. Such a target is refused (`path_not_allowed`).
  - UltiTools' own `config.yml`, and any file beside it whose name starts with `config.yml.`, cannot be created, moved
    or replaced this way (as of 7.10.1 the panel cannot change it); it can still be copied.
  - Known limitations: a crash during a copy leaves its temporary file, which is never deleted by itself; delete it once
    no copy is running. On a file system without hard links, a crash at the moment a file gets its new name can leave an
    empty file of that name, and what another program writes into that file at that moment is lost. After a power
    failure a file that was just copied can be incomplete: a copy is not forced to the disk, because it has no size
    limit and forcing it cannot be interrupted.
  - Each request that is decided is one entry in the remote action log, with `<from> -> <to>` as the target of a move or
    copy.
  - Modules and external plugins need no change. They are not told about these changes and see them when they next read
    the file, as after a change made on disk.
- As of 7.11.0, `files.read`, `files.write` and `files.delete` judge the protected files by the name an entry has on disk
  as well as by the name in the request. A file whose name on disk cannot be determined, because the server may not list
  its directory, is refused (`path_not_allowed`); before, it could be read, written and deleted.
- As of 7.11.0, a file request whose path the server's file system cannot represent is answered `path_not_allowed` and
  recorded in the remote action log. Before, it was answered `internal_error` and not recorded.
- As of 7.11.0, the public enum `Capability` has two more constants, `PLAYER_BANS` and `WORLD_SETTINGS`. In a module or
  external plugin compiled against an earlier version, a `switch` expression over `Capability` without a `default`
  throws `MatchException` when it meets one of them. Add a `default` branch and recompile; other code needs no change.
- Known limitation: a connection declares at most 64 capability names, the framework's own first. As of 7.11.0 there
  are six more of those, which leaves 47 names for modules and external plugins that answer panel requests with the
  default switches, and 40 with every switch on (53 and 46 in 7.10.1). Those that no longer fit, the last in
  alphabetical order of their identifiers, have no panel functions, and the log does not say which they are.

As of 7.11.0, the panel can list everyone who ever played on the server, search them by name and open one player's
details: first and last visit, play time, deaths, kills, visits, whether they are an operator and the ban in force.
Previously it only saw the players online. The existing switch `ultipanel.capabilities.monitoring` (default `true`)
covers this, so a server that has it on also answers for offline players; IP addresses and locations are never sent.
With the switch off, the answer is `disabled_by_config` and names it. The server declares the capability
`players:directory` either way. Modules and external plugins need no change.

The first request reads each file in `players/data` of the main world once, on a background thread. Until that is
done the panel is told that the list is incomplete. After that, joins and quits keep it current. Known limits:

- Players are told apart by UUID. On an offline-mode server a new name is a new UUID, so that person is listed twice.
- Player files added or deleted by hand while the server runs show up after a restart, or once that player joins.
- A listing keeps its order while the panel pages through it; someone who joins meanwhile appears when it is reloaded.
- Visits are the finished ones the server counted (`LEAVE_GAME`), plus the current one; a crash loses one.
- Deaths, play time and the other counters of someone who has not joined since Minecraft 1.12 are unknown until they do.
- Paper gives no profile for a banned name that is longer than 16 characters, has a space or is outside printable
  ASCII. Such a ban is still listed, but its `name` is `null` unless the UUID is the offline-mode one of that name.

As of 7.11.0, a linked server also reports how busy it is before the TPS drops: the average and the longest
tick time of the last minute, and how many entities and loaded chunks all worlds have together. They are in the
optional `performance` object of `status` and of the stored minutes behind the panel's 7-day curves. Earlier
versions reported 20 TPS alike for 10 ms and for 48 ms a tick.

- The `hello` declares the new capability `telemetry:performance`, whatever the switches say. There is no new
  configuration key: `ultipanel.capabilities.monitoring` (default `true`) decides whether the values are recorded
  and sent.
- A gateway that does not accept `telemetry:performance` gets none of the new fields, neither in `status` nor in
  the history. The console line about capabilities the cloud did not accept then names it.
- A value the server cannot give is `null`, not 0. Tick times are `null` until the first tick is measured and once
  the server has been paused for a minute, because a paused server ends no ticks. A tick counts when it ends, so a
  freeze shows after it is over.
- Minutes stored before the update have no `performance`. After a downgrade to 7.10.x, `metrics.jsonl` is still
  read in full and the new fields are ignored; no minute is lost.

Neither modules nor external plugins using `UltiToolsAPI.connect(this)` need a change.

As of 7.11.0, the panel console can complete a command as the server console does with Tab. Previously it offered no
suggestions. The existing switch `ultipanel.capabilities.commands` (default `false`) covers this, so a server that lets
the panel run commands also answers its completion requests. With the switch off, the answer is `disabled_by_config` and
names it. The server declares the capability `commands:complete` either way.

Modules and external plugins need no change. Their completers and their `AsyncTabCompleteEvent` and `TabCompleteEvent`
listeners are asked with the same sender that runs panel commands, which has the console's permissions and is not a
`Player`. What to know:

- A command on `ultipanel.commands.blocklist` gets no suggestions and is not suggested, in any spelling the list also
  refuses to run. The command after `execute ... run` or `return run` is checked too. As when running a command, a
  Brigadier redirect such as `tp` for `teleport` has to be listed itself, and suggestions that another plugin supplies
  through an event for the command after `run` are not checked.
- The typed text can hold a password. The framework never writes it to the log, the action log, the command history or
  an error report. When a completer or listener fails, or an answer takes too long, it logs one line at most once a
  minute, with the command or plugin and the exception's type. A failing `@CmdParam(suggest = ...)` method is logged
  each time, as in the game, but with the method's name and the exception's type only. A plugin that logs the text
  itself still does.
- An answer holds at most 100 suggestions of at most 256 characters each. If a completer or listener takes longer than
  2.5 seconds, the panel gets no suggestions. A completer runs on the server thread and cannot be interrupted.
- When a listener handles or cancels `AsyncTabCompleteEvent`, the panel shows only what the event holds, or nothing.
  Paper's own console then still adds Brigadier's suggestions, unless that is switched off in Paper's configuration.

#### New reserved panel message names (7.11)

As of 7.11.0, the 28 message names that panel protocol 2.4.0 adds belong to the framework:

- `files.create`, `files.move`, `files.copy`;
- `command.complete`;
- `server.info`, `server.scan`;
- `players.search`, `players.get`;
- `bans.list`, `bans.add`, `bans.remove`;
- `world.settings.get`, `world.settings.update`, `world.save`;
- each of these names followed by `.result`.

`PanelResponderRegistry#registerResponder` refuses a responder registered under one of these exact names with
`ULTI-7003`. Earlier versions accepted it. The refusal applies to every module and external plugin, whatever its own
name or identifier is. If a module lets the exception escape from `registerSelf()`, the framework logs it and does not
load that module. If an external plugin lets it escape from `onEnable()`, Paper logs it and disables that plugin.
Rename the action, and have the panel side send the new `action`. Other actions under the same prefix keep working.

## 7.10

If your module depends on 7.10.0 behavior, declare at least `api-version: 71000`, not `710`
(see [how levels are numbered](#module-loading-79)).
External plugin developers using `UltiToolsAPI.connect(this)` should document the minimum
UltiTools release separately. Paper's `api-version` does not enforce this floor.

### Additional changes in 7.10.1

This patch only fixes defects and adds no API for modules or plugins to call.

#### Data and storage (7.10.1)

- As of 7.10.1, the log of the SQLite id repair for rows without an id says that nothing was changed only when
  that is certain (#1972). Previously it also said so after the ids were stored but auto-commit could not be
  switched back on. That case now logs a warning, discards the connection and reports the assigned rows as usual.
  If the commit and the rollback both fail, the message says that the ids may already be stored and that the next
  start checks again. This covers tables of modules and of external plugins; no action is needed.
- As of 7.10.1, a write that would store NaN or an infinity throws `DataAccessException` (`ULTI-3007`) before anything
  is stored, on JSON, SQLite and MySQL. The message names the table, the row and the field. This also covers a finite
  number that is too large for a `float` field, and a number inside a mapped list or object. A `BigDecimal` or
  `BigInteger` inside a `Map<String, Object>` or `List<Object>` counts by what the field would read back: `1e400`
  there reads as an infinity, so it is refused, but a `BigDecimal`, `BigInteger`, `Number` or `JsonElement` field
  keeps it. It applies to every write: `insert`, `insertIfAbsent`, `insertAll`, `update` of an entity or of one
  column, `updateIf`, `updateAll` and `modify`. A batch with one such number stores no row. Previously the result
  depended on the storage type. Check a computed number with `Double.isFinite` before writing it, and catch
  `DataAccessException` instead of `IllegalArgumentException`.
- As of 7.10.1, reading a row that already holds an infinity throws `DataAccessException` (`ULTI-3007`) that names the
  table, the row and the field. Correct the value in the database, or replace it with `update(column, value, id)`. If
  two fields of a JSON row have such a value, use `update(entity)` with a complete entity, because a write of one
  column is refused for the other. A finite number that is too large for its `float` field still reads as an infinity,
  but writing that entity back is now refused.
- As of 7.10.1, the exception of a failed SQL statement does not contain the values of the statement. This holds for
  its message, causes, next exceptions and suppressed exceptions, so also for logs and error reports. It contains the
  SQL text with its placeholders and, on MySQL, the SQLState and the error code, on SQLite the name of the result
  code, with the name of the key, column or table where the database gives one in a known form. A missing permission,
  a read-only server and a lost connection have a fixed description or the class of the cause. An error of `getById`,
  `deleteById` or `modify` names the table instead of the id. The standard `java.sql` exception types, SQLState, error
  codes, SQLite result codes, `BatchUpdateException` update counts and `UniqueConstraintException#columns()` are
  unchanged. A driver's own subclass is replaced by its closest standard type, and causes that are not an
  `SQLException` are left out. If MySQL reports errors in a language whose text does not end with the name of the
  index, such as Japanese, `columns()` is empty, as before. To see a refused value, log it where the write is made.
  - Code that searched these messages for text of the database should take the first `SQLException` in the `getCause()`
    chain of the `DataAccessException` and check its `getErrorCode()`. This is the same for single writes, batches and
    reads, on SQLite and MySQL, but the numbers differ: a repeated unique value is 1062 on MySQL, and any violated
    constraint is 19 on SQLite. `DataAccessException#getErrorCode()` is the framework's own code, not this number.
  - On MySQL, `getSQLState()` of the same exception works too. On SQLite it is `null`.
  - The type of that exception is often only `SQLException`. The more specific one, such as
    `SQLIntegrityConstraintViolationException` on MySQL or `org.sqlite.SQLiteException`, is then its
    `getNextException()`, or the `getCause()` of a `BatchUpdateException`.
  - In a test, the message of an exception that is passed to `StorageFaults`' `failWith` or `applyThenFailWith` is left
    out too. Check its SQLState or error code in the same way. The exception is replaced by one of its closest
    `java.sql` type, and the name of its class is only in the message of that one. For `commit()`, the
    `CommitOutcomeUnknownException` still has your own exception, with its message, as its cause.

#### Commands (7.10.1)

- As of 7.10.1, `/upm uninstall <name>` refuses when the name fits more than one installed module, loaded or not
  ([#1958](https://github.com/UltiKits/UltiTools-Reborn/issues/1958)). For example, the loaded module `Amber` has the
  identifier `twin`, and `blue-1.0.jar`, which is not loaded, declares the name `Twin` and the identifier `blue`. Before,
  `/upm uninstall Twin` queued both JARs for deletion. Now nothing is queued, and the reply lists both modules with a
  command for each, here `/upm uninstall Amber` and `/upm uninstall blue`. A module that shares
  every name and identifier has no command; the reply names it and asks you to delete its JAR while the server is stopped.
  JARs that declare one main class are one module. Otherwise the `identify-string` and the name must both agree: a JAR with
  the same name and another identifier, or with the same identifier and another name, is another module. A JAR without an
  identifier still counts as a copy of the only other module with its name, but if two modules share that name, it is kept
  and listed as a file that could not be identified. A loaded module without an identifier does not take a JAR of the same
  name that has one. Two modules that share a name and both lack an identifier cannot be told apart and are removed together,
  as before. Module authors: declare an `identify-string` of your own.
- As of 7.10.1, `/upm uninstall` also finds a module that is not loaded by its identifier, and any module when only the case
  of the name differs. An exact match always comes first. Before, both were reported as not found. The name and the identifier of a
  module now remove the same JARs. The message key `upm.uninstall.refused.ambiguous` is gone; `upm.uninstall.refused.several`,
  `.several_partial` and `.several_no_command` replace it.
- As of 7.10.1, `/upm update <name>` finds a loaded module by the same names as `/upm uninstall`: its runtime name, the name
  its JAR declares or its identifier, ignoring case when nothing matches exactly
  ([#2004](https://github.com/UltiKits/UltiTools-Reborn/issues/2004)). Before, only the exact runtime name worked, and every
  other name was answered with `No updates available.`, as if the module were current. That reply now means that the check
  found nothing newer. If two loaded modules have the same runtime name, the check keeps one result for both, and the other
  module gets `Update check incomplete: could not confirm the latest version of <module>.` An unknown name, a name that fits several loaded modules and a module without an `identify-string`,
  which is never checked, each get their own reply, and nothing is queued. Scripts that look for
  `No updates available.` after a wrong name need the new text.
- As of 7.10.1, `/upm` no longer says that a module runs when it is not loaded
  ([#1988](https://github.com/UltiKits/UltiTools-Reborn/issues/1988)). Queuing the removal of such a module has its own
  reply, `upm.uninstall.queued_not_loaded`, and `/upm pending` and the panel show the version its JAR declares instead of
  `?` or nothing. The reply that a removal was undone, `upm.revoke.done.uninstall`, now only says that the module stays
  installed. If you override these texts, check them; an override of `upm.revoke.done.uninstall` keeps its old wording.
- The `/upm` changes above concern module JARs only, so connected external plugins are not affected.
- As of 7.10.1, a command argument whose `TypeParser` returns `null` is refused with
  `'<value>' is not a valid value.` in the sender's language, and the handler does not run (#1964). This applies
  to commands of modules and connected external plugins. Previously a single argument ended in a
  `NullPointerException`, and an array bound to `<name...>` reached the handler with a `null` element. A parser
  that uses `null` for a failure, as its Javadoc allows, needs no change. A handler that skipped `null` elements
  now does not run if one element is refused; return a marker value from the parser to keep accepting such input.
  Tab completion offers nothing for the arguments after a refused one, as after a `TypeParseException`.
- As of 7.10.1, a quoted argument before the one being completed is one entry, without its quotes, in the
  `String[]` passed to `@CmdParam(suggest = ...)` providers, `TabCompletionContext#getArgs()` and the executor's
  `suggest` hook (#1951). After `/warp share "my home" `, the array is `share`, `my home` and an empty string.
  Previously it was `share`, `"my`, `home"` and an empty string, so later indexes shifted. This applies to
  commands of modules and connected external plugins. Code that strips quotes from an entry needs no change.
  Remove code that joins the pieces of a quoted argument or corrects the index for them.
  - `raw = true` arguments keep their quotes, and the text of a `<name...>` parameter is still split at whitespace.
    A native argument written as several words, such as a `Location`, still takes one entry per word.
  - If the current argument is an open quote and the first request offers no match, the second request still
    splits all arguments at whitespace, as described in [Commands (7.10)](#commands-710).
  - `CommandContext#getRawArgs()`, `getArg` and `getArgCount` are unchanged: they split the typed text at
    whitespace. Use `getParam` for a parsed value.
- As of 7.10.1, a command that a module registers itself with `CommandManager#register` survives a live replacement
  through `PluginManager.register(...)` with a higher version (#1961). Before, the new copy's registration was refused
  with `ULTI-4017` while the old copy still had the label, and the command disappeared when the old copy was unloaded.
  Commands that the framework registers from a scan were not affected.
  - The old copy's commands answer until its unload ends them; the new copy's commands answer from then on. If the
    new copy does not start, the old copy's commands stay as they are. During the start, `getPluginByLabel` still
    returns the old copy for a label of the old copy.
  - A command whose labels, arguments or permission differ from the old version becomes available at the next Paper
    command lifecycle, as before for scanned commands, and logs a warning.
  - As of 7.12.1, you can replace a running module this way with the storage type `json` too. Before, the last changes
    of the old copy could be lost ([Data and storage (7.12.1)](#data-and-storage-7121), #1981).
  - Module authors need no change. External plugins that use `UltiToolsAPI.connect(this)` are not affected.

As of 7.10.1, a `@UsageLimit` lock (`SENDER` or `ALL`) belongs to one command call and stays held
until that call is done. Until then, the next call gets the ordinary lock message instead. The lock
is released when the body returns or throws, when the body is refused or cancelled before it starts,
and when its module or connected external plugin unloads or the server stops. This applies to
modules and connected external plugins without a code change, except for a subclass of
`UsageLockValidator` that already declares one of the two methods named below.

The timeout of `@AsyncCommand` still only sends its notice. The body keeps running and keeps its
lock. **A body that never returns therefore keeps its lock until its module or plugin unloads, the
server restarts, or your code calls `UsageLockValidator#clearPlayerLocks(playerId)`; with `ALL` that
blocks the command for every player.** Give every external call in such a body, such as an HTTP
request or a database query, its own time limit.

As of 7.10.1, an executor that overrides `executeCommand` and passes its own copy of the context to
`super.executeCommand` holds and releases the lock of the call that was validated, even when the
copy names another player or method. Pass on the validation result you received; the lock belongs to
it. If the override runs the command itself instead of calling `super.executeCommand`, or passes
`null` for that result, the framework cannot tell when the call ends, and quitting releases its
lock. The same applies until an override that calls `super.executeCommand` later has called it: if
the player quits in between, the body then runs without the lock.

As of 7.10.1, `UsageLockValidator#savePlayerData`, which the framework calls when a player quits,
keeps the locks described above and releases only the player's others, such as one your code took
with `acquireLock`. `clearPlayerLocks` still releases every lock of the player, including that of a
running body. Remove any quit listener of yours that calls it, unless overlapping bodies are
acceptable. A subclass of `UsageLockValidator` that overrides `onComplete`, `onRefused` or
`releaseLock` must call the `super` method. Otherwise the lock of a call the framework ran stays
held until its module or plugin unloads.

7.10.1 also adds two `public final` methods to `UsageLockValidator` that only the framework calls:
`void holdUntilDone(Object, Object)` and `void releaseLocksOf(Object)`. If a subclass in your module or
external plugin already declares a non-private instance method with the same name, parameters and return
type, that class loaded before but no longer loads once the server runs 7.10.1. The error is
`IncompatibleClassChangeError`. Rename your method and recompile.

As of 7.10.1, `CommandValidator#onRefused` is also called, for each validator that passed, when a
command body was queued but is cancelled before it starts. A validator that undoes something in
`onRefused` needs no change.

As of 7.10.1, a checked exception that a validator throws without declaring it, which Kotlin and
Lombok's `@SneakyThrows` allow, does not keep the remaining validators' `onComplete` or `onRefused`
from running. It is still rethrown unchanged afterwards.

**Known limitation:** if another plugin cancels the tasks UltiTools has queued with Paper, for
example with `Bukkit.getAsyncScheduler().cancelTasks(plugin)` on the UltiTools plugin, the framework is
not told. A command body cancelled that way keeps its lock until its module or plugin unloads.
Cancel only your own plugin's tasks.

#### User interfaces (7.10.1)

- As of 7.10.1, a player who missed a delivery on the death screen receives items again after the respawn (#1950).
  The server removes a dead player's entity about one second after the death. If `UiService#deliver`, `show` or a
  container return was used for the player after that, every later `deliver` reported all items as undelivered and
  `canDeliver` answered `false`, until the player left and joined again. The same happened after the end credits.
  Module authors and external plugin developers need no change.
  - What a delivery on the death screen gives is unchanged. In the first second the items are given, and the player
    still has them after the respawn. Later they are undelivered: keep them and deliver again after the respawn, or
    use `OwedItems`, which does that for you. One case differs: after a failed delivery, a call on the unloading
    thread during the owner's unload now gives the items at once, as it does without an earlier failure. Before, it
    reported them as undelivered.
  - `canDeliver` now answers `false` while the entity is removed, also when no delivery was tried before. Previously
    it could answer `true` although `deliver` then gave nothing. Inside `PlayerRespawnEvent` it still answers for the
    player who is about to return.
  - If a delivery fails immediately before the respawn, others are undelivered too until the framework has reported
    that failure, and `canDeliver` answers `false` until then. This ends within the next tick, but a task that a
    respawn listener submits with `Bukkit.getScheduler().runTask` can still run too early. Submit it with
    `scheduler.entity(player).run`, or handle `undelivered()`.
  - `canDeliver` can also answer `false` for items that are then given: when it is asked on the death screen and the
    player respawns before the delivery runs in the next tick.
  - Documentation correction: `ContainerSpec.Builder#returnDuringQuit` said that a respawn discards the inventory.
    It does not: the inventory is emptied at the death. A dead player's items still go to the undelivered handler.

- As of 7.10.1, a `Player` object kept from before the player left and rejoined no longer receives items or screens
  in place of the new connection. An asynchronous load can end with such an object. Its `isOnline()` is `true`,
  because the server looks the player up by UUID, so `UiService#deliver` could report items as given that went into
  the inventory of the ended connection and were lost. Now `deliver` reports them as undelivered, `canDeliver`
  answers `false` and `show` ends with `DISCONNECTED`. The new connection is not affected. Module authors and external
  plugin developers: after asynchronous work, get the player again with `Bukkit.getPlayer(uuid)`.

- As of 7.10.1, a storage container gives back to each player at most what they put in minus what they took out. This
  applies to a refused commit and to the end of a `RETURN_TO_CONTRIBUTORS` container. Put-ins and take-outs of similar
  items by the same player offset each other in any order.
  - If one player takes baseline items out and another puts similar items in, those restore the baseline and are not
    given back. If the first player puts theirs back as well, the second player's credit returns.
    In the same way, items that one player takes out of another's put-ins and puts back stay credited to the other.
    When a `RETURN_TO_CONTRIBUTORS` container ends, items that restored the baseline go to the undelivered handler under
    the nil UUID, like the rest of the baseline.
  - `ContainerChanges#putInBy()` reports these net amounts, so they can add up to less than `putIn()`. `putIn()`,
    `takenOut()` and `isEmpty()` are unchanged: a change of the layout alone is still written to the store.
  - A commit that answers `UNCHANGED` starts this account again, like one that answers `WRITTEN`.
  - A refused commit still does not take back items that a viewer took out and kept.
  - Module authors and external plugin developers need no change, unless their code expects the amounts of `putInBy()`
    to add up to `putIn()`. A journal of `putInBy()` now holds what the container would give back.

- As of 7.10.1, items that `UiService#deliver` or a container return drops because the inventory is full belong to the
  recipient: no other player can pick them up until they despawn. The framework sets `Item#setOwner` before the item
  spawns, so `ItemSpawnEvent` listeners see the owner and can change it.
  - The owner stays set when the recipient leaves the server. Hoppers, hopper minecarts and mobs that collect items
    ignore it, and the item despawns at the usual time. `Delivery#dropped()` therefore still does not mean that the
    player has the item.
  - Items the server itself drops, for example a cursor item when a screen closes with a full inventory, are unchanged.
  - Module authors and external plugin developers: if another player is meant to pick up the overflow, drop the items
    yourself with `World#dropItemNaturally` instead of delivering them.

#### Configuration (7.10.1)

- As of 7.10.1, a configuration whose missing keys or comments could not be written when it was registered keeps the values
  it read as the baseline of the next reload ([#1959](https://github.com/UltiKits/UltiTools-Reborn/issues/1959)). This
  concerns configurations a module registers itself, directly or by package, after its start-up load; configurations loaded
  during module start-up or by `UltiToolsAPI.connect(this)` already did this. Before, a key the operator then deleted kept
  its old value on reload, and a change the module had made in memory was silently replaced by the file's value. Now the
  deleted key returns to its declared default and the module's change is kept, as the reload merge rule says. A
  configuration registered on its own is now also protected when its missing keys could not be written: nothing is written
  to the file until a reload succeeds, `saveOperatorChange` and the other operator writes are refused with that reason, and
  the stop message says the file could not be written instead of listing its settings as never saved. After that reload,
  `@Scheduled`, `@CmdCD` and `@EnabledBy` values bound to it are updated again. When only its comments could not be
  refreshed, one warning says so and the file is not protected, as before. Nothing to do.
- As of 7.10.1, writing one entry of a map setting records the order the module's map holds
  ([#1980](https://github.com/UltiKits/UltiTools-Reborn/issues/1980)). Before, the record put a new entry last, so a sorted
  map, a hash map, or a `LinkedHashMap` whose entries were written in another order than they were added was reported as
  never saved at server stop although the file was right. A later `putOperatorEntry` or `changeAndSave` with the unchanged
  held object could be refused as changed in place, and a reload after the operator deleted the whole setting did not
  return to its default.
  The file itself is written as before: a new entry goes last and no existing line moves. Reordering a map in memory
  without a write still counts as an unsaved change. Once an entry of that map is written and no other entry is unsaved,
  the new order is no longer reported, as after `save()`, and because no write moves existing lines, the next reload
  returns the map to the file's order. Applies to modules and connected external plugins. Nothing to do.
- As of 7.10.1, a write of one entry of a map with non-text keys, such as `Map<Integer, Integer>`, finds it by the spelling the
  file has at that moment ([#1979](https://github.com/UltiKits/UltiTools-Reborn/issues/1979)). Before, the spelling came
  from the last read, so when the operator had added or respelled a key by hand since (`'07':`), a command removing key `7`
  reported success and the entry came back on reload; writing key `7` added a second spelling; `MUST_BE_PRESENT` did not
  find the entry and `MUST_BE_ABSENT` let the write through. Now `removeOperatorEntry`, `putOperatorEntry` and
  `saveOperatorMapEntry` change or remove the operator's `'07':` line, in the operator's spelling. `save()` follows its usual
  rule on that line: it is written or removed only while it holds the value last read; otherwise it stays and one warning
  names the change as not written. `BigDecimal` keys written with another number of decimals are still not found; see the
  known limits of typed map keys. Applies to modules and connected external plugins. Nothing to do.
- As of 7.10.1, UltiTools' own `config.yml` is changed on the server only. A `files.write` or `files.delete` request
  for that file is answered `path_not_allowed`. The file keeps its bytes, and the remote action log records one
  `DENIED` entry. No setting turns this off.
  - The rule follows the data folder UltiTools really uses and the file a request really reaches: a linked folder,
    `config.yml` being a link itself, a hard link under another name and a different letter case are all recognised.
  - It also covers every file beside it whose name starts with `config.yml.`, such as a backup. A `config.update` for
    a registered module configuration that leads to this file is refused too.
  - A write through any symbolic link that leads to the file is refused. A delete is refused for the symbolic links
    UltiTools itself passes on its way to the file. Any other symbolic link to it can still be deleted: only the link
    is removed, and the configuration stays as it was.
  - Reading and listing the file are unchanged, and so is every other plugin's or module's configuration,
    including one named `config.yml`.
  - **Operators:** edit `plugins/UltiTools/config.yml` on the server, then run `/ul reload` or restart. Some settings
    take effect only after a restart.
  - **Module authors and external plugin developers:** nothing to do.
  - Known limitation: this rule needs a filesystem that reports a stable file identity. On a filesystem that does not,
    keep `ultipanel.capabilities.file-write` and `ultipanel.capabilities.file-delete` off.
  - Known limitation: while UltiTools' `config.yml` cannot be examined, because it is a looping symbolic link or its
    folder is not accessible, `files.write` and `config.update` for every other existing file are refused as well, and
    so is `files.delete` except for symbolic links. The answer still names UltiTools' `config.yml`. Repair the link or
    the folder's permissions on the server.

#### Module loading (7.10.1)

- As of 7.10.1, a class that does not match the installed UltiTools-API is no longer reported as `built against an
  older UltiTools-API version`, because the failure does not show which side is older (#1989). The startup scan
  summary (`ULTI-6017`, modules and external plugins) and the refusal of a module's main class (`ULTI-6011`) now say
  `not compatible with the installed UltiTools-API version`, name the missing class or member, and say what to do
  for a JAR built for a newer version and for an older one. A module that declares a higher `api-version` than the
  installed one is still told that it requires a newer UltiTools-API. What is skipped or refused is unchanged.
  Update log filters that match the old text.
- As of 7.10.1, a `plugin.yml` that breaks the YAML parser affects only its own module
  ([#1990](https://github.com/UltiKits/UltiTools-Reborn/issues/1990)). It happens when the file has an empty key
  (`'': value`) or an anchor that refers to itself (`extra: &self {again: *self}`), under any key. Before, one JAR with
  such an anchor kept UltiTools, every module and every plugin that depends on UltiTools from starting, and the log did
  not name the JAR; a JAR with either mistake in the modules folder made `/upm uninstall` fail for every module. Now the
  module is refused, an `ULTI-6006` line names its JAR, the other modules load, and `/upm uninstall` lists the JAR as a
  file it could not identify. A list that contains itself was accepted under a key UltiTools does not read as text; it is now
  refused too. Module authors: remove the empty key or the anchor and rebuild. Other descriptors are read as before.
- As of 7.10.1, a module that code registers directly and whose `plugin.yml` is malformed is refused with a message that
  names the module class, the JAR and the mistake. Before, invalid YAML was reported as a missing `name:` key.
- As of 7.10.1, `UltiToolsAPI.connect(this)` succeeds for an external plugin whose descriptor Paper accepts but the YAML
  parser of UltiTools does not, for the two reasons above. Before, the connection failed if the plugin bundled a
  `messages/<locale>.yml` file, and an anchor that refers to itself made it fail without one. Now the log
  names the plugin and the mistake, the bundled messages use English as their source language, and the
  `softdepend` list is not used when UltiTools explains a class it could not load.
  External plugin developers: remove the empty key or the anchor to use both again.

#### Start-up (7.10.1)

- As of 7.10.1, UltiTools does not start when `plugins/UltiTools/config.yml` exists but the server cannot read
  settings from it (#2008). That is the case when the file is not valid YAML, does not contain `key: value` settings
  (for example because it was saved as UTF-16), is empty (0 bytes), cannot be opened, is a directory, or is a link whose target does not exist. Previously UltiTools started on
  its default settings, so a server configured for MySQL started on an empty SQLite store and wrote new data there.
  Now UltiTools disables itself before it loads modules, as it does when the
  [configured store cannot be used](#data-and-storage-710). The console names the file and, for invalid YAML, the
  line and column, in English and Chinese. Unlike the server's own message, it does not quote the file.
  - Server owners: fix the file or restore it from a backup, then restart. UltiTools does not change it. For the
    default settings, delete the file and restart: a missing file is still created from the defaults. Bytes that are
    not UTF-8 in a comment still do not stop the start.
  - `/ul reload` with such a file keeps the settings UltiTools is running with and reports the same position. Modules
    and external plugins are still reloaded. Previously every framework setting changed to its default.
  - A file of 0 bytes is what a full disk or a power loss can leave behind, so it stops the start too. Previously the
    first start with such a file added the missing panel keys to it. A `config.yml` with only comments or blank lines
    still starts on the defaults, and UltiTools no longer adds the panel keys to it.
  - Module authors and external plugin developers need no code change. What happens to a module, a module update and
    an external plugin at a refused start is described for #2002 in the same section. One difference: here
    `UltiTools.getInstance()` already returns `null` in the `onLoad()` of a plugin that loads after UltiTools. With a
    store that cannot be used it still returns the instance there. In `onEnable()` it is `null` in both cases.

#### Services and helpers (7.10.1)

As of 7.10.1, `EconomyUtils.deposit`, `withdraw` and `transfer` accept finite amounts greater than zero. For every
other amount they return `false`, and nothing is passed to the economy plugin. `getBalance` and `has` are unchanged.
This applies equally to module authors and connected external plugins. No code change is needed if you check the
returned value.

As of 7.10.1, the framework's email service sends over SSL or STARTTLS only when the server's certificate comes from a
trusted issuer and is valid for the name in `email.smtp.host`. Otherwise sending and `testConnection()` return
`false`. If only the name does not match, `getLastError()` and the log name the setting. This affects server owners
who configured an IP address, or an alias that the certificate does not cover. Set `email.smtp.host` to a DNS name
that the certificate covers, then restart the server; [as of 7.12.1](#services-and-helpers-7121) `/ul reload` is
enough. An IP address
listed in the certificate's alternative names is not accepted. Module authors and connected external plugins that use
`EmailService` need no code change. A replacement `EmailService` implementation is not affected.

#### Test kit (7.10.1)

- As of 7.10.1, a player who leaves the server of an `@UltiToolsTest` takes the waiting entity tasks along, as on
  Paper (#1965). Previously MockBukkit kept them. A task of a living player still ran when it was due, and a
  repeating task or one submitted with `WhenUnavailable.DEFER` waited forever if the player had left while dead. Now
  every waiting task ends `RETIRED` without running, `runOrElse` reports `ENTITY_UNAVAILABLE`,
  `PendingTasks.isPending` is `false`, and new tasks for the player are refused until the player joins again. This
  applies to `disconnect()`, kicks, bans, refused joins and `ServerMock.setPlayers`, and also to tasks submitted to
  Paper's `player.getScheduler()` directly.
  - Module authors and external plugin developers: a test that expected such a task to run after the quit now fails,
    as the code would on a server. Otherwise no action is needed.
  - Only players created by `ServerMock.addPlayer()`, `addPlayer(String)` and `setPlayers(int)` are covered. A
    `PlayerMock` that the test constructs itself, or that `OfflinePlayerMock.join` creates, keeps MockBukkit's behavior.
    So does a player removed by calling `getPlayerList().clearOnlinePlayers()` directly.
  - In the callback of a task that a quit or kick ended, `player.isOnline()` is `false` in an in-process test. On a
    server it is still `true`, although the player's data has already been saved. Do not decide there by `isOnline()`
    whether to give an item: on a server the item would be lost.

### Data and storage (7.10)

- As of 7.10.0, UltiTools does not start when the store in `datasource.type` cannot be used (#2002). That is the
  case when MySQL cannot be reached or refuses the login, when `mysql.enable` is `false`, and when the type is
  unknown or written in different letter case. Previously the server started on the `json` store, which does not
  contain the data of the configured store. Now UltiTools disables itself before it loads modules and logs the
  reason. Paper keeps running, but the features of modules and plugins that depend on UltiTools, including login
  protection, are not in effect.
  - Server owners: fix `config.yml` or the database and restart. To keep the previous behavior, add
    `allow-json-fallback: true` under `datasource`. A `config.yml` without the key counts as `false`. What is
    written to `json` is not merged into the configured store later.
  - MySQL is tried three times, about one second apart. Each attempt ends after `mysql.connectionTimeout` plus two
    seconds, so the default settings give up within about 17 seconds. A higher `mysql.connectionTimeout`, such as
    the 30000 of configurations written before 7.7.2, extends each attempt; `0` removes the limit.
  - Module authors need no change. The module is not loaded. A module update or new install that was applied at
    such a start is rolled back at the next one, so run `/upm update` or `/upm install` again.
  - External plugins: Paper still enables a plugin with `depend: [UltiTools]`, but it closes the class loader of the
    disabled UltiTools. A first use of `UltiToolsAPI` in `onEnable()` then throws `NoClassDefFoundError`. If the
    class was already in use, `connect` throws `IllegalStateException`. Do not catch either to continue without
    storage.
  - An invalid `mysql.*` value, such as a `connectionTimeout` of 100, no longer stops startup when another store is
    selected. It is logged as a failed MySQL connection.
- As of 7.10.0, `DataOperator#insertIfAbsent(entity)` stores a row unless its id is already stored (#1845).
  Its `InsertResult` says `CREATED` or `EXISTED`, or `UNKNOWN` when the MySQL connection was lost before the
  answer arrived. After `UNKNOWN`, `created()` is `false` and `row()` throws, so read the row again before acting
  on it. `insert` is unchanged: for an existing id it still throws on SQLite and MySQL and does nothing on JSON.
- As of 7.10.0, `DataOperator#updateCounted(column, value, id)` and `DataOperator#deleteById(id)` report whether
  a row was written or removed (#1843). `update(column, value, id)` and `delById` still return nothing.
  Third-party `DataOperator` implementations keep working. They inherit defaults that check separately whether
  the row exists, so concurrent writes can be miscounted. Override both methods to report the backend's own count, and implement
  `insertIfAbsent`, whose default throws `UnsupportedOperationException`.
- As of 7.10.0, `DataOperator#modify(id, change)` reads a row, lets `change` edit it, and writes it only
  if no other writer changed a mapped column in between (#1844). Previously module authors and external
  plugin developers wrote that loop with `updateIf` and listed every column as a condition. Existing
  methods are unchanged. The function can run more than once, so do not send messages or move items in it.
  A third-party `DataOperator` that does not override the method throws `UnsupportedOperationException`.
  - A table with a mapped MySQL `FLOAT` column is refused with a `DataAccessException`, because a stored
    `FLOAT` does not reliably equal the value read from it. Change the column to `DOUBLE` or `DECIMAL`.
  - Inside a transaction there is one attempt. `CONTENDED` is a result, not an exception, so a transaction
    that then returns normally still commits what it wrote before. To start over, throw an exception so that
    the transaction rolls back, and then run all of it again. On SQLite that result can also come from another
    connection that has written a different row since the transaction's first read, or is writing one now.
    `writeTransaction(...)` prevents this, because it holds the write lock from the start.
- As of 7.10.0, `DataOperator#writeTransaction(...)` runs an action that reads first and writes later, for
  module authors and external plugin developers (#1848). On SQLite it takes the write lock before the action
  starts. In an ordinary `transaction(...)` the first write after a read fails at once if another connection
  wrote in between or holds the write lock. `transaction(...)` and `@Transactional` are unchanged. A
  third-party `DataOperator` that does not override the method throws `UnsupportedOperationException`.
  - On SQLite, writes outside a transaction and other `writeTransaction(...)` calls on the same database file
    wait until the action ends, 3 seconds by default, and then fail. An ordinary `transaction(...)` or
    `@Transactional` method that has already read something does not wait. Its first write fails at once, so
    use `writeTransaction(...)` there too. Keep the action short, and call the method from a worker thread.
  - On MySQL nothing is locked at the start. Another thread or server can change a row between the action's
    read and its write. Make that write conditional with `updateIf` or `modify`. If the result is `false` or
    `CONTENDED`, leave the action and run all of it again in a new transaction. Throw if it has already
    written something.
  - Inside a transaction begun by `transaction(...)` or `@Transactional` the call throws
    `IllegalStateException` on every backend. Begin the outermost transaction with `writeTransaction(...)`.
- As of 7.10.0, a failed SQLite or MySQL commit throws `CommitOutcomeUnknownException` (#1847). Previously it
  threw a plain `DataAccessException`, like other transaction failures. The new class extends it and keeps
  the error code `TRANSACTION_FAILED` and the message, so existing `catch` blocks work unchanged. Only code
  that compares the exact class needs a change. The writes may be stored: read the data again, or repeat
  the work under an id that `insertIfAbsent` stores in the same transaction.
  - Any other exception does not mean "not written". A single write outside a transaction that loses its
    connection still throws a plain `DataAccessException`, although the database may have stored the row.
  - A failed JSON commit is unchanged: it throws a plain `DataAccessException` and stores nothing.
- As of 7.10.0, `@Unique({"player_uuid", "blocked_uuid"})` on a `@Table` class allows one row for each combination
  of those columns on SQLite, MySQL and JSON (#1846). It is experimental. Entities without it are unchanged.
  - If stored rows already repeat a combination, the module that declares it does not load. For an external
    plugin, `UltiToolsAPI.connect(this)` throws. No row is changed. The error lists up to 20 of the rows by value
    and id, and how many there are. Back up the data, repair those rows and start the server again. The same
    happens if the database cannot create the unique index for another reason. Other modules still load.
  - Rows with `null` in one of the columns are not compared. JSON compares exact characters. SQLite and MySQL
    follow the column's collation. By default `Bob` and `BOB` are different on SQLite and the same on MySQL.
    A `double` in a default SQLite column keeps 15 significant digits, so declare `type = "DOUBLE"` for it.
  - A MySQL index holds up to 3072 bytes: three default `VARCHAR(255)` columns, but not four. `TEXT`, `BLOB` and
    `JSON` columns cannot be used on MySQL.
  - `UNIQUE` in `@Column(type = ...)` still works for one column, but JSON ignores it, and it applies only when
    the table is created or MySQL adds the column.
  - Removing the annotation leaves the index in the database. Drop it yourself if the rule no longer applies.
- As of 7.10.0, a write that repeats a unique value on SQLite or MySQL throws `UniqueConstraintException` (#1846).
  This includes `insert` with an id that is already stored, and columns declared `UNIQUE` in their type. It extends
  `DataAccessException` and keeps the error code, so existing `catch` blocks still work. The start of the message
  is unchanged, and it now also says which columns are repeated. On JSON only `@Unique` columns throw it.

As of 7.10.0, `DataOperator#forEachBatch(size, action)` goes through a whole table in batches ordered by
primary key (#1849). Previously `page` had no fixed order and could miss or repeat rows while the table
changed, and `getAll` loaded everything at once. Both are unchanged. The walk is not a consistent snapshot:
a row that exists for the whole call is visited exactly once, and a row inserted or deleted meanwhile may or
may not be visited. On SQLite the call throws `DataAccessException` before the first batch if a row has no
id. Module authors and connected external plugins can use it on their own operators. Third-party operators
that do not override it load the table once with `getAll()`.

As of 7.10.0, opening a MySQL operator logs one warning for each existing column that is narrower than its
`@Column` type, for example `TEXT` where the entity declares `LONGTEXT` (#1850). Previously the difference
appeared only when a large value was refused. The warning contains the exact `ALTER TABLE` statement, which
UltiTools never runs: it can lock a large table for a long time and cannot be undone. Stop the server and back up
the table. The statement replaces the character set, collation, default and nullability of the existing column, so
compare them with `SHOW CREATE TABLE` and add what you want to keep. `UNIQUE` is left out, because the existing
index stays. Only a declared type that holds everything the column can hold, and more, is reported. Changes such
as `INT` to `VARCHAR` or `VARBINARY` to `BINARY` are not. SQLite and JSON do not enforce declared lengths and never warn.

As of 7.10.0, when MySQL refuses a value as too long (1406) or out of range (1264), the message of the
`DataAccessException` from an insert, update or `modify` names the column and the table. The exception type, error
code and cause are unchanged. Code that compares the whole message must accept the longer text.

- As of 7.10.0, a component can inject `PlayerDataService` to keep one stored row per online player in memory
  (#1851). Previously module authors and external plugin developers loaded the row themselves on join, off the
  server thread, and removed it on quit. `@PlayerCache` is unchanged and still loads nothing. To move a cache
  over, call `players.of(Entity.class)` in the component's constructor and replace writes with `change(...)`.
  The row's id must be the player's UUID as text; a table with other ids shows every player as having no row.
  - Check `PlayerRow#isLoaded()` before you treat an empty `row()` as a player without data. The row may still
    be loading, or storage may have failed.
  - Changes are stored when they are made. `change` throws `RejectedExecutionException` from `@PreDestroy` and
    `unregisterSelf()`, so do not save there. `@PreDestroy` starts after waiting up to 10 seconds for changes
    that were called before. A server stop waits up to 10 seconds for each module or plugin, one after another.
    A task that a `Scheduler.serial(name)` queue accepted before the unload can still call `change`. The queues
    are closed by then, so work that is submitted to one when such a change completes is refused. Do that work
    in the queued task itself, which can wait for its change.
  - In 7.10, `change` also throws in a `runOrElse` callback that receives `OWNER_UNLOADED`, and in what depends on an
    `EconomyUtils.purchase` that the unload ends. To give back something that a change took, call
    `DataOperator.modify` there, on an operator you got before the unload. As of 7.11.0, `change` works there; see
    [Data and storage (7.11)](#data-and-storage-711).
  - The copy is dropped at `MONITOR` priority of `PlayerQuitEvent`. Read it in a listener of a lower priority.
  - The copy does not see writes by another server until the row is loaded again. `change` starts from the
    stored row, so it does not write such an old copy back.
  - As of 7.12.1, you can replace a running module through `PluginManager#register` with a copy from another class
    loader with the storage type `json` too ([Data and storage (7.12.1)](#data-and-storage-7121)). In earlier versions
    the new copy could miss the last changes of the old one and overwrite them (#1981), also with `getDataOperator`;
    restart the server instead on those versions. Updates installed through `/upm` take effect at a restart and were
    never affected.

### Commands (7.10)

As of 7.10.0, a second command class that declares a root label already used by the same module or
connected plugin is refused with `ULTI-4017`, which names both classes (#1829). Previously the class
registered last replaced the earlier one without a message. The first one registered now keeps the
root: commands that a module registers in `registerSelf()` come first, then scanned commands in
bean-name order, with annotated executors before `BrigadierCommand` beans. If a class stops
answering after the upgrade, move the `@CmdMapping` methods of both classes into one, or give one of
them another root.

As of 7.10.0, an alias that another UltiTools command already uses is dropped with a `ULTI-4017`
warning that names both sides, and the rest of the command is registered (#1837). Previously a taken
alias refused the whole command if the other command belonged to another module or plugin. The
command registered first keeps the alias, so load order can decide. Inside one module or plugin, a
root label still wins over an alias. A root label that another module or plugin uses as a root or an
alias is refused as before. If the module or plugin that holds the alias is unloaded while the server
runs, restart the server to give the alias to the other command; `/minecraft:reload` does not bring
it back. To keep a spelling whatever else is installed, choose an alias that is unlikely to be taken.

As of 7.10.0, two console messages at INFO level explain missing or changed commands (#1837). When
the server first builds its commands, one line names the scanned executors marked
`manualRegister = true` that were never registered. A connected plugin cannot register such an
executor, so remove the flag there. Each time the server builds its commands, one line per label
names a module or plugin command that replaces a vanilla command, which stays available with the
`minecraft:` prefix. Nothing needs to change if either is intended.

As of 7.10.0, completion of a single `String`, an enum, a `World` read by name (`byName = true`), or an
argument parsed by a `TypeParser`, whether a component or registered, writes a suggested value as one quoted
argument when the value contains whitespace or starts with a double quote (#1834). This applies to
`@CmdParam(suggest = ...)` providers, the executor's `suggest` hook and `TypeParser#suggestions`, for modules
and connected external plugins. Previously, accepting `my shop` inserted two arguments, and typing `my` did
not find a value returned as `"my shop"`.

- Return plain values. A value that is already one complete quoted string is offered as returned, so
  existing workarounds keep working.
- While the sender types inside an open quote, a provider first receives the value without the quote as
  the current argument, for example `my sh`; previously it received the last word after a space. If that
  offers no match, the provider is called a second time with the same input as in earlier versions: split at
  whitespace, with the quote. After `"my sh` the current argument is then `sh`, and only
  `TabCompletionContext#getPartialArg()` holds the whole text. A provider that quotes and filters values
  itself therefore still offers nothing after the first space; return plain values instead.
- If one suggestion was meant to fill several arguments, bind the remaining text to `<name...>` instead.
- `raw = true` and `<name...>` parameters, other argument types and hints shown when `suggest` names no
  method stay unquoted.
- In 7.10.0, the `String[]` passed to providers and the hook splits earlier quoted arguments at whitespace, so
  an index into it shifts after such an argument. 7.10.1 fixes this; see [Commands (7.10.1)](#commands-7101).
- **Known limitation:** Paper's console dispatch and the panel collapse repeated whitespace inside the quotes
  before the command is parsed.

- As of 7.10.0, a mapping format can end in an optional parameter, such as `<amount> [currency]`. Before, a bracketed parameter was refused with `ULTI-4012`. The method now runs with or without that argument and receives `null` when it is omitted. The parameter must be last and cannot be primitive or greedy, and no other mapping may use a literal at that position. A bracketed word without a matching `@CmdParam` stays a literal. If a format uses `[name]` or `[name...]` as a literal and also has a `<name>` parameter, rename the literal; registration now refuses that format.
- As of 7.10.0, `@CmdParam(value = "world", byName = true) World world` accepts the name of a loaded world, ignoring case, or its key. Before, a `World` parameter accepted only a resource key; that remains the default. An unknown world gets one framework reply (`command.error.world_not_found`). The option is refused on any other type, including `World[]`. Classes that implement the `CmdParam` interface directly must add `byName()` to recompile; annotation uses need no change.
- Known limitation: on UltiTools before 7.10.0, a module or external plugin that uses `byName = true` still loads, but the option is ignored and the argument is read as a key. A format with an optional parameter is refused there with `ULTI-4012`.
- As of 7.10.0, a `@CmdParam` of any enum type is accepted if neither Paper nor a `TypeParser` serves that type. Before, registering such a command failed with `ULTI-4015`. The input is a constant name, ignoring case; constants that differ only in case are matched exactly first. Tab completion offers the names in lower case. A refusal lists the accepted values, at most 20 of them. The constant names become command syntax, so renaming a constant changes the command. To leave out some constants, for example `World.Environment.CUSTOM`, supply a `TypeParser` for the enum. `GameMode` and `Material` keep their Paper mappings, and an existing `TypeParser` for an enum still applies.
- As of 7.10.0, a `TypeParser` that is a component of a module, or of an external plugin connected with a scan package, serves the annotation commands of that owner without registration, and no other owner. Such a component may already exist, because the class also registers itself in `TypeParserRegistry`. It now comes before the registry's parsers for the same declared type in its owner's commands, whatever the priorities. A registered parser for the exact parameter type still comes before a component that only supports a supertype. Before, the parser with the highest priority on the whole server applied. If you want the shared parser instead, do not make your own parser a component. Commands of other owners still use the registry as before.
- As of 7.10.0, a command bound again without a new Paper commands event, for example after an external plugin disconnects and connects, reads its arguments with the parser of the new connection. Before, it kept calling the parser registered first, with that parser's old dependencies. Arrays declared with `<name...>` now use the parser found when the command was registered, as single arguments already did; before, they looked it up in the registry on every call.
- As of 7.10.0, a `TypeParser` can throw `TypeParseException.localized(text)` to answer in the sender's language. The existing constructors with a plain message behave as before.
- As of 7.10.0, a `TypeParser` can override the new default method `suggestions(CommandSender)` to offer tab completion. UltiTools before 7.10.0 never calls it, so such a parser still parses there but offers nothing.
- `TypeParser.parse` and `TypeParser.suggestions` run on the server thread, before cooldowns, usage limits and custom validators, and possibly more than once for one input. Only read values already in memory.

- As of 7.10.0, `@CmdConfirm` makes the sender confirm before a mapping runs (#1839). A player answers a
  dialog; the server console, remote console and panel repeat the same command in time, in a later server
  tick; every other sender, such as a command block, is refused. Mappings without the annotation are unchanged. If you replace your own
  "repeat the command" step with it, keep the method's own checks, because the state can change before the
  sender confirms. UltiTools 7.9 and earlier ignore the annotation and run the command without asking, so
  module authors must declare `api-version: 71000`, and external plugin developers must refuse to register such
  commands on an older UltiTools.
- As of 7.10.0, `ConfiguredCommands` runs the command lines of a configuration list as the console on the next tick
  and reports each one that did not run. It refuses placeholder values that could change the command, such as a player
  name `@a`. Module authors and external plugin developers pass their own `Scheduler`. The framework does not log the
  report, so log `notRun()` yourself. A loop of your own around `Bukkit.dispatchCommand` can stay.

As of 7.10.0, `/upm uninstall <name>` also refuses when the name selects a module whose JAR is in the
modules folder but which is not loaded, and matches another module that is waiting to be installed or
still downloading. For example, `blue-1.0.jar` declares the name `Twin` and is not loaded, and an install
with the identifier `twin` is pending. Previously, the command queued the JAR for removal without
mentioning the install. If the JAR declared no `identify-string`, it cancelled an install of the same name
instead. Now it changes nothing, lists the module, its JARs and the installs, and gives the commands:
revoke the listed installs with `/upm revoke`, then repeat the uninstall. The module's own pending install,
one with the same identifier, is still cancelled as before. Code does not need to change. This concerns
module JARs only, so connected external plugins are not affected.

As of 7.10.0, commands of modules and connected external plugins can declare a `java.time.Duration`
parameter. It reads one token such as `1d12h30m`: lower-case `w`, `d`, `h`, `m` (minutes) and `s`,
each at most once and largest first. A number without a unit, any other text, or a length above half
of `Long.MAX_VALUE` milliseconds is refused with an explanation, and the method does not run.
Previously such a parameter was refused at registration unless a `TypeParser<Duration>` was registered.
A parser for `Duration`, either registered or a component of the owner, still takes precedence and no
change is needed. The parser registry is shared, so a parser that one module registers for `Duration` also
applies to other modules' commands registered after it. A parser component serves only its owner's commands.

- As of 7.10.0, the help text of `/ul` has one more line, for `/ul owed list` (#1877). Update exact-match checks of
  the message `ul.help`, and add the line to a message override if you want to keep the help complete.

As of 7.10.0, `BaseCommandExecutor#handleHelp` has a default body, so module authors and external plugin
developers can leave it out (#1836). It lists each `@CmdMapping` the sender may use, ordered by format, with the
text of the new optional `@CmdMapping(description = "<namespace>:<path>")` message key. Previously the method was
abstract and every executor wrote its own help. An executor that overrides `handleHelp` is unchanged. To switch,
delete the override and add descriptions; keep it if you need grouping or pages. UltiTools 7.9 and earlier ignore
`description` and throw `AbstractMethodError` when help is requested from an executor without `handleHelp`, so
module authors who remove it must declare `api-version: 71000`, and external plugin developers must require
UltiTools 7.10.0. A class that implements the `CmdMapping` interface directly must add `description()` to recompile.

### User interfaces (7.10)

As of 7.10.0, `PagedGrid` spreads a list over the pages of one chest grid, with optional previous and next
buttons and a page indicator. Previously authors kept the page number and sliced the list themselves; that
code keeps working and nothing existing changes. `PagedGrid.page(n)` returns an ordinary `Grid`, so module
authors and external plugin developers show it with their own `UiService`. Pages are numbered from 1. The list
is copied: to show changed data, build a new `PagedGrid` and pass
`page(PagedGrid.pageOf(session.current()))` to `GridSession.update`, all in one task of
`scheduler.entity(player)` or in a click action. On another thread a page turn can fall in between and bring
the old list back. The removed `BasePaginationPage` does not return. A `DeclarativeGui` still pages with
`State` and `GridView`.

As of 7.10.0, a `UiSession` tells the cases behind `CloseReason.INTERRUPTED` apart. `wasShown()` says whether
the server ever opened the screen, and `closeCause()` names a death, a world change, another inventory, a
plugin's `closeInventory()` or a refused open. Previously these cases looked the same. `CloseReason` has no new
constants and `UiResult.Closed` has no new component, so existing `switch` branches, record patterns and
equality checks keep working. Module authors and external plugin developers need no code change.

As of 7.10.0, `GridClick.arrivedAtNanos()` gives the time the server handled a click, and one `ClickThrottle`
can limit a player's clicks across several screens. The chest backend's own 250 ms check on repeated left
clicks is unchanged. Code that measured clicks with the time its action ran can use the arrival time instead.

- As of 7.10.0, `Arg.duration(name, value)` shows a `java.time.Duration` in the viewer's language, such as
  `1 day 12 hours 30 minutes`. The sealed `Arg` interface has a new subtype, `Arg.Span`. Code that
  switches over `Arg` without a `default` branch no longer compiles, and an already compiled switch
  throws `MatchException` when it meets the new subtype; add a `default` branch. `Arg.of` still turns
  a `Duration` into its ISO form, such as `PT36H`.

As of 7.10.0, a `TextInput` accepts a `maxLength` of up to 8192; previously the limit was 256. Existing forms
keep their limits and their appearance. `TextInput.MAX_LENGTH` changes with it and is a compile-time constant:
code that passes it to `maxLength` keeps 256 until it is recompiled and then allows 8192. If your storage holds
less, pass your own number. When a form has an input above 256, `Form.Builder#build()` throws an
`IllegalArgumentException` if its text inputs together allow more than 8192, because the server disconnects a
player who submits an oversized form. If a form with another text input uses `TextInput.MAX_LENGTH`, write a
number instead before you recompile: 8192 plus the other input is over the combined limit, so `build()` throws.
This applies to module authors and external plugin developers.

As of 7.10.0, `UiService` has the methods `canDeliver` and `owns`. Your own implementation of `UiService`, for
example a test double, still compiles and loads; there both methods throw `UnsupportedOperationException` until
you implement them.

- As of 7.10.0, `UiService.container(key, loader)` returns the one live container for a key, or loads one if there is
  none. A request made while the previous container for the key is saving waits until that container has ended before the
  loader runs. If the save timed out and the store has still not answered, the request fails with
  `CommitPendingException`; the key opens again once the store answers. `UiService.findContainer(key)` only looks. Keys
  are private to one module copy or one connected external plugin. Before, authors kept their own registry;
  `UiService.container(spec)` is unchanged and creates a container without a key (#1872). Known limitation: if a store
  never completes a timed-out write, its key stays closed until the owner unloads. Give each write its own limit.
- As of 7.10.0, `show(...)` and `GridSession.update(...)` on the server thread count the viewer at once, before the
  screen opens or redraws. `SlotContainer.isViewed()` is then already true, and another viewer's close in the same tick
  no longer ends the container under a screen that is about to open. Before, that screen showed empty slots. A session
  that ends without opening stops counting and does not end a container that was never shown. If your code reads
  `isViewed()` between `show` and the first tick, expect `true`.
- As of 7.10.0, `ContainerSpec.Builder.returnDuringQuit(true)` returns a quitting player's items inside
  `PlayerQuitEvent`, before the server saves the player. It is off by default and accepted only with
  `RETURN_TO_CONTRIBUTORS`. The player's sessions that show the container then end at `LOWEST` priority instead of
  after the event. Keep the undelivered handler: it still gets what does not fit and everything owed to a dead player.
  Without the option, all of it goes to the handler, as before (#1874).

As of 7.10.0, `GridSession.ask(question, options)` shows a form, choice, confirmation or notice from an open grid
and brings the grid back when the question ends. Previously `UiService.show` was the only way to show one, and it
ended the grid with `REPLACED`; that is unchanged for `show`. While the question is open the grid's session stays
open, so bound `SlotContainer`s keep their items and `endWhenUnviewed(true)` does not end them. The grid does not
come back after a death, a world change or another inventory: both sessions then end with `INTERRUPTED`. It also
ends with `INTERRUPTED` if its return is refused. Close the grid before opening an inventory of another plugin from
the question's result, or the returning grid covers it. Module authors and external plugin developers can replace
their own reopening code with it. Existing code needs no change.

### Configuration (7.10)

As of 7.10.0, a reload that skips or replaces a configuration value reports it (#1855). This happens
when a value cannot be read, or when a `@NotEmpty` list, set or map is empty, so the declared default
runs in memory or the entry is skipped. Previously `/ul reload <name>` answered that the module or
connected external plugin had been reloaded, and only the server log named the problem. Now the reply
is `reloaded partially; not reloaded:` followed by the file, the key and the reason, for at most ten
problems per file, and `ReloadReport#isPartial()` returns `true`. The values used and the file are
unchanged. Operators should correct the named value. If your code or script treats a partial report
as a failed reload, read `getPartialReasons()` first.

As of 7.10.0, `@Range`, `@Size` and `@Pattern` accept `onViolation = OnViolation.USE_DEFAULT` (#1855).
A load or reload then replaces a violating value in the file with the field's declared default in
memory, logs one warning and lists it in the reload report. The file is not changed. Without the
attribute a violation still refuses the load or reload, so existing modules and external plugins
behave as before. A panel edit that violates is refused either way. The declared default must exist
and satisfy the field's constraints, or the configuration class is refused at load. Keep `REFUSE`
for money and permissions, where running on another value can do more harm than not loading.

While the default stands in for an invalid value on such a setting, the running value cannot be
written over it. `saveOperatorChange`, `saveOperatorMapEntry`, `changeAndSave`, `putOperatorEntry` and
`removeOperatorEntry` throw `ConfigWriteRefusedException`, whose reason names the key, and `save()` leaves the setting out and logs that. Show the reason in your
command: the operator corrects the file and reloads, or sets the whole setting to a valid value in
the panel. A setting without `USE_DEFAULT` is written as before, including one whose value could not
be read or whose `@NotEmpty` container is empty. As of 7.12.2, a setting that holds single entries that could not be
read is refused; see [Configuration (7.12.2)](#configuration-7122).

Known limitation: the fallback applies to what the file holds, not to the result of merging it with
unsaved changes. If the file holds a valid map and your code added entries in memory that exceed its
`@Size`, the reload is refused, with or without `USE_DEFAULT`. Save or drop the entries, then reload.

As of 7.10.0, a configuration class can override `check(ConfigProblems)` to compare its settings after
a load, a reload or a panel edit (#1855). `refuse` has the outcome of a violated constraint, and `warn`
accepts the values and lists the text in the reload report. `save()`, `saveOperatorChange` and
`saveOperatorMapEntry` do not run it; `changeAndSave`, `putOperatorEntry` and `removeOperatorEntry` do. Do not change fields in `check`: a later `save()` may write such
a change to the file. When one panel edit changes several settings, they are now judged together, so a
combination that is only valid as a whole is accepted, and one that is only invalid as a whole is
refused before the file is written. The edit is judged with the running values. If the file changed
since it was last read, a panel edit of a class that overrides `check` is therefore refused until the
configuration is reloaded, and so are those three methods, with `ConfigWriteRefusedException`; other
classes accept such an edit as before. The server log now names the
full reason when a panel edit is refused by validation; the panel still shows only the kind of rule.

- As of 7.10.0, singleton beans of modules and connected external plugins can declare `@OnReload` and
  `@OnConfigChange` methods. Previously only a module's main class had a reload hook, and connected external plugins
  had none. Existing code needs no change: a module's `onReload` still runs, after the bean methods, and a
  `ConfigChangeListener` runs as before. Declare the 7.10.0 floor before you use the annotations. If you move work
  from a listener or `onReload` to a bean method, remove the old call so that the work does not run twice.
- As of 7.10.0, enum names in configuration files are matched ignoring case and surrounding spaces, an exact name first
  ([#1858](https://github.com/UltiKits/UltiTools-Reborn/issues/1858)). Before, `both` for `BOTH` logged a warning and the
  setting ran on its declared default (a map entry or list element was skipped); now it takes effect. If a file holds such
  a value, check that it is the one you want before upgrading. In a map with enum keys, two keys that differ only in case
  now name the same entry: the first one in the file is used, the other is skipped with a warning, and the framework does
  not write that map until you delete one of them. The panel shows such an enum setting as its constant, unless your own
  converter stores other text for it. The warning for an
  unknown name lists up to 20 accepted values.
- As of 7.10.0, a setting can be declared as `Sound`, `PotionEffectType`, `Enchantment` or another Bukkit registry type
  ([#1858](https://github.com/UltiKits/UltiTools-Reborn/issues/1858)). Before, module loading or plugin connection was
  refused unless you registered a converter; your own converter still takes precedence. The value is written as a namespaced
  key. A constant name is read too when it is the current key with underscores for dots, such as `BLOCK_ANVIL_LAND`, so a
  setting can change from `String` to `Sound` without editing existing files. A renamed constant is not recognized: `SLOW`
  for `minecraft:slowness` or `DAMAGE_ALL` for `minecraft:sharpness` uses the declared default with a warning. If files may
  hold such names, register your own converter or tell operators to edit them. Only values in the server registry bind;
  keep a resource-pack sound in a `String` setting. The panel's settings editor does not list settings of these types, so
  a `String` setting you change to one can then only be edited in the file.
- As of 7.10.0, `@RemovedKey(path = "...", now = "...")` on a configuration class adds where a removed key went to the
  existing start-up warning about undeclared keys ([#1859](https://github.com/UltiKits/UltiTools-Reborn/issues/1859)).
  Before, that warning could not explain it. Without the annotation the warning is unchanged. If your module or plugin logs
  its own notice for a removed key, replace that notice with the annotation.

As of 7.10.0, a module or a connected external plugin can change a setting without rolling it back
by hand when the file could not be written
([#1853](https://github.com/UltiKits/UltiTools-Reborn/issues/1853)):

- `AbstractConfigEntity#changeAndSave(String, Object)` and `#changeAndSave(Map)` change whole settings.
- `#putOperatorEntry` and `#removeOperatorEntry` change one entry of a map setting. Entries the
  operator added by hand stay in the file.

The file is written first, by the rules of `saveOperatorChange` and `saveOperatorMapEntry`. The
configuration takes the new value only after that. After any exception it holds the same objects as
before. Existing methods behave as before. Three things to know when you switch:

- Pass a new object. If you change the list or map the configuration already holds and pass that
  same object, the call throws `IllegalArgumentException`.
- `putOperatorEntry` and `removeOperatorEntry` replace the map with a copy. A reference you kept to
  the old map does not show the change, so read the map from the configuration each time.
- Another thread can briefly see a new value while it is being checked, even if it is then refused.
  Fields are not synchronized, and change listeners are not called.

As of 7.10.0, `OperatorFiles#writeAndReport`, `CrashSafeYamlFiles#writeAndReport` and
`#createAndReport` also return the snapshot of the text they wrote and, for `REFUSED`, the kind of
obstacle ([#1854](https://github.com/UltiKits/UltiTools-Reborn/issues/1854)). Use the snapshot for
the next write instead of reading the file again. The kinds are `UNSUPPORTED_FILE_SYSTEM`,
`UNSUPPORTED_TARGET` and `UNEDITABLE_CONTENT`; later versions may add more, so treat an unknown kind
as "do not write". Fall back from `CrashSafeYamlFiles` to `OperatorFiles` only for
`UNSUPPORTED_FILE_SYSTEM`. `write` and `create` behave as before.

As of 7.10.0, `AbstractConfigEntity#isPresentInFile` returns `true` for the keys a file contains even if
UltiTools could not write missing keys or comments to that file at startup, for example because the file
and its folder are read-only. Previously it returned `false` for every key until a successful reload, so
code that uses it to tell an operator's setting from a missing one treated every setting as missing. This
applies to modules and connected external plugins without a code change. A file that cannot be read or
parsed still reports `false` for every key, and the file stays protected from writes until it is reloaded.

As of 7.10.0, a record is a supported configuration type without a converter: as a setting, a list
element, a map value or a component of another record, in modules and in connected external plugins
(#1852). Previously such a class was refused at load with `ULTI-5007`. A converter you registered for
the record, or its Bukkit serialization, still comes first, so a class that loaded before reads and
writes as it did. Ordinary classes still need a converter. The rules are strict:

- The key is the component's name; `@ConfigEntry(path = "...")` on the component gives another one.
- Every key is required and must have a value, unless the component is `@Nullable` (from any package).
- A record with a missing key or an unreadable component, at any depth, is refused whole. A map value or
  list element is left out, and a setting that is itself a record runs on its declared default. The log
  and the reload report name the file, the component and the entry. The file is not changed.
- Numbers are exact: `2.5` is refused for an `int` instead of becoming `2`.
- A component added in a later release is missing from existing files. Declare it `@Nullable` and choose
  the default in your code, or every existing record is refused.
- Unknown keys are reported at every load and reload. A save keeps them with their comment and place.

As of 7.10.0, `@Range`, `@Size`, `@Pattern` and `@NotEmpty` on a component of such a record are checked
at any depth, with the outcome they have on a setting; `USE_DEFAULT` replaces the whole setting. This
applies to records only. On the fields of other value types, and on records that have a converter or
Bukkit serialization, the annotations are still not checked, so validate those in the converter.

While the file holds a record that could not be read, `save()` keeps it, and `saveOperatorChange` and
`changeAndSave` on that setting throw `ConfigWriteRefusedException`, because writing the setting would
delete it. `saveOperatorMapEntry`, `putOperatorEntry` and `removeOperatorEntry` still write the other
entries of a map, and refuse an entry that itself holds
such a record, for example in a list. As of 7.12.2, the same rule covers entries of every other type
(see [Configuration (7.12.2)](#configuration-7122)). Show the reason in your command: the operator corrects the file
and reloads. A `null` in a component that is not `@Nullable` is refused when
your code saves it.

Known limitations: a record cannot be a map key. An unknown key whose value could not be written back,
such as an unquoted date, refuses the record. A panel edit cannot add a component that is missing from
the file; add it in the file.

### Scheduling (7.10)

As of 7.10.0, `Scheduler.serial(name)` runs a module's or connected external plugin's background tasks one at a time,
in submission order. When the owner unloads, disconnects or the server stops, its queues refuse new work with
`RejectedExecutionException` and the server thread waits for the tasks already accepted. The wait comes after
asynchronous commands and open screens, and before `onUnregister()` and `@PreDestroy`. Previously every task that had
not started was cancelled, and tasks on `async()` had no promised order. `async()` still works that way, so existing
code does not need to change. One edge case is stricter in every context: when an unload overtakes a submission from
another thread, the call throws `RejectedExecutionException`, as any later one already did. Before, it could return a
task that was already cancelled. To use the new behavior, move writes that must keep their order or survive an unload
from `async()` to one `serial` queue.

The wait uses the [ten-second allowance for asynchronous commands](#command-feedback-and-asynchronous-unload-as-of-700)
of the same unload and adds nothing to it. At server stop all modules share one allowance. An external plugin that is
disabled before UltiTools has its own. A command that uses the whole allowance leaves none for the queues. At server
stop the reverse also holds: time spent on one module's queues leaves less for the asynchronous commands of modules
unloaded after it. Once the allowance is used up,
tasks that have not started are cancelled and lost, and a running task is no longer waited for. The server log then has
one WARNING per queue, `Ordered background work of <owner> did not finish before unload`, with the queue's name and the
number of dropped tasks. Submit final writes before the unload begins. `onUnregister()`, `@PreDestroy` and an external
plugin's `onDisable()` are too late, so write directly there. A queued task must not wait for `global()`, `region(...)`
or `entity(...)` work, because the server thread cannot run it during the wait.

As of 7.10.0, an async `@Scheduled` method can set `overlap = Overlap.SKIP` to drop a due run while its
previous run is unfinished, and a scheduled method can take one
`com.ultikits.ultitools.scheduling.StopSignal`. The default is still `Overlap.ALLOW`: existing tasks run as
before. Earlier releases ignore `overlap`; a class that uses `StopSignal` does not load on them. See
[Scheduled Tasks](https://dev.ultikits.com/guide/advanced/scheduled-tasks).

As of 7.10.0, a `void` method annotated `@Scheduled` whose only parameter is a `StopSignal` is scheduled.
For any other parameter list, the method is still skipped, and the warning now ends with
`must have no parameters, or only a StopSignal. Skipping.` instead of `must have no parameters. Skipping.`
Update tests or log filters that match the whole line.

As of 7.10.0, `@Scheduled` has `enabledKey`, a boolean configuration key that starts and stops the task at
each reload, and `unit`, the unit of `periodKey` and `delayKey`. A module that uses either must declare at
least `api-version: 71000`; otherwise it is refused with `ULTI-5000`, because earlier releases ignore
both and would run a task whose setting is off. An external plugin must require UltiTools 7.10.0 itself.

As of 7.10.0, `scheduling` has these additions for module authors and connected external plugins.
Existing methods behave as before: a one-shot entity task that falls due on the death screen still ends
`RETIRED` unless it asks to wait.

- As of 7.10.0, `TaskContext.runLater(Duration, WhenUnavailable, Runnable)` with `WhenUnavailable.DEFER`
  keeps a one-shot entity task `SCHEDULED` while its entity is dead or temporarily removed and runs it
  once after the entity is back. Use it for work that must follow a respawn instead of resubmitting.
- As of 7.10.0, `PendingTasks` keeps at most one waiting delayed task per entity and purpose. It can
  replace a map from player to pending task and the code that cleans that map up.
- As of 7.10.0, `TaskContext.runOrElse(task, otherwise)` calls exactly one of the two, once, and does not
  throw when the owner is already unloaded. `otherwise` can run during an unload, on the thread that
  unloads; do the work there directly, because the scheduler already refuses new tasks. In 7.10,
  `PlayerData.change` is refused then too, so give back something taken from a stored row with `DataOperator.modify`,
  on an operator you got before the unload. As of 7.11.0, `change` works there. Give a `switch` over `NotRunReason` a default branch: later minor
  releases may add constants.
- As of 7.10.0, `BatchRun` works through a list a few items per tick, `Countdown` repeats a task and announces the time
  left, and `RetryingTask` tries background work again with growing delays. They run on your own injected `Scheduler`
  and end when your module unloads or your plugin disconnects. Use `RetryingTask` only for work that can safely run twice.
- As of 7.10.0, a hand-written `TaskContext` in your tests still compiles, but the two new methods throw
  `UnsupportedOperationException` there until you implement them.

### Events and panel (7.10)

As of 7.10.0, a kick from the UltiCloud panel is answered with the outcome of its `PlayerKickEvent`.
Trigger: the panel kicks an online player while `ultipanel.capabilities.player-actions` is on. Before,
the framework checked whether the player was still online right after the kick; Paper 26.3 removes the
player only later, so a kick that worked was shown as `kick was cancelled` and recorded as `DENIED` in
the remote action log. Now it is answered as done and recorded as `ALLOWED`. A kick that another
plugin cancels is still answered with `kick was cancelled`. Paper fires no
`PlayerKickEvent` when the player's connection had already closed, or when the server has begun to
stop; the answer is then `player_not_online`, although a stopping server still disconnects the player.
Modules and external plugins that listen for `PlayerKickEvent`, or cancel it, need no change.

As of 7.10.0, the server's own `<player> issued server command: ...` line no longer shows what follows a
command registered with `UltiTools#getSensitiveCommandRegistry()`. With `login` registered, the console,
`logs/latest.log` and every other Log4j appender receive `Steve issued server command: /login ***`. Earlier
versions redacted this line only on its way to UltiCloud and kept the typed text locally. The line keeps its
level, time and logger. Commands that are not registered, and all other lines, are logged as before.
This includes a command whose arguments only mention a registered one: `/msg Alex type /login to get in` stays
whole locally. The panel's log stream still treats the line as free text and shows `/msg Alex type /login ***`,
so the two can differ for such a line. A registered command run through `/execute ... run` is redacted in both.

- **Module authors and external plugin developers:** a registration you already make is enough. Register every
  secret-carrying command and alias while your module or plugin enables, because a line logged earlier keeps its text.
  If your plugin reads arguments of such a command from the server log, read them in the command itself instead.
- **Operators:** to log these commands as typed, set `logging.redact-sensitive-commands: false` in
  `plugins/UltiTools/config.yml` and run `/ul reload`. An existing `config.yml` without the key redacts. Text sent
  to UltiCloud stays redacted either way. UltiTools does not write the server's Log4j configuration file.

Only this line is covered. The server still writes the whole command when it throws (`Command exception: /...`)
or when the server refuses it as unsigned, and other plugins can log what they see in command events. A filter that
another plugin adds to the whole Log4j configuration also sees the original text, but no appender does. When the
server's Log4j configuration is replaced while it runs, a command logged in that instant can keep its text. If
the whole Log4j logger context is asynchronous, which is not Paper's default, nothing is redacted locally and one
warning says so. To keep a secret out of commands altogether, ask for it in a dialog. Paper
logs what a dialog submits only at level `DEBUG`, which is off by default.

### Module loading and components (7.10)

As of 7.10.0, `@EnabledBy(config, key)` on a `BaseCommandExecutor` or a listener registered by the framework
turns it on and off at each `/ul reload` or `UltiToolsAPI.reload(this)`. While the setting is `false`, every
use of the command gets the reply `command.error.feature_off`, or the usual refusal when the sender lacks a
required permission or sender type, and the listener receives no events. The same
`api-version: 71000` rule applies to modules, and external plugins must require UltiTools 7.10.0 themselves.
Components without the annotation behave as before. Unlike `@ConditionalOnConfig`, which is read only at
load, the component is always created. See
[Conditional Registration](https://dev.ultikits.com/guide/advanced/conditional-registration).

As of 7.10.0, the partial-reload reason for a reload that ran off the main thread names `@EnabledBy` beside
`@Scheduled` and `@CmdCD`.

As of 7.10.0, the framework's scans skip a class with `@ConditionalOnPlugin("Vault")`, without loading it, when that
server plugin is not installed. Module authors and developers of connected external plugins can therefore use another
plugin's types in a component. UltiTools before 7.10.0 ignores the annotation and scans the class as an ordinary
component, so modules must declare `api-version: 71000`, and external plugins must require UltiTools 7.10.0 themselves.
The condition checks only that the plugin is installed, not that it is enabled. Declare the dependency as well:

- **Modules:** `softdepend` in the module's `plugin.yml` makes the plugin's classes visible. It does not change the
  order in which server plugins enable. Vault and PlaceholderAPI enable before UltiTools; any other plugin can enable
  after the modules load, so do not call its API before it is enabled.
- **External plugins:** `softdepend` in your `plugin.yml` makes the classes visible and also makes the server enable
  that plugin before yours. In a `paper-plugin.yml`, declare it under `dependencies.server` with `load: BEFORE`,
  `required: false` and `join-classpath: true`.

As of 7.10.0, two base classes have new `public final` methods for the framework's own use: `AbstractConfigEntity`
has `List<String> loadWarnings()`, and `BaseCommandExecutor` has `boolean refuseWhileOff(CommandContext)`. If a
subclass in your module or external plugin already declares a method with the same name, parameters and return type,
that class loaded before but no longer loads once the server runs 7.10.0. The error is `IncompatibleClassChangeError`.
Rename your method and recompile.

As of 7.10.0, the `permissions:` section of a module's `plugin.yml` takes effect. After the
module's `registerSelf()` returns `true`, its nodes are registered with the server by the same rules
as a server plugin's: description, children and `default` (`true`, `false`, `op` or `not op`). A node
without `default` is granted to operators only. The top-level `default-permission` key is not read.
Previously the section was ignored, and every node it named was unregistered: granted to operators
only, without children. Give every node a value, at least `{}`: a node with nothing after its colon is
ignored without a warning and stays unregistered.

Module authors: check a section you already ship before running on 7.10.0, because the framework
version decides this, not the module's `api-version`. `default: true` now grants the node to every
player, `default: false` now withholds it from operators, and `children` are now granted with their
parent. Remove or correct entries you did not mean to apply. Server owners can override a default
in the server's `permissions.yml` or with a permission plugin.

A node that is already registered keeps its definition, whether it comes from `permissions.yml`, a
plugin, another module or the module's own code. One `ULTI-6000` warning names the module and those
nodes, and the module still loads. A module that also registers a declared node in code should keep
one of the two. Code that calls `PluginManager.addPermission` for a declared node after
`registerSelf()` has returned now gets Bukkit's `IllegalArgumentException`, because the node exists.
Check `getPermission(name) == null` first or remove the call.

While code replaces a running module through `PluginManager.register`, the running copy's declared
nodes stay registered until the new copy's `registerSelf()` has returned. If the new copy adds one of
those nodes in `registerSelf()`, Bukkit's `IllegalArgumentException` now refuses the new copy and the
running one continues. If it checks `getPermission(name) == null` first, it skips the node, which is
then removed together with the old copy. Declare the node in the new copy's `plugin.yml` instead of
adding it in code, or restart the server with only the new copy installed.

When a module is unloaded or replaced, only the nodes it registered are removed, and players lose
the access those nodes granted without reconnecting. If another owner's declaration was skipped
because the module held the node, it is not registered until the next restart.

External plugins using `UltiToolsAPI.connect(this)` are not affected: the server reads the
`permissions:` section of their own `plugin.yml`.

### Services and helpers (7.10)

As of 7.10.0, `EconomyUtils.format` returns the plain two-decimal text used without Vault when the economy
plugin's own formatting returns `null` or throws, and logs one warning per provider and server session.
Previously the `null` or the exception reached the caller, often after the money was taken. Errors from
balance, deposit and withdrawal calls still reach the caller. Module authors and external plugin developers
need no code change; a fallback of your own around `format` can stay.

As of 7.10.0, `ItemStackUtils` has `serializeItemsOrThrow`, `deserializeItemsOrThrow`, `serializeItemOrThrow`
and `deserializeItemOrThrow` for modules and connected external plugins. They throw a checked
`ItemSerializationException`, which names the slot when it is known, instead of logging and returning `null`.
`deserializeItemsOrThrow` returns `null` only for null or empty input. It reads the same formats as
`deserializeItems`, but also reports damage that the older method can accept: characters that are neither
Base64 nor whitespace, data left over after the last slot, and an item whose bytes no longer match their
checksum or hold no item. Strings in the 6.x format have no checksum, so a change that still decodes is not
noticed there. The older methods return the same values as before. For a
damaged 6.x string, the exception they log is now an `ItemSerializationException` with the original failure as
its cause. If you replace an inventory with stored items, read them with `deserializeItemsOrThrow` first and
change the inventory only after it returns.

As of 7.10.0, `Messages.plain(Text)` returns a text in the server's fallback language without styles, for log
lines of modules and connected external plugins. Existing methods are unchanged.

- As of 7.10.0, `CloudPlayerLinks` and `SensitiveCommandRegistry` can be injected by type, through a constructor
  or an `@Autowired` field, into managed beans of modules and of connected external plugins. They are the objects
  that `UltiTools#getCloudPlayerLinks()` and `UltiTools#getSensitiveCommandRegistry()` return, and both getters
  keep working. Before 7.10.0 a required injection of either type failed and `@Autowired(required = false)` left
  the field unchanged; an optional field now receives the object. A bean of the same type in your own container is
  still used first, so nothing needs to change if you already provide one.

As of 7.10.0, module authors and developers of connected external plugins can inject
`com.ultikits.ultitools.services.Cooldowns` for cooldowns outside commands, such as on a click or a chat
message (#1841). Previously each needed its own map, clock and quit clean-up. `tryStart(player, key, duration)`
returns `false` while a cooldown runs, and `remaining(player, key)` returns the time left. Each module or
connection has its own cooldowns, separate from `@CmdCD`. They are kept in memory with the same clean-up rules
as `@CmdCD`: they are removed when the player quits, so reconnecting clears them. Store the end time yourself
if a limit must survive a reconnect or a restart. No existing behavior changes.

- As of 7.10.0, managed beans of modules and of connected external plugins can inject a `java.time.Clock`. It is
  `Clock.systemDefaultZone()`, the same time that `Instant.now()` and `LocalDateTime.now()` read. Before 7.10.0
  a required injection of `Clock` failed unless your own container had one, and `@Autowired(required = false)` left
  the field unchanged; an optional field now receives the system clock. A `Clock` bean in your own container is
  still used first, so nothing changes if you declare one.

As of 7.10.0, these small helpers are available to module authors and to external plugin developers. Nothing
existing changes, and code that already does the same can stay.

- `UltiToolsPlugin.reloadAndReply(sender)` and `UltiToolsAPI.reloadAndReply(plugin, sender)` reload a module or a
  connected external plugin from its own command and answer with the messages of `/ul reload <name>`. A failure is
  logged and answered, not thrown. `reloadWithReport()` and `UltiToolsAPI.reload(plugin)` still leave the reply to you.
- `PermissionLimits.highest(player, "home.max")` returns the highest granted number `n` in `home.max.n`. Operator
  status alone and `home.max.*` name no number. Have the number itself granted to a player or group. With the server's
  own permissions, a number declared in `plugin.yml` counts for every player its `default` covers, which is operators
  if it has none, and so does a child of a granted permission. A permission plugin may leave both out, as LuckPerms does.
- `ChatPage` selects one page of a list for chat and draws clickable arrows to the pages before and after.
- `Players.visibleTo(viewer)` (experimental) selects the online players that the viewer can see.
- `ItemStackUtils.toSlots(items, size)` turns an item array into the slot list that a `ContainerSpec` needs. It throws
  instead of losing an item that lies beyond `size`.

- As of 7.10.0, module authors and connected external plugins can inject `PlayerLookup` and call `find(name)`
  to look a player up by name without blocking the server thread (#1885). Online and cached names answer at
  once; other names are looked up one at a time on a worker. If the server or its proxy authenticates players,
  the result is empty both for a name no account has and when the profile service cannot be reached, because
  the server does not tell the two apart. `Bukkit.getOfflinePlayer(name)` returns a player with an offline UUID
  in both cases. A later version may make the returned stage fail when the service cannot be reached, so handle
  a failed stage too. Command parameters of type `OfflinePlayer` are unchanged.
- As of 7.10.0, `GameMailService` has `sendMailTo` and `sendSystemMailTo`, which take the receiver's UUID and
  return a `MailResult` with the reason if nothing was sent (#1885). Existing methods and existing mail services
  keep working. For a mail service that implements only the name-based methods, the framework passes on the
  receiver's name from the server's profile cache if that name also leads back to the UUID, and otherwise
  returns `UNKNOWN_RECEIVER`. If the receiver was renamed and the server does not know it yet, the mail goes to
  the old name, as with the name-based methods. A refusal by such a service is always reported as `REFUSED`. Mail
  service authors should override both methods to store mail under the UUID and report the actual reason.

- As of 7.10.0, modules and connected external plugins can inject `OwedItems` (#1877). It stores items owed to a
  player and hands them over now, on the next join or after a respawn. `UiService#deliver` and existing
  undelivered handlers are unchanged. Pass `owed.handler(reason)` to `ContainerSpec` to keep what a container
  could not return.
  - The first module or plugin that injects it, or the first `/ul owed` command, creates one framework table,
    `ultitools_owed_items`: on MySQL in
    the shared database, on SQLite in `sqliteDB/UltiTools.db`, on JSON in `data/UltiTools`. Later 7.x and 8.x
    versions keep reading its rows. Finished records are deleted after 30 days, when a server starts.
  - A delivery that a crash cut off is never repeated automatically, because the player may already have the
    items. Its record stays `DELIVERING` until an administrator runs `/ul owed redeliver` or `/ul owed void`.
    `/ul owed list` shows these records.
  - Servers that share one MySQL database share the records. The next server that the player joins hands over the
    items, which is not necessarily the server that owes them. Do not share the database between servers whose
    inventories are separate.
  - UltiTools 7.9.0 does not know this table. After a downgrade, items that were not handed over stay in it. They
    are handed over only after 7.10.0 or later is installed again.

- As of 7.10.0, `PlaceholderApiText.resolve(viewer, text)` replaces PlaceholderAPI placeholders such as
  `%player_name%`, and returns the text unchanged if that plugin is missing or disabled. Modules and external plugins
  can call it on the server thread without their own dependency on PlaceholderAPI, and an external plugin does not have
  to be connected. Insert the result as a value, never into a MiniMessage template. A hook of your own can stay.
- As of 7.10.0, modules and connected external plugins can inject `RecipeService`. Recipes registered with it are
  removed when their owner unloads or disconnects, and come back after `/minecraft:reload`. As of 7.13.1, they are
  not removed when the server stops with players online (see [Recipes (7.13.1)](#recipes-7131)). Recipes added with
  `Bukkit.addRecipe` behave as before.

As of 7.10.0, `TeleportService#teleportNow` and `TeleportService#startWarmup` report whether a teleport
moved the player: `MOVED`, `REFUSED`, `CANCELLED` or `PLAYER_LEFT`. Previously a caller of `teleport` or
`delayTeleport` could not tell, and could report success or start a cooldown after another plugin had
cancelled the teleport. `startWarmup` returns a handle that can cancel the countdown, and accepts a
movement tolerance and your own countdown titles. `teleport` and `delayTeleport` keep their signatures
and behavior. To use the result, call the new methods and act on `MOVED` only. This applies equally to
module authors and connected external plugins. A custom `TeleportService` implementation keeps working,
but the new methods throw `UnsupportedOperationException` on it until it overrides them.

As of 7.10.0, `EconomyUtils.purchase(scheduler, player, price, onFailure, delivery)` charges a player,
delivers on the player's next tick and refunds a delivery that never started because the player left or
died, your module was unloaded, your plugin disconnected or the server stopped (#1880). Module authors and connected
external plugins use it the same way. Existing `EconomyUtils` methods are unchanged. If you replace your own
code for this, note the following:

- As of 7.10.0, you must say what happens to the money when the delivery started and then threw:
  `FailedDelivery.REFUND` or `FailedDelivery.KEEP_CHARGE`. There is no default. Remove your own refund code,
  or the player is refunded twice.
- As of 7.10.0, `PurchaseResult.CHARGE_UNKNOWN` means that the economy plugin threw while it was charged.
  Do not treat it as a refusal: the money may be gone. `REFUND_UNCONFIRMED` means that a refund was due and
  the economy did not confirm it. Both log one warning with the player, the amount and the reason. Give a
  `switch` over the result a default branch, because later minor releases may add constants.
- As of 7.10.0, `purchase` throws `IllegalStateException` off the server thread, because Vault does not
  promise that economy plugins can be called there. In an async command, submit the call to
  `scheduler.global()`.
- As of 7.10.0, a server crash between the charge and the end of the delivery is not covered: nothing is
  refunded or recorded. At a normal stop the refund also fails, with the warning above, if the economy plugin
  was disabled first. External plugins avoid that by declaring the economy plugin in `softdepend`.

### Test kit (7.10)

- As of 7.10.0, a test that connects an external plugin from a compiled class directory no longer logs
  `Invalid catalogue locale` or other filename warnings for unrelated files in its `messages/` folder.
  Previously only a packaged JAR ignored them. Files with a recognized locale name are read as before,
  and module catalogues are unchanged. No action is needed unless a test asserts that warning.
- As of 7.10.0, `@UltiToolsTest` supplies test and lifecycle method parameters of type `CapturedLog`
  (experimental). Previously only `ServerMock` was supplied, and a `CapturedLog` parameter did not exist.
  Tests for modules and connected external plugins can use it instead of their own log handler.
  No action is needed.
- As of 7.10.0, `TestTime#advanceUntil` advances ticks and waits in turns until a stage completes.
  `advanceTicksAndAwait` is unchanged: it still advances first and then waits without further ticks.
- As of 7.10.0, the `Clock` that the framework provides follows the mock server's ticks in an in-process test: it
  starts at the system time of the server start and moves 50 ms per tick, also through `TestTime`. Earlier versions
  provided no `Clock`. A `Clock` declared by the module or external plugin itself is still used and is not moved.
  A test field also receives the `Clock` that a listed module declares itself, even if other listed modules declare none.
- As of 7.10.0, the experimental test kit has stand-ins for unit tests that do not start UltiTools:
  `TestEconomy`, `TestDatabase` and `TestMessages` in `com.ultikits.ultitools.testkit.doubles`. Module
  authors and external plugin developers can use them alike. Existing tests do not change. A test that
  uses `TestEconomy` declares `com.github.MilkBowl:VaultAPI` itself, because the test kit does not
  bring Vault's API.
- As of 7.10.0, the experimental test kit has `TestScheduler` in
  `com.ultikits.ultitools.testkit.doubles`: a `Scheduler` with a clock that the test advances, for
  unit tests that start neither UltiTools nor a server. Module authors and external plugin developers
  can use it alike. Existing tests do not change.
- As of 7.10.0, the experimental test kit has `CatalogueAssertions` in `com.ultikits.ultitools.testkit.text`. It
  checks that the `messages/<locale>.yml` files of a module or external plugin parse, define the same keys and use the
  same argument names, without starting a server. Existing tests do not change.
- As of 7.10.0, module authors and external plugin developers can join a player in an `@UltiToolsServerTest` with
  `RealServer.join(name)` (#1901). The returned `TestPlayer` runs commands, waits for a screen, clicks, disconnects and
  reports whether its command tree offers a command. `clickAndDisconnect` has the server handle the click and remove
  the player in the same tick, so work the click defers, even with `runTask`, finds the player gone. Separate `click`
  and `disconnect` calls never share a tick. No dependency is added.
- Test players are experimental and use Paper's internal classes. When the framework moves to another Paper version,
  `join` may return one release later than the rest of the test kit. Until then it fails with `ULTI-TEST-SERVER-025`,
  naming the Paper version and every missing server member. Server tests that do not call `join` are unaffected.
- As of 7.10.0, `alsoInstall` of `@UltiToolsServerTest` also accepts an HTTP(S) URL followed by the JAR's checksum:
  `https://host/plugin.jar#sha256=<64 hex digits>`. Dependencies on the test classpath and JAR paths work as before.
- As of 7.10.0, `seed` of `@UltiToolsServerTest` names a directory that is copied into the new server directory before
  Paper starts, for example plugin data or a world saved with an earlier release. Without it, tests start as before.
- Paper 26.3 turns the server whitelist on by default. The test kit now starts every test server with
  `white-list=false`, so test players can join, unless a seeded `server.properties` sets `white-list`. The server
  still listens on the loopback address only.
- Test players do not cover the real network, encryption, compression, account verification or client rendering. They do
  not move, acknowledge teleports or answer resource pack requests, and messages sent to them are not captured.
  Keep testing those with a real client.
- As of 7.10.0, `@UltiToolsTest` supplies test and lifecycle method parameters of type `StorageFaults`
  (experimental). A test can make the next insert, update, delete or commit on one entity's SQLite table fail,
  or succeed and still report failure (#1897). Previously such a parameter was not supplied, and tests replaced
  the `DataOperator` themselves. Both module tests and tests of connected external plugins can use it.
  No action is needed.

## 7.9

If your module depends on 7.9.0 behavior, declare at least `api-version: 790`.
External plugin developers using `UltiToolsAPI.connect(this)` should document the minimum
UltiTools release separately. Paper's `api-version` does not enforce this floor.

### Data and storage (7.9)

- As of 7.9.0, `DataOperator#unreadableIds()` (experimental) returns the ids of rows that exist in storage
  but could not be read when the operator loaded them (#1813). Previously an unreadable JSON row looked the
  same as a missing one: `getById` returned `null`, `getAll` skipped it, and only the server log named the file.
  Those reads are unchanged. Before creating a row because none was found, module authors and external plugin
  developers can check this set. It holds string ids, so compare with `id.toString()` if your id is another type,
  such as a `UUID`. If you look rows up by a column other than the id, do not create a row while
  the set is not empty, because any listed row may be the one you need.
  The set changes only when the table is loaded again: repair or move the file while the server is stopped, then
  restart. As of 7.12.1, an id also leaves the set when another entity class of the same table repairs or deletes the
  row ([Data and storage (7.12.1)](#data-and-storage-7121)). SQLite, MySQL and third-party operators that do not override
  the method always return an empty set, which does not mean that every row was readable.

As of 7.9.0, SQLite and MySQL bind a `Character` as text for modules and connected
external plugins. This covers mapped `char` and `Character` fields in inserts, batches
and updates, and `Character` arguments to `WhereCondition` and `update(column, value, id)`.
Previously MySQL rejected the write with error 1366 on UTF-8 tables, including the ones
the framework creates. This also applied when the server's `sql_mode` was empty, because
the driver enables strict mode for the framework's connections. SQLite already stored text
and JSON is unchanged. You can keep a workaround that maps the field as a `String`, since
both forms store the same text. A `latin1` table accepted the write but stored Java-serialized
bytes, which start with `AC ED` and cannot be read as a character. Back up such a table and
correct those values with SQL. The last two bytes hold the original character in UTF-16.
Conditions keep the column's collation, so `eq("grade", 'a')` can also match `A` on MySQL.

As of 7.9.0, a `char` or `Character` field on a MySQL `CHAR` column reads empty text as a
space, because MySQL drops trailing spaces from `CHAR` values. Previously reading such a
row failed. On a column with a NO PAD collation such as `utf8mb4_0900_ai_ci`, the space reads
back but `eq("grade", ' ')` matches nothing in `getAll`, `exist`, `del` and `updateIf`. Use
`VARCHAR(1)` or the framework's default collation `utf8mb4_unicode_520_ci` if you compare spaces.

As of 7.9.0, a SQLite or MySQL operator that fails to add a missing mapped column reads the
table again and opens if the column now exists. Previously, when two servers sharing a
MySQL database added the same column at the same time, one operator failed to open and that
server needed a restart. If the column is still missing, opening fails with the original
cause as before. The framework uses the column as the other server created it, so deploy the
same `@Column(type = ...)` to every server that shares the table.

### Commands (7.9)

As of 7.9.0, `/upm uninstall <name>` refuses when the name selects a loaded module and also
matches another module that is waiting to be installed or still downloading. A match can be on
the name or the identifier. For example, `Twin` can be the runtime name of the loaded module
`blue` and the identifier of a pending install, `twin`. Previously, the command queued the
loaded module for removal without mentioning the other match. Now it changes nothing, lists
both modules and gives a command for each, such as `/upm uninstall blue` and
`/upm revoke twin`. If no other name selects only the loaded module, revoke the listed
installs first and repeat the uninstall. A pending update of the loaded module itself does not
count as a second match.

If the loaded module has no `identify-string` of its own, a pending install with the same name
may be the same module or a different one. For example, an old JAR can lack the identifier that
its catalogue entry has. The uninstall then refuses whichever of the module's names you use.
Previously, it cancelled that install or download. Revoke the install first, then uninstall the
loaded module. This adds one `/upm revoke` when both are the same module. Module authors can avoid
it by declaring a stable `identify-string`. Scripts that run `/upm uninstall` by module name should use the
identifier. Existing code does not need to change. Connected external plugins are not affected.

As of 7.9.0, a `@UsageLimit` lock (`SENDER` or `ALL`) is released only by the command call that
acquired it. This applies to modules and connected external plugins without a code change.
Previously a lock was matched by player and method. If a player quit while an asynchronous
body was running, reconnected and ran the command again, the first body released the second
call's lock when it finished, and a third call could run beside the second. Now the third
call gets the ordinary lock message until the second body finishes. As of 7.10.1 the lock
stays held [until the call is done](#commands-7101), also when its player quits.

As of 7.9.0, code that calls `UsageLockValidator` directly must release a lock with the
`CommandContext` that acquired it or one derived from it through `toBuilder()`,
`withParsedParams` or `withMatchedMethod`. Two cases differ from before. A context that was
refused the lock no longer releases the holder's lock, and neither does a context whose own
lock was cleared by `clearPlayerLocks` or `clearAllLocks`. To free a player's locks whoever
holds them, call `clearPlayerLocks(playerId)`. A context that never asked the validator for a
lock still releases the lock its player holds on that method, as in earlier versions. Build
a new context with `CommandContext.builder()` for each call. Contexts derived from one shared
template count as the same call, so an earlier one can still release a later one's lock.

### User interfaces and shutdown messages (7.9)

As of 7.9.0, stopping the server while a player has an edited storage container open no longer logs
`UI viewer submission failed` with an `IllegalPluginAccessException`. Previously the commit made during
unload also tried to redraw the closing view. What is saved, what is returned and how often are unchanged.
Module authors and external plugin developers need no code change.

As of 7.9.0, a valid configuration file whose missing keys or comments could not be written at startup is
reported at stop, unload or disconnect as a file that `could not be written when it was last loaded`.
Previously the message said that the file `could not be parsed`. Refused panel edits and operator saves
also name the failed write. The file still stays protected from writes until a successful reload. Check that
the server may write to the file and its folder, then reload or restart. Update scripts that match the old
text for this case.

As of 7.9.0, the stop message for a file that could not be loaded says `could not be read or parsed when it
was last loaded` and asks to fix the file or its permissions. Previously it said `could not be parsed the
last time it was read`, even when the server only lacked read permission. Update scripts that match the old
text.

### Events and panel (7.9)

As of 7.9.0, a server linked to UltiCloud also keeps the console lines of the log stream in
`.ultikits/history` on its own disk, with player joins and leaves and one reading per minute.
The arguments of registered sensitive commands are replaced before a line is stored. Module authors
and external plugin developers should therefore register sensitive commands while enabling, because
start-up lines are redacted with the commands registered when the server has loaded, or when the
connection opens if that is earlier. Every line is recorded, so the stack trace of a line over the
upload limit is now rendered too, on a background thread. An unlinked server records nothing.
The panel's file manager also refuses `velocity.toml` and `forwarding.secret`.

As of 7.9.0, a server connected to an UltiCloud that supports it uploads status, console lines and
player joins and leaves only while someone is watching in the panel, and answers history requests from
the files above. A command sent from the panel is stored in the history as `> <command>`. No module or
external plugin needs to change: responders, panel commands, settings and error reports are answered
and sent as before. The `player.command` event, which carries only a command's name, is also sent only
while someone is watching player events, and it is not added to the stored joins and leaves. The console
line that Paper prints for a player's command is part of the console lines above: it is stored and
uploaded with them, with its arguments unless the command is registered as sensitive. With an UltiCloud
that does not support on-demand uploads, data is uploaded continuously as before.

### Module loading (7.9)

As of 7.9.0, the module API level of UltiTools 7.10.0 and later is
`major * 10000 + minor * 100 + patch`. Previously every level was the version without its dots,
which put 7.10.0 (7100) above 8.0.0 (800). Levels of versions before 7.10.0 do not change.

| UltiTools version | `api-version` |
|---|---:|
| 7.0.0 | `700` |
| 7.9.0 | `790` |
| 7.10.0 | `71000` |
| 7.10.1 | `71001` |
| 7.11.0 | `71100` |
| 7.12.0 | `71200` |
| 7.12.1 | `71201` |
| 7.12.2 | `71202` |
| 7.13.0 | `71300` |
| 7.13.1 | `71301` |
| 7.14.0 | `71400` |
| 7.14.1 | `71401` |
| 7.15.0 | `71500` |
| 7.15.1 | `71501` |
| 7.15.2 | `71502` |
| 7.16.0 | `71600` |
| 8.0.0 | `80000` |

Module authors: keep the `api-version` of modules that support a release before 7.10.0. A module
that needs 7.10.0 or later declares the new number. Do not write `710` for 7.10.0: it is the level
of 7.1.0, so 7.1.0 through 7.9.x would load that module and it could fail later. Do not write `800`
for 8.0.0: 7.10.0 is at 71000 and would load that module. External plugin developers do not declare a level, but
`UltiTools.getPluginVersion()` returns the same numbers, so compare it with `71000` for 7.10.0.

The new levels allow minor and patch numbers up to 99 and major versions up to 9, because UltiCloud
accepts levels up to 99999. As of 7.9.0, `getPluginVersion()` throws `IllegalArgumentException` for a
framework build whose version has no level, such as 7.9.10; previously it returned 7910, which is
above 8.0.0. No such version has been released, and the release scripts refuse to publish one.

As of 7.9.0, two `@Bean` methods with the same primary name in one module or connected
external plugin are refused with `ULTI-2004`, as scanned components are. The module does not
start, or `UltiToolsAPI.connect(this)` throws. The message names the bean and both methods.
Beans already registered for that host are destroyed and other modules load normally.
Previously 7.8.0 logged a warning and the later registration won. Remove the method you do
not use. If you need both, give them distinct primary names and update named lookups. For a
shared type, give the preferred implementation a higher `@Service(priority = ...)` or look up
beans by name. Otherwise injection by type can be ambiguous. Both factories run before the
refusal, and the second product is not initialized or destroyed, so do not open resources in
a factory that shares its name. If assembling one product fails and only logs `ULTI-2010`,
the result depends on which factory runs first, and that order is not fixed: a product that
fails first does not take the name, so the host can start. Aliases, factories that throw or return `null`,
test replacements and compiler-generated bridges are not duplicates. If several scanned
configuration classes share one inherited `@Bean` method, the host still starts with a warning
and the later registration wins, as in 7.8.0. An override with its own `@Bean` is refused.

### Security and logging (7.9)

As of 7.9.0, `EmailService#getLastError()` in the framework's default implementation masks every
email address: only the first character before the `@` and the domain remain, as in
`s***@example.com`. This covers the recipient and any address that a mail server repeats in its
reply. Earlier versions returned the full address. The log lines and logged exceptions of the
regular send, failure and connection-test paths are masked in the same way. The text can still be
shown or logged. If your module or external plugin reads an address out of this text or compares the
text with one, use the address you passed to the send method instead. A replacement
`EmailService` implementation decides its own text. The optional `email.debug` setting still
prints the unmasked SMTP exchange when an operator turns it on.

As of 7.9.0, the framework recognizes a command registered with
`UltiTools#getSensitiveCommandRegistry()` in forms that earlier versions missed, so its
arguments are replaced with `***` in text sent to UltiCloud and in the framework's own records of
remote-console commands. Modules and external plugins that register commands need no change:
keep registering the name and every alias. A longer name remains a different command, and a command
that is not registered is not redacted. Free text is redacted more readily: a line that contains a
registered command after a slash can lose its remaining text where it was forwarded unchanged before.
`SensitiveCommandRegistry.normalize` and `commandName` follow the same rule, so they can return a
shorter name than before for such a spelling. The server's own console and `logs/latest.log`
keep each player's command as typed until 7.10.0 (see [Events and panel (7.10)](#events-and-panel-710)). If those
files may hold secrets, restrict who can read them.
A line that the server or another plugin prints without the command's leading slash, such as the
server's reply to an unknown console command, is not recognized as a command and is not redacted.

As of 7.9.0, when a remote-console command throws and the framework redacts its arguments, neither
the log nor the `command.result` error message contains an exception message, because a message can
repeat the arguments. The log keeps every exception type and the stack frames, and the error message
names the innermost exception type. Earlier versions logged and returned the messages. If you need the text for diagnosis, log it in your command without its
arguments. The failure of any other command is logged and answered as before.

## 7.8

If your module depends on 7.8.0 behavior, declare at least `api-version: 780`.
External plugin developers using `UltiToolsAPI.connect(this)` should document the minimum
UltiTools release separately. Paper's `api-version` does not enforce this floor.

### Data and storage (7.8)

**Check older MySQL and SQLite writes before upgrading.** If a module or connected external
plugin passed a number directly to a text column mapped to `String`, for example with
`update("label", number, id)`, using the same number in `eq` or `del` may now miss the row.
`updateIf` may return `false`. Check `double` and `float` values whose absolute value is at
least `1e7` or strictly between `0` and `1e-3`. Java uses scientific notation in those ranges.
On MySQL, also check any `BigDecimal` whose `toString()` contains an exponent, even outside
those ranges. For `new BigDecimal("100").stripTrailingZeros()`, MySQL stored `"100"` but
7.8.0 looks for `"1E+2"`.

| Argument | Earlier MySQL text | Earlier SQLite text | 7.8.0 operand |
| --- | --- | --- | --- |
| `12345678.0` | `"12345678"` | `"12345678.0"` | `"1.2345678E7"` |
| `0.0005` | `"0.0005"` | `"0.0005"` | `"5.0E-4"` |
| `1e-5` | `"0.00001"` | `"1.0e-05"` | `"1.0E-5"` |
| `1e15` | `"1e15"` | `"1.0e+15"` | `"1.0E15"` |
| `new BigDecimal("1E+7")` | `"10000000"` | `"1E+7"` | `"1E+7"` |

Existing rows keep their text. After upgrading, find them with the literal old text,
for example `getAll(WhereCondition.eq("label", "12345678"))` on MySQL. Verify the IDs
and intended values, then rewrite each affected row with `update("label", 12345678.0, row.getId())`.
This lookup applies only to text columns. A numeric SQL column such as `REAL` can store a
different precision even if its Java field is a `String`.

As of 7.8.0, modules and connected external plugins passing a finite number to
`WhereCondition`, `Query` or `update(column, value, id)` on a non-key text column mapped to `String`
use `Number.toString()` on SQLite, MySQL and JSON. The integer `7` still gives
`"7"`, `7.0` gives `"7.0"` and either sign of floating-point zero gives `"0.0"`.
`BigDecimal.toString()` preserves the scale of `7.00` and the exponent of `1E+7`.
The rules for non-finite operands are unchanged. MySQL binds a text parameter and keeps
the column's collation, so case and accent handling can still differ from JSON
and Java's in-memory comparisons.

SQLite previously widened `float` arguments to `double`, kept only 15 significant
digits and used its own scientific notation. For example, `0.1f` changes from
`"0.100000001490116"` to `"0.1"` and `0.1 + 0.2` from `"0.3"` to `"0.30000000000000004"`.

Columns declared as `JSON` keep their previous parameter types. A JSON number
and a JSON string can match different rows. ID conditions, `getById`, `delById`
and single-column updates use the ID's `toString()` on all three backends.
On JSON storage, a non-String ID can now address the row with that literal key.

For labels `7`, `007`, `7.0`, `10`, `9`, `1`, `true` and `abc`, MySQL previously
treated `gt("label", 9)` as numeric and selected `10`. It now selects `true` and
`abc`. In strict mode, `del(lt("label", 10))` previously failed on nonnumeric text
and deleted nothing. It now deletes exactly `007` and `1`. On the six numeric
labels alone, the same call used to delete all except `10`. Check matches with
`getAll` before `del` or `updateIf`. In-memory `ne(7)` now excludes `"7"` and
`in(List.of(7))` now includes it. Check `list()` before `Query.delete()`.
To restore numeric comparisons, change the Java field to a numeric type, use a
matching numeric column and convert existing data separately.

As of 7.8.0, enum arguments on a non-key text column mapped to `String` use the Gson name, including
`@SerializedName`, for single-column updates, conditions and query filters.
MySQL could reject the update, SQLite wrote `toString()` and JSON already wrote
the Gson name. No old text is migrated. If `Mode.OPEN.toString()` returns
`"Mode OPEN"` and Gson writes `"OPEN"`, find old SQLite rows with
`getAll(WhereCondition.eq("label", "Mode OPEN"))`. Verify the rows, then call
`update("label", Mode.OPEN, row.getId())` on each one and check the new value
with `getById(row.getId())`.

As of 7.8.0, an update that matches the JSON already checkpointed by the current operator
still counts as a match but leaves the clean row file untouched. A transaction containing
only such updates writes no journal record. Previously these updates scheduled another
file replacement and a transaction wrote a record. The first explicit save of a row
loaded from disk still writes it, so a new field default or a converted value survives
restart. Reading alone does not rewrite old files. A transaction that saves a pending
plain write still journals it. Use the update result instead of a file timestamp to
detect matches, and stop the server before editing data files.

As of 7.8.0, a transactional MySQL `insertAll` with two or more rows can use multi-row
`INSERT` statements in strict mode. A duplicate key or other SQL failure can now surface
the driver's `SQLException` directly as the cause of `DataAccessException`. Previously
JDBC batching wrapped it in `BatchUpdateException`. Catch `DataAccessException` and inspect
the SQL state and vendor error code on the `SQLException` cause. The whole batch still
rolls back. Non-strict sessions retain JDBC batching to preserve constraint errors.

As of 7.8.0, registering a module or connecting an external plugin no longer opens its
SQLite pool or creates a database file. The first operator lookup, transaction or direct
data source request opens the pool. Check for a successful read or write to verify storage
access. Pool initialization errors such as an unwritable folder now surface at first use
as `DataAccessException` with code `CONNECTION_FAILED` and the original cause. Correct
the problem and retry. Each file's pool now keeps a minimum of one idle connection
instead of ten. The maximum remains ten. A suspended transaction holds its connection.
Work under `REQUIRES_NEW` or `NOT_SUPPORTED` can need a second connection and wait
up to 30 seconds for a free slot. Keep transactions short and limit concurrent work.

As of 7.8.0, SQLite defaults to `sqlite.synchronous: NORMAL` in WAL mode. Previously
each commit used `FULL`. Committed writes survive a process crash. Power loss or an
operating system crash can lose the last few commits without corrupting the database.
To restore per-commit synchronization, set `sqlite.synchronous` to `FULL` and restart.
If WAL is unavailable or the configured value is unrecognized, the framework uses `FULL`.
An invalid setting also triggers one warning per database when its pool opens.

Back up SQLite files with the server stopped, or with a file system snapshot that captures the whole data folder at one
instant. If a `<name>.db-wal` or, without WAL, a `<name>.db-journal` file exists, keep it with `<name>.db`. In WAL
mode, recent commits can be only in the `-wal` file, and a copy of the `.db` file alone opens without an error but
lacks them. To restore, stop the server and first move the present `<name>.db` away together with its `-wal`, `-shm`
and `-journal` files. A file of these left beside the restored database can change or damage it.

As of 7.8.0, retryable SQLite lock waits start at 1 ms, double to 2, 4 and 8 ms, then
use the previous 10 ms interval. As of 7.12.1, they are always 1 ms.
The elapsed-time budget remains 3 seconds. Writes
blocked by a suspended transaction on the same thread still fail immediately. End
the blocking transaction before attempting an independent write.

As of 7.8.0, `mysql.connectTimeout` (3000 ms) can shorten individual TCP connection
attempts. Hikari already used the pool acquisition timeout, `mysql.connectionTimeout`,
to set a JDBC login timeout rounded to whole seconds. Connector/J uses the shorter
of the remaining login time and the positive TCP limit. With the default 3-second
login timeout, setting the TCP limit to 1000 ms shortens the attempt. Setting it to
10000 ms or 0 still leaves the login timeout in force. Raise both to allow longer
attempts. Restart after changing these settings.

As of 7.8.0, `mysql.socketTimeout` limits each socket read to 30000 ms by default.
Previously the driver allowed unlimited reads. Even a valid query can time out after
30 seconds of silence. This includes framework table creation and column additions
on large tables or while waiting for a metadata lock. MySQL can still complete the
work after the client times out. Wait for it to finish and check the schema before
retrying operator creation or restarting. Verify timed-out writes before retrying.
For longer waits, increase `mysql.socketTimeout` or set it to `0` for unlimited reads
and restart. Over TLS, the calling thread can wait up to about twice the configured
value, about 60 seconds by default, because the driver waits for one more read when it
closes the connection. Connector/J uses TLS whenever the server offers it. Choose a
value no larger than half the longest wait you can accept.

As of 7.8.0, module authors and connected plugins can request non-unique SQLite and
MySQL indexes with the experimental `@Index("owner_id")` or
`@Index(value = {"world", "owner_id"}, name = "home_lookup")` on an entity. Previously
only keys and constraints supplied indexes automatically. Without declarations nothing
changes. JSON ignores them. Use mapped column names and keep `UNIQUE` in the column
definition for uniqueness. The first operator open builds missing indexes synchronously
after adding columns. Declare indexes directly on the table class. They are not inherited.
Open at startup, outside transactions. The calling thread blocks during the build.
For MySQL numeric lookups, declare a numeric type first, for example
`@Column(value = "lvl", type = "INT") int level`. A number compared to a VARCHAR
requires conversion and cannot use the index for a lookup. The framework warns and
builds the index anyway. It never changes existing column types. MySQL
must support the full key size (up to 1,020 bytes per default utf8mb4 column). Use
bounded scalar columns instead of TEXT or JSON.

Ordinary index errors warn once per operator and leave it usable. If SQLite cannot
restore the caller's savepoint, opening fails. Abort the entire transaction.
A connection timeout defers the remaining indexes until the next open.
MySQL can finish a build after `mysql.socketTimeout` interrupts a read (default 30 seconds).
Wait for the original statement to finish before checking `SHOW INDEX`. An index can be
absent from the results while the build is still in progress. On the next start the
operator inspects the database
and skips an index with the same name and ordered columns. A name conflict warns and
keeps the existing index. Removing a declaration never drops an index. Manage obsolete
indexes separately after checking other users of the table.

As of 7.8.0, SQLite, MySQL and JSON reuse the data location resolved for a module or
external plugin registration. Previously each operator lookup resolved it again. Stop
the server before moving folders or changing symbolic links. An upgrade uses the above
defaults in memory for missing settings and preserves existing values in `config.yml`.

As of 7.8.0, SQLite and MySQL with a JDBC manager and no active transaction
select and validate all IDs once, calling `onLoad()` before starting any automatic
transaction. `Query.delete()` commits up to 100 IDs at a time. Previously each row
committed separately. A batch takes the SQLite write lock or locks MySQL rows
in ID order. It then reads current values in query order, skips `onDelete()` for
missing rows and counts actual deletions. It does not recheck the filter.

`onDelete()` runs inside the batch. On hook or statement failure the batch rolls back,
including callback writes through the same manager. A failed nested operation such as
`insertAll` can mark the batch rollback-only even if the callback catches the exception.
Earlier commits and external effects can survive. To check partial progress, record
candidate IDs before deletion and recheck each with `getById` after failure, especially
if commit failed. With concurrent writers, a missing ID cannot identify who removed it.
Use a caller transaction for all-or-nothing deletion.

Get operators from the same store. Directly constructed operators with separate
managers can time out waiting for connections or locks during callback writes,
even on the same pool. Non-JDBC managers retain per-row deletion. JSON is unchanged.

As of 7.8.0, unordered SQLite and MySQL queries with no filters or only `eq` filters
use SQL for `count()` and `first()`. Both formerly loaded all candidate rows.
Now `count()` calls no `onLoad()` hooks and `first()` calls the hook only on the
returned entity. Offset and limit still apply. Use `list()` if you need to load all
candidates, and specify an order if the identity of the first row matters.

As of 7.8.0, `ne(uuid)` and `in(List.of(uuid))` on a String field compare a UUID
argument as its text. Previously the former kept every non-null string and the
latter matched none. The former now excludes the UUID text and the latter matches
it. Check the selected rows with `list()` before using these filters for deletion.

### Commands (7.8)

As of 7.8.0, when accessible mappings share an argument node and resolve to the same
completion method, the framework calls that method once per completion request for the
node. Previously it called the method once per accessible mapping. Return all candidates
in one call. Named providers still run per accessible mapping and can inspect
`TabCompletionContext.getMatchedMethod()`.

As of 7.8.0, synchronous annotation mappings in modules and connected external plugins
resolve `OfflinePlayer` and every element of `OfflinePlayer[]` by exact online name and then
`Bukkit.getOfflinePlayerIfCached`. A miss stops the entire invocation and sends
`command.error.player_not_found` with the missing name. Default Tab completion suggests
online names without resolving profiles. Previously an uncached name could block the main
thread before validation, even for an asynchronous mapping.

For uncached names use `@RunAsync` or `@AsyncCommand` and schedule any thread-bound work
on the appropriate scheduler. These mappings call `Bukkit.getOfflinePlayer(name)` on a
worker. Processing feedback and timeouts apply to body dispatch, after lookup. If the
sender leaves, the plugin disables or the registration is replaced during resolution,
the pending result is discarded. The unload rules for already submitted bodies still apply.

As of 7.8.0, one sender can have one async player lookup in flight across all commands.
The console and panel count as separate senders. The server admits four at once, including
arrays as one request each. Further attempts receive `command.error.sender_locked` for the
same sender or `command.error.player_lookup_busy` at capacity. Retry once the lookup ends.
The framework rechecks the player's cooldown before dispatch. Before 7.12.2 the cooldown started
only when the body finished; [it now runs from the first check](#commands-7122). Use `@UsageLimit` to
prevent overlapping bodies when the lookup and the body together take longer than the cooldown.

For these parameters, the installed sender, permission, usage-lock and cooldown validators
and their subclasses run before lookup with player arguments unset. Implement
`CommandValidator` directly for checks that need resolved players. These checks now run
after lookup on the dispatch thread, even at order 0, formerly ahead of the defaults.
This may change the first refusal shown. Each group retains its own order.

A cache miss, null result or thrown lookup exception releases any acquired lock, skips
the body and leaves no cooldown. Exceptions are logged and send `command.error.player_lookup_failed`.
**Even in online mode**, an unknown name or network failure can make Paper return an
`OfflinePlayer` with an offline UUID. The async body then runs and the usual cooldown
applies. Before transferring money or banning a player, check `hasPlayedBefore()` for a
prior visit or verify the UUID against your own records.

**Offline mode (`online-mode=false`, no proxy forwarding).** As in online mode, synchronous
lookups match full names case-insensitively. Paper saves up to 1,000 profiles by default
(`settings.user-cache-size` in `spigot.yml`), so previous visitors can miss after a restart.
For a player who is offline, async resolution uses the exact input to derive the offline UUID.
Synchronous `alex` can therefore match cached `Alex` while async `alex` has a different UUID.

### User interfaces and messages (7.8)

As of 7.8.0, a group send or `forEachRecipient` call renders once per resolved locale.
Previously each recipient triggered a separate render. The callback still runs once per recipient.
Argument-free catalogue entries can also share an immutable component across calls until the
catalogue changes. Module authors and external plugin developers should keep arguments stable
during delivery and use separate calls when the text varies by recipient.

As of 7.8.0, a declarative chest click that calls `setState` updates the displayed slots one server
tick after the click, down from three. The handler returns before the rebuild starts. The viewer's
queue can run the handler, one coalesced frame and the backend update in the same tick. Requests
made during a build wait for a later tick. Closing the session discards pending frames. Module
authors and connected plugin developers who need a tick between the handler and a change should
schedule that change explicitly on the viewer's entity context.

As of 7.8.0, a chest grid update reuses unchanged icons instead of rendering every icon again.
Changing the action alone installs the new action without rendering the icon. A different
`ItemSpec`, resolved locale, fallback language or message catalogue version invalidates the
rendered icon. The backend still checks the live inventory and restores changed display copies.
Use immutable message arguments and component values. Pass `counter.get()` to `Arg.number`
instead of reusing a mutable counter. Mutating the same object could previously change the
next render, but a reused icon can now keep its old value.
Use `GridSession.update` to change the picture. Closing the screen releases its cached stacks.

As of 7.8.0, container gestures read the player's stacks as needed and write only the slots and
cursor they change. Previously a successful transfer rewrote all player storage slots and the
cursor. Template gestures never write player items. Keep the inventory and cursor unchanged in
transfer policies and refusal callbacks. An edit can affect a later read or be overwritten on commit.

### Configuration (7.8)

As of 7.8.0, modules and connected plugins can save a nested key directly into
`rules: {}`. Earlier versions refused `saveOperatorMapEntry("rules", "a", "k1")`
when `a` was missing. The call now creates every missing parent under the empty
map and saves only `k1`. Use this call to leave sibling edits in memory.
The call still refuses a write if a parent map is explicitly `null` or if the line
is shared with another entry. It replaces a `null` at the named key itself.

As of 7.8.0, a configuration discovery failure identifies missing constructors,
denied access or the exception type thrown by the selected constructor. Previously
all three messages suggested a missing constructor. If the class declares a
`(String)` constructor, make it accessible and fix any exception it throws.
The framework tries the no-argument constructor only when `(String)` is absent.

### Events and panel (7.8)

As of 7.8.0, the connection executor encodes and sends responder results. Previously this
work ran on the thread completing the future. Module authors and external plugin developers should finish
building the JSON result before completing the future and leave it unchanged afterwards. Replies
run in submission order on that executor. Immediate refusals can overtake queued replies, so match
concurrent requests by `replyTo`. A late reply still belongs only to its original connection.

As of 7.8.0, periodic panel snapshots pause during disconnects and while monitoring is disabled.
Once started, the TPS and CPU sampler keeps running, including for TPS readings in error reports.
With monitoring enabled, the first status and snapshots after reconnect use a fresh sample.

As of 7.8.0, the connection thread renders live log stack traces when it drains the queue.
Keep exception methods such as `getMessage()` nonblocking so they do not delay heartbeats or
replies. Leave exceptions unchanged after logging. Later changes, including suppressed exceptions,
can appear in the panel log. An unreadable trace appears as `[stack trace unavailable]`.

As of 7.8.0, a heartbeat timeout gives the peer three seconds to acknowledge a graceful close.
Previously a silent peer could keep the old socket open indefinitely. The retry policy is unchanged.

As of 7.8.0, startup and successful device login messages use the same localized label as
`/ulticloud status` for a server without a name. Scripts matching `linked as null` should use
the server ID instead. Login callbacks still receive a nullable name.

As of 7.8.0, `EventBus.publishAsync` can use four workers immediately. Previously two
workers handled the queue until it filled. With 256 events waiting, the server thread
now queues further events instead of running handlers inline. Other publishers still
run handlers inline under saturation. A warning reports the backlog depth at most
once every 30 seconds during overflow. Sustained overload can exhaust memory. Reduce
the publication rate or shorten handlers when the queue keeps growing. If the queue
reaches its physical capacity (Integer.MAX_VALUE entries), a server-thread publication
throws `RejectedExecutionException`. Memory may run out much earlier. A queued event
skips handlers removed before delivery, including those of unloaded modules and
disconnected plugins. Later registrations never inherit that delivery. Shutdown stops
new async submissions and allows up to five seconds for running and queued work.
It then discards the remaining queue and interrupts workers. A running handler may still finish.

As of 7.8.0, live player and entity selections can filter before sorting and stop
early for `exists()`. Predicates previously ran in result order. Without a limit,
`first()` scans once and only tests candidates ahead of the current best match.
Predicate order can change and calls can increase or decrease. Keep predicates free
of side effects. Result order is unchanged. With `limit`, evaluation stays ordered
and stops when the limit is exhausted. `forEach` tests each item just before acting.

As of 7.8.0, `TeleportService.delayTeleport` requests the destination chunk
asynchronously at countdown start and uses Paper's `teleportAsync` at expiry.
Previously both steps could load the chunk synchronously. Movement or changing
worlds at identical coordinates cancels a positive countdown. A zero delay skips
movement checks. Disconnect, destination world unload or framework disable
cancels a pending countdown. Once submitted,
Paper owns the move. Allow time for completion before reading history. A successful
completion records the pre-move position and signals success only for a still-online player
while the framework is enabled. Immediate teleports remain synchronous.

### Module loading (7.8)

As of 7.8.0, entity discovery still covers the whole JAR of a module or connected external
plugin. Previously it tried to load every class. It now skips classes whose constant pool
rules out `@Table` and still tries to load classes it cannot inspect. Only candidates count
toward the warning above 1,000 classes or contribute to `ULTI-6017` during entity discovery.
Check optional integrations separately if you relied on this scan to report linkage errors.

As of 7.8.0, two `@Bean` methods with the same primary name in one module or connected
external plugin produce a warning naming the bean and both methods. The later registration
still wins. Previously the replacement was silent. Aliases do not trigger the warning.
Remove the replaced method if unused. If you need both, give them distinct primary names
and update named lookups. For a shared type, give the preferred implementation a higher
`@Service(priority = ...)` or look up beans by name. Otherwise injection by type can be
ambiguous. The next minor release will refuse to start the affected module or connect the
affected plugin if the primary names still collide.

As of 7.8.0, a generic or covariant `@Bean` factory and its compiler-generated bridge in
the same configuration class count as one declaration. Previously the factory ran twice.
It now runs once in modules and connected external plugins. Remove any workaround that
discards the first result. A bridge that alone exposes an inherited factory still runs.

As of 7.8.0, `@EnableAutoRegister.scanPackage` is deprecated. Existing modules keep their
scan scope. To scan the same packages for components, configuration entities and converters,
list all required roots, including the main package if needed, in
`@UltiToolsModule(scanBasePackages = {...})`. Keep the old declaration if only configuration
entities and converters should use the extra package.

As of 7.8.0, a type lookup in a module or connected external plugin considers newly published
singletons even when their runtime types expose extra interfaces. Previously a cached result
could hide a supplier's first product or a post-processed bean. A higher-priority candidate
can now win and a tie can raise an ambiguity error. Use distinct priorities or look up the
intended bean by name.

## 7.7

If your module depends on 7.7.2 behavior, declare at least `api-version: 772`.
An external plugin using `UltiToolsAPI.connect(this)` should document the minimum
UltiTools release separately. Its Paper `api-version` does not enforce this floor.

### Additional changes in 7.7.2

As of 7.7.2, module authors and external plugin developers using `Query` must complete
each `where` or `and` with a comparison before calling `list()`, `first()`, `exists()`
or `count()`. An unfinished condition throws `DataAccessException` (`ULTI-3007`).
SQLite and MySQL reject unknown columns immediately at `where` or `and` with the same error.
For JSON, an in-memory filter such as `in` reports an unknown column only when a row
reaches that filter. Use mapped columns. Supply a non-null operand to each comparison.
Passing `null` to `ne`, `gt`, `gte`, `lt`, `lte` or `in` also throws `ULTI-3007`.
A stored null no longer satisfies `lt` or `lte`.
No migration period, because an incomplete or invalid filter could silently select more rows than intended.

As of 7.7.2, the default `mysql.connectionTimeout` drops from 30000 to 3000 ms.
Upgrading preserves the value in `config.yml`, even if nobody edited it. To use the shorter
timeout, manually change `mysql.connectionTimeout` from `30000` to `3000` in that file.
If `mysql.failFastMillis` is absent, the framework uses 5000 ms.
After two consecutive connection failures, acquisition fails immediately
during that interval, then one caller probes for recovery. Set it to zero to disable
the cooldown. Both settings apply to modules and connected external plugins.
Changes to either setting require a server restart. `/ul reload` does not rebuild the connection pool.
No migration period, because each synchronous call during an outage could stall its caller for another 30 seconds.

The following 7.7.2 changes have detailed recovery instructions alongside the older contracts.

- [Primary-key updates, query deletion, stored SQL keys and MySQL Unicode](#behavioral-changes-that-need-no-migration-period)
- [Unreadable JSON files and suspended transactions](#json-transactions-630--staged-atomic-and-durable)
- [SQLite write-ahead logging and conflicting writes](#sqlite-lock-waits-under-native-profiling-planned-for-632)
- [Custom command parsers after reconnection](#replies-ownership-and-lifecycle)
- [Parent and child assignments](#writing-operator-files-a-module-manages) and [strict YAML writes](#strict-single-file-module-yaml-publication-640-opt-in)
- [Duplicate YAML locations](#declared-types-whole-map-keys-and-persistence) and [panel editor refusals](#known-limitations-631)

### SQLite and MySQL string IDs (#1441)

As of 7.7.2, string IDs are written literally. Existing IDs are left unchanged because an escape
sequence can also be a literal key. Before resuming writes, stop all writers and back up
the database. Compare stored IDs with the original keys from a trusted source. Check for
collisions with existing keys and among proposed replacements under the database collation.
Resolve conflicts before renaming confirmed keys and their references in a transaction.
Verify lookups by the original IDs before committing. Roll back on any mismatch.

As of 7.7.3, SQLite and MySQL bind a `java.util.UUID` argument to a mapped
Java `String` field as `uuid.toString()` in `update(column, value, id)` and
`WhereCondition` comparisons (#1636). MySQL could previously reject writes
and lookups because Connector/J serialized the UUID. Other argument types
retain their 7.7.2 behavior. Upgrading does not retry failed writes or
repair damaged rows.

### JSON conditions and row identity

- As of 7.7.2, JSON string equality for modules and external plugins preserves spelling (#1453).
  If you relied on `"007"` matching `"7"`, use a numeric field for numeric comparisons or
  normalize text before storing and querying it. String ranges use text order, so `"10"`
  sorts before `"2"`. Literal text conditions compare decoded characters.
- As of 7.7.2, each row must satisfy every condition independently of entity equality (#1458).
- As of 7.7.2, JSON `WhereCondition` filters and `getLike` use the storage key for `id` (#1459).
  In-memory `Query` filters and ordering use `getId()`, including derived IDs.
  Keep that value stable across serialization and lifecycle hooks. JSON rejects a field
  update that changes the effective ID. A non-null ID that differs from the filename
  prevents the table from opening (#1457).
  No migration period, because conflicting row identities could make a later query delete the wrong row.
  Repair the ID or filename from a trusted backup before reopening the table.
  If a load hook returns a different non-null ID,
  `getAll`, `page` and `getLike` throw `DataAccessException` before returning the row.
  Legacy rows with null IDs remain readable. `Query.delete()` still refuses to delete them.

### Relational existence checks

As of 7.7.2, a failed SQLite or MySQL query in `exist(conditions)`, `exist(entity)` or an
equality-only `Query.exists()` throws `DataAccessException` with the SQL cause (#1455).
A successful query with no match still returns `false`, as does `exist(entity)` with a
null ID, which skips the query. Modules and external plugins that need to recover should
catch `DataAccessException` and defer any dependent write or one-time action until a
retry confirms the row is absent.
No migration period, because a false negative could trigger a duplicate insert or repeat a one-time grant.

### Stored nulls in mapped entities (#1456)

As of 7.7.2, JSON, SQLite and MySQL return an explicitly stored null as `null` for reference fields,
even when the field has an initializer. A missing property in an older JSON document or a
null for a primitive field leaves the field as Gson constructed it. Give the entity a no-argument
constructor if you rely on field initializers. Otherwise Gson may bypass initialization, leaving
reference fields null and primitives at their Java defaults.

For existing rows, SQL cannot distinguish a newly added nullable column containing `NULL`
from an explicitly cleared value. If your module or plugin relies on an initializer for those
rows, backfill the intended values when adding the column.

### Declarative GUI render nodes (experimental)

Keyed `RenderNode`s compare by key and unkeyed nodes compare by slot.
As of 7.7.2, a keyed node never equals an unkeyed node (#1502). Compare `getSlotIndex()` explicitly
when matching positions. Pass the actual child instance to `removeChild`. An equal
but distinct node leaves the tree unchanged.
No migration period, because equal nodes could have different hash codes and removing a child could detach its sibling.

### Concurrent data operator lookups

As of 7.7.2, if two callers request the same MySQL or SQLite operator for the same plugin
and entity, the second can receive `DataAccessException` while initialization is in progress,
even when the database is healthy. Previously it waited. This applies to both
`UltiToolsPlugin.getDataOperator` and `UltiToolsAPI.getDataOperator`. Retry the lookup after
the first attempt finishes. A successful attempt supplies the shared operator. After a
failure, the next lookup starts a new attempt.
No migration period, because a stalled table creation operation could block every caller waiting for that operator.

### Adding mapped SQL columns (#1447)

As of 7.7.2, opening a SQLite or MySQL operator for a module or external plugin checks the
table and adds missing mapped columns. Existing columns are never renamed, changed or
dropped. The database must allow schema changes when a column is missing. On MySQL, grant
the account the necessary `ALTER` privileges or add the column before upgrading.

Make new columns nullable or specify a SQL `DEFAULT` in `@Column(type = ...)` for existing
rows. A Java field initializer does not supply a database default. Inserts bind mapped fields
explicitly, so a Java `null` writes SQL `NULL` and can violate `NOT NULL` even with a default.

If an addition fails, the operator refuses to open and names the table and column. As of 7.9.0
it still opens if another server has added the column in the meantime. Correct
the definition or permissions and open it again. The check skips columns already added.
SQLite additions made inside a transaction roll back with it.

### Storage returns and item delivery

As of 7.7.2, each stack in an undelivered batch or a framework delivery result respects
its own maximum stack size. Modules and external plugins that need totals must sum similar
stacks within each contributor's batch. `ContainerChanges` still reports aggregate amounts.

### Configuration maps and directory registration

As of 7.7.4, modules and connected external plugins can add successive entries to an
empty map setting with `saveOperatorMapEntry` or `save()`. The empty value stays `{}`.
When the write owns that map, the first entry goes on its own indented line.
An older file such as `rules: {first: hello}` still blocks a single-entry write that
would change the line holding another entry. Back up the file, put each entry on its
own indented line under `rules:` with its original value, then run `/ul reload` and retry.
If the operator requests a complete replacement, `saveOperatorChange("rules")` can
write the whole map without a hand edit. It writes the in-memory contents, so it can
overwrite hand edits made since the last read and may leave the map inline.

As of 7.7.4, repeating `ConfigManager.register(module, entity)` for a directory
keeps instances of the same class, loads new files and rebuilds entries whose class
changed. Registering while a file is absent drops its entry, so registering after
recreation loads a fresh instance. Deleting and recreating a file between calls looks
like an edit. Call `reload()` on the retained instance or run `/ul reload` to read it.

### Scanned components

- As of 7.7.2, a module or connected external plugin fails to start if two different scanned components
  resolve to the same bean name. Give them distinct names with `@Service` or `@Component` and
  update named injections accordingly. Repeated scans of one class and explicit programmatic
  replacement remain supported.
  No migration period, because the later scan could silently replace a service, command or listener.
- As of 7.7.2, a subclass that inherits component status also inherits the declaring component's
  `@ConditionalOnConfig` unless it defines its own condition. Declare a separate component
  stereotype on the subclass if it should register independently.
  To resolve a default name collision while keeping the inherited condition, rename the subclass
  or repeat the same `@ConditionalOnConfig` when adding a named `@Service` or `@Component`.

### Gson tree fields in SQL text columns (#1602)

As of 7.7.2, SQLite and MySQL read Gson tree fields from JSON text. SQL NULL remains Java
`null`. For `JsonElement` and `JsonPrimitive`, an older bare string such as `true`
is indistinguishable from a stored boolean. The reader uses the JSON type when it
fits the field. Check such rows against the intended type before resaving them.

New writes keep ordinary strings bare and quote strings that would otherwise
change type or value. String equality accepts both bare and quoted values. If
ambiguous strings can approach a MySQL column's length limit, allow room for
JSON quotes and escapes. Use `@Column(type = "TEXT", value = "payload")` for
long values and widen existing columns separately where needed.

### Bean registry lifetime and instantiation extensions

- `UltiToolsAPI.getBeanRegistry(this)` rejects lookups as soon as external plugin disconnection
  starts. It distinguishes a connection in progress from an unconnected plugin. Use a registry
  only while the external plugin is connected or the module is loaded.
- For modules and external plugins, a bean instantiation extension can still supply an unproxied
  instance with AOP annotations. A warning names the bean once; advice does not run. Return
  `null` from `existingInstance` to let the container construct the proxy.
- When creation from a bean definition loses a race with container shutdown, the refusal is now
  logged at `INFO` rather than `SEVERE` (#1349).
- As of 7.7.1, this also applies when an `@PostConstruct` callback's bean lookup loses that race,
  including when the lookup is in another container.
- As of 7.7.1, the missing-proxy warning says that returning `null` from `existingInstance`
  lets the container construct the proxy only if it has a matching AOP advisor.
- As of 7.7.1, replacing a singleton's last registered name in a container removes all local
  type bindings to that instance, including a definition's declared type when it differs
  from the instance's runtime class. A remaining name preserves the instance's bindings.

### Render node ownership (experimental)

As of 7.7.2, `RenderNode.addChild` throws `IllegalStateException` if the child already
has a parent, even the same parent (#1537). To move a child, call `removeChild` on its
current parent before adding it to the new one.
No migration period, because a child in two lists could lose its parent link when either list was cleared.

### Framework diagnostics

- As of 7.7.4, diagnostics clarify configuration registration, construction and ownership. After a failed SQLite or MySQL commit (ULTI-3006), the outcome is unknown. Re-read the affected data or use a conditional write before retrying.
- As of 7.7.4, `/ulticloud status` localizes the connection detail and both login forms
  use the same unnamed-server label as status. If UltiCloud rejects the active credential
  while a different one is saved, `/ulticloud reconnect` advises restarting to load it.
  Logging out would revoke the saved credential.
- As of 7.7.4, `@Transactional(readOnly = true)` on SQLite skips the unsupported JDBC
  read-only hint and no longer logs `Failed to set read-only mode` for each transaction
  (#1689). SQLite still permits writes. MySQL still receives the hint and JSON still
  rejects writes.
- As of 7.7.3, the bundled Chinese catalogue translates the update notice shown to operators
  on join and 23 previously English UltiCloud messages for login, status, help and panel refusals.
- As of 7.7.1, a module that loads without `@UltiToolsModule` or `@EnableAutoRegister`
  logs one `ULTI-6000` warning. The module still loads and scans beans; commands, listeners,
  and `@ConfigEntity` classes are not registered automatically. To keep intentional manual
  registration without the warning, declare
  `@EnableAutoRegister(cmdExecutor = false, eventListener = false, config = false)` on the
  module's main class. Plugins using `UltiToolsAPI.connect(this)` are unaffected.
- Module authors and external plugin developers see parameter types in `ULTI-4021`, so warnings
  about invalid async processing message keys identify the affected overload.
- Scanned executors with composed class-level `@CmdExecutor` and `@CmdTarget`, including inherited
  class-level declarations, now follow the same composition checks and default validators as directly
  annotated executors. On mappings, narrow the sender target rather than widening or switching it.
- Startup scan warnings use a specific diagnostic carried by the cause when one is available.
  The error-report collector retries attribution after transient JAR lookup failures and reports
  pending queue drops at an eligible deduplication reset, even without a panel drain.

### Module activation and listener ownership

- As of 7.7.4, if module assembly fails or `registerSelf()` returns `false` or throws, the framework
  releases commands, aliases and Bukkit listeners registered for that instance through
  `CommandManager` and `ListenerManager`. Other owners keep their registrations. The
  failed module's `onUnregister()` does not run. Clean up direct Bukkit registrations
  and temporary listeners yourself on failure. External plugins using
  `UltiToolsAPI.connect(this)` have no module activation hook.
- As of 7.7.4, when two hosts register the same listener instance through
  `ListenerManager`, Bukkit delivers each matching event once instead of twice.
  The shared registration stays active until the last host unloads.
- As of 7.7.4, if an external plugin also registers that listener directly with
  Bukkit under its own `JavaPlugin`, `UltiToolsAPI.disconnect(plugin)` removes
  only the framework's registration. Unregister the plugin's own entry separately
  if it should stop receiving events before the plugin is disabled.
- As of 7.7.4, temporary listeners created with `TempListener.common(...)` or
  `SimpleTempListener` ignore unrelated events on a shared Bukkit handler list before
  invoking the filter or handler. Explicit and automatic unregistration affect only
  that list. This applies to modules and external plugins.

### Live module registration

- As of 7.7.3, both overloads of `PluginManager.register(...)` reject a replacement
  with the same main class if the versions compare equal (including `1.0` and `1.0.0`)
  or either version is `null`. Lower versions were already rejected. Only a strictly
  higher version can replace the running module. On refusal, registration returns
  `false` with `ULTI-6021` before building the incoming beans. The original module keeps
  its commands and registrations. The class overload constructs the candidate before
  this check, so resource extraction and configuration loading may already have run.
  The framework releases the rejected candidate's configuration registrations.
  No migration period, because equal versions could leave two copies active with conflicting commands.
- As of 7.7.3, live registration uses the instance's fully qualified class name when
  `getMainClass()` returns `"unknown"` or `null`. A higher version of an unrelated
  module without a declared main class no longer unloads the first module. The public
  getter, startup JAR selection, `/upm update` and `UltiToolsAPI.connect(this)` are unchanged.

### Command alias completion

As of 7.7.3, when a Brigadier alias redirects directly to a module or connected external
plugin command, player completion hooks receive the alias without the command slash (#1551).
For `/short info ch`, the executor's `suggest` label and a named provider's
`TabCompletionContext.getCommandName()` are both `short`. The arguments remain `info` and
`ch`, and accepting `choice` replaces only `ch`. Paper copies the command tree for aliases
declared with `@CmdExecutor(alias = …)`, so their completion behavior is unchanged.

Known limitation (#1654). If an explicit redirect's alias itself starts with `/` and
completion parses from cursor zero (for example, the console or `Command#tabComplete`),
the hook loses one literal slash. For the alias `/short` it receives `short`. The
replacement range is unchanged. Use an alias without a leading slash for these entry points.

### Embedded data packs

- As of 7.7.0, UltiTools refuses the whole module if a declared embedded pack's root
  `pack.mcmeta` contains `filter`, even if the value is empty. This applies to JARs and
  to class-directory modules. A filter can hide vanilla world-generation files even when
  the pack adds none, so it is subject to the same startup restriction. To remove a
  vanilla recipe, module authors should instead call `Bukkit.removeRecipe` at runtime.
- Same-named tags in different registries count separately in startup summaries and
  removal warnings; repeated declarations in one registry do not. Neither change applies
  to packages owned by external `JavaPlugin` consumers of the framework API.

### Pending module changes

- `/upm uninstall` scans and hashes candidate JARs off the Paper server thread. It still
  replies on the server thread and does not unload a running module.
- As of 7.7.1, `/upm update all` announces each module when its staging starts. It still
  sends the ordered outcomes and totals together after staging the attempts.
- Transaction records are forced to disk before their atomic replacement. The containing
  directory is not forced, so an abrupt system failure may still lose the latest rename;
  check `/upm pending` after restarting.
- Newly recorded failures use a message key and file names, not absolute paths, in the
  pending list and panel. The panel still receives text; saved legacy reasons remain
  readable. Startup logs keep details needed for diagnosis. These administrative changes
  do not change how module authors or external plugin developers call the framework API.
- As of 7.7.1, the record also stores the plain-English reason with file names only so
  7.6 can display it after a downgrade. The live pending list skips a hand-edited
  record with an invalid message key without hiding other readable records. Do not
  edit the transaction journal by hand; at startup a warning identifies the unreadable record.

### Selection and UI lifecycle

- For module authors and external plugin developers, `Entities.near` includes loaded
  zero-size entities exactly on the radius boundary. The exact distance test still
  excludes entities outside the sphere.
- A dialog does not prepare the inventory or open for a player who died or disconnected
  before presentation. The session ends as `INTERRUPTED` or `DISCONNECTED`, respectively.
- External callers requesting the event bus or data operator after the framework stops
  get an `IllegalStateException` instead of a null-pointer failure. Module-facing API
  signatures are unchanged.

### Panel runtime

- Remote teleports that outlast the 25-second reply deadline are logged as `UNKNOWN` in the remote
  action log. Their eventual outcome is recorded separately, without sending a second reply.
- As of 7.7.1, enabled error reporting queues JUL `SEVERE` and mirrored Log4j `ERROR` exceptions
  only for a linked server, even with live logs off. A valid credential saved in the current
  location allows capture during startup before the first connection. When upgrading directly
  from before 6.3.0, startup errors before the old credential layout is migrated are logged only
  locally. Before connection or after a detected disconnect, the queue retains up to 200 reports
  in memory for the same link, subject to deduplication, sampling and batch limits. It waits for
  the gateway to accept `errors` and retains a report if the socket refuses it. There is no gateway
  acknowledgement: if the socket accepts a report after the network stops carrying traffic but
  before the heartbeat detects the disconnect (about 90 seconds), that report may be lost.
  Unlike in earlier versions, errors before the first link or after administrator logout are not
  queued. Unsent reports from a previous link are not sent to the next one. Local logging is
  unchanged. Without a compatible console mirror, native Log4j exceptions cannot be reported from logs.
- As of 7.7.1, `/ul reload` refreshes live log levels, logger exclusions for both the live stream
  and log-based error reports, all `error-reporting` settings (including the deduplication timer
  period), and remote action-log rotation. No restart is required.
- The unused `ultipanel.logging.batch` keys are no longer shipped in `config.yml`. Existing copies
  may keep or remove those keys; the framework ignores them and does not remove them from existing files.
- Responder versions use the leading dotted numeric core, after an optional `v` prefix. Both
  `2.0rc1` and `2.0-rc1` declare `2.0.0`, not `2.0.1`.
- As of 7.7.1, this documentation explicitly records the existing fallback: with no leading
  numeric core, versions such as `R1.2` or `build-5` advertise `0.0.0`.

### Player-link completion delivery

- If a player-link completion arrives before startup has finished and no handler is registered,
  the framework defers it until server startup completes. Modules and external plugins can still
  register the handler during enable. After startup, the existing no-handler results apply.
- As of 7.7.1, this documentation clarifies that startup deferral applies only to completions.
  An expiry without a handler is dropped with a warning and the gateway does not retry it. If
  UltiTools is enabled after Bukkit has already fired `ServerLoadEvent`, a handlerless completion
  can stay deferred for that run because no startup-complete signal reaches the framework.

### Real-server test kit (experimental)

- For both module authors and external plugin developers, `@UltiToolsServerTest` requires the
  resolved UltiTools-API JAR and `ultitools-testkit` to share a major.minor version, like the
  in-process layer. Patch versions and snapshot suffixes do not have to match.
- Missing EULA consent still skips by default. The opt-in `ultitools.test.requireServerTests`
  turns missing consent into a setup failure. A class skipped before launch no longer creates
  a run directory; its skip is still recorded by JUnit.
- Optional Paper JVM arguments, the Paper cache path and probe timeouts can be configured for
  both project kinds; all three retain their previous defaults. Probe timeouts do not cancel commands.
- As of 7.7.1, an invalid probe timeout or an invalid `ultitools.test.paperCacheDirectory` path string
  fails setup with `ULTI-TEST-SERVER-002` before creating a run directory or downloading Paper.
- As of 7.7.1, if the log probe fails, `assertNoErrors()` reports existing unallowed log entries in the
  diagnostic's “What happened” section. The underlying cause (for example, `TimeoutException`) is
  now the direct cause instead of a second copy of the probe diagnostic.
- As of 7.7.1, a bare tagged label such as `[Plugin] Error: status` below `ERROR` or `SEVERE` does not
  open a stack trace. If frames immediately follow it, the first frame opens the entry, so allow-listing
  the status text does not match it. Class-shaped text such as `[Plugin] ConfigError: status` can still
  be reported as a header when followed by a frame. Pass the exception object to the logger rather
  than printing your own frames below a status message.
- `assertCommandRegistered` accepts one leading slash and still matches case exactly. Descriptor
  preflight accepts duplicate keys with the last value winning, as Paper 26.3 does.

### In-process test kit diagnostics

- For module authors and external plugin developers, a `TestTime.advanceTicksAndAwait` timeout
  includes asynchronous `@Scheduled` failures logged by the framework during that call.
  A fresh completion signal is still required.
- As of 7.7.1, the timeout cause contract is documented: if an asynchronous task failure was
  observed, the first task exception is the cause of the `AssertionError`, and the
  `TimeoutException` is suppressed. Otherwise, `TimeoutException` is the cause. This behavior
  was introduced in 7.7.0.
- Failed test-field bean resolution in a listed module reports `ULTI-TEST-INPROC-006` with the
  original container exception as its cause. This does not extend field injection to external
  plugins' containers.

## 7.6

### Public bean registry

- Module authors can use `UltiToolsPlugin#getBeanRegistry()` for manual bean registration and
  lookup once the framework has created their module container.
- External plugin developers can use `UltiToolsAPI.getBeanRegistry(this)` after
  `UltiToolsAPI.connect(this)` succeeds. Requesting the registry without a connection throws
  `IllegalStateException` with connection guidance.
- Both accessors return `com.ultikits.ultitools.context.BeanRegistry`, which is covered by the
  public API compatibility policy. It exposes registration and single-bean and collection
  lookup, not container internals such as prototype configuration. Resolution behavior is unchanged.
- `UltiToolsPlugin#getContext()` and `ExternalPluginAdapter#getContext()` are deprecated for
  removal as of 7.6.0 and retain their signatures and return the same `SimpleContainer` for now.
  `BeanRegistry` has no public equivalent for container introspection such as `containsBean` or
  `getBeanNamesForType`; move supported registration and lookup to the registry and avoid relying
  on those container internals.

### Selection API (experimental)

- The selection API first ships in 7.6.0. Module authors and external `JavaPlugin` developers
  can use `Players`, `Entities`, and `Chunks` directly. An external plugin declares UltiTools as
  a dependency but does not need `UltiToolsAPI.connect(this)` for selections.
- The online roster entry point is `Players.online()`, backed by `Bukkit.getOnlinePlayers()`.
  `SingleSelection.orElse` accepts a null fallback and can return null if the selection is empty.
- Live queries and operations on handles that access Bukkit must be called on the thread that
  owns the queried worlds and entities; on Paper this is the server thread. If Folia support is
  declared later, only the implementation will be relaxed; this ownership contract stays.
  Snapshots fix the membership and can be read from another thread, but do not make live Bukkit
  objects thread-safe.
- The `com.ultikits.ultitools.selection.internal` package is `@ApiStatus.Internal`. Any classes
  that remain public there are only public for cross-package calls within the framework. Use
  the types in `com.ultikits.ultitools.selection`, not the implementation classes.

### Player-link completion delivery

Delivery behavior is unchanged. At-least-once delivery applies from the gateway to the framework
within 24 hours of completion (`deliver_until`), not to handler calls. A completion not delivered
within that window is discarded, for example if the server stayed offline the whole time.

Redelivery replays a retained receipt without calling the handler; across a restart, the receipt must
have reached disk. Without a receipt, only a handler registered at delivery can be called. If none is
registered, the framework records and replies with a no-handler result. Once the gateway receives
that result it stops redelivering, and a handler registered later does not receive the completion.
See [7.7](#77) for deferral of handlerless completions during startup.

A shutdown that prevents the result from being saved can cause another call for the same completion.
Module and connected external plugin handlers should deduplicate side effects by
`LinkCompletion#completionId()` and keep the deduplication state across restarts for at least 24 hours.

### Chest UI: storage container gestures

- If an `onChange` listener drains the container before a deferred `end()` runs, the pending
  `end()` completes with `EndOutcome.DRAINED` without attempting to return the drained items.
- Every bound-slot transfer checks `InventoryView` object identity, not just gestures whose rollback
  can restore a snapshot. A server fork that returns a new view object on each `getOpenInventory()`
  call refuses all bound-slot transfers.
- Known limitation: writes to the viewer's cursor, player inventory slots, and offhand are not
  atomic. These are server setters called by the framework, not hooks that module authors or
  external plugin developers implement. Paper's setters do not throw during normal play. Only a
  server implementation whose setter throws is affected: the framework cannot guarantee item
  conservation in that case, and items may be lost or duplicated.

### Framework diagnostics

- If dependency initialization fails after the message catalogue is loaded, the framework emits
  buffered catalogue and override warnings before propagating the original failure. Successful
  startup keeps the existing log order.
- The legacy `lang/` notice escapes literal backslashes and Unicode format characters in the
  displayed paths. It does not modify files or inspect external plugin data folders.
- A full error-report queue logs the first rejection without waiting for a drain. Admission and
  requeue drops share a limit of one log line per second; later drops are counted toward the
  next eligible log line.
- Both module authors and connected external plugin developers get the same registration warnings.
  Composed `@CmdExecutor` annotations are recognized on command beans without warning about the
  annotation declaration itself. Factory-created beans and in-process test replacements do not
  trigger constructor `@Autowired` warnings; method warnings are unchanged.

### Bean creation and lifecycle ownership

- Module and connected external plugin registries serialize first-time singleton creation per
  container, including callbacks on the caller's thread. Looking up an already published bean
  does not wait for creation. In 7.5, another thread could get an early reference to a singleton
  still being created from its definition. In 7.6, that lookup waits for creation to finish.
  Concurrent registrations of the same instance still assemble it once, and the new binding is
  invisible until assembly finishes. Closing does not wait for creation; if close wins the race
  with publication, creation fails.
- While a container is closing, a lookup that would create a singleton or an attempt to register
  a new instance throws `ContainerException`. This also applies to calls from `@PreDestroy`.
- Concurrent first lookups of mutually field-injected singletons still resolve to the same
  instances when the cycle could be resolved in 7.5. Constructor and supplier cycles without
  an early reference still fail with `CIRCULAR_DEPENDENCY`.
- Known limitation: Do not synchronously wait in a creation callback for another thread that
  needs to create an unpublished singleton in the same container, including by calling
  `registerSingleton` with a new instance. The threads can wait for each other, even when they
  need different beans. Looking up an already published bean is unaffected.
- Extension callbacks run on the bean creation thread, which need not be the Paper main thread.
  Prototype creation or creation in different containers can invoke extension callbacks
  concurrently. Return a fresh object for each prototype or `null` to use normal construction.
  A repeated prototype instance is now refused before another injection or initialization pass.
- A child container's internal named singleton supplier returning an ancestor-owned object
  binds an alias to the ancestor's published instance. Only the ancestor destroys it.

## 7.5

See also [error-report ownership caching](#error-report-ownership-and-text-bounds-as-of-650).

### Shutdown errors

- As of 7.5.0, if a `VirtualMachineError` (including `InternalError`, `OutOfMemoryError`, `StackOverflowError`, and `UnknownError`) escapes a framework teardown step, UltiTools rethrows the first such error to Paper after attempting the remaining steps in order. Paper logs it at `SEVERE` and continues its own cleanup. Other teardown failures still only log. During this shutdown, failures inside a module's `onUnregister()` or a module or external plugin's framework-managed `@PreDestroy` callback are still caught and logged by the framework, not forwarded to Paper.

### Bean instantiation extensions

- `com.ultikits.ultitools.context.BeanInstantiationExtension` is public API and is covered by the
  binary compatibility gate. A module or an external plugin calling `UltiToolsAPI.connect(this)`
  opts in with a `META-INF/services/com.ultikits.ultitools.context.BeanInstantiationExtension`
  descriptor in its own JAR or compiled class directory. No descriptor means no change to container
  behavior. The container does not create an AOP proxy for an instance supplied by a provider, so
  annotations such as `@Transactional` do not add advice to an unproxied instance. A provider may
  also filter constructor candidates to a non-empty subset but cannot change the selection rule:
  no arguments first, otherwise most parameters. Discovery failures are logged as warnings and
  ignored. An exception from either callback fails creation of that bean. An invalid candidate list
  fails bean creation with a diagnostic naming the provider and bean.
- Modules share a class loader: if two modules declare the same provider class name, both use
  the copy from the first module JAR containing that class in filename order, regardless of module
  initialization order. That copy is used even if the bundled adapter versions differ. Use the same
  adapter version across modules or relocate its package when bundling it. This caveat applies only
  to modules; connected external plugins use their own plugin class loader.

### Ancestor-owned singleton aliases

- In a module or an external plugin connected through `UltiToolsAPI.connect(this)`, a `@Bean`
  that returns a singleton already managed by a parent or other ancestor adds only local names
  for the ancestor's published instance. This also applies when `existingInstance` supplies the
  object for a singleton definition. If the ancestor published a replacement, registering the
  original object aliases the replacement, not the original.
- The child does not run bean post-processors, field injection, or `@PostConstruct` again.
  Unloading the module or disconnecting the external plugin removes its aliases without running
  the borrowed instance's `@PreDestroy`. The owner still destroys the instance once when it
  closes. For resources that need their own child-container lifecycle, return a new instance
  rather than relying on re-registration of an ancestor's service.
- Unlike in v7.4, the child container's resource registration view (`getSingletonValues()`)
  omits borrowed singletons registered as local aliases, so the child does not register their
  `@Scheduled` tasks, `@PlayerCache` caches, or `@ModuleEventHandler` handlers or validate their
  configuration bindings through that view; unloading a module no longer calls `unregisterBean`
  for such a root service.

## 7.4

### Chest UI: repeated clicks

Use `GridItem.repeatable()` or the `repeatable()` builder method of `ItemDisplay` and `TextButton`
to bypass the 250 ms same-slot left-click throttle for that icon. Existing icons keep the throttle.
A vanilla double-click can run a repeatable icon's action twice if the client sends two `LEFT` events;
the `DOUBLE_CLICK` event itself is still cancelled.

### Chest UI: storage container gestures

- `ContainerSpec.Builder.allowGestures(...)` enables double-click collect, offhand swap, and cross-area drag per storage container. All three are off by default. The framework keeps the native event cancelled; if any bound transfer is refused or only partially allowed, the entire gesture leaves the container and viewer items unchanged.

### Commands: verbatim arguments and permission diagnosis

- As of 7.4.0, module and external-plugin commands can opt a single `String` or an argument backed by a registered `TypeParser` into verbatim input with `@CmdParam(value = "name", raw = true)`. It preserves quotes and backslashes but stops at whitespace. Default and greedy parsing stay unchanged.
- A raw parameter without a continuation is advertised as greedy only to avoid red highlighting; extra tokens are still rejected. With a continuation, the client sees a word and can offer further completions after a word it can parse. The vanilla client still submits inputs that it marks red.
- Known limitation: A no-break space (`U+00A0`) can stay inside a single raw token sent by a player. Paper's console dispatch (`normalizeSpace`) and the panel's remote-command normalizer (`canonicalCommandLine`) turn it into a regular separator before parsing, so the same text can split into two tokens.
- As of 7.4.0, when matching a permission-restricted branch for a reply, the framework reads custom argument tokens without calling the registered `TypeParser`. That reply does not establish that the parser would accept the value. Since 7.3.0, senders who can use the root may confirm a guessed subcommand exists and learn its permission; do not rely on mapping permissions to keep branch names secret.

### Commands: error handling and failure reports

- Refusal and completion hooks still release `@UsageLimit` locks when validation, parameter binding, scheduling, or another hook throws an `Error`. When an earlier failure is already propagating, later hook failures are attached to it as suppressed.
- A command-body failure, including an `Error`, stays within the dispatch as in 7.3. It is reported once, using the executor's module attribution when available. Its `SEVERE` log still appears in the console and panel log stream without creating a duplicate error report.

### Error reports, notifications and message references

- A full error-report batch no longer consumes the first report outside its drain window. Pending reports remain eligible for later batches.
- Chat, title and subtitle notification sounds play immediately on the player's owning thread, or on the player's next tick when submitted from another thread. Text delivery is unchanged. If the player leaves or the framework cannot deliver a deferred sound during shutdown, the sound is skipped without a scheduling exception reaching the caller.
- Modules write `messages/reference/` only after successful activation. Refused modules neither create the reference directory nor change existing copies. The timing for external plugins is unchanged.

### Player-link event handlers

Completion and expiry callbacks for modules and external plugins use the handler registered when the worker
delivers the event. A handler removed while the event is queued is not called; a handler registered after arrival
can receive it if registered before delivery. With no handler, completions keep the existing no-handler result,
and expiries are dropped with a warning and no reply.

### Container re-registration

- Registering an instance already managed by the same container, including returning it from an
  `@Bean` method, now binds another name without rerunning bean post-processors, field injection,
  or `@PostConstruct`. Code that relied on re-registration to repeat initialization should call
  its own initialization logic explicitly. An alias no longer replaces an existing by-type
  binding: if A and then B are registered for the same class, aliasing A still leaves B bound by
  type. Use `registerType` to replace that binding explicitly. `@PreDestroy` still runs once per
  managed singleton instance. Once a named singleton supplier has produced an instance and the
  container has published it, that instance is already managed; passing the same object to
  `registerSingleton` adds only a name and does not assemble it.

### Documentation-only notes

- **Notification boss bars.** If the framework is disabled through a plugin manager or `/reload` while players stay online, visible bars stay until those players reconnect. Restart the server instead.
- **Diagnostic message fallback.** If looking up or rendering a framework message throws a `RuntimeException`, console, panel and UltiCloud diagnostics can show only the message key (`namespace:path`), without its arguments. This can happen during failed startup or late shutdown. Class-loading errors and other `Error`s still propagate.
- **Asynchronous command unload.** A timeout watcher can keep its command context after a module unload until the body finishes, the timeout fires, or the scheduler retires it. This can delay reclaiming the module's class loader; it does not keep the module active.
- **Repeating entity tasks.** On Paper 26.3, a repeating task can still run during a player's death animation because Paper has not yet retired the entity. Check `isDead()` inside tasks that must skip dead players.
- **External plugin disconnect.** A custom plugin manager firing `PluginDisableEvent` off the server thread can leave the old connection registered, blocking a later `connect` under the same name. Use normal server-thread disable. A call to `disconnect` from the plugin's own in-flight registration is a no-op; call it after `connect` succeeds.

  After disconnect, `Bukkit.getCommandMap().getCommand(name)` may still return a wrapper that cannot
  execute the disconnected plugin's command. Use `UltiToolsAPI.isConnected(plugin)` to check the
  connection instead. Paper creates the wrapper on each lookup from the current Brigadier node, and
  UltiTools registers command nodes only during Paper's command lifecycle event. Reconnecting with the
  same command signature reuses the retained node.
- **Primitive returns in exception advice.** A named or global handler returning `null`, or `defaultValue = "null"`, causes `NullPointerException` when a proxy unboxes the result of a primitive-returning method.
- **Message namespaces and older servers.** For an external plugin without a bundled catalogue, `Messages.text`, `sendPath` and `sendActionBarPath` currently resolve paths under `ultitools`; this namespace is not guaranteed. On 7.0–7.2, calling a new 7.3 helper from a module constructor or field initializer can fail with `NoSuchMethodError` before the module compatibility check. Keep such calls after that check.

## 7.3

### Scheduling

- Repeating entity tasks retain their handle across player death and respawn or dimension changes. They skip unavailable runs instead of catching up; permanent removal or disconnect still retires them.
- Documentation correction: the 7.0–7.2 `Scheduler.entity` Javadoc said entity tasks survive player death and respawn or a dimension change. A one-shot delivery that Paper skips because the entity is unavailable ends `RETIRED`, for example when `runLater` is due after a player dies and Paper cannot deliver it. The one-shot behavior is unchanged.
- `@Scheduled` registration and failure diagnostics name the owner. Per-bean config binding checks use the same method order as task registration.
- `TaskContext.runRepeating` is fixed-rate, not fixed-delay. An `Error` from a task body is handled like any other body failure; an `Error` submitting the initial delivery propagates to the caller. These timing and failure rules are unchanged.

### External plugin connections

- `UltiToolsAPI.disconnect(this)` now throws `IllegalStateException` off the server thread,
  before releasing any resources. Call it from `onDisable`, or schedule it with
  `Bukkit.getScheduler().runTask(this, () -> UltiToolsAPI.disconnect(this))` while the plugin
  is enabled. Do not wait for that scheduled disconnect from an async command being drained.
- The connection remains visible to `isConnected` until teardown finishes; `connect` ignores
  a name that is still connected or being torn down. Reconnect only after `disconnect` returns.
  Commands, Bukkit listeners and data-folder claims are released by connection. EventBus
  teardown releases the connection's handlers and any handlers filed only under its plugin name,
  including subscriptions made before `connect` or during teardown. It does not release handlers
  belonging to a replacement connection. Panel responders are still released by name, before
  reconnection can proceed.

### Configuration

- Modules loaded by the framework and plugins calling `UltiToolsAPI.connect(this)` prepare
  configuration before checking bindings, but write missing defaults and refresh comments only
  after validation passes. A binding refusal leaves existing configuration bytes unchanged and
  missing files absent, including bundled module configuration. The in-process test kit uses the
  framework load path. Direct construction outside that path still initializes files immediately.
- A host's `save()` calls on its own configuration during loading (for example, in `@PostConstruct`)
  join the prepared batch: they reach disk only after binding validation passes. Outside that
  host's loading scope, `save()` still writes immediately. Settings are committed before module
  activation, so defaults already written remain on disk if `registerSelf()` returns `false` or
  throws, just as in 7.2.
- Known limitation: if an operator edits or creates a configuration file after it has passed the
  write check, or if a later I/O error prevents writing it, the running host still uses its
  prepared configuration for startup and keeps the same component registration decisions. The
  framework does not overwrite the operator's newer file. Check the warning, resolve the write
  problem or confirm the on-disk settings, then restart to use them.
- Startup and reload refresh every exact, contiguous match for a framework comment anywhere in
  its key's comment block, including matches separated from the key by blank lines. Other lines
  are unchanged. Conflicts within one file on reload produce one `ULTI-5021` warning.

### Chest UI and items

- `UiService.show(...)` ends with `DISCONNECTED` for either backend when the viewer is already
  offline at the call or is offline when the scheduled first-open task runs. A rejected chest open
  or title reopen (for example a cancelled open event) still ends with `INTERRUPTED`.
- Calling `DeclarativeGui.open()` again after a close outcome is chosen but before the result
  arrives throws `IllegalStateException`. Wait for the result before reopening the same page.
- A `PLAYER_HEAD` with a `PROFILE` renders `ItemSpec.name` in `CUSTOM_NAME` with italic disabled,
  so the supplied name takes precedence over the profile name. A rendered head given to a player
  behaves like a custom-named item. Other items still use `ITEM_NAME`; explicit data patches win.
- While a chest grid displays a storage binding, it cancels drops from bound slots and of the cursor
  outside the window. Drops from the player's inventory slots remain vanilla. Template-only and
  unbound grids still allow outside cursor drops.
- Overflow drops that fail to spawn (for example a protection plugin cancels the event) appear in
  `Delivery.undelivered()`, not `dropped()`. The same items reach the container's `UndeliveredHandler`
  on a storage return.
- A boss-bar lifetime rounds up to a whole number of 250 ms steps. The default bar now disappears
  after 100 steps (500 ticks, or 25 seconds at 20 TPS), not 101. Notification methods may be called
  from any thread; a boss-bar submission after scheduler shutdown throws `RejectedExecutionException`.

### Lifecycle and services

- Each container calls `@PreDestroy` in reverse singleton creation order, once per managed instance even when it has aliases.
- Framework shutdown logs a failed teardown step and continues with the remaining steps in their existing order.
  See [7.5](#75) for the later exception for virtual machine errors.
- Command scheduler submission failures, including an `Error`, release the sender's usage lock before propagating.
- Instant and delayed teleports record the player's previous position and give success feedback only when Paper reports success. A refused teleport shows a generic failure title and leaves the last successful teleport record unchanged. `TeleportService` signatures are unchanged.

### Diagnostics and error pages

- Startup diagnostics distinguish plugins from modules, identify malformed installed descriptors,
  and retain actionable causes such as a converter name and its specific error code. Bundled error
  page titles match their error codes, and UI failures are logged under the UI runtime logger.
- If discovery refuses a module after its early hook's contributions were accepted, the refusal warns
  that the registered entries stay until restart. When Paper registration itself fails, the earlier
  registration error already gives that warning; the discovery refusal points back to it.
- If UltiCloud keeps a replacement credential or stops retrying because another server is using the
  credential, the diagnostic tells the operator to restart rather than retry a login.

### Documentation-only notes

- **AOP proxy naming (modules and connected external plugins).** Leave the JVM property
  `net.bytebuddy.naming` unset so Byte Buddy uses its default random suffixes. With `fixed` or
  `caller`, a second proxy class for the same target can reuse the first name and fail with
  `LinkageError`.
- **Module and external plugin catalogue reloads.** Reloading messages reads the overrides and
  re-reads the bundled catalogue from the module or external plugin JAR on disk. If the running
  module's or plugin's JAR has been replaced or removed, the reload can read another version's
  bundled messages or find none. Stop the server before replacing or removing the JAR.

### Commands

- When the root is usable and the full input matches a branch blocked only by its
  `@CmdMapping` permission, the framework names the missing permission instead of
  returning an unknown-command or usage reply. The branch does not execute, and
  completion filtering is unchanged. Genuinely unmatched input keeps the existing reply rules.

### Module uninstall

At restart, queued uninstall matches a JAR by byte size and SHA-256, not modification time. A byte-identical copy is still removed; different content is kept, and an unreadable file stays queued for retry. To keep the module, run `/upm revoke <module>` before restarting, or use `/upm install <identify-string> <version>` to request the exact compatible catalogue version already running.

### Player-link expiry

Held player-link expiry notices use the handler registered at delivery time, not the handler of a module that unloaded or an external plugin that disconnected while the notice was held. If no handler is registered at delivery, the notice is dropped.

## 7.2

### Demo module

- The example command and join listener inject `GreetingActions`, so its in-process
  test can replace the greeting service through `BeanOverrides.replace`. The production
  greeting, storage, and heartbeat are unchanged. `/dnotice help` now shows localized
  usage instead of displaying the notice; `/dnotice` still displays it.

### Build verification

- The framework CI build requires 70% JaCoCo line coverage. It checks the combined execution
  data after the regular build (including packaged-artifact tests) and the isolated-tagged tests.
  Local `mvn test` and `mvn verify` do not enforce that floor, including runs with `-Dtest=…`.
  To apply the same check locally, run `mvn -B clean verify`, then
  `mvn -B test -Dgroups=isolated -DexcludedGroups=`, then `mvn -B jacoco:check@check`, without
  cleaning between steps.

### Scheduled task registration

- For every scanned bean (module, external plugin, or framework-owned), `@Scheduled` methods are
  now registered by method name, then by parameter type list. Subclass declarations are no longer
  grouped ahead of inherited methods. This does not guarantee task execution order.

### Configuration ownership

- Configuration entities, converters, conditions and bindings use the owning host's identity
  internally. Module configuration paths, lifecycle and existing public signatures are unchanged;
  new `@ApiStatus.Internal` members are framework-only. The panel still lists and edits only module
  configurations.
- A module discovers `@ConfigEntity` and `@ConfigConverterFor` classes only in its own JAR or
  compiled class directory, even when other modules share its scan packages and class loader.
  JARs do not need package directory entries. If you relied on discovery from a sibling JAR,
  include those classes in the module's own JAR. Existing files are not deleted or migrated.
  `PackageScanUtils` remains available but is deprecated with no public replacement. With
  auto-registration enabled, the framework discovers configuration from the module's own JAR
  automatically; modules do not need to scan their class loader.
- Modules using the legacy connector constructor with configuration auto-registration now register
  `@ConfigEntity` classes from their own JAR and write their files to the connector's resource folder.
  The previous registration scan used the shared module loader and missed those classes. If a
  newly discovered configuration fails validation during registration, the module fails to load.
- `UltiToolsAPI.connect(this)` discovers top-level `@ConfigEntity` and `@ConfigConverterFor`
  classes under the external plugin's main package, from its own JAR or class directory only.
  Components can inject the registered entities. Files live under `plugins/<plugin name>/`,
  and `{key}` comments use the plugin's own message catalogue. The framework writes missing
  settings from field defaults; it does not copy bundled YAML. Call `saveResource` before
  `connect` if the plugin requires a bundled template. If a configuration entity fails validation,
  its initialization batch does not write any files. Disconnect reports unsaved changes and does not save them.
  Call `UltiToolsAPI.disconnect(this)` on the server thread. See [External plugin connections](#external-plugin-connections) for the 7.3 thread check.
- `@ConditionalOnConfig` on external plugin components no longer registers by default. It reads
  the named file relative to the plugin's data folder at connect, using the same rules as a module.
  Verify that the named key is `true` for components you need, or use `negate = true` for the reverse.
- External plugins can bind `@Scheduled` timings and `@CmdCD` cooldowns to an entry on their own
  registered configuration entity. Invalid bindings or out-of-range values refuse `connect`; the
  bound value is not rewritten. In 7.2, configuration initialization could write missing defaults
  or refresh framework comments before binding validation; see Configuration under 7.3 for the
  new write order. Only modules must declare a module API level.

### External plugin reloads

- `/ul reload` reloads modules first, then reloads each connected external plugin's typed
  configuration and message overrides. It reports separate counts and names failures without
  stopping the next host. A configuration that fails validation keeps its running values;
  listeners on it are not notified, and that plugin's message overrides are not refreshed in that run.
- `/ul reload`, `/ul reload <name>` and `UltiToolsAPI.reload(this)` also refresh external plugin
  bindings. A valid timing change reschedules the task on the plugin's own scheduler; a valid
  cooldown change applies to new invocations without changing already-running cooldowns. A refused
  binding value keeps the previous behavior and the reload is reported as partial. Disconnecting
  retires the scheduler, including any bound tasks.
- `/ul reload <name>` also accepts a connected external plugin name, ignoring case, and completion
  includes those names. If a module and external plugin share a name, the command still selects the
  module; use the full reload or the plugin's API entry point to reload that external plugin.
  `/ul list` continues to list modules only.
- Plugin authors can use `UltiToolsAPI.reload(this)` for the same operation and inspect the
  `ReloadReport`. Call it after `connect` returns and on the server thread. Calling it on another
  thread returns a partial report explaining the refusal, without changing anything; calling it
  before connection completes or after disconnection throws `IllegalStateException`.
  `UltiToolsAPI.reloadMessages(this)` remains a message-only operation callable from any thread.
- The reload text changes in both English and Chinese. Update any exact-text checks for:
  - `ul.help`: the reload help now says “Reload all modules and connected external plugins”
    and “Reload a module or connected external plugin.”
  - `ul.reload.not_found`: the name is “not a loaded UltiTools module or a connected external
    plugin”; `/ul list` is still suggested for modules only.
  - `reload.framework_overrides_failed`: the warning now says “keeping the loaded messages and
    continuing the reload” rather than “continuing to reload modules.”
- The final console log line now reads “Reload only refreshes configuration and messages.
  Restart the server to install or uninstall plugins.”

### External plugin player links

- `CloudPlayerLinks` adds `create(JavaPlugin, UUID, String, GameAuth, Set<LinkProof>)`,
  `setHandler(JavaPlugin, LinkEventHandler)` and `removeHandler(JavaPlugin)`. Register the
  handler after `UltiToolsAPI.connect(plugin)`; disconnecting releases it automatically.
  Disconnect cannot release it if the framework's plugin manager is already unavailable during shutdown or after a framework failure.
  A module and an external plugin cannot own the handler at the same time. Creation and
  receipt handling still use the same wire protocol and deduplication. Existing module
  signatures are unchanged; cast a literal `null` owner or requester in validation tests
  to select an overload (both reject it).
- The `@ApiStatus.Internal` `CloudPlayerLinks.Transport` adds matching default methods so
  existing module-only test transports still compile and load unchanged. Only the framework
  transport implements the external-plugin path.

### Module and external plugin loading

- A host reserves its `@Table` entity ownership before constructing components. A nested
  `connect` cannot take an entity already claimed by the loading host. A failed load, module
  unload, or external-plugin disconnect releases that scope's claim. A shared-library entity can
  be claimed by another plugin once the last scope of its previous owner is gone. Unloading the
  previous version of a module does not release the replacement's claim. An entity defined by
  another plugin's own JAR is still subject to the same ownership checks.
- For by-type `CommandExecutor`, `TabExecutor` and `TabCompleter` injection, declare an author
  component in the host's container. Missing optional dependencies stay absent; required ones
  fail rather than receiving the framework's Bukkit plugin through the parent container.
  Injection of the host by its supported plugin types still works.
- For other by-type lookups in an external plugin, a matching local component still wins.
  If the parent container resolves the UltiTools plugin itself, injection uses the connected
  plugin instead when it matches the requested type (including `LifecycleEventOwner` and
  `Namespaced`). Otherwise the dependency is absent. In particular, injecting the concrete
  `UltiTools` class into an external plugin now leaves an optional dependency unset or causes
  the connection to fail if the dependency is required. Use
  `Bukkit.getPluginManager().getPlugin("UltiTools")` to obtain UltiTools explicitly.
  `getBeanNamesForType` still lists the `ultiTools` bean for matching types, and
  `getBean("ultiTools")` still returns it. Other framework beans remain available, and modules
  still receive UltiTools for `Plugin` and `LifecycleEventOwner`.
- External plugin initializers can register tab completers; those registrations now belong to the
  connection and are released on disconnect. In-process test listener stand-ins are not
  registered with Bukkit on either load path.
- External plugin components can inject `UiService` and now receive their own `Scheduler` rather
  than the framework's. `@Scheduled` and submitted tasks belong to the same connection. Call
  `disconnect` on the server thread (for example, from `onDisable`): it ends that connection's UI
  sessions and retires its tasks before `@PreDestroy`. Submissions through the old scheduler then
  throw `RejectedExecutionException`. Reconnecting supplies fresh instances of both services.
  When calling `PluginManager.registerExternal` directly, use a new `ExternalPluginAdapter` for
  every registration attempt, even after a failed registration.
- An invalid `@PlayerCache` shape or missing `PlayerCacheSaver` refuses a module before
  `registerSelf()` and an external plugin before automatic registration. The saver diagnostic
  names the author's class instead of a generated proxy. A failed `connect` retains its cause
  and adds the first line of its diagnostic (including its `ULTI-` code when available).
- A failed load rolls back framework registrations without discarding the original failure.
  Cleanup failures are suppressed on that failure. Arbitrary side effects in plugin code are
  not transactional. Normal unload and shutdown order are unchanged by this change.
- Teardown failures log the plugin name, all failed cleanup steps, and the original failure.
  An external plugin's automatic disconnect on disable or shutdown reports the failure once
  and continues without logging a successful disconnect. An explicit `UltiToolsAPI.disconnect`
  still throws the first failure, and `disconnectAll` still attempts all connections before
  rethrowing its first failure. Successful disconnects still log as before.
- Unloading a superseded module now uses the same `Failed to unregister plugin` warning instead
  of `threw while unloading`. It identifies both versions and any failed cleanup steps. If the
  old module's unload hook or container close fails, a separate INFO says that the new version
  continues to load.
- Unloading a module clears its data scope and clears the conventional static `instance` field
  if it still points to that module. A `getInstance()` accessor that returns this field now returns
  `null` after unload. A same-name replacement keeps its own instance and data scope.
- Modules still use `@EnableAutoRegister` to control command and listener discovery.
  External plugins still auto-register both; `@EnableAutoRegister` on a `JavaPlugin` does not
  change that policy. Per-command and per-listener `manualRegister` flags still work.
- Operator-facing entity scan summaries now distinguish modules from external plugins.

### Container assembly diagnostics

- Container logs render the per-bean ULTI-6017 guidance once alongside any skip details, attribute
  dependent-bean failures to the earlier dependency error, and reserve ULTI-2008 for registration
  failures while deriving the bean name.

### Automatic discovery stays inside the plugin's own code source

An UltiTools module or connected external plugin discovers components and `@Table` entities only
in its own JAR or compiled class directory. JARs do not need explicit package directory entries.
If the class loader resolves a same-named class from another location, the scan skips and logs it.
JAR entity discovery still covers the whole JAR; in a class directory, it uses the plugin's scan
packages. Explicit `additionalEntities` declarations are still supported.

A component scan package configured through `scanBasePackages` or `@ComponentScan` with no
classes in the plugin's own code source is skipped with one `WARNING` naming the package and
plugin. No other class-path root is searched. Scans do not follow symbolic links to package
directories within a compiled class directory.

**In-process test kit migration:** `@UltiToolsTest` no longer falls back to sibling compiler
outputs. If your build packages a sibling output into your module's JAR, identify that directory
by one of its classes and assign it to that module in the test:

```java
@UltiToolsTest(value = MyModule.class, additionalModuleCodeSources =
    @UltiToolsTest.ModuleCodeSource(module = MyModule.class, marker = SiblingOutputMarker.class))
```

Keep the module's package declarations. The added directory is searched for both components and
entities within those packages; do not declare a dependency JAR or your test classes as module code.

### UltiCloud capability declarations

While connected, UltiTools checks the entire set of capabilities sent in the UltiCloud hello every five seconds.
Two consecutive checks of the same changed set trigger one normal reconnect, usually within about 10 seconds
of the change, plus the normal reconnect delay. This covers capability switches and availability changes as well
as late responder registrations and external-plugin disconnects. Additional responders for an already declared
capability do not trigger a reconnect. The protocol is unchanged; structured configuration still lists only modules.

An external plugin declares its own version and derives its module identifier from its `plugin.yml` name: trim
and lowercase, then validate. Identifiers start with a letter, use letters and digits with optional dot or hyphen
separators, and are at most 64 characters. Names such as `My_Plugin`, `My Plugin` or `2Plugin` are skipped with
a warning rather than rewritten. Use distinct names and identifiers for external plugins and UltiTools modules.
If they share an identifier, the first owner in sorted name order keeps the hello declaration, and the collision
is logged once while it persists. Routing with colliding owners is not supported.

### Release metadata

- The published test kit POM no longer declares Central's snapshot repository. The Paper repository
  remains available for dependency resolution.

## 7.1

**External plugins: which plugin gets injected?** From 7.1.0, if you call `UltiToolsAPI.connect(this)`,
constructor parameters and `@Autowired` fields receive that same instance for `org.bukkit.plugin.Plugin`
and every class from its runtime class through `PluginBase`: the main class, your own intermediate base
classes, `JavaPlugin` and `PluginBase`. In 7.0.0 a request for `Plugin` or `PluginBase` normally returned
UltiTools, and an unbound author-defined base could not be injected. Module injection is unchanged.

Tasks and listeners registered with the injected object now belong to your plugin. `new NamespacedKey(plugin, key)`
uses your plugin's namespace instead of `ultitools`; `getDataFolder()`, `getConfig()`, `saveConfig()` and
`saveResource()` use your plugin's folder instead of `plugins/UltiTools/`.

**Before upgrading an external plugin from 7.0.0:**

1. Check every use of an injected `Plugin` or `PluginBase`, especially keys, files and configuration reads or
   writes. Code that already uses its own `JavaPlugin` or main class is unaffected by this change.
2. Old values remain under `ultitools:<key>`, in `plugins/UltiTools/`, or in its `config.yml`. The upgrade
   neither deletes nor migrates them: the framework cannot tell which plugin owns them.
3. Read the new key first. If absent, read the old key, copy the value to the new key and persist the holder.
   For example, this reads an `owner` string from a placed block entity. It keeps the old key for downgrades:

   ```java
   static String readOwner(Plugin plugin, TileState block) {
       var data = block.getPersistentDataContainer();
       var key = new NamespacedKey(plugin, "owner");
       String owner = data.get(key, PersistentDataType.STRING);
       if (owner != null) return owner;
       owner = data.get(new NamespacedKey("ultitools", "owner"), PersistentDataType.STRING);
       if (owner != null) {
           data.set(key, PersistentDataType.STRING, owner);
           if (!block.update()) throw new IllegalStateException("Block changed before owner was saved");
       }
       return owner;
   }
   ```

4. Stop the server and make a backup. Move **only your plugin's files** from `plugins/UltiTools/` to your
   data folder, and copy **only your settings** from its `config.yml` into yours. Never move the entire
   UltiTools folder or replace its `config.yml`.

**Other injections.** Declaring a `@Bean` method with return type `Plugin`, `PluginBase` or another
bound class does not override the binding for that declared type. The container registers the product
under its actual concrete class, not the method's return type. To inject another plugin, wrap it in your own type or look it up
explicitly, e.g. `Bukkit.getPluginManager().getPlugin("UltiTools")`. In 7.1, `CommandExecutor`, `TabExecutor`,
`TabCompleter`, `LifecycleEventOwner` and `Namespaced` are not bound to your plugin. An assignable local
component wins; without one you receive UltiTools. For your own command handler, declare a component that
implements the required interface. Paper marks `LifecycleEventOwner` non-extendable; to get your plugin
as the lifecycle owner, inject `Plugin` or your main class instead.
See [7.2](#72) for the change to external plugin injection when a lookup would return UltiTools.

**External plugins: scan-time services.** From 7.1.0 the data scope and AOP are ready before component
scanning. A service first created during the scan (for example, by injection into `@Configuration`) now
honors `@Transactional` and `@ExceptionCatch`: a failed call can roll back or return a fallback. In 7.0.0
these annotations were ignored on such an instance. If an annotated method would be intercepted, a final
or sealed service class, or one with only private constructors, now makes `connect` fail just as it already
did for services created at refresh. Make the class subclassable (Kotlin classes and Lombok `@Value`
classes are final by default), make the method overridable and provide a non-private constructor, or remove
the annotation. Entity and folder conflicts are refused before component creation; a message namespace
conflict is refused before storage opens. A later scan failure can occur after storage has opened.

The `UltiTools` main plugin class is no longer `final` but is marked `@ApiStatus.NonExtendable`; subclassing it is unsupported.

After UltiTools finishes disabling normally, `UltiTools.getInstance()` returns `null` instead of the
stopped plugin. Check for `null` in late module callbacks or external plugin shutdown hooks. Without
an instance, `UltiTools.getEnv()`, `UltiTools.getPluginVersion()` and module manager accessors throw
`IllegalStateException`; a module with a data scope also needs a loaded framework to obtain a data
operator. `UltiToolsPlugin#getLogger()` still accepts late log messages.

UltiTools no longer prints the server UUID at startup. A server owner's override of `startup.server_uuid`
in `plugins/UltiTools/messages/<locale>.yml` is no longer printed. UltiTools still creates and saves the
UUID if it is missing. The warning when it cannot be obtained, login and linking are unchanged.
Module authors and external plugin developers do not need to change anything.

## 7.0

- `UltiToolsPlugin#saveConfig(path, type)` threw `NullPointerException` in 6.x if the path was
  not registered for the module. In 7.0 it throws `IllegalStateException` naming the module and
  path, without writing a file. Register the entity before saving; if you caught
  `NullPointerException` for a missing registration, handle `IllegalStateException` instead.
  The server-thread requirement is unchanged. A wrong entity type still throws
  `ClassCastException`, now naming the module, path, requested type and registered type.
- Inject `com.ultikits.ultitools.scheduling.Scheduler` with `@Autowired` in module beans. Each module
  instance owns its scheduler; unloading it cancels pending and repeating work without affecting a
  same-name replacement. An already running one-shot task may finish.
- Do not submit tasks from `onUnregister()` or `@PreDestroy`: the module scheduler has already retired
  and rejects submissions with `RejectedExecutionException`. Perform unload cleanup directly.
- Literal `@Scheduled(async = true)` periods use wall-clock time (50 ms per configured tick). A lagging
  server no longer stretches those periods. Config-bound async tasks still use a global tick trigger.
- A negative literal `@Scheduled(delay = ...)` now refuses the module load; 6.x treated it as zero.
  Use `delay = 0` for no initial wait rather than a negative sentinel.
- A one-shot task submitted through `run`, `runLater`, or `execute` that throws logs exactly one
  WARNING with the owner's name and the original throwable, ends `FAILED`, and completes its handle
  exceptionally. A failing `supply` reports only through its future; if that future was cancelled
  after the body started, the otherwise unobservable failure is logged once instead. Repeating
  failures still log one WARNING per failed execution and do not stop repetition.
- Set `datasource.flushRate` to a positive number of seconds for periodic JSON flushes. A negative
  value no longer causes the single background flush that 6.x performed: in 7.0 it logs one startup
  warning and starts no periodic flush. The normal shutdown checkpoint still saves the JSON data.
  Correct the value and restart.

A failed module load also retires that instance's injected scheduler and cancels pending and repeating
work submitted during bean construction, `@PostConstruct`, or `registerSelf()`. An already running
one-shot task may finish. This guarantee applies to the module-owned scheduler, not direct Bukkit tasks.

### Chest backend known limitations (as of 7.0.0)

- Framework chest inventories contain display copies, not independent real items. The backend cancels
  clicks and drags before applying its own transfers. Another plugin must not clear that cancellation
  with `setCancelled(false)` or `setResult(ALLOW)`: doing so lets vanilla move the display copies and
  can duplicate items. If unexpected item moves occur, reproduce on a test server without inventory,
  login/freeze or click-modifying plugins, then re-enable them individually and check which listener
  clears the cancellation. Fix that plugin's event handling; do not treat display copies as stored items.
- Number-key swaps and Shift moves depend on the `InventoryAction` Paper computes from the displayed
  copy. While a redraw is pending, an empty or stale copy can produce `NOTHING` or another unsupported
  action, so that input is ignored even if the real container has changed. Wait for the redraw and
  retry; do not repeatedly force the action or modify the display inventory directly.

## Two-stage Paper startup and known limitations (as of 7.0.0)

The framework JAR now contains `paper-plugin.yml`, not `plugin.yml`. Module JARs still use their
own `plugin.yml`. Paper runs the framework bootstrap before loading worlds; module discovery,
IoC and normal enable hooks still run during plugin enable. If the entire bootstrap preparation
fails, the framework reports the retained error and is disabled during enable; it does not run
successfully with an empty module set.

- **Runtime downloads need network access or a populated cache.** Paper resolves the five coordinates
  in `ultitools-libraries.txt` before the framework can add its own diagnostics. If a download fails,
  Paper may report only `Error resolving libraries`. Check connectivity and access to the Maven mirror.
  To use another mirror, set Paper's `PAPER_DEFAULT_CENTRAL_REPOSITORY` environment variable to its Maven
  repository URL before starting the server. Already cached libraries can be reused without a download.
- **Restart the server after changing JARs.** `/ul reload` reloads configuration, not classes. Server
  `/reload`, plugin-manager hot reload, and disabling then re-enabling UltiTools without a full restart
  are unsupported: the module loader is closed when the framework disables and is not rebuilt by re-enable.
- **A stop during world loading can undo a pending update.** Updates are applied before worlds load,
  but confirmed only after modules finish loading during enable. A stop or crash in that interval leaves
  the update unconfirmed; the next start restores the previous JAR. Let startup finish before stopping.
- **A later refusal does not prevent the early hook from running.** For example, a module checked
  for a missing hard dependency during enable may already have run its early hook before worlds
  loaded. Its accepted enchantment, tag, or data-pack contributions can remain for that start,
  even though the module is not enabled.
- **A failed module hook is not a separate class sandbox.** Its module is not enabled, but its JAR remains
  on the shared module class path. Other modules that use its classes can still be affected, especially
  by a failed static initializer. Do not initialize shared libraries that need Bukkit during bootstrap.
- **Declare every server-plugin dependency you use.** Declared `depend`/`softdepend` plugins are visible
  during enable; undeclared plugins are not guaranteed to be visible. A dependency's own loader may expose
  its transitive dependencies (for example through Vault). Such incidental visibility is not a supported
  dependency declaration and must not be relied on.

## Module bootstrap content channels (as of 7.0.0)

An optional `ModuleBootstrap` declared by `bootstrapper:` in the module's `plugin.yml` can declare
new enchantments, item and enchantment tag changes, and data packs bundled in its own JAR. Calls
only declare intent until the hook returns normally; if it throws, no declarations from that hook
are written. Modules must not retain these channels for use during enable or reload. For example:

```java
public final class MyBootstrap implements ModuleBootstrap {
    @Override
    public void bootstrap(ModuleBootstrapContext context) {
        // plugin.yml name: MyModule
        Key edge = Key.key("mymodule:frost_edge");
        Key sword = Key.key("minecraft:diamond_sword");
        context.enchantments().register(edge, (builder, tags) -> builder
                .description(Component.text("Frost Edge"))
                .supportedItems(RegistrySet.keySet(RegistryKey.ITEM, RegistryKey.ITEM.typedKey(sword)))
                .weight(5).maxLevel(3)
                .minimumCost(EnchantmentRegistryEntry.EnchantmentCost.of(1, 10))
                .maximumCost(EnchantmentRegistryEntry.EnchantmentCost.of(21, 10))
                .anvilCost(2).activeSlots(EquipmentSlotGroup.MAINHAND));
        context.tags().addToTag(RegistryKey.ENCHANTMENT, Key.key("minecraft:in_enchanting_table"), List.of(edge));
        context.tags().setTag(RegistryKey.ITEM, Key.key("mymodule:frost_weapons"), List.of(sword));
        context.datapacks().embedded("frost");
    }
}
```

Use the module name's `MessageKey.namespaceFor` namespace (lowercase, with characters other than
`a-z`, `0-9`, `_`, `.` and `-` replaced with `_`) for new enchantments and tags created or replaced
via `setTag`. `addToTag` can extend tags in other namespaces. Only the `ITEM` and `ENCHANTMENT`
registries are supported by the tag channel. Tags and data pack discovery replay the declared data
on a native data reload; module code is not run again.

Data pack names use `[a-z0-9_-]{1,32}`. A declared pack appears as `UltiTools/mymodule.frost` in
`datapack list`. The module supplies its own `datapacks/frost/pack.mcmeta` and resources in the JAR;
merely shipping the directory does not activate it. World-generation data under
`data/<namespace>/{worldgen,dimension,dimension_type}/`, including in pack overlays, refuses the
entire module in 7.0.0. This can be reconsidered after platform testing. `timeline/` and
`world_clock/` are outside this check; removing overrides for those registries has not been verified.

Before removing a module, back up your world and check which kinds of content it provided:

- **Enchantments:** Items carrying a removed enchantment lose it permanently when their chunks are loaded and saved.
- **Data packs:** Their recipes and advancements disappear.
- **Tags:** The item categories they added no longer apply.

`bootstrap/contributions.json` and `bootstrap/datapacks/` under the UltiTools data directory are
framework-owned; do not edit them. The record tracks what modules declared, not what Paper
accepted. If a Paper callback fails after some of a module's entries have already been written,
Paper cannot undo those writes during the same start; they remain until the next restart. A module
whose bootstrap succeeds but whose enable fails contributes its content again on every start that
its JAR remains installed and its bootstrap succeeds. To stop those contributions, remove the
module's JAR and restart the server.

**Known limitations:**

- At startup, if a tag refers to another module's enchantment and that enchantment fails to register,
  the module declaring the tag also fails to load.
- If a failed start for a module causes its generated data pack ZIP to be pruned, a prior
  `datapack disable` for that pack is reset. Paper enables the pack again when it reappears.

These channels are experimental because they depend on experimental Paper APIs. Future 7.x releases
may change them when Paper changes; any such changes will be listed here.

## Module changes wait for a restart (as of 7.0.0)

`/upm install`, `/upm update` and `/upm uninstall` record changes for the next start instead of changing running modules. Use `/upm pending` to see them and the results of this start, or `/upm revoke <module>` to undo one entry before restarting. When the server is connected to UltiCloud, its owner can view pending changes and revoke them individually in the panel; there is no server-side switch for this feature. As with `/upm revoke`, entries that failed to apply at the last start, need manual attention on the server, or were left unfinished by the last start cannot be revoked in the panel.

**Known limitation — panel revocation timeouts.** A revocation queued behind a long-running request on the same connection may still run after the panel reports a timeout. Refresh the pending list before deciding whether to retry.

- A module has one pending entry. Installing a different version of a running module queues an update.
- Installing the exact running version is a no-op, or cancels a pending update or uninstall. For a compatible running version available in the catalogue, run `/upm install <identify-string> <version>` with that exact version to cancel its uninstall before restart.
- Installing or updating to a different version replaces the pending install or update; requesting the same pending version changes nothing.
- Uninstalling a module that is only waiting to be installed cancels that install without queuing a removal.
- Uninstalling replaces any pending update and cancels a download in progress, even when an uninstall is already queued. A repeated uninstall with no download to cancel leaves the existing entry unchanged.
- An update does not override a pending uninstall. Revoke the uninstall first, or use `install` to replace it with the specified version.

A new install checks the JAR's module identity and version before queuing. Unlike 6.x, 7.0 refuses a new install before downloading if its target filename already exists in the modules directory. Move or delete that file and retry. An update can still replace the running module's own recorded JAR. If a conflicting file appears after queuing, startup leaves it alone and records that the install was not applied; later starts do not repeat the failed install. A failed entry cannot be revoked. A new request for that module reports the earlier failure before attempting the new change.

Uninstall cannot disable a module immediately. If a module needs to stop urgently, restart the server after queuing its uninstall. UltiTools does not provide a restart button. A new install that does not load, including when its bootstrap hook throws, is removed again and reported in the start log. An installation whose transaction record cannot be saved is reverted before loading if the JAR can be moved; otherwise startup reports that the rollback could not finish. When an uninstall detects a different file at restart, it leaves that file alone and drops the deletion for it. The module can still load; run `/upm uninstall` again if it should still be removed. Operators are reminded once per server run on joining; if a change is added or replaced, they can receive a new reminder at their next join, but nothing is pushed to operators already online.

As of 7.3.0, startup identifies a queued JAR by its byte size and SHA-256. Changing only the modification time does not cancel an uninstall. If the metadata or content needed to identify the JAR cannot be read, startup keeps the JAR and retries the removal on the next start.

Uninstall warns without asking for a second confirmation if a module added custom content:

- **Enchantments:** Items remain, but a missing custom enchantment is permanently stripped once the item's chunk loads and saves. Other plugins can get `IllegalStateException` when reading affected items saved as raw bytes while the enchantment is absent; this does not crash the server.
- **Data packs:** The recipes and advancements supplied by those packs disappear.
- **Tags only:** The item categories added by the module stop working.
- **Unknown content:** If the record could not be read, check what the module added before uninstalling.

If the content is still needed, revoke the uninstall before restarting. Before 7.7, transaction records were replaced atomically without forcing the file to disk; see the 7.7 pending module changes notes for current durability. Install and update require the modules and transaction directories to be on the same file system; an unavailable atomic rename leaves the modules unchanged and the start log names both directories. On Windows, an open JAR that cannot be moved during an install rollback is removed at a subsequent start. Uninstall does not queue JAR links that resolve outside the modules directory; move the JAR into the modules directory or remove the link with the server stopped. Downgrade to 6.x is unsupported: 6.x does not understand `INSTALL` transaction records and leaves them unapplied. For test fixtures only, the JVM property `ultitools.catalogue.url` accepts a loopback catalogue URL. The internal `PluginInstallUtils.uninstallPlugin*` methods and their immediate-unload exceptions are replaced by `requestUninstall`; `PluginManager.unregister` still performs the framework's lifecycle cleanup.

| 6.x response | 7.0 response |
| --- | --- |
| Installed; restart and manually delete the old module | `upm.install.queued`, or `upm.install.as_update` if running; do not delete the old JAR manually |
| Seven install refusals | Same wording under `upm.install.refused.*`; a known staging failure now explains its reason |
| A new install could overwrite a same-name file | `upm.install.refused.target_exists`; move or delete the file first |
| Uninstalled; identified JARs were deleted | `upm.uninstall.queued`; the module keeps running until restart |
| The unload hook threw after the module was removed | No immediate unload, so the response no longer occurs |
| The loaded module was unloaded but no JAR was found | `upm.uninstall.no_jar`; nothing is queued |
| The JARs could not be deleted now and were deferred | All uninstalls are deferred; `upm.uninstall.queued` |
| Could not delete JARs; delete them manually | `upm.uninstall.not_recorded` if the request could not be saved |
| A staged update was cancelled by uninstall | `upm.uninstall.also_cancelled_update` |
| The update was staged for the next restart | `upm.update.staged`, with a revoke hint |
| There is already a staged update | `upm.pending.unchanged` for the same version; `upm.update.replaced` for a different version |
| New in 7.0 | `/upm pending`, `/upm revoke`, operator reminders and custom-content warnings |


The `/upm list`, `versions`, `check`, `update`, and `help` replies and the start-up log lines for module updates and transaction records now use the framework's `upm.*` message catalogue. The wording is unchanged. Commands reply in the sender's configured locale; start-up logs use the server's fallback locale. Operators can override the bundled messages in `plugins/UltiTools/messages/<locale>.yml`. The console's `/upm list` now uses the same colours as the player's list where they share a line, except for the uncoloured separator. Each list row is sent as a separate message. If start-up exits before the text engine is ready, transaction reports log only the namespaced message key and its argument values. Installation refusals for licensing or integrity checks now use the message catalogue in the server's fallback locale.

## UI storage waits at shutdown (as of 7.0.0)

All modules share one approximately 10-second UI-storage wait budget at server stop; only time spent unloading UI storage is charged, not time spent in other module shutdown hooks. Once storage waits exhaust that budget, later modules receive no remaining wait and finish with `UNKNOWN_KEPT_BY_STORE` without returning items, while an ordinary single-module unload retains its own approximately 10-second limit.

### Live-unload waits and Paper watchdog warnings

When a module is unloaded, reloaded or updated while the server is running, command and UI-storage
waits happen on the server thread. If an async command body has not finished within about ten seconds,
or a storage-backed screen has unsaved changes and its store does not answer within that wait, Paper's
default `watchdog.early-warning-delay` of 10000 milliseconds in `config/paper-global.yml` can produce
`The server has not responded for 10 seconds! Creating thread dump` and a thread dump showing the
framework's waiting call stack. This warning is not a crash: the server continues running after the
wait. An unanswered UI store leaves the session with `OWNER_UNLOADED` and `UNKNOWN_KEPT_BY_STORE`.
Investigate the unfinished command body or the store that did not answer, not the server itself.
As of 7.10.0, a queue from `Scheduler.serial(name)` with unfinished work can cause the same wait and warning, within
the command allowance. Also as of 7.10.0, `PlayerData` changes that are still being stored can cause it, for up to ten
seconds. Commands, UI saves and player data have independent allowances. A live module unload that uses all three can
wait about **thirty seconds**, excluding other cleanup. At server shutdown the modules share the command and UI
allowances, about twenty seconds in total, and each module or plugin with unfinished `PlayerData` changes can add up to
ten more.
Paper can repeat the warning during a live-unload wait (default `watchdog.early-warning-every`:
5000 milliseconds). These early
warnings are not emitted during server shutdown.

## Game-interrupted screens (as of 7.0.0)

For chest grids and bound-container screens, only a player's own close maps to `PLAYER`. Paper's close reasons
`DEATH`, `TELEPORT`, `OPEN_NEW`, `PLUGIN`, `UNLOADED` and `UNKNOWN` map to `INTERRUPTED` unless the
framework has already selected its own outcome. Paper 26.3 build 258 does not close a chest screen
on teleport or emit the `TELEPORT` reason, which was deprecated in Paper 1.21.10. The mapping for
`TELEPORT` applies only if Paper supplies that reason; the framework does not close chest screens
on teleport itself. `DISCONNECT` maps to `DISCONNECTED`. `CANT_USE` waits
for a quit in the same tick (`DISCONNECTED`), otherwise the next cleanup tick selects `INTERRUPTED`.
If a close listener shows a new framework UI intent before that deferred outcome is selected, the
new intent replaces the previous session and the result is `REPLACED` instead.
This does not add a tick to storage cleanup: changed COMMIT containers still save through the original
close continuation; unchanged containers do not write. A refused first chest open or title reopen also
ends immediately with `INTERRUPTED`, even when Paper returns a non-null player-inventory view.

A shown Dialog (notice, confirmation, choice or form) ends with `Closed(INTERRUPTED)` when its player dies,
changes worlds, or another inventory opens. Cancelled death and inventory-open events do not interrupt it.
The result follows the existing viewer-context delivery path; the framework does not close the newly opened
inventory. Showing the next framework screen still ends the old session with `REPLACED`; explicit session
close, owner unload and timeout retain `CLOSED_BY_CODE`, `OWNER_UNLOADED` and `TIMED_OUT` for both backends.
Paper has no notification for other ways a Dialog can be displaced, such as another plugin showing its own
Dialog, so those still rely on `TIMED_OUT`. Timeout dismisses the visible Dialog, including one shown by
another plugin. Give long-lived Dialogs a suitable explicit `ShowOptions` timeout instead of relying on
the ten-minute default. As of 7.15.0, native dialog buttons use the same custom click event
as layout targets. Only targets eligible for rapid repeats keep their answer tokens across
redraws. Leave and Escape remain available for the session. Closing it invalidates every token.
The server retains no Paper callbacks for these buttons. Session timeouts count ticks.

Before showing either backend, if the player's current menu is their own survival or creative backpack and
its cursor or 2x2 crafting inputs are nonempty, the framework closes that menu through vanilla's cleanup:
items return to the backpack, or drop at the player's feet when it is full. They are not carried into the
new screen. An empty backpack causes no extra close, and an already-open foreign container is left to
Paper's normal opening rules. Known limitation: do not open another container for the same storage key while
an existing screen for that key has unsaved changes; end the old screen and await its commit before reading
and showing the key again. The framework does not merge independent container copies. As of 7.10.0,
`UiService.container(key, loader)` does this for one owner on one server.

## Declarative screens use the UI service (as of 7.0.0)

The declarative engine no longer inherits obliviate's `Gui`. It emits immutable `Grid` snapshots;
`UiService` owns display, click dispatch and session outcomes. Rebuild modules against 7.0.

| 6.x usage | 7.0 replacement |
|---|---|
| `super(player, id, "Title", rows)` or the `Component` title overload | `super(ui, scheduler, player, id, Text.plain("Title"), rows)`; pass the module's own injected `UiService` and `Scheduler` |
| Constructors accepting `InventoryType` | Fixed chest grids with 1–6 rows |
| `ItemDisplay.builder(itemStack).name("Buy").lore("Details")` | `ItemDisplay.builder(ItemSpec.builder(Material.STONE).name(Text.plain("Buy")).lore(List.of(Text.plain("Details"))).build())` |
| `TextButton.builder().text("Buy").lore("Details")` | `TextButton.builder().text(Text.plain("Buy")).lore(List.of(Text.plain("Details")))` |
| `onClick(Consumer<InventoryClickEvent>)` | `onClick(GridAction)`, whose `GridClick` supplies the viewer, slot, click kind and session; `onClick(Runnable)` remains |
| `IconWrapper.builder(itemStack)` | `ItemSpec.builder(Material.STONE)`; `IconWrapper` is deleted |
| `getPlayer()` | `viewer()` |
| `onGuiOpen`, `onGuiClick`, inventory-event `onClose` / `onGuiClose` | Describe content in `build`; put actions on widgets; use `onGuiClose(UiResult<Ack>)` after the tree is disposed |
| `RenderNodeDiffer` / `DiffResult` | Removed; backend-owned grid comparison replaces engine-owned inventory diffs |

For example, the old string/event-based button:

```java
super(player, "shop", "Shop", 1);
// In build(...):
ItemDisplay.builder(new ItemStack(Material.STONE)).name("Buy")
    .onClick(event -> event.getWhoClicked().sendMessage("Bought")).build();
```

becomes a description plus a grid action:

```java
super(ui, scheduler, player, "shop", Text.plain("Shop"), 1);
// In build(...):
ItemDisplay.builder(ItemSpec.builder(Material.STONE).name(Text.plain("Buy")).build())
    .onClick(click -> click.viewer().sendMessage("Bought")).build();
```

`open()` now returns a `GridSession`. The title and row count are fixed per page instance.
Call `open()` on the viewer's entity thread. State mutations happen on the calling thread;
only rebuilding is marshalled to the viewer's entity thread. Hand off background results with
`scheduler.entity(viewer).run(...)` before mutating state.

`ItemSlotArea` is new. It binds existing container indexes without copying or moving their items:

```java
ItemSlotArea.builder(container).firstIndex(page * 9).count(9).startSlot(0).build(); // VIEW
ItemSlotArea.builder(container).firstIndex(page * 9).count(9).startSlot(0)
    .mode(BindingMode.EDITABLE).build(); // Explicit opt-in to moving items
```

A partial last page binds only existing indexes and leaves the remaining area empty. A negative
`firstIndex`, or one at/after the end of a nonempty container, is rejected. An empty container accepts
only `firstIndex(0)`. Negative counts and areas outside a six-row grid are also rejected.

## Adventure chat confirmation callbacks (as of 7.0.0)

`ChatCallbackManager` and its hidden `/ultitools_callback` command are removed. If you
used that manager directly, migrate to Adventure's `ClickEvent.callback` with
`ClickCallback.Options.builder().uses(1).build()` for a one-use callback.
The framework's own chat confirmation (`Confirm.chat`/`ChatConfirm`) is removed as well; see the section above.

## Notifications, toasts and holograms (as of 7.0.0)

`widgets.Toast` and `NotificationService#sendToastNotification` are removed. The advancement
implementation depended on deprecated, version-unstable server internals, and message text
containing quotes could break its generated JSON. Use `sendTitleNotification`,
`sendActionBarNotification` or chat instead. Rebuild callers against 7.0 after migrating.

`widgets.Hologram`, which spawned an invisible armour stand for each text line, is also removed.
Use Paper's native `TextDisplay` API instead; a single display can contain multiple lines.
The following example uses the module's injected `Messages` service (`messages`) for shared text
and disables entity persistence. Call `World#spawn` on the thread that owns the location, switching
with the module's injected `Scheduler` first; `Location#getWorld()` can return null, so check it
before spawning. The caller owns the display and removes it when no longer needed.

```java
World world = location.getWorld();
if (world == null) {
    throw new IllegalArgumentException("The display location must have a world");
}
TextDisplay display = world.spawn(location, TextDisplay.class, d -> {
    d.text(messages.shared(Text.of(messages.key("hologram.welcome"))));
    d.setBillboard(Display.Billboard.CENTER);
    d.setPersistent(false);
});
// later: display.remove();
```

### Notification service migration

`NotificationService` renders `Text` with the recipient's resolved locale, including keys from other
module namespaces. Its twelve sending methods return `void` (four abstract methods and eight default
convenience overloads), rather than reporting unreliable boolean success. Chat, action bars and titles
are sent on the calling thread; boss-bar creation, replacement, sound and countdown run in the player's
`Scheduler#entity` context. Methods may be called from any thread.

| Before 7.0 | As of 7.0.0 |
|---|---|
| Message, title, subtitle and action-bar `String` arguments | `com.ultikits.ultitools.text.Text` |
| Boss-bar `int seconds` | Positive `java.time.Duration`; default remains 25 seconds |
| `org.bukkit.Sound` with a fixed playback volume of 10 | `net.kyori.adventure.sound.Sound`, preserving the caller's source, volume and pitch |
| Title fade-in / stay / fade-out `int` ticks | Adventure `Title.Times`; defaults remain 500 ms / 2.5 s / 1 s |
| `boolean` return values | `void`; required null arguments throw NPE naming the parameter, non-positive duration throws `IllegalArgumentException` |
| Two overloads taking a caller-owned Bukkit `BossBar` | One full overload taking Adventure `BossBar.Color` and `BossBar.Overlay` |
| `new InMemoryNotificationService()` | `new InMemoryNotificationService(Messages, Scheduler)`, or preferably inject `NotificationService` |
| Named aliases `inMemoryNotificationService` and the interface class-name string | Resolve by type: `context.getBean(NotificationService.class)` / `@Autowired NotificationService` |

```java
// Inject Messages and NotificationService. Player/operator text is an argument, never a template.
Text greeting = Text.of(messages.key("notify.hello"), Arg.string("name", player.getName()));
notifications.sendMessageNotification(player, greeting);
notifications.sendActionBarNotification(player, greeting);
notifications.sendSubTitleNotification(player, greeting);
notifications.sendTitleNotification(player, greeting, Text.plain("Ready"), null,
        Title.Times.times(Duration.ofMillis(500), Duration.ofSeconds(3), Duration.ofMillis(500)));
Sound sound = Sound.sound(org.bukkit.Sound.ENTITY_PLAYER_LEVELUP, Sound.Source.MASTER, 1f, 1f);
notifications.sendBossBarNotification(player, greeting, Duration.ofSeconds(5),
        BossBar.Color.GREEN, BossBar.Overlay.PROGRESS, sound);
// For already-built fixed components, use Text.literal(component); for plain strings, Text.plain(value).
```

Here `Sound`, `BossBar` and `Title` are Adventure types, and the message catalogue's argument placeholder
is `<name>`. No manual MiniMessage escaping or template concatenation is needed.

A player has at most one notification boss bar. A second call reuses it but now **replaces the text,
colour and overlay**, cancels the previous countdown and restarts the complete lifetime. Previously,
the text stayed stale and concurrent countdowns made repeated notifications disappear early. Countdown
updates no longer run on Bukkit's asynchronous scheduler. They advance in 250 ms steps (five nominal
ticks); an already removed player gets no bar, and disconnecting retires the countdown and forgets the
entry. Reconnecting starts a fresh bar. A service instance no longer shares a static player cache.

The root service is constructed and cached on first type lookup, so registration order does not bind
it to the text/scheduling registration block. Both engines are present in 7.0; a custom container must
register `Messages` and `Scheduler` before resolving the service. A missing dependency currently causes
the constructor's named NPE; the failed lookup is not cached and succeeds after registration. Optional
`@Autowired(required = false)` does not swallow an exception thrown by a registered supplier.

The fifteen active module source trees were checked with a positive `UltiToolsPlugin` search control:
only `UltiSocial` calls the service in production (`SocialListener.java`, three chat calls, return values
ignored). No module directly constructs `InMemoryNotificationService`, uses its former test hooks,
looks up either removed alias or supplies a Bukkit boss bar. Modules still need the documented 7.0
rebuild; these findings do not promise compatibility for old binaries or third-party modules.

## Config layer (6.3.0)

The public extension point is `com.ultikits.ultitools.config.convert.ConfigConverter<T>`, discovered with
`@ConfigConverterFor`; the document tree and writer remain internal implementation details.
Third-party modules must rebuild if they used the removed accessor, and register converters for
unsupported declared field types before configuration initialization.

### The write contract (read this first)

**Configuration an operator wrote is never overwritten automatically** (the maintainer's foundational rule of
2026-10-04). No framework or module code path may change content an operator wrote in a configuration file unless the
operator explicitly asked for that change. A value the framework cannot use is surfaced before code relies on it - the
value is refused with a warning and its declared default runs, or the module or the start is refused - and is never
"fixed" by rewriting the file. Everything else in this chapter is a consequence of this rule.

What code may write, by file type (the maintainer's table of 2026-10-04):

| File | Code may write | Code never writes |
|---|---|---|
| A **shipped** configuration file (a module's `config.yml` - for example UltiEconomy's, which holds the interest settings - `spawn.yml`, the framework's own `config.yml`) | (1) the file itself, the first time, when it does not exist; (2) a declared key the file lacks, and the framework's own comment lines - inserted only, no existing content changed; (3) exactly the item the operator explicitly asked to change - a command (`/setspawn` writes only the location, `/autoreply` only that rule), a panel edit (only the named key), or a change the operator made through the module and the module saves; (4) a value that still equals the shipped factory text byte for byte, re-rendered after a language switch, and a line that is byte for byte unedited legacy shipped text the module removes | a save at server stop, module unload or replacement; a whole-object "incidental" save; a repair of an invalid value; any layout or formatting normalization; automatic split-dotted-key cleanup; a comment the operator wrote |
| An **operator-created** file (a kit, a menu) | the file, only on the operator's explicit create action (`/kit create`); on an explicit edit, only the edited part (the kit editor writes that kit's items; comments and other keys stay) | anything else |

**One gate, one outcome.** Every write to an operator-editable configuration file goes through one framework write gate
(`OperatorFileWriter`, internal): the write declares the keys (or the framework's own comment lines) it owns; after
rendering, every byte outside them must equal the file as read, and the file must still hold the bytes it was read from.
Otherwise nothing is written: one WARNING names the file, the keys and the reason - for a layout the renderer cannot keep,
the line number to fix where available (see "Layouts the write gate cannot keep") - and never a value. The program keeps
its in-memory value. A module API call the operator asked for (`saveOperatorChange`, `saveOperatorMapEntry`) throws
`ConfigWriteRefusedException` instead, so the command can reply that nothing was saved and why; a panel edit gets an
error reply naming the reason. Configuration data is not moved out of configuration files.

What an operator does about a refusal: read the WARNING, correct the layout it describes or the line it names (or, for
"the file changed since it was read", run `/ul reload` first), and repeat the change; nothing they wrote has been lost.

A write that is not refused but fails to publish throws a plain `IOException`. The file then also holds its previous
bytes. A write that failed part-way after the file was opened is put back from its framework backup before the exception
is thrown; if even that fails, one SEVERE names the file and the kept backup, and the configuration refuses every write
until a reload (see "Rendering and save fallback", [#622](https://github.com/UltiKits/UltiTools-Reborn/issues/622)). So
a module that rolls its in-memory change back on the `IOException` stays in step with the file.

**A section emptied by deleting its keys is completed again**
([#620](https://github.com/UltiKits/UltiTools-Reborn/issues/620)). Deleting a key is how an operator resets a setting: the
next start puts the key back with its declared default and comment. When the deleted key was the last one of its section,
the section key is left alone on its line with nothing after the colon (`messages:`), which reads as no value at all. The
maintainer's decision of 2026-10-06 treats that as most likely accidental, so the framework puts the section's keys
back below that line instead of refusing at every start. It is the one line outside a write's own keys that the gate
lets the write touch, and only in this shape: the line keeps the key as written (its indentation and quotes included), the comment
text and the line ending; only whitespace on it may be normalized - a space before the colon, the spaces before the
comment, and trailing spaces after the comment or at the end of a line without one (`messages :   # reset  ` comes back
as `messages: # reset`). The section's value goes from nothing to exactly the inserted keys, and every other line stays
byte for byte. A child the operator commented out under the line stays where it is, below the restored keys, when its
comment lines follow the section line directly, as one run without a blank line, at the file's indentation for that level
(two spaces in a two-space file). Three shapes are refused instead, at every start, with one WARNING naming the line and
the file unchanged: a blank line between the section line and the commented child; two commented runs separated by a
blank line; a child commented out deeper than the file's indentation (four spaces in a two-space file). Removing the
blank line, or moving the comment to the file's indentation, lets the next start put the keys back. The same holds for
an operator command, an operator change and a panel edit that add a key below such a line - for example the first rule
added to an emptied `rules:`. A section written with an explicit empty value - `messages: {}`, `messages: ~` or
`messages: null` - is the operator's own value and is never changed: an insert below it is refused, and the warning says
what to do ([#610](https://github.com/UltiKits/UltiTools-Reborn/issues/610) item 2; see "Layouts the write gate cannot
keep").

**For operators: to leave a text setting blank, write an empty string; do not delete the key**
(maintainer decision of 2026-10-06). Write `key: ''`: for a text setting, an empty string is read as blank and is never
rewritten - not by a start, a reload, or a save of another setting. A deleted key is put back with its declared default on
the next start, which is how to reset a setting, not how to blank it. A number, true/false or other non-text setting has
no blank value: `count: ''` is reported in one WARNING naming the key (`declared as int: found text …`), its declared
default is used in memory, and the file keeps `''` as written.

The public surface of the contract: `AbstractConfigEntity#save()` (only what the module changed, where the file still
holds what was read), `#saveOperatorChange(String...)` and `#saveOperatorMapEntry(String, String...)` (exactly what an
operator's command names), `#saveOperatorMapEntry(EntryPresence, String, String...)` (the same, only while the entry is, or
is not, in the file: [#623](https://github.com/UltiKits/UltiTools-Reborn/issues/623)),
`com.ultikits.ultitools.config.OperatorFiles` (module-managed operator files such as kits), and
`com.ultikits.ultitools.config.ConfigWriteRefusedException` with its subtype `ConfigEntryPresenceException`. Outside YAML, a panel edit of `server.properties` replaces the
value text of the one line it names, and the framework leaves the shared `plugins/bStats/config.yml` byte for byte unless
it is absent.

Framework-owned files (the `.ultitools-backup-<hex>` backups, `.ultitools-resource-hashes.json`, the credential store,
module JARs and transaction records) are not operator configuration.

### Rendering and save fallback

The internal config storage layer renders the whole YAML document through SnakeYAML, preserving content, comment text and key
order. Its existing line-terminator, BOM, final-newline and supported indentation-style rules remain in effect.

Every automatic write to a module configuration file - creating a file that does not exist, inserting a declared
key the file lacks, rewriting the framework's own token comments at start-up or reload, and the registration batch flush - goes
through one write gate. Each write declares the keys it owns; after rendering, every line outside them must be byte-identical
to the file as read (line terminators, BOM and final line break included), and the file must still hold the bytes it was read
from. Otherwise nothing is written, one warning names the file, the keys and the reason (never a value), and the declared
defaults run in memory. As of 7.15.0, a missing setting can be inserted alongside hand-aligned lines
without changing their spacing. A file using anchors, aliases or merge keys is never written automatically and is
named once per server run. A file the framework creates is created exclusively and never replaces a file that appeared
meanwhile. The residual window between the gate's last read and the replacement cannot be closed between an editor and the JVM.

A module's explicit save, an operator change written through `saveOperatorChange`/`saveOperatorMapEntry`, and a panel edit
go through the same gate, each owning only the settings or map entries it writes (see "Declared types, whole map keys and
persistence", [#599](https://github.com/UltiKits/UltiTools-Reborn/issues/599),
[#600](https://github.com/UltiKits/UltiTools-Reborn/issues/600)). No write normalizes layout or expands anchors: a
panel edit on a file the gate refuses replies with an error naming the reason, and the file keeps its bytes. The storage API signatures are unchanged.

#### Layouts the write gate cannot keep

As of 7.15.0, the writer can copy unchanged lines directly from the original file. It locates the edited
keys and comments by path, applies their new lines and parses the result again. A save must preserve every
other line and produce exactly the intended values. A no-op returns unchanged. A refusal leaves the file
alone and reports the keys and reason, with the line number when available.

When editing another setting, you can keep spaces used for alignment, blank lines, trailing spaces,
document markers, long keys, explicit keys and tags, mixed indentation widths, mixed CRLF and LF,
and both escaped and literal Unicode. Unchanged multiline values keep their spelling and separators,
including a final block scalar without a final newline. Leading zeroes (`007`, `0123`, `08`) and colons
inside flow lists or maps (`[06:00, 12:00]`, `{block: minecraft:stone}`) also keep their spelling.
Quote text that YAML might interpret as a number or date. Preserving the spelling does not change how
the file is read. The regression cases are in `OperatorFileWriterLayoutRefusalListTest`.

The following limits still apply.

- Expand anchors, aliases and merge keys into independent settings before saving.
- If an edit inside a section fails, match that section's indentation width to the rest of the file.
  When a byte-order mark directly precedes `---`, editing the first key can still fail. Deleting the
  first key in a file with a byte-order mark and unusual spelling elsewhere can also fail.
  Save as UTF-8 without the byte-order mark before retrying.
- A local edit can fail if rendering moves a comment across the edited lines. For example, adding
  an entry by replacing a whole mapping can fail when it ends with a commented-out entry. Edit the
  mapping by hand or write the new key separately. Before changing a value to multiline text,
  move any inline note above the key. Before replacing a whole section with a scalar, save any
  notes on its children separately. Replacing those children can still discard their notes.
- If an edited key shares a line with an unowned key, put each setting on its own line.
  For example, expand a flow map before changing a single entry in it.
- A block comment above a plain list item or a block mapping item can stay when another setting changes.
  Comments before flow items such as `- [1, 2]` can still make the rendered text impossible to parse.
  Editing a list without changing its length can also fail when items have block comments.
  Changing its length can drop those comments. Move them above the list key before editing the list.
- Edit a block scalar by hand if changing it would lose separator lines or alter its final newline.
  If the file contains only a byte-order mark, add a setting by hand first.
- A section left as `messages:` can receive missing children. An explicit empty value such as `{}`,
  `~`, `null` or `!!null` is preserved when a write only owns a child. Remove the explicit value or
  add the child by hand. Replacing a null value carrying an inline comment with a map can also fail.
  Move that comment above the key.

An insert directly after a key left with no value (`c:` with nothing after the colon) also keeps that key's bytes,
including when the inserted setting has a declared comment. The implicit empty value has no text span: its parser mark
on a later key's line does not make that line belong to it ([#628](https://github.com/UltiKits/UltiTools-Reborn/issues/628),
pinned by `OperatorFileWriterTest`). This applies to nested, dotted-section and mixed dotted-key layouts, with LF, CRLF
or no final line break. Real shared-line conflicts still refuse. To leave a text setting blank, write `key: ''`;
a key with no value is null, not an empty string.

As of 7.15.0, a file containing only spaces or indented comments can accept new settings, just like
a zero-byte file or one containing only blank lines or unindented comments. Startup inserts the
declared keys after the existing content. An operator change or panel edit inserts the named setting.
A save never inserts missing settings. A file containing only a byte-order mark still fails the layout
check, leaving the defaults in memory and the module loaded. A file holding only a tab, `---` or
`...` cannot be parsed and is protected as an unparseable file (never written). So are the two layouts under "Layouts the reader cannot read" below
([#580](https://github.com/UltiKits/UltiTools-Reborn/issues/580), [#617](https://github.com/UltiKits/UltiTools-Reborn/issues/617)). An operator change or a panel edit of a file deleted since it was read creates the file,
exclusively, holding only the named settings with their comments.

A runtime failure of the YAML library inside the gate is a refusal like any layout the gate cannot keep
([#624](https://github.com/UltiKits/UltiTools-Reborn/issues/624)). This covers a failure while a write's edit is applied
to the document, while the document is rendered, and while the rendering is parsed back for the self-check, on every gated
write. Nothing is written. The gate's one warning names the file, the keys, the step that failed and the failure's
class, never the failure's message, which may quote the file: for example `the file cannot be written at
autoreply.rules.foo: rendering the document failed (EmitterException)`. Any other unchecked failure in the same steps,
reading the file included, is refused the same way. An explicit write (`saveOperatorChange`, `saveOperatorMapEntry`, a panel edit) throws
`ConfigWriteRefusedException` naming the keys. An automatic write keeps its declared defaults in memory, as for any refusal.
No runtime exception from the library reaches the caller, so a module that rolls back on the documented `IOException` stays
in step with the file. Any other unchecked failure at start-up
never refuses the module: one warning names the file and the failure's class, and the declared defaults run in memory.

#### Known limitations: shared directories and reserved map keys

- **Separate writable configuration directories per server process.** Do not point two running servers at the same
  writable configuration directory. Stale-temporary cleanup protects staged files only within its own JVM; another JVM's
  load can delete a temporary file between staging and commit, failing that write with an `IOException`. A failed
  initialization flush can leave the entity protected until reload. Use independent writable directories rather than
  sharing live files; the framework provides no cross-process staging or cleanup coordination
  ([#610](https://github.com/UltiKits/UltiTools-Reborn/issues/610) item 3).
- **Do not use the literal `==` as an ordinary map key.** Bukkit reserves it as the serialization marker. A plain map
  containing that key is treated as one serialized value for save and reload, not merged or saved entry by entry. If a
  module changes one entry while an operator changes another, the module's change can remain unsaved or be replaced by the
  file's whole-map value on reload. Use a different ordinary key name; actual Bukkit serialized objects continue to use
  their marker normally ([#610](https://github.com/UltiKits/UltiTools-Reborn/issues/610) item 7).

#### Layouts the reader cannot read

Two valid YAML layouts were observed to be unreadable by the framework's comment-preserving reader with
SnakeYAML 2.2 and comments enabled. In the measured 2.2 environment, the framework treats such a file as **unparseable**:
it is never written (no insert, comment rewrite, save, operator change or panel edit touches it), the module runs on its
declared defaults at start-up (a reload keeps the running values), and the existing SEVERE line names the file:
`<Module or Plugin 'name'>: Cannot load <file>: <parser location>; file will not be overwritten`. Nothing is lost - the file keeps every byte - but
the operator's values in it are not used until the layout is changed.

- **A block anchor with a comment before its first child**
  ([#580](https://github.com/UltiKits/UltiTools-Reborn/issues/580)):

  ```yaml
  defaults: &defaults
    # Anchor setting note
    setting: inherited
  ```

  SnakeYAML's comment-aware composer reports `expected <block end>, but found '<block mapping start>'` at the first
  child (the server log names only the line and column). To make the file readable, move the comment above the anchored key (`# Anchor setting note` before
  `defaults: &defaults`) or after the first child. (A file that does parse with anchors, aliases or merge keys is read,
  and refused as a whole by the write gate - see above.)
- **A block scalar followed by a comment, a blank line and another comment**
  ([#617](https://github.com/UltiKits/UltiTools-Reborn/issues/617)):

  ```yaml
  a:
    content: |-
      one
    # n

    # m
    b: x
  ```

  SnakeYAML 2.2 throws a `ClassCastException` inside its composer on this layout. To make the file readable, remove
  the blank line between the two comments (or one of the two comments).

Saving first attempts a forced same-directory temporary file and atomic replacement. Only an unsupported atomic move, EBUSY,
EXDEV, or a permission/read-only refusal to create the temporary file allows the narrow fallback: exclusively create a backup
named `<file name>.ultitools-backup-<16 lower-case hex>`, copy and force the existing target's bytes, then overwrite and force the
existing target in place. If this server run already wrote such a backup for the same file and it still holds exactly the bytes
written, it is refreshed from the current target through a forced same-directory temporary and atomic replacement before the
target is opened. A backup creation/write/force or refresh rename failure refuses the save before the target is touched and
preserves the previous backup. No old-backup restoration or validation of the current target is implied by this refresh. Other
staging or move failures refuse the save. A fallback attempt logs one warning identifying the target, backup, cause and outcome.
Symbolic links remain links, with the backup beside the resolved target. The writer reads, writes or deletes no other name: an
operator's own `<file>.bak` is never touched.

A failure after the in-place write has opened the target does not leave a partial target
([#622](https://github.com/UltiKits/UltiTools-Reborn/issues/622)). Such a failure is a write that stops part-way, or a
failed force or close. The framework first puts the target back: it writes in place the bytes the target held
immediately before, which are exactly what the forced backup holds. It writes in place because the atomic move this
fallback stands in for was refused. It then removes that backup, and only then reports the `IOException`. So the file
holds what it held before the write, and agrees with a module that rolls its change back on that exception. A panel batch
puts back every file it opened and reports failure ([#582](https://github.com/UltiKits/UltiTools-Reborn/issues/582)).
If putting the target back fails too, one SEVERE names the file and the backup, never content. The backup is kept, and no
load deletes it. The configuration that wrote the file then treats it as changed since it was read, until a reload reads
it again: `isFileModifiedSinceSnapshot()` is true; an operator change or a panel edit is refused with
`ConfigWriteRefusedException` ("the file changed since it was read: …"); and `save()` writes nothing, with one WARNING
naming the keys. After this double I/O failure ([#626](https://github.com/UltiKits/UltiTools-Reborn/issues/626)), compare
the file with the kept backup, which holds exactly what the file held before the failed write, and copy the backup over
the file if needed before reloading or restarting.
A torn prefix can still be valid YAML: a successful reload clears the write protection, and a restart can insert declared
defaults for keys lost from the file. A successful reload also puts the declared default in memory for each lost key whose
setting the module had not changed, with one warning naming each key. Successful parsing does not prove the configuration
is complete; do not use reload or restart as a substitute for comparing and recovering it first.
A backup that served a successful in-place write is removed only after the next successful strict UTF-8 storage load, and
only while its bytes still match what the writer recorded; unreadable or unparseable files keep it. A file of the backup pattern that this server run did not write, or whose bytes changed
after it was written, is kept and named once at INFO; delete it yourself once it is no longer needed. Backup cleanup is best
effort and cannot turn a successful load into a failure. Apart from putting back the write that just failed, no restoration
from an older backup is attempted.

### Declared types, whole map keys and persistence

`AbstractConfigEntity` uses the document, converter registry and atomic writer for initial defaults,
explicit saves and panel updates. Typed collections resolve their full inherited generic types:
convertible values bind, invalid collection/map elements are skipped with a located warning, and an
invalid field value falls back to its initially declared default. Invalid reload values use that
default too. A key missing on reload binds its declared default - with one warning naming the key when the previous load
still found it, so an operator who deletes a key to reset it is told - unless the module changed that setting since the
last load or save, which keeps the module's value; the file is not changed either way, and
no later save re-adds the key ([#596](https://github.com/UltiKits/UltiTools-Reborn/issues/596)).
Warnings name the file, key and failed position/type and the converter's own
reason (the message it gave `ConversionException`, without the location prefix) as `(reason: ...)`;
secret-shaped values and nested credentials are redacted, the reason with them, and a multi-line
reason is kept on one log line. Raw diagnostic values use the same normalization:
control characters and Unicode line separators are replaced by spaces in warnings only, without changing
configuration values or file content. Unsupported declared types fail preflight before the file is read or created; register
`@ConfigConverterFor` or declare a supported plain-data shape. The built-in Bukkit serialization
fallback requires a registered alias; registered custom converters keep ownership of their types.
For every value `x` of the declared type whose collections and arrays contain no null element,
`fromPlain(toPlain(x))` equals `x`. Typed collections (including `List<Object>`) and reference arrays
(including `Object[]`) omit null elements on write with one located warning per field. Reading keeps
its existing skip/warning behavior; plain data in a declared `Object` slot is unchanged.
Null map values and null whole fields still round-trip. For every canonical
plain value `p` emitted by the converter (`p = toPlain(x)`), `toPlain(fromPlain(p))` equals `p`.
A converter may accept noncanonical input `q`; `toPlain(fromPlain(q))` is its canonical form (map keys excepted: a key the
file already holds keeps the file's text, see the typed-key paragraph below), and normalization is stable:
`fromPlain(toPlain(fromPlain(q)))` equals `fromPlain(q)`. Approved coercions
(number to String, numeric text to int/float, `"false"` to boolean and duplicate elements to a Set)
are supported. A `List<Integer>` reads `- '60'` as the number 60 and writes `- 60` the next time
its module changes that setting and saves it, or a panel edit sets it. Loading, reloading, a save that
did not change that setting and server stop never rewrite such a file on their own. Equality is semantic value comparison, not object identity; numeric plain values
compare by value. Reload merges and panel leaf edits rely on forward equality. A converter that adds
a value during reading without undoing that change during writing violates this contract.

Whole map keys, including `g.m`, `o.O` and `wave.`, are supported.
`@ConfigEntry.path` still splits at every dot: `chat.aliases` selects nested settings, whereas a
key `o.O` inside the bound map is one whole key. These are different path conventions. Legacy 6.2 files in which Bukkit
split a dotted key into nested mappings are read as they are, never automatically merged or renamed, and a save never removes
such an entry: it stays until the operator removes it (maintainer decision of 2026-10-04).

A map declared with non-text keys - `Integer`, `Long`, `Boolean`, `UUID` and the other scalar key types - loads and writes
([#673](https://github.com/UltiKits/UltiTools-Reborn/issues/673)). An entry the file already holds is always
written under the key text the file holds: a quoted (`'01'`), whole dotted (`1.0`), exponent (`1.0e10`), alternative
(`yes`, `off`) or upper-case spelling stays as written. Only a key the file lacks is written in its canonical text, and only
when that text reads back to the same key (text that would load as a number is quoted, such as `'25565'`). A save, a panel
edit and a write of one entry therefore never rename, requote, reorder or restructure an existing key, and removing an
entry removes exactly its line. `saveOperatorChange` and `changeAndSave` with a map setting write the whole map as the
module holds it, with the spellings of the last read: a key the operator respelled by hand since (`7: 70 # note` to
`'07': 70 # note`) is replaced by the module's entry and loses its comment on that line. Write the one entry instead, or
reload first. `saveOperatorMapEntry`, with or without an `EntryPresence` condition,
accepts the key's canonical text: `saveOperatorMapEntry("limits", "1")` reaches the entry the file spells `'01'`. A key the
operator respells by hand (`'01'` to `1`) is adopted on the next reload, without a conflict and without a write.

When a file holds one such key in several spellings, such as `1:` and `'01':` in a `Map<Integer, String>`, the module still
loads with the existing warning and binds the first spelling, but every write of that setting is refused until the operator
deletes all but one spelling and reloads: a save names the setting's changes in one warning as not written, and an operator
command or a panel edit throws `ConfigWriteRefusedException`. Both reasons name the file, the setting and the key (shown as
`<redacted>` below a secret-shaped key), never a value. The check reads the file's own keys, so it applies even when the
module removed that key or emptied the map. The file's other settings are written normally.

Known limits of typed map keys. (1) If the operator respells a key by hand (`'01':` to `1:`) while the module holds an
unsaved change to that same entry, the next reload keeps the file (the operator's bytes win, with the existing conflict
warning) and the module's unsaved change to that entry is dropped; save module changes before hand-editing that entry.
(2) Before 7.10.1, a key the operator added or respelled by hand (`'01':`) was not found by a write before the next
reload: a removal left it, and a write of the same key could add a second spelling (`1:`). As of 7.10.1 the write uses the
file's spelling; on an older version, reload after hand-editing map keys before the module writes them.
(3) For a `SortedMap` whose key type compares different texts as one key (`BigDecimal` `1.0` and `1.00`), the several-spellings check does not detect the two spellings as one key,
because it matches keys with `equals`. For the same reason a write of one entry does not find a key the operator respelled
that way since the last read: with `'1.0'` changed to `'1.00'`, a command removing `1.0` returns normally, but the file is
unchanged and the entry returns on reload. No shipped module uses such a map; avoid writing one key in two numeric spellings.

A declared setting written as a flat dotted key is that setting (#612). When a module declares
`@ConfigEntry(path = "features.chat")` and the file holds `features.chat: false` instead of `features:` / `chat: false`,
the module binds `false`; the same holds for any split of the path's dots (`a.b:` / `c: 1`
for `a.b.c`). The framework never adds a nested copy of such a setting: a missing-key insert, a module save, an
operator command (`saveOperatorChange`, `saveOperatorMapEntry`) and a panel edit write the setting on the line that
holds it, through the write gate, and the panel shows it once under its setting path. `@ConditionalOnConfig` reads
its key with the same document reader and the same rule, so it reads the value
the module binds, before and after a start-up insert; only a boolean value counts. `isPresentInFile` reads a
path the same way (a flat dotted key counts as present). A setting written in two forms in one file, such as
`features.chat: false` and `features:` / `chat: true`, is refused before module code runs: the module does not load
(a reload is refused and keeps the running values), and the message says the setting is written in two forms and names
the file and the setting path. As of 7.7.2, it also lists the actual YAML locations (`features.chat:` and `chat:` below `features:`), never a value.
The same holds for a path `@ConditionalOnConfig` reads that no config entity
declares: the module's component scan is refused.
Two forms holding the same value are refused too; accepting equal copies would let a later write change one copy and
refuse the module at the next start. Delete one of the two lines and restart. This applies to declared setting paths only:
keys inside a map value keep their whole-key meaning (`o.O` above).
A setting the file lacks is inserted below the section the file already holds it in, never into a second form of that
section ([#614](https://github.com/UltiKits/UltiTools-Reborn/issues/614)): below the longest prefix of the
setting path the file holds as a section (a mapping, or a key with no value), the rest of the path as nested keys. With
`a.b:` / `c: 3` and a declared `a.b.d`, the start-up insert writes `d:` under `a.b:`. When a declared setting of the same section is written with the rest of its path as
one dotted key below the section, such as `a:` / `  b.c: 3`, the missing `a.b.d` is written the same way beside it,
`  b.d: 2`, never as a nested `b:` / `d:` copy (maintainer decision, gate-1 review of the #614 fix); when such siblings are
written in different splits, the insert is refused as below. When the file holds that section in several forms, the setting goes below the one
form that holds another declared setting of the section; when none or more than one does, the insert is refused: the
WARNING (or, for an operator command, `ConfigWriteRefusedException`) names the file, the settings and the section, never a
value, and the declared default runs in memory. The same holds for an operator command, an operator change and a panel
edit that insert a setting.
For a `Map<String, String>` the wrongly shaped nested value is skipped with a warning.
Explicit `null` is stored and binds to reference fields (primitive null is a mismatch). UUIDs, enums,
sets and registered Bukkit values use converter plain output, not Java class tags. A Bukkit value
loaded into an `Object` slot remains a plain map. Unknown runtime objects refuse saves without
changing the file.

Panel JSON uses the same conversion path as file binding and saves: integral numbers within the long
range become plain `Long`; integers beyond the long range are kept exactly as `BigInteger`.
Fractional numbers keep the existing `Double` route, objects ordered maps and arrays lists before typed conversion.
A panel write persists only touched fields; unrelated unsaved code edits remain dirty. Validation
runs before any missing-key or panel persistence. Snapshots track successful effective values,
separately from the raw document and byte fingerprint. Reordering a map is dirty, but an order-only
save acknowledges its new effective order without changing operator file order, comments or bytes.

A module's `save()` writes only what the module changed in memory since the last load or save, and only
where the file still holds what it was read with ([#599](https://github.com/UltiKits/UltiTools-Reborn/issues/599);
maintainer decision of 2026-10-04, "what code may write, by file type"). A setting is written when all three hold: the
module changed it; the file still holds at that key exactly the value the framework last read or wrote there; and that
value is the one the module started from - it converts, without a conversion warning, to the setting's value as last loaded
or saved. A setting declared as a `Map` is written entry by entry, following the declared map types into nested maps: only
the entries the module added, changed or removed are set or removed (a map that is empty, or that the module empties, is
written as a whole, because its key line changes with its first or last entry). Any other value - a list, a
`ConfigurationSerializable` such as a Bukkit `Location` or `Vector`, the value of a typed map entry that is not itself a map -
is one value, written whole or not at all, so the file never holds a value mixed from the module's and the operator's. A
setting declared as `Map<String, Object>` or as a raw `Map` is split one level only: a plain nested map below it is one value.
The same rule decides what is one value for the reload merge (a conflict over a composite value or a list takes the file's
whole value and names the key only), for a panel edit inside a composite value (the whole value is the unit written - the value the
framework last read with that field changed - and only while the file still holds exactly that whole value at write time;
otherwise the edit is refused naming the setting, "the file changed since it was read; reload first", and nothing is
written), and for `saveOperatorMapEntry` (map keys that reach inside an entry that is not a map throw `IllegalArgumentException`
and nothing is written). These module-programming argument errors may include the supplied map keys; do not relay their
messages to players or panel clients. A save never inserts a key the file lacks, never rewrites a comment and never removes a
map entry the module did not remove. So a value the operator edited on disk since it was read, a key the operator deleted, a
value or list element the framework could not use (`interval: 3O0`, `[60, 30, 10, abc]`) and a split map entry are
never written over by a save, whether or not the module changed that setting
([#596](https://github.com/UltiKits/UltiTools-Reborn/issues/596)). A change that is not written stays in memory, and one
warning per save names the file and those keys, never values; a key the write gate refuses is named in the gate's warning
instead, with its reason. The write goes through the write gate above, so every other line of the file stays byte for byte,
or nothing is written. "The file still holds what was read" compares the text the framework last read or wrote: an
operator edit saved to disk without `/ul reload` - even one that keeps the value, such as `y: 64` changed to `y: 64.0` -
makes a later module change of that setting not written (named in the warning) until a reload reads the file again;
nothing is lost, and the module's value stays in memory. With nothing to write the file is not touched (bytes and modification time stay). A failed write
never acknowledges the pending effective values as saved. Use `save()` for a change the operator asked for through the
module, or for shipped text the module re-renders after a language switch.

For a command the operator runs to change exactly one thing, use one of these methods:
`AbstractConfigEntity#saveOperatorChange(String...)` writes exactly the named settings (`/setspawn` names the six
`spawn.location.*` entries), and `#saveOperatorMapEntry(String, String...)` exactly one entry of a setting declared as a
map (`/autoreply` names one rule; the entry is inserted when the file lacks it and removed when the module's map no longer
holds it; each map key is one whole key, so `play.example` is a single key). The operator's request is their consent: the
module's value replaces what the file holds at the named keys, including a value the operator edited there by hand; a
named setting the file lacks is inserted with its comment. Nothing else is written - not even another setting the module
changed - and the write goes through the write gate owning only those keys. Naming a setting declared as a map with
`saveOperatorChange` writes the whole map and drops entries the operator added by hand; use `saveOperatorMapEntry` for a
command that changes one entry. As of 7.12.2, an entry that the last load could not read is not replaced or dropped this
way: a write that would delete it is refused. A refusal (a file that cannot be read or
parsed, uses anchors, has a layout the write cannot keep byte for byte, or changed while the write was being prepared)
throws `com.ultikits.ultitools.config.ConfigWriteRefusedException`, an `IOException` whose message and
`getReason()` name the reason without any value; the file keeps its bytes and the in-memory value stays, unsaved. A path
that is not a declared entry, or a map-entry call on a setting not declared as a map, throws `IllegalArgumentException`
and writes nothing. Both run under the entity monitor and must be called on the server thread.

A map-entry write can also be made conditional on whether the entry is in the file
([#623](https://github.com/UltiKits/UltiTools-Reborn/issues/623)): `#saveOperatorMapEntry(EntryPresence, String, String...)`
with the enum `com.ultikits.ultitools.config.EntryPresence`. Use `MUST_BE_ABSENT` for a command that creates an entry
(`/autoreply add`) and `MUST_BE_PRESENT` for one that changes an existing entry (`/autoreply setkeyword`). A module therefore
needs no second read of the file with its own parser. The condition is decided on the read whose bytes the write gate
verifies the edit against, and the gate checks those bytes again immediately before it replaces the file. So an entry the
operator added or deleted by hand since the load is seen, and an edit saved after that read makes the gate refuse the write
as "the file changed". "Present" means the entry's whole key path exists where the framework reads the setting: its nested
keys, or the flat dotted form ([#612](https://github.com/UltiKits/UltiTools-Reborn/issues/612)), followed by the map keys,
each one whole key. An entry holding `null` is present. An entry under a missing, `null`, empty (`{}`) or non-map key is
absent, and so is every entry of a missing, empty or comment-only file. When the condition does not hold, nothing is
written (bytes and modification time stay) and the framework logs nothing above FINE. The call then throws
`com.ultikits.ultitools.config.ConfigEntryPresenceException`, a `ConfigWriteRefusedException`: `getRequired()` names the
condition that failed, and `getReason()` names the entry's key path, never a value. A `null` condition throws
`IllegalArgumentException`. A call that passes a literal
`null` as the first argument, `saveOperatorMapEntry(null, "path", "key")`, does not compile, because it is ambiguous
between them; cast the `null` to the intended type (it then throws `IllegalArgumentException`).

**Known limitation retained (#626): a new map key that contains a dot is written unquoted and named
by its dotted path.** A map entry added through the write gate (for example `saveOperatorMapEntry` with
the key `x.y`) is rendered as a plain `x.y:` line; an existing key keeps the quoting the operator gave
it. The framework always reads such a key back as one whole key, but Bukkit's own `YamlConfiguration`
splits it into `x` and `y`, so a plugin that reads the file through Bukkit sees a nested section
instead. Warnings and refusal reasons join the path with dots, so `'autoreply.rules.x.y'` can mean the
whole key `x.y` or the nested keys `x` and `y`. Read map settings through the framework, not
through Bukkit, and prefer map keys without dots (for example `-` or `_` as a separator) when an
entry name is chosen by a command or the panel; when a diagnostic names a dotted path, check the file
for both forms.

Unreadable, unparseable and non-UTF-8 files are protected on every entity write path. Initial load
keeps declared defaults and logs one SEVERE naming the file and safe cause. A
failed reload keeps running fields and the file unchanged and throws `ConfigurationException`
(`CONFIG_LOAD_FAILED` for an unreadable file, `CONFIG_PARSE_FAILED` for one that does not parse)
naming the file and the same safe cause, instead of logging and returning normally; the entity logs
nothing itself, because its caller reports it: `ConfigManager#reloadConfigs` lets it through, the
module's reload logs one SEVERE line naming the module and the cause, `/ul reload <module>` replies
that the module failed to reload, and a full `/ul reload` names the module among its failures. A
module that calls `reload()` itself and catches only `IOException` sees this unchecked
exception propagate; catch `ConfigurationException` to report it in the module's own reply.
Explicit save does not clear protection; only a later successful load permits writes again.
Parser diagnostics expose only numeric line/column metadata, never source snippets or scalar values.

**Partial module reload (accepted behavior, #593 / #598).** The first failing configuration file stops that
module's remaining reload steps. Earlier files keep the values already reloaded; the failed file keeps its running
Reloading message overrides, refreshing token comments and invoking the module hook are not reached.
files can therefore keep old-language framework comments. Fix the failing file and complete a successful reload to
refresh them; a full `/ul reload` applies a changed server-wide language. There is no module-wide rollback.

`validateProposedProperties` and `updateProperties` report a refused edit as an edit that was
not applied, naming each violating declared configuration key (for example `allowed-commands`, not Java member
`allowedCommands`). The file and running values are unchanged; correct the proposed values and try the edit again.
These edit diagnostics do not ask for a restart.

An annotation comment that is exactly one `{key}` token (surrounding whitespace ignored) is resolved
from the module catalogue. Start-up and reload rewrite, in the current language, only the comment
lines above a token entry that the framework can identify as its own (a save, an operator change and a panel edit rewrite no
comment; a key one of them inserts gets its comment): as of 7.3, every contiguous run in the key's
comment block, even across a blank line separating it from the key, that equals byte for byte what the framework writes (the entry's
column, `#`, a space and the text) for the token's text in a catalogue the module's jar ships, for the text the
module resolves now, or for the bare token. Equality is the only test; the same text without the space
after `#` or at another column is the operator's. Every other comment line - a note an operator wrote above a token entry, a framework comment the
operator edited, a literal-entry comment - is kept byte for byte, permanently (maintainer decision of
2026-10-04, [#604](https://github.com/UltiKits/UltiTools-Reborn/issues/604)). A framework comment whose text no
shipped catalogue holds any more - an older module version's wording - is recognised only when the module
lists that text in the `@ConfigEntry(previousComments = {...})` attribute (default empty):
a comment equal to a listed text, in the same exact written form, is replaced by the current catalogue
text and follows the language from then on (maintainer decision of 2026-10-04); otherwise it is kept as
it is. A token entry without any comment gets the framework's.

A framework comment line the operator deletes, keeping its setting, is written again at the next start
and at the next `/ul reload`, with or without a language switch, at its place above the setting and in the
language selected at that moment - unless a comment line of the operator's own remains directly above the
setting: that line is then the setting's whole comment, it is the operator's, and nothing is written above
it. No value, key or line the operator wrote changes; with a language switch, the setting's other framework
comments follow the switch as usual (pinned by `DeletedFrameworkCommentTest`).
Deleting the line alone is therefore not a way to remove the comment: to leave a token setting without the
framework's comment, replace the line with a comment of your own - even a bare `#` - which the framework
cannot identify as its own, keeps, and writes nothing above. Deleting
the whole setting, its comment and its key, brings it back at the next start with its default value and its
comment, after the remaining settings rather than at its old place.
Catalogue lookup failure keeps the literal token and warns once per entry per load. Comment text
uses the document's YAML line-break/control-character sanitation, including the panel payload.
A failed comment-only rewrite does not fail load or discard bound values, logs one warning and marks
nothing for a later save. No-op comparison includes these comments.

A panel edit replaces an operator-edited value at exactly the keys it names - the operator's consent - and warns about
nothing ([#600](https://github.com/UltiKits/UltiTools-Reborn/issues/600)). A save never replaces an operator-edited value (above). Comment/layout-only edits, equal candidate values and
failed writes report nothing. The check and write run under the same entity monitor.

### Removed mutable configuration accessor

`AbstractConfigEntity#getConfig()` is not available in 7.0.

Use `isPresentInFile(String)` for presence in the last successfully loaded document: undeclared keys
and explicit null count as present; unreadable/unparseable loads report false. The path is read the
way a declared setting path is (#612): split at its dots as nested keys, held as one flat dotted key, or any mix of the
two; the key counts as present when the file holds it in any of these forms, so a whole map key containing a dot is
found too. Read or mutate declared fields and call `save()` instead of mutating Bukkit storage.
An unrecompiled caller invoking the removed accessor sees `NoSuchMethodError`. See the removal
record in `compatibility/archive/6.x/records/6.3.0.md`.

### Registration batches

Package/directory configuration registration buffers initialization writes until every
entity binds and validates. A refused batch creates no file and changes no existing file, including
missing-key and language-token comment rewrites. Once accepted, files persist independently; an I/O
failure preserves earlier successful files and protects the failed entity until a successful reload. As of 7.10.1 the same
holds for standalone registration, except that a failure to refresh only its comments logs a warning and protects nothing.
The flush writes through the write gate (see "Rendering and save fallback") and only while the file still
holds the bytes read at registration; an edit made in between is kept, with one warning.
Standalone registration still writes immediately. Framework-internal initialization bridges are not
a module transaction API.

### Superseded-copy configuration ordering

This applies when module authors or integrators call `PluginManager.register(...)` with a higher version
of a running module's main class, passing either the class or an instance. External plugins calling
`UltiToolsAPI.connect(this)` do not trigger this replacement.
Managed [`/upm` updates take effect at restart](#module-changes-wait-for-a-restart-as-of-700).

No configuration of a loaded older module copy is saved before, during or after a newer copy replaces it
(maintainer decision of 2026-10-04, "what code may write, by file type": no replacement save of whole entities, because a
module update is not an operator's request to write). The newer copy is constructed and reads the files as they are; the old
copy's unsaved changes or a protected (unreadable or unparseable) old file do not block the replacement.

After compatibility checks and before the new copy's container refresh, the framework releases the panel
responders, EventBus handlers and tab completers recorded against the old instance so the new copy can claim
the same message types and completer keys (#562). If loading fails before the new copy's `registerSelf()`
returns `true`, including when it returns `false` or throws, the framework removes the entries recorded against
the new instance in those three registries and releases its configuration entities.
The old copy keeps running, its configuration entities stay registered and the framework restores any registrations
it released from that copy.

As of 7.7.3, this guide clarifies the order in place since 6.3.0. Recovery of the old copy is guaranteed
only until the new copy's `registerSelf()` returns `true`. The framework then
warns once about any dropped changes, naming the file and keys but never the values, and unloads the old copy,
releasing its configuration entities. An exception during subsequent resource, command or listener registration
can leave both copies unloaded. For example, if an automatically registered `BrigadierCommand` throws from
`node()`, the framework tears down the new copy without restoring the old one.

### Configuration registry server-thread confinement

All ConfigManager registry operations are server-thread confined while a server
runs. Direct off-thread register/registerAll/saveAll/unregisterAll/reloadConfigs calls warn once
and do no work. Getters, toJson/getComments and both loadFromJson overloads warn once and throw
IllegalStateException, rather than returning a misleading empty result or successful write.
The no-server case remains supported. getAllConfigEntities preserves null for an unregistered
module and otherwise returns an unmodifiable detached map; its entities are not copied.
Panel update, upload-write and reconnect upload-read callbacks queue their whole operation and
return immediately off-thread, responding only after the queued operation runs. Registry guards
precede entity monitors. Multi-file panel transactions retain deterministically ordered touched-entity
monitors through validation, preparation, commit and acknowledgment or rollback; direct single-entity
persistence uses its existing monitor. No separate manager lock or blocking scheduler wait is used.
Async registry callers must schedule on the server thread.

### Configuration release; nothing written at stop

Module unload releases that module instance's configuration registry entry even
when its unload hook or context close throws. **Nothing writes configuration at server stop, at
module unload or uninstall, or at module replacement** (maintainer decision of 2026-10-04: no
shutdown or replacement save of whole entities; a lifecycle event is not an operator's request to
write). At stop, and at a normal unload or uninstall, after each module's unload hook and container
`@PreDestroy` callbacks and just before its release, every configuration of that module holding module
changes that were never saved is named in one WARNING - the file and the changed keys, never values -
and the changes are dropped; the framework's final step at stop names, the same way, anything still
registered. A superseded copy is named once by the replacement's own drop warning instead. A configuration whose file
could not be read or parsed at its last load is named once instead. An operator's edit made
while the server runs is never touched at stop. A module persists a change when it makes it, with
`save()` (only what the module changed, where the file still holds what was read) or
`saveOperatorChange`/`saveOperatorMapEntry` (exactly what an operator's command names).
`ConfigManager#saveAll()` keeps its signature, writes nothing, reports as above and is
`@Deprecated(since = "6.3.0")`.

### Configuration init and reload thread contract

Configuration init, reload, manager reloadConfigs and module reloadSelf refuse
calls off the server thread while a server runs. One warning names the module, entity path when
applicable and caller thread; no field/file/lifecycle action occurs. Checks precede entity monitors.
The no-server test harness case remains allowed. `reloadSelf()` is `final`. Async third-party callers must
schedule their reload on the server thread.

Test fixtures that install a Mockito `Server` must provide a non-null `getLogger()` result, as
Paper does, and explicitly stub `isPrimaryThread()` to match the scenario. An unstubbed server
reports `false` and returns a null logger, so the off-thread refusal encounters a
`NullPointerException` while logging instead of returning normally (#582). For ordinary synchronous
configuration tests, return `true` from `isPrimaryThread()`; for refusal tests, return `false` and
provide a logger. Do not use an incomplete server stub as evidence of a runtime writer failure.

### Reload merge rule

Reload compares the last effective disk baseline, current serialized fields, and
incoming disk values. Memory-only changes survive and stay dirty; disk-only changes are adopted.
Maps merge recursively by whole keys; lists and scalars are atomic. Conflicts take the file's value
and warn with the located key and, for a scalar, the discarded value, redacting secret-shaped values; a conflict over a list
or a composite value names the key only. Absent map keys
and explicit null differ. A whole declared field missing from the file binds its declared default when the module had not
changed it (one warning, naming the file and key, when the previous load still held the key - that is, the operator
deleted it), and keeps its live value when the module had (both with the declared-default baseline); the file is not
written.
Unreadable/unparseable reloads keep live values, protect the file and throw
`ConfigurationException` naming the file and the safe cause (#589).
After a module's message overrides are reloaded, and before its own reload hook, the framework rewrites
only its own comment lines of that module's configurations in the new language, through the write gate over a fresh
read; no value, key or other comment line is written ([#594](https://github.com/UltiKits/UltiTools-Reborn/issues/594)).

### Panel edits inside map entries

A changed panel leaf inside a declared map setting is applied through that field's
full declared-type converter. Real whole keys containing dots remain whole. A path with multiple
readings refuses with every reading named; an unknown changed key is explicitly refused. Any refused
changed key refuses the whole payload, naming all refused paths. Unchanged displayed leaves are not
edits, including undeclared operator keys and ambiguous paths. Leaf edits preserve unrelated pending in-memory siblings and their dirty state,
and preserve independently edited disk siblings without acknowledging them. Full declared-field
conversion and validation still run: the live field is serialized, only targeted plain leaves are
patched, and the registry binds that candidate once. The round-trip contract preserves untouched
bound siblings without any type-specific map/object merging. Only targeted leaves are persisted, through the write gate
owning exactly those leaves (a map that is empty, or that the edit empties, is owned whole).

A panel edit of one field inside a composite value (a Bukkit `Vector` or `Location`, also as a map entry) writes that whole
value exactly as the file held it with only the edited field changed, so the other fields keep the bytes the operator wrote
(`y: 64` and `pitch: 0` stay, never `64.0`). A whole number - sent by the panel, or already in another field of the value in
the file - is widened to a floating-point number for the conversion where the module's own value holds one (Bukkit's `Vector`
does not widen by itself), and the edited field is written in that type (`7` is written as `7.0`), so the file the edit leaves
behind loads ([#609](https://github.com/UltiKits/UltiTools-Reborn/issues/609)). A whole number in the file in a `Vector` or
`BlockVector` coordinate (`y: 64`) loads as that number: Bukkit's `Vector` reads its coordinates as `Double` only, so
the framework widens `x`, `y`
and `z` of a `Vector` in memory only - the file keeps `y: 64`, an unchanged save writes nothing, and no other type is widened.
An edit below a map group the module removed in memory and has not
saved is refused, naming the key with "not found in memory".

### Multi-file panel persistence

`ConfigManager#loadFromJson(String)` validates every touched configuration, stages
all changed files through the write gate, and only then replaces them. Each file is replaced only while it still holds
exactly the bytes it was staged against, checked again immediately before its move: a file an operator saved in between
refuses the whole batch with `ConfigWriteRefusedException` naming that file, the operator's save is kept, and the files
already replaced are restored to exactly the bytes they were verified against. Entity baselines and raw acknowledgments advance
after every commit succeeds. An in-process staging/replacement failure restores the complete prior entity state, removes
staged temporaries, and rethrows the original error; on disk, the rollback acts only on bytes the batch itself still owns
([#673](https://github.com/UltiKits/UltiTools-Reborn/issues/673)). A file the batch did not replace - never reached, or its
replacement failed with an ordinary error, which leaves it holding its previous bytes - is never written or deleted by the
rollback, so an operator save made while the batch was failing is kept. A file the batch replaced is put back only while
it still holds exactly the batch's bytes; one the operator saved after the replacement is kept, and one WARNING names it.
A file whose own put-back failed is left as the SEVERE describes, with its framework backup: the rollback does not write
it again, and its configuration refuses every write until the operator compares the two and reloads.
Recovery errors are attached as suppressed exceptions; persistently unavailable storage can prevent
restoration and is not falsely reported as a successful rollback. Semantic no-ops write nothing.
This is not a crash-safe multi-file transaction: a JVM crash between moves can leave a partial batch.
The single-file opt-in helper for #545 does not change this limitation or the panel's writer.
Internal staged-entity
coordination bridges are not a module transaction API.

### Writing operator files a module manages

`com.ultikits.ultitools.config.OperatorFiles` is the way a module writes a YAML file it
manages on an operator's behalf - a kit file, a menu file - on an explicit operator edit (maintainer decision of
2026-10-04: such a file gets only the edited part; comments and other keys are kept). `OperatorFiles.read(File)`
returns the file's text (strict UTF-8) and the SHA-256 of its bytes; `OperatorFiles.write(Snapshot, Map<List<String>,
Object>)` writes only the named whole keys (a key containing `.` is one key), through the configuration write gate,
only while the file still holds the snapshot's bytes, and returns `WRITTEN`, `UNCHANGED`, `FILE_CHANGED` or `REFUSED`
(a layout the gate cannot keep byte for byte, or anchors, with one WARNING naming the file, the keys and the reason).
Values must be plain data - serialize an `ItemStack` first; anything else throws `IllegalArgumentException` before
the file is touched. It never creates, deletes or renames a file and is not for `@ConfigEntity` files, which keep
their own save rules. Its publication, live-link handling and backed in-place fallback are unchanged by the separate
opt-in API below.

As of 7.7.2, when a batch assigns both a parent and a child path, the complete parent value must contain the child
with the requested value (#1470). A missing child differs from an explicit `null`. Both module authors and
external plugins can keep submitting consistent assignments in either order. Remove conflicting assignments
before calling `OperatorFiles.write`, which now throws `IllegalArgumentException` before I/O for such batches.

### Strict single-file module YAML publication (6.4.0, opt-in)

`com.ultikits.ultitools.config.CrashSafeYamlFiles` is a YAML-only helper for a module's **explicit operator
create/edit action** (#545). It does not automatically migrate any module, `OperatorFiles.write`, `@ConfigEntity`,
framework state or credential file. It is not an arbitrary byte writer, a whole-file overwrite API, a repair tool,
a delete/rename API or a multi-file transaction.

```java
OperatorFiles.Snapshot snapshot = OperatorFiles.read(kitFile);
OperatorFiles.WriteResult edited = CrashSafeYamlFiles.write(snapshot,
        Collections.singletonMap(Collections.singletonList("items"), serializedItems));
// Or, for an explicit create action (the parent directory already exists):
OperatorFiles.WriteResult created = CrashSafeYamlFiles.create(newKitFile,
        Collections.singletonMap("items", serializedItems));
// A module updates live state only after WRITTEN (or UNCHANGED for an edit).
```

- `write(OperatorFiles.Snapshot, Map<List<String>, Object>) throws IOException` owns only the named complete key
  paths. It reuses the config gate's plain-data validation, snapshot fingerprint, parse/render/reparse checks and
  exact unowned-byte protection (comments, unknown keys, BOM and line endings included). A later operator save is
  `FILE_CHANGED`; malformed, anchored or unpreservable YAML is `REFUSED`, never repaired. A missing target is
  `FILE_CHANGED`, not recreated. An empty edit and a semantic no-op are `UNCHANGED` without staging or metadata changes.
  Both write APIs still accept consistent parent and child assignments in either order (#1470).
  As of 7.7.2, if the requested child is missing from the assigned parent or has a different value, `CrashSafeYamlFiles.write`
  throws `IllegalArgumentException` before I/O. An explicit `null` requires a present child with a null value.
- `create(File, Map<String, Object>) throws IOException` validates and copies the complete plain-data root map.
  Keys containing dots are literal keys, null values are valid, and an empty map is a valid creation. Any existing
  entry, including a directory or dangling symlink, is `FILE_CHANGED` even with identical bytes. It never claims an
  empty final path and then fills it. It returns `WRITTEN`, `FILE_CHANGED` or `REFUSED`, never `UNCHANGED`.
- Both methods copy and validate arguments before I/O. Null arguments/keys, invalid write paths and non-plain values
  throw `IllegalArgumentException`; serialize Bukkit objects first. Neither helper changes the module's live objects.

**Support and metadata are deliberately bounded.** The supported entry points take `File` (a snapshot also comes from
`OperatorFiles.read(File)`) and therefore use the JVM's default filesystem. The helper requires ordinary files
on a local default POSIX filesystem with native atomic rename/link semantics, working POSIX attributes and an already
existing parent. The real parent is resolved before appending the final basename, so a parent symlink followed by `..`
keeps filesystem meaning. There is no path sandbox; modules supply trusted paths. An existing final symlink is refused,
live or dangling; directories/devices and other nonregular write targets are refused, not followed or replaced.

Existing files preserve exactly the nine POSIX permission bits, owner and group, applied and verified on the staged
inode before commit. Failure to reproduce a promised attribute aborts publication. A file the process cannot write, or
with no POSIX write bit, is refused even if directory permissions would permit replacement. Staging is exclusively
created at 0600 before any content, written through that created channel, narrowed to 0000 before any necessary
owner/group transition, then given its final mode and verified. New files keep the process-created owner/group and
0600: **this is the helper's default, not a change to other writers**. Non-POSIX providers (normal Windows included) and a
Java-exposed ACL view on parent/target/stage cause refusal. Attribute lookup failures are not evidence of no ACL.

No ACL copier is supplied. The absence of a Java ACL view does **not** establish the absence of Linux `setfacl` or
default ACLs, SELinux labels or other metadata Java does not expose. Do not adopt this helper for a file whose layout
requires preserving those, xattrs, alternate streams, special mode bits, inode identity, hard-link relationships,
creation timestamps or arbitrary flags. Replacement creates a new inode; existing hard-link aliases keep old content.
Unknown metadata follows replacement/new-file semantics; the helper cannot detect every incompatible layout.

**Publication and interruption.** A random same-directory `<name>.ultitools-stage-<32 lower-case hex>.tmp` receives
all UTF-8 bytes and metadata, `FileChannel.force(true)` and successful close **before** publication. Existing-file
commit is successful `Files.move(stage, target, ATOMIC_MOVE)`; unsupported atomic replacement throws (including
`AtomicMoveNotSupportedException` unchanged). Creation uses `Files.createLink(target, completedStage)`, not an atomic
move pretending to be exclusive create. Native POSIX `link` creates a new entry atomically or fails on an existing
entry (including symlinks); this is not a blanket atomicity claim for every NIO provider. Unsupported link publication
throws `IOException`. There is **no** copy, ordinary move, in-place truncation or journal fallback in this helper.

Directory forcing is best effort after publication (creation: after link, and again after temp unlink); a failure warns
once per directory/reason and does not misreport committed data as unchanged. `WRITTEN` means complete publication,
not universal power-loss durability. With a functioning OS/filesystem, a process crash leaves old/absent or complete-new
final content; OS crash, sudden power loss, remote storage, device/controller failure and filesystem recovery remain
outside that guarantee. Same-JVM config writes share a lock and recheck bytes/kind/promised metadata before commit,
but there is no cross-process lock and an external editor/rename/chmod can race the final check-to-publication window.
Do not share these files with concurrent uncoordinated writers.

**No automatic recovery.** There is no startup scan, journal, replay, promotion or rollback. Cleanup touches only the
exact temp this invocation created, and only while a non-null file key and regular-file kind still prove its identity.
Unknown/changed/unreadable identities and failed cleanup leave a warning naming the retained temp. A pre-commit cleanup
failure does not mask the original error; a post-commit one still returns `WRITTEN`. Later invocations never reuse or
remove a prior temp, and strict reads never run the legacy temp/backup maintenance. After stopping the server and
competing writers, inspect the target and named leftovers; do not assume a temp is newer or authoritative or promote it
automatically. Remove only a temp recognized as no longer needed, otherwise keep it and use an independently trusted
backup or the module's explicit recreate action. Retained temps may contain new data with the declared final POSIX mode;
protect them like the YAML file itself.

### Migrating legacy parsers to converters

For a custom type, remove `parser = ...` from the field and place a public top-level converter
with a public no-argument constructor in the module's `@UltiToolsModule.scanBasePackages`.
The package scanner discovers top-level classes only, not nested converter classes. Converters are discovered before configuration
construction and are not IoC beans: do not depend on injected services or constructor side effects.
Two registrations for the same exact class refuse load naming both converters. Lookup uses the module's exact registration, then its
non-exact superclass/interface registrations, then the framework's registrations in the same
order, generic collections/arrays/enums/Object, and registered Bukkit serialization fallback.
`exact = true` prevents a registration from serving subclasses.

Here is a map-shaped value migration. Put the value/field members in a module class named
`MigrationExample` in package `example.config` (imports go before the outer class). Put the converter
in its own public top-level `TokenConverter.java` in the same scanned package, as shown separately. `Token`
must provide semantic `equals`/`hashCode` in production so round-trip comparisons mean value equality.
The converter deliberately accepts only the one-key shape it can reproduce; accepting extra keys
and dropping them would violate `toPlain(fromPlain(p)) == p`.

```java
import com.ultikits.ultitools.annotations.ConfigEntry;

public static class Token {
    public String text;
    public Token(String text) { this.text = text; }
    @Override public boolean equals(Object other) {
        return other instanceof Token
                && java.util.Objects.equals(text, ((Token) other).text);
    }
    @Override public int hashCode() { return java.util.Objects.hashCode(text); }
}

@ConfigEntry(path = "token")
private Token token = new Token("hello");
```

```java
// TokenConverter.java: a separate top-level source file.
package example.config;

import java.util.LinkedHashMap;
import java.util.Map;
import example.config.MigrationExample.Token;
import com.ultikits.ultitools.config.convert.ConfigConverter;
import com.ultikits.ultitools.config.convert.ConfigConverterFor;
import com.ultikits.ultitools.config.convert.ConversionContext;
import com.ultikits.ultitools.config.convert.ConversionException;

@ConfigConverterFor(Token.class)
public class TokenConverter implements ConfigConverter<Token> {
    public TokenConverter() { }
    @Override public Object toPlain(Token value, ConversionContext ctx) {
        if (value == null) { return null; }
        Map<String, Object> plain = new LinkedHashMap<>();
        plain.put("text", value.text);
        return plain;
    }
    @Override public Token fromPlain(Object plain, ConversionContext ctx)
            throws ConversionException {
        if (plain == null) { return null; }
        if (!(plain instanceof Map)) { throw failure(ctx); }
        Map<?, ?> map = (Map<?, ?>) plain;
        if (map.size() != 1 || !map.containsKey("text")
                || !(map.get("text") == null || map.get("text") instanceof String)) {
            throw failure(ctx);
        }
        return new Token((String) map.get("text"));
    }
    private ConversionException failure(ConversionContext ctx) {
        return new ConversionException("Expected only a text key containing text or null",
                ctx.file(), ctx.path(), ctx.declaredType());
    }
}
```

The plain boundary permits null, strings, booleans, `Integer`, `Long`, `BigInteger`, `Double`,
lists and string-keyed maps of those values. Return no Bukkit section, arbitrary Java bean or
Java class tag. Use `ctx.toPlain(nested)` / `ctx.fromPlain(nested, declaredType)` for recursive
conversion. Known limit: a custom converter delegating a concrete typed-map subclass through `ctx.toPlain(nested)` inherits
the enclosing location's file value for key-spelling lookup, so the nested map can use a parent's key spelling. Construct
that nested plain map explicitly instead of relying on recursive key-spelling preservation for this case.
A non-plain runtime value in an `Object` slot uses its runtime converter on write;
already-plain values stay plain. Integer narrowing is exact and range checked. Float accepts a
decimal only when `Float.toString(parsedFloat)` prints the same decimal value (scale does not
matter): `0.03` and `1.50` are accepted, `0.100000001` is not. Float output uses that printable
decimal as a plain `Double`. This is not a promise of exact binary representation for decimal floats.

### Shutdown and known limits

Nothing is written at shutdown: an operator-only disk edit survives untouched, and a pending code change is named in
one warning and dropped (see "Configuration release; nothing written at stop"). A partial panel save cannot acknowledge an
unrelated pending field. Async module field mutation itself is not protected by registry confinement:
module authors must arrange server-thread mutations. Initialization batches and panel transactions
are different: accepted initialization files persist independently, while the panel stages all
touched files with in-process rollback.

Known limits remain explicit, not guaranteed away: [#578](https://github.com/UltiKits/UltiTools-Reborn/issues/578)
records a remaining temporary-file identity limit through a symlink followed by `..`. Avoid that path combination and
use the same resolved real path when staging and loading configuration files.
A file that uses anchors, aliases or merge keys is never written; one warning per file per run names it.
No general alias-preservation guarantee is claimed, and apart from putting back the in-place write that just failed
(#622), nothing is restored from an earlier backup. Crash-safe multi-file transactions remain unsupported;
the single-file opt-in helper for [#545](https://github.com/UltiKits/UltiTools-Reborn/issues/545) does not solve that limit.

As of 7.15.0, unquoted binary values such as `blob: !!binary YWI=` and block-form sets with
`? a` entries can stay as written when another key changes. Earlier releases refused the write
because the renderer changed their spelling. Keep binary values out of map keys, whose identity
the writer cannot verify reliably.

## Default keys after YAML block scalars (as of 6.5.0)

The configuration write gate can insert missing default keys after an unchanged literal (`|`) or folded (`>`)
block scalar followed by empty lines ([#883](https://github.com/UltiKits/UltiTools-Reborn/issues/883)). The original
block spelling and its trailing empty lines are kept byte for byte, including explicit indentation indicators,
strip/clip/keep chomping, comments on the indicator line, and consistent LF/CRLF/CR line endings. Existing values
and comments are not rewritten; the result must parse back to the intended values before publication.

This does not authorize rewriting a block scalar's own value or its separators. Invalid YAML, anchors/aliases,
unlocatable spans, and any unrelated layout that cannot be preserved still refuse with the existing warning and
leave the file unchanged. Add the missing key by hand when a write is refused.

## Error-report ownership and text bounds (as of 6.5.0)

- Command and `@ExceptionCatch` failures identify the loaded module by the concrete executor or
  bean class's JAR, including proxied beans and modules sharing a package and class loader. Missing,
  ambiguous or unmatched JAR sources remain unattributed (`moduleName: null`); packages and descriptions
  are never used to guess ownership. As of 7.5.0, resolved ownership (including no match) is reused
  until the loaded module set changes. Removing or moving a JAR by hand while the server is running
  can leave stale or missing attribution. Stop the server before changing module JARs.
- A missing or invalid module `identify-string` falls back to a valid, trimmed, lower-case `plugin.yml`
  name. This fallback applies both to error reports and to the module identifier used to declare panel
  responders. A valid `identify-string` still wins; this rule is for modules, not connected external plugins.
- Error reports are grouped by exception fingerprint and module identifier, not by individual beans.
  Unattributed reports with the same fingerprint share one group.
- Error text uses the gateway's UTF-16 length limits without splitting surrogate pairs. Log timestamps
  are clamped to the protocol range (0 through 8,640,000,000,000,000 milliseconds), so one invalid timestamp
  cannot invalidate the whole batch. Log messages remain bounded in memory and by negotiated UTF-8 byte limits.

## Player cache save declarations (as of 6.5.0)

A bean with `@PlayerCache(saveBeforeRemove = true)` must implement `PlayerCacheSaver`,
including when the annotated field is inherited. Registration throws `PluginModuleException`
naming the bean class and field if the saver is missing, just as unsupported cache field shapes
are refused. Implement
`savePlayerData(UUID)` or use `saveBeforeRemove = false` if no save is intended. A rejected
bean is not added to cache tracking. Save failures still log a warning and remove the entry;
this adds no persistence or retry guarantee.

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

- A refused External Plugin API registration leaves nothing behind (#537). When
  `PluginManager#registerExternal` refuses a plugin after recording its data-folder scope — the
  command-executor contract check, the config-binding refusal of #531, or a failed container
  `refresh()` — it closes the context and removes the scope, the entity ownership and the adapter's
  data scope before rethrowing the same exception, so a corrected connection of the same plugin in the
  same process succeeds (`ultitools.boot.external-refusal-unwind`). A failure in subsequent
  scheduling, player-cache, EventBus, command or listener registration also runs the inverse of every attempted
  registration in reverse order before releasing the context, scope and newly inserted ownership. This includes
  the failing stage, which may have registered some resources before throwing. The original exception is rethrown;
  cleanup failures are attached as suppressed exceptions and do not stop the remaining cleanup attempts. If a
  cleanup operation itself fails, some of its resources may remain until restart; inspect the suppressed exceptions
  before reconnecting. This does not roll back arbitrary side effects performed by plugin code during initialization.
- Naming a missing required plugin instead of printing a class-not-found trace (#554). A module
  that cannot load because a plugin in its `plugin.yml` `depend:` list is not installed or not
  enabled logs one WARNING,
  `Module '<name>' requires <plugin>, which is not installed or not enabled; the module is not
  loaded.`, with no trace. Every other load failure keeps the message and trace
  (`ultitools.boot.missing-required-plugin`). When the required plugin is not installed at all,
  the module is refused before it is constructed: nothing of it runs, no resource is
  extracted and no class is scanned. A required
  plugin that is installed but not enabled yet is not refused early, because it may still be
  enabled after UltiTools; that case is refused only if loading fails.
- The first economy request a module makes while Vault is absent or has no provider logs one
  WARNING, `Module '<name>' requested the economy service, but …` (#462, #483, #489).
  As of 7.14.1, a VaultUnlocked-only registration has a [different warning](#commands-and-economy-7141).
  The warning names a loaded
  module through its declared scan roots and its main class's own package, a connected External Plugin API
  consumer (by plugin name), and a module requesting the economy while it is still being registered (from its
  constructor, a `@PostConstruct` method or `registerSelf()`). A caller none of these covers is reported as
  `an unknown caller`, once per calling package (`ultitools.economy.attribute-caller`). Log output only.
  **Known limitation (#567).** The main
  class's own package counts as a root together with its sub-packages, like a declared root. A
  module whose main class sits in a broad package shared with other code - for example
  `com.example`, while other plugins or libraries also live under `com.example` - may therefore be
  named as the caller for code in that package that is not its own, and that use spends the
  module's one warning for the session. **Module authors: put the main
  class in a package of its own,** such as `com.example.myplugin`.

- `PluginManager#getConnectedExternalScanPackages()` (#462) and `PluginManager#getModuleBeingRegistered()`
  (#483) are `@ApiStatus.Internal` and public only because the caller is in another package.
  A module never needs to call them.
- Writing no configuration at shutdown (#510, completed by #599). Operator-only disk edits survive a
  clean stop. Nothing is written at stop, unload or replacement: a pending module change is named in
  one warning and dropped (see the entry on configuration writes below). The [config-layer contract](#config-layer-630) covers
  protected files, partial panel acknowledgments, semantic no-ops and server-thread confinement.
  Panel callbacks queue their complete operation on the server thread; they do not perform registry
  writes concurrently on the WebSocket thread. An explicit entity save writes only what the module
  changed, where the file still holds what was read, and never replaces an operator edit.

- Every entry of the modules folder considered for uninstall is placed in exactly one of
  three states, each decided by reading the archive — with one exception, an entry the module loader
  itself would never load, judged by the same `.jar` test the start-up scan applies to this
  folder, which is ignored without being opened. The states: its `plugin.yml` declares this module,
  or it is a loaded instance's own code-source JAR (queued for deletion); it opened and its `plugin.yml`
  declares another module, or it is a directory (ignored); nothing about it identifies a module,
  because the archive would not open, its `plugin.yml` is not valid YAML, **it carries no
  `plugin.yml` at all or one with no `name:` key** — which say nothing about whether it is a
  module — or the entry is named like a JAR and cannot be resolved at all, a link whose target is
  away (reported as undetermined — the operator is told which entries could not be identified).
  Separately, a modules folder that exists but could not be listed is reported as unreadable,
  naming the folder rather than claiming that no JAR of this module is here.
- `/upm update` **takes effect at the next start
  and is committed only after that start shows the module loaded**: the command downloads the new JAR
  into `.ultikits/upm-transactions/` under the server root and records it; the
  next start moves the old JAR aside (keeping it) and the new one in, before the module class loader
  is built; after the modules load, the update is kept only if the module is loaded from the new JAR
  at the new version, and otherwise the old JAR is restored and the new one removed, with one log
  line naming both versions. Nothing predicts before the restart whether a JAR will load. A move that
  fails leaves the modules folder as it was and is reported in the start-up log and again by the
  next `/upm update` of that module. The swap is an atomic rename, so when `plugins/` is on a
  different file system from the server root the start refuses it, changes nothing, and names both
  folders in one SEVERE line; there is no copy fallback. `updatePlugin(String)`'s `true`
  means "staged", and `PluginInstallUtils.stageUpdate(String)` (`@ApiStatus.Internal`) returns what
  was staged or why nothing was. If a downloaded JAR passes structural validation
  but reading its metadata or hashing its content then fails, the staging refusal reports the read
  error rather than claiming its identify-string or version is missing; staging is discarded and
  the installed JAR is unchanged. The update only ever moves, replaces or deletes a file whose SHA-256 matches its record;
  when another actor has changed one, it does nothing, keeps the record as `NEEDS_OPERATOR` with one
  SEVERE line, and refuses `/upm update` and `/upm uninstall` of that module. **An unreadable file enters this same hold, even when the read failure is
  transient and nobody changed its bytes.** Later starts do not automatically retry the held update
  after readability returns. Stop the server, check the named files and recover any JAR you need,
  then follow the logged instructions to discard the transaction before requesting another update;
  do not remove a record or its backup while the server runs.
- When the catalogue answers that no version is compatible (HTTP 409),
  nothing is downloaded and the reply says so; `/upm versions` with no compatible version prints one
  line naming the range; the update check offers only versions this framework installs and never
  mentions one that needs a newer UltiTools-API. `/upm list` lists every catalogue module; Install on one with no compatible version
  replies with the reason.

- Uninstall also queues deletion of a JAR whose `plugin.yml` `main:` names
  the loaded module's main class, whatever `name:` it declares (#516). A main
  class another loaded module also has is never matched, a file is judged by what it declares at the
  time of the uninstall, and no class is read out of any archive.
- Module JARs are discovered in file-name order (#476). The order decides which of several JARs carrying the same class supplies it,
  which copy of a duplicated module is read first, which module a `plugin.yml` `name:` shared by two
  modules resolves to, and the order of the opt-in legacy load (`-Dultitools.useLegacyPluginLoading`).
  Modules without a dependency between them load in alphabetical order of their class names.
- When two or more modules share a main-class simple name (for example two different `Main`
  classes) and another module names that simple name in `@PluginDependency` (`depends`, `softDepends`,
  `loadBefore`) or a `plugin.yml` `loadAfter`, one start-up WARNING lists every fully qualified class and the
  module the name resolves to - the last discovered
  ([#841](https://github.com/UltiKits/UltiTools-Reborn/issues/841)). Name the intended module by its
  `plugin.yml` `name:` instead. A shared simple name that nothing references is not reported.
- A JAR
  that borrows a class from a JAR that does not declare it is refused with one SEVERE line.
- At the start that applies a record, a recorded
  JAR whose content cannot be read to confirm that it is still the recorded file is neither deleted
  nor dropped: it stays in the modules folder, keeps its entry in the record unchanged for the next
  start, and is reported as one SEVERE line with the read error (#676). This includes failures to read the JAR's size or modification time. An uninstall that cannot read those attributes cannot record a new
  deletion and reports that failure instead of recording a zero size or timestamp.

  **Module lifecycle known limitations (#692; documented, not changed):**
  - Non-Paper launchers using `union:` code-source URLs are unsupported. If such a launcher also
    places the server under a percent-escaped path, server-JAR discovery can truncate that path.
    Use a supported Paper launcher rather than relying on the `union:` compatibility branch.
  - If a start stops after moving the new JAR out of staging but before recording that step, and
    a target-JAR read fails during resume but succeeds during the following safety check, the
    failure diagnostic can say `<missing>` instead of naming the transient read error. Inspect the
    named staged, target and backup paths with the server stopped; do not treat that word alone as
    proof that a JAR was permanently lost. A persistently unreadable target is held for the operator
    by the rule above, not silently replaced.
  - If the retained backup is absent while the new target remains, and reading that target fails
    only after a successful identity preflight, rollback can leave the target in place without its
    usual no-backup warning and discard the transaction record. Keep framework-owned transaction
    records and backups intact; when recovering a damaged transaction, stop the server and inspect
    both target and backup before deciding which JAR to keep. Do not hand-edit transaction files
    while the server runs.
- The modules folder is computed in one place, `<plugin data folder>/plugins` (#517). The data folder follows Bukkit's own plugin
  directory.

- As of 7.7.2, column updates cannot change the primary key (#1457). JSON, SQLite and MySQL throw
  `DataAccessException` before writing if `update(column, value, id)` targets `id`. SQL callers
  must use a mapped non-key column. To change an id, choose an unused id and insert the new row.
  JSON silently ignores duplicate ids. Confirm that your insert succeeded before deleting the old
  row. If you cannot verify that you created the new row, keep the old one.
  If a JSON file has a non-null id different from its filename stem, opening the table fails.
  Back up the files and reconcile the ids before reopening the table.
- The JSON storage backend does not hand out the entities it caches (#522). Every JSON read returns a detached copy produced by the
  same Gson form the store writes to disk, and `insert` caches a copy: a change reaches the store
  only through `update(...)` (or `update(column, value, id)`), on every backend alike. `update(T)`
  also fires `onUpdate()` on the entity passed in, before its fields are copied into the store,
  exactly as the relational backends do — so an `AuditableDataEntity`'s `updatedAt`/`updatedBy`
  show on the caller's instance on the JSON backend, and `exist(entity)` looks the entry
  up by the entity's id, as the relational backends do. The cost is one Gson round trip per entity returned, the same materialisation the
  relational backends already pay (see `ultitools.storage.detached-reads` in `FEATURES.md`).
- As of 7.7.2, `Query#delete()` throws `DataAccessException` before deleting anything without a complete predicate (#1439).
  Give each comparison its own `where(column)` or `and(column)`, a mapped column and a non-null operand.
  Unfiltered reads still return all rows. To clear a table intentionally, fetch the rows once with `getAll()`.
  Check every id first and stop without deleting anything if any id is null. Otherwise, call
  `delById(row.getId())` for each row in that list. For atomicity on the shipped backends, wrap the
  read, checks and deletes in one `DataOperator.transaction(...)` call.
- `Query#delete()` returns the number of rows actually removed (#521). The count comes from the backend's own
  affected-row count (a row another writer removed between the read and the delete is not
  counted), and a matched row with a `null` id is refused with a `DataAccessException` naming the
  entity type **before** any row is deleted, since no delete can address it. A third-party
  `DataOperator` implementation, which cannot report what its `delById` removed, is counted by
  checking that the row existed immediately before that call and is gone after it (see `ultitools.storage.query-delete-count` in `FEATURES.md`).
- Rows left without an id by UltiTools-API 6.2.0 are repaired, and addressing a row by a null id
  is refused (#546). When a SQLite-backed table is
  initialised every row whose `id` is `NULL` is given the id its entity reports through `getId()`,
  or a new UUID when the entity reports none, in either case only if the entity read back with that
  id reports it; a row that no written id would make addressable is left as it is and counted, by
  reason, in one WARNING line per table: a derived id that more than one row without an id reports
  (none of those rows is written), a derived id another row already holds, or a derived id that is `null` or a row
  that cannot be read as the entity — only the `id`
  column is written, all rows in one transaction, so the repair writes user data at startup — and one INFO line names the table, the count and how many rows
  took the entity's own id. A second start writes nothing and logs no INFO line; rows that were left without an id
  are counted again, in the same WARNING, at every start. The reported id comes
  first so callers can look up the repaired row by its computed id. As of 7.7.2, SQL inserts use the
  literal id from `getId()`. Entity updates and existence checks use the key read or inserted
  for that instance in the same data source and table (#1601, #1619). A framework rollback
  restores the previous insert binding. To insert a copy of a loaded row under another key,
  use a new instance. Both insert methods refuse a second key for a loaded instance.
  Query deletes use the stored key captured before `onLoad()`. Repair missing stored keys
  before updating or deleting affected rows. Unbound instances use `getId()`. Explicit id
  arguments select the supplied key. MySQL never
  accepted a `NULL` id and runs no backfill. Independently, `update(T)`, `update(column, value, id)`,
  `delById` and `updateAll` addressed by a `null` id throw `DataAccessException` on every
  backend; `updateAll` checks every entity before it writes any.  See `ultitools.storage.null-id-backfill` and
  `ultitools.storage.null-id-refused` in `FEATURES.md`.
- `DataOperator#updateIf(T entity, WhereCondition... expected)` (#543):
  a conditional write that applies only while the stored row still matches every expected
  condition, and reports whether it applied, on the JSON, SQLite and MySQL backends. Its default body throws `UnsupportedOperationException` naming the implementing
  class rather than quietly performing an unconditional write — a third-party `DataOperator`
  implementation keeps working for every other method and must implement `updateIf` before a caller
  can rely on it. The framework's own operators implement it (see
  `ultitools.storage.conditional-update` in `FEATURES.md`). **A `null` expected value means `IS NULL`**
  (#640): a condition `WhereCondition.builder().column(c).value(null)`
  with the default `EQUAL` comparison holds only while the stored column is unset — on SQLite and
  MySQL `<c> IS NULL` inside the same single `UPDATE`, on JSON an entry whose field is absent or JSON
  null — so a compare-and-set against a column that was unset when it was read misses, and keeps the
  other writer's value, when another server filled the column in between. A `null` value under any
  other comparison, a column the entity does not map (also with a `null` value), a `null` id and a
  `null` condition are refused with `DataAccessException`. The meaning belongs to `updateIf`
  alone: `getAll`, `exist`, `del` and `page` refuse a `null` condition value
  (#815, see the comparison entry below).

- An update by a non-null id that matches no row writes nothing and says so (#558). `update(T)`, `update(column, value, id)` and `updateAll` log one
  WARNING naming the table and the id each time, on JSON, SQLite and MySQL, and return normally. The caller learns the outcome through
  `int updateCounted(T entity)` on `DataOperator`: `1` for a written row, `0` when no row has the id.
  It is a `default` method; a third-party implementation that does not override it is counted by whether the row
  exists before its `update` (the one remaining miscount: a delete by another writer during that
  call). See `ultitools.storage.missing-row-update` in `FEATURES.md`.
- A transaction whose own failure path fails does not end in an implicit commit (#634). JDBC
  commits an open transaction when auto-commit is switched on; auto-commit is restored only after a commit or rollback that succeeded;
  otherwise the connection is discarded (a HikariCP pool evicts it, so it is never handed out
  again with the transaction still open; any other connection is closed), and the framework issues
  no further commit for that transaction and never retries one. What is stored afterwards depends
  on where the failure happened. When the action fails and the rollback succeeds, nothing is
  stored. When a SQLite or MySQL rollback fails, including the real rollback an outer commit
  performs for a rollback-only transaction, the connection is discarded and the framework issues no
  commit. When the commit throws `UnexpectedRollbackException` because the transaction was marked
  rollback-only, the transaction was rolled back and none of its writes is stored, on SQLite, MySQL
  and JSON alike. When a SQLite or MySQL commit itself fails (`DataAccessException`,
  `TRANSACTION_FAILED`), the outcome is unknown: the database may have applied the commit before
  its acknowledgement was lost (for example, a dropped MySQL connection), discarding the connection
  cannot undo that, and the framework does not retry the commit. Code that must not apply a write
  twice (payments, rewards) therefore re-reads the data, or uses a conditional write such as
  `DataOperator#updateIf`, before trying again. On JSON, a commit that fails commits nothing (see
  [JSON transactions](#json-transactions-630--staged-atomic-and-durable)). The caller gets the
  original exception, or `UnexpectedRollbackException` when the transaction was marked
  rollback-only. The startup id backfill
  of SQLite tables follows the same rule. `DataOperator#transaction(...)` also rolls back on an
  `Error` : the
  relational operators roll back and rethrow the same `Error`, the JSON engine discards the
  transaction's staged writes and rethrows the same instance, and a rollback that itself throws is
  attached to the original as suppressed instead of replacing it. `@Transactional` also rolls back
  on an `Error`; see
  [A failing joined `@Transactional` method rolls back the whole transaction](#a-failing-joined-transactional-method-rolls-back-the-whole-transaction-630--changed-without-a-migration-period)
  and
  [A failed nested `DataOperator#transaction(...)` marks the whole transaction rollback-only](#a-failed-nested-dataoperatortransaction-marks-the-whole-transaction-rollback-only-630). See `ultitools.storage.transaction-failure-paths` in `FEATURES.md`.


  **Known limitation — third-party JDBC drivers** (#642): after a rollback fails, the framework
  requests no further commit, but closing the unresolved transaction follows the driver's policy.
  A third-party driver that commits on close can therefore persist writes; neither closing nor
  evicting its connection is a driver-independent rollback guarantee. Use a driver whose close policy
  matches the application's rollback requirements, and verify its behaviour before relying on it.
  A failed commit still has an unknown outcome as described above; closing cannot undo an applied commit.

- As of 7.7.2, new MySQL tables use `utf8mb4_unicode_520_ci` for four-byte Unicode (#1450). Existing tables
  stay unchanged. The framework warns once per table per startup for a non-`utf8mb4` default.
  Before creating or converting a table, check custom column widths and total row size.
  MySQL budgets four bytes per character for `utf8mb4`. A custom `VARCHAR(20000)` exceeds
  the 65,535-byte row limit even with DYNAMIC rows. Choose a smaller width or a suitable
  text type such as `MEDIUMTEXT` for 20,000 four-byte characters. The framework preserves
  explicit column types.
  Before migrating, back up the table and check for unique keys that would compare equal under
  the new collation. Check index sizes too. A default `VARCHAR(255)` id needs up to 1,020 bytes,
  within the usual 3,072-byte InnoDB limit for DYNAMIC rows on 16 KiB pages. A 767-byte limit
  is insufficient. On MySQL 5.7 check that large index prefixes and Barracuda are enabled.
  Schedule downtime for a possible table rebuild and lock, then substitute the actual table name
  in `ALTER TABLE table_name ROW_FORMAT=DYNAMIC, CONVERT TO CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_520_ci;`
- `WhereCondition` comparisons other than `EQUAL` take effect on SQLite and MySQL (#675).
  `getAll`, `exist`, `page`, `del` and `updateIf`
  apply it on every backend with the meanings below, and no table is changed. `INCLUDE`,
  `STARTSWITH` and `ENDSWITH` match the value literally, as text, on SQLite, MySQL and JSON alike:
  `%`, `_`, `!` and `\` are ordinary characters, not wildcards or escapes. Letter case and accents
  follow the backend: SQLite ignores the case of ASCII letters only; MySQL compares under the
  column collation. Both the new `utf8mb4_unicode_520_ci` and the former `utf8mb3_general_ci`
  ignore case and accents, so `e` matches `é`. JSON compares exactly.
  `GREATER` and `LESS` on a `byte`, `short`, `int`, `long`, `float` or `double` field (or its
  wrapper) compare numbers of that type. Pass the value as a number of that type (`10`, not
  `"10"`): a text value is not converted, and MySQL compares it with a default text column as text,
  so `"10"` sorts below `"2"`. On SQLite the typed comparison holds also in a column left on the
  default `VARCHAR(255)` type, with 64-bit integer precision, and a stored value is compared the way
  it reads back: a `float` such as `0.1f`, which SQLite keeps there as the 15 significant digits
  `0.100000001490116`, is neither greater nor less than `0.1f`. That read-back comparison applies to a value
  that is a finite number; a number beyond the range of a `double` and any text are compared as they are
  bound. An infinite or NaN `double` or `float` value is refused on every backend (see the
  paragraph on null and non-finite values below).
  On MySQL such a default text column is
  compared the way MySQL compares text with a number, in double precision, so whole numbers beyond
  ±9,007,199,254,740,992 (2^53) compare approximately there; declare the column with a numeric
  `type` (for example `@Column(value = "stamp", type = "BIGINT")`) where exact results matter. On
  JSON the values are compared as `double`, which is also approximate beyond
  ±9,007,199,254,740,992. A field of any other type is compared as the database compares the stored
  text. In particular, numeric
  `EQUAL` on a default MySQL text column and on JSON can match neighbouring whole numbers beyond
  ±2^53; an `updateIf` precondition can therefore match a different value from the one read. On JSON,
  the Gson map used to evaluate conditions already converts numbers to `double` before the equality
  fallback compares them, so declaring a numeric column type does not restore exact matching there.
  Do not use such numbers as exact compare-and-set tokens. On MySQL, declare a `BIGINT` column when
  exact integral equality is needed. Known limitations, documented rather than changed: on SQLite a
  `double` that needs 16 or 17 significant digits (`1/3.0`) is stored in a default column with 15
  (`0.333333333333333`) and reads back and compares as that value, so `LESS 1/3.0` selects a row
  written as `1/3.0`, where JSON, which keeps every digit, does not; declare the column
  `type = "DOUBLE"` to keep every digit. On SQLite a number that agrees with a stored `float`
  to 15 significant digits but differs after them (for example `Math.nextDown((double) 0.1f)`, a whole
  number of 10^15 or more such as `(1L << 53) + 1`, or a decimal with 16 or more significant digits)
  compares as equal to it, so `GREATER` that value does not select the row holding `0.1f`; this holds in a default
  column and also in a column declared `REAL`. Pass a
  `float` value for a `float` field. **A null or non-finite condition value is refused on every
  backend ([#815](https://github.com/UltiKits/UltiTools-Reborn/issues/815),
  [#696](https://github.com/UltiKits/UltiTools-Reborn/issues/696)).** `getAll`, `exist`, `page`, `del` and
  `updateIf` (and `Query`, whose `eq(null)` builds such a condition) throw `DataAccessException` with
  `DATA_ENTITY_INVALID` on SQLite, MySQL and JSON alike, before anything is read, deleted or written, when a
  condition's value is `null` under any comparison, or is a `Double` or `Float` that is infinite or NaN. The one
  exception is a `null` value under `EQUAL` in `updateIf`, which keeps its meaning `IS NULL` (#640).
  `del(WhereCondition.empty())` is refused the same way on JSON, as on SQLite and MySQL, and `exist(entity)` answers
  `false` for an entity without an id on every backend. Check the value first (a null check,
  `Double.isFinite`) or catch `DataAccessException`.
  A numeric field's column that holds non-numeric text,
  written by hand or by another program, compares on SQLite as its leading number (`'abc'` as 0,
  `'12abc'` as 12), while JSON compares that row as text. See `ultitools.storage.where-comparisons`
  in `FEATURES.md`.

- `PluginManager#getPluginList()` returning an unmodifiable snapshot, and
  `PluginManager#unregister(UltiToolsPlugin)` delisting the module (#507). `getPluginList()` returns a copy taken at the moment of the
  call: it does not change afterwards, and `add`, `remove` and `clear` throw
  `UnsupportedOperationException`. `unregister` itself removes the module from the loaded modules,
  by identity and whether or not the module's unload hook threw. `unregister` also releases the module's
  configuration entities (`ConfigManager#unregisterAll`) after its container is closed; nothing writes configuration at stop, unload or replacement (a never-saved change is named once and dropped).
- Registrations released per module instance (#506, #528). `TabCompletionManager`, `EventBus` and `PanelResponderRegistry` can record the registering
  module instance, and `unregister` releases by instance first. The framework records it for
  everything a module registers in the three registries while it loads — during its container
  refresh, where `@PostConstruct` runs, and during `registerSelf()` — through the ordinary name-only
  methods, and for every `@ModuleEventHandler` method. A registration made later is recorded against
  the copy listed under the name it is filed under (#562 item 1). A
  registration filed under the module's name only is released by name, except while
  another loaded copy shares that name, when it stays until the last copy of the name is unloaded. One visible consequence: a completer a module
  registers while it loads, including in `registerSelf()`, is released when the module unloads. `TabCompletionManager#register(key, completer)` still replaces an existing
  completer for that key; it does not keep a stack of previous registrants. If a loading module
  overwrites another registrant's key and then fails, cleanup removes the failed module's completer
  without restoring the overwritten one (#639). Use globally unique, module-prefixed custom keys
  and do not overwrite another module's or a built-in completer's key.
- Any failed
  load releases what the failing copy registered in the three registries.
  Register in `registerSelf()`, which always runs inside the scope, or pass the instance. The scope
  opens before component scanning and the module's singleton registration, so `@PostConstruct` on
  the module and on beans it injects is covered.

- A registration made after load through the name-only APIs belongs to a module instance (#562
  item 1). `PanelResponderRegistry#registerResponder(type, responder, ownerModule)` and the
  `EventBus` methods that take an `ownerModule` (`subscribe(..., ownerModule, consumer)` and the
  name-only `register(...)`), called outside every module's load -- from a scheduled task, a command,
  a listener -- are recorded against the module the framework is loading on the calling thread, if any;
  otherwise against the copy listed as loaded under `ownerModule`, the first listed when more than
  one is (`PluginManager#findRegistrationOwner(String)`). A name with no loaded copy keeps the
  name-only behaviour. A tab
  completer registered after load carries no name and stays unowned. Prefer the overloads
  that take the instance when the module instance is at hand.

- `/ul reload` and a module's reload reporting what actually happened (#509, #529, #502).
  - the per-module line is logged only after the hook returned; when any reload step or the hook
    throws, one SEVERE line names the module and the cause instead, and the failure is rethrown
    unchanged to the caller;
  - a bare `/ul reload` reloads every module in isolation — as in `PluginManager#close()`, every
    `Exception` or `Error` one module throws is that module's failure — and ends with a summary
    naming the modules that failed; the summary is also sent to
    the command's sender;
  - `/ul reload <name>` replies failure, naming the module and the cause, when the reload threw —
    including when one of the module's configuration files cannot be read or parsed;
  - a module can report a partial reload without throwing: the public final class
    `ReloadReport`, the hook `protected void onReload(ReloadReport report)` — whose default body
    calls `onReload()`, so a module overriding only `onReload()` needs no change — and the
    `public final ReloadReport reloadWithReport()`, which runs the same reload as `reloadSelf()`
    and returns the report. `reloadSelf()` is `public final void`. A partial
    reload logs a WARNING naming the parts instead of the success line, `/ul reload <name>` replies
    with those parts instead of the success reply, and the `/ul reload` summary lists the module
    with them.

  The console lines and replies are in both shipped catalogues. A module that catches a failure
  in `onReload()` and only logs it can make the operator see it: override
  `onReload(ReloadReport)` instead and record the failure with `report.partial(...)`.
- An existing credential file that cannot be read is preserved (#573). `CommonUtils.getUltiToolsUUID()` fails with its declared `IOException`, naming the file, when the
  credential file exists but is empty, whitespace-only, the JSON literal `null` or not valid JSON,
  and it leaves the file untouched. The same applies to an
  unreadable pre-6.3.0 `data.json` while no current credential file exists, and saving or clearing
  the UltiCloud token refuses instead of overwriting. The condition is logged once at `SEVERE`. A
  credential file that does not exist at all starts a new identity. This corrects behaviour
  that contradicted the documentation: the method declares `IOException`, and silently replacing a
  torn credential file with a fresh identity is the defect the credential store exists to prevent.
  It follows the maintainer's rule for an unreadable configuration file (#470: treated like an
  unparseable one, never overwritten). A module that already handles the declared `IOException`
  needs no change. Separately, each credential write forces the file and, where the platform allows, its directory to disk
  around the atomic rename.
  When both the pre-6.3.0 `plugins/UltiTools/data.json` and the current `.ultikits/credentials.json` under the server
  root exist, the old copy is removed only after the current file has been read as a credential document - any JSON
  object, `{}` included, and also a JSON array such as `[]`, which the reader parses as the empty document ([#672](https://github.com/UltiKits/UltiTools-Reborn/issues/672)); the current file's content
  wins and is never overwritten with the old one's. A current file that is empty, whitespace-only, the JSON literal
  `null`, not valid JSON, a string or a number instead of an object or array, or not a regular file does not count: both files are
  kept unchanged, one WARNING names both paths (never any content), no server UUID is generated and no UltiCloud token is
  written or cleared, and `CredentialStore.write` refuses with a `DataAccessException` while a readable pre-6.3.0 copy
  waits behind such a file. The next access after the current file is fixed - restored from a backup, or moved out of the
  way so the old copy migrates - completes the cleanup. A current file that cannot be opened (permission denied) also keeps
  both files and fails the access. When the current file does not exist yet, the copy is written, read back and compared with the old data before the old file is removed.

- **A remote file request uses the object it authorizes** ([#672](https://github.com/UltiKits/UltiTools-Reborn/issues/672)). Each request is resolved on the filesystem once, and that one
  result is both what is judged and what is read, written, listed or deleted. What an operator or a panel author sees:
  a request whose real target lies outside every editable root is refused with the configurable
  `ultipanel.files.editable-roots` refusal; a path that cannot be located safely is
  refused and no configuration changes that - `.` or `..` in the part of the path that does not exist yet, a dangling or
  looping symbolic link, a directory that cannot be searched, and a `delete` that names no ordinary entry (`/`, `.`,
  `dir/.`, `dir/..`); a symbolic link inside a root
  that points to a protected file (a credential file, the remote action log's directory) is refused like that file; a `delete` of a terminal symbolic link - to a file, to a directory, or to nothing - removes only the link and leaves its target and everything under
  it alone. Protected locations are judged by real path, whichever editable root a request matched and in whatever
  order the roots are configured. A path authorization
  refusal is one `DENIED` entry in the remote action log. Known limitations: a separate local process that swaps a path component
  for a link between the check and the use can still redirect that one request (the panel itself cannot create links);
  a hard link to a credential file that the operator places inside an editable root under another name cannot be told
  apart from an ordinary file by path, so do not hard-link credential files into editable roots; and on a
  case-insensitive macOS filesystem a case variant of the protected `plugins/UltiTools/security` directory name is not
  recognised by the unconditional deny layer.

  More known limitations of the remote file API (#691), documented rather than defended. `files.delete`
  never deletes a directory (it answers `is_directory`).
  - The `files.*` handlers validate the path first and answer `invalid_message`.
  - If the read-back of a migrated credential file does not match what was written, the old copy is kept and one
    WARNING is logged. Do not edit credential files while the server runs.

- **A malformed `ultipanel.commands.blocklist` is rejected whole** ([#672](https://github.com/UltiKits/UltiTools-Reborn/issues/672)). When the
  framework loads the key at server start it accepts only a list of which every element is a string (each trimmed and
  lower-cased); anything else - a scalar, a map, or a list with an element that is a mapping, a nested list, null, a number or
  a boolean - is ignored as a whole. One WARNING names `ultipanel.commands.blocklist` and the kind of the value, never the
  value, and the shipped default stays in force (13 commands). An explicit empty list `[]` is valid and blocks nothing, and an absent
  key, or `blocklist: ~`, keeps the default. The file is never rewritten. To block nothing, write `[]`; to block a command,
  write it as a string element.

- Configuration writes follow the maintainer's rule that operator-written configuration is never
  overwritten automatically (2026-10-04, "what code may write, by file type";
  [#599](https://github.com/UltiKits/UltiTools-Reborn/issues/599)). Changed without a migration period,
  because a migration period would mean continuing to overwrite operators' files: a module's `save()`
  writes only what the module changed, where the file still holds what was read, and never writes over an
  operator's disk edit, deleted key or unusable value (it names the change as not written instead of
  overwriting it); a panel edit writes only what it touches; and nothing writes configuration at
  server stop, module unload or module replacement - a never-saved module change is named at stop and
  dropped, and `ConfigManager#saveAll()` is deprecated and writes nothing. A module that relied on the stop
  to persist an in-memory change must call `save()` (or `saveOperatorChange`) when it makes the change; the
  stop warning names any configuration that still holds one.
- The framework's own `plugins/UltiTools/config.yml` gets its missing panel keys (the capability switches,
  `ultipanel.commands.blocklist`, `ultipanel.files.editable-roots` and the action-log rotation keys) through the
  same write gate, insert only ([#605](https://github.com/UltiKits/UltiTools-Reborn/issues/605)). Every other byte stays; a file the gate cannot write byte-identically (hand
  alignment, anchors) is left as it is with one WARNING naming the keys, and the defaults shipped in the jar's
  `config.yml` (which also lists the blocklist and the editable roots) answer for them. A file that holds one of
  these settings as a flat dotted key (`ultipanel.capabilities.logs: false`) or a dotted section key, where the
  inserted nested section would replace it as the server reads the file, is not written either: one WARNING names the
  file and that setting (never a value), and the jar defaults answer for the missing keys. If the file changes on disk while this check runs, or the
  inserted text cannot be read back the way the server reads it, that WARNING names `the whole file` instead of a
  setting; nothing is written and the next start retries
  ([#828](https://github.com/UltiKits/UltiTools-Reborn/issues/828)).
- UltiTools starts bStats only when `plugins/bStats/config.yml` is absent or already holds `serverUuid`
  ([#606](https://github.com/UltiKits/UltiTools-Reborn/issues/606)). That file is shared by every bStats plugin;
  a file that cannot
  be read or parsed, or one without `serverUuid`, is left byte-identical, one line names it, and UltiTools'
  metrics stay off for that run (other plugins' own bStats copies are outside the framework).
- **Configuration constraint violations refuse load or reload instead of rewriting the file**. A value violating `@Range`, `@Size`, `@Pattern` or `@NotEmpty` on text refuses the module
  at load. At `/ul reload`, the reload is refused and the running values are kept. The error names
  the field and its constraint; the operator's file is not rewritten to a default. As of 7.10.0, `onViolation = USE_DEFAULT`
  on `@Range`, `@Size` or `@Pattern` chooses the declared default instead (see [Configuration (7.10)](#configuration-710)). The in-memory default for an empty
  `@NotEmpty` list, set or map is a separate case, described in the next entry.

- **`@NotEmpty` on a list, set or map uses a default for an empty value** ([#630](https://github.com/UltiKits/UltiTools-Reborn/issues/630)). A value that a load or reload binds empty - empty or `null` in
  the file, or a list whose every entry failed to bind - is replaced **in memory** by the field's declared default, and
  one WARNING names the file, the key, the value kind, the value as written and the default (both redacted when the
  field name, a key segment, or a map key inside the value or the default is secret-shaped). The module loads and the
  file is not written, at load and at reload; a later `save()` does not write the default either. The panel shows the
  file's value (`[]`) while the module runs on the default. A panel write that would empty the value is refused like any
  other violation, and nothing is written. An operator command that writes that setting with `saveOperatorChange` writes
  the running value - the default plus the operator's change - in place of `[]`: that is the operator's explicit request
  for that key. As of 7.12.2, it is refused if the file holds entries there and none of them could be read, because writing
  would delete them. The declared default must itself satisfy the field's constraints - be non-empty, and inside the field's
  `@Size` if it has one (UltiSideBar's `lines` is `@NotEmpty @Size(min = 1, max = 15)`): a default that does not meet them refuses
  the module at load as a declaration error naming the field and the constraint, whatever the file holds. `@NotEmpty` on text refuses
  the module at load, naming the field, like every other constraint violation. An `@NotEmpty`
  list written as an explicit `null` (`key: ~`) runs the declared default in memory with the warning and the file is
  not written.
  **Known limitation retained (#635): the empty-container fallback uses the declared field type.**
  An `@NotEmpty Object` holding an empty list, map or array is refused, not replaced by its declared
  default, even when that default is a non-empty container. Declare the setting as a collection,
  map or array type when you need the in-memory default substitution; declaring it as `Object`
  does not make it a container setting. Refusal still leaves the operator's file unchanged.

- **`@Range` refuses NaN** ([#625](https://github.com/UltiKits/UltiTools-Reborn/issues/625)). A value must satisfy `min <= value <= max`: NaN is out of every range and
  gets the ordinary out-of-range outcome - the module refuses to load at start, and at `/ul reload` the reload is refused
  and the running values are kept, naming the field, the value and the bounds. `.inf` and `-.inf` are out of
  range for every finite bound; a bound declared as `Double.POSITIVE_INFINITY` (or negative) accepts that
  infinity.

- **A constraint annotation the framework cannot check refuses the module at load**
  ([#631](https://github.com/UltiKits/UltiTools-Reborn/issues/631)).
  For a field that is itself a `@ConfigEntry` setting, a declared type that can hold a value the
  annotation checks - `Object`, `Serializable`, `Comparable`, `CharSequence`, `Number` or another supertype of a checked
  kind - is not a constraint error: the value bound at load is checked. Of these types only `Object` binds without a
  converter; the others need a module converter (`@ConfigConverterFor`), or the module is refused with `no config
  converter for ...`. A bound value of a kind the annotation cannot read (text in an `Object` setting under `@Range`, a
  number under `@Pattern`, `@Size` or `@NotEmpty`) is a violation, with that annotation's usual outcome: refused at
  load, and at `/ul reload` the reload is refused and the running values are kept. The
  rules for such a field:
  - **Known limitation retained (#635): constraints are combined, not alternatives selected by value
    kind.** On an `Object` setting, `@Range` plus `@Pattern` refuses every ordinary non-null number
    or text value: a number cannot satisfy the text constraint, and text cannot satisfy the numeric
    constraint. The kind checks and `@Range`, `@Pattern` and `@Size` checks skip `null`, so `null`
    still loads under `@Range` plus `@Pattern` or `@Range` plus `@Size`; adding `@NotEmpty` refuses
    that null. Do not use these combinations as a numeric-or-text rule or assume they reject null.
    Declare the intended type and compatible constraints, add `@NotEmpty` when null must be refused,
    and validate any alternative-kind rule in the module's converter.
  - `@Size` counts a map's entries and an array's length (a violation refuses the module like any `@Size` violation).
    Text is a `String` or a `char` for `@NotEmpty`, `@Size` and `@Pattern`.
  - A declared type that can never hold a checkable value is a declaration error: it refuses the module at load, before
    its file is read, with one message naming each field, the annotation and why: `@Range` checks numbers only; `@Pattern` checks text only; `@Size` and `@NotEmpty`
    apply to text, lists, sets, maps and arrays only (`@Range` on a `List<Integer>` is such an error: it does not apply
    to the list itself). A constraint on a field of a config class that is not a `@ConfigEntry` setting is refused too.
  - **The constraint annotations take effect only on fields that are themselves `@ConfigEntry` settings of a config
    class.** An annotation on a field of a value type, a nested class, or anything a converter produces - for example
    `@NotEmpty` on a field of the class a `Map<String, Item>` setting holds - is never checked and not reported; the
    framework does not walk into value types ([#633](https://github.com/UltiKits/UltiTools-Reborn/issues/633)). Validate such fields in the module's converter (skip or refuse the entry
    there). As of 7.10.0 the components of a record without a converter are checked (see
    [Configuration (7.10)](#configuration-710)).

- **Declarative GUI: one frame runs only the work queued when it starts**. A rebuild
  requested during a frame runs on the next one. **Known limitation:** such a broken page is still retried once
  per tick for as long as it is open, and each failure is logged. Fix the widget: a `State` must not throw from
  `initState`; catch the failure there and render an error state instead.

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

### Declarative GUI known limitations and author guidance

The widget-authoring limitations collected in [#690](https://github.com/UltiKits/UltiTools-Reborn/issues/690)
apply where described below. The scheduling, session and diagnostic guidance here describes
7.0's UI-service-based engine.

- **A failing `initState` can keep requesting frames.** If it calls `setState` and then throws,
  the page retries once per scheduled frame while open and logs each failure. The frame budget
  limits retries, but does not repair the widget. Catch initialization
  failures inside the widget and build an error state; close the broken page to stop its retries.
- **Use stable, unique sibling `SlotKey`s when State identity matters.** After a replacement
  child fails to mount, its old element has already been disposed. Unkeyed surviving siblings
  are paired by position on the next reconciliation, so they can be paired with different widgets
  and lose their State. Keys preserve sibling identity across structural changes, but duplicate
  sibling keys are invalid: an older element can be orphaned and miss cleanup. Never reuse a key
  for two siblings in the same child list.
- **Make `State.dispose()` idempotent and non-throwing.** If it throws while a child is replaced
  or removed, the element can remain owned and disposal can be attempted again when the page
  closes. Release resources safely even after partial initialization; do not rely on the framework
  to recover from a throwing cleanup callback.
- **A failed replacement inside a single-child wrapper can leave a stale child.** A
  `StatelessWidget` or `StatefulWidget` wrapper can retain its already-disposed old child when the
  replacement fails to mount. Later frames can then fail with `State is null`. Avoid throwing
  from `build` or `initState`; after correcting the widget, close and reopen the GUI rather than
  relying on another rebuild to repair that wrapper.
- **Close through the session.** `GridSession.close()` selects an outcome and schedules completion;
  it does not synchronously dispose an active build. On result completion the engine cancels pending
  frames, attempts tree disposal, then invokes `onGuiClose(UiResult<Ack>)`. A disposal failure and a
  close-hook failure each produce a WARNING naming the screen and module; disposal failure does not
  prevent the hook. A throwing disposal callback can still leave descendants incompletely cleaned up.
- **An initial build failure propagates out of `DeclarativeGui.open()`.** The first build runs
  synchronously on the viewer's entity thread, outside the scheduled frame's per-task exception handler.
  Opening disposes partial resources and rethrows; it does not display a broken first frame. Handle
  expected failures inside the widget and render an error state.
- **Reopening waits for result completion.** Until the previous result completes, `open()` returns
  the previous session, even if that session has already selected a close outcome. Reopen from the
  close hook or after the result, not immediately after requesting close.
- **`GuiScheduler.flush()` is a test utility, not the production frame path.** It drains the
  entire pending queue synchronously without the per-frame budget, and a task failure can
  propagate to its caller. A task that keeps requeuing itself can keep that drain running.
  Use normal scheduled frames in production, not `flush()` to force an update.
- **Frames run in the viewer's entity context.** Before 7.8.0, each scheduled frame waited for
  a later tick. See the 7.8 section for the timing of a frame requested by a click. Ordinary task
  exceptions produce a WARNING and are isolated. A JVM `Error` produces one SEVERE record and is
  rethrown unchanged to the scheduling engine; remaining tasks in that frame's budget do not run.
  The last complete grid stays displayed after a failed build. Do not use `Error` for ordinary module
  failure handling. State mutation itself is synchronous on the calling thread, not automatically
  moved into the entity context.
- **Colliding slots and invalid nodes are author errors.** Out-of-grid nodes and duplicate container
  indexes on different slots are warned about and skipped. Multiple nodes claiming one grid slot
  produce a WARNING and the later node wins. Each diagnostic category is logged at most once per
  location per page instance, including across reopenings. A new action makes otherwise identical
  `GridItem`s unequal, but as of 7.8.0 the chest backend compares their icons separately.
- **One `GridView` cell must produce one rendered leaf.** A wrapper may contain that leaf at
  any depth, but several leaves under the same cell all receive the same computed slot and
  collide. A leaf's explicit `.slot(...)` does not reserve a separate position: the grid's
  computed slot wins, including in a multi-leaf cell. Put separately displayed items in separate
  cells instead of relying on collision or click-handler ordering.

### Other command and task runtime changes (6.3.0) that need no migration period

- **Active `@CmdCD` cooldowns are kept per executor instance** as well as per mapping (#539). One
  `CooldownValidator` shared by two executors of one class — two modules passing one `ValidatorChain`
  — does not refuse a player on executor B for a use through executor A. `clearCooldown(UUID, String)`
  and `getRemainingCooldown(UUID, String)` keep working unchanged for one executor per validator, which
  is the shape both `BaseCommandExecutor` constructors create; when a validator serves several
  executors they span all of them (the longest remaining time, and every executor's cooldown
  cleared). The overloads `clearCooldown(UUID, Object, String)` and
  `getRemainingCooldown(UUID, Object, String)` address one executor. The executor is held weakly, so
  an active cooldown never keeps an unloaded module's executor reachable.

- **A `@UsageLimit` lock is released when the dispatch is refused after it was taken** (#568): by the
  cooldown (which validates after the lock), by an exception from a later validator, or if the mapped
  invocation cannot proceed. The mechanism is the default method `CommandValidator#onRefused`, called for
  each validator that passed; its default does nothing, and a refused dispatch runs no `onComplete`,
  so it applies no cooldown. Every `onRefused` and every `onComplete` hook runs even when an earlier
  validator's hook throws; the first exception is rethrown afterwards. A validator's `onComplete` and
  `onRefused` should therefore not throw.

- **`@Scheduled` methods declared on a superclass of a bean are scheduled** (#532), as the annotation's
  javadoc says. An overridden method is scheduled once, with the most derived declaration's
  annotation; an override without `@Scheduled` is not scheduled.

- **One failing `@PlayerCache` save or removal does not stop the quit cleanup** (#643). When a player
  quits, the framework runs `PlayerCacheSaver#savePlayerData` for each `saveBeforeRemove = true` field
  and then removes the player's entry from every `@PlayerCache` field. Each field is handled on its own:
  a failure (any exception, including a checked one the saver throws without declaring it, or an `Error`)
  is logged as one WARNING naming the bean
  class, the field and the player, and the cleanup goes on; a saver that registers or unregisters a
  tracked object during the quit does not end it either. A failed save does not keep the entry; it
  is removed anyway, because `saveBeforeRemove` orders the save
  before the removal. The framework does not retry the save; a module that must not lose the data
  retries or persists it itself, inside `savePlayerData`.
  **Known limitation (#647): the callback runs once per save-marked field,
  not once per bean.** A bean with N `@PlayerCache(saveBeforeRemove = true)` fields receives N
  callbacks on one quit, even if a previous callback failed; this per-field count is pinned by the
  regression tests. Each callback precedes its own field's removal, so later calls may see earlier
  fields already cleaned. As of 7.14.1, see also [Events and listeners](#events-and-listeners-7141).
  These are separate field callbacks, not framework retries of a failed save.
  Keep a bean-wide saver safe to call repeatedly, and use only one save-marked field if that
  callback already persists all of the bean's caches; do not rely on a failed save preserving entries.
  The periodic expiry sweep (`PlayerCacheManager.ExpiringPlayerCache`)
  also contains an `Error` from one bean, so the beans after it are still swept. See
  `ultitools.runtime.player-cache-quit` in `FEATURES.md`.


- **Command validator lifecycle, inherited `@CmdTarget` scan isolation.**
  The shared-validator lifecycle limits below are documented rather than defended in code.
  Inherited-signature linkage
  failures are isolated to the affected class during scanning; they do not abort the whole
  component scan. Each case below includes a workaround.
  - **Executors that share one custom validator chain.** An executor releases the
    `@CmdCD` and `@UsageLimit` validators it dispatched through when its module unloads, and leaves a
    validator alone while another loaded executor that has dispatched still has it in its chain (a
    chain passed to `super(chain)`, or one instance returned from `createDefaultValidatorChain()` by
    several executors). An executor counts as a user from its first dispatch on. **Do not
    share one custom validator chain instance across executors;** give each executor its own chain,
    especially across modules. Normal container teardown releases an executor's unshared validators.
  - **A shared validator is unregistered when the last sharing executor is torn down.** Until then
    it stays registered with the player-cache manager. An executor the module container never tears
    down - one built with `new` and registered by hand, outside the container - keeps a shared
    validator registered while that executor remains reachable. Garbage collection alone does not
    trigger unregister: a later executor teardown prunes cleared executor references before deciding
    which validators to release. If no other
    executor sharing the validator is torn down later, it can stay registered until shutdown.
    **Let the module container own its executors.**
  - **The inherited `@CmdTarget` check isolates a missing signature dependency to one class.** The
    load check for a method-level `@CmdTarget` that widens or switches the class-level value covers
    command mappings inherited from base classes, not only methods the class declares. It reads each
    superclass's methods during the component scan. If a signature names an absent optional
    dependency, `NoClassDefFoundError` is caught by the scanner's per-class `LinkageError` boundary
    in both directory and JAR scans. That command class is skipped, a warning names it, and the
    remaining classes are still scanned; the package's diagnostic summary also records the skip.
    The framework has no `@ConditionalOnClass`-style annotation for this. **Keep optional dependency
    types out of command base-class signatures**, or load those command classes only when the
    dependency is present.

The default teleport service's display name, `InMemeryTeleportService#getName()`, is `TeleportService`;
`getResourceFolderName()` still returns `传送服务`, so existing installations keep their resource folder.

### Panel log stream and panel reply changes (6.3.0) that need no migration period

- **`ultipanel.logging.excluded-loggers` ships empty** (#485). A configured list is used as given.
  Log4j lines reach the stream under their Log4j logger names, and a configured entry applies to them as well.

- **A log batch whose send fails is returned to the front of the queue** (#486). Delivery stays best effort.

- **Records logged before the stream starts reach it** (#487). From `onLoad` until the panel
  connection opens, records are kept in a start-up buffer (2000 records, an estimated 512 KiB, five
  minutes) and replayed, oldest first, when the stream starts. Each entry keeps the time its record was
  logged. The buffer applies the stream's filters as records arrive and is released without sending
  anything when there is no cloud login or when its time is up; with the `logs` capability off it is
  not attached and keeps nothing.

- **Known limitations of custom logging and reloads** (#571):
  - Custom logging formatters and log-parameter `toString()` implementations must not write another
    eligible root log record each time a buffered record is rendered. Doing so can feed the start-up
    replay continuously and prevent it from finishing. Keep formatting side-effect free; remove or
    correct a recursively logging formatter or parameter implementation rather than relying on the
    log stream to stop that recursion.
  - Bukkit `/reload` is unsupported. If an old plugin class loader remains reachable after such a
    reload, its scan logger bridge can remain attached and duplicate diagnostic lines. Use a
    full server stop and start after changing plugin JARs. `/ul reload` reloads module configuration;
    it is not Bukkit `/reload` and does not replace plugin JARs.

- **Panel log delivery is best effort; the server's `latest.log` is authoritative** (#583, #571).
  The stream is a convenience copy of the console, not a record of it. A record another thread logs
  while the stream first takes over from the start-up buffer can be missed, and is not counted.
  Anything that must not be missed - an audit, an incident - is read from `logs/latest.log`.

- **Lines about the panel connection are not sent to the panel.** The panel's `error` replies
  and notifications, inbound messages the framework cannot use, the WebSocket client's connect,
  disconnect, heartbeat and reconnect lines, and the warnings about a message that could not be sent
  are written to the server console but the log stream drops them.

- **The panel's log stream mirrors the server console.** Paper prints
  its own output through Log4j — command feedback, a module's reply to the console sender, joins and
  quits, chat, vanilla warnings and errors, and player command lines — and the framework
  installs an appender on Log4j's root logger at load (with the `logs` capability on) and removes it at
  disable; each line passes the same filters, batching and start-up replay as a plugin line, without
  ANSI colour codes. A plugin line arrives once, although Paper also copies it into Log4j; lines about
  the panel connection, the
  transmitter's own lines and the WebSocket library's (`org.java_websocket.*`) are never sent. If the
  server's Log4j configuration uses asynchronous loggers, the mirror is not installed, a console
  WARNING says so, and the stream carries plugin lines only. The same holds when Paper's forwarder
  (`org.bukkit.craftbukkit.util.ForwardLogHandler`) is not on the `java.util.logging` root logger — a
  fork, a build that relocates CraftBukkit, or something that replaced the forwarder (#583): without it
  the mirror cannot tell a forwarded plugin line from a console line and would send every plugin line
  twice, so it is not installed, one console WARNING per server run says the panel will not mirror the
  console, and the stream carries plugin lines only. A Log4j `ERROR` line with an exception is
  also reported to UltiPanel's error collection, once. `org.apache.logging.log4j:log4j-core` is a
  `provided` dependency which Paper supplies at runtime; it is not shaded, and a module needs nothing new.

  **Known limitation — an earlier instance whose disable never ran** (#642): its `ForwardScope`
  wrapper can remain around Paper's forwarder on the JUL root logger. A new instance does not
  recognise that foreign-classloader wrapper as the forwarder, so the "was not found" WARNING does
  not prove that the underlying forwarder is absent. Let UltiTools disable normally; stop and restart
  the server when replacing an instance or recovering from a stale wrapper. Do not replace a running
  plugin instance without its normal disable lifecycle.

- **A panel write to a `server.properties` key the file does not hold is refused** with
  `server.properties does not define this key` (#473). Nothing tells a key the running version lacks
  from one the file omits.

- **A panel edit of `server.properties` changes only the line of the key it names** (#607). The value
  text of that one line is replaced - key, separator, comments, order and every other byte kept -
  decoded and encoded as the server reads the file (strict UTF-8, ISO-8859-1 when it is not UTF-8),
  checked, and written atomically. A key defined on more than one line, or continued onto the next
  line, is refused with a reason naming the lines (no value). The legacy `set_all` result lists
  these keys in `failed` and gives their reasons in `failureReasons`; the server logs each such refusal only once per batch.

- **Known limitation of panel responder scheduling** (#677). A module's
  responder runs on one of `PanelResponderRegistry`'s worker threads (at most 4 calls at once, at most 64 requests
  waiting) under one 3-second deadline counted from the request's arrival. If the thread admitting a request stalls
  for longer than that deadline between starting it and queueing the request, while all 4 workers are blocked, the
  request, already answered with its timeout error, is queued afterwards and holds one of the 64 waiting slots until a
  worker frees, so a later request can be refused as if the queue were full. No wrong reply is sent.

### JSON transactions (6.3.0) — staged, atomic and durable

With `datasource.type: json`, `@Transactional` works on the JSON backend as it does on SQLite and MySQL,
subject to the JSON-specific behavior below. In this section a *table* is one `@Table` value of one plugin: one
folder of `<id>.json` files. As of 7.12.1 all entity classes that declare this value share it; before, each class had
a table of its own over the same folder.

For a transaction opened by `DataOperator#transaction(...)` or by `@Transactional`:

- **Staged writes.** Inside the transaction, writes are staged for that transaction and its own reads see them.
  Other threads see only committed data. Commit applies the staged writes together; rollback discards them and
  never touches anything that was committed.
- **One instant.** Other threads see each commit at one instant across all of the plugin's tables: one read
  returns all of a commit's changes or none of them. A read can pause for the short in-memory step in which a
  commit makes its changes visible (no disk access, no module code).
- **Atomic across tables and across a crash.** A transaction that covers several tables of one plugin commits as
  one unit and stays all-or-nothing across a crash.
- **Durable once `commit` returns.** Before `commit` returns, a journal record holding the transaction's changes
  is written and forced to disk, and the next start replays it. A transaction that changed nothing writes
  nothing and forces nothing. The qualifications for Windows and macOS are under "Durability by platform" below.
- **Table write locks.** The first write to a table inside a transaction locks that table against other writers
  until the transaction ends, so no other write overwrites the transaction's uncommitted change or slips between
  its writes. A read in a `@Transactional` transaction at the default isolation never waits for a table lock.
- **`transaction(...)` locks a table at its first read.** A transaction begun by `DataOperator#transaction(...)`
  (either overload) locks each table at its first read or write, as `REPEATABLE_READ` does, and holds the lock
  until it ends. Two `transaction(...)` callbacks that read and then write one table therefore run one after the
  other, and a read-modify-write inside one cannot lose an update. A read inside `transaction(...)` can wait for
  another transaction that holds the table, at most 5 seconds (bounded as a write is, below).
  A `transaction(...)` that joins an active transaction (a `@Transactional` method, or an outer
  `transaction(...)`) keeps that transaction's isolation, as a joined scope does in Spring: inside a
  `@Transactional` method at the default isolation its reads take no table lock. `@Transactional` at the default
  isolation does not lock at the first read.
- **In `@Transactional`, read-modify-write needs `updateIf` or a stricter isolation.** At the default isolation two
  `@Transactional` transactions can both read the same value, and the second then writes a value computed from what it read before the first
  committed: that lost update is not prevented. Code that computes a write from a value it read uses
  `DataOperator#updateIf` (the check and the write run together under the table lock) or
  `@Transactional(isolation = Isolation.REPEATABLE_READ)` or `Isolation.SERIALIZABLE`, which lock the table at
  the first read, as `DataOperator#transaction(...)` does.
- **Bounded waits.** A write, or a read that locks the table at its first read, that meets a locked table waits at most 5 seconds, or until the transaction's
  `@Transactional(timeout = ...)` deadline if that comes sooner, and then fails with a `DataAccessException`
  whose message starts `JSON write failed with a lock-wait timeout` (the same text for a waiting read); the call
  is not applied. A wait that would
  complete a cycle (each of two transactions waiting for the other) fails the call that closes the cycle at once,
  with a message starting `JSON write failed with a deadlock`. Either failure marks its transaction rollback-only
  before the exception is thrown, so catching the exception does not save the transaction: its outermost commit
  rolls back everything it wrote and throws `UnexpectedRollbackException`. The transaction keeps its table locks
  until it ends. Plain writes outside a transaction follow the same wait rule; such a write that fails just fails.
  **Retained diagnostic limitation (#694):** a locking read uses the same `JSON write failed` prefix
  (and the timeout's `The write was not applied` wording) even though the attempted operation was a read.
  Diagnose it as that read's lock-wait/deadlock failure; do not infer an attempted write from the message.
- **Read-only.** `readOnly = true` rejects writes. The refusal does not mark the transaction: catching it leaves the
  transaction committable, as a failed statement does on SQLite and MySQL.
- **Timeout.** `@Transactional(timeout = ...)` sets a deadline. Every data operation inside the transaction checks it
  first, and an operation started after it has passed fails with a `DataAccessException` whose message starts
  `JSON transaction timeout`. That failure marks the transaction rollback-only before it is thrown, as Spring does
  when a transaction's deadline has passed, so catching it does not save the transaction: the outermost commit rolls
  back and throws `UnexpectedRollbackException`. **Retained backend difference (#694):** SQLite/MySQL instead
  give each JDBC statement the remaining query-timeout budget, floored at 1 second even after the deadline.
  They do not implement JSON's pre-operation deadline refusal. Neither backend interrupts arbitrary method-body
  work. Do not use `timeout` as a portable wall-clock limit or depend on identical post-deadline outcomes.
- **Propagation as on SQLite and MySQL.** `REQUIRES_NEW` and `NOT_SUPPORTED` suspend the active transaction,
  including its staged writes and table locks, and resume it afterwards. One difference: such a method runs on the
  same thread as the caller it suspended, and table locks belong to the thread, so it does not wait for the locks
  its caller holds. If it writes a key its caller already staged, the caller's later commit is the value that
  stays. On MySQL the inner call can wait for the caller's row lock until the lock-wait timeout. As of 7.7.2, on SQLite
  an independent write blocked by the suspended caller fails immediately, even across tables. JSON retains
  thread-owned locking (#694). Avoid writing the same key in both scopes when the inner value must survive
  the outer commit.
- **Joined methods.** On SQLite, MySQL and JSON alike, a `@Transactional` method that joins an active transaction
  (`REQUIRED`, or `SUPPORTS` or `MANDATORY` inside one) and throws an exception its `rollbackFor`/`noRollbackFor`
  rules accept marks the whole transaction rollback-only even when the caller catches it, and the outermost
  commit rolls back and throws `UnexpectedRollbackException`. An exception the rules do not accept leaves the
  transaction committable. See [A failing joined `@Transactional` method rolls back the whole transaction](#a-failing-joined-transactional-method-rolls-back-the-whole-transaction-630--changed-without-a-migration-period).
- **Hooks.** `onCreate`, `onUpdate` and `onDelete` fire when the call is made, not at commit.
- **Unreadable entity files (#1440).** If a JSON file fails to load, the server logs its path once per load.
  As of 7.7.2, periodic and shutdown checkpoints leave unreadable and unrecognized files in place. Only a recorded delete
  removes an entity file. Calling `Cached.gc()` on a JSON operator now does nothing.
  An `insert` or update that would write to an unreadable file throws `DataAccessException`
  (`DATA_PERSISTENCE_FAILED`) before staging the write, inside or outside a transaction. An update that finds
  no entry still writes nothing. Stop the server, repair or move the named file out of the table directory,
  then restart before retrying the write. As of 7.12.1, if another entity class of the same table can read the file,
  that class can store or delete the row, and no restart is needed
  ([Data and storage (7.12.1)](#data-and-storage-7121)).
- **Entity ids name files.** Each entity is stored as `<id>.json`. An `insert` that creates a new id refuses it,
  inside and outside transactions, with a `DataAccessException` (`DATA_ENTITY_INVALID`) that names the id, if the id:
  - is empty, or contains `/`, `\`, NUL or another control character (U+0000 to U+001F, U+007F);
  - is `.` or `..`, or ends in a dot or a space;
  - is a Windows device name (`CON`, `PRN`, `AUX`, `NUL`, `COM1` to `COM9`, `LPT1` to `LPT9`, and `COM` or `LPT`
    followed by a superscript `¹`, `²` or `³`, in any letter case), with or without an extension: `con.txt` is
    refused too, because the part before the first dot is checked;
  - makes a file name `<id>.json` longer than 255 bytes in UTF-8;
  - names a file the server's own file system cannot name, or one its path rules read as something other than the
    file `<id>.json` in the table folder. On Windows that is an id containing `<`, `>`, `:`, `"`, `|`, `?` or `*`,
    including an id that starts with a letter and a colon, such as `c:foo` or `p:<uuid>`: Windows reads that as a
    drive prefix, so the file would be another id's file or lie outside the data folder. Linux accepts these
    characters.

  Every rule but the last holds on every operating system; the last is the file system's own. A refused insert
  does not mark its transaction rollback-only. An `insert` of an id that already has an entry changes nothing and
  is never refused by these naming rules. They never rename or rewrite an existing file, and reads, updates
  and deletes of its id keep working. Deleting an existing id these rules refuse and
  inserting it again, also inside one transaction, counts as creating a new id and is refused: replace such an
  entry with `update`. If a flush meets an id the file system cannot name, it fails with an error naming the
  table and the id and writes nothing; if a start-up recovery meets
  one in a journal record (a record copied from Linux to Windows, for example), it refuses that plugin's JSON data
  with an error naming the record, the table and the id, changes no file, and is handled like a damaged record
  (see the next item).
- **A damaged journal record.** If a committed journal record is found damaged at start-up, that plugin's JSON
  data stays closed: its data operations fail with an error naming the file, until the server operator moves the
  file out of the journal folder. The framework never deletes, skips or applies the damaged record. Other plugins
  are not affected. A module that obtains its data operators while it loads is refused at that start,
  so after moving the file aside, restart the server. Only a plugin that first requests
  its data after it has loaded runs recovery again at its next request, without a restart.

**Plain writes.** A JSON write outside a transaction is held in memory and written at the next background
flush; it may wait for a transaction's table lock. The flush is a per-plugin checkpoint: it writes only
the entries changed since the previous checkpoint, crash-atomically as one set across the plugin's tables, and
then empties the journal. If a flush fails, the changed entries stay pending and the next flush writes them again;
the failure is thrown out of the scheduled flush task and appears in the server log.

**What a JSON storage caller may notice.**

- A plain JSON write can wait for a transaction's table lock, for at most 5 seconds.
- A transaction can fail with a lock-wait or deadlock error and roll back. The framework does not retry it.
  Catching the error inside the transaction does not save it: the commit rolls back and throws
  `UnexpectedRollbackException`.
- A commit that changed something writes and forces one journal record before it returns, so it waits for the
  disk on the committing thread, which is often the server's main thread. This synchronous latency is retained
  (#694): world autosaves or other disk contention can extend a tick. Keep main-thread transactions short,
  budget for disk latency, and do not assume commit is queued asynchronously.
- A read inside `DataOperator#transaction(...)` can wait for another transaction's table lock, for at most 5
  seconds.
- In a `@Transactional` method, read-modify-write code uses `updateIf` or `REPEATABLE_READ` (see above); at the
  default isolation it can lose an update. Inside `DataOperator#transaction(...)` it cannot.
- A `REQUIRES_NEW` or `NOT_SUPPORTED` method on the same thread does not wait for its caller's table locks (see
  above).
- A joined `@Transactional` method's accepted failure marks the whole transaction rollback-only (see above and the
  linked subsection).
- A UUID string always works as an id. Lowercase letters, digits, `-` and `_` are safe characters, but an id made
  of them is still refused if it is a Windows device name (`con`, `nul`, `aux`, `prn`, `com1` to `com9`, `lpt1` to
  `lpt9`, with or without an extension), on every operating system. Do not key entities by player names: `Con` and
  `Nul` are valid player names. On Windows, ids containing `<`, `>`, `:`, `"`, `|`, `?` or `*` are refused at
  insert. An existing id these rules refuse keeps working for reads, `update` and delete, but deleting it and
  inserting it again is refused; replace such an entry with `update`. Two ids that differ only in letter case
  name the same file on a case-insensitive file system (Windows, and macOS by default) and overwrite each other
  there.
- Map each `@Table` value to one entity class. As of 7.12.1, two entity classes of one plugin that declare the same
  `@Table` value share the rows and the table lock, with the limits listed in
  [Data and storage (7.12.1)](#data-and-storage-7121). Before, they had two separate caches and two table locks that
  did not exclude each other, so their writes were not ordered against each other and the guarantees above did not
  hold between them.
- A hidden `.ultitools-journal` folder sits beside each plugin's JSON tables. In a server it is
  `plugins/UltiTools/data/<plugin name>/.ultitools-journal`; for a plain Bukkit plugin that uses the External
  Plugin API it is `<that plugin's data folder>/data/.ultitools-journal`; for an operator built directly over a
  table folder it is `<table folder>.ultitools-journal`, a sibling of that folder. A module that lists a plugin's
  data folder must skip it. **Retained identity limitation (#694):** separately constructed operators
  have separate identities, transaction managers and locks even when their table folders share a parent;
  a common parent does not group their commits. Use framework-managed operators for a plugin-wide
  transaction and do not construct multiple independent operators over the same table folder.
- **No versioned portable filename format (#694).** The store still uses raw `<id>.json` names, not
  a reversible cross-platform encoding or automatic migration. Choose portable ids before writing data,
  and check existing ids and filesystem rules before moving a data folder. The device-name guard above
  deliberately covers `COM1`–`COM9` and `LPT1`–`LPT9` (plus the stated superscripts), not `COM0` or
  `LPT0`; their acceptance on Linux is not a Windows/tool portability guarantee. Avoid device-like names,
  including `COM0`/`LPT0`, for portable ids; UUIDs avoid these naming issues. Do not rename stored files
  independently of their entity ids.

**Durability by platform (known limitations retained, #694).**

- "Durable once `commit` returns" depends on the file system and hardware honoring force operations. On Windows and macOS it holds against a server crash, but
  a power loss or operating-system crash can lose the last whole commits: Windows does not force a rename or its
  directory to disk, and macOS's file force is not a full flush to the platter. A lost commit is lost whole,
  never half. Keep backups made as described below for server operators; if the last acknowledged commit must survive
  power loss, do not rely on the Windows/macOS JSON guarantee as equivalent to Linux's.
- On Windows, a journal file move that another program (an antivirus scanner, an indexer, a backup tool) briefly
  holds is retried for at most 150 ms before the commit fails.
- A directory that cannot be forced to disk because of a real I/O error is logged at `WARNING` (`Could not force
  the directory <directory> to disk ...`). A commit made while that happens is committed and survives a server
  crash; it survives a power loss only once the next flush has completed. A flush or a start-up recovery that
  meets the failure fails and is repeated; records are retained until their deletion step. If the final force
  after journal unlinking fails, the records are already absent, and a start-up recovery retry finding an empty
  journal does not force that directory again. After a failed checkpoint, the next flush writes a new checkpoint
  record, and that write forces the journal directory, which also persists the earlier unlinks.
- Reopening an empty journal can reuse internal sequence numbers. Reuse alone does not lose data: the risk of
  an old deleted record reappearing requires an unsupported or failed durability barrier and an additional
  power-loss window before a successful directory force establishes the new state. The empty-retry caveat
  above does not add a durability barrier; do not treat such a retry as proof of power-loss durability.

**For server operators.**

- Run one server process per data folder. Two servers must never use the same `plugins` data folder at the same
  time.
- Back up with the server stopped, or with a file system snapshot that captures the whole data folder at one instant
  (for example with ZFS, Btrfs or LVM). Do not copy the files one after another while the server runs, even with the
  journal included: a commit and a flush during the copy can leave half of a transaction in the backup, and
  start-up does not report it (#2107). Earlier versions of this guide allowed that copy.
- Keep the `.ultitools-journal` folder with the table folders in every backup. A copy such as `cp dir/*` skips
  folders whose name starts with a dot.
- To restore, stop the server and replace the plugin's whole data folder (`plugins/UltiTools/data/<plugin name>`, or
  `<that plugin's data folder>/data`), with its `.ultitools-journal`. Do not copy the backup over the present files: a
  journal that stays behind is replayed at the next start and puts newer changes into the restored data.
- Never delete `.ultitools-journal`, not even after a crash: it holds commits that are not yet in the table files.
- After a crash, start the server once before you edit any JSON data file by hand: the start replays the journal
  and would overwrite the edit.
- A damaged newest journal record after a power cut usually means the disk or its controller did not honour
  flush requests. The plugin's JSON data stays closed until you move the named file out of the journal folder
  and restart the server.
- One entity file that keeps failing to move (for example, a file another program keeps locked) stops every flush
  of that plugin from emptying the journal: records accumulate, start-up recovery takes longer, and each failed
  flush is reported in the server log. Unlike moves, entity-file and journal-file deletions have no
  bounded Windows retry (#694); even a brief scanner/indexer hold can fail that flush, and the next
  flush tries again. Release the external hold and check that flushing resumes; do not delete the
  journal to suppress the warning.
- Known limitation: a file system that lets the server open a directory but refuses to force it makes every flush
  of the plugin fail; the journal grows and, after a restart, the plugin's data stays closed until recovery can
  succeed.
- A JSON data folder whose ids contain `<`, `>`, `:`, `"`, `|`, `?` or `*` cannot be copied from Linux to
  Windows: Windows cannot create those files; new ids with these characters are refused there. This raw-name
  portability limitation is retained (#694), not fixed by copying only the table files or renaming them.
  Data whose ids differ only in letter case cannot be moved to Windows or to a default macOS volume either:
  the files collide and can overwrite each other, with no case-collision registry. Choose ids that remain
  distinct ignoring case before writing data. If a journal record holding an unnameable id reaches a Windows
  server, start-up keeps that plugin's JSON data closed and names the record: apply it on the Linux server
  that wrote it, or move it out of the journal folder and lose its changes.


### A failing joined `@Transactional` method rolls back the whole transaction (6.3.0) — changed without a migration period

A `@Transactional` method that joins a transaction already active on the thread —
`REQUIRED`, the default, or `SUPPORTS` or `MANDATORY` called inside a transaction — and throws an
exception its own `rollbackFor`/`noRollbackFor` rules accept marks the whole transaction
rollback-only, even when the calling method catches the exception. The outermost commit then rolls
back every write of the transaction, the caller's included, and throws
`com.ultikits.ultitools.exceptions.UnexpectedRollbackException`. This holds on SQLite, MySQL and JSON
alike, and it is the same rule a failed nested `DataOperator#transaction(...)` scope follows.
In detail:

- An exception the joined method's rules do not accept — a checked exception under the default rules,
  or a type listed in its `noRollbackFor` — leaves the transaction committable, and the outer method
  commits both its own writes and the joined method's.
- A joined failure that the outer method does not catch rolls the transaction back, and the
  caller receives the original exception, not `UnexpectedRollbackException`.
- When, after such a mark, the outer method throws an exception its own rules commit despite (for
  example one listed in its `noRollbackFor`), the caller receives `UnexpectedRollbackException` with
  that exception attached as suppressed.
- A joined method's `isolation`, `readOnly` and `timeout` are not applied; they belong to the
  transaction that began it.

**How to handle a transaction failure.**

- Let the failure propagate, so the transaction rolls back with the original exception.
- Put work whose failure the caller survives in a `REQUIRES_NEW` method, which commits or rolls back
  alone.
- Or list the exception in the joined method's `noRollbackFor` when its writes are meant to stay.

Code that builds a `TransactionInterceptor` over its own `TransactionManager`: the interceptor
calls `begin()`, then `commit()` or `rollback()`, around a joined method, so `begin()` on an active
transaction must join it, `rollback()` at a nested depth must mark the transaction rollback-only
without ending it, and the outermost `commit()` of a marked transaction must roll back and throw
`UnexpectedRollbackException`, as both built-in managers do.

### A failed nested `DataOperator#transaction(...)` marks the whole transaction rollback-only (6.3.0)

This is the same rule as the joined `@Transactional` method above, for a nested `DataOperator#transaction(...)`
scope.

- **SQLite, MySQL and JSON alike.** The inner failure marks the transaction rollback-only and does not
  end it. The outer scope's later writes stay inside the transaction. The outer commit rolls everything back and
  throws `com.ultikits.ultitools.exceptions.UnexpectedRollbackException`.

**What a module does.** Let the inner failure propagate, so the transaction rolls back with the original
exception, or do the work whose failure the caller survives outside the outer transaction (for example in a
`REQUIRES_NEW` method).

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

## SQLite lock waits under native profiling (planned for 6.3.2)

The fix for [#645](https://github.com/UltiKits/UltiTools-Reborn/issues/645) measures SQLite busy waits with a monotonic elapsed-time budget. It preserves the 3000 ms default, DEFERRED transactions, and JDBC statement timeout selection; native profiler signals do not consume the budget merely by interrupting requested sleeps.

As of 7.7.2, each SQLite pool requests write-ahead logging (WAL) (#1448).
With WAL, an independent writer can commit while the suspended caller holds a read snapshot.
If that snapshot is now stale, the caller must end its transaction and start a new one before writing.
If SQLite refuses WAL, the pool logs a warning and continues with the existing journal mode.

As of 7.7.2, on the same thread, a `REQUIRES_NEW` or `NOT_SUPPORTED` write fails immediately if its suspended caller
holds a conflicting lock on the same database. A writer blocks other writers even across tables. Without
WAL, a reader can also block an independent commit. Use `REQUIRED` when both operations should share
one commit or rollback.

Servers with long-held SQLite write locks should use MySQL; keep SQLite transactions short and do not share or externally modify a live SQLite file.

A read-before-write transaction can still fail immediately when upgrading its read lock would deadlock with another transaction. A busy handler does not remove that SQLite behavior: do not assume every SQLITE_BUSY waits for the full timeout, or retry an entire transaction blindly. The framework does not switch these transactions to IMMEDIATE to hide it. As of 7.10.0, `DataOperator#writeTransaction(...)` takes the write lock at the start instead (see [Data and storage (7.10)](#data-and-storage-710)). Direct changes to SQLite-owned busy handlers or PRAGMA busy_timeout by module code are outside the framework-managed wait policy.

The elapsed-time busy handler is built for the SQLite JDBC driver Paper ships (#823). If another plugin or a fork places a different `org.sqlite` driver where UltiTools' classes resolve it, the wait budget can behave differently without a warning. Do not replace or shadow the shipped SQLite driver.

## UltiCloud: re-pair with a code (as of 6.4.0)

- **`/ulticloud login <code>`** (console only, like `/ulticloud login`). The panel's "Revoke and re-pair"
  action, for a server whose credential may have leaked, revokes every credential of the server, closes its
  connection with 4401 and shows the owner a single-use code, valid for 10 minutes, bound to the **same** server
  record. Running `/ulticloud login <code>` on the server exchanges that code for a new credential through the
  `POST /v1/device/token`, stores it exactly as a device login does, and reconnects; the server keeps
  its server ID, name and history. No device code is requested and nothing has to be confirmed in the panel.
- The code is a secret: the console shows `Redeeming the re-pair code with UltiCloud...` and never the code.
  Text that cannot be a code (not 43 to 128 characters of `A-Z a-z 0-9 _ -`) is refused with one red line and
  is not sent. A used, unknown or expired code is answered `expired_token` by UltiCloud and logged as "UltiCloud:
  this re-pair code has expired or was already used. Create a new one in the panel (server settings > Revoke and
  re-pair), or run /ulticloud login without a code."
- A server that is still linked refuses the code exactly as it refuses `/ulticloud login` ("already linked",
  naming `/ulticloud logout`). A server that was offline when the owner used "Revoke and re-pair" deletes its
  revoked credential at the next connection attempt (HTTP 401), after which the code can be used while it is
  still valid.
  The 4401/401 warning names both ways back (see [Connection outcomes an operator sees](#connection-outcomes-an-operator-sees)).
- The framework's sensitive-command registry holds `ulticloud`: a line such as `Steve issued server command:
  /ulticloud login <code>` (a player typing the console-only command by mistake) reaches UltiCloud's console
  stream as `/ulticloud ***`. As of 7.10.0 the local console and log files show the same
  (see [Events and panel (7.10)](#events-and-panel-710)).

## UltiCloud v2 on 7.0

The 7.0 client uses UltiCloud protocol 2.1.0 and the catalogue REST contract 1.1.0. The old cloud wire protocol is not supported.

### Cut-over: the protocol v1 cloud stops

The framework connects to `wss://api.ultikits.com/v1/agent` with a per-server credential, and
`/upm` reads the public catalogue under `/v1/catalogue/*`.

- A server is linked with `/ulticloud login`, which uses a device code: the console prints a
  verification URI, an `XXXX-XXXX` user code and a complete link, valid for 10 minutes; the owner confirms in
  the panel and names the server there. Over RCON the command answers at once that the code is printed in
  the server console, and every line also goes to the console. The credential is stored as the
  `cloud_credential` entry of `<server root>/.ultikits/credentials.json` (owner-only on POSIX). It does not
  expire. `/ulticloud logout` revokes it on UltiCloud and then deletes it; when UltiCloud cannot be reached it
  still deletes it locally and tells the operator to revoke it in the panel. `/ulticloud status` names the
  server, its server ID and the connection state. `/ulticloud reconnect` retries at once, at most once
  every 10 seconds.
- At start-up, a `cloud_token` left by 6.3.0 (including one migrated from the pre-6.3.0
  `data.json`) is deleted with one WARNING ending "Run /ulticloud login to re-attach this server."; the
  32-hex `uuid` entry is kept byte for byte and is sent as `legacyServerUuid` with the device login, so
  the panel can offer to re-attach the existing server. A file with no `cloud_token` is not
  rewritten. The old token is never sent anywhere.
- **A server that lost its files keeps its panel record.** The server's identity on UltiCloud is its server record
  in the panel, not a file on disk. If `<server root>/.ultikits/credentials.json` is lost (a wiped plugin folder, a
  reinstall), run `/ulticloud login` again and, on the panel's confirmation page, choose to attach the server to
  your existing server instead of creating a new one: the panel record and its history stay with the server.
  If the panel answers that the existing server still has an active credential, revoke that credential in the
  panel first, then confirm again. Do not copy `credentials.json` between servers: two servers using one credential
  replace each other's connection (close 4000), and after three replacements the framework stops reconnecting.

### New public API

| API | Purpose |
|---|---|
| `websocket.SensitiveCommandRegistry`, `UltiTools#getSensitiveCommandRegistry()` | A module or external plugin registers its secret-carrying commands and aliases (`register("login", "l", "register", "reg")`) from its enable hook. Every line, chat message and error report sent to UltiCloud keeps such a command's name and replaces its arguments with `***`. In the local console and log files this applies to the framework's own records of a remote-console command (see [Sensitive commands in the remote console's local records](#sensitive-commands-in-the-remote-consoles-local-records-as-of-640)) and, as of 7.10.0, to the server's `issued server command` line (see [Events and panel (7.10)](#events-and-panel-710)). The framework's own registry holds `ulticloud`, whose `login <code>` form carries a re-pair code; matching ignores a leading `/`, a `namespace:` prefix and case, and there is no unregister. A `player.command` event carries only the normalised command name, registered or not. |
| `websocket.CloudPlayerLinks`, `UltiTools#getCloudPlayerLinks()` | The player-link API that replaces the magic-link calls: `create(...)` returns a one-time link valid for 600 seconds; one module-owned `LinkEventHandler` receives completions and expiries on a framework worker thread; the framework persists each result before it answers the gateway, so a completion redelivered after a restart is answered without calling the module again. `getCloudPlayerLinks()` returns `null` only before the framework has enabled. |
| `PanelResponderRegistry#ownerModuleOf(String)`, `#ownerModules()` | Read-only views of responder ownership. |
| `websocket.CloudChannel`, `CloudRequest`, `CloudRequestHandler`, `CloudLimits` | The framework's `@ApiStatus.Internal` request and reply seam. Public only because handlers live in two packages; not for module use, and they may change without notice. |

`PanelResponderRegistry`, `SensitiveCommandRegistry` and `CloudPlayerLinks` are
stable extension points although their package carries `@ApiStatus.Internal`.

### Module responders: result shapes and two source-level changes

A `PanelResponderRegistry` responder may answer any JSON value: an object, an array, a primitive, or no
content. A future that completes with `null` or `JsonNull` is a success with no content, sent as `ok` with
`data: null`. A responder that returns no future, throws, or completes its future
exceptionally still fails the request (`module_error`). The `module_error` message is value-free by design: when a
responder's result cannot be serialised as JSON, the message does not name the offending field.

- `registerResponder(String, Function<JsonObject, ? extends CompletableFuture<? extends JsonElement>>, String)`
  and the four-argument overload. A lambda or a `Function<JsonObject, CompletableFuture<JsonObject>>`
  still compiles. A subclass that overrides either method with the old parameter type no longer
  compiles (the override clashes with the new signature) and must take the new parameter type.
- `dispatch(String, JsonObject, String)` returns `CompletableFuture<JsonElement>` instead of
  `CompletableFuture<JsonObject>`. A caller that assigns the result to a `CompletableFuture<JsonObject>` no
  longer compiles. The future never completes successfully with a Java `null`: no content is
  `JsonNull.INSTANCE`.

### Module identifiers and the `module.request` key convention

UltiCloud addresses a module by its catalogue identifier: the module's `identify-string`, trimmed and
lower-cased, not its `plugin.yml` name. This matters where the two differ, for example UltiChat (name
`UltiTools-Chat`, identifier `ultichat`), UltiEconomy (`ultieconomy`), UltiKits (`ultikits.kits`) and UltiMenu
(`ultimenu`). The identifier is what the `hello` declares as `modules:<identifier>@<X.Y.Z>` (version: the first
three numeric parts of the module's `plugin.yml` version), what a panel `module.request` names in `module`, and
what an `error.report` names in `moduleName`. `moduleName` is `null` unless the report names a loaded module.
A module whose `identify-string` is missing or is not a valid identifier (a lower-case letter first, segments of
lower-case letters and digits joined by one `.` or `-`, at most 64 characters) is addressed by its `plugin.yml`
name trimmed and lower-cased instead, when that is a valid identifier; if neither is, its
responders are not declared and one WARNING says so. Error reports use the same valid normalized name
when the identify-string is missing or invalid.
Prefer a valid catalogue `identify-string` so module requests and reports use the published module's identifier.

The version in `modules:<identifier>@<X.Y.Z>` is always three numbers. The framework takes the first three
runs of digits before any `-` or `+` suffix in the `plugin.yml` version and pads missing ones with `0`:
`2.0`, `2.0-rc1` and `2.0+build.9` become `2.0.0`. UltiCloud's protocol accepts only `X.Y.Z` in a capability name (no pre-release tag), so a `2.0.0-rc1` form would make the gateway
refuse the whole `hello`. Module authors who want the panel to show the version they ship should use a plain
three-number `plugin.yml` version; a pre-release should not reuse the number of a later release.

A `module.request { module, action, params, actor }` is dispatched only to a responder of the module whose
identifier equals `module`, registered under `<identifier>.<action>`. New registrations should use that form.
The form `<plugin.yml name lower-cased>.<action>` keeps working; the request still arrives with the
identifier. Anything else is answered `module_not_found` and reaches no responder. The responder receives a
copy of `params` with an added `actor` object `{ userId, minecraftUuid }` that the gateway fills and the
framework passes on as received (a `params.actor` the panel sent is replaced). A module that owns no responder
declares no capability, and the gateway sends it no requests. The capability list is built for each
connection's `hello`; `/ul reload` reconnects when the list changed.

### New configuration keys

The following switches under `ultipanel.capabilities` in `plugins/UltiTools/config.yml` default to `false`:

| Key | Gates |
|---|---|
| `ultipanel.capabilities.power-actions` | The panel's structured stop and restart (`server.power`), which do not pass through the command blocklist. A restart needs the `restart-script` of `spigot.yml` to exist; otherwise it is refused as `power_unsupported` and nothing stops. |
| `ultipanel.capabilities.player-actions` | Kick, change game mode, teleport (`player.action`). |

An existing `config.yml` gains the two keys once at start-up, with their comments and the value `false`. Only
missing keys are inserted, through the configuration write gate, and every operator-written byte stays as it
was; a layout the gate cannot keep gets one start-up WARNING naming the keys and the reason, the file is not
written, and both switches stay off. Every request is
checked against the switch's current value: with the switch off it is refused with `capability_not_accepted`
naming the key, and a power request with `power_disabled`. A `/ul reload` that turns a switch on or off reconnects, so the next `hello` declares the new
set; a changed `power-actions` value alone does not reconnect and is reported to the panel as
`settings.changed`, because `power` is always declared and the switch is checked in its handler.

### Message classes the framework supports

| Class | Messages | Switch |
|---|---|---|
| Commands | `command.execute` answered by `command.ack` before it runs and `command.result` with the output lines the command printed before its dispatch returned (capped, with `truncated`). Lines it prints later, for example from an asynchronous body, are written to the server console and reach the panel through the log stream, not the result. As of 7.12.0 the result can also carry [the colours, hover text and click actions](#command-output-with-colours-712). The blocklist applies | `commands` |
| Command completion (as of 7.11.0) | `command.complete`: suggestions for an unfinished command line. The blocklist applies | `commands` |
| Power | `server.power` (stop, restart) answered by `command.ack` and `server.power.result`, sent before the stop begins; `power_disabled` when the switch is off | `power-actions` |
| Structured player actions | `player.action` (kick, game mode, teleport to a player or to coordinates) and its result; `player_not_online`, `world_not_found` | `player-actions` |
| Player list (as of 7.11.0) | `players.search` and `players.get`: everyone who ever played on the server | `monitoring` |
| Player bans (as of 7.11.0) | `bans.list`, `bans.add`, `bans.remove` on the server's own player ban list | `monitoring` (list), `player-bans` (add, remove) |
| World settings (as of 7.11.0) | `world.settings.get`, `world.settings.update`, `world.save` | `monitoring` (get), `world-settings` (update, save) |
| Scheduled tasks (as of 7.12.0) | `schedule.list`, `schedule.save`, `schedule.delete`, `schedule.run` on [the tasks the server runs on a schedule](#managing-the-scheduled-tasks-from-the-panel-712) | `monitoring` (list), `schedule` (save, delete, run) |
| Telemetry and snapshot requests | `status` (as of 7.11.0 with [tick times and counts](#events-and-panel-711)), `players.snapshot`, `plugins.snapshot` (as of 7.12.0 with [plugin details](#events-and-panel-712)), `worlds.snapshot`; `snapshot.request` pushes the requested snapshots, then answers | `monitoring` |
| Server information | `server.info` and its result, as of 7.12.0 ([what it contains](#events-and-panel-712)) | `monitoring` |
| Chunk scan (7.12.0) | `server.scan`, answered by `op.progress` while it runs and by `server.scan.result`; see [Events and panel (7.12)](#events-and-panel-712) | `monitoring`; `server:scan` is always declared |
| Log stream and events | `log.lines` (sensitive commands redacted), `error.report`, reliable `player.join` and `player.leave`, `player.command` (name only), `outbox.overflow` | `logs`, `player-events`, `ultipanel.logging.error-reporting.enabled` |
| Structured configuration | `config.tree`, `config.entries`, `config.update` over the configuration files of loaded modules; an update writes only the named keys through the write gate and answers `file_changed` when the file's SHA-256 is not the `baseVersion` | `file-read` (read), `file-write` (write) |
| Files with versions | `files.list`, `files.read` (content, `version` = SHA-256 of the raw bytes), `files.write` (requires `baseVersion`, `file_changed` on mismatch), `files.delete` (files only) and, as of 7.11.0, `files.create`, `files.move`, `files.copy`, inside the editable roots | `file-read`, `file-write` (also create, move and copy), `file-delete` |
| File transfers (as of 7.12.0) | `files.download.open`, `files.download.chunk`; `files.upload.open`, `files.upload.chunk`, `files.upload.commit`; `files.transfer.abort`; see [Transferring files with the panel](#transferring-files-with-the-panel-712) | `file-read` (download), `file-write` (upload) |
| `server.properties` | `properties.get` (the 14 common keys, typed, with `version`) and `properties.update` (12 writable keys); `online-mode` and `white-list` are read-only | `server-properties` |
| Module requests | `module.request` and `module.response`, as above | `modules:<id>@<X.Y.Z>` |
| Player links | `player.link.create`, `.created`, `.completed`, `.completed.result`, `.expired` | always declared |
| Credential rotation | `credential.rotate`: the new credential is written to disk atomically, then `credential.rotate.ack` is sent; the open connection keeps the old one and the next connection uses the new one | always |
| Operator settings | `settings.changed { powerActionsEnabled }` after `/ul reload` changes `power-actions` | always |

The framework never declares `backups`, so the panel's backup requests are answered by the gateway as unavailable and
never reach the server. The panel cannot start, stop, pause or reconfigure the log stream: protocol
2.1.0 has no log-control message.

### Connection outcomes an operator sees

The framework retries a lost connection with full-jitter backoff from 1 second up to 60 seconds, building a new
socket and reading the credential afresh on every attempt, and logs one line per attempt and per scheduled
retry. The gateway's refusals and closes end in these states:

| Signal | Outcome |
|---|---|
| HTTP 401 at the upgrade, or close 4401 (credential revoked or the server deleted) | Reconnecting stops, the local credential and the reliable-delivery state are deleted, and the console says: "UltiCloud rejected this server's credential (it was revoked or is no longer valid). The saved credential was deleted. If you used "Revoke and re-pair" in the panel, run /ulticloud login <code> with the code it shows; otherwise run /ulticloud login to link this server again." |
| HTTP 426, or close 4426 | Reconnecting stops, the credential is kept, and the console says this UltiTools version is no longer accepted, with the minimum version when the gateway names one. Upgrade UltiTools and restart. |
| HTTP 402, or close 4402 (plan limit) | The credential is kept; the framework retries quietly every 15 minutes and prints the reason, the end of the grace period and the plan's manage link once. `/ulticloud status` shows the pause; `/ulticloud reconnect` retries at once. The connection resumes on the next retry after the plan is renewed. |
| HTTP 429, close 4400 or 4429, any other 4xx | Long backoff, from 60 seconds up to 15 minutes; a 429 waits at least its `Retry-After`, at most one hour. |
| Close 4000 (another connection uses the same credential) | Long backoff; after three in a row with no connection lasting 10 minutes in between, reconnecting stops and the console says another connection uses the credential. |
| A `welcome` naming another server ID than the linked one | Reconnecting stops, the credential is kept, and the console tells the operator to contact support or run `/ulticloud logout` and `/ulticloud login`. |
| Close 1000, 1001, 1009, 1011, 4408, a network error, a 5xx, a missing `welcome` within 15 seconds, or 90 seconds without a `pong` | Normal backoff. |

### Module downloads

`/upm install`, `/upm update` and the start-up update check use only the public catalogue. A module JAR is
downloaded only from the same origin (scheme, host and port) as the configured API base URL; another origin is
refused, and no 3xx redirect is followed. The body must match the version's `sizeBytes` and `sha256` (64
lower-case hex characters in the version metadata), or the temporary file is deleted, an error is reported and
nothing lands under `plugins/UltiTools/plugins/`. Version metadata without a usable hash or size makes the
version uninstallable, never unchecked. The `X-Content-SHA256` response header, when present, must name the
same hash; a missing or upper-case header is accepted, because the body is always checked against the
metadata. A version whose metadata is broken ends in the generic "Install Failed!" line without a reason. The
catalogue's `framework.downloadUrl` (Maven Central) is never downloaded by the framework; only its version is
read for the newest-version check. `/upm update` stages a module against the version it read through the
catalogue route, whatever shape the download URL has.

Version lists explicitly request `page=N&pageSize=5` and keep the `apiLevel` and `minApiLevel`
filters on every page. `PluginInstallUtils.getPluginVersions` and `/upm versions` return all pages in
catalogue order, not just the first five entries. The newest-version lookup uses the first `isLatest`
marker, or the greatest version across the filtered list when no marker remains after filtering.
Reading stops at the first page's `total`, a page with fewer than five items, or page 1,000,000.
A missing or invalid `total`, or any requested page that fails, makes the whole lookup fail without
exposing a partial list; only a first-page 404 means the module is unknown. Each JSON response still
has a 4,194,304-byte limit, which fits five worst-case 64,000-character changelogs without retaining
the changelogs across pages. JAR size and hash verification are unchanged.

### Remote action log under protocol 2.1.0

`plugins/UltiTools/security/action.log.0` keeps one JSON line per panel request that reached a decision. The
`action` of a file, configuration or `server.properties` request is the protocol 2.1.0 request type
(`files.read`, `files.list`, `files.write`, `files.delete`, `config.update`, `properties.get`, `properties.update`);
as of 7.11.0 the same holds for `files.create`, `files.move`, `files.copy`, `bans.add`, `bans.remove`,
`world.settings.update` and `world.save`; as of 7.12.0, it holds for `files.upload.commit`, `schedule.delete` and
`schedule.run`, while `schedule.save` is written as `schedule.save.create` or `schedule.save.update`, and as
`schedule.save` when its switch is off;
power and player actions are `server.power.<action>`
and `player.action.<action>`, and a run or blocked command keeps `execute_command` (a switch refusal is written with
the request type, `command.execute`). A permitted file request that
then fails for an ordinary reason (a missing file, a directory where a file was expected, a version that no longer
matches) is `DENIED` with the reply’s message as `reason`. `ALLOWED` means the
request was carried out: the file read, the directory listed, the change made, at least one configuration key
written. A request refused because its `ultipanel.capabilities.*` switch is off is one `DENIED` line from the switch
gate. As of 7.11.0, the read-only requests `bans.list`, `players.search`, `players.get`, `world.settings.get` and
`command.complete` and, as of 7.12.0, `schedule.list`, `server.info`, `server.scan` and the other
requests of a file transfer are the exception: they write no line, also when their switch is off. A served
`snapshot.request` is one `ALLOWED` line with capability `MONITORING`, actor `panel` and the requested target names
joined by commas in request order as its target. A malformed request,
`config.tree`, `config.entries`, unsolicited telemetry and module requests write no line, and from the first step
of the disable a read (`files.read`, `files.list`, `properties.get`) is still answered but writes no line either;
a `snapshot.request` needs the server thread and is dropped unanswered, writing no line (see the shutdown window
below). No line ever holds file content or a configuration value.

As of 7.12.0, a [scheduled task](#scheduling-712) that starts by itself writes lines too, without a panel request:
`schedule.run` with the actor `schedule`, and `execute_command` with the actor `schedule:<task name>` for each of its
commands. Every run is recorded, a skipped one too, in the same files as the panel requests. With tasks that run often,
the log therefore rotates sooner, and older entries of panel actions are deleted earlier than before. To keep them
longer, raise `ultipanel.logging.action-log.max-size-bytes` (default `1048576`) or
`ultipanel.logging.action-log.max-files` (default `5`).

### Sensitive commands in the remote console's local records (as of 6.4.0)

When the panel's remote console (`command.execute`) runs a
command a module registered with `UltiTools#getSensitiveCommandRegistry()`, the framework's own records of that
request do not carry its arguments. The `[Remote command] > ...` echo and the `[Remote command] Blocked: ...`
line show the command followed by `***`. The line for a command that throws during dispatch names only the command,
never its arguments: for example, `[Remote command] Command threw an exception: logadmin` in English or
`[远程命令] 命令执行异常: logadmin` in Chinese. The server console, `logs/latest.log` and the panel's
log stream all receive those lines; the request's line in `plugins/UltiTools/security/action.log.<n>` has the
same text as its `target`. For example, with UltiLogin registering `logadmin`, the panel command
`logadmin reset Steve <password>` is logged as `[Remote command] > logadmin ***` and recorded with
`"target":"logadmin ***"`.

- The registered name is matched against the command as it is dispatched (one leading `/` and surrounding or repeated
  whitespace, no-break spaces included, removed; a `namespace:` prefix and letter case ignored), so `/ logadmin ...`
  or a no-break space after the name does not hide it. The command keeps the spelling it was sent with
  (`/UltiLogin:LogAdmin reset ...` is logged as `UltiLogin:LogAdmin ***`).
- The command itself is still dispatched with its arguments, and as of 7.12.0, its reply
  (`command.result`) shows `***` for each argument it repeats
  (see [Sensitive commands: the output is redacted too](#sensitive-commands-the-output-is-redacted-too-712)). Before
  7.12.0 the reply was sent as printed, except when the command throws
  (see [Security and logging (7.9)](#security-and-logging-79)).
- A command that is not registered is logged and recorded exactly as received.
- Out of scope: lines other plugins write. A player's own `issued server command` line, written by Paper, is
  redacted on the way to UltiCloud and, as of 7.10.0, locally too
  (see [Events and panel (7.10)](#events-and-panel-710)).

### Shutdown window

From the first step of UltiTools' disable, every request that would change server state is refused with an
explicit failure saying the server is shutting down: `command.execute` and `server.power` are acknowledged and
then fail, so a redelivery after the restart is acknowledged and never run; `files.write`, `files.delete`,
`properties.update`, `config.update`, `player.action` and `module.request` fail with `internal_error`, as do, as of
7.11.0, `files.create`, `files.move`, `files.copy`, `bans.add`, `bans.remove`, `world.settings.update` and `world.save`,
and, as of 7.12.0, `files.upload.commit`, `schedule.save`, `schedule.delete` and `schedule.run` (an upload can still be
opened and sent, but not ended, so it creates no file);
`credential.rotate` gets a generic error, and the gateway sends it again after the next `welcome`. A
`player.link.completed` is left unanswered and delivered again after the restart. Read-only requests keep
working until the connection closes, except those that need the server thread, which takes no more work then:

- `snapshot.request`, `config.tree`, `config.entries` and, as of 7.11.0, `world.settings.get` and `players.get` for a
  player who is online are dropped without an answer. `snapshot.request` sends no snapshots either and writes no
  action-log entry.
- As of 7.11.0, `players.search` and every `players.get` are dropped too if the panel had not asked for either
  before the disable began, because the first of these requests starts the player list on the server thread.
- As of 7.11.0, `command.complete` gets no suggestions: it fails with `internal_error` after 2.5 seconds, or stays
  unanswered if the connection closes first.
- As of 7.12.0, `server.scan` counts no further, also when it is already running. It gets no answer, unless the
  connection is still open when its 20 seconds are over; that answer has `complete: false`.

The disable waits, at most 5 seconds, for changes already under way,
including work handed to a module responder or the player-link handler, and, as of 7.12.0, at most 3 seconds more
for changes to the scheduled tasks. A change therefore normally ends before the remote action log closes; when one
takes longer, the server log has a warning.

### Smaller UltiCloud client changes (as of 6.5.0)

- **`files.list` of the empty path lists only roots that exist.** A configured editable root that does not exist, or
  is a file, is not offered to the panel as a directory. Create the directory, or remove the entry from `ultipanel.files.editable-roots`.
- **Header and body values use the contract's ranges.** A `Retry-After` header on the device-login endpoints is
  read as 1 to 86400 seconds, like the body's `retryAfterSeconds`; a value
  outside that range is ignored and the body's value is used. A device-login poll never waits past the code's
  expiry, so an expired code is still reported on time. The `X-UltiCloud-Protocol-Supported` header of a refused
  connection is read as 1 to 99, like the body’s `supportedProtocols`.
- **Cooldown seconds round up.** `/ulticloud login` refused by its one-minute cooldown names the remaining seconds
  rounded up (9.9 seconds left is shown as 10, and less than a second as 1, never 0).
- **Integers in the credential file stay integers.** An update of `<server root>/.ultikits/credentials.json`
  (for example a credential rotation) writes `userId` and `linkedAt` back as integers (`12`, `1700000000000`) rather
  than `12.0` and `1.7E12`. Both forms are read the same way.
- **Telemetry and log buffering.** The players, plugins and worlds snapshots are rebuilt only when a new
  server sample exists, and a snapshot the connection refused (larger than the negotiated frame size) is offered
  again only once its content changes, not every second. A buffered console line keeps at most 8193 characters
  until it is sent; a line is cut to the negotiated `lineMaxBytes` (at most 8192 bytes).

### Known limitations (6.3.1)

These are documented, not defended; each needs a crash, an unusual layout, or a step the operator should not
take.

- **JDK HTTP debug logging can expose the server credential.** The JDK-internal logger
  `sun.net.www.protocol.http.HttpURLConnection` at `FINE` or lower can print request headers,
  including `Authorization: Bearer ...` sent by `CloudHttp` when logout revokes the credential at
  `/v1/agent/credential/revoke`. Retiring `UltiCloudRequests` does not remove this limitation;
  the framework does not redact the JDK's wire logs. The WebSocket library's logger
  `org.java_websocket` at `TRACE` can likewise record the bearer-bearing handshake on connect and reconnect.
  Do not enable either logger on production servers; if enabled for debugging, treat the resulting logs
  as credential-bearing material.
- **Commands are at most once.** A `command.execute` or `server.power` id is persisted before the
  acknowledgement and before the command runs. A crash between persisting the id and running the command loses
  that command; it is never run twice.
- **Reliable events can lose the last 30 seconds.** Unacknowledged `player.join` and `player.leave` events live
  in memory and in `<server root>/.ultikits/cloud-outbox.json` (owner-only), written every 30 seconds when
  changed and at shutdown, at most 1000 events by default (UltiCloud's `welcome` can set another limit for the
  connection), with the oldest dropped first (reported once as `outbox.overflow`). A crash loses what changed
  since the last write.
- **A quit after UltiTools is disabled is not captured.** During a server stop, a player quit that fires after
  UltiTools has already been disabled is not recorded: Bukkit no longer calls a disabled plugin's listeners.
- **A crash can ask a player-link handler twice.** If the server crashes after the module's handler decided a
  completion but before the framework recorded the result, the redelivered completion calls the handler again.
  A result larger than 4 KiB is not stored either, so its redelivery also asks again. When the framework cannot
  resolve its state directory, ids and results are not kept at all.
- **Module JARs are hash-checked, not signed.** The catalogue's `sha256` and `sizeBytes` protect against a
  corrupted or substituted download, not against a compromised catalogue.
- **Version pagination is not a catalogue snapshot.** If a version is published while a multi-page
  lookup is in progress, publication ordering can shift an entry between pages. The client rejects the
  whole lookup as an unreadable response when a version appears on more than one page, or when a page
  reports a `page` or `pageSize` other than the one requested; it never shows a list with a repeated
  entry. A version published onto a page that was already read can still be missing from a lookup that
  succeeds. Retry `/upm versions` after publication has finished. The client adds no snapshot or
  concurrency machinery for this combination.
- **The state directory guard assumes the default layout.** The remote file guard finds `.ultikits/` through the
  server's working directory, while the credential store finds it from the plugin data folder
  (`<plugins dir>/../.ultikits`). With a relocated plugins folder and editable roots widened to reach it,
  `cloud-outbox.json` is not covered by the `.ultikits` refusal; `credentials.json` still is, by name. Do not
  widen the editable roots beyond the server root.
- **Case-insensitive file systems.** On a case-insensitive file system such as the default macOS one, whether a
  request spelled `.ULTIKITS/...` is refused depends on how the JVM resolves the real path.
- **Hand edits of `credentials.json` while the server runs are not picked up.** The running session holds the
  current credential, and a rotation is written to disk before it is acknowledged; an out-of-band edit or
  deletion takes effect at the next start. Do not edit framework-owned files while the server runs.
- **A rotation during shutdown can outlive its grace period.** A `credential.rotate` that reaches the server in
  the shutdown window is refused; the gateway sends it again after the next `welcome`. If the server stays down
  longer than the rotation's grace period (24 hours by default), the old credential expires, the next
  connection is refused with HTTP 401, and the operator runs `/ulticloud login` again, which reconnects the same
  server.
- **A command accepted in the last moment before a stop may not run.** A request that needs the server thread,
  such as a command, a player action or a configuration read or edit, admitted after the server began stopping
  but before UltiTools' own disable started (Paper disables plugins loaded after UltiTools first), may never get
  its server-thread task run. The panel then reports a timeout, and nothing changed.
- **Console-only plugin commands are refused from the panel.** A panel command runs with Paper's capturing
  command sender, which has console permissions but is not the console sender, so that the panel receives the
  command's real output. A plugin command that accepts only the console sender refuses it. Run such commands in
  the server console. There is no automatic console retry.
- **A panel command's immediate reply is not echoed to the console.** It is captured in
  `command.result` `data.output` on success; when dispatch is refused, the captured text is in the
  `command_failed` error's `message` instead. Neither is echoed to the console, its log files or the panel's
  log stream. The console records the audit line (English: `[UltiTools] [Remote command] > <command>`;
  its text follows the server's fallback language) and any late output, not a copy
  of the immediate reply (`CommandExecutionManager#execute` writes the audit line;
  `CommandExecutionManager#executeCaptured` captures the reply and forwards late output).
- **A panel command's late output is not in its result.** `command.result` is sent when the command's dispatch
  returns, so it holds only the lines printed until then. Lines printed later (an asynchronous command body, a
  scheduled reply) are written to the server console unchanged, so they appear in the console, the log files
  and the panel's log stream (sensitive commands redacted, as for every console line). That forwarding lasts
  10 minutes after the result; a line printed later still is dropped, with one WARNING naming the command.
- **File and property requests share one worker per connection.** They run in arrival order on one thread, so a
  slow `files.list` delays the next file or property request, never
  heartbeats, acknowledgements or other request types. Requests for pending module changes and, as of 7.12.0,
  scheduled-task requests share this worker too (see
  [Transferring files with the panel](#transferring-files-with-the-panel-712)). More than 64 waiting requests are
  answered `rate_limited`. A switch turned off while a `files.list`, `files.read`, `files.write`, `files.delete`,
  `properties.get` or `properties.update` already waits does not stop that request; the others check their switch, if
  they have one, when their turn comes.
- **Error-report attribution.** `error.report.moduleName` is `null` when no loaded module can be identified.
  Command executors and AOP beans are attributed by their concrete class's JAR (see
  [Error-report ownership and text bounds](#error-report-ownership-and-text-bounds-as-of-650)); an unavailable,
  ambiguous or unmatched source remains unattributed.
- **A panel command's audit line follows the server's fallback language, and a refusal is in `message`.** The console
  audit line reads `[UltiTools] [Remote command] > <command>` in English and `[UltiTools] [远程命令] > <command>`
  in Chinese. New installations use automatic fallback: English on UTC hosts or when the time zone is not one
  of the listed Chinese IDs or aliases. The text of a refused command (for example, a blocklisted one) is the
  `message` of the `command_failed` error reply, not `data.output` of a `command.result`.
- **The command blocklist is read when the request is admitted.** A request is checked against the blocklist at
  admission, before it waits for the server thread, so a reload can race that outer check. The resolved
  command is also checked on the server thread just before dispatch, and a command entering `BaseCommandExecutor`
  checks the current list at execution.
- **`server.power` is acknowledged before it is scheduled.** Its `ok` reply is sent first, and the stop or restart
  is scheduled to begin one second later. If UltiTools starts disabling between the reply and the scheduling, the
  action is dropped with only a FINE log line although the panel saw `ok`. Check the console and send the request
  again if the server is still running.
- An expiry that arrives before any module has registered a handler is consumed and not delivered, so register
  the handler before asking for a link.
- **Some malformed backend answers look like other failures.** A device-login grant that is `200` but unusable (for
  example an invalid `userId` or `serverId`) is logged as a WARNING without values and polling continues, so the
  operator finally sees the device code expire although the backend issued a credential: run `/ulticloud login`
  again and revoke the orphaned credential in the panel. A revoke answered `200` without `revoked: true` is counted
  as revoked. Neither happens with a contract-valid backend.
- **While a logout's revoke is in flight, `status` and `login` still see the server as linked.** The revoke has a
  15-second read timeout after a 10-second connect timeout (25 seconds at most); during it `/ulticloud status`
  shows the link and `/ulticloud login` answers that the server is already linked. Wait for the logout outcome
  line before logging in again.
- **A duplicate setting blocks the entire settings editor for that file.** As of 7.7.2, if a declared setting appears in
  both dotted and nested form, even with equal values, `config.entries` returns `config_invalid` without
  entries or a version. The message identifies the YAML keys and their parent sections within the reply
  limit, without values. Remove one form of each duplicate in the file, then reopen the editor.
  A direct `config.update` that supplies the current file version for another setting in the same
  writable file also returns `config_invalid`. A stale version returns `file_changed` first. Neither request writes the file.
- **Configuration the panel cannot show.** A module setting whose value is outside the contract bounds (text over
  8192 characters, a list over 500 items or an item over 1024 characters, an integer outside the safe-integer
  range) is left out of `config.entries` instead of being truncated, and a module lists at most the contract's
  entry cap. Edit such a setting in the file.
- **A panel edit that names one key twice keeps the last value.** A `config.update` whose `changes` list the same
  key more than once answers every item `ok` and applies them in order, so the file ends with the last value. The
  official panel never sends a key twice; a custom client should send each key once.
- **Map-valued settings are not shown in the panel's configuration view.** `config.entries` lists only settings
  of a type the contract can carry (text, whole number, number, true/false, a list of text, an enum). A setting
  declared as a map, an object, a Bukkit value or any other list is left out and cannot be edited from
  the panel. Edit it in the module's file and run `/ul reload`. As of 7.13.0, `Duration` and `ConfigText` count as text,
  alone and in a list.
- **Configuration values are visible to the panel under the file-read switch, secrets included.** Reading a
  module's configuration through the panel (`config:read`) is governed by `ultipanel.capabilities.file-read`, the
  same switch as reading files, and the values are sent as the file holds them: a password or token kept in a
  module's configuration is shown to whoever can read that server in the panel. The framework does not mask values
  by key name, because a name-based guess is unreliable. Keep `file-read` off on servers whose configuration holds
  secrets you do not want in the panel.
- **An editable root equal to the server root is not listed.** `files.list` with an empty path lists the editable
  roots by their path relative to the server root; the server root itself has no such path and is omitted, although
  requests for paths inside it are still judged normally. Use sub-directories (`plugins`, `logs`) as editable roots.
- **A panel config edit replaces a module's unsaved in-memory change to the same key.** The panel writes the file and
  reloads the module's config entity; the value on disk wins and the module's unsaved
  change to that key is dropped. Modules should save their own changes before an operator edits the same key.

## UltiCloud client replies and panel-command boundaries (as of 6.5.0)

- **Nested framework commands recheck the remote blocklist.** While a synchronous panel dispatch is active,
  `CommandInvocation` checks the invoked label, resolved command name, registered label and every registered alias
  before help, validators or the command body. A listed sibling alias blocks the command's other spellings too:
  listing `ultitools` refuses `ul help`, `ulti help` and `ultitools:ul help`, and the synchronous framework target in
  `execute run ul help` when the operator allows `execute` itself. Matching is case-insensitive and namespace-free.
  This covers synchronous wrappers only when their target enters the framework's command engine.
  The in-body refusal
  of panel-issued `ulticloud login`, `login <code>` and `logout` remains independent of the configurable list.
  A nested refusal is captured as ordinary command output **only when the nested command keeps the panel's sender**: a
  wrapper that re-dispatches as the console or as a player sends the refusal to that sender's chat or to the server
  log instead, and the panel's `command.result` is `ok` with no refusal line. A direct refusal still returns
  `command_blocked`.
- **Bukkit alias matching is symmetric over registered metadata.** Immediately before dispatch and at the synchronous
  nested framework boundary, on the server thread, a blocklist entry matches either the resolved command's name,
  label or aliases, or a command resolved from that entry whose name, label or aliases contains the invoked label.
  Both sides are case-insensitive and namespace-free. A label the server does not know keeps its admission
  decision; it is not refused merely for being unknown. See the wrapper limitations below.
  **Known limitation:** This intentionally favors refusal when names collide across plugins. A command can
  retain a registered alias after another plugin takes over its bare label; blocking the name can refuse
  both commands. An invocation such as `x:foo` is also checked against the owner of bare `foo`, which may
  be a different plugin. The reverse check compares label text, not command identity, so even `<ns>:pl`
  can be refused when `plugins` is listed and its registered metadata includes `pl`.
- **Dispatch failures still get a result after their acknowledgement.** Repository unit fixtures expose
  the escaping-`Error` branches: `PanelDispatchHardeningTest#commandLinkageFailureIsAnsweredWithoutKillingDispatch`
  proves a linkage failure is answered without rethrow, and
  `#commandErrorStillAnswersAfterAckAndRestoresOriginBeforeRethrowing` proves other errors are answered before rethrow.
  A `BaseCommandExecutor` body instead reports its reflected failure as ordinary command output, for example
  `Command execution failed: <message>`. The framework's WARNING header names only the command, but a third-party
  exception's message or stack can include arguments; the echo and action-log target also keep unregistered arguments.
  Do not use these records as a secret-redaction boundary. The panel-origin scope is always restored, and late feedback
  follows the existing console-forwarding rules.
- **An asynchronous teleport has a 25-second reply deadline.** If its future has not completed, `player.action.result`
  reports `internal_error` with `teleport did not complete in time`. This stops waiting, not the teleport: the Bukkit
  operation is not cancelled and may still take effect. Check the player's actual position before retrying. A late
  completion never sends a second result. The deadline uses the existing cloud timer, not a per-request thread.
- **Player-link events held behind a lost create answer.** Closing the connection or receiving an error
  releases held completion ids for redelivery without restarting. Checking a saved receipt and claiming a completion
  are atomic. A held completion or expiry is delivered only after the create future's callbacks have returned;
  cancelling the caller's future cannot prevent transport cleanup. Already-running completion handlers remain
  in flight across reconnects.
- **Module capability versions use only the version core.** Digits in prerelease or build metadata do not fill a
  missing component: `2.0-rc1` and `2.0+build.9` both declare `2.0.0`, not `2.0.1` or `2.0.9`.

### Remote command defaults (as of 6.5.0)

The shipped `ultipanel.commands.blocklist` contains 13 entries, in this order: `op`, `deop`, `stop`,
`restart`, `reload`, `ban-ip`, `pardon-ip`, `whitelist`, `save-off`, `save-all`, **`execute`, `return`, `function`**.
The three entries refuse direct nested-dispatch entry points such as `execute run stop` and `function <pack>:x`
because alias/nested matching has the limits described below. Namespaced forms such as `minecraft:execute` are
refused too, with `command_blocked` and `details.matched: execute`.

**Known limitation:** the first word is what is matched, so `schedule function <pack>:x …` still runs a datapack
function later from the scheduler; `schedule` is not on the shipped list because it is an ordinary operator command.
An operator who wants to refuse it adds `schedule` to `ultipanel.commands.blocklist` (stop, edit, start).

New installs and configurations without this key get the defaults. **An existing operator list is never
extended or rewritten**: existing servers keep their list and must add `execute`, `return` and `function`
themselves if they want these refusals. To allow those commands, stop the server, delete their three lines from
`ultipanel.commands.blocklist` in `plugins/UltiTools/config.yml`, and start it again. Keep the remaining entries;
`[]` disables the entire configurable list. `/ul reload` does not re-read this list.

### Known limitations of panel command hardening

The remote command blocklist is a guard on what the panel command line resolves to, **not a sandbox**. It checks the
outer request and resolved command's registered spellings, plus synchronous nested calls entering
`BaseCommandExecutor`. It does not cover vanilla or Bukkit commands reached through `execute ... run` / `return run`,
`commands.yml` aliases, datapack functions, third-party re-dispatchers, or later-tick paths such as command blocks and
scheduled commands. This includes Bukkit's default `commands.yml` alias `icanhasbukkit`, which runs
`version`. Later work does not inherit the synchronous panel-origin scope. Operators who need those paths
unavailable must restrict panel command access with **`ultipanel.capabilities.commands: false`** in
`plugins/UltiTools/config.yml` (the shipped default); do not grant it to untrusted operators. Blocking wrapper names
such as `execute`, `return` and `function` narrows direct entry points (all three are in the shipped default),
but is not a complete sandbox and does not protect against a malicious installed plugin. Existing operator lists
are unchanged; allowing these wrapper names restores the corresponding nested-dispatch paths.

Vanilla Brigadier redirects such as `tp` / `teleport` are not Bukkit alias metadata and remain a known limitation:
listing one redirect spelling does not guarantee that the other is blocked. List each spelling explicitly, or disable
the panel command capability when that boundary is required.

The blocklist is loaded at server start: stop the server, edit `ultipanel.commands.blocklist`, and start it again.
`/ul reload` does not apply a blocklist edit. Checks use the manager's current in-memory policy, including the recheck
before dispatch; editing a file alone cannot revoke an admitted request. `command_blocked.details.matched` for the
fixed authentication refusal names `ulticloud`, not a configured blocklist entry.

An expiry received before any player-link handler was registered is still consumed; register the handler before
creating links. The router intentionally has one handler per protocol message type.
Large player/world snapshots are capped at 1000/200 entries,
though their counts can be higher; custom framework version strings must fit the protocol's 64-character bound.
A command's synchronous output is returned to its requesting sender, not redacted as a log stream; do not print
another user's secrets in a command reply. As of 7.12.0 the arguments of a registered sensitive command are the
exception (see [Sensitive commands: the output is redacted too](#sensitive-commands-the-output-is-redacted-too-712)).
Outbound values outside the module bridge are assembled by the
framework and are not subjected to an additional global strict-JSON pass.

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

See [Module API floor 700 and plain module loading](#module-api-floor-700-and-plain-module-loading-as-of-700) for admission, duplicate copies and the pending-update upgrade limitation.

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

If you disagree with this policy, or your module or external plugin is affected by an API removed or changed in 7.0 (see the [command](#command-engine-as-of-700), [text](#legacy-text-system-removed-as-of-700),
[GUI](#legacy-chest-pages-and-confirmation-widgets-removed-as-of-700), [item and sound](#native-item-and-sound-apis-as-of-700),
[stored item](#item-descriptions-and-storage-as-of-700), [notification](#notification-service-migration),
[data store](#removed-data-store-overloads-as-of-650), and [security](#class-name-filter-audit-and-no-op-securitypolicy-methods-removed-as-of-700) migrations), please open a
[GitHub issue](https://github.com/UltiKits/UltiTools-Reborn/issues).
