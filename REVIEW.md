# Review guide

This file tells reviewers of UltiTools-API pull requests what to report, what not to report,
and which questions are already settled. It applies to human and automated reviewers alike.
Project rules for contributors are in [CONTRIBUTING.md](CONTRIBUTING.md); the compatibility
contract is in [COMPATIBILITY.md](COMPATIBILITY.md).

## What P1 / P2 / P3 mean here

- **P1** — correctness or security is broken: wrong results, data or item loss, a crash, a
  permission or credential boundary that no longer holds.
- **P2** — a real defect with a concrete trigger, where the trigger falls inside the threat model
  stated in the PR body (the **Threat model** section of the PR template).
- **Out of scope** — a real defect, with the same evidence as a P2, whose trigger lies outside
  that threat model. Report it marked `out of scope`. It does not block the PR and does not count
  toward the P3 limit.
- **P3** — minor: wording, naming, a missing test for an already-correct path. Report **at most 5**
  P3 findings per review; keep the most useful ones.

Evidence rules:

- Every P1 and P2 needs evidence: a trigger path down to `file:line`, or a concrete input that
  could be written as a failing test. Do not infer behaviour from names; read the code.
- A finding you can only phrase as "might" or "theoretically" is P3.
- Exception: for changes touching money, authentication or credentials, or concurrency, you may
  report an unproven P2. Mark it `unverified` and say what would confirm it.
- Mark defects that existed before this PR as **pre-existing**, separately from the PR's own
  findings. They do not block the PR.

## Do not report

- Anything CI already checks. See [`.github/workflows`](.github/workflows): the `mvn -B clean verify`
  build and tests (including JaCoCo coverage and the japicmp binary-compatibility gate), the real
  MySQL comparison contracts, the no-CJK comment and Javadoc gate (`check-cjk-scope.sh`), the UAT
  checklist table check, the test kit version check, and the PR spec check of the PR body.
  Random-order unit tests run weekly after merge, not on the PR, so an order-dependent test added
  by a PR is still worth reporting.
- Generated files, such as `compatibility/DEPRECATIONS.md` (regenerated on every `mvn verify`) and
  the recorded contract files under `src/test/resources/ulticloud-contract/`.
- A case that `COMPATIBILITY.md` or a page under `compatibility/` already lists as a known limitation, a documentation-only note, or
  author guidance, unless the PR changes that behaviour or makes the limitation worse.
- A case listed under **Settled precedents** below, on the same terms.

## Always check

- **Public API changes.** japicmp fails `mvn verify` on a binary-incompatible change to a public or
  protected member of `com.ultikits.ultitools`. The comment on the japicmp plugin in `pom.xml`
  lists the cases in which an exclude is legitimate; a removal must also be eligible under
  [When a public API becomes eligible for removal](COMPATIBILITY.md#when-a-public-api-becomes-eligible-for-removal).
  The gate breaks only on binary incompatibility, so check source-incompatible changes by reading.
  A behaviour change third-party developers must act on needs an entry in
  `compatibility/X.Y.md`, the page of the current minor version.
- **Both kinds of consumer.** The framework serves module authors (`UltiToolsPlugin`) and external
  plugin developers (`JavaPlugin` + `UltiToolsAPI.connect(this)`); see [CONTRIBUTING.md](CONTRIBUTING.md).
  A change, its documentation and its error messages must work for both, or say which one they cover.
- **Design-first rule.** A new feature or public API in any part of the framework, including the
  test kit, needs an issue labelled `design:accepted`, named in the PR's **Accepted issue**
  section. Only the project owner is exempt. A large feature must also come from a long-term
  contributor the owner has invited ([CONTRIBUTING.md](CONTRIBUTING.md#design-first-for-core-additions)).
- **Threat model.** The PR body states what the change protects against. Check that the stated
  model matches the change; P2 severity is judged against it.
- **Feature inventories.** A feature change updates `maintainers/features/` and `maintainers/uat/`, or the PR
  says why not (PR template checklist).
- **Log capture in tests.** Use `TestLogCapture` to keep a strong reference to a named `Logger` until the test removes its handler.

## Settled precedents

Do not report these again unless the PR changes the behaviour described. Each line reads:
trigger → decision → source. Lines are grouped by topic. Links to `COMPATIBILITY.md` and
`compatibility/` point to the section that documents the case.

### Screens, dialogs and chest UI

- Rounded plate corners at GUI scales 5 and above can shift by a screen pixel in bitmap fallback. Smooth corners at scales 1–4 keep a four-pixel horizontal limit so the native focus outline stays covered → [Panel geometry](compatibility/7.15.md#user-interfaces-and-messages-715).
- Overlapping indivisible graphics in a custom stack → the dialog client draws a higher row first even if the author added it last. Start the foreground graphic on the same row or lower → [Node.Stack](src/main/java/com/ultikits/ultitools/ui/layout/Node.java).
- A missing or damaged texture in a manually merged dialog pack can disable a whole group of graphics → replace the full asset tree as described in [User interfaces and messages](compatibility/7.15.md#user-interfaces-and-messages-715).
- Another plugin un-cancels a framework chest click (`setCancelled(false)` / `setResult(ALLOW)`) and duplicates display copies; number-key or Shift moves ignored during a pending redraw → documented limitation → [Chest backend known limitations][C3].
- Storage-container writes to cursor, player inventory and offhand are not atomic if a server's setter throws → documented limitation → [Chest UI: storage container gestures][C4].
- Dense radio grids exceeding the page budget can fall back to plain text → [User interfaces and messages](compatibility/7.15.md#user-interfaces-and-messages-715).
- Declarative GUI widgets whose `initState` or `dispose()` throws, or siblings with duplicate or missing `SlotKey`s → documented author guidance → [#690](https://github.com/UltiKits/UltiTools-Reborn/issues/690), [Declarative GUI known limitations][C11].
- A client can reuse another plugin's game-port HTTP connection for a dialog pack → the first request determines which handler owns the connection. Serve files with `Connection: close` → [User interfaces and messages (7.15)](compatibility/7.15.md#user-interfaces-and-messages-715).
- A failed client download can discard pending packs from other senders. The server cannot isolate simultaneous downloads → documented in [User interfaces and messages (7.15)](compatibility/7.15.md#user-interfaces-and-messages-715).
- An administration page appears only after the player answered the dialog pack prompt, or the server runs delayed ticks faster to catch up → the first second, in which buttons that change something do nothing, counts 20 ticks from the creation of the page and can be shorter for the player. Known limitation → [#2463](https://github.com/UltiKits/UltiTools-Reborn/pull/2463).

### Commands and economy

- Moving the server clock far backwards → an active `@CmdCD` cooldown lasts longer by the same amount. A rollback past the expiry time can reactivate an expired entry before the next cleanup (every 6,000 ticks). Rejoining clears the cooldown → [#2117](https://github.com/UltiKits/UltiTools-Reborn/issues/2117).
- A direct redirect alias starts with a literal `/` and completion parses from cursor zero → documented loss of one slash in the completion label, with the replacement range preserved → [#1654](https://github.com/UltiKits/UltiTools-Reborn/pull/1654).
- A no-break space (`U+00A0`) inside a raw command argument is split by console or panel normalization → documented limitation → [Commands: verbatim arguments and permission diagnosis][C8].
- An `executeCommand` override that calls `super.executeCommand` later, and whose player quits in between, runs its body without the usage lock → documented limitation → [Commands (7.10.1)](compatibility/7.10.md#commands-7101).
- An `executeCommand` override that leaves the call to `super.executeCommand` to another thread or a later task and throws before it is made: the validators receive `onRefused`, then `onComplete`, and the body runs without the usage lock → documented limitation → [Commands (7.12.1)](compatibility/7.12.md#commands-7121).
- Another plugin cancels UltiTools' own queued Paper tasks, and a queued command body keeps its usage lock until unload → documented limitation → [Commands (7.10.1)](compatibility/7.10.md#commands-7101).
- Mapping permissions or completions reveal that a subcommand exists or its permission name → by design, permissions do not keep branch names secret → [Commands: verbatim arguments and permission diagnosis][C8].
- An economy request before provider registration uses the caller's one warning for the session → documented in [Commands and economy (7.14.1)](compatibility/7.14.md#commands-and-economy-7141).

### Data and storage

- An unknown enum name inside a list, a map or a nested object is lost on save → documented limitation → [Storage (7.14.1)](compatibility/7.14.md#storage-7141).
- Reusing an entity after a failed or rolled-back enum write, or reinserting it after clearing the name on JSON → read the row again before reuse → [Storage (7.14.1)](compatibility/7.14.md#storage-7141).
- A third-party JDBC driver that commits on close after a failed rollback → documented limitation, driver policy → [#642](https://github.com/UltiKits/UltiTools-Reborn/issues/642).
- MySQL can finish creating a table, adding a column or building an index after a socket read timeout → documented, check the schema before retrying → [Data and storage (7.8)](compatibility/7.8.md#data-and-storage-78).
- SQLite stores a `double` in a default column with 15 significant digits, so comparisons differ from JSON → documented, declare `type = "DOUBLE"` → [#675](https://github.com/UltiKits/UltiTools-Reborn/issues/675), [Changes made without a migration period][C14].
- A `DataSteps` chain on JSON renames the Java field of a column that none of its classes declares under the released name → not detectable, documented → [Storage (7.17)](compatibility/7.17.md#storage-717).
- JSON transaction commits lost on power loss or OS crash on Windows or macOS → documented durability limit → [#694](https://github.com/UltiKits/UltiTools-Reborn/issues/694).

### Configuration and messages

- An operator edits a configuration file after it passed the write check, and the running host keeps its prepared settings → documented limitation → [Configuration (7.3)][C9].
- Code adds unsaved entries in memory to a map that is valid in the file, and the merge on reload exceeds its `@Size` with `USE_DEFAULT` → the reload is refused, documented limitation → [Configuration (7.10)](compatibility/7.10.md#configuration-710).
- Two servers share one writable configuration directory, or a map uses the literal key `==` → documented limitation → [#610](https://github.com/UltiKits/UltiTools-Reborn/issues/610), [Known limitations: shared directories and reserved map keys][C10].
- Stale override text in catalogue-backed config comments, a single lowercase word resolving as a message key, or the legacy connector having no catalogue → documented limitation → [#999](https://github.com/UltiKits/UltiTools-Reborn/issues/999), [Message catalogues and automatic fallback][C16].
- Nesting messages inside other messages → rendering work roughly doubles per level for ordinary messages and can quadruple per level for nested `ConfigText` values using `<name>` tags. The result remains correct → [#2161](https://github.com/UltiKits/UltiTools-Reborn/issues/2161).
- Reloading messages after the running module's or plugin's JAR was replaced or removed → documented limitation → [Documentation-only notes (7.3)][C7].
- `Messages` path helpers for an external plugin without a bundled catalogue resolving under `ultitools`; 7.3 helpers called from a constructor on 7.0–7.2 → documented, namespace not guaranteed → [#1248](https://github.com/UltiKits/UltiTools-Reborn/issues/1248), [Documentation-only notes (7.4)][C6].

### UltiCloud and the panel

- The socket accepts an error report before the heartbeat detects a broken connection, or a pre-6.3 credential has not migrated during startup → documented delivery and capture limits → [Panel runtime](compatibility/7.7.md#panel-runtime).
- Remote file API: a separate local process swaps a path component for a link between check and use, a credential file hard-linked into an editable root, or a case variant of the security directory on case-insensitive macOS → documented limitation → [#691](https://github.com/UltiKits/UltiTools-Reborn/issues/691).
- The panel command blocklist does not cover `execute … run`, `commands.yml` aliases, datapack functions, other plugins' re-dispatch or Brigadier redirects → by design, not a sandbox → [Known limitations of panel command hardening][C12].
- The directory holding pending module-change records is not forced, so an abrupt system failure can lose the latest rename → documented → [Pending module changes][C15].
- A hand-edited pending record has an invalid message key → the live list omits it and startup warns; repetitive live scans do not emit warnings → [Pending module changes][C15].
- A panel responder request queued after its 3-second deadline while all workers are blocked holds a waiting slot → documented limitation → [#677](https://github.com/UltiKits/UltiTools-Reborn/issues/677).

### Startup, loading and unloading

- Behaviour on Paper versions and builds outside the support matrix, or with another SnakeYAML than the server's → not promised, not planned → [Support matrix](COMPATIBILITY.md#support-matrix), [Paper and Java baseline][C17], [#904](https://github.com/UltiKits/UltiTools-Reborn/issues/904).
- Code that relies on a server plugin it did not declare in `depend`/`softdepend` → not supported, by design → [Two-stage Paper startup and known limitations][C2].
- Server `/reload`, plugin-manager hot reload, or re-enabling UltiTools without a restart → unsupported, documented limitation → [Two-stage Paper startup and known limitations][C2].
- A module refused after its early bootstrap hook ran keeps that start's enchantment, tag or data-pack contributions; a failed hook is not a class sandbox → documented limitation → [Two-stage Paper startup and known limitations][C2].
- External plugin disabled off the server thread by a custom plugin manager, `disconnect` called from its own in-flight registration, or a command-map wrapper still returned after disconnect → documented limitation → [#1236](https://github.com/UltiKits/UltiTools-Reborn/issues/1236), [Documentation-only notes (7.4)][C6].
- Live module unload, reload or update waits on the server thread (bounded: about 10 seconds each for commands with ordered queues, UI storage and player data, about 30 seconds combined) and triggers Paper watchdog warnings → by design, not a crash; a longer or unbounded wait is not covered → [Live-unload waits and Paper watchdog warnings][C13].
- Boss bars stay visible after the framework is disabled with players online; repeating entity tasks run during the death animation on Paper 26.3 → documented → [Documentation-only notes (7.4)][C6].
- A full disk or crash during first extraction of a module's `res` file → a partial file may remain. Write failures are logged. Delete the partial file and restart to extract it again → [#2104](https://github.com/UltiKits/UltiTools-Reborn/issues/2104).
- A server crash during an expansion download leaves an incomplete JAR at the final path that UltiTools keeps after restart → known limitation documented in [Boot sequence and listeners](maintainers/features/boot-and-registration.md#boot-sequence-and-listeners), not a defect → [#1565](https://github.com/UltiKits/UltiTools-Reborn/pull/1565).
- A custom logging formatter or log parameter that logs again while being rendered keeps the start-up replay from finishing → documented, author misuse → [#571](https://github.com/UltiKits/UltiTools-Reborn/issues/571).
- On Java 21, threads for mail and similar work (`BackgroundThreads.many`) end later than 5 idle seconds after a burst of tasks, for example 197 of 201 after 13 seconds → known limitation, nothing waits for them → [#2486](https://github.com/UltiKits/UltiTools-Reborn/pull/2486).
- On Java 21, a symbolic link whose target lies below an ordinary file counts as unreadable and not as missing, unlike on Java 25 → known limitation, the file is not replaced → [#2486](https://github.com/UltiKits/UltiTools-Reborn/pull/2486).
- The warning about what a module uses and the server lacks also names a call that the module makes only after asking whether the server has it, and misses names used through reflection and classes of the module outside the package of its main class (first three parts) → by design, because it only reads class files: [Modules (7.19)](compatibility/7.19.md#modules-719).

### Services and proxies

- A bean creation callback synchronously waits for another thread that must create an unpublished singleton in the same container → documented limitation (deadlock by misuse) → [Bean creation and lifecycle ownership][C5].
- Exception advice returns `null` (or `defaultValue = "null"`) for a primitive-returning method → documented, `NullPointerException` on unboxing → [Documentation-only notes (7.4)][C6].
- Setting `net.bytebuddy.naming` to `fixed` or `caller` and getting `LinkageError` on a second proxy → documented, leave it unset → [Documentation-only notes (7.3)][C7].

### Build, CI and tests

- A formal push with two cold cache prefixes leaves a partial cache that masks the test cache during a later outage → documented recovery in [CI recovery and limitations](.github/scripts/CI.md#ci-recovery-and-limitations) → [#1766](https://github.com/UltiKits/UltiTools-Reborn/pull/1766).
- A dependency outage interrupts cache population on `main` after queue verification → retry the cache job as described in [CI recovery and limitations](.github/scripts/CI.md#ci-recovery-and-limitations) → [#2352](https://github.com/UltiKits/UltiTools-Reborn/pull/2352).
- Test state isolation under parallel test execution → not planned while each Surefire JVM runs its test classes sequentially (forked JVMs share no static state; they do share the working directory and `target/`) → [#1086](https://github.com/UltiKits/UltiTools-Reborn/issues/1086).
- Class-shaped status text or a bare tagged label followed directly by manually printed stack frames → `assertNoErrors()` groups transcript text without exception metadata; documented header and allow-list limitations → [Real-server test kit](compatibility/7.7.md#real-server-test-kit-experimental).

[C2]: compatibility/7.0.md#two-stage-paper-startup-and-known-limitations-as-of-700
[C3]: compatibility/7.0.md#chest-backend-known-limitations-as-of-700
[C4]: compatibility/7.6.md#chest-ui-storage-container-gestures
[C5]: compatibility/7.6.md#bean-creation-and-lifecycle-ownership
[C6]: compatibility/7.4.md#documentation-only-notes
[C7]: compatibility/7.3.md#documentation-only-notes
[C8]: compatibility/7.4.md#commands-verbatim-arguments-and-permission-diagnosis
[C9]: compatibility/7.3.md#configuration
[C10]: compatibility/configuration.md#known-limitations-shared-directories-and-reserved-map-keys
[C11]: compatibility/behavior.md#declarative-gui-known-limitations-and-author-guidance
[C12]: compatibility/ulticloud.md#known-limitations-of-panel-command-hardening
[C13]: compatibility/7.0.md#live-unload-waits-and-paper-watchdog-warnings
[C14]: compatibility/behavior.md#changes-made-without-a-migration-period
[C15]: compatibility/7.7.md#pending-module-changes
[C16]: compatibility/7.0.md#message-catalogues-and-automatic-fallback-as-of-700
[C17]: compatibility/7.0.md#paper-and-java-baseline-as-of-700

## Adding a precedent

When a review finding is answered with "documented limitation", "by design" or "not planned", add a
line under its topic here in the same PR that documents or decides it. Remove a line when the behaviour changes.
