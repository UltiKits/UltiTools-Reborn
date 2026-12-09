package com.ultikits.ultitools.config.document;

import static com.ultikits.ultitools.text.ModuleTextStubs.stubModuleTexts;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.CopyOption;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.Optional;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import com.google.gson.JsonObject;
import com.ultikits.ultitools.abstracts.AbstractConfigEntity;
import com.ultikits.ultitools.abstracts.ConfigFileStubs;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.annotations.ConfigEntity;
import com.ultikits.ultitools.annotations.ConfigEntry;
import com.ultikits.ultitools.config.ConfigWriteRefusedException;
import com.ultikits.ultitools.config.OperatorFiles;
import com.ultikits.ultitools.manager.ConfigManager;
import com.ultikits.ultitools.utils.TestHelper;

/**
 * UltiKits/UltiTools-Reborn#622 and #582 comment 4 item 2: when the backed in-place fallback of a write fails after the
 * target was opened, the framework puts the file back from its framework backup before it reports the failure, so the
 * file holds what it held before the write and agrees with a caller that rolls back on the documented
 * {@code IOException}. If putting it back fails too, one SEVERE names the file and the backup (never a value), the backup
 * is kept, and the entity treats the file as changed since it was read, so no later save or operator write writes over
 * it until a reload reads it again.
 * <p>
 * Why it cannot overwrite operator content: the restore writes back exactly the bytes the target held immediately
 * before this write opened it, which are the bytes the framework backup holds.
 */
@DisplayName("A failed in-place fallback puts the file back from its backup (#622, #582)")
@ExtendWith(TestHelper.UltiToolsStateExtension.class)
class InPlaceFallbackRestoreTest {

    /**
     * The logger this test captures from, held strongly for the whole run. {@code LogManager} keeps named loggers
     * only weakly, so one looked up in {@code setUp()} and not referenced again can be collected before the code
     * under test first asks for it; that code then gets a fresh logger without this test's handler.
     */
    private static final Logger CAPTURED_LOGGER = Logger.getLogger("com.ultikits");

    private static final String ORIGINAL_VALUE = "original-motd-4b1e";
    private static final String NEW_VALUE = "new-motd-9d2a";
    private static final String TEXT = "# Gate settings\nmotd: " + ORIGINAL_VALUE + "\nlimit: 5\n";
    private static final String OPERATOR_TEXT = "# Gate settings\nmotd: operator-motd-7c3f\nlimit: 5\n# saved by hand\n";

    @TempDir
    Path tempDir;
    private UltiToolsPlugin plugin;
    private Faults faults;
    private MockedStatic<AtomicConfigWriter> writer;
    private final List<LogRecord> logged = Collections.synchronizedList(new ArrayList<LogRecord>());
    private final Handler capture = new Handler() {
        @Override
        public void publish(LogRecord record) {
            if (record.getLevel().intValue() >= Level.WARNING.intValue()) {
                logged.add(record);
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

    @ConfigEntity("commented.yml")
    public static class Commented extends AbstractConfigEntity {
        @ConfigEntry(path = "interval", comment = "{fx.interval}", previousComments = {"Old interval text"})
        int interval = 300;
        @ConfigEntry(path = "name") String name = "lobby";

        public Commented(String path) {
            super(path);
        }
    }

    @ConfigEntity("gate.yml")
    public static class Gate extends AbstractConfigEntity {
        @ConfigEntry(path = "motd") String motd = "default-motd";
        @ConfigEntry(path = "limit") int limit = 5;

        public Gate(String path) {
            super(path);
        }
    }

    /** A step a test runs at a hook of {@link Faults}, given the configuration file the hook concerns. */
    interface FileAction {
        void run(Path file) throws IOException;
    }

    /**
     * Refuses the atomic move onto a configuration file (so the backed in-place fallback runs) and fails chosen steps of
     * the in-place writes to the target, counted by target open. Two optional hooks let a test act as the operator at an
     * exact moment: right after the framework backup of a target is deleted (the target was just put back), and when a
     * chosen target open is failed (a put-back is failing); both are off unless set, and count how often they ran.
     */
    static final class Faults implements AtomicConfigWriter.FileOperations {
        private int targetOpens;
        private FileChannel target;
        int failForceAtOpen;
        int failOpenAt;
        int failWriteAtOpen;
        final java.util.Set<Integer> forceFailures = new java.util.HashSet<>();
        final java.util.Set<Integer> openFailures = new java.util.HashSet<>();
        /** Runs once, on the target, after the first framework backup deletion. */
        FileAction afterBackupDeleted;
        int backupDeletedActions;
        /** Runs on the target when an open is failed, before the failure is thrown. */
        FileAction onFailedOpen;
        int failedOpenActions;

        @Override
        public void delete(Path file) throws IOException {
            Files.deleteIfExists(file);
            String name = file.getFileName().toString();
            if (afterBackupDeleted != null && backupDeletedActions == 0
                    && name.matches(".*\\.ultitools-backup-[0-9a-f]{16}")) {
                backupDeletedActions++;
                afterBackupDeleted.run(file.resolveSibling(name.substring(0, name.indexOf(".ultitools-backup-"))));
            }
        }

        @Override
        public void move(Path source, Path destination, CopyOption... options) throws IOException {
            if (!destination.getFileName().toString().contains(".ultitools-backup-")) {
                throw new AtomicMoveNotSupportedException(source.toString(), destination.toString(), "injected");
            }
            Files.move(source, destination, options);
        }

        @Override
        public FileChannel openTarget(Path file) throws IOException {
            targetOpens++;
            if (targetOpens == failOpenAt || openFailures.contains(targetOpens)) {
                if (onFailedOpen != null) {
                    failedOpenActions++;
                    onFailedOpen.run(file);
                }
                throw new IOException("injected open failure");
            }
            target = FileChannel.open(file, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING);
            return target;
        }

        @Override
        public void write(FileChannel channel, java.nio.ByteBuffer data) throws IOException {
            if (channel.equals(target) && targetOpens == failWriteAtOpen) {
                java.nio.ByteBuffer half = data.duplicate();
                half.limit(half.position() + Math.max(1, half.remaining() / 2));
                channel.write(half);
                data.position(half.position());
                throw new IOException("injected write failure after part of the bytes");
            }
            channel.write(data);
        }

        @Override
        public void force(FileChannel channel) throws IOException {
            if (channel.equals(target) && (targetOpens == failForceAtOpen || forceFailures.contains(targetOpens))) {
                throw new IOException("injected force failure");
            }
            channel.force(true);
        }
    }

    @BeforeEach
    void setUp() throws ReflectiveOperationException {
        clearLeakedUltiToolsInstance();
        plugin = Mockito.mock(UltiToolsPlugin.class);
        lenient().when(plugin.getPluginName()).thenReturn("RestoreModule");
        lenient().when(plugin.getResourceFolderPath()).thenReturn(tempDir.toString());
        ConfigFileStubs.stubConfigFolder(plugin, tempDir.toFile());
        CAPTURED_LOGGER.addHandler(capture);
    }

    /**
     * Clears a mocked {@code UltiTools} instance an earlier test class in the same fork left behind (gate-1 F1): with one,
     * the framework logs through the mock's {@code getLogger()}, which is {@code null}, instead of its own logger.
     */
    @SuppressWarnings("PMD.AvoidAccessibilityAlteration") // the framework singleton is a private static field
    private static void clearLeakedUltiToolsInstance() throws ReflectiveOperationException {
        java.lang.reflect.Field instance = com.ultikits.ultitools.UltiTools.class.getDeclaredField("ultiTools");
        instance.setAccessible(true);
        instance.set(null, null);
    }

    @AfterEach
    void tearDown() {
        if (writer != null) {
            writer.close();
        }
        CAPTURED_LOGGER.removeHandler(capture);
    }

    /** Routes every atomic write of the framework through {@link Faults}. */
    private void injectFaults() {
        faults = new Faults();
        writer = Mockito.mockStatic(AtomicConfigWriter.class, Mockito.CALLS_REAL_METHODS);
        writer.when(() -> AtomicConfigWriter.stage(any(Path.class), anyString()))
                .thenAnswer(call -> AtomicConfigWriter.stage(call.<Path>getArgument(0), call.<String>getArgument(1), faults));
        writer.when(() -> AtomicConfigWriter.write(any(Path.class), anyString())).thenAnswer(call -> {
            AtomicConfigWriter.write(call.<Path>getArgument(0), call.<String>getArgument(1), faults);
            return null;
        });
    }

    private void stopFaults() {
        writer.close();
        writer = null;
    }

    @Test
    @DisplayName("#622: a single operator write whose in-place force fails leaves the file as it was, and no backup")
    void singleWriteIsPutBack() throws Exception {
        Gate gate = loaded("gate.yml");
        injectFaults();
        faults.failForceAtOpen = 1;

        gate.motd = NEW_VALUE;
        Throwable thrown = catchThrowable(() -> gate.saveOperatorChange("motd"));
        // The module follows the documented contract: on the IOException it rolls its change back.
        gate.motd = ORIGINAL_VALUE;

        assertThat(thrown).isInstanceOf(IOException.class).isNotInstanceOf(ConfigWriteRefusedException.class);
        assertThat(read("gate.yml")).as("the file holds what it held before the write").isEqualTo(TEXT);
        assertThat(backups()).as("the backup is removed once the file is put back").isEmpty();
        assertThat(gate.isFileModifiedSinceSnapshot()).isFalse();
        assertThat(severe()).isEmpty();

        stopFaults();
        gate.motd = "later-value";
        gate.saveOperatorChange("motd");
        assertThat(read("gate.yml")).isEqualTo(TEXT.replace(ORIGINAL_VALUE, "later-value"));
    }

    @Test
    @DisplayName("#622: a torn in-place write (failing after half the bytes) is put back too")
    void tornWriteIsPutBack() throws Exception {
        Gate gate = loaded("gate.yml");
        injectFaults();
        faults.failWriteAtOpen = 1;

        gate.motd = NEW_VALUE;
        Throwable thrown = catchThrowable(() -> gate.saveOperatorChange("motd"));

        assertThat(thrown).isInstanceOf(IOException.class);
        assertThat(read("gate.yml")).isEqualTo(TEXT);
        assertThat(backups()).isEmpty();
    }

    @Test
    @DisplayName("#622: OperatorFiles.write under the same failure leaves the file as it was")
    void operatorFileWriteIsPutBack() throws Exception {
        Files.write(tempDir.resolve("kit.yml"), "# my kit\nitems: [a]\nnote: keep\n".getBytes(StandardCharsets.UTF_8));
        OperatorFiles.Snapshot snapshot = OperatorFiles.read(tempDir.resolve("kit.yml").toFile());
        injectFaults();
        faults.failForceAtOpen = 1;

        Throwable thrown = catchThrowable(() -> OperatorFiles.write(snapshot,
                Collections.singletonMap(Collections.singletonList("items"), (Object) Collections.singletonList("b"))));

        assertThat(thrown).isInstanceOf(IOException.class);
        assertThat(read("kit.yml")).isEqualTo("# my kit\nitems: [a]\nnote: keep\n");
        assertThat(backups()).isEmpty();
    }

    @Test
    @DisplayName("#582 item 2: a panel batch whose second file fails in place puts every opened file back and fails")
    void panelBatchPutsEveryOpenedFileBack() throws Exception {
        write("a.yml", TEXT);
        write("b.yml", TEXT);
        ConfigManager manager = new ConfigManager();
        Gate first = new Gate("a.yml");
        Gate second = new Gate("b.yml");
        manager.register(plugin, first);
        manager.register(plugin, second);
        JsonObject edit = new JsonObject();
        edit.addProperty("motd", NEW_VALUE);
        JsonObject files = new JsonObject();
        files.add("a.yml", edit);
        files.add("b.yml", edit);
        JsonObject root = new JsonObject();
        root.add("RestoreModule", files);
        injectFaults();
        faults.failForceAtOpen = 2;

        Throwable thrown = catchThrowable(() -> manager.loadFromJson(root.toString()));

        assertThat(thrown).as("the batch reports failure").isInstanceOf(IOException.class);
        assertThat(read("a.yml")).isEqualTo(TEXT);
        assertThat(read("b.yml")).isEqualTo(TEXT);
        assertThat(first.motd).isEqualTo(ORIGINAL_VALUE);
        assertThat(second.motd).isEqualTo(ORIGINAL_VALUE);
        assertThat(backups()).as("the failed file's backup is removed once it is put back; the file the batch"
                + " replaced and then rolled back keeps its backup until the next load, as any in-place write does")
                .hasSize(1);
    }

    @Test
    @DisplayName("#622: when putting the file back fails too, one SEVERE names file and backup, and the file is protected")
    void failedRestoreIsReportedAndProtectsTheFile() throws Exception {
        Gate gate = loaded("gate.yml");
        injectFaults();
        faults.failForceAtOpen = 1;
        faults.failOpenAt = 2;

        gate.motd = NEW_VALUE;
        Throwable thrown = catchThrowable(() -> gate.saveOperatorChange("motd"));
        gate.motd = ORIGINAL_VALUE;
        stopFaults();

        assertThat(thrown).isInstanceOf(IOException.class);
        List<Path> backups = backups();
        assertThat(backups).as("the backup is kept for the operator").hasSize(1);
        assertThat(read(backups.get(0).getFileName().toString())).isEqualTo(TEXT);
        List<LogRecord> severe = severe();
        assertThat(severe).hasSize(1);
        assertThat(severe.get(0).getMessage()).contains(tempDir.resolve("gate.yml").toAbsolutePath().toString())
                .contains(backups.get(0).toString()).doesNotContain(ORIGINAL_VALUE).doesNotContain(NEW_VALUE);
        assertThat(messages()).noneMatch(message -> message.contains(NEW_VALUE) || message.contains(ORIGINAL_VALUE));
        assertThat(gate.isFileModifiedSinceSnapshot()).as("the entity treats the file as changed since read").isTrue();

        String onDisk = read("gate.yml");
        gate.limit = 9;
        Throwable later = catchThrowable(() -> gate.saveOperatorChange("limit"));
        assertThat(later).isInstanceOf(ConfigWriteRefusedException.class);
        assertThat(((ConfigWriteRefusedException) later).getReason()).contains("changed since it was read");
        gate.save();
        assertThat(read("gate.yml")).as("neither an operator write nor a save writes over it").isEqualTo(onDisk);

        gate.reload();
        assertThat(gate.isFileModifiedSinceSnapshot()).as("a reload reads the file again").isFalse();
        assertThat(backups).allMatch(Files::exists);
    }

    // ------------------------------------------- every consumer of "the file could not be put back" (#622 signal)

    @Test
    @DisplayName("not put back: a panel edit is refused and the comment refresh writes nothing until a reload")
    void notPutBackRefusesPanelEditsAndCommentRefresh() throws Exception {
        var texts = stubModuleTexts(plugin);
        lenient().when(texts.resolve("fx.interval")).thenReturn(Optional.of("New interval text"));
        write("commented.yml", "# Old interval text\ninterval: 300\nname: lobby\n");
        Commented config = new Commented("commented.yml");
        config.init(plugin);
        assertThat(read("commented.yml")).as("precondition: the comment follows the language")
                .isEqualTo("# New interval text\ninterval: 300\nname: lobby\n");
        injectFaults();
        faults.failForceAtOpen = 1;
        faults.failOpenAt = 2;

        config.name = "renamed-value";
        assertThat(catchThrowable(() -> config.saveOperatorChange("name"))).isInstanceOf(IOException.class);
        config.name = "lobby";
        stopFaults();
        String onDisk = read("commented.yml");

        JsonObject edit = new JsonObject();
        edit.addProperty("interval", 60);
        Throwable panel = catchThrowable(() -> config.updateProperties(edit));
        assertThat(panel).isInstanceOf(ConfigWriteRefusedException.class);
        assertThat(((ConfigWriteRefusedException) panel).getReason()).contains("changed since it was read");
        assertThat(config.interval).as("the panel value is rolled back").isEqualTo(300);
        lenient().when(texts.resolve("fx.interval")).thenReturn(Optional.of("Newer interval text"));
        config.refreshFrameworkComments();
        assertThat(read("commented.yml")).as("neither a panel edit nor the comment refresh writes").isEqualTo(onDisk);
    }

    @Test
    @DisplayName("not put back during the start-up insert: init fails and the entity treats the file as changed")
    void notPutBackAtStartUpInsert() throws Exception {
        write("gate.yml", "# Gate settings\nmotd: " + ORIGINAL_VALUE + "\n");
        Gate gate = new Gate("gate.yml");
        injectFaults();
        faults.failForceAtOpen = 1;
        faults.failOpenAt = 2;

        assertThat(catchThrowable(() -> gate.init(plugin))).isInstanceOf(IOException.class);

        assertThat(severe()).hasSize(1);
        assertThat(gate.isFileModifiedSinceSnapshot()).isTrue();
    }

    @Test
    @DisplayName("not put back during the comment-only write at load: no exception, and every later write is refused")
    void notPutBackAtCommentWriteOnLoad() throws Exception {
        var texts = stubModuleTexts(plugin);
        lenient().when(texts.resolve("fx.interval")).thenReturn(Optional.of("New interval text"));
        write("commented.yml", "# Old interval text\ninterval: 300\nname: lobby\n");
        Commented config = new Commented("commented.yml");
        injectFaults();
        faults.failForceAtOpen = 1;
        faults.failOpenAt = 2;

        config.init(plugin);
        stopFaults();

        assertThat(severe()).hasSize(1);
        assertThat(config.isFileModifiedSinceSnapshot()).isTrue();
        config.name = "renamed-value";
        assertThat(catchThrowable(() -> config.saveOperatorChange("name"))).isInstanceOf(ConfigWriteRefusedException.class);
    }

    @Test
    @DisplayName("not put back during the registration batch flush: the flush fails and the file is treated as changed")
    void notPutBackAtBatchFlush() throws Exception {
        write("gate.yml", "# Gate settings\nmotd: " + ORIGINAL_VALUE + "\n");
        Gate gate = new Gate("gate.yml");
        gate.initForBatch(plugin);
        injectFaults();
        faults.failForceAtOpen = 1;
        faults.failOpenAt = 2;

        assertThat(catchThrowable(gate::flushInitializationWrite)).isInstanceOf(IOException.class);

        assertThat(severe()).hasSize(1);
        assertThat(gate.isFileModifiedSinceSnapshot()).isTrue();
    }

    @Test
    @DisplayName("not put back while a panel batch rolls back a file it replaced: that entity treats its file as changed")
    void notPutBackDuringBatchRollback() throws Exception {
        write("a.yml", TEXT);
        write("b.yml", TEXT);
        ConfigManager manager = new ConfigManager();
        Gate first = new Gate("a.yml");
        Gate second = new Gate("b.yml");
        manager.register(plugin, first);
        manager.register(plugin, second);
        JsonObject edit = new JsonObject();
        edit.addProperty("motd", NEW_VALUE);
        JsonObject files = new JsonObject();
        files.add("a.yml", edit);
        files.add("b.yml", edit);
        JsonObject root = new JsonObject();
        root.add("RestoreModule", files);
        injectFaults();
        // Open 1: the first file is replaced. Open 2: the second fails and open 3 puts it back. Open 4: the rollback of
        // the first file fails, and open 5, putting that back, fails too.
        faults.forceFailures.add(2);
        faults.forceFailures.add(4);
        faults.openFailures.add(5);

        Throwable thrown = catchThrowable(() -> manager.loadFromJson(root.toString()));

        assertThat(thrown).isInstanceOf(IOException.class);
        assertThat(read("b.yml")).isEqualTo(TEXT);
        assertThat(severe()).hasSize(1);
        assertThat(first.isFileModifiedSinceSnapshot()).isTrue();
        assertThat(second.isFileModifiedSinceSnapshot()).isFalse();
    }

    @Test
    @DisplayName("not put back during a module save: save fails and the entity treats the file as changed")
    void notPutBackAtModuleSave() throws Exception {
        Gate gate = loaded("gate.yml");
        injectFaults();
        faults.failForceAtOpen = 1;
        faults.failOpenAt = 2;

        gate.motd = NEW_VALUE;
        assertThat(catchThrowable(gate::save)).isInstanceOf(IOException.class);

        assertThat(severe()).hasSize(1);
        assertThat(gate.isFileModifiedSinceSnapshot()).isTrue();
    }

    @Test
    @DisplayName("not put back while a panel batch commits a file: that entity treats its file as changed")
    void notPutBackAtBatchCommit() throws Exception {
        write("a.yml", TEXT);
        ConfigManager manager = new ConfigManager();
        Gate only = new Gate("a.yml");
        manager.register(plugin, only);
        JsonObject edit = new JsonObject();
        edit.addProperty("motd", NEW_VALUE);
        JsonObject files = new JsonObject();
        files.add("a.yml", edit);
        JsonObject root = new JsonObject();
        root.add("RestoreModule", files);
        injectFaults();
        faults.failForceAtOpen = 1;
        faults.failOpenAt = 2;

        assertThat(catchThrowable(() -> manager.loadFromJson(root.toString()))).isInstanceOf(IOException.class);

        assertThat(severe()).hasSize(1);
        assertThat(only.motd).isEqualTo(ORIGINAL_VALUE);
        assertThat(only.isFileModifiedSinceSnapshot()).isTrue();
    }

    // ------------------------------------- #673 case 13: the batch rollback acts only on bytes the write still owns

    @Test
    @DisplayName("#673: a file put back after its failed in-place write is not rewritten: the operator's later save is kept")
    void putBackThenOperatorSaveSurvivesBatchRollback() throws Exception {
        write("a.yml", TEXT);
        write("b.yml", TEXT);
        ConfigManager manager = new ConfigManager();
        Gate first = new Gate("a.yml");
        Gate second = new Gate("b.yml");
        manager.register(plugin, first);
        manager.register(plugin, second);
        JsonObject edit = new JsonObject();
        edit.addProperty("motd", NEW_VALUE);
        JsonObject files = new JsonObject();
        files.add("a.yml", edit);
        files.add("b.yml", edit);
        JsonObject root = new JsonObject();
        root.add("RestoreModule", files);
        injectFaults();
        // Open 1: the first committed file is replaced. Open 2: the second fails its force and open 3 puts it back; once
        // its backup is deleted the operator saves that file, before the batch rolls back.
        faults.failForceAtOpen = 2;
        Path[] saved = new Path[1];
        faults.afterBackupDeleted = file -> {
            saved[0] = file;
            Files.write(file, OPERATOR_TEXT.getBytes(StandardCharsets.UTF_8));
        };

        Throwable thrown = catchThrowable(() -> manager.loadFromJson(root.toString()));

        assertThat(thrown).as("the batch reports the force failure").isInstanceOf(IOException.class)
                .hasMessage("injected force failure");
        assertThat(faults.backupDeletedActions).as("the backup-deletion hook was reached").isEqualTo(1);
        String savedName = saved[0].getFileName().toString();
        String otherName = savedName.equals("a.yml") ? "b.yml" : "a.yml";
        assertThat(read(savedName)).as("the operator's save after the put-back is kept").isEqualTo(OPERATOR_TEXT);
        assertThat(read(otherName)).as("the published file is put back").isEqualTo(TEXT);
        assertThat(first.motd).isEqualTo(ORIGINAL_VALUE);
        assertThat(second.motd).isEqualTo(ORIGINAL_VALUE);
        assertThat(messages()).as("nothing reports the kept file as not restored")
                .noneMatch(message -> message.contains(savedName) && message.contains("not restored"));
        assertNoTemporaries();
    }

    @Test
    @DisplayName("#673: a failed put-back in a panel batch is left for manual recovery, protected until a reload")
    void failedPutBackIsLeftForManualRecovery() throws Exception {
        write("a.yml", TEXT);
        ConfigManager manager = new ConfigManager();
        Gate only = new Gate("a.yml");
        manager.register(plugin, only);
        JsonObject edit = new JsonObject();
        edit.addProperty("motd", NEW_VALUE);
        JsonObject files = new JsonObject();
        files.add("a.yml", edit);
        JsonObject root = new JsonObject();
        root.add("RestoreModule", files);
        logged.clear();
        injectFaults();
        faults.failForceAtOpen = 1;
        faults.failOpenAt = 2;

        assertThat(catchThrowable(() -> manager.loadFromJson(root.toString())))
                .isInstanceOf(AtomicConfigWriter.RestoreFailedException.class);
        stopFaults();

        String residue = TEXT.replace(ORIGINAL_VALUE, NEW_VALUE);
        assertThat(read("a.yml")).as("exactly what the failed write left; the rollback writes nothing").isEqualTo(residue);
        List<Path> backups = backups();
        assertThat(backups).as("the backup is kept for the operator").hasSize(1);
        assertThat(read(backups.get(0).getFileName().toString())).isEqualTo(TEXT);
        List<LogRecord> severe = severe();
        assertThat(severe).hasSize(1);
        assertThat(severe.get(0).getMessage()).contains(tempDir.resolve("a.yml").toAbsolutePath().toString())
                .contains(backups.get(0).toString()).doesNotContain(ORIGINAL_VALUE).doesNotContain(NEW_VALUE);
        assertThat(only.motd).isEqualTo(ORIGINAL_VALUE);
        assertThat(only.isFileModifiedSinceSnapshot()).isTrue();

        only.limit = 9;
        Throwable later = catchThrowable(() -> only.saveOperatorChange("limit"));
        assertThat(later).isInstanceOf(ConfigWriteRefusedException.class);
        assertThat(((ConfigWriteRefusedException) later).getReason()).contains("changed since it was read");
        only.save();
        assertThat(read("a.yml")).as("neither an operator write nor a save writes over it").isEqualTo(residue);

        only.reload();
        assertThat(only.isFileModifiedSinceSnapshot()).as("a reload reads the file again").isFalse();
        assertThat(backups).allMatch(Files::exists);
    }

    @Test
    @DisplayName("#673: an operator save made while the put-back fails is kept by the batch rollback")
    void failedPutBackThenOperatorSaveIsKept() throws Exception {
        write("a.yml", TEXT);
        ConfigManager manager = new ConfigManager();
        Gate only = new Gate("a.yml");
        manager.register(plugin, only);
        JsonObject edit = new JsonObject();
        edit.addProperty("motd", NEW_VALUE);
        JsonObject files = new JsonObject();
        files.add("a.yml", edit);
        JsonObject root = new JsonObject();
        root.add("RestoreModule", files);
        logged.clear();
        injectFaults();
        faults.failForceAtOpen = 1;
        faults.failOpenAt = 2;
        faults.onFailedOpen = file -> Files.write(file, OPERATOR_TEXT.getBytes(StandardCharsets.UTF_8));

        assertThat(catchThrowable(() -> manager.loadFromJson(root.toString())))
                .isInstanceOf(AtomicConfigWriter.RestoreFailedException.class);
        stopFaults();

        assertThat(faults.failedOpenActions).as("the failed-open hook was reached").isEqualTo(1);
        assertThat(read("a.yml")).as("the operator's save is kept").isEqualTo(OPERATOR_TEXT);
        List<Path> backups = backups();
        assertThat(backups).hasSize(1);
        assertThat(read(backups.get(0).getFileName().toString())).isEqualTo(TEXT);
        assertThat(severe()).hasSize(1);
        assertThat(only.motd).isEqualTo(ORIGINAL_VALUE);
        assertThat(only.isFileModifiedSinceSnapshot()).isTrue();
    }

    // -------------------------------------------------------------------------------------------------- helpers

    /** The directory holds only configuration files and framework backups: no temporary is left. */
    private void assertNoTemporaries() throws IOException {
        try (Stream<Path> paths = Files.list(tempDir)) {
            assertThat(paths.map(path -> path.getFileName().toString())
                    .filter(name -> !name.matches("[a-z]+\\.yml") && !name.matches(".*\\.ultitools-backup-[0-9a-f]{16}"))
                    .collect(Collectors.toList())).isEmpty();
        }
    }

    private Gate loaded(String name) throws IOException {
        write(name, TEXT);
        Gate gate = new Gate(name);
        gate.init(plugin);
        logged.clear();
        return gate;
    }

    private List<Path> backups() throws IOException {
        try (Stream<Path> paths = Files.list(tempDir)) {
            return paths.filter(path -> path.getFileName().toString().matches(".*\\.ultitools-backup-[0-9a-f]{16}"))
                    .collect(Collectors.toList());
        }
    }

    private List<LogRecord> severe() {
        synchronized (logged) {
            return logged.stream().filter(record -> Level.SEVERE.equals(record.getLevel())).collect(Collectors.toList());
        }
    }

    private List<String> messages() {
        synchronized (logged) {
            return logged.stream().map(record -> String.valueOf(record.getMessage())).collect(Collectors.toList());
        }
    }

    private void write(String name, String text) throws IOException {
        Files.write(tempDir.resolve(name), text.getBytes(StandardCharsets.UTF_8));
    }

    private String read(String name) throws IOException {
        return new String(Files.readAllBytes(tempDir.resolve(name)), StandardCharsets.UTF_8);
    }
}
