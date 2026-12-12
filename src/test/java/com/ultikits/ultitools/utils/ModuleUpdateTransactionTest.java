package com.ultikits.ultitools.utils;

import static com.ultikits.ultitools.text.Arg.string;
import static com.ultikits.ultitools.utils.UpmReportAssertions.namedArguments;

import static com.ultikits.ultitools.utils.ModuleUpdateFixtures.catalogue;
import static com.ultikits.ultitools.utils.ModuleUpdateFixtures.downloading;
import static com.ultikits.ultitools.utils.ModuleUpdateFixtures.loadedModule;
import static com.ultikits.ultitools.utils.ModuleUpdateFixtures.moduleJar;
import static com.ultikits.ultitools.utils.ModuleUpdateFixtures.namesIn;
import static com.ultikits.ultitools.utils.ModuleUpdateFixtures.treeOf;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.logging.Level;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import com.ultikits.ultitools.abstracts.UltiToolsPlugin;

/**
 * The module update transaction, end to end (#505, #513): {@code /upm update} stages the new JAR
 * outside the modules folder, the next start swaps the files before the module class loader is
 * built, and the update is committed only when the modules that loaded show the module at the new
 * version, loaded from the new JAR. Nothing here predicts whether a JAR will load; the decision is
 * taken from what the start observed.
 */
@DisplayName("Module update transaction: stage, apply at the next start, observe, commit (#505)")
@Timeout(value = 30, unit = TimeUnit.SECONDS)
class ModuleUpdateTransactionTest {

    @TempDir
    File serverRoot;

    /** {@code <server root>/plugins/UltiTools}, as on a real server; the records live under the server root. */
    private File dataFolder;

    private File modules;
    private File transactions;
    private File oldJar;
    private UltiToolsPlugin loadedOld;
    private ModuleUpdateFixtures.CodeSources sources;

    @BeforeEach
    void setUp() throws IOException {
        dataFolder = ModuleUpdateFixtures.dataFolderIn(serverRoot);
        modules = ModuleFileTransactions.modulesFolder(dataFolder);
        transactions = ModuleFileTransactions.transactionsFolder(dataFolder);
        oldJar = moduleJar(new File(modules, "demo-1.0.jar"), "Demo", "1.0", "demo");
        loadedOld = loadedModule("Demo", "1.0", "demo");
        sources = new ModuleUpdateFixtures.CodeSources().with(loadedOld, oldJar);
    }

    private ModuleFileTransactions.StageResult stageDemo() {
        return new ModuleFileTransactions(dataFolder).stageUpdate("demo",
                Collections.singletonList(loadedOld), sources, catalogue("demo", "1.1"),
                downloading("Demo", "1.1", "demo"));
    }

    private ModuleFileTransactions.StageResult stageWithoutDownload(ModuleFileTransactions changes, String latest) {
        var versions = new ModuleFileTransactions.Catalogue() {
            @Override
            public String latestVersion(String id) {
                return latest;
            }

            @Override
            public String downloadLink(String id, String version) {
                throw new AssertionError("A skipped update must not request a download link");
            }
        };
        return changes.stageUpdate("demo", List.of(loadedOld), sources, versions, (link, name, folder) -> {
            throw new AssertionError("A skipped update must not download a JAR");
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"0.9", "1.0", "1.0.0"})
    void implicitUpdateSkipsNonUpgrade(String latest) {
        var changes = new ModuleFileTransactions(dataFolder);
        var result = stageWithoutDownload(changes, latest);

        assertThat(result.getOutcome()).isEqualTo(ModuleFileTransactions.StageResult.Outcome.ALREADY_CURRENT);
        assertThat(result.getOldVersion()).isEqualTo("1.0");
        assertThat(result.getNewVersion()).isEqualTo(latest);
        var reply = PluginInstallUtils.updateResult("Demo", result);
        assertThat(reply.queued()).isFalse();
        assertThat(reply.replies().getFirst().key()).isEqualTo(UpmKeys.UPDATE_NOT_NEWER);
        assertThat(changes.pendingIdentifyString("Demo")).isNull();
    }

    private ModuleFileTransactions.StageResult stageDowngrade(ModuleFileTransactions changes) {
        return changes.stageChange("demo", "0.9", "Demo", null, () -> List.of(loadedOld), sources,
                catalogue("demo", "0.9"), downloading("Demo", "0.9", "demo"), null);
    }

    @Test
    void explicitInstallAllowsDowngrade() {
        var changes = new ModuleFileTransactions(dataFolder);
        var result = stageDowngrade(changes);

        assertThat(result.getOutcome()).isEqualTo(ModuleFileTransactions.StageResult.Outcome.STAGED);
        assertThat(result.getNewVersion()).isEqualTo("0.9");
    }

    @ParameterizedTest
    @ValueSource(strings = {"0.9", "1.0"})
    void skippedUpdateReportsPendingDowngrade(String latest) {
        var changes = new ModuleFileTransactions(dataFolder);
        var install = stageDowngrade(changes);
        assertThat(install.getOutcome()).isEqualTo(ModuleFileTransactions.StageResult.Outcome.STAGED);

        var result = stageWithoutDownload(changes, latest);
        var reply = PluginInstallUtils.updateResult("Demo", result);

        assertThat(reply.queued()).isFalse();
        assertThat(reply.replies()).extracting(PluginInstallUtils.PendingReply::key)
                .containsExactly(UpmKeys.UPDATE_NOT_NEWER, UpmKeys.PENDING_UNCHANGED);
        assertThat(reply.replies().getLast().args()).contains(string("version", "0.9"));
        assertThat(changes.findPending("Demo").toVersion()).isEqualTo("0.9");
    }

    enum StageEntryPoint { LIST, LIST_WITH_MAIN_CLASS, SUPPLIER }

    @ParameterizedTest
    @EnumSource(StageEntryPoint.class)
    void stageUpdateOverloadUsesCallerCodeSource(StageEntryPoint entryPoint) {
        ModuleFileTransactions changes = new ModuleFileTransactions(dataFolder);
        var loaded = List.of(loadedOld);
        Function<UltiToolsPlugin, String> mainClass = module -> "com.example.demo.DemoModule";
        var versions = catalogue("demo", "1.1");
        var downloader = downloading("Demo", "1.1", "demo");
        var result = switch (entryPoint) {
            case LIST -> changes.stageUpdate("demo", loaded, sources, versions, downloader);
            case LIST_WITH_MAIN_CLASS -> changes.stageUpdate("demo", loaded, sources, versions, downloader, mainClass);
            case SUPPLIER -> changes.stageUpdate("demo", () -> loaded, sources, versions, downloader, mainClass);
        };

        assertThat(result.getOutcome()).isEqualTo(ModuleFileTransactions.StageResult.Outcome.STAGED);
        assertThat(changes.pendingIdentifyString("Demo")).isEqualTo("demo");
        assertThat(oldJar).isFile();
    }

    @Test
    @DisplayName("the records live in <server root>/.ultikits/upm-transactions, beside the credential store and outside plugins/")
    void recordsLiveUnderTheServerRootsUltikitsFolder() throws Exception {
        assertThat(modules.getCanonicalFile()).isEqualTo(new File(dataFolder, "plugins").getCanonicalFile());
        File ultikits = new File(serverRoot, credentialStoreDirectoryName());
        assertThat(transactions.getCanonicalFile()).isEqualTo(new File(ultikits, "upm-transactions").getCanonicalFile());
        File pluginsFolder = dataFolder.getParentFile();
        assertThat(transactions.getCanonicalPath()).doesNotStartWith(pluginsFolder.getCanonicalPath() + File.separator);
    }

    @Test
    @DisplayName("a relative data folder resolves to the same server root, never to a folder outside it")
    void relativeDataFolderResolvesTheSameServerRoot() {
        File relative = new File("plugins" + File.separator + "UltiTools");

        assertThat(ModuleFileTransactions.transactionsFolder(relative).getAbsoluteFile())
                .isEqualTo(new File(new File(relative.getAbsoluteFile().getParentFile().getParentFile(), ".ultikits"),
                        "upm-transactions"));
    }

    /** The credential store's folder name, read from the class itself so the two cannot drift apart. */
    @SuppressWarnings("PMD.AvoidAccessibilityAlteration") // the constant is private to CredentialStore
    private static String credentialStoreDirectoryName() throws ReflectiveOperationException {
        java.lang.reflect.Field field = CredentialStore.class.getDeclaredField("NEW_DIR_NAME");
        field.setAccessible(true);
        return (String) field.get(null);
    }

    @Test
    @DisplayName("staging leaves the modules folder unchanged, writes one PENDING record and the staged JAR")
    void stagingLeavesTheModulesFolderUnchanged() throws IOException {
        byte[] before = Files.readAllBytes(oldJar.toPath());

        ModuleFileTransactions.StageResult result = stageDemo();

        assertThat(result.getOutcome()).isEqualTo(ModuleFileTransactions.StageResult.Outcome.STAGED);
        assertThat(result.getOldVersion()).isEqualTo("1.0");
        assertThat(result.getNewVersion()).isEqualTo("1.1");
        assertThat(namesIn(modules)).containsExactly("demo-1.0.jar");
        assertThat(Files.readAllBytes(oldJar.toPath())).isEqualTo(before);
        List<String> tree = treeOf(transactions);
        assertThat(tree).filteredOn(p -> p.endsWith(".json")).hasSize(1);
        assertThat(tree).filteredOn(p -> p.endsWith("/staged/demo-1.1.jar")).hasSize(1);
        String record = recordText();
        assertThat(record).contains("\"state\": \"PENDING\"").contains("\"newVersion\": \"1.1\"")
                .contains("\"oldName\": \"demo-1.0.jar\"").contains("\"targetName\": \"demo-1.1.jar\"");
    }

    @Test
    @DisplayName("the next start applies before loading, then commits once the module is observed at the new version")
    void nextStartAppliesThenCommitsOnObservation() throws IOException {
        stageDemo();

        ModuleFileTransactions nextStart = new ModuleFileTransactions(dataFolder);
        nextStart.applyBeforeLoad();

        assertThat(namesIn(modules)).containsExactly("demo-1.1.jar");
        assertThat(treeOf(transactions)).anyMatch(p -> p.endsWith("/backup/demo-1.0.jar"));
        assertThat(recordText()).contains("\"state\": \"APPLIED\"");

        File newJar = new File(modules, "demo-1.1.jar");
        UltiToolsPlugin loadedNew = loadedModule("Demo", "1.1", "demo");
        nextStart.observeAfterLoad(Collections.singletonList(loadedNew),
                new ModuleUpdateFixtures.CodeSources().with(loadedNew, newJar));

        assertThat(namesIn(modules)).containsExactly("demo-1.1.jar");
        assertThat(treeOf(transactions)).isEmpty();
        List<ModuleFileTransactions.Report> reports = nextStart.pendingReports();
        assertThat(reports).hasSize(1);
        assertThat(reports.get(0).getLevel()).isEqualTo(Level.INFO);
        assertThat(reports.get(0).getKey()).isEqualTo(UpmKeys.START_UPDATE_COMMITTED.translationKey());
        assertThat(namedArguments(reports.get(0))).containsExactly("module=Demo", "old_version=1.0", "new_version=1.1");
    }

    private String recordText() throws IOException {
        File[] records = transactions.listFiles((dir, name) -> name.endsWith(".json"));
        assertThat(records).isNotNull().hasSize(1);
        return new String(Files.readAllBytes(records[0].toPath()), StandardCharsets.UTF_8);
    }
}
