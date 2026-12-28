package com.ultikits.ultitools.config.document;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.AccessDeniedException;
import java.nio.file.CopyOption;
import java.nio.file.FileSystemException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.NoSuchFileException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class OperatorLineWriteTest extends OperatorFileWriterTestFixture {
    private static final List<String> PATH = List.of("setting");
    private static final OwnedPaths OWNED = OwnedPaths.builder().value(PATH).build();

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"007", "0123", "08", "[minecraft:stone, minecraft:dirt]", "[06:00, 12:00]",
            "2026-12-27", "1.10", "[2026-12-27, 1.10]", "[2026-12-27, 1.10, 007]", "[007]", "yes"})
    void preservesNeighbour(String other) throws Exception {
        Path file = tempDir.resolve("settings.yml");
        String prefix = "days: " + other + "\n";
        Files.writeString(file, prefix + "setting: 1\n");
        var result = OperatorFileWriter.write(file, OWNED, null, doc -> doc.set(PATH, 2));
        assertThat(result.outcome()).as("%s %s", other, result.reason()).isEqualTo(OperatorFileWriter.Outcome.WRITTEN);
        assertThat(read(file)).isEqualTo(prefix + "setting: 2\n");
    }

    private static final class Locked implements AtomicConfigWriter.FileOperations {
        int moves;
        boolean edit;
        @Override
        public boolean retryMoves() { return true; }

        @Override
        public void move(Path source, Path target, CopyOption... options) throws IOException {
            moves++;
            if (moves == 1) { throw new AccessDeniedException(target.toString()); }
            if (moves == 2) {
                if (edit) { Files.writeString(target, "setting: 42\n"); }
                throw new FileSystemException(target.toString());
            }
            AtomicConfigWriter.FileOperations.super.move(source, target, options);
        }
    }

    @Test
    void windowsRetriesTransientLocks() throws Exception {
        Path file = Files.writeString(tempDir.resolve("lock.yml"), "setting: 1\n");
        var files = new Locked();
        var result = OperatorFileWriter.write(file, OWNED, null, doc -> doc.set(PATH, 2), files);
        assertThat(result.outcome()).isEqualTo(OperatorFileWriter.Outcome.WRITTEN);
        assertThat(files.moves).isEqualTo(3);
        assertThat(read(file)).isEqualTo("setting: 2\n");
    }

    @Test
    void windowsRechecksAfterEveryLock() throws Exception {
        Path file = Files.writeString(tempDir.resolve("lock.yml"), "setting: 1\n");
        var files = new Locked();
        files.edit = true;
        var result = OperatorFileWriter.write(file, OWNED, null, doc -> doc.set(PATH, 2), files);
        assertThat(result.outcome()).isEqualTo(OperatorFileWriter.Outcome.FILE_CHANGED);
        assertThat(files.moves).isEqualTo(2);
        assertThat(read(file)).isEqualTo("setting: 42\n");
    }

    @Test
    void onlyTheLastDuplicateIsEditedAndRemovingItCannotExposeTheFirst() throws Exception {
        String prefix = "\uFEFF# 配置 🎶\r\nsetting: 007    # shadowed\r\n \nother: |\n  東京\n";
        Path file = Files.writeString(tempDir.resolve("dup.yml"), prefix + "setting: 1");
        var edit = OperatorFileWriter.write(file, OWNED, null, doc -> doc.set(PATH, 2));
        assertThat(edit.outcome()).as(edit.reason()).isEqualTo(OperatorFileWriter.Outcome.WRITTEN);
        assertThat(Files.readString(file)).isEqualTo(prefix + "setting: 2");
        var remove = OperatorFileWriter.write(file, OWNED, null, doc -> doc.remove(PATH));
        assertThat(remove.outcome()).isEqualTo(OperatorFileWriter.Outcome.REFUSED);
        assertThat(Files.readString(file)).isEqualTo(prefix + "setting: 2");
    }

    @Test
    void nestedInsertRemoveAndListEditPreserveNeighbouringBlocks() throws Exception {
        String prefix = "config:\n  keep: 007  # untouched\n";
        String suffix = "# my note\nnext: [06:00, 12:00]\n";
        Path file = Files.writeString(tempDir.resolve("nested.yml"), prefix + "  remove: x\n  list: [a, b]\n" + suffix);
        var list = List.of("config", "list");
        var remove = List.of("config", "remove");
        var add = List.of("config", "add");
        var owned = OwnedPaths.builder().value(remove).value(list).value(add).build();
        var edit = OperatorFileWriter.write(file, owned, null, doc -> {
            doc.remove(remove);
            doc.set(list, List.of("a", "c"));
            doc.set(add, 3);
        });
        assertThat(edit.outcome()).as(edit.reason()).isEqualTo(OperatorFileWriter.Outcome.WRITTEN);
        assertThat(read(file)).isEqualTo(prefix + "  list: [a, c]\n  add: 3\n" + suffix);
    }

    @Test
    void sharedFlowLineNamesTheSettingAndGivesARepair() throws Exception {
        String text = "other: 08\nsection: {setting: 1, keep: 2}\n";
        Path file = Files.writeString(tempDir.resolve("flow.yml"), text);
        var path = List.of("section", "setting");
        var result = OperatorFileWriter.write(file, OwnedPaths.builder().value(path).build(), null, doc -> doc.set(path, 2));
        assertThat(result.outcome()).isEqualTo(OperatorFileWriter.Outcome.REFUSED);
        assertThat(result.reason()).contains("section.setting", "own line");
        assertThat(read(file)).isEqualTo(text);
    }

    @Test
    void windowsNeverReplacesAFileThatAppearsDuringExclusiveCreation() throws Exception {
        Path file = tempDir.resolve("new.yml");
        var files = new AtomicConfigWriter.FileOperations() {
            int attempts;
            @Override public boolean retryMoves() { return true; }
            @Override public void link(Path link, Path existing) { throw new UnsupportedOperationException(); }
            @Override public void move(Path source, Path target, CopyOption... options) throws IOException {
                attempts++;
                Files.writeString(target, "operator: 1\n");
                throw new AccessDeniedException(target.toString());
            }
        };
        var staged = AtomicConfigWriter.stage(file, "setting: 1\n", files);
        assertThatThrownBy(staged::commitAsNewFile).isInstanceOf(FileAlreadyExistsException.class);
        assertThat(files.attempts).isOne();
        assertThat(read(file)).isEqualTo("operator: 1\n");
    }

    @ParameterizedTest
    @ValueSource(strings = {"locked", "unix", "missing", "unreadable"})
    void replacementStopsAtTheRetryLimitOrOnDefiniteFailure(String scenario) throws Exception {
        Path file = Files.writeString(tempDir.resolve("limits.yml"), "setting: 1\n");
        var files = new AtomicConfigWriter.FileOperations() {
            int attempts;
            @Override public boolean retryMoves() { return !scenario.equals("unix"); }
            @Override public void move(Path source, Path target, CopyOption... options) throws IOException {
                attempts++;
                if (scenario.equals("missing")) { throw new NoSuchFileException(source.toString()); }
                throw new AccessDeniedException(target.toString());
            }
            @Override public byte[] read(Path target) throws IOException {
                if (attempts > 0 && scenario.equals("unreadable")) { throw new IOException("read failed"); }
                return Files.readAllBytes(target);
            }
        };
        var staged = AtomicConfigWriter.stage(file, "setting: 2\n", files);
        assertThatThrownBy(staged::commit).isInstanceOf(IOException.class)
                .satisfies(error -> assertThat(error.getSuppressed()).hasSize(scenario.equals("locked") ? 4 : 0));
        assertThat(files.attempts).isEqualTo(scenario.equals("locked") ? 5 : 1);
        assertThat(read(file)).isEqualTo("setting: 1\n");
    }
}
