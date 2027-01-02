# UltiTools-API — UAT Checklist

This document is the executable companion to the [feature inventory](../features/README.md): one row per feature stating the
steps to exercise it and the observable truth that proves it works. It is an internal reference
for real-machine verification, not user-facing documentation.

> Batches are dispatched at 60 rows or fewer, and a batch never spans two repositories. There are
one standing exit to `human-uat-pending`: a row needing the pixel layer while the
> real-client harness is not ready. A row needing UltiCloud or panel credentials is run by the
> tester with the UAT account, not handed to the maintainer, and no row in this file uses Layer
> `human`. Beyond that, only a row the per-row triage assigns to the maintainer — because it needs
> the maintainer's own physical device or subjective human judgement, with that reason stated — may
> end `human-uat-pending`. Every other row must reach `pass`, `fail`, or `blocked`.

## Pages

The table rows are on these pages. `../features/` has a page of the same name for each;
a few rows are on a different page there, so search by ID.
The order matters: a row that cites another one as "earlier in this file" means earlier on its page or on
a page above it in this list. `check-uat-checklist.py` reports a page that is missing from the list.

1. [Command engine](command-engine.md): Command engine — 7.0
2. [Administration commands](admin-commands.md): /ul — framework administration; /upm — plugin management; /ulticloud — cloud authentication
3. [UltiCloud connection](cloud-connection.md): UltiCloud connection — panel requests and delivery
4. [Startup and registration](boot-and-registration.md): Boot sequence and listeners; Registration diagnostics
5. [Developer API](developer-api.md): Selection API; External Plugin API; Packaged developer documentation
6. [User interfaces, items and sounds](ui-and-items.md): Chest UI and items; Native sounds
7. [Economy, players and placeholders](economy-and-players.md): Economy; Players and game mail; PlaceholderAPI text
8. [Tasks, beans and module lifecycle](tasks-and-lifecycle.md): Scheduled tasks; Module command and task runtime; Module lifecycle registries; Public bean registry; Bean instantiation extensions
9. [Data storage](storage.md): Data persistence
10. [Configuration files](configuration-files.md): Opt-in module YAML files (6.4.0); Module configuration persistence; Configuration real-server obligations
11. [Language and messages](language.md): Language
12. [Panel and remote access](panel-and-remote.md): Panel capabilities; Live log stream controls; Panel upload and metrics honesty; Remote surface guards
13. [Configuration keys](configuration-keys.md): Configuration
14. [Supplemental checks](supplemental.md): UltiCloud frozen contracts — agent 2.5.1 / catalogue 1.1.0; 7.7.0 panel and cloud runtime; 6.5.0 supplemental acceptance probes

## Conventions

- **Server:** unless a row names another version, run it on the newest version in
  `src/main/resources/tested-paper.properties` with Java 25 and the vanilla client of the same version.
  `ultitools.boot.paper-floor` in [Startup and registration](boot-and-registration.md) runs on every version in that
  file. Rows that name Paper 26.3 were written when it was the only supported version.
  Version-specific historical observations are not evidence that a row passed on this baseline;
  verify each Expected on the handed-over build. The retired diagnostic baseline in [Startup and registration](boot-and-registration.md) is historical only.
- **Columns:** `ID`, `Preconditions`, `Steps`, `Expected`, `Layer`, `Covers`, `Owned by`.
- **`/ul list`:** in Preconditions, Steps and Expected, a module that the output "lists" or "shows" is one with an unindented line
  `<name> <version>`. An indented entry below `Did not start (<n>):` is a module that failed, and does not count as listed.
- **Owned by:** Use `codex` or the fully qualified automated test name (`com.example.FooTest#bar`,
  with the package included). Change `codex` to a test only when that test asserts the same
  Expected as the row. Keep the row when changing its owner. In a manual UAT batch, run the
  `codex` rows; for a test-owned row, record the named test and its result on the candidate
  instead of repeating its steps. A missing, skipped, or failed test is not a pass. The v7.1.0
  ownership migration left rows that require UltiCloud staging with `codex`.

  The three evidence sources are in-process tests (including those using `com.ultikits:ultitools-testkit`),
  automated tests on a real Paper server, and Codex real-machine UAT for behavior that
  automated tests cannot verify. `Owned by` records who provides the evidence; `Layer`
  still describes the observation channel.
- **ID:** cites its feature inventory ID verbatim. A negative case suffixes the checklist ID only,
  as `.neg-<slug>` — a negative case still tests the same feature, so the base ID is unchanged.
  The following existing probe IDs also keep their spelling; each maps to the named feature:
  - `ultitools.ui.date-picker.plain` and `ultitools.ui.date-picker.localized` → `ultitools.ui.date-picker`.
  - `ultitools.ui.item-names.german` → `ultitools.ui.item-names`.
  - `ultitools.ui.item-names.recovery` → `ultitools.ui.item-names`.
  - `ultitools.ui.item-names.offline-cached` → `ultitools.ui.item-names`.
  - `ultitools.ui.item-names.custom-file` → `ultitools.ui.item-names`.
  - `ultitools.config.config.item-names.upgrade` → `ultitools.config.config.item-names.enabled`.
  - `ultitools.runtime.player-cache-quit.listener-reads-entry` → `ultitools.runtime.player-cache-quit`.
  - `ultitools.runtime.player-cache-quit.entry-added-late` → `ultitools.runtime.player-cache-quit`.
  - `ultitools.storage.backend-select.retry-recovers` → `ultitools.storage.backend-select`.
  - `ultitools.storage.backend-select.allowed-fallback` → `ultitools.storage.backend-select`.
  - `ultitools.storage.snapshot-daily.restore` → `ultitools.storage.snapshot-daily`.
  - `ultitools.upm.list.click-buttons` → `ultitools.upm.list`.
  - `ultitools.upm.uninstall.tasks-stop` → `ultitools.upm.uninstall`.
  - `ultitools.upm.uninstall.no-jar` → `ultitools.upm.uninstall`.
  - `ultitools.upm.uninstall.unreadable-entry` → `ultitools.upm.uninstall`.
  - `ultitools.upm.uninstall.deferred` → `ultitools.upm.uninstall`.
  - `ultitools.upm.uninstall.deferred-unrecorded` → `ultitools.upm.uninstall`.
  - `ultitools.upm.uninstall.second-copy` → `ultitools.upm.uninstall`.
  - `ultitools.upm.uninstall.cancels-staged-update` → `ultitools.upm.uninstall`.
  - `ultitools.storage.player-data-unload.refund-at-stop` → `ultitools.storage.player-data-unload.refund`.
  - `ultitools.boot.deferred-removal.unreadable` → `ultitools.boot.deferred-removal`.
  - `ultitools.boot.module-api-invalid-missing` → `ultitools.boot.module-api-invalid-refusal`.
  - `ultitools.boot.module-api-invalid-non-integer` → `ultitools.boot.module-api-invalid-refusal`.
  - `ultitools.config.conversion-skip-reason.multiline` → `ultitools.config.conversion-skip-reason`.
  - `ultitools.config.reload-reports-unloadable-file.recovery` → `ultitools.config.reload-reports-unloadable-file`.
  - `ultitools.placeholder.provide.papi-reload` → `ultitools.placeholder.provide`.
  - `ultitools.placeholder.provide.withdrawn` → `ultitools.placeholder.provide`.
  - `ultitools.cloud.bans.expiry-and-restart` → `ultitools.cloud.bans`.
  - `ultitools.cloud.bans.made-in-game` → `ultitools.cloud.bans`.
  - `ultitools.cloud.module.request.late-external` → `ultitools.cloud.module.request`.
  - `ultitools.cloud.module.request.external-disconnect` → `ultitools.cloud.module.request`.
  - `ultitools.cloud.players-directory.many` → `ultitools.cloud.players-directory`.
  - `ultitools.cloud.players-directory.rename` → `ultitools.cloud.players-directory`.
  - `ultitools.cloud.players-directory.paging` → `ultitools.cloud.players-directory`.
  - `ultitools.cloud.player-link.external` → `ultitools.cloud.player-link`.
  - `ultitools.cloud.player-link.external.redelivery-restart` → `ultitools.cloud.player-link.redelivery-restart`.
  - `ultitools.cloud.player-link.external.redelivery-after-close` → `ultitools.cloud.player-link.redelivery-after-close`.
  - `ultitools.cloud.server-scan.lag` → `ultitools.cloud.server-scan`.
  - `ultitools.cloud.server-scan.counts` → `ultitools.cloud.server-scan`.
  - `ultitools.cloud.server-scan.interrupted` → `ultitools.cloud.server-scan`.
  - `ultitools.external.typed-config.defaults` → `ultitools.external.typed-config`.
  - `ultitools.external.typed-config.invalid` → `ultitools.external.typed-config`.
  - `ultitools.external.typed-config.own-jar` → `ultitools.external.typed-config`.
  - `ultitools.external.typed-config.reload-all` → `ultitools.external.typed-config`.
  - `ultitools.external.typed-config.neg-reload-all-invalid` → `ultitools.external.typed-config`.
  - `ultitools.external.typed-config.reload-api` → `ultitools.external.typed-config`.
  - `ultitools.external.typed-config.neg-reload-api-invalid` → `ultitools.external.typed-config`.
  - `ultitools.external.typed-config.reload-named` → `ultitools.external.typed-config`.
  - `ultitools.external.typed-config.bean-hooks` → `ultitools.external.typed-config`.
  - `ultitools.external.typed-config.bound-scheduled` → `ultitools.external.typed-config`.
  - `ultitools.external.typed-config.bound-cooldown` → `ultitools.external.typed-config`.
  - `ultitools.lifecycle.unload-hook-throws.shutdown` → `ultitools.lifecycle.unload-hook-throws`.
  - `ultitools.runtime.usage-lock-ownership.server-wide` → `ultitools.runtime.usage-lock-ownership`.
  - `ultitools.runtime.usage-lock-ownership.timeout` → `ultitools.runtime.usage-lock-ownership`.
  - `ultitools.config.env-yml` → `ultitools.config.env.api-url`.
  - `ultitools.config.env-yml` → `ultitools.config.env.version`.
  - `ultitools.registration-diagnostics.cmd-executor.composed` → `ultitools.registration-diagnostics.cmd-executor`.
  - `ultitools.docs.packaged-bundle.sources` → `ultitools.docs.packaged-bundle`.
  - `ultitools.language.legacy-folder-notice.path-escaping` → `ultitools.language.legacy-folder-notice`.
  - `ultitools.remote.error-auto-report.without-live-logs` → `ultitools.remote.error-auto-report`.
  - `ultitools.remote.error-auto-report.reconnect` → `ultitools.remote.error-auto-report`.
  - `ultitools.remote.log-stream-wording.retired-batch-keys` → `ultitools.remote.log-stream-wording`.
  - `ultitools.cloud.player-link.external.startup-redelivery` → `ultitools.cloud.player-link.redelivery-restart`.

  Historical 6.5.0 verdict IDs map to these current checklist rows:
  - `ultitools.playercache.save-without-saver.refused` → `ultitools.module.player-cache.neg-missing-saver`.
  - `ultitools.playercache.save-with-saver.called` → `ultitools.module.player-cache`.
  - `ultitools.cloud.command.blocklist-alias-namespaced` → `ultitools.cloud.command.blocklist-alias-registered.neg-namespaced`.
  - `ultitools.cloud.capability.renegotiate-on-reload` → `ultitools.cloud.capability-switch-off.neg-file-write`.
- **Layer**, using the real-client UAT vocabulary:
  `protocol`, `java-client`, `os-input`, `pixel`, `server`, `human`, or `unit` for repository tests.
  Module fixtures must be built for 7.0 and admitted on
  this baseline unless the row explicitly tests rejection. If a required fixture, service or
  observation channel is unavailable, record `blocked`; a substitute does not prove the row.
- **Module fixture handover:** For demo rows, hand over the `examples/demo-module` JAR (`UltiToolsDemo`) with source, size and SHA-256. `UltiToolsDemo` sends its notice title and text to every online player every `reminder.seconds` (default 300) as a scheduled reminder; these lines are not command replies, so exclude them from every reply count and exact-reply check. For `ultitools.boot.missing-required-plugin`, separately hand over `RequiredPluginProbe` with source, size and SHA-256. Missing or unverified fixture facts block the corresponding row.
  For `ultitools.ul.reload.neg-module-failure`, hand over the `Current700.jar` fixture from `ultitools.boot.module-api-current` and a second minimal module, `ReloadAfterDemo.jar`, built by the dispatching session.
  Give the second module a distinct `UltiToolsPlugin` main, descriptor `name: ReloadAfterDemo`, `version: 1.0.0`, `api-version: 700` and `loadAfter: [UltiToolsDemo]`; its `registerSelf()` returns `true`.
  Record source, size, SHA-256 and source head for both controls.
  For the `server` rows `ultitools.ul.list.neg-*` and `ultitools.boot.missing-on-server*`, hand over one JAR for each module the row names, each with a package and a main class of its own; two JARs with the same main class are copies of one module, and the second is not listed.
  The descriptor has `name:` equal to the JAR's name without `.jar`, `version: '1.0'` and `api-version: 700` unless the row says otherwise. The JARs of several rows can be added for one start: `<n>` and `<f>` are then the totals of all rows, and an external plugin that failed to connect adds to `<n>` only.
  Record source, size, SHA-256 and source head for each.
- **Unit regression controls:** `unit` marks repository tests, not real Paper UAT. A green unit row
  cannot discharge a `server` obligation; every configuration real-server obligation has its own row.
- **Delegated-authorization UltiCloud rows (D-27b, corrected by Phase 15 D-01, rewritten for protocol v2 in
  6.3.1):** a row whose Steps can only be exercised through an authenticated UltiCloud panel session carries the
  fixed Preconditions phrase `an authorized UltiCloud session under the maintainer's delegated authorization`
  (appended to, not replacing, the row's own preconditions) and Layer `server`. The maintainer delegates that
  authorization to the dispatching agent, which acts through the **staging test account** of the backend staging
  stack described below — never through the maintainer's own UltiCloud account, which no row logs in to, links or
  uses. A row whose Preconditions begin with the marker `` Env: `staging` `` (below) meets this convention through
  that marker and does not repeat the phrase. A row blocked because the staging stack or its test account is not
  available records that as its dispatch-time `blocked` status in the canonical verdict file, not as a property of
  this checklist's Layer column.
- **UltiCloud protocol v2 rows (agent contract 2.5.1; catalogue contract 1.1.0).** Every row of `## /ulticloud — cloud authentication` and
  `## UltiCloud connection — panel requests and delivery`, and every other row that reaches UltiCloud or its stub
  (the `/upm` stub rows, panel capabilities, live log probes, metrics, remote surface guards and panel configuration probes),
  configuration rows that edit a file through the panel), begins its Preconditions with exactly one environment
  marker, and a row never mixes two environments. Each row also assumes `language: en` in
  `plugins/UltiTools/config.yml` unless it says otherwise. The authority for which rows are such rows is the
  `CHECKLIST_IDS` list of `UltiTools-API`’s `UltiCloudUatRowsTest`. The explicitly labelled unit and static controls do not use a server.
  - `` Env: `staging` `` — the backend staging stack (`https://api-staging.ultikits.com`, its gateway
    `wss://api-staging.ultikits.com/v1/agent` and its panel) and the **staging server root**, a Paper server
    running the staging build (handover item 1). Before scheduling, the coordinator confirms that staging accepts the handed-over agent and that the required fixtures and operations are available. The account is the **staging test account** the backend
    session provides for the run (its name starts with `uc-uat-`), never the maintainer's own account. Only rows
    that link a server through `/ulticloud login` require the name `uc-uat-<run id>` on the confirmation page.
    A server already linked through `--cloud-creds` keeps its pool name and meets this convention through
    the `uc-uat-` staging test account. Panel-side requests are sent by the backend
    session with its staging operations tool,
    `node scripts/staging-ops.mjs realtime <method> --server <server ID> --input '<JSON>'`. The historical handover used ulticloud commit `0b63cba` (branches
    `feature/p07-14` and `feature/p07-uat-triggers`); this records provenance, not a claim that 7.0 staging uses that head. Use the backend-confirmed staging operations checkout,
    with its staging ops token, which stays with that session — it is never copied into the
    run directory, a prompt, a log or a verdict file — and the run schedules its staging window with that session
    first. `<method>` is a Realtime RPC name of the tool's allow-list (`REALTIME_METHODS` in
    `scripts/staging-ops.mjs`), never a protocol frame type; the tool refuses any other name before it sends
    anything. The tool prints the response's `data`, which for `realtime` is
    `{"method":…,"serverId":…,"result":…}`, `result` being the RPC's return value
    (`apps/api/staging/ops/actions.ts`, `callRealtime`). A row names the method, its `--input` and the field of
    `result` it reads. In an input, `<C1>`, `<C2>`, … are fresh ULIDs (26 Crockford base-32 characters) the backend
    session generates, one per request, and `<RB>` is `{"kind":"system","label":"uc-uat-<run id>"}`. The RPCs that
    send to the plugin answer before the plugin does (`apps/realtime/src/rpc/contract.ts` at that commit):
    `enqueueCommand` and `requestPower` return `{"ok":true,"entry":{…}}` with the entry's `status` `delivered`, and
    the plugin's result is read afterwards with `listCommands` `{"limit":10}`, in the item whose `commandId` is the
    request's: its `status` becomes `succeeded` when the plugin's result is `ok` and `failed` otherwise, and its
    `output` is the plugin's `data.output` lines on success and `[]` on failure (`apps/realtime/src/hub/commands.ts`,
    `toEntry`), so a staging row observes only a command's success and its output lines. `requestOp` returns
    `{"ok":true,"opId":"<ULID>"}`, and the plugin's result is read with `getOp` `{"opId":"<that ULID>"}`, repeated
    while its `state` is `pending` (at most 30 seconds): `state` is then `succeeded`, `partial` or `failed`, `result`
    the plugin's data as the gateway maps it, and `error` the plugin's `{code, message}` on failure
    (`apps/realtime/src/hub/requests.ts`, `toLedger`). `requestModule` waits for the plugin and returns
    `{"ok":true,"outcome":…}`, the plugin's `module.response` payload unchanged. Gateway-side behaviour (the 10-minute expiry of queued
    commands, the 24-hour redelivery cap, a gateway-side `power_disabled`) is verified by the backend's own gateway
    tests, not by these rows.
  - `` Env: `stub` `` — the local stub gateway and catalogue (plan 22-19) and the **stub server root**, a second
    Paper server running the stub build (handover item 2). The stub server root never talks to staging. A server
    linked to staging uses the stub only when a row explicitly overrides its local module catalogue.
    Start the stub from a checkout of the handed-over commit, wrapping the
    Maven call in the machine's shared build lock: first
    `mvn -B -q -DskipTests test-compile dependency:build-classpath -Dmdep.outputFile=target/stub.classpath -Dmdep.includeScope=test` using the Java 25 toolchain,
    then
    `java -cp "target/test-classes:target/classes:$(cat target/stub.classpath)" com.ultikits.ultitools.stub.UltiCloudStub --http-port 18080 --admin-port 18081 --access-log <run dir>/stub-access.log`.
    It prints `UltiCloudStub http  listening on 127.0.0.1:18080 …`, `UltiCloudStub admin listening on
    127.0.0.1:18081 …` and the access-log path; both ports bind 127.0.0.1 only. Stop it with `kill <pid>`
    (SIGTERM; a background job ignores Ctrl-C), which writes `STUB stopped` to the access log. The stub uses `ContractFixtures.ROOT` (agent 2.5.1) even if its help banner says 2.1.0. The admin API
    takes JSON bodies on `http://127.0.0.1:18081`, except `POST /_stub/catalogue/jar/demo`, which takes the raw
    JAR and logs its byte count instead of its contents. Every POST writes one `ADMIN` line with its status.
    `GET /_stub` lists the endpoints; `POST /_stub/send` with `{"type":…,"payload":…}` (and
    optionally `"id"` or `"replyTo"`) sends one gateway-to-plugin frame built from its vendored fixture with the
    given payload keys replacing the fixture's, schema-checked first (an invalid frame is answered 400 and not
    sent; a missing `replyTo` names the newest request it answers); `GET /_stub/frames?type=<type>` returns the
    recorded frames the plugin sent (`&direction=out` the stub's own, `&direction=all` both); `GET /_stub/status` names the
    live connection and the credential fingerprints. A row names every other endpoint and body it posts. An
    access-log line reads `<ISO-8601 UTC instant> <CATEGORY> <text>`, with the categories `STUB`, `HTTP`,
    `HTTP-RESPONSE`, `V1`, `TCP-RESET`, `REST-VALID`, `REST-INVALID`, `UPGRADE`, `WS-OPEN`, `WS-IN`, `WS-OUT`,
    `WS-INVALID`, `WS-NOTE`, `WS-CLOSED`, `WS-ERROR`, `CREDENTIAL` and `ADMIN`; a credential appears only as
    `ucs_***#<first 8 hex of its SHA-256>`. The stub server root links to the stub with `/ulticloud login` from
    the console: the stub answers the first poll `authorization_pending` and approves at the second, so within about 15 seconds the console
    shows `UltiCloud: this server is now linked as <name> (server ID <ULID>).` and `UltiCloud: connected.`.
    “Linked to the stub” in a row means that has happened and `GET /_stub/status` shows one live connection;
    "connected" means `/ulticloud status` reads `Connection: connected`.
  - `` Env: `server` `` — no UltiCloud at all: the staging server root or the stub server root, used only through
    its console and its files; the row needs no network.
- **Handover items for the UltiCloud protocol v2 rows.** Each item is handed over with its path, version, byte
  size, SHA-256 and source commit; the SHA-256 is taken from a clean build after the final commit, and the
  executor fails closed on a mismatch.
  1. **Staging build** — the framework JAR built with `-Dultitools.api.url=https://api-staging.ultikits.com`; verify the filtered `env.yml` in that JAR contains that `api-url` before start (`pom.xml:41-42,620-625`; `src/main/resources/env.yml:3`).
  2. **Stub build** — the framework JAR of the same commit built with `-Dultitools.api.url=http://127.0.0.1:18080`;
     a separate JAR with its own SHA-256, never the staging build relabelled. Verify its filtered `env.yml` contains `api-url: "http://127.0.0.1:18080"` before start.
  3. **Retired** — no checklist row uses this handover item. The number is reserved.
  4. **LegacyNotice** — the unchanged third-party module JAR `LegacyNotice-1.0.0.jar` compiled against the released `com.ultikits:UltiTools-API:6.5.0` from Maven Central. Record the resolved framework JAR's SHA-256 and the module's source, size, SHA-256, descriptor name and declared integer API level. The pinned descriptor declares `name: LegacyNotice` and `api-version: 650`, a level accepted by 6.5.0 and below 700 (`ModuleApiLevels#MIN_INSTALLABLE_API_LEVEL` at `v6.5.0`: 630). Block the legacy refusal row until verified; never repackage or retag the JAR.
  5. **UAT probe module** — a test module built against this framework by the dispatching session (not part of
     this repository). Until it is in the handover, the rows that name it are `blocked`, not run. It has the
     identify-string `uatprobe`, `plugin.yml` `version: 1.0.0` and `api-version: 700`, and its enable hook:
     registers a panel responder under `uatprobe.echo` that answers the JSON object `{"echo": <params.text>}`
     (so its `hello` declares `modules:uatprobe@1.0.0`); registers the command name `uatsecret` with
     `UltiTools#getSensitiveCommandRegistry()`; registers a `@ConfigEntity("config/uatprobe.yml")` entity with two `@ConfigEntry` fields,
     the boolean `flag` and the string `label`, whose shipped file is the three lines `# uat probe settings`,
     `flag: false` and `label: probe`. Its
     commands, for any sender with no permission and no `requireOp`: `/uatsecret <text>` replies `uatsecret ok`;
     `/uatsecret fail <text>` throws `IllegalStateException` with the message
     `uatprobe failure on /uatsecret fail <text>`; `/uatprobe late` sends `uatprobe sync line` to its sender
     inside the command body and `uatprobe late line` to the same sender 40 ticks later; `/uatprobe late-secret`
     does the same with the later line `/uatsecret late-hunter2`; `/uatprobe console-only` replies
     `uatprobe console ok` when its sender is a `ConsoleCommandSender` and `uatprobe: run this command in the
     server console` to any other sender.
  6. **Credential relay** — a read-only helper supplied with the build by the dispatching session; given the server root, `<ID>` and the run id, it reports facts about `<server root>/.ultikits/credentials.json` as key names, JSON types and boolean check results only, never secret values or credential contents, and never modifies the file. For `cloud_credential.userId` it prints exactly `cloud_credential.userId.json_type: <type>` only when that key exists, where `<type>` is its JSON (RFC 8259) type name: one of `number`, `string`, `boolean`, `null`, `object`, `array` (not a host-language type such as `int` or `float`).
  7. **UatLinkReceipts fixture** — a test module built by the dispatching session against the released
     UltiTools-API 7.0.0 (not part of this repository), handed over with its source, byte size and SHA-256. Until it
     is in the handover, the rows that name it are `blocked`, not run. Its `plugin.yml` has `name: UatLinkReceipts`,
     `version: '1.0.0'` and `api-version: 700`, and its console lines carry the prefix `[UatLinkReceipts]`. On
     enable it sets itself as the player-link handler (`UltiTools#getCloudPlayerLinks()`,
     `CloudPlayerLinks#setHandler`) and prints `uatlink handler registered; journal <path>`; on unload it removes the
     handler. For every completion delivered to it, it appends the line `completion <completion id> link=<link id>` to
     `plugins/UltiTools/pluginConfig/UatLinkReceipts/link-journal.log` (kept across restarts), prints the same line
     and answers `NOT_REQUESTED`; it looks up no player, creates no account and touches no login state or credential,
     and no class in it references `GameAccountResult.CREATED` (checked at build time with `javap -c -p`). An expiry
     only prints `expiry link=<link id> reason=<reason>`. Its console-only commands: `uatlink create <uuid> <name>`
     requests a link with `GameAuth.none()` and only `WEB_REGISTRATION` offered, and `uatlink createlinked <uuid> <name>`
     requests a link with `GameAuth.none()` and only `LINKED_WEB_ACCOUNT` offered (a proof that does not need the player
     on this server); each then prints `uatlink link <URL> expires <instant>` or `uatlink create failed: <Failure>`.
     The stub rows answer `uatlink createlinked` and send completions with the proof `linked_web_account`, so the
     request, the `acceptedProofs` of the stub's reply and the completion's `proof` agree; `uatlink release` removes its handler,
     after which the framework answers completions as if no handler were registered (`CloudPlayerLinks#removeHandler`),
     and prints `uatlink handler removed`. Used by `ultitools.cloud.player-link`, `.redelivery-restart` and
     `.redelivery-after-close`. The probe that `ultitools.cloud.command.body-linkage-error` and
     `ultitools.cloud.hello.prerelease-module-version` use also registers the console command `uatlink`, so the two
     must not be installed on the same server: a row that uses one must not have the other installed.
     For `ultitools.cloud.player-link.reply-after-reconnect`, hand over a variant with two extra console commands:
     `uatlink hold-next` parks the worker inside the next `onCompleted` after writing its journal line and printing
     `uatlink worker waiting`. The wait is bounded to 60 seconds; returning an incomplete future does not hold the
     worker. `uatlink resume-worker` releases the wait, after which the callback prints `uatlink worker resumed`
     and returns its normal result. On timeout it prints `uatlink worker timed out` instead. The existing
     `uatlink release` removes the handler but does not release the wait.
  8. **UatExternalLinkReceipts fixture** — a separate Bukkit `JavaPlugin` JAR built against the framework
     under test, handed over with the source, byte size and SHA-256. It goes in `plugins/`, with a
     `plugin.yml` that declares `name: UatExternalLinkReceipts`, `depend: [UltiTools]` and the target Paper
     API version. Do not load item 7 or the probe module that also declares `uatlink`. On enable it calls
     `UltiToolsAPI.connect(this)` before registering the handler with the `JavaPlugin` overload; on disable
     it calls `UltiToolsAPI.disconnect(this)`. Reuse item 7's command, output and no-account-work contract,
     using `create(this, ...)` and `removeHandler(this)`, prefix `[UatExternalLinkReceipts]`, and the durable
     journal `plugins/UatExternalLinkReceipts/link-journal.log`. Add a console-only `uatlink disconnect`
     command that calls `UltiToolsAPI.disconnect(this)`, does **not** explicitly remove the handler or
     disable the plugin, and prints `uatlink disconnected` after disconnect returns. The fixture command
     is declared in Bukkit's `plugin.yml`, so it remains registered after disconnect. Block these rows
     until this fixture has been handed over.
  9. **Scheduled task file** — written by the executor, no handover needed. "The task file with `<actions>` at `<T>`"
     means: with the server stopped, write this one line to `<server root>/.ultikits/schedule.json` (create the
     directory if it is missing):
     `{"version":1,"revision":7,"tasks":[{"id":"0b9f3c1e-8a55-4d2e-9d63-0c8d8f4d1c11","name":"Nightly","enabled":true,"when":{"kind":"weekly","days":[1,2,3,4,5,6,7],"time":"<T>"},"onlyWhenEmpty":false,"actions":[<actions>],"anchor":0,"lastRun":null}]}`.
     `<T>` is `HH:MM` in the server's time zone. `COUNT` is the action
     `{"kind":"command","command":"scoreboard players add #uat uat 1"}`, `RESTART <n>` is
     `{"kind":"restart","warnMinutes":<n>}`. "The counter is ready" means that `/scoreboard objectives add uat dummy` and
     `/scoreboard players set #uat uat 0` ran in the console before the server was stopped;
     `/scoreboard players get #uat uat` reads the counter. "A working restart script" means that `settings.restart-script`
     in `spigot.yml` names an existing script in the server root that starts this same server again. Where something else
     starts the server whenever it stops, the script must not start a second one: it only adds a line to a file, and that
     line is what tells a restart from a stop.
- **Catalogue rows without an environment marker.** A `/upm` row without an `Env:` marker that reads the
  catalogue uses the catalogue at the handed-over build's `api-url`, through the protocol v2 routes `/v1/catalogue/…`
  only (`ultitools.upm.update-check.v2`). Use the staging build (handover item 1) and the
  staging catalogue (`https://api-staging.ultikits.com/v1/catalogue/`). Catalogue requests carry no credential, so
  these rows need no linked server; before the window the backend session confirms that the catalogue holds the
  modules and versions each row's Preconditions name, and a row whose catalogue state cannot be arranged is
  `blocked`, not run. The API level these rows quote is this build's, written `L`. Ignore `-SNAPSHOT`: before 7.10.0
  it is the version without its dots (`7.0.0-SNAPSHOT` → 700); from 7.10.0 on it is major × 10000 + minor × 100 + patch
  (`7.10.0` → 71000). The build accepts modules that declare `api-version`
  700 to L (`ModuleApiLevels#MIN_INSTALLABLE_API_LEVEL` and `#frameworkLevel`). Substitute L in Preconditions, Steps and Expected before
  running a row.
- **Expected** must name an observable truth — an exact chat line, a log line, a database row,
  an inventory slot — and never the words "it works".
- **Covers** back-references a Phase 9 GUI-excluded class name; left blank when no such class
  applies.
- A row whose Preconditions name a prior row must appear after that row in file order — asserted
  mechanically: for every row, every checklist ID cited in its Preconditions cell must be
  earlier on the same page, or on a page above it in the page list (sweep class 8, D-27a).
- **Config-per-file rule (D-06):** one checklist row per `@ConfigEntity`-annotated class or per
  shipped yml file, never one row per key. This is the one deliberate exception to the "ID cites
  its feature inventory ID verbatim" rule above: a config-per-file row (ID suffixed `-yml`, e.g.
  `ultitools.config.config-yml`) aggregates every per-key `ultitools.config.<file-stem>.*` row for
  that file rather than citing a single one of them — there is no single per-key ID to cite when
  the row's job is exercising the whole file at once. A build-time (Maven-filtered) property —
  one resolved by Maven resource filtering at package time, such as `env.yml`'s `api-url` — is
  exercised by the build that produced the handed-over jar, not by editing the shipped file after
  the fact; such a row must state which build property it proves, and its Preconditions must
  state that the file it reads comes from a fresh, unmodified extraction of that build's jar at
  the property's shipped default, not a hand-edited copy.
- **Language for literal output.** A fresh 7.0 installation ships both `language` and `fallback-language`
  as `auto`. For literal English output (including rows requiring English replies or English framework
  messages), set `language: en` and `fallback-language: auto` in `plugins/UltiTools/config.yml` before boot
  (or use a full `/ul reload` where the row allows it). `language: en` forces English for localized player replies; with `language: auto`,
  these use the player's client locale where supported and fall back when needed. Localized console replies
  and framework log messages rendered with the server fallback use `fallback-language`: an explicit locale
  takes precedence; `auto` inherits a concrete `language` or, when neither setting specifies a locale, uses
  the server time zone (Chinese in the recognized Chinese zones, English otherwise). A row that tests another
  locale or the unedited default follows its own settings instead. Unless a row says otherwise, compare the
  literal payload character for character, ignoring Paper timestamps, log levels and the Paper plugin-logger prefix.
