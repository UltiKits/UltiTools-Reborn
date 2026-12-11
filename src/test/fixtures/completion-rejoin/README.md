# Completion rejoin and registration diagnostics fixture

This module uses the public UltiTools module API. Its Java sources are in
[`src/test/java/com/ultikits/testfixtures/completionrejoin`](../../java/com/ultikits/testfixtures/completionrejoin).
The `automatic` descriptor selects the `@EnableAutoRegister` main class; `unannotated` selects
the main class without either auto-registration annotation. Both build variants contain the same
classes and use the same module name. Install only one variant at a time.

From the framework root, after building the candidate with JDK 25 (`mvn -B clean verify`), package
the fixture from the compiled test classes:

```sh
for mode in automatic unannotated; do
  jar --create --file "target/CompletionRejoinFixture-${mode}.jar" \
    -C target/test-classes com/ultikits/testfixtures/completionrejoin \
    -C "src/test/fixtures/completion-rejoin/${mode}" plugin.yml
done
```

Place the selected JAR in `plugins/UltiTools/plugins/` with Paper stopped. The player-only
`/fieldjournal record <site>` command requires `ultitools.uat.fieldjournal`; on a clean server,
an operator has this node by default. The bean logs `auto-registration-bean-scanned` on either
variant. Only the `automatic` variant registers the command: `record river` replies `river`;
completion for `r` returns `river` and an empty prefix returns `forest`, `river`, and `mountain`.
