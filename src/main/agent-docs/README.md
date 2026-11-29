# UltiTools developer documentation bundle

This bundle ships inside the `UltiTools-API` JAR under
`META-INF/ultitools-docs/`. It contains framework-maintained reference material
for module authors and their coding agents, matched to the resolved dependency
version. The `ultitools:docs` Maven goal copies it to `target/ultitools-docs/`;
the bundled files are available offline. Find the full guide for this version
on the [UltiTools developer docs site](https://dev.ultikits.com).

| Bundle path | Contents |
| --- | --- |
| `README.md` | This entry page and the file format reference. |
| `index.json` | The generated index of the bundle. |
| `index.schema.json` | JSON Schema for the index. |
| `errors/` | Error-code explanations, one per code: `errors/ULTI-xxxx.md`. |
| `migration/` | Upgrade pages and the machine-readable `migration/migrations.json`. |
| `testing/` | Test kit quick reference. |

Only directories with files are present. Authors do not need the Maven goal to
read the bundle: the paths below are relative to the same root in either the
JAR or the extracted directory.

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
adds the migration table below, and generates the index from the staged files
before packaging. `index.json` and `migration/migrations.json` are reserved
output paths, not source files in `src/main/agent-docs/`.

## `migration/migrations.json`

The source of truth is `compatibility/migrations.json` in the framework
repository. The build copies it verbatim into the JAR. Its schema lives at
`compatibility/migrations.schema.json` in the repository. The table has an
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
| `severity` | `removed` or `deprecated`. For class or annotation matches, the migration check fails the build on `removed` and warns on `deprecated`. |

The two `formatVersion` fields version their formats independently. Increase
one only for an incompatible format change, not for a framework release or
content update. Readers should ignore additional optional fields in a format
version they support.
