# PROJECT: UltiTools-Reborn

> Control card for coding agents working in this repository.
> Scope: **this repository only.** Every number here is a snapshot — verify against `git`, `pom.xml`,
> and the workflow files before relying on it.

## Identity

- **What it is:** `UltiTools-API` — an annotation-driven plugin framework for Minecraft **Paper** servers.
  It ships its own IoC container, ByteBuddy-based AOP, an ORM over MySQL/SQLite/JSON, a declarative reactive
  GUI layer, a module EventBus, and a WebSocket client for remote server management.
- **Maven coordinates:** `com.ultikits:UltiTools-API` — read the current version from `pom.xml`;
  releases are marked by tags on `main`. Produces a shaded JAR via maven-shade-plugin.
- **No Spring.** The IoC container is hand-written (`context/SimpleContainer`); `pom.xml` declares no Spring
  dependency at all. `@Service`, `@Autowired`, `@Configuration` and friends are **this framework's own
  annotations** under `com.ultikits.ultitools.annotations` — importing Spring's will not resolve against the
  published artifact.
- **Three version numbers, all different, all intentional:**

  | Where | Value | Meaning |
  |---|---|---|
  | `pom.xml` `<java.version>` | `25` | `--release 25` bytecode level (class major 69) |
  | CI toolchain + `paper-api` | JDK 25 · Paper `26.3.build.258-stable` | build toolchain and compile-time API |
  | framework `paper-plugin.yml` `api-version` | `26.3` | Paper API level |

  As of `7.0.0`, the pom uses `<release>${java.version}</release>` with Java 25, not
  separate `-source`/`-target` settings. Both building and running the framework require Java 25.
- **Runtime dependency model:** Paper is the only declared server API (`paper-api`, `provided` scope).
  Paper invokes `UltiToolsLoader` to download the coordinates in `src/main/resources/ultitools-libraries.txt`.
  The framework JAR contains only `paper-plugin.yml`; module JARs still use their own `plugin.yml`.
  Materials, sounds and enchantments use Paper's native APIs. The framework JAR bundles no third-party library.
  Plain Spigot is not supported. The 7.0 baseline is Paper 26.3 build 258 on Java 25. Each framework
  version targets one latest Paper version; older servers are not promised compatibility (see `COMPATIBILITY.md`).
- **Downstream:** modules and external plugins declare `com.ultikits:UltiTools-API` at `provided` scope. Bumping
  the version here affects every consumer that hard-codes it rather than inheriting a property.

## Branching Rule

**One long-lived branch. Never commit to it directly.**

- **`main` is the GitHub default and sole integration branch.** Feature pull requests target `main`;
  releases are marked by tags. GitHub closing keywords close issues when those pull requests merge.
- **Before editing, run `git branch --show-current`.** If it returns `main`, branch off first.
- **Enforcement is configured through repository rulesets and branch protection, and it changes.** Do not
  assume a branch is locked just because this file says so — check the live state:

  ```bash
  gh api repos/UltiKits/UltiTools-Reborn/rulesets \
    --jq '.[] | "\(.name)\t\(.enforcement)"'
  gh api repos/UltiKits/UltiTools-Reborn/branches/main/protection \
    --jq '.required_pull_request_reviews'
  ```
- **Branch naming:** `feature/<short-description>`, `fix/<short-description>`, `chore/<short-description>`,
  `docs/<short-description>`.

## Build / Test / Verify

All commands run from the repository root.

| Goal | Command |
|---|---|
| Build shaded JAR | `mvn clean package` → `target/UltiTools-API-<version>.jar` |
| Full verification | `mvn clean verify` — package plus packaged-runtime, dependency and deprecation-registry checks, including the japicmp binary compatibility check against the published baseline set by `japicmp.baseline.version` in `pom.xml` |
| Test | `mvn test` |
| Single test class | `mvn test -Dtest=ClassName` |
| Include isolated tests | `mvn test -DexcludedGroups=` |
| Javadoc | `mvn javadoc:javadoc` → `target/site/apidocs/` |

- `pom.xml` sets `<excludedGroups>isolated</excludedGroups>`, so `@Tag("isolated")` tests are skipped by
  default. That property name is also Surefire's own user property, which is why passing it empty re-enables
  them.
- JaCoCo runs automatically during `mvn test` → `target/site/jacoco/index.html`. Local `mvn test` and
  `mvn verify` do not enforce a coverage floor. CI runs `mvn -B jacoco:check@check` on the combined
  execution data and requires at least 70% line coverage. See [Build verification](compatibility/7.2.md#build-verification)
  in the 7.2 compatibility notes for how to run the same check locally.
- `mvn package` does **not** run `ultitools-maven-plugin`: its POM declaration has no bound executions.
  To request a local server copy, invoke the goal explicitly:
  `mvn package ultitools:install -Dultitools.deploy.folder=/path/to/server/plugins`.
  Without an override, that explicit goal uses `target/deploy/`. **Never hard-code a local path into
  `pom.xml`** — see "Public repository hygiene".

## CI

All jobs run on JDK 25 (temurin). **Workflow files change more often than this card does — read
`.github/workflows/` rather than trusting the table below whenever behaviour surprises you.**

| Workflow | Trigger | What it does |
|---|---|---|
| `maven-ci.yml` | PR, merge queue, push to `main` or `release/**`, reusable workflow | PRs and queue entries always report six required checks. Plain documentation can skip Maven build steps. Release tooling runs for workflow, script, compatibility or POM changes. A main push reuses the latest queue run for the same SHA only when the run and all six jobs succeeded. It fills missing dependency caches on main. Missing or uncertain evidence triggers full verification. |
| `nightly-ci.yml` | Daily at 02:37 UTC or manually on `main` | Runs all six jobs without path filtering, including MySQL and Paper. Failures, open code scanning alerts on main and scan query errors are reported on one open issue. Maintainers close it after investigation. |
| `publish-packages.yml` | `release: [published]` — a published GitHub Release, **not** a tag push | Validates the tag and retained manifest, then publishes the already accepted assets without rebuilding. GitHub Packages uses lowercase `ultitools-api`; the Maven Central job runs only if `PUBLISH_TO_CENTRAL == 'true'`. |
| `snapshot-publish.yml` | `push` to `main`, `workflow_dispatch` on `main` only | Publishes well-formed `-SNAPSHOT` versions to Central only when product paths changed in the full pushed range (or on manual dispatch). Formal versions succeed without publishing; malformed versions fail. |
| `gpg-key-expiry.yml` | monthly `schedule`, `workflow_dispatch`, and pull requests touching its own script | Warns before the Maven Central signing key expires. Uses the public key only. `schedule` fires only for workflows living on the **default** branch. |

The framework opts into `central-publishing-maven-plugin` (server id `ultikits-sonatype`) with
`-Pcentral-publishing` for snapshot deployments, candidate builds, and retained uploads to Central.
Ordinary builds do not load the extension. New flattened publication POMs omit the publisher build
section; the retained-file checks still accept the corresponding legacy POM with only that extension.
The standalone test kit uses its own publication model.

### CI recovery and limitations

- If a product push's SNAPSHOT publication fails (for example, Central returns a server error), later
  documentation-only pushes do not retry it. After resolving the failure, manually dispatch
  `snapshot-publish.yml` on `main` (`gh workflow run snapshot-publish.yml --ref main`). The dispatch
  checks the current `main` version: it publishes only a well-formed `-SNAPSHOT`, never a formal release.
  Do not add a plain concurrency group: replacing pending runs can discard product-change ranges.
- If both Maven cache prefixes miss on a formal version push, `snapshot-publish` can save a cache
  containing only the dependencies for `help:evaluate`. The next SNAPSHOT build tries that job's
  cache before the `test` cache and stops at the first match. If a repository outage then blocks
  a missing dependency, wait for the repository to recover and dispatch the workflow as above.
- Do not force-push `main`; preserve its history and keep branch protection enabled. If the push's
  `before` commit is unreadable, snapshot publication fails closed. Main verification relies on the
  exact queue SHA and runs in full if the queue evidence is missing.
- If a dependency outage breaks `Populate main dependency caches` after a POM change, the merge queue
  has already verified that commit. Once the dependency service recovers, rerun just that job on `main`.
- Queue builds and fallback `main` builds require the repository's Codacy project token (`CODACY_PROJECT_TOKEN`) for coverage upload and fail visibly if it is empty.
  Restore the repository secret before rerunning the failed CI job. Pull requests without a token
  (including Dependabot) skip that upload; fork pull requests never receive the token.
- Maven minor/patch updates remain one monthly Dependabot group. If an incompatible bump blocks the
  group, split it for review then; do not treat the grouping as proof that every bump is compatible.

Releases require an explicit maintainer instruction. `.github/scripts/release.sh --prepare <new-dir>`
checks the checkout and that Maven runs on JDK 25 (`JAVA_HOME` should point to that JDK), builds once
and retains the exact candidate files and manifest without publishing.
After independent acceptance and the maintainer's decision, `--publish-approved <manifest>` requires
`--authority-receipt <file>` and `--uat-receipt <file>` and publishes those retained bytes without
rebuilding. `publish-packages.yml` consumes the attached assets on `release: published`; it does not
compile a replacement artifact. There is no `workflow_dispatch` release workflow.

**Warning: `--prerelease` only labels the GitHub release. It does not prevent permanent Maven Central publication
when Central publishing is enabled. Published coordinates cannot be overwritten or deleted; this is not a dry run.**

Without explicit notes, the script uses the most recent 50 commits since the nearest tag, or
10 commits when no tag exists, and marks the notes when that limit truncates the history.
Use `--notes-file` for complete, curated release notes. Explicit `--notes` and `--notes-file`
content does not receive an automatic truncation notice.

The framework release retains accepted bytes — **get maintainer sign-off before
changing `publish-packages.yml` or `.github/scripts/release.sh`.** Verification-only changes to
`maven-ci.yml` are made routinely.

### Dialog resource packs

`mvn clean package -DskipTests` also generates two deterministic downloads in `target/`.
The runtime uses the same pack builders for the client's SHA-1 checks.

| Release file | Bytes | SHA-1 |
|---|---:|---|
| `ultitools-dialog-panel-3.zip` | 2,097,868 | `b5e680c809b622750a01c8aa710ed96a7cd4919f` |
| `ultitools-dialog-controls-1.zip` | 16,832 | `f9aa8e3216f3b834446e26b261f583e342a8ccb2` |

Preparation checks each ZIP against `META-INF/<filename>.sha256` inside the shaded JAR
and retains both under the framework manifest. Missing, mismatched or unexpected dialog packs
block publication. The release script includes both in the GitHub Release and compares the
downloaded bytes with the retained files. Maven publication keeps its existing attachments.
When pack bytes change, update the asset name, release URL, manifest filenames and pinned tests together.

Before the release exists, smoke-test the formal candidate on a test server using a local
HTTP mirror reachable from the client. Serve only the two retained ZIPs unchanged. Under
`dialog-panel`, leave `mode` and `controls` at `auto` and set `url` and `controls-url` to the
respective direct links without credentials. Use a clean client with no other packs, open a
non-form dialog, reconnect, accept the offers and check both pack IDs and load results.
Restore both URLs to `""` and set `dialog-panel.self-host: false` to use the official GitHub downloads after publication.

## Scope Boundaries

- **Do NOT modify:** `target/` (build output), `.flattened-pom.xml` (generated by flatten-maven-plugin), IDE
  artifacts (`.idea/`, `*.iml`, `.classpath`, `.project`, `.settings/`), generated sources.
- **Do NOT commit:** secrets, `.env*`, `data.json`, local config overrides, OS junk (`.DS_Store`,
  `Thumbs.db`).
- **Leave unrelated dirty entries alone.** Do not stage, restore, stash, or overwrite working-tree changes
  you did not make. Run `git status --porcelain` and check what is actually yours first.

### Credential hazard: `.ultikits/credentials.json`

As of 6.3.0, `<server root>/.ultikits/credentials.json` holds the server UUID and UltiCloud access
and refresh tokens. `utils/CredentialStore` is its sole owner; it migrates the pre-6.3.0
`plugins/UltiTools/data.json` without overwriting a current identity. Never read or commit live
credential files. Both `.ultikits/` and the legacy `data.json` are gitignored.

Before staging anything, verify exclusions using synthetic paths, not the credential contents:

```bash
git ls-files -- .ultikits/credentials.json data.json  # expected: no output
git check-ignore -v .ultikits/credentials.json data.json
```

If an older branch tracks a credential file, stop staging it and remove it from the index before
committing; never publish its contents.

### Public repository hygiene

- No absolute developer paths (`/home/<user>/`, `/Users/<user>/`, `C:\Users\`) in tracked files —
  parameterize them as Maven properties, or write `/path/to/...` in documentation.
- No real server IDs, tokens, or panel identifiers in `config-example.yml` or documentation — use
  `<your-server-id>`-style placeholders.
- CI credentials come from `${{ secrets.* }}` only, and must never be echoed into job logs.
- **Line endings vary by file:** `README.md`, `.gitignore` and `pom.xml` use CRLF, while this card and
  `COMPATIBILITY.md` and `compatibility/` use LF. Check each file and preserve its convention; disable newline translation
  in scripted edits to avoid turning a small correction into a whole-file rewrite.

## Pitfalls

1. **`@Service` must be `com.ultikits.ultitools.annotations.Service`** — not Spring's. There is no Spring on
   the classpath.
2. **`UltiToolsPlugin` is not a Bukkit `Plugin`.** For scheduler tasks use
   `Bukkit.getPluginManager().getPlugin("UltiTools")`; do not cast it to `JavaPlugin`.
3. **`AbstractCommandExecutor` and `CommandManager.registerAll(plugin, packageName)` are removed in 6.3.0.**
   Extend `abstracts.command.BaseCommandExecutor`; as of 7.10.0 overriding `handleHelp(CommandSender)` is
   optional, and the default lists the mappings the sender may use. Use
   `CommandManager.register(plugin, Class)` for explicit registration, or `registerAll(plugin)` for
   commands resolved as `CommandExecutor` beans from the module's container.
4. **Bukkit thread safety.** Anything reaching Bukkit from an async context must go through
   `Bukkit.getScheduler().runTask()`, or Paper's AsyncCatcher rejects it.
5. **AOP uses ByteBuddy subclass proxies only.** `final` classes and methods cannot be proxied.
   Self-invocation, a call a bean makes to its own method (`this.method()`), is intercepted like an
   external call, because the proxy is the bean itself, so an inner `REQUIRES_NEW` call opens its own
   transaction.
6. **Event listeners need the framework's `@EventListener`**, not just Bukkit's `Listener` interface.

## Known verification-tool limitations

These uncommon source forms are outside the supported lexical/name-resolution subset of the build
instruments (see [issue #681](https://github.com/UltiKits/UltiTools-Reborn/issues/681)):

- **Unicode-escaped Java delimiters:** `check-cjk-scope.sh` reads raw source and does not perform Java's
  Unicode-escape translation. Encoding a quote or comment delimiter as a Unicode escape can desynchronize
  its comment state and hide a later CJK comment. Write quotes and comment delimiters literally; do not
  use Unicode escapes to encode Java lexical syntax. A successful gate is not proof for that source form.
- **A declared member type colliding with a class type parameter:** when both share a simple name and a
  deprecated signature uses that name, the deprecation scanner can resolve the parameter instead of the
  member type and refuse registry generation with `No reflected member matched`. Avoid the name collision
  or qualify the member type in the signature. This limitation concerns a member type declared in that
  class; an inherited member type does not supersede the class's own type parameter.
- **Static method/field imports colliding with signature types:** a single static import of a method or
  field can stop the scanner's same-package/on-demand type lookup when a deprecated signature uses the
  same simple name. Registry generation refuses the unmatched signature rather than writing an incorrect
  entry. Qualify the signature type, or remove/rename the colliding import.

## Related Docs

Reading order for an agent starting work here:

1. This `PROJECT.md`
2. `README.md` — module and external plugin quick starts, dependency snippet
3. `pom.xml` — published coordinates, shaded JAR layout, plugin configuration
4. Developer documentation — [dev.ultikits.com](https://dev.ultikits.com)
5. Issues and discussion — [GitHub Issues](https://github.com/UltiKits/UltiTools-Reborn/issues)

## Last Verified

- **Date:** 2026-10-21, against the 6.3.0 source.
- **How:** every claim re-checked against `git`, `pom.xml`, the source descriptor (`plugin.yml` in 6.3.0,
  replaced by `paper-plugin.yml` in 7.0), `.github/workflows/`, and the
  source tree. Nothing was carried over on trust.
- **What this card is for:** the things that do not change — the annotation namespace, the base-class
  traps, the credential hazard, the line-ending convention. Anything that is a snapshot of current state
  (branch divergence, dependency versions, which jobs a workflow happens to have today) belongs in the
  file that owns it, and this card points you at that file instead of copying the number.
- **Next verification due:** after the next release, or whenever `.github/workflows/` changes shape.
