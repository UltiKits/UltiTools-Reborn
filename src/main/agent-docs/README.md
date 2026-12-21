# UltiTools developer documentation bundle

This bundle ships inside the `UltiTools-API` JAR under
`META-INF/ultitools-docs/`. It contains framework-maintained reference material
for module authors, external plugin developers who use `UltiToolsAPI.connect(this)`,
and their coding agents. It matches the resolved dependency version.
The bundled files are available offline directly from the JAR. Find
the full guide for this version on the
[UltiTools developer docs site](https://dev.ultikits.com).

| Bundle path | Contents |
| --- | --- |
| `README.md` | This entry page and the file format reference. |
| `index.json` | The generated index of the bundle. |
| `index.schema.json` | JSON Schema for the index. |
| `errors/` | Error-code explanations, one per code: `errors/ULTI-xxxx.md`. |
| `migration/` | Upgrade pages, the machine-readable `migration/migrations.json`, and its schema. |

The test kit quick reference ships separately in the `ultitools-testkit` JAR.
The Maven plugin extracts that bundle under `testkit/`.

Only directories with files are present, and dotfiles are not bundled. The paths
below are relative to the bundle root in either the JAR or the extracted
directory.

## `index.json`

- `frameworkVersion`: the exact Maven project version of the JAR, including any
  qualifier such as `-SNAPSHOT`.
- `formatVersion`: integer `1` for this index format.
- `files`: the complete, sorted list of distinct file paths relative to the
  bundle root, including `index.json` itself. Paths use `/` separators and are
  case-sensitive. Each segment uses ASCII letters, digits, `_`, `-`, and dots
  between nonempty parts. No absolute paths, `.` or `..` segments, or directory
  entries are listed.

To extract the bundle, read `META-INF/ultitools-docs/index.json` and copy the
listed files, preserving their relative paths. Do not prepend the JAR prefix to
paths on disk. The Maven build copies `src/main/agent-docs/` without filtering,
adds the migration table and schema below, and generates the index from the staged files
before packaging. `index.json`, `migration/migrations.json`, and `migration/migrations.schema.json`
are reserved output paths, not source files in `src/main/agent-docs/`.

## `migration/migrations.json`

The source of truth is `compatibility/migrations.json` in the framework
repository. The build copies it verbatim into the JAR. Validate it offline with
`migration/migrations.schema.json`, copied from `compatibility/migrations.schema.json` in the repository. The table has an
integer `formatVersion` (`1`) and a `migrations` array (which may be empty).
Each row contains:

| Field | Meaning |
| --- | --- |
| `oldQualifiedName` | Full old name. Use the source-form qualified Java type name for classes and annotations (no leading `@`), `qualified.Owner#method` for methods, and the full dotted key for config keys. |
| `oldSimpleName` | Unqualified old name: the type name, method name, or final component of the config key. |
| `kind` | `class`, `annotation`, `method`, or `config-key`. These describe the data; a reader need not scan all kinds. |
| `replacement` | Human-readable replacement or migration instruction, not an automatic rewrite. |
| `since` | Framework version in which the reported removal or deprecation took effect. |
| `migrationAnchor` | Bundle-relative Markdown path and explicit fragment, for example `migration/7.0.md#old-type`. |
| `severity` | `removed` or `deprecated`, describing the status of the old name. |

The two `formatVersion` fields version their formats independently. Increase
one only for an incompatible format change, not for a framework release or
content update. Readers should ignore additional optional fields in a format
version they support.
