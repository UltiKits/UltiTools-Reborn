# UltiTools-API — Feature Inventory

This document catalogues operator-, player- and developer-visible functions, commands, content items and
configuration keys in this repository, as read directly from source. It is an internal reference
for UAT execution and issue reconciliation — the public description of these features lives on
<https://doc.ultikits.com/>. Update these pages in the same pull request as any feature change.

## Pages

The table rows are on these pages. `../uat/` has a page of the same name for each;
a few rows are on a different page there, so search by ID.
`check-uat-checklist.py` reads the pages in this order and reports a page that is missing from the list.

1. [Command engine](command-engine.md): Command engine — 7.0
2. [Administration commands](admin-commands.md): /ul — framework administration; /upm — plugin management; /ulticloud — cloud authentication
3. [UltiCloud connection](cloud-connection.md): UltiCloud connection — panel requests and delivery
4. [Startup and registration](boot-and-registration.md): Boot sequence and listeners; Registration diagnostics
5. [Developer API](developer-api.md): Selection API; External Plugin API; Packaged developer documentation
6. [User interfaces, items and sounds](ui-and-items.md): Chest UI and items; Native sounds
7. [Economy, players and placeholders](economy-and-players.md): Economy; Players and game mail; PlaceholderAPI text
8. [Tasks, beans and module lifecycle](tasks-and-lifecycle.md): Scheduled tasks; Module command and task runtime; Module lifecycle registries; Public bean registry; Bean instantiation extensions
9. [Data storage](storage.md): Data persistence
10. [Configuration files](configuration-files.md): Opt-in module YAML files; Module configuration persistence; Configuration real-server obligations
11. [Language and messages](language.md): Language
12. [Panel and remote access](panel-and-remote.md): Panel capabilities; Live log stream controls; Panel upload and metrics honesty; Remote surface guards
13. [Configuration keys](configuration-keys.md): Configuration
14. [Supplemental checks](supplemental.md): 6.5.0 supplemental acceptance surfaces

## Conventions

- **ID grammar:** `<repo-slug>.<area>.<action>`, dot-separated, every segment lowercase ASCII
  drawn from `[a-z0-9-]`. `<repo-slug>` is the repository name lowercased with no separators —
  `ultitools` here, `ultichat`, `ultiessentials`, and `ultitools-example` for
  `UltiTools-External-Example`. `<area>` is the feature section's slug. `<action>` is the verb.
Two shapes exceed three segments. An aspect row adds one more `[a-z0-9-]`
  segment, `<repo-slug>.<area>.<feature>.<aspect>`, for one behaviour of a feature that has its
  own UAT row (`ultitools.cloud.outbox.persist-restart`, `ultitools.upm.install.sha256`); the
  `.neg-<slug>` suffix stays checklist-only. A `config` row is the other shape, and the only one
  exempt from the lowercase-ASCII rule for its key-path suffix:
  `<repo-slug>.config.<file-stem>.<yml key path>`, the key path keeping its own dots and its own
  casing verbatim from the yml file (`config.yml` itself uses camelCase for several keys, e.g.
  `maximumPoolSize`) — a config ID is a citation of the key, not a re-derived slug, so lowercasing
  it would make it un-greppable against its own source line. An ID changes only when the feature's
  identity changes, never on rewording. IDs are unique within a
  repository.
- **Kind**, exactly these eight values: `command`, `config`, `event`, `gui`, `scheduled`,
  `placeholder`, `persistence`, `gate`. Each maps one-to-one onto a reconciliation-table line.
- **Tier**, exactly three: `player`, `admin`, `internal`. Judged from what the feature is for,
  not from whether it carries a permission string — most command executors in this repository
  carry one, so judging by the string alone would make nearly everything `admin`.
- **Manual**, exactly three: `detailed`, `brief`, `none`.
- **Target**, exactly four: `player`, `console`, `both`, or `n/a` — the first three read straight
  off `@CmdTarget` for a `command` row; it is a property, not a tier. `n/a` is for every other
  Kind (`config`, `event`, `gate`, `gui`, `persistence`, `scheduled`, `placeholder`) — the concept
  of "who this targets" does not apply to a config key or a background task the way it applies to
  a command.
- **Permission:** the literal node string, `none`, or `n/a`, each optionally suffixed with the
  literal text `(requireOp=true)` (preceded by one space) when the row's class-level
  `@CmdExecutor` carries that flag —
  the suffix augments whichever of the three base values applies; it is not a fourth value, and a
  row without it means its class's `requireOp` is `false` (or the row's Kind has no such class at
  all). An empty permission node does not itself restrict access:
  `CommandAccess#permission` checks the OP flag separately from the permission node.
  Every `/ul`, `/upm` and `/ulticloud` mapping in this repository has the class-level
  `@CmdExecutor(requireOp = true)` flag; the console-only `/ulticloud` sender rule is separate.
  The suffix makes the OP requirement visible without consulting the class declaration.
  `n/a` is for
  every Kind that is not `command` — a config key or a scheduled task has no permission node to
  declare in the first place, which is a different fact from a command that declares `none`
  deliberately.
- **Source:** `ClassName#member` — the class and member that actually reads or applies the
  feature — for every Kind, `config` included: config rows below cite the reading
  member (e.g. `JsonStore#initScheduler`, `UltiTools#initDataStore`), not the resource path,
  because the resource path is already stated in the How-to-reach column and does not by itself
  say what code does with the key. `ClassName#member` for a `config` row need not be an
  annotation site — most config keys in this repository are read directly via Bukkit's
  `FileConfiguration`, with no `@ConfigEntity`/`@ConfigEntry` binding at all (see the
  `## Configuration` section's own zero-`@ConfigEntity` note).
- **Row order:** group by section and related feature; keep prerequisite and variant rows together.
- **No manual prose:** no troubleshooting column, no explanatory paragraphs, no draft page text.
  A hazard noticed while reading becomes a negative checklist row, not a note here.

### Reconciliation command family

Count annotation sites from the framework repository root. Restrict the search to the
framework source tree so bundled examples, test-kit fixtures and build output cannot
inflate the count. Anchor the annotation at the start of a line to exclude Javadoc and
string examples. Substitute the annotation name for `CmdMapping` as needed.

```bash
git grep -hE '^[[:space:]]*@CmdMapping\b' -- src/main/java | wc -l
```

**Positive control (7.0):** `/ul` = 4, `/upm` = 10, `/ulticloud` = 5 (19 `@CmdMapping` sites).
These are actual annotation sites: `UltiToolsCommands#reloadAll`, `UltiToolsCommands#reloadPlugin`, `UltiToolsCommands#help`, `UltiToolsCommands#listPlugins`;
`PluginInstallCommands#listPlugins` (two overloads), `PluginInstallCommands#installPlugin` (two overloads), `PluginInstallCommands#listVersions`, `PluginInstallCommands#uninstallPlugin`, `PluginInstallCommands#pending`, `PluginInstallCommands#revoke`, `PluginInstallCommands#checkUpdates`, `PluginInstallCommands#updatePlugin`;
`CloudLoginCommand#login` (two overloads), `CloudLoginCommand#logout`, `CloudLoginCommand#status`, `CloudLoginCommand#reconnect`. Inventory rows additionally describe unannotated
framework replies, aliases and behavioural aspects, and panel requests need no command annotation.
