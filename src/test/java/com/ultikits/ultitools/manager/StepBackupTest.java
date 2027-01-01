package com.ultikits.ultitools.manager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import com.ultikits.ultitools.interfaces.impl.data.StoredData;
import com.ultikits.ultitools.utils.TestLogCapture;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.logging.Handler;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class StepBackupTest {
    @TempDir Path folder;

    private DataSnapshots.Source source() throws IOException {
        Path data = folder.resolve("sample.db");
        Files.writeString(data, "original");
        return new DataSnapshots.Source("module:sample", "2", new StoredData("sample", "2", true, data), "sample.db");
    }

    private StepBackup save(String step, int done) throws Exception {
        return save(List.of("first", step), done);
    }

    private StepBackup save(List<String> steps, int done) throws Exception {
        var source = source();
        return StepBackup.save(folder, source, "sqlite", steps, done,
                to -> Files.copy(source.path(), to));
    }

    @Test
    void logsTheFinalBackupLocationAfterConversion() throws Exception {
        var backup = save("second", 0);
        Path pending = backup.directory();
        Path saved = pending.resolveSibling(pending.getFileName().toString().replace("pending-", "saved-"));
        var handler = mock(Handler.class);
        try (var logs = new TestLogCapture()) {
            logs.attachAtAllLevels(StepBackup.class, handler);
            backup.finish();
        }
        assertThat(pending).doesNotExist();
        assertThat(saved.resolve("data.db")).hasContent("original");
        verify(handler).publish(argThat(record -> record.getMessage().equals(
                "Final data step backup for module:sample in " + saved)));
    }

    @Test
    void neverReplacesTheFirstCopyWhenRetryingAPartiallyCommittedUpgrade() throws Exception {
        var first = save("second", 0);
        for (int i = 0; i < 5; i++) {
            assertThat(save("second", 1).directory()).isNotEqualTo(first.directory());
        }
        assertThat(StepBackup.read(first.directory(), "module:sample")).isEqualTo(first);
        try (var dirs = Files.list(first.directory().getParent())) {
            assertThat(dirs.filter(Files::isDirectory)).hasSize(3);
        }
    }

    @Test
    void keepsTheFirstCopyWhenAFixedReleaseAppendsSteps() throws Exception {
        var first = save("second", 0);
        for (int i = 0; i < 3; i++) {
            save("second", 1);
        }
        for (int i = 0; i < 3; i++) {
            save(List.of("first", "second", "third"), 1);
        }
        assertThat(StepBackup.read(first.directory(), "module:sample")).isEqualTo(first);
        try (var dirs = Files.list(first.directory().getParent())) {
            assertThat(dirs.filter(Files::isDirectory)).hasSize(3);
        }
    }

    @Test
    void retainsThreeVerifiedCopiesEvenAcrossRestarts() throws Exception {
        var first = save("a", 0);
        var second = save("b", 0);
        var third = save("c", 0);
        var fourth = save("d", 0);
        assertThat(first.directory()).doesNotExist();
        for (var copy : List.of(second, third, fourth)) {
            assertThat(StepBackup.read(copy.directory(), "module:sample")).isEqualTo(copy);
        }
    }

    @Test
    void skipsPinnedUnknownLinkedAndCorruptBackups() throws Exception {
        var linked = save("a", 0);
        var unknown = linked.directory().getParent().resolve("other");
        Files.writeString(unknown, "other");
        var file = linked.directory().resolve("data.db");
        Files.delete(file);
        Files.createSymbolicLink(file, folder.resolve("sample.db"));
        var bad = save("b", 0);
        Files.writeString(bad.directory().resolve("data.db"), "modified");
        var tampered = save("c", 0);
        Files.writeString(tampered.directory().resolve("manifest.json"), "{}");
        var pin = save("d", 0);
        Files.writeString(pin.directory().resolve("pin"), "waiting");
        var oldest = save("e", 0);
        save("f", 0);
        save("g", 0);
        assertThat(oldest.directory()).doesNotExist();
        assertThat(unknown).hasContent("other");
        assertThat(file).isSymbolicLink();
        assertThat(bad.directory().resolve("data.db")).hasContent("modified");
        assertThat(tampered.directory().resolve("manifest.json")).hasContent("{}");
        assertThat(pin.directory().resolve("pin")).hasContent("waiting");
    }

    @Test
    void onlyRemovesOwnedPartialDirectoriesWhenNoCopyIsActive() throws Exception {
        Path home = save("first", 0).directory().getParent();
        var temp = Files.createTempDirectory(home, ".partial-");
        Files.writeString(temp.resolve("data.zip"), "unfinished");
        var user = Files.createTempDirectory(home, ".partial-");
        Files.writeString(user.resolve("keep"), "mine");
        try (var channel = java.nio.channels.FileChannel.open(home.resolve(".copy.lock"),
                java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.WRITE);
             var lock = channel.lock()) {
            assertThatThrownBy(() -> save("other", 0)).isInstanceOf(IOException.class);
            assertThat(temp).isDirectory();
        }
        save("other", 0);
        assertThat(temp).doesNotExist();
        assertThat(user.resolve("keep")).hasContent("mine");
    }

    @Test
    void interruptedCopyPublishesNothing() throws Exception {
        var source = source();
        assertThatThrownBy(() -> StepBackup.save(folder, source, "sqlite", List.of("a"), 0, target -> {
            Files.writeString(target, "partial");
            throw new IOException("disk full");
        })).hasMessage("disk full");
        try (var entries = Files.walk(folder)) {
            assertThat(entries.filter(Files::isRegularFile).filter(p -> !p.endsWith(".copy.lock"))).containsExactly(source.path());
        }
    }
}
