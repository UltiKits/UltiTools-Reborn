package com.ultikits.ultitools.utils;

import static com.ultikits.ultitools.utils.ModuleUpdateFixtures.catalogue;
import static com.ultikits.ultitools.utils.ModuleUpdateFixtures.downloading;
import static com.ultikits.ultitools.utils.ModuleUpdateFixtures.failingDownload;
import static com.ultikits.ultitools.utils.ModuleUpdateFixtures.loadedModule;
import static com.ultikits.ultitools.utils.ModuleUpdateFixtures.moduleJar;
import static com.ultikits.ultitools.utils.ModuleUpdateFixtures.namesIn;
import static com.ultikits.ultitools.utils.ModuleUpdateFixtures.treeOf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.bootstrap.BootstrapFixtures;
import com.ultikits.ultitools.manager.PluginManager;

/**
 * Staging an update while the server runs (#505): what {@code /upm update} may change (only the
 * transaction folder), what it refuses, and how an uninstall cancels a staged update.
 */
@DisplayName("Module update staging: failures, one pending update per module, cancellation (#505)")
@Timeout(value = 30, unit = TimeUnit.SECONDS)
class ModuleUpdateStagingTest {

    /**
     * Ends a wait of the staging thread that may hold the transaction lock. The timeout of the class cannot: it
     * interrupts the test thread, and a thread blocked on a monitor does not react to that.
     */
    private static final long HANG_LIMIT_SECONDS = 20;

    @TempDir
    File serverRoot;

    /** {@code <server root>/plugins/UltiTools}, as on a real server; the records live under the server root. */
    private File dataFolder;

    private File modules;
    private File transactions;
    private File oldJar;
    private UltiToolsPlugin loadedOld;

    @BeforeEach
    void setUp() throws IOException {
        dataFolder = ModuleUpdateFixtures.dataFolderIn(serverRoot);
        modules = ModuleFileTransactions.modulesFolder(dataFolder);
        transactions = ModuleFileTransactions.transactionsFolder(dataFolder);
        oldJar = moduleJar(new File(modules, "demo-1.0.jar"), "Demo", "1.0", "demo");
        loadedOld = loadedModule("Demo", "1.0", "demo");
    }

    private ModuleFileTransactions.StageResult stage(ModuleFileTransactions.Downloader downloader) {
        return new ModuleFileTransactions(dataFolder).stageUpdate("demo", Collections.singletonList(loadedOld),
                new ModuleUpdateFixtures.CodeSources().with(loadedOld, oldJar), catalogue("demo", "1.1"), downloader);
    }

    /**
     * Every file under the server root with its bytes, to prove "nothing changed": the modules
     * folder and the records folder, which lives under the server root, not the data folder.
     */
    private Map<String, String> snapshot() throws IOException {
        Map<String, String> files = new TreeMap<>();
        for (String path : treeOf(serverRoot)) {
            // The path comes from listing this test's own temporary folder; nothing is external input.
            // nosemgrep: java_inject_rule-SpotbugsPathTraversalAbsolute
            files.put(path, new String(Files.readAllBytes(new File(serverRoot, path).toPath()),
                    StandardCharsets.ISO_8859_1));
        }
        return files;
    }

    @Test
    @DisplayName("a failed download is reported with its cause and leaves no record and no file behind")
    void failedDownload_changesNothing() throws IOException {
        Map<String, String> before = snapshot();

        ModuleFileTransactions.StageResult result = stage(failingDownload("connection reset"));

        assertThat(result.getOutcome()).isEqualTo(ModuleFileTransactions.StageResult.Outcome.FAILED);
        assertThat(result.getReasonKey()).isEqualTo(UpmKeys.REASON_DOWNLOAD_FAILED);
        assertThat(String.valueOf(PendingTestValues.values(List.of(result.getReasonArgs())).getFirst())).contains("connection reset");
        assertThat(snapshot()).isEqualTo(before);
    }

    @Test
    @DisplayName("a download that does not declare the module's identify-string is refused and leaves nothing behind")
    void downloadOfAnotherModule_changesNothing() throws IOException {
        Map<String, String> before = snapshot();

        ModuleFileTransactions.StageResult result = stage(downloading("Other", "1.1", "other"));

        assertThat(result.getOutcome()).isEqualTo(ModuleFileTransactions.StageResult.Outcome.FAILED);
        assertThat(result.getReasonKey()).isEqualTo(UpmKeys.REASON_WRONG_IDENTITY);
        assertThat(snapshot()).isEqualTo(before);
    }

    @ParameterizedTest
    @MethodSource("com.ultikits.ultitools.bootstrap.BootstrapFixtures#malformedDescriptorLines")
    void downloadWhoseDescriptorBreaksTheParser_changesNothing(String line) throws IOException {
        Map<String, String> before = snapshot();

        ModuleFileTransactions.StageResult result = stage((link, fileName, dir) -> BootstrapFixtures.jar(
                dir.toPath().resolve(fileName), "name: Demo\nversion: '1.1'\nidentify-string: demo\n" + line, Map.of()));

        assertThat(result.getReasonKey()).isEqualTo(UpmKeys.REASON_WRONG_IDENTITY);
        assertThat(snapshot()).isEqualTo(before);
    }

    @Test
    void stagedHashReadFailureReportsTheCause() throws IOException {
        Map<String, String> before = snapshot();
        ModuleFileTransactions.StageResult result;
        try (org.mockito.MockedStatic<ResourceHashSidecar> hashes = org.mockito.Mockito.mockStatic(
                ResourceHashSidecar.class, org.mockito.Mockito.CALLS_REAL_METHODS)) {
            hashes.when(() -> ResourceHashSidecar.sha256(org.mockito.ArgumentMatchers.any(File.class)))
                    .thenAnswer(invocation -> {
                        File file = invocation.getArgument(0);
                        if (file.getName().equals("demo-1.1.jar")) {
                            throw new java.io.UncheckedIOException(new IOException("hash read failed"));
                        }
                        return invocation.callRealMethod();
                    });
            result = stage(downloading("Demo", "1.1", "demo"));
        }
        assertThat(result.getOutcome()).isEqualTo(ModuleFileTransactions.StageResult.Outcome.FAILED);
        assertThat(result.getReasonKey()).isEqualTo(UpmKeys.REASON_STAGED_UNREADABLE);
        assertThat(PendingTestValues.values(List.of(result.getReasonArgs()))).containsExactly("demo-1.1.jar", "IOException: hash read failed");
        assertThat(snapshot()).isEqualTo(before);
    }

    @Test
    void stagedMetadataReadFailureReportsTheCause() throws IOException {
        Map<String, String> before = snapshot();
        ModuleFileTransactions.StageResult result;
        try (org.mockito.MockedConstruction<org.bukkit.configuration.file.YamlConfiguration> yaml =
                org.mockito.Mockito.mockConstruction(org.bukkit.configuration.file.YamlConfiguration.class,
                        org.mockito.Mockito.withSettings().defaultAnswer(org.mockito.Mockito.RETURNS_DEEP_STUBS),
                        (config, context) -> org.mockito.Mockito.doThrow(new IOException("metadata read failed"))
                                .when(config).load(org.mockito.ArgumentMatchers.any(java.io.Reader.class)))) {
            result = stage(downloading("Demo", "1.1", "demo"));
        }
        assertThat(result.getOutcome()).isEqualTo(ModuleFileTransactions.StageResult.Outcome.FAILED);
        assertThat(result.getReasonKey()).isEqualTo(UpmKeys.REASON_STAGED_UNREADABLE);
        assertThat(PendingTestValues.values(List.of(result.getReasonArgs()))).containsExactly("demo-1.1.jar", "IOException: metadata read failed");
        assertThat(snapshot()).isEqualTo(before);
    }

    @Test
    @DisplayName("a download declaring a version other than the catalogue's latest is refused and leaves nothing behind (Codex round 6)")
    void downloadOfAnotherVersion_changesNothing() throws IOException {
        Map<String, String> before = snapshot();

        // The catalogue says 1.1; a stale endpoint serves a valid JAR of the same module declaring 1.0.
        ModuleFileTransactions.StageResult result = stage(downloading("Demo", "1.0", "demo"));

        assertThat(result.getOutcome()).isEqualTo(ModuleFileTransactions.StageResult.Outcome.FAILED);
        assertThat(result.getReasonKey()).isEqualTo(UpmKeys.REASON_WRONG_VERSION);
        assertThat(PendingTestValues.values(List.of(result.getReasonArgs()))).containsExactly("demo-1.1.jar", "1.0", "1.1");
        assertThat(snapshot()).isEqualTo(before);
    }

    @Test
    @DisplayName("a module not loaded from the modules folder is refused before anything is downloaded")
    void moduleLoadedFromElsewhere_isRefused() throws IOException {
        File elsewhere = moduleJar(new File(dataFolder, "dev/demo.jar"), "Demo", "1.0", "demo");
        Map<String, String> before = snapshot();
        List<String> downloads = new ArrayList<>();

        ModuleFileTransactions.StageResult result = new ModuleFileTransactions(dataFolder).stageUpdate("demo",
                Collections.singletonList(loadedOld), new ModuleUpdateFixtures.CodeSources().with(loadedOld, elsewhere),
                catalogue("demo", "1.1"), (link, name, folder) -> downloads.add(name));

        assertThat(result.getOutcome()).isEqualTo(ModuleFileTransactions.StageResult.Outcome.FAILED);
        assertThat(result.getReasonKey()).isEqualTo(UpmKeys.REASON_NOT_IN_MODULES_FOLDER);
        assertThat(downloads).isEmpty();
        assertThat(snapshot()).isEqualTo(before);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("a module in the plugins folder, running or not, is neither updated nor installed a second time")
    void moduleInThePluginsFolder_isRefused(boolean running) throws IOException {
        File inPlugins = moduleJar(new File(serverRoot, "plugins/demo.jar"), "Demo", "1.0", "demo");
        var framework = mock(UltiTools.class);
        var manager = mock(PluginManager.class);
        when(framework.getPluginManager()).thenReturn(manager);
        if (running) {
            when(manager.pluginsFolderJar(loadedOld)).thenReturn(inPlugins);
        } else {
            when(manager.pluginsFolderJar("demo", "Demo")).thenReturn(inPlugins);
        }
        Map<String, String> before = snapshot();
        List<String> downloads = new ArrayList<>();

        ModuleFileTransactions.StageResult result;
        try (var singleton = mockStatic(UltiTools.class)) {
            singleton.when(UltiTools::getInstance).thenReturn(framework);
            result = new ModuleFileTransactions(dataFolder).stageChange("demo", "1.1", "Demo", null,
                    () -> running ? List.of(loadedOld) : List.of(), new ModuleUpdateFixtures.CodeSources().with(loadedOld, inPlugins),
                    catalogue("demo", "1.1"), (link, name, folder) -> downloads.add(name), module -> null);
        }

        assertThat(result.getReasonKey()).isEqualTo(UpmKeys.REASON_IN_PLUGINS_FOLDER);
        assertThat(PendingTestValues.values(List.of(result.getReasonArgs()))).containsExactly(inPlugins.getAbsolutePath());
        assertThat(downloads).isEmpty();
        assertThat(snapshot()).isEqualTo(before);
    }

    @Test
    @DisplayName("a JAR another loaded module also came from is refused before anything is downloaded (Codex P1, #561)")
    void jarSharedWithAnotherLoadedModule_isRefused() throws IOException {
        UltiToolsPlugin bystander = loadedModule("Companion", "1.0", "companion");
        Map<String, String> before = snapshot();
        List<String> downloads = new ArrayList<>();

        ModuleFileTransactions.StageResult result = new ModuleFileTransactions(dataFolder).stageUpdate("demo",
                java.util.Arrays.asList(loadedOld, bystander),
                new ModuleUpdateFixtures.CodeSources().with(loadedOld, oldJar).with(bystander, oldJar),
                catalogue("demo", "1.1"), (link, name, folder) -> downloads.add(name));

        assertThat(result.getOutcome()).isEqualTo(ModuleFileTransactions.StageResult.Outcome.FAILED);
        assertThat(result.getReasonKey()).isEqualTo(UpmKeys.REASON_SHARED_JAR);
        assertThat(PendingTestValues.values(List.of(result.getReasonArgs()))).containsExactly(oldJar.getAbsolutePath(), "Companion");
        assertThat(downloads).isEmpty();
        assertThat(snapshot()).isEqualTo(before);
    }

    @Test
    @DisplayName("two module classes from ONE JAR share its plugin.yml identify-string: the update is still refused (Codex round 8)")
    void jarSharedWithASameIdentityModule_isRefused() throws IOException {
        // identify-string is read from the archive's plugin.yml, so every module class packaged in
        // one JAR reports the same one -- the real shared-archive case.
        UltiToolsPlugin companion = loadedModule("DemoCompanion", "1.0", "demo");
        ModuleUpdateFixtures.CodeSources sources =
                new ModuleUpdateFixtures.CodeSources().with(loadedOld, oldJar).with(companion, oldJar);
        Map<String, String> before = snapshot();
        List<String> downloads = new ArrayList<>();

        ModuleFileTransactions.StageResult selectedFirst = new ModuleFileTransactions(dataFolder).stageUpdate("demo",
                java.util.Arrays.asList(loadedOld, companion), sources, catalogue("demo", "1.1"),
                (link, name, folder) -> downloads.add(name));
        ModuleFileTransactions.StageResult companionFirst = new ModuleFileTransactions(dataFolder).stageUpdate("demo",
                java.util.Arrays.asList(companion, loadedOld), sources, catalogue("demo", "1.1"),
                (link, name, folder) -> downloads.add(name));

        assertThat(selectedFirst.getOutcome()).isEqualTo(ModuleFileTransactions.StageResult.Outcome.FAILED);
        assertThat(selectedFirst.getReasonKey()).isEqualTo(UpmKeys.REASON_SHARED_JAR);
        assertThat(PendingTestValues.values(List.of(selectedFirst.getReasonArgs()))).containsExactly(oldJar.getAbsolutePath(), "DemoCompanion");
        assertThat(companionFirst.getOutcome()).isEqualTo(ModuleFileTransactions.StageResult.Outcome.FAILED);
        assertThat(PendingTestValues.values(List.of(companionFirst.getReasonArgs()))).containsExactly(oldJar.getAbsolutePath(), "Demo");
        assertThat(downloads).isEmpty();
        assertThat(snapshot()).isEqualTo(before);
    }

    @Test
    @DisplayName("two loaded modules in different JARs declaring the same identify-string: the update is refused, whichever is listed first (Codex, #561)")
    void identifyStringDeclaredByModulesInTwoJars_isRefused() throws IOException {
        // A misconfiguration, but a real one: two modules whose plugin.yml files carry the same
        // identify-string. /upm update passes only that string, so picking the first match could
        // replace, and commit, the other module's JAR while reporting the requested one staged.
        File twinJar = moduleJar(new File(modules, "twin-1.0.jar"), "Twin", "1.0", "demo");
        UltiToolsPlugin twin = loadedModule("Twin", "1.0", "demo");
        ModuleUpdateFixtures.CodeSources sources =
                new ModuleUpdateFixtures.CodeSources().with(loadedOld, oldJar).with(twin, twinJar);
        Map<String, String> before = snapshot();
        List<String> downloads = new ArrayList<>();

        ModuleFileTransactions.StageResult demoFirst = new ModuleFileTransactions(dataFolder).stageUpdate("demo",
                java.util.Arrays.asList(loadedOld, twin), sources, catalogue("demo", "1.1"),
                (link, name, folder) -> downloads.add(name));
        ModuleFileTransactions.StageResult twinFirst = new ModuleFileTransactions(dataFolder).stageUpdate("demo",
                java.util.Arrays.asList(twin, loadedOld), sources, catalogue("demo", "1.1"),
                (link, name, folder) -> downloads.add(name));

        assertThat(demoFirst.getOutcome()).isEqualTo(ModuleFileTransactions.StageResult.Outcome.FAILED);
        assertThat(demoFirst.getReasonKey()).isEqualTo(UpmKeys.REASON_AMBIGUOUS_IDENTIFY_STRING);
        assertThat(PendingTestValues.values(List.of(demoFirst.getReasonArgs()))).containsExactly("demo", "Demo, Twin");
        assertThat(twinFirst.getReasonKey()).isEqualTo(UpmKeys.REASON_AMBIGUOUS_IDENTIFY_STRING);
        assertThat(PendingTestValues.values(List.of(twinFirst.getReasonArgs()))).containsExactly("demo", "Twin, Demo");
        assertThat(downloads).isEmpty();
        assertThat(snapshot()).isEqualTo(before);
    }

    @Test
    @DisplayName("an uninstall that cancels while staging reads the loaded modules is not missed: the loaded modules are read under the lock (Codex round 16, #561)")
    void uninstallDuringTheLoadedModulesRead_cancelsTheUpdate() throws Exception {
        // /upm update used to take its snapshot of the loaded modules before staging took its lock:
        // an uninstall completing in that gap found no download marker and no record to cancel,
        // and the stale snapshot then staged the update of a module that had just been removed.
        // The first staging creates the records folder outside the lock. An uninstall that lists the folder at that
        // moment answers NOT_FOUND, which is not what this test is about (#2045), so the folder exists from the start.
        Files.createDirectories(transactions.toPath());
        Thread uninstall = Thread.currentThread();
        java.util.concurrent.CountDownLatch reading = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch cancelled = new java.util.concurrent.CountDownLatch(1);
        java.util.function.Supplier<List<UltiToolsPlugin>> loaded = () -> {
            reading.countDown();
            awaitBlockedByThisThread(uninstall);
            return Collections.singletonList(loadedOld);
        };
        ModuleFileTransactions.Downloader waitsForTheUninstall = (link, name, folder) -> {
            try {
                if (!cancelled.await(HANG_LIMIT_SECONDS, TimeUnit.SECONDS)) {
                    throw new IOException("the uninstall did not finish during the download");
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException(e);
            }
            moduleJar(new File(folder, name), "Demo", "1.1", "demo");
        };
        java.util.concurrent.ExecutorService command = java.util.concurrent.Executors.newSingleThreadExecutor();
        try {
            java.util.concurrent.Future<ModuleFileTransactions.StageResult> staging = command.submit(() ->
                    new ModuleFileTransactions(dataFolder).stageUpdate("demo", loaded,
                            new ModuleUpdateFixtures.CodeSources().with(loadedOld, oldJar), catalogue("demo", "1.1"),
                            waitsForTheUninstall, null));
            reading.await();

            assertThat(pending().revokeByModule("demo").outcome()).isEqualTo(PendingChanges.RevokeResult.Outcome.REVOKED);
            cancelled.countDown();

            ModuleFileTransactions.StageResult result = staging.get();
            assertThat(result.getReasonKey()).isEqualTo(UpmKeys.REASON_CANCELLED_WHILE_DOWNLOADING);
            assertThat(treeOf(transactions)).as("no record is written for the uninstalled module").isEmpty();
        } finally {
            command.shutdownNow();
        }
    }

    /**
     * Returns once {@code thread} waits for a lock that the calling thread holds, and fails after
     * {@link #HANG_LIMIT_SECONDS}.
     */
    private static void awaitBlockedByThisThread(Thread thread) {
        var threads = java.lang.management.ManagementFactory.getThreadMXBean();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(HANG_LIMIT_SECONDS);
        while (System.nanoTime() - deadline < 0) {
            var info = threads.getThreadInfo(thread.threadId());
            if (info != null && Thread.State.BLOCKED.equals(info.getThreadState())
                    && info.getLockOwnerId() == Thread.currentThread().threadId()) {
                return;
            }
            try {
                Thread.sleep(1L);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("the uninstall never waited for the lock", e);
            }
        }
        throw new IllegalStateException("the uninstall never waited for the lock");
    }

    @Test
    @DisplayName("an update held for the operator refuses /upm update of the module, and nothing changes (round 19)")
    void updateHeldForTheOperator_refusesStaging() throws IOException {
        assertThat(stage(downloading("Demo", "1.1", "demo")).getOutcome())
                .isEqualTo(ModuleFileTransactions.StageResult.Outcome.STAGED);
        File[] records = transactions.listFiles((dir, name) -> name.endsWith(".json"));
        assertThat(records).hasSize(1);
        String text = new String(Files.readAllBytes(records[0].toPath()), StandardCharsets.UTF_8)
                .replace("\"state\": \"PENDING\"", "\"state\": \"NEEDS_OPERATOR\",\n  \"failure\": \"a foreign file\"");
        Files.write(records[0].toPath(), text.getBytes(StandardCharsets.UTF_8));
        Map<String, String> before = snapshot();

        ModuleFileTransactions.StageResult result = stage(downloading("Demo", "1.1", "demo"));

        assertThat(result.getOutcome()).isEqualTo(ModuleFileTransactions.StageResult.Outcome.FAILED);
        assertThat(result.getReasonKey()).isEqualTo(UpmKeys.REASON_NEEDS_OPERATOR);
        assertThat(PendingTestValues.values(List.of(result.getReasonArgs()))).containsExactly("a foreign file", records[0].getAbsolutePath());
        assertThat(snapshot()).isEqualTo(before);
    }

    @Test
    @DisplayName("an old JAR that cannot be read (so its content cannot be recorded) is refused before anything is downloaded")
    void unreadableOldJar_isRefused() throws IOException {
        org.junit.jupiter.api.Assumptions.assumeTrue(
                Files.getFileStore(serverRoot.toPath()).supportsFileAttributeView("posix"));
        java.util.Set<java.nio.file.attribute.PosixFilePermission> original = Files.getPosixFilePermissions(oldJar.toPath());
        Files.setPosixFilePermissions(oldJar.toPath(), java.nio.file.attribute.PosixFilePermissions.fromString("---------"));
        try {
            org.junit.jupiter.api.Assumptions.assumeFalse(Files.isReadable(oldJar.toPath()),
                    "running as a user that ignores permissions");
            List<String> downloads = new ArrayList<>();

            ModuleFileTransactions.StageResult result = new ModuleFileTransactions(dataFolder).stageUpdate("demo",
                    Collections.singletonList(loadedOld), new ModuleUpdateFixtures.CodeSources().with(loadedOld, oldJar),
                    catalogue("demo", "1.1"), (link, name, folder) -> downloads.add(name));

            assertThat(result.getOutcome()).isEqualTo(ModuleFileTransactions.StageResult.Outcome.FAILED);
            assertThat(result.getReasonKey()).isEqualTo(UpmKeys.REASON_OLD_JAR_UNREADABLE);
            assertThat(PendingTestValues.values(List.of(result.getReasonArgs()))).containsExactly(oldJar.getAbsolutePath());
            assertThat(downloads).isEmpty();
        } finally {
            Files.setPosixFilePermissions(oldJar.toPath(), original);
        }
        assertThat(treeOf(transactions)).noneMatch(p -> p.endsWith(".json"));
    }

    @Test
    @DisplayName("an uninstall's cancellation over an unlistable records folder cancels nothing and does not throw")
    void cancellationOverUnlistableFolder_cancelsNothing() throws IOException {
        org.junit.jupiter.api.Assumptions.assumeTrue(
                Files.getFileStore(serverRoot.toPath()).supportsFileAttributeView("posix"));
        stage(downloading("Demo", "1.1", "demo"));
        java.util.Set<java.nio.file.attribute.PosixFilePermission> original =
                Files.getPosixFilePermissions(transactions.toPath());
        Files.setPosixFilePermissions(transactions.toPath(),
                java.nio.file.attribute.PosixFilePermissions.fromString("-wx------"));
        PendingChanges.RevokeResult.Outcome cancelled;
        try {
            org.junit.jupiter.api.Assumptions.assumeTrue(transactions.list() == null,
                    "running as a user that ignores permissions");

            cancelled = pending().revokeByModule("Demo").outcome();
        } finally {
            Files.setPosixFilePermissions(transactions.toPath(), original);
        }

        assertThat(cancelled).isEqualTo(PendingChanges.RevokeResult.Outcome.NOT_FOUND);
        assertThat(treeOf(transactions)).anyMatch(p -> p.endsWith(".json"));
    }

    @Test
    @DisplayName("an incomplete staged record is reported as unreadable, never as already staged (Codex round 7)")
    void incompleteRecord_isReportedNotAlreadyStaged() throws IOException {
        stage(downloading("Demo", "1.1", "demo"));
        File[] records = transactions.listFiles((dir, name) -> name.endsWith(".json"));
        assertThat(records).hasSize(1);
        String text = new String(Files.readAllBytes(records[0].toPath()), StandardCharsets.UTF_8);
        Files.write(records[0].toPath(), text.replaceFirst("\\s*\"newVersion\": \"[^\"]*\",", "")
                .getBytes(StandardCharsets.UTF_8));
        List<String> downloads = new ArrayList<>();

        ModuleFileTransactions.StageResult again = stage((link, name, folder) -> downloads.add(name));

        assertThat(again.getOutcome()).isEqualTo(ModuleFileTransactions.StageResult.Outcome.FAILED);
        assertThat(again.getReasonKey()).isEqualTo(UpmKeys.REASON_RECORD_UNREADABLE);
        assertThat(PendingTestValues.values(List.of(again.getReasonArgs()))).containsExactly(records[0].getAbsolutePath(), "missing field newVersion");
        assertThat(downloads).isEmpty();
    }

    @Test
    @DisplayName("a second update of a module with a staged update names the staged version and changes nothing")
    void secondUpdateWhilePending_changesNothing() throws IOException {
        stage(downloading("Demo", "1.1", "demo"));
        Map<String, String> before = snapshot();
        List<String> downloads = new ArrayList<>();

        ModuleFileTransactions.StageResult again = stage((link, name, folder) -> downloads.add(name));

        assertThat(again.getOutcome()).isEqualTo(ModuleFileTransactions.StageResult.Outcome.ALREADY_STAGED);
        assertThat(again.getNewVersion()).isEqualTo("1.1");
        assertThat(downloads).isEmpty();
        assertThat(snapshot()).isEqualTo(before);
    }

    @Test
    @DisplayName("a download in progress holds no lock: cancellation returns at once and a second update is refused as busy")
    void downloadInProgress_holdsNoLock() throws Exception {
        java.util.concurrent.CountDownLatch entered = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newSingleThreadExecutor();
        try {
            java.util.concurrent.Future<ModuleFileTransactions.StageResult> first = pool.submit(() ->
                    stage((link, name, folder) -> {
                        entered.countDown();
                        try {
                            release.await(10, TimeUnit.SECONDS);
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            throw new IOException(e);
                        }
                        moduleJar(new File(folder, name), "Demo", "1.1", "demo");
                    }));
            assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();

            var cancel = java.util.concurrent.CompletableFuture
                    .supplyAsync(() -> pending().revokeByModule("Other"));
            assertThat(cancel.get(2, TimeUnit.SECONDS).outcome()).isEqualTo(PendingChanges.RevokeResult.Outcome.NOT_FOUND);
            List<String> downloads = new ArrayList<>();
            ModuleFileTransactions.StageResult second = stage((link, name, folder) -> downloads.add(name));
            assertThat(second.getOutcome()).isEqualTo(ModuleFileTransactions.StageResult.Outcome.BUSY);
            assertThat(downloads).isEmpty();

            release.countDown();
            assertThat(first.get(10, TimeUnit.SECONDS).getOutcome())
                    .isEqualTo(ModuleFileTransactions.StageResult.Outcome.STAGED);
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
    }

    /**
     * Stages Demo's update with a download that waits, runs {@code cancel} while it waits, then lets
     * it finish, and returns what staging replied.
     */
    private PendingChanges pending() {
        return new PendingChanges(new ModuleFileTransactions(dataFolder));
    }

    private ModuleFileTransactions.StageResult cancelledWhileDownloading(String module, PendingChanges.RevokeResult.Outcome expected)
            throws Exception {
        java.util.concurrent.CountDownLatch entered = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newSingleThreadExecutor();
        try {
            java.util.concurrent.Future<ModuleFileTransactions.StageResult> staging = pool.submit(() ->
                    stage((link, name, folder) -> {
                        entered.countDown();
                        try {
                            release.await(10, TimeUnit.SECONDS);
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            throw new IOException(e);
                        }
                        moduleJar(new File(folder, name), "Demo", "1.1", "demo");
                    }));
            assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(java.util.concurrent.CompletableFuture.supplyAsync(() -> pending().revokeByModule(module))
                    .get(2, TimeUnit.SECONDS).outcome()).isEqualTo(expected);
            release.countDown();
            return staging.get(10, TimeUnit.SECONDS);
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
    }

    @Test
    void queuedRevokeTargetsTheListedDownloadWhenItIsStillActive() {
        var result = stage((link, name, folder) -> {
            var pending = pending();
            var listed = pending.list().getFirst();
            var revoke = pending.prepareRevoke("demo");
            var outcome = revoke.get();
            assertThat(outcome.outcome()).isEqualTo(PendingChanges.RevokeResult.Outcome.REVOKED);
            assertThat(outcome.before().id()).isEqualTo(listed.id());
            moduleJar(new File(folder, name), "Demo", "1.1", "demo");
        });
        assertThat(result.getReasonKey()).isEqualTo(UpmKeys.REASON_CANCELLED_WHILE_DOWNLOADING);
    }

    @Test
    @DisplayName("revoking by module name during the download cancels it: no record is written, nothing applies (Codex round 9)")
    void revokingByNameDuringDownload_cancelsIt() throws Exception {
        byte[] before = Files.readAllBytes(oldJar.toPath());

        ModuleFileTransactions.StageResult result = cancelledWhileDownloading(
                "Demo", PendingChanges.RevokeResult.Outcome.REVOKED);

        assertThat(result.getOutcome()).isEqualTo(ModuleFileTransactions.StageResult.Outcome.FAILED);
        assertThat(result.getReasonKey()).isEqualTo(UpmKeys.REASON_CANCELLED_WHILE_DOWNLOADING);
        assertThat(treeOf(transactions)).isEmpty();
        ModuleFileTransactions start = new ModuleFileTransactions(dataFolder);
        start.applyBeforeLoad();
        assertThat(namesIn(modules)).containsExactly("demo-1.0.jar");
        assertThat(Files.readAllBytes(oldJar.toPath())).isEqualTo(before);
    }

    @Test
    @DisplayName("revoking by the old JAR name during the download cancels it too")
    void revokingByJarDuringDownload_cancelsIt() throws Exception {
        ModuleFileTransactions.StageResult result = cancelledWhileDownloading(
                oldJar.getName(), PendingChanges.RevokeResult.Outcome.REVOKED);

        assertThat(result.getReasonKey()).isEqualTo(UpmKeys.REASON_CANCELLED_WHILE_DOWNLOADING);
        assertThat(treeOf(transactions)).isEmpty();
    }

    @Test
    @DisplayName("a cancellation for another module during the download leaves it staged, and leaves no marker behind")
    void unrelatedCancellationDuringDownload_leavesItStaged() throws Exception {
        ModuleFileTransactions.StageResult result = cancelledWhileDownloading(
                "Other", PendingChanges.RevokeResult.Outcome.NOT_FOUND);

        assertThat(result.getOutcome()).isEqualTo(ModuleFileTransactions.StageResult.Outcome.STAGED);
    }

    @Test
    @DisplayName("revoking a staged update: its record and staged JAR go, the modules folder is untouched")
    void cancellingAStagedUpdate_removesOnlyTheTransaction() throws IOException {
        stage(downloading("Demo", "1.1", "demo"));

        var cancelled = pending().revokeByModule("Demo");

        assertThat(cancelled.outcome()).isEqualTo(PendingChanges.RevokeResult.Outcome.REVOKED);
        assertThat(cancelled.before().toVersion()).isEqualTo("1.1");
        assertThat(treeOf(transactions)).isEmpty();
        assertThat(namesIn(modules)).containsExactly("demo-1.0.jar");
    }

    @Test
    @DisplayName("cancelling for a module with no staged update cancels nothing")
    void cancellingWithNothingStaged_isANoOp() throws IOException {
        stage(downloading("Demo", "1.1", "demo"));

        var cancelled = pending().revokeByModule("Other");

        assertThat(cancelled.outcome()).isEqualTo(PendingChanges.RevokeResult.Outcome.NOT_FOUND);
        assertThat(treeOf(transactions)).filteredOn(p -> p.endsWith(".json")).hasSize(1);
    }
}
