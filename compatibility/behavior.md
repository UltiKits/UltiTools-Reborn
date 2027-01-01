# Runtime behavior

Part of the [compatibility guide](../COMPATIBILITY.md).

These changes started in 6.3.0 to 6.5.0 and still apply in 7.x. Later changes are marked with their version.

## Changes made without a migration period

The [behavioral policy](../COMPATIBILITY.md#behavioral-changes-that-need-no-migration-period) explains
when a change needs no migration period.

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
  As of 7.14.1, a VaultUnlocked-only registration has a [different warning](7.14.md#commands-and-economy-7141).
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
  one warning and dropped (see the entry on configuration writes below). The [config-layer contract](configuration.md#config-layer-630) covers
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
  relational backends already pay (see `ultitools.storage.detached-reads` in the [feature inventory](../maintainers/features/storage.md)).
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
  checking that the row existed immediately before that call and is gone after it (see `ultitools.storage.query-delete-count` in the [feature inventory](../maintainers/features/storage.md)).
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
  `ultitools.storage.null-id-refused` in the [feature inventory](../maintainers/features/storage.md).
- `DataOperator#updateIf(T entity, WhereCondition... expected)` (#543):
  a conditional write that applies only while the stored row still matches every expected
  condition, and reports whether it applied, on the JSON, SQLite and MySQL backends. Its default body throws `UnsupportedOperationException` naming the implementing
  class rather than quietly performing an unconditional write — a third-party `DataOperator`
  implementation keeps working for every other method and must implement `updateIf` before a caller
  can rely on it. The framework's own operators implement it (see
  `ultitools.storage.conditional-update` in the [feature inventory](../maintainers/features/storage.md)). **A `null` expected value means `IS NULL`**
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
  call). See `ultitools.storage.missing-row-update` in the [feature inventory](../maintainers/features/storage.md).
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
  [A failed nested `DataOperator#transaction(...)` marks the whole transaction rollback-only](#a-failed-nested-dataoperatortransaction-marks-the-whole-transaction-rollback-only-630). See `ultitools.storage.transaction-failure-paths` in the [feature inventory](../maintainers/features/storage.md).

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
  in the [feature inventory](../maintainers/features/storage.md).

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
- The framework's own `plugins/UltiTools/config.yml` gets its missing keys (the capability switches,
  `ultipanel.commands.blocklist`, `ultipanel.files.editable-roots`, the action-log rotation keys, as of 7.17.0
  the [`item-names`](7.17.md#item-names-717) and [`dialog-panel`](7.17.md#framework-settings-717) sections, and as of
  7.18.0 every other setting of the shipped file) through the same write gate, insert only ([#605](https://github.com/UltiKits/UltiTools-Reborn/issues/605)). Every other byte stays; a file the gate cannot write byte-identically (hand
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
  on `@Range`, `@Size` or `@Pattern` chooses the declared default instead (see [Configuration (7.10)](7.10.md#configuration-710)). The in-memory default for an empty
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
    [Configuration (7.10)](7.10.md#configuration-710)).

- **Declarative GUI: one frame runs only the work queued when it starts**. A rebuild
  requested during a frame runs on the next one. **Known limitation:** such a broken page is still retried once
  per tick for as long as it is open, and each failure is logged. Fix the widget: a `State` must not throw from
  `initState`; catch the failure there and render an error state instead.

## Declarative GUI known limitations and author guidance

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

## Other command and task runtime changes (6.3.0) that need no migration period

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
  fields already cleaned. As of 7.14.1, see also [Events and listeners](7.14.md#events-and-listeners-7141).
  These are separate field callbacks, not framework retries of a failed save.
  Keep a bean-wide saver safe to call repeatedly, and use only one save-marked field if that
  callback already persists all of the bean's caches; do not rely on a failed save preserving entries.
  The periodic expiry sweep (`PlayerCacheManager.ExpiringPlayerCache`)
  also contains an `Error` from one bean, so the beans after it are still swept. See
  `ultitools.runtime.player-cache-quit` in the [feature inventory](../maintainers/features/tasks-and-lifecycle.md).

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

## Panel log stream and panel reply changes (6.3.0) that need no migration period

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

## JSON transactions (6.3.0) — staged, atomic and durable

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
  ([Data and storage (7.12.1)](7.12.md#data-and-storage-7121)).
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
  [Data and storage (7.12.1)](7.12.md#data-and-storage-7121). Before, they had two separate caches and two table locks that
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

## A failing joined `@Transactional` method rolls back the whole transaction (6.3.0) — changed without a migration period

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

## A failed nested `DataOperator#transaction(...)` marks the whole transaction rollback-only (6.3.0)

This is the same rule as the joined `@Transactional` method above, for a nested `DataOperator#transaction(...)`
scope.

- **SQLite, MySQL and JSON alike.** The inner failure marks the transaction rollback-only and does not
  end it. The outer scope's later writes stay inside the transaction. The outer commit rolls everything back and
  throws `com.ultikits.ultitools.exceptions.UnexpectedRollbackException`.

**What a module does.** Let the inner failure propagate, so the transaction rolls back with the original
exception, or do the work whose failure the caller survives outside the outer transaction (for example in a
`REQUIRES_NEW` method).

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

A read-before-write transaction can still fail immediately when upgrading its read lock would deadlock with another transaction. A busy handler does not remove that SQLite behavior: do not assume every SQLITE_BUSY waits for the full timeout, or retry an entire transaction blindly. The framework does not switch these transactions to IMMEDIATE to hide it. As of 7.10.0, `DataOperator#writeTransaction(...)` takes the write lock at the start instead (see [Data and storage (7.10)](7.10.md#data-and-storage-710)). Direct changes to SQLite-owned busy handlers or PRAGMA busy_timeout by module code are outside the framework-managed wait policy.

The elapsed-time busy handler is built for the SQLite JDBC driver Paper ships (#823). If another plugin or a fork places a different `org.sqlite` driver where UltiTools' classes resolve it, the wait budget can behave differently without a warning. Do not replace or shadow the shipped SQLite driver.
