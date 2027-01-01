package com.ultikits.ultitools.manager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ultikits.ultitools.interfaces.impl.data.StoredData;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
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
        var source = source();
        return StepBackup.save(folder, source, "sqlite", List.of("first", step), done,
                to -> Files.copy(source.path(), to));
    }

    @Test
    void neverReplacesTheFirstCopyWhenRetryingAPartiallyCommittedUpgrade() throws Exception {
        var first = save("second", 0);
        assertThat(save("second", 1)).isEqualTo(first);
        first.finish();
        assertThat(save("second", 0).directory()).isNotEqualTo(first.directory());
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
    void interruptedCopyPublishesNothing() throws Exception {
        var source = source();
        assertThatThrownBy(() -> StepBackup.save(folder, source, "sqlite", List.of("a"), 0, target -> {
            Files.writeString(target, "partial");
            throw new IOException("disk full");
        })).hasMessage("disk full");
        try (var entries = Files.walk(folder)) {
            assertThat(entries.filter(Files::isRegularFile)).containsExactly(source.path());
        }
    }
}
