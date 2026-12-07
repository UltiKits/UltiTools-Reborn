package com.ultikits.ultitools.config.document;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.CopyOption;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * The config write gate on its own: what it refuses, what it publishes, and how (maintainer decisions of
 * 2026-10-04: operator-written configuration is never overwritten automatically; what code may write, by
 * file type).
 */
class OperatorFileWriterTest {

    private static final String OPERATOR = "operator: 1\n";

    @TempDir
    Path tempDir;
    private final List<LogRecord> warnings = Collections.synchronizedList(new ArrayList<LogRecord>());
    private final Logger gateLogger = Logger.getLogger(OperatorFileWriter.class.getName());
    private final Handler capture = new Handler() {
        @Override
        public void publish(LogRecord record) {
            if (record.getLevel().intValue() >= Level.WARNING.intValue()) {
                warnings.add(record);
            }
        }

        @Override
        public void flush() {
            // In-memory capture.
        }

        @Override
        public void close() {
            // Nothing to release.
        }
    };

    @BeforeEach
    void setUp() {
        gateLogger.addHandler(capture);
    }

    @AfterEach
    void tearDown() {
        gateLogger.removeHandler(capture);
    }

    private static String read(Path file) throws IOException {
        return new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
    }

    private List<String> directory() throws IOException {
        List<String> names = new ArrayList<>();
        try (DirectoryStream<Path> entries = Files.newDirectoryStream(tempDir)) {
            for (Path entry : entries) {
                names.add(entry.getFileName().toString());
            }
        }
        Collections.sort(names);
        return names;
    }

    /** #602: a file that appears after the gate's last read and before the exclusive link is never replaced. */
    @Test
    void creationDoesNotReplaceAFileThatAppearsBeforeTheExclusiveLink() throws Exception {
        Path target = tempDir.resolve("created.yml");
        AtomicConfigWriter.FileOperations appearing = new AtomicConfigWriter.FileOperations() {
            @Override
            public void link(Path link, Path existing) throws IOException {
                Files.write(link, OPERATOR.getBytes(StandardCharsets.UTF_8));
                AtomicConfigWriter.FileOperations.super.link(link, existing);
            }
        };

        OperatorFileWriter.Result result = OperatorFileWriter.write(target, OwnedPaths.wholeFile(), OperatorFileWriter.ABSENT,
                document -> document.set(Collections.singletonList("framework"), 2), appearing);

        assertThat(result.outcome()).isEqualTo(OperatorFileWriter.Outcome.FILE_CHANGED);
        assertThat(read(target)).isEqualTo(OPERATOR);
        assertThat(directory()).containsExactly("created.yml");
        assertThat(warnings).hasSize(1);
    }

    /** #602: with no interference the new file is published through an exclusive hard link (this machine's path). */
    @Test
    void creationWithoutInterferencePublishesThroughAnExclusiveLink() throws Exception {
        Path target = tempDir.resolve("created.yml");
        AtomicInteger links = new AtomicInteger();
        AtomicConfigWriter.FileOperations counting = new AtomicConfigWriter.FileOperations() {
            @Override
            public void link(Path link, Path existing) throws IOException {
                links.incrementAndGet();
                AtomicConfigWriter.FileOperations.super.link(link, existing);
            }
        };

        OperatorFileWriter.Result result = OperatorFileWriter.write(target, OwnedPaths.wholeFile(), OperatorFileWriter.ABSENT,
                document -> document.set(Collections.singletonList("framework"), 2), counting);

        assertThat(result.outcome()).isEqualTo(OperatorFileWriter.Outcome.WRITTEN);
        assertThat(read(target)).isEqualTo("framework: 2\n");
        assertThat(links.get()).isEqualTo(1);
        assertThat(directory()).containsExactly("created.yml");
        assertThat(warnings).isEmpty();
    }

    /** #602: where the file system refuses links, a re-check and a non-replacing move never replace either. */
    @Test
    void creationWithoutLinksFallsBackToANonReplacingMove() throws Exception {
        Path target = tempDir.resolve("created.yml");
        AtomicConfigWriter.FileOperations noLinksAppearing = new AtomicConfigWriter.FileOperations() {
            @Override
            public void link(Path link, Path existing) {
                throw new UnsupportedOperationException("no hard links on this file system");
            }

            @Override
            public void move(Path source, Path destination, CopyOption... options) throws IOException {
                Files.write(destination, OPERATOR.getBytes(StandardCharsets.UTF_8));
                AtomicConfigWriter.FileOperations.super.move(source, destination, options);
            }
        };

        OperatorFileWriter.Result appeared = OperatorFileWriter.write(target, OwnedPaths.wholeFile(), OperatorFileWriter.ABSENT,
                document -> document.set(Collections.singletonList("framework"), 2), noLinksAppearing);

        assertThat(appeared.outcome()).isEqualTo(OperatorFileWriter.Outcome.FILE_CHANGED);
        assertThat(read(target)).isEqualTo(OPERATOR);
        assertThat(directory()).containsExactly("created.yml");

        Files.delete(target);
        AtomicConfigWriter.FileOperations noLinks = new AtomicConfigWriter.FileOperations() {
            @Override
            public void link(Path link, Path existing) {
                throw new UnsupportedOperationException("no hard links on this file system");
            }
        };
        OperatorFileWriter.Result created = OperatorFileWriter.write(target, OwnedPaths.wholeFile(), OperatorFileWriter.ABSENT,
                document -> document.set(Collections.singletonList("framework"), 2), noLinks);

        assertThat(created.outcome()).isEqualTo(OperatorFileWriter.Outcome.WRITTEN);
        assertThat(read(target)).isEqualTo("framework: 2\n");
        assertThat(directory()).containsExactly("created.yml");
    }

    /** #602: a caller that read the file absent never replaces a file that exists when the gate reads it. */
    @Test
    void wholeFileOwnershipOfAFileThatNowExistsIsFileChanged() throws Exception {
        Path target = tempDir.resolve("created.yml");
        Files.write(target, OPERATOR.getBytes(StandardCharsets.UTF_8));

        OperatorFileWriter.Result result = OperatorFileWriter.write(target, OwnedPaths.wholeFile(), OperatorFileWriter.ABSENT,
                document -> document.set(Collections.singletonList("framework"), 2));

        assertThat(result.outcome()).isEqualTo(OperatorFileWriter.Outcome.FILE_CHANGED);
        assertThat(read(target)).isEqualTo(OPERATOR);
    }

    /** #600: an anchored document is refused before the edit runs and named once per file per server run. */
    @Test
    void anchoredDocumentIsRefusedBeforeTheEditAndWarnedOncePerPath() throws Exception {
        Path target = tempDir.resolve("anchored.yml");
        String text = "# unchanged comment\nbase: &b {x: 1}\ncopy: *b\n";
        Files.write(target, text.getBytes(StandardCharsets.UTF_8));
        AtomicInteger edits = new AtomicInteger();
        AtomicInteger renders = new AtomicInteger();
        OperatorFileWriter.FAULT.set(step -> {
            if (step == OperatorFileWriter.Step.RENDER) {
                renders.incrementAndGet();
            }
        });

        try {
            for (int i = 0; i < 3; i++) {
                OperatorFileWriter.Result result = OperatorFileWriter.write(target,
                        OwnedPaths.builder().value(Collections.singletonList("added"))
                                .comment(Collections.singletonList("base")).build(), null, document -> {
                            edits.incrementAndGet();
                            document.set(Collections.singletonList("added"), 1);
                            document.setFrameworkComment(Collections.singletonList("base"),
                                    Collections.singletonList("unchanged comment"));
                        });
                assertThat(result.outcome()).isEqualTo(OperatorFileWriter.Outcome.REFUSED);
            }
        } finally {
            OperatorFileWriter.FAULT.set(null);
        }
        assertThat(renders.get()).as("the refusal never renders for diagnostics").isZero();

        assertThat(edits.get()).as("the edit never runs on an anchored document").isZero();
        assertThat(read(target)).isEqualTo(text);
        assertThat(warnings).hasSize(1);
        assertThat(warnings.get(0).getMessage()).contains("anchors")
                .contains("Keys this write owns: added, base (comment)")
                .doesNotContain("would have changed").doesNotContain("unchanged comment");
    }

    /**
     * #600, review round 2 IN-R2-01: when the file changed after it was read and the newer file uses anchors, aliases
     * or merge keys, the caller's edit never runs on it - not even in memory to name the keys a refusal would have
     * changed - and the file keeps its bytes.
     */
    @Test
    void editNeverRunsOnAnAnchoredFileThatChangedAfterItWasRead() throws Exception {
        Path target = tempDir.resolve("changed-anchored.yml");
        Files.write(target, "a: 1\n".getBytes(StandardCharsets.UTF_8));
        String read = ConfigDocument.sha256("a: 1\n".getBytes(StandardCharsets.UTF_8));
        String anchored = "a: 1\nbase: &b {x: 1}\ncopy: *b\nmerged:\n  <<: *b\n  y: 2\n";
        Files.write(target, anchored.getBytes(StandardCharsets.UTF_8));
        AtomicInteger edits = new AtomicInteger();

        OperatorFileWriter.Result result = OperatorFileWriter.write(target,
                OwnedPaths.builder().value(Collections.singletonList("added")).build(), read, document -> {
                    edits.incrementAndGet();
                    document.set(Collections.singletonList("added"), 1);
                });

        assertThat(result.applied()).isFalse();
        assertThat(edits.get()).as("the edit never runs on an anchored document").isZero();
        assertThat(read(target)).isEqualTo(anchored);
        assertThat(warnings).hasSize(1);
    }

    /** A comment-only write changes exactly the owned comment lines. */
    @Test
    void commentOnlyWriteChangesOnlyTheOwnedCommentLines() throws Exception {
        Path target = tempDir.resolve("comments.yml");
        Files.write(target, "# old text\ninterval: 300\n# operator note\nmessage: hi\n".getBytes(StandardCharsets.UTF_8));

        OperatorFileWriter.Result result = OperatorFileWriter.write(target,
                OwnedPaths.builder().comment(Collections.singletonList("interval")).build(), null,
                document -> document.setFrameworkComment(Collections.singletonList("interval"),
                        Collections.singletonList("new text")));

        assertThat(result.outcome()).isEqualTo(OperatorFileWriter.Outcome.WRITTEN);
        assertThat(read(target)).isEqualTo("# new text\ninterval: 300\n# operator note\nmessage: hi\n");
    }

    @Test
    void disjointRangesDoNotGrantOwnershipOfTheOperatorLineBetweenThem() throws Exception {
        Path target = tempDir.resolve("comment-ranges.yml");
        String original = "item:\r\n  # old\r\n  # operator  \r\n  # old\r\n\r\n  interval: 300\r\n";
        Files.writeString(target, original);
        var path = List.of("item", "interval");
        var ranges = java.util.Map.of(0, 1, 2, 3);
        var owned = OwnedPaths.builder().frameworkCommentRanges(path, ranges, 2).build();

        var refused = OperatorFileWriter.write(target, owned, null, document ->
                document.replaceFrameworkCommentRanges(path, java.util.Map.of(0, 3),
                        List.of("new", "line", "changed operator", "new", "line")));
        assertThat(refused.outcome()).isEqualTo(OperatorFileWriter.Outcome.REFUSED);
        assertThat(read(target)).isEqualTo(original);

        var accepted = OperatorFileWriter.write(target, owned, null, document ->
                document.replaceFrameworkCommentRanges(path, ranges, List.of("new", "line")));
        assertThat(accepted.outcome()).isEqualTo(OperatorFileWriter.Outcome.WRITTEN);
        assertThat(read(target)).isEqualTo(original.replace("# old", "# new\r\n  # line"));
    }

    @Test
    void preparingStartupCreationLeavesTheFilesystemAloneAndDoesNotReplaceAnAppearingFile() throws Exception {
        Path target = tempDir.resolve("not-yet-created").resolve("new.yml");
        var prepared = new java.util.concurrent.atomic.AtomicReference<OperatorFileWriter.Staged>();

        var preview = OperatorFileWriter.prepareStartupWrite(target, OwnedPaths.wholeFile(), OperatorFileWriter.ABSENT,
                document -> document.set(List.of("enabled"), true), null, (bytes, write) -> prepared.set(write));

        assertThat(preview.document().get(List.of("enabled"))).isEqualTo(true);
        assertThat(target.getParent()).doesNotExist();
        Files.createDirectory(target.getParent());
        Files.writeString(target, "# operator\r\nenabled: false\r\n");
        assertThat(prepared.get().commit().outcome()).isEqualTo(OperatorFileWriter.Outcome.FILE_CHANGED);
        assertThat(read(target)).isEqualTo("# operator\r\nenabled: false\r\n");
    }

    /**
     * A key appended to a file without a final line break: the old last line gains only the separator, and
     * the file still ends without a line break.
     */
    @Test
    void keyAppendedToAFileWithoutFinalLineBreak() throws Exception {
        Path target = tempDir.resolve("no-eol.yml");
        Files.write(target, "a: 1".getBytes(StandardCharsets.UTF_8));

        OperatorFileWriter.Result result = OperatorFileWriter.write(target,
                OwnedPaths.builder().value(Collections.singletonList("b")).build(), null,
                document -> document.set(Collections.singletonList("b"), 2));

        assertThat(result.outcome()).isEqualTo(OperatorFileWriter.Outcome.WRITTEN);
        assertThat(read(target)).isEqualTo("a: 1\nb: 2");
    }

    static Stream<Arguments> insertionsAfterEmptySiblings() {
        List<Arguments> cases = new ArrayList<>();
        String[][] layouts = {
            {"nested", "a:\n  b:\n", "    ", "c", "a/b/d"},
            {"dotted", "a.b:\n", "  ", "c", "a.b/d"},
            {"mixed", "a:\n", "  ", "b.c", "a/b.d"}
        };
        for (String[] layout : layouts) {
            for (String ending : Arrays.asList("\n", "\r\n", "")) {
                String separator = ending.isEmpty() ? "\n" : ending;
                for (String value : Arrays.asList("", " ''", " null", " ~")) {
                    for (boolean commented : new boolean[] {false, true}) {
                        List<String> path = Arrays.asList(layout[4].split("/"));
                        String before = layout[1].replace("\n", separator) + layout[2] + layout[3] + ":" + value;
                        String inserted = (commented ? layout[2] + "# D" + separator : "")
                                + layout[2] + path.get(path.size() - 1) + ": 2";
                        String name = layout[0] + "/value=" + value + "/comment=" + commented
                                + "/ending=" + ending.replace("\r", "CR").replace("\n", "LF");
                        cases.add(Arguments.of(name, before + ending, path, commented,
                                before + separator + inserted + ending));
                    }
                }
            }
        }
        return cases.stream();
    }

    /** #628: a zero-text null owns no value line, even when its mark moves past an inserted comment. */
    @ParameterizedTest(name = "{0}")
    @MethodSource("insertionsAfterEmptySiblings")
    void insertsAfterAnEmptySiblingWithoutChangingAnyOperatorBytes(String name, String before, List<String> path,
            boolean commented, String expected) throws Exception {
        Path target = tempDir.resolve("empty-sibling.yml");
        Files.write(target, before.getBytes(StandardCharsets.UTF_8));
        java.util.function.Consumer<ConfigDocument> insert = document -> {
            document.set(path, 2);
            if (commented) {
                document.setFrameworkComment(path, Collections.singletonList("D"));
            }
        };
        OwnedPaths owned = OwnedPaths.builder().value(path).build();

        OperatorFileWriter.Result result = OperatorFileWriter.write(target, owned, null, insert);

        assertThat(result.outcome()).as("%s: %s", name, result.reason()).isEqualTo(OperatorFileWriter.Outcome.WRITTEN);
        assertThat(Files.readAllBytes(target)).as("only the inserted lines and their separator are new")
                .isEqualTo(expected.getBytes(StandardCharsets.UTF_8));
        assertThat(ConfigDocument.load(target).document().get(path)).isEqualTo(2);
        assertThat(OperatorFileWriter.write(target, owned, null, insert).outcome())
                .as("a second start changes nothing").isEqualTo(OperatorFileWriter.Outcome.UNCHANGED);
        assertThat(warnings).isEmpty();
    }

    /** #842: a bare list item ({@code -}) has no text either; an insert right after it keeps the list's bytes. */
    @ParameterizedTest(name = "{0}")
    @MethodSource("insertionsAfterABareListItem")
    @SuppressWarnings("PMD.JUnitTestsShouldIncludeAssert") // asserts through the shared #628 test body
    void insertsAfterABareListItemWithoutChangingAnyOperatorBytes(String name, String before, List<String> path,
            boolean commented, String expected) throws Exception {
        insertsAfterAnEmptySiblingWithoutChangingAnyOperatorBytes(name, before, path, commented, expected);
    }

    static Stream<Arguments> insertionsAfterABareListItem() {
        List<Arguments> cases = new ArrayList<>();
        String[][] layouts = {
            {"top-level", "a:\n- 1\n-", "", "b"},
            {"indented-items", "a:\n  - 1\n  -", "", "b"},
            {"only-item", "a:\n-", "", "b"},
            {"nested", "s:\n  l:\n  - 1\n  -", "  ", "s/d"}
        };
        for (String[] layout : layouts) {
            for (String ending : Arrays.asList("\n", "\r\n", "")) {
                String separator = ending.isEmpty() ? "\n" : ending;
                for (boolean commented : new boolean[] {false, true}) {
                    List<String> path = Arrays.asList(layout[3].split("/"));
                    String before = layout[1].replace("\n", separator);
                    String inserted = (commented ? layout[2] + "# D" + separator : "")
                            + layout[2] + path.get(path.size() - 1) + ": 2";
                    String name = layout[0] + "/comment=" + commented
                            + "/ending=" + ending.replace("\r", "CR").replace("\n", "LF");
                    cases.add(Arguments.of(name, before + ending, path, commented,
                            before + separator + inserted + ending));
                }
            }
        }
        return cases.stream();
    }

    /** The same zero-text value must not extend an owned key over the next sibling's key or comment. */
    @ParameterizedTest(name = "remove={0}")
    @ValueSource(booleans = {false, true})
    void changingOrRemovingAnEmptyValueKeepsTheNextSibling(boolean remove) throws Exception {
        Path target = tempDir.resolve("owned-empty.yml");
        String next = "  # operator note\n  d: 3\n";
        Files.write(target, ("a:\n  c:\n" + next).getBytes(StandardCharsets.UTF_8));
        List<String> path = Arrays.asList("a", "c");

        OperatorFileWriter.Result result = OperatorFileWriter.write(target, OwnedPaths.builder().value(path).build(),
                null, document -> {
                    if (remove) {
                        document.remove(path);
                    } else {
                        document.set(path, 2);
                    }
                });

        assertThat(result.outcome()).as(result.reason()).isEqualTo(OperatorFileWriter.Outcome.WRITTEN);
        assertThat(read(target)).isEqualTo("a:\n" + (remove ? "" : "  c: 2\n") + next);
        assertThat(warnings).isEmpty();
    }

    /** #628: recursive mapping spans also stop at the last actual key, not its empty value's next-token mark. */
    @Test
    void replacingAMappingEndingInAnEmptyValueKeepsTheFollowingKey() throws Exception {
        Path target = tempDir.resolve("owned-mapping.yml");
        String next = "# operator note\nother: 3\n";
        Files.write(target, ("a:\n  c:\n" + next).getBytes(StandardCharsets.UTF_8));
        List<String> path = Collections.singletonList("a");

        OperatorFileWriter.Result result = OperatorFileWriter.write(target, OwnedPaths.builder().value(path).build(),
                null, document -> document.set(path, Collections.singletonMap("c", 2)));

        assertThat(result.outcome()).as(result.reason()).isEqualTo(OperatorFileWriter.Outcome.WRITTEN);
        assertThat(read(target)).isEqualTo("a:\n  c: 2\n" + next);
        assertThat(warnings).isEmpty();
    }

    /** An edit that changes a key it does not own is refused, whatever the renderer would produce. */
    @Test
    void editOutsideTheOwnedPathsIsRefused() throws Exception {
        Path target = tempDir.resolve("scope.yml");
        String text = "a: 1\nb: 2\n";
        Files.write(target, text.getBytes(StandardCharsets.UTF_8));

        OperatorFileWriter.Result result = OperatorFileWriter.write(target,
                OwnedPaths.builder().value(Collections.singletonList("a")).build(), null, document -> {
                    document.set(Collections.singletonList("a"), 5);
                    document.set(Collections.singletonList("b"), 6);
                });

        assertThat(result.outcome()).isEqualTo(OperatorFileWriter.Outcome.REFUSED);
        assertThat(read(target)).isEqualTo(text);
        assertThat(warnings.get(0).getMessage()).contains("does not own")
                .contains("Keys this write would have changed: a.").doesNotContain("Keys this write owns:")
                .doesNotContain(": 5").doesNotContain(": 6");
    }

    /**
     * #602, review round 1 IN-01: an operator edit saved while the gate writes and forces its temporary file is never
     * overwritten - the last-moment re-read comes after staging, immediately before the replacement.
     */
    @Test
    void editSavedWhileTheNewContentIsStagedIsNeverOverwritten() throws Exception {
        Path target = tempDir.resolve("staged.yml");
        Files.write(target, "a: 1\nz: x\n".getBytes(StandardCharsets.UTF_8));
        String edited = "a: 1\nz: operator\n";
        AtomicConfigWriter.FileOperations editWhileStaging = new AtomicConfigWriter.FileOperations() {
            @Override
            public java.nio.channels.FileChannel open(Path temporary, java.nio.file.attribute.FileAttribute<?>... attributes)
                    throws IOException {
                Files.write(target, edited.getBytes(StandardCharsets.UTF_8));
                return AtomicConfigWriter.FileOperations.super.open(temporary, attributes);
            }
        };

        OperatorFileWriter.Result result = OperatorFileWriter.write(target,
                OwnedPaths.builder().comment(Collections.singletonList("z")).build(), null,
                document -> document.setFrameworkComment(Collections.singletonList("z"),
                        Collections.singletonList("framework comment")), editWhileStaging);

        assertThat(result.outcome()).isEqualTo(OperatorFileWriter.Outcome.FILE_CHANGED);
        assertThat(read(target)).isEqualTo(edited);
        assertThat(directory()).containsExactly("staged.yml");
    }

    /**
     * #600, review round 1 IN-02: a block scalar's owned span ends at its last content line, so the blank or
     * whitespace-only separator lines after it are the operator's and are never removed by a set or a remove.
     */
    @org.junit.jupiter.params.ParameterizedTest(name = "{0}")
    @org.junit.jupiter.params.provider.CsvSource(delimiter = ';', value = {
        "set-blank-after;a: |\\n  x\\n\\nb: 2\\n;a",
        "set-spaces-line;a: |\\n  x\\n   \\nb: 2\\n;a",
        "set-blank-then-comment;a: |\\n  x\\n\\n# about b\\nb: 2\\n;a",
        "set-folded-strip;a: >-\\n  x\\n\\nb: 2\\n;a",
        "set-nested;s:\\n  a: |\\n    x\\n\\n  b: 2\\n;s.a",
        "remove-two-blanks;a: |\\n  x\\n\\n\\nb: 2\\n;a"})
    void blockScalarSeparatorLinesAreNeverRemoved(String name, String escaped, String dotted) throws Exception {
        String text = escaped.replace("\\n", "\n");
        List<String> path = java.util.Arrays.asList(dotted.split("\\."));
        Path target = tempDir.resolve(name + ".yml");
        Files.write(target, text.getBytes(StandardCharsets.UTF_8));
        boolean remove = name.startsWith("remove");

        OperatorFileWriter.Result result = OperatorFileWriter.write(target, OwnedPaths.builder().value(path).build(), null,
                document -> {
                    if (remove) {
                        document.remove(path);
                    } else {
                        document.set(path, "y\n");
                    }
                });

        String after = read(target);
        if (result.outcome() != OperatorFileWriter.Outcome.WRITTEN) {
            assertThat(after).isEqualTo(text);
        }
        assertThat(separatorLines(after)).as("blank or whitespace-only lines").isEqualTo(separatorLines(text));
    }

    private static long separatorLines(String text) {
        String[] lines = text.split("\n", -1);
        long count = 0;
        for (int i = 0; i < lines.length; i++) {
            boolean finalEmpty = i == lines.length - 1 && lines[i].isEmpty();
            if (!finalEmpty && lines[i].trim().isEmpty()) {
                count++;
            }
        }
        return count;
    }
}
