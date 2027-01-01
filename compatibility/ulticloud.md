# UltiCloud and the panel

Part of the [compatibility guide](../COMPATIBILITY.md).

These rules apply to the 7.x client. Some started in 6.4.0 or 6.5.0. Later changes are marked with their version.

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
  (see [Events and panel (7.10)](7.10.md#events-and-panel-710)).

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
| `websocket.SensitiveCommandRegistry`, `UltiTools#getSensitiveCommandRegistry()` | A module or external plugin registers its secret-carrying commands and aliases (`register("login", "l", "register", "reg")`) from its enable hook. Every line, chat message and error report sent to UltiCloud keeps such a command's name and replaces its arguments with `***`. In the local console and log files this applies to the framework's own records of a remote-console command (see [Sensitive commands in the remote console's local records](#sensitive-commands-in-the-remote-consoles-local-records-as-of-640)) and, as of 7.10.0, to the server's `issued server command` line (see [Events and panel (7.10)](7.10.md#events-and-panel-710)). The framework's own registry holds `ulticloud`, whose `login <code>` form carries a re-pair code; matching ignores a leading `/`, a `namespace:` prefix and case, and there is no unregister. A `player.command` event carries only the normalised command name, registered or not. |
| `websocket.CloudPlayerLinks`, `UltiTools#getCloudPlayerLinks()` | The player-link API that replaces the magic-link calls: `create(...)` returns a one-time link valid for 600 seconds; one module-owned `LinkEventHandler` receives completions and expiries on a framework worker thread; the framework persists each result before it answers the gateway, so a completion redelivered after a restart is answered without calling the module again. `getCloudPlayerLinks()` returns `null` only before the framework has enabled. |
| `PanelResponderRegistry#ownerModuleOf(String)`, `#ownerModules()` | Read-only views of responder ownership. |
| `websocket.CloudChannel`, `CloudRequest`, `CloudRequestHandler`, `CloudLimits` | The framework's `@ApiStatus.Internal` request and reply seam. Public only because handlers live in two packages; not for module use, and they may change without notice. |

`PanelResponderRegistry`, `SensitiveCommandRegistry` and `CloudPlayerLinks` are
stable extension points although their package carries `@ApiStatus.Internal`.

### Module responders: result shapes and two source-level changes

A `PanelResponderRegistry` responder may answer any JSON value: an object, an array, a primitive, or no
content. A future that completes with `null` or `JsonNull` is a success with no content, sent as `ok` with
`data: null`. A responder that returns no future, throws, or completes its future
exceptionally still fails the request (`module_error`).

When a result cannot be written as strict JSON, for example because it holds `NaN`, the `module_error` message
is a fixed text that does not name the offending field. Every other `module_error` carries the message of the
innermost exception to the panel, cut to 500 characters, or its class name if it has no message. Do not put
secrets or player data in exception messages.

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
| Commands | `command.execute` answered by `command.ack` before it runs and `command.result` with the output lines the command printed before its dispatch returned (capped, with `truncated`). Lines it prints later, for example from an asynchronous body, are written to the server console and reach the panel through the log stream, not the result. As of 7.12.0 the result can also carry [the colours, hover text and click actions](7.12.md#command-output-with-colours-712). The blocklist applies | `commands` |
| Command completion (as of 7.11.0) | `command.complete`: suggestions for an unfinished command line. The blocklist applies | `commands` |
| Power | `server.power` (stop, restart) answered by `command.ack` and `server.power.result`, sent before the stop begins; `power_disabled` when the switch is off | `power-actions` |
| Structured player actions | `player.action` (kick, game mode, teleport to a player or to coordinates) and its result; `player_not_online`, `world_not_found` | `player-actions` |
| Player list (as of 7.11.0) | `players.search` and `players.get`: everyone who ever played on the server | `monitoring` |
| Player bans (as of 7.11.0) | `bans.list`, `bans.add`, `bans.remove` on the server's own player ban list | `monitoring` (list), `player-bans` (add, remove) |
| World settings (as of 7.11.0) | `world.settings.get`, `world.settings.update`, `world.save` | `monitoring` (get), `world-settings` (update, save) |
| Scheduled tasks (as of 7.12.0) | `schedule.list`, `schedule.save`, `schedule.delete`, `schedule.run` on [the tasks the server runs on a schedule](7.12.md#managing-the-scheduled-tasks-from-the-panel-712) | `monitoring` (list), `schedule` (save, delete, run) |
| Telemetry and snapshot requests | `status` (as of 7.11.0 with [tick times and counts](7.11.md#events-and-panel-711)), `players.snapshot`, `plugins.snapshot` (as of 7.12.0 with [plugin details](7.12.md#events-and-panel-712)), `worlds.snapshot`; `snapshot.request` pushes the requested snapshots, then answers | `monitoring` |
| Server information | `server.info` and its result, as of 7.12.0 ([what it contains](7.12.md#events-and-panel-712)) | `monitoring` |
| Chunk scan (7.12.0) | `server.scan`, answered by `op.progress` while it runs and by `server.scan.result`; see [Events and panel (7.12)](7.12.md#events-and-panel-712) | `monitoring`; `server:scan` is always declared |
| Log stream and events | `log.lines` (sensitive commands redacted), `error.report`, reliable `player.join` and `player.leave`, `player.command` (name only), `outbox.overflow` | `logs`, `player-events`, `ultipanel.logging.error-reporting.enabled` |
| Structured configuration | `config.tree`, `config.entries`, `config.update` over the configuration files of loaded modules; an update writes only the named keys through the write gate and answers `file_changed` when the file's SHA-256 is not the `baseVersion` | `file-read` (read), `file-write` (write) |
| Files with versions | `files.list`, `files.read` (content, `version` = SHA-256 of the raw bytes), `files.write` (requires `baseVersion`, `file_changed` on mismatch), `files.delete` (files only) and, as of 7.11.0, `files.create`, `files.move`, `files.copy`, inside the editable roots | `file-read`, `file-write` (also create, move and copy), `file-delete` |
| File transfers (as of 7.12.0) | `files.download.open`, `files.download.chunk`; `files.upload.open`, `files.upload.chunk`, `files.upload.commit`; `files.transfer.abort`; see [Transferring files with the panel](7.12.md#transferring-files-with-the-panel-712) | `file-read` (download), `file-write` (upload) |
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
| HTTP 401 at the upgrade, or close 4401 (credential revoked or the server deleted) | Reconnecting stops, the local credential and the reliable-delivery state are deleted, and the console says: "UltiCloud rejected this server's credential (it was revoked or is no longer valid). The saved credential was deleted. If you used "Revoke and re-pair" in the panel, run /ulticloud login \<code> with the code it shows; otherwise run /ulticloud login to link this server again." |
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

As of 7.12.0, a [scheduled task](7.12.md#scheduling-712) that starts by itself writes lines too, without a panel request:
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
  (see [Sensitive commands: the output is redacted too](7.12.md#sensitive-commands-the-output-is-redacted-too-712)). Before
  7.12.0 the reply was sent as printed, except when the command throws
  (see [Security and logging (7.9)](7.9.md#security-and-logging-79)).
- A command that is not registered is logged and recorded exactly as received.
- Out of scope: lines other plugins write. A player's own `issued server command` line, written by Paper, is
  redacted on the way to UltiCloud and, as of 7.10.0, locally too
  (see [Events and panel (7.10)](7.10.md#events-and-panel-710)).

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
  [Transferring files with the panel](7.12.md#transferring-files-with-the-panel-712)). More than 64 waiting requests are
  answered `rate_limited`. A switch turned off while a `files.list`, `files.read`, `files.write`, `files.delete`,
  `properties.get` or `properties.update` already waits does not stop that request; the others check their switch, if
  they have one, when their turn comes.
- **Error-report attribution.** `error.report.moduleName` is `null` when no loaded module can be identified.
  Command executors and AOP beans are attributed by their concrete class's JAR (see
  [Error-report ownership and text bounds](behavior.md#error-report-ownership-and-text-bounds-as-of-650)); an unavailable,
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
exception (see [Sensitive commands: the output is redacted too](7.12.md#sensitive-commands-the-output-is-redacted-too-712)).
Outbound values outside the module bridge are assembled by the
framework and are not subjected to an additional global strict-JSON pass.
