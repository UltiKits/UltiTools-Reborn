# CI and release notes for maintainers

The workflow files in [`.github/workflows`](../workflows) are authoritative. This page explains what they do
not say: how to recover from failures, how releases work and how tests are divided.

## CI recovery and limitations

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
  `before` commit is unreadable, snapshot publication fails closed. A push to `main` reuses the merge queue
  run for the same commit only if that run and its six required jobs succeeded; otherwise it verifies in
  full.
- Each `maven-ci.yml` job that restores a Maven cache then removes the `_remote.repositories` files of third-party
  artifacts. Otherwise Maven contacts Central again for cached files that were first downloaded through another
  repository, and a brief outage fails the build. This runs after every restore, so it also covers older caches.
  Checks that prove where a published artifact came from use a fresh repository and must not do this.
  `snapshot-publish.yml` does not do this: its own cache caused no such requests in the runs checked, so only a run
  that falls back to the `test` cache may contact Central again.
  Known limitation: if a PR removes or misspells a repository in a POM, CI can still pass with files from an older
  cache. The weekly `random-order-tests.yml` uses no cache and finds such an error in the root POM only.
- If a dependency outage breaks `Populate main dependency caches` after a POM change, the merge queue
  has already verified that commit. Once the dependency service recovers, rerun just that job on `main`.
- Queue builds and fallback `main` builds require the repository's Codacy project token (`CODACY_PROJECT_TOKEN`) for coverage upload and fail visibly if it is empty.
  Restore the repository secret before rerunning the failed CI job. Pull requests without a token
  (including Dependabot) skip that upload; fork pull requests never receive the token.
- Maven minor/patch updates remain one monthly Dependabot group. If an incompatible bump blocks the
  group, split it for review then; do not treat the grouping as proof that every bump is compatible.
- `nightly-ci.yml` runs every `maven-ci.yml` job without path filtering. It reports failures, open code
  scanning alerts on `main` and scan query errors on one open issue. Close the issue after investigating it.
- `schedule` triggers fire only for workflow files on the default branch. This includes the monthly warning in
  `gpg-key-expiry.yml` before the Maven Central signing key expires.

## Releases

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

`publish-packages.yml` starts when a GitHub Release is published, not when a tag is pushed. Maven Central is
skipped unless the repository variable `PUBLISH_TO_CENTRAL` is `true`. GitHub Packages uses the lowercase
artifact ID `ultitools-api`.

After GitHub Packages, `publish-hangar` uploads the same framework JAR to [Hangar](https://hangar.papermc.io) with
[`hangar_upload.py`](hangar_upload.py). The supported Paper versions are the ones in `tested-paper.properties` inside
the JAR, and the changelog is the text of the GitHub release. It needs the repository secret `HANGAR_API_TOKEN`, a
Hangar API key that may create versions, and the repository variable `HANGAR_PROJECT`, the name of the project
in its URL. The project needs the channel `Release`. Without the secret or the variable, and for a prerelease,
the job prints one line and succeeds. A rerun finds the version on Hangar and uploads nothing; a different file under
the same version fails the job. A failure here changes nothing that is already published.

Preparation also builds `examples/demo-module` against the candidate and retains the JAR as
`demo-module-<version>.jar` under the framework manifest. It is attached to the GitHub release and checked
like the other files there. It is not sent to a Maven repository or to Hangar.

The `central-publishing` Maven profile loads the publisher extension (server ID `ultikits-sonatype`) for
snapshots, candidate builds and uploads to Central. Ordinary builds do not load it. Flattened publication POMs omit
the publisher build section; the retained-file checks still accept an older POM that contains only that
extension. The test kit has its own publication model.

Get maintainer sign-off before changing `publish-packages.yml` or `release.sh`.

## Dialog resource packs

`mvn clean package -DskipTests` also generates two resource pack ZIPs in `target/`. The same source always
gives the same bytes. The runtime uses the same pack builders for the client's SHA-1 checks. The file names are in
`DIALOG_PACKS` in [`release_artifacts.py`](release_artifacts.py); `PanelTest` and `ControlDeliveryTest` pin the SHA-1 values.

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

## Compatibility pages

When you add, rename, remove or reorder a `##` heading in `compatibility/X.Y.md`, update the matching list in
[`section-order.json`](../../compatibility/section-order.json) in the same commit. A new page also needs a
row in the table in [COMPATIBILITY.md](../../COMPATIBILITY.md#notes-by-version-and-topic). CI allows a new
`X.Y.0-SNAPSHOT` to start without the page and the list.

## Test distribution

Each JUnit worker selects compiled top-level classes by Surefire's default file
patterns and asks JUnit to discover them explicitly. A discovery error stops the
worker before it writes the inventory. Worker 1 starts with a 35-second allowance
for packaging, japicmp and root integration tests. Only this worker can save the
shared test cache during verification. Worker 2 checks discovery with a missing
dependency, runs the isolated tag in a fresh JVM and checks CJK scope.
The aggregate compiles only production classes, checks regular and isolated
Surefire XML against the inventory and applies the existing coverage check to
all JaCoCo sessions.

Three more workers (`oldest-1` to `oldest-3`) run the same unit tests with Java 21
against the oldest supported Paper (`mvn -Pminimum-paper test`). The same aggregate
requires them and checks their reports, but their coverage does not count.

The `Test kit build` job also runs `check_paper_api.py`. It reads the compiled framework and checks
that the API of every version in `tested-paper.properties`, and of the 26.4.1 beta, has the classes,
methods and fields the framework uses. It does not see reflection or server behavior; the server tests
cover those. If it fails, each line names what is missing and the framework class that uses it. Use
something that every version has, or look it up at run time in `com.ultikits.ultitools.compat` with a
fallback, and run the script again after `mvn compile`. Its downloads are in the Maven cache of that job.

To update the 100 slowest classes, unpack a complete `test-results` artifact and run
`python3 -I .github/scripts/ci_shards.py refresh path/to/unpacked/test-results`
from the repository root. Review the changes to `unit-times.json`. Other classes
use the mean of the remaining durations. Removed names have no effect. Stale times
can change the balance but cannot add or remove a suite.

Paper workers 1 and 2 divide Failsafe executions from the test kit POM on the newest
supported server, workers 3 to 5 on the oldest one, where every start takes longer.
Workers 1 and 3 also run demo verification, and worker 1 the listener probe. The remaining
workers share the servers that get no full run, start three at a time and run the demo
test and `SmokeServerIT` on each: the supported versions between the oldest and the newest
in `tested-paper.properties`, and the builds pinned in `.github/smoke-servers.properties`.
All workers restore the same cache with every one of these servers. When the list changed,
worker 1 fetches them all and saves it, so an ordinary pull request downloads no server.
If a server cannot be downloaded, worker 1 fails: run it again, and if its site has
removed the build, pin another one in `.github/smoke-servers.properties`. Minecraft 1.21
servers run on Java 21. A worker fails if a server log names another Minecraft version or
Java, and the aggregate fails if a listed server has no report. A newly supported version
between the oldest and the newest gets only this short test, and the servers always come
from these two files: do not add a job for each version. If a worker becomes too slow,
raise `WORKERS` in `ci_servers.py`, or `NEWEST` or `OLDEST` in `ci_shards.py` for the full
runs, and add one more copy of the Paper job to `maven-ci.yml`. The aggregate checks
execution directories as well as class names because two runs share a test class. Only
suite identifiers and counts leave the workers. Python workers split discovered tests by
module to keep fixtures together and report the individual test IDs actually run. Each
aggregate checks every worker result, even on the documentation fast path.

The normal workflow defines 23 jobs. After queue classification, at most 18
workers run together. Each aggregate replaces at least two finished workers.
Two PRs need more than the 20 slots of the organization, so some jobs wait.
Release preparation still uses a single full Maven verification.
