# Configuration files

Part of the [compatibility guide](../COMPATIBILITY.md).

These rules started in 6.3.0 and 6.5.0 and still apply in 7.x. Later changes are marked with their version.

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
comment, and trailing spaces after the comment or at the end of a line without one (`messages :   # reset` with two trailing spaces comes back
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
meanwhile. As of 7.18.0, a module's `save()` also logs the changes that it could not write to such a file, as described for
[protected files](#saving-while-the-file-is-protected). The residual window between the gate's last read and the replacement cannot be closed between an editor and the JVM.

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
one dotted key below the section, such as `a:` with `b.c: 3` indented below it, the missing `a.b.d` is written the same way beside it,
`b.d: 2` at the same indentation, never as a nested `b:` / `d:` copy (maintainer decision, gate-1 review of the #614 fix); when such siblings are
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

#### Saving while the file is protected

If a file could not be read, parsed or written when it was last loaded, `save()` leaves it unchanged until a reload
succeeds and does not throw. As of 7.18.0 it then logs one `ULTI-5012` warning with the file and the changed settings,
never their values ([#2410](https://github.com/UltiKits/UltiTools-Reborn/issues/2410)). A setting whose value cannot be
converted, such as a location in an unloaded world, is listed once as `(cannot be compared)`. Saving again without another
change adds no line, so a module may save on a timer. Another change, also of the same setting, logs a new line. A save
without changes logs nothing. A successful reload starts anew. In a file with YAML anchors, aliases or merge keys, a
change of a setting that the file holds gets the same kind of warning with `ULTI-5021`. A change of a setting that the
file does not hold is named on every save, as in any other file.

After a failed first load, a successful reload takes the settings that the file holds from the file. After a failed
reload or a failed start-up write, the [reload merge rule](#reload-merge-rule) applies: the change stays in memory unless
the file now holds another value for that setting, and the next `save()` writes it if the file holds the setting. To tell the person who made the change, use `changeAndSave` or one of the
`saveOperator` methods, which throw.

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
Managed [`/upm` updates take effect at restart](7.0.md#module-changes-wait-for-a-restart-as-of-700).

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
