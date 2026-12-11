package com.ultikits.ultitools.config.document;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFileAttributeView;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

class OperatorFileWriterVerificationTest extends OperatorFileWriterTestFixture {

    @FunctionalInterface
    private interface WriteEntry {
        OperatorFileWriter.Result write(Path file, OwnedPaths owned, String fingerprint, Consumer<ConfigDocument> edit)
                throws IOException;
    }

    static Stream<Arguments> writeEntries() {
        WriteEntry write = OperatorFileWriter::write;
        WriteEntry crashSafe = (file, owned, fingerprint, edit) -> {
            assumeTrue(Files.getFileAttributeView(file, PosixFileAttributeView.class) != null);
            return OperatorFileWriter.writeCrashSafe(file, owned, fingerprint, edit);
        };
        WriteEntry stage = (file, owned, fingerprint, edit) ->
                OperatorFileWriter.stage(file, owned, fingerprint, edit).commit();
        WriteEntry startup = (file, owned, fingerprint, edit) ->
                OperatorFileWriter.prepareStartupWrite(file, owned, fingerprint, edit, null,
                        (bytes, staged) -> assertThat(staged).as("a refused startup edit must not be retained").isNull());
        return Stream.of(Arguments.of("write", write), Arguments.of("writeCrashSafe", crashSafe),
                Arguments.of("stage", stage), Arguments.of("prepareStartupWrite", startup));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("writeEntries")
    void unownedCommentChangeIsRefusedAtEachWriteEntry(String name, WriteEntry entry) throws IOException {
        Path target = tempDir.resolve(name + ".yml");
        String text = "setting: 1\r\n# operator note\r\nother: 2\r\n";
        Files.writeString(target, text);
        var setting = List.of("setting");
        var owned = OwnedPaths.builder().value(setting).build();
        String fingerprint = ConfigDocument.sha256(Files.readAllBytes(target));

        var result = entry.write(target, owned, fingerprint, document -> {
            document.set(setting, 3);
            document.setFrameworkComment(List.of("other"), List.of("updated note"));
        });

        assertThat(result.outcome()).isEqualTo(OperatorFileWriter.Outcome.REFUSED);
        assertThat(result.reason()).contains("the file's layout outside the keys this write owns would change");
        assertThat(Files.readString(target)).isEqualTo(text);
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
        var ranges = Map.of(0, 1, 2, 3);
        var owned = OwnedPaths.builder().frameworkCommentRanges(path, ranges, 2).build();

        var refused = OperatorFileWriter.write(target, owned, null, document ->
                document.replaceFrameworkCommentRanges(path, Map.of(0, 3),
                        List.of("new", "line", "changed operator", "new", "line")));
        assertThat(refused.outcome()).isEqualTo(OperatorFileWriter.Outcome.REFUSED);
        assertThat(read(target)).isEqualTo(original);

        var accepted = OperatorFileWriter.write(target, owned, null, document ->
                document.replaceFrameworkCommentRanges(path, ranges, List.of("new", "line")));
        assertThat(accepted.outcome()).isEqualTo(OperatorFileWriter.Outcome.WRITTEN);
        assertThat(read(target)).isEqualTo(original.replace("# old", "# new\r\n  # line"));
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
        Consumer<ConfigDocument> insert = document -> {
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
}
