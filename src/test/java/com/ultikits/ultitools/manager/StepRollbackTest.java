package com.ultikits.ultitools.manager;

import static com.ultikits.ultitools.utils.ModuleUpdateFixtures.bind;
import static com.ultikits.ultitools.utils.ModuleUpdateFixtures.catalogue;
import static com.ultikits.ultitools.utils.ModuleUpdateFixtures.crashingAt;
import static com.ultikits.ultitools.utils.ModuleUpdateFixtures.dataFolderIn;
import static com.ultikits.ultitools.utils.ModuleUpdateFixtures.downloading;
import static com.ultikits.ultitools.utils.ModuleUpdateFixtures.loadedModule;
import static com.ultikits.ultitools.utils.ModuleUpdateFixtures.moduleJar;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import com.google.gson.JsonParser;
import com.ultikits.ultitools.interfaces.impl.data.StoredData;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import com.ultikits.ultitools.utils.ModuleFileTransactions;
import com.ultikits.ultitools.utils.TestLogCapture;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.util.List;
import java.util.Set;
import java.util.logging.Handler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class StepRollbackTest {
    @TempDir Path server;
    private Path core;
    private Path oldJar;
    private Path newJar;
    private Path journal;
    private ModuleFileTransactions tx;

    @BeforeEach
    void apply() throws Exception {
        core = dataFolderIn(server.toFile()).toPath();
        var modules = ModuleFileTransactions.modulesFolder(core.toFile()).toPath();
        oldJar = moduleJar(modules.resolve("demo-1.0.jar").toFile(), "Demo", "1.0", "demo").toPath();
        newJar = modules.resolve("demo-1.1.jar");
        var old = loadedModule("Demo", "1.0", "demo");
        tx = new ModuleFileTransactions(core.toFile());
        tx.stageUpdate("demo", List.of(old), x -> oldJar.toFile(), catalogue("demo", "1.1"),
                downloading("Demo", "1.1", "demo"));
        tx.applyBeforeLoad();
        assertThat(newJar).isRegularFile();
        try (var files = Files.list(ModuleFileTransactions.transactionsFolder(core.toFile()).toPath())) {
            journal = files.filter(f -> f.toString().endsWith(".json")).findFirst().orElseThrow();
        }
    }

    private StepBackup save(Path path, String store, StepBackup.Copy copy) throws Exception {
        var data = new StoredData("Demo", "1.1", true, path);
        var source = new DataSnapshots.Source("module:Demo", "1.1", data, "unused");
        var snapshot = StepBackup.save(core.resolve("step-backups"), source, store, List.of("credit"), 0, copy, true);
        var module = loadedModule("Demo", "1.1", "demo");
        bind(tx, module, newJar.toFile()).accept(snapshot.directory().getFileName().toString().substring(6));
        assertThat(snapshot.directory().resolve("upm.pin")).isRegularFile();
        assertThat(Files.readString(journal)).contains("stepBackup");
        return snapshot;
    }

    private Path db() throws Exception {
        return Files.createDirectories(core.resolve("sqliteDB")).resolve("Demo.db");
    }

    private String state() throws Exception {
        return JsonParser.parseString(Files.readString(journal)).getAsJsonObject().get("state").getAsString();
    }

    @Test
    void onlyBoundRecordsUseStatesUnknownTo716() throws Exception {
        assertThat(state()).isEqualTo("APPLIED");
        var path = Files.writeString(db(), "before");
        save(path, "sqlite", t -> Files.copy(path, t));
        assertThat(state()).isEqualTo("DATA_APPLIED");
        tx.observeAfterLoad(List.of(), m -> null);
        assertThat(state()).isEqualTo("DATA_ROLLING_BACK");
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    void confirmationSurvivesAnUnwritableJournalParent(boolean blockMarkerUntilShutdown) throws Exception {
        var path = Files.writeString(db(), "before");
        save(path, "sqlite", t -> Files.copy(path, t));
        var folder = journal.getParent();
        var work = folder.resolve(journal.getFileName().toString().replace(".json", ""));
        var permissions = Files.getPosixFilePermissions(folder);
        var original = Files.getPosixFilePermissions(work);
        try {
            Files.setPosixFilePermissions(folder, java.nio.file.attribute.PosixFilePermissions.fromString("r-x------"));
            if (blockMarkerUntilShutdown) {
                Files.setPosixFilePermissions(work, Files.getPosixFilePermissions(folder));
            }
            tx.observeAfterLoad(List.of(loadedModule("Demo", "1.1", "demo")), m -> newJar.toFile());
        } finally {
            Files.setPosixFilePermissions(work, original);
            Files.setPosixFilePermissions(folder, permissions);
        }
        Files.writeString(path, "later writes");
        if (blockMarkerUntilShutdown) {
            tx.retryDataConfirmations();
        }
        restart();
        assertThat(path).hasContent("later writes");
        assertThat(newJar).isRegularFile();
        assertThat(journal).doesNotExist();
    }

    @Test
    void committedJarChangedBeforeCleanupDoesNotRequestDataRollback() throws Exception {
        var path = Files.writeString(db(), "before");
        save(path, "sqlite", t -> Files.copy(path, t));
        var record = JsonParser.parseString(Files.readString(journal)).getAsJsonObject();
        record.addProperty("state", "DATA_COMMITTING");
        Files.writeString(journal, record.toString());
        Files.writeString(newJar, "operator replacement");
        restart();
        assertThat(state()).isEqualTo("NEEDS_OPERATOR");
        var next = new ModuleFileTransactions(core.toFile());
        next.applyBeforeLoad();
        next.requireDataReady("Demo");
    }

    @Test
    void linkedParentReportsThePathAndAction() throws Exception {
        var link = Files.createSymbolicLink(core.resolve("sqliteDB"), Files.createDirectory(server.resolve("disk")));
        var path = Files.writeString(link.resolve("Demo.db"), "before");
        assertThatThrownBy(() -> save(path, "sqlite", t -> Files.copy(path, t)))
                .hasMessageContaining("Replace the symbolic link at " + link);
    }

    @Test
    void loadedUpdateKeepsConvertedRowsAndReleasesCopy() throws Exception {
        Path db = Files.writeString(db(), "before");
        var backup = save(db, "sqlite", target -> Files.copy(db, target));
        Files.writeString(db, "after");
        tx.observeAfterLoad(List.of(loadedModule("Demo", "1.1", "demo")), m -> newJar.toFile());
        restart();
        assertThat(newJar).isRegularFile();
        assertThat(oldJar).doesNotExist();
        assertThat(db).hasContent("after");
        assertThat(backup.directory().resolve("upm.pin")).doesNotExist();
        assertThat(backup.directory().resolve("data.db")).hasContent("before");
    }

    @Test
    void observedFailureDefersLocalRecoveryAndNeverReplaysItAfterDurableRestoration() throws Exception {
        Path db = Files.writeString(db(), "before");
        var backup = save(db, "sqlite", target -> Files.copy(db, target));
        Files.writeString(db, "after");
        var other = Files.writeString(db.resolveSibling("Other.db"), "untouched");
        var sidecars = List.of(Path.of(db + "-wal"), Path.of(db + "-shm"), Path.of(db + "-journal"));
        for (var file : sidecars) {
            Files.writeString(file, "after");
        }
        tx.observeAfterLoad(List.of(), m -> null);
        assertThat(newJar).doesNotExist();
        assertThat(oldJar).doesNotExist();
        assertThat(db).hasContent("after");
        assertThat(Files.readString(journal)).contains("ROLLING_BACK");
        assertThatThrownBy(() -> tx.requireDataReady("demo")).hasMessageContaining("restart");
        assertThatThrownBy(() -> crashingAt(core.toFile(), "after-data-isolation").applyBeforeLoad())
                .hasMessageContaining("crashed at after-data-isolation");
        assertThat(db).doesNotExist();
        assertThat(oldJar).doesNotExist();
        assertThatThrownBy(() -> crashingAt(core.toFile(), "after-data-restored").applyBeforeLoad())
                .hasMessageContaining("crashed at after-data-restored");
        assertThat(db).hasContent("before");
        assertThat(oldJar).doesNotExist();
        for (var file : sidecars) {
            assertThat(file).doesNotExist();
        }
        Files.writeString(db, "later");
        restart();
        assertThat(db).hasContent("later");
        assertThat(other).hasContent("untouched");
        assertThat(oldJar).isRegularFile();
        assertThat(journal).doesNotExist();
        assertThat(backup.directory().resolve("upm.pin")).doesNotExist();
    }

    @Test
    void unconfirmedJsonRestoresPriorHistoryAndNonRowFilesButNotRedo() throws Exception {
        Path folder = Files.createDirectories(core.resolve("data/Demo"));
        Path row = Files.createDirectories(folder.resolve("items")).resolve("one.json");
        Files.writeString(row, "{}");
        save(folder, "json", file -> {
            try (var zip = new ZipOutputStream(Files.newOutputStream(file))) {
                for (String name : List.of("items", "ultitools_data_steps")) {
                    zip.putNextEntry(new ZipEntry(name + "/"));
                    zip.putNextEntry(new ZipEntry(name + "/one.json"));
                    zip.write("{}".getBytes(java.nio.charset.StandardCharsets.UTF_8));
                }
            }
        });
        Files.writeString(row, "converted");
        Files.writeString(row.resolveSibling("other.json"), "new");
        var extra = Files.writeString(row.resolveSibling("other.txt"), "keep");
        Files.setPosixFilePermissions(extra, Set.of(PosixFilePermission.OWNER_READ));
        var config = Files.writeString(folder.resolve("other.json"), "keep too");
        var redo = Files.createDirectories(folder.resolve(".ultitools-journal")).resolve("redo");
        Files.writeString(redo, "converted");
        assertThatThrownBy(() -> crashingAt(core.toFile(), "after-data-isolation").applyBeforeLoad())
                .hasMessageContaining("crashed at after-data-isolation");
        assertThat(oldJar).doesNotExist();
        assertThat(folder).doesNotExist();
        restart();
        try (var files = Files.walk(core.resolve("data"))) {
            assertThat(files.filter(path -> path.endsWith("next"))).isEmpty();
        }
        assertThat(row).hasContent("{}");
        assertThat(folder.resolve("ultitools_data_steps/one.json")).hasContent("{}");
        assertThat(extra).hasContent("keep");
        assertThat(config).hasContent("keep too");
        assertThat(row.resolveSibling("other.json")).doesNotExist();
        assertThat(redo).doesNotExist();
        assertThat(oldJar).isRegularFile();
        assertThat(newJar).doesNotExist();
    }

    @Test
    void unsafeZipCannotLeaveTheStagingDirectory() throws Exception {
        Path folder = Files.createDirectories(core.resolve("data/Demo"));
        Path config = Files.writeString(folder.resolve("other.json"), "keep");
        save(folder, "json", file -> {
            try (var zip = new ZipOutputStream(Files.newOutputStream(file))) {
                zip.putNextEntry(new ZipEntry("../outside.json"));
                zip.write(1);
            }
        });
        restart();
        assertThat(config).hasContent("keep");
        assertThat(oldJar).doesNotExist();
        assertThat(journal).isRegularFile();
        try (var files = Files.walk(server)) {
            assertThat(files.noneMatch(p -> p.endsWith("outside.json"))).isTrue();
        }
    }

    @Test
    void formerlyAbsentSourceStaysAbsent() throws Exception {
        Path db = db();
        save(db, "sqlite", target -> { throw new AssertionError(); });
        Files.writeString(db, "created");
        restart();
        assertThat(db).doesNotExist();
        assertThat(oldJar).isRegularFile();
    }

    @Test
    void warnsBeforeIsolatingConvertedData() throws Exception {
        Path path = Files.writeString(db(), "before");
        var saved = save(path, "sqlite", t -> Files.copy(path, t));
        String hash = saved.directory().getFileName().toString().substring(6);
        Files.writeString(path, "converted");
        var handler = mock(Handler.class);
        try (var logs = new TestLogCapture()) {
            logs.attachAtAllLevels(StepRestore.class, handler);
            StepRestore.restore(core, "Demo", hash, () -> verify(handler).publish(argThat(record ->
                    record.getMessage().equals("Restoring pre-update data for Demo. "
                            + "Large datasets may take tens of seconds. Do not stop the server."))));
        }
        assertThat(path).hasContent("before");
    }

    @Test
    void repeatedPublicationDoesNotAccumulateCopiesOrOverwriteConvertedData() throws Exception {
        Path path = Files.writeString(db(), "before");
        var saved = save(path, "sqlite", t -> Files.copy(path, t));
        var hash = saved.directory().getFileName().toString().substring(6);
        Files.writeString(path, "converted");
        for (int i = 0; i < 3; i++) {
            StepRestore.restore(core, "Demo", hash, () -> { });
        }
        var folder = path.resolveSibling(".step-rollback-" + hash);
        assertThat(folder.resolve("converted")).hasContent("converted");
        assertThat(path).hasContent("before");
        try (var files = Files.list(folder)) {
            assertThat(files.map(f -> f.getFileName().toString())).containsOnly("converted", ".restore.lock", ".scratch");
        }
    }

    @Test
    void damagedCopyStopsRecoveryUntilRepaired() throws Exception {
        var db = Files.writeString(db(), "before");
        var backup = save(db, "sqlite", target -> Files.copy(db, target));
        Files.writeString(db, "after");
        var copy = Files.writeString(backup.directory().resolve("data.db"), "bad");
        restart();
        assertThat(db).hasContent("after");
        assertThat(oldJar).doesNotExist();
        assertThat(newJar).doesNotExist();
        assertThat(journal).isRegularFile();
        Files.writeString(copy, "before");
        restart();
        assertThat(db).hasContent("before");
        assertThat(oldJar).isRegularFile();
    }

    @Test
    void linksCannotRedirectRollback() throws Exception {
        Path db = Files.writeString(db(), "before");
        save(db, "sqlite", target -> Files.copy(db, target));
        var elsewhere = Files.move(db, server.resolve("unrelated"));
        Files.createSymbolicLink(db, elsewhere);
        restart();
        assertThat(db).isSymbolicLink();
        assertThat(elsewhere).hasContent("before");
        assertThat(oldJar).doesNotExist();
    }

    @Test
    void mismatchedJarOrIdentityCannotBind() throws Exception {
        var module = loadedModule("Demo", "1.1", "demo");
        assertThatThrownBy(() -> bind(tx, module, oldJar.toFile())).hasMessageContaining("does not match");
        assertThatThrownBy(() -> bind(tx, loadedModule("Different", "1.1", "demo"), newJar.toFile()))
                .hasMessageContaining("does not match");
        Files.writeString(newJar, "changed");
        assertThatThrownBy(() -> bind(tx, module, newJar.toFile()).accept("a".repeat(64)))
                .hasMessageContaining("Cannot bind");
        assertThat(Files.readString(journal)).doesNotContain("stepBackup");
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"staged", "old"})
    void jarChangedWhileTheBackupWasSavedCannotBind(String which) throws Exception {
        Path work = journal.resolveSibling(journal.getFileName().toString().replace(".json", ""));
        Path changed = newJar;
        if (which.equals("old")) {
            try (var files = Files.walk(work)) {
                changed = files.filter(file -> file.endsWith("demo-1.0.jar")).findFirst().orElseThrow();
            }
        }
        Path jar = changed;
        Path db = Files.writeString(db(), "before");
        assertThatThrownBy(() -> save(db, "sqlite", target -> {
            Files.copy(db, target);
            Files.writeString(jar, "changed");
        })).hasMessageContaining("Cannot bind data backup for Demo: Staged update changed");
        assertThat(state()).isEqualTo("APPLIED");
        assertThat(Files.readString(journal)).doesNotContain("stepBackup");
        try (var files = Files.walk(work)) {
            assertThat(files).noneMatch(file -> file.getFileName().toString().startsWith("awaiting-"));
        }
        try (var files = Files.walk(core.resolve("step-backups"))) {
            assertThat(files).noneMatch(file -> file.endsWith("upm.pin"));
        }
    }

    private void restart() {
        new ModuleFileTransactions(core.toFile()).applyBeforeLoad();
    }

    @Test
    void missingPairedCopyKeepsOldJarOutAndRecordRetryable() throws Exception {
        var record = JsonParser.parseString(Files.readString(journal)).getAsJsonObject();
        record.addProperty("stepBackup", "a".repeat(64));
        Files.writeString(journal, record.toString());
        restart();
        assertThat(oldJar).doesNotExist();
        assertThat(newJar).doesNotExist();
        assertThat(Files.readString(journal)).contains("ROLLING_BACK", "a".repeat(64));
    }
}
