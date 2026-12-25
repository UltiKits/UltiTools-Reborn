package com.ultikits.ultitools.utils;

import static com.ultikits.ultitools.utils.ModuleUpdateFixtures.catalogue;
import static com.ultikits.ultitools.utils.ModuleUpdateFixtures.downloading;
import static com.ultikits.ultitools.utils.ModuleUpdateFixtures.loadedModule;
import static com.ultikits.ultitools.utils.ModuleUpdateFixtures.moduleJar;
import static com.ultikits.ultitools.utils.ModuleUpdateFixtures.namesIn;
import static com.ultikits.ultitools.utils.ModuleUpdateFixtures.treeOf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockbukkit.mockbukkit.MockBukkit;

import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.manager.CommandManager;
import com.ultikits.ultitools.manager.ListenerManager;
import com.ultikits.ultitools.manager.PluginListSeeding;
import com.ultikits.ultitools.manager.PluginManager;

/**
 * An uninstall cancels the module's staged update and its running update download by the identity
 * it resolved -- the unloaded instances' identify-strings and runtime names, and their JARs -- on
 * every outcome, not by the argument the operator typed (Codex round 10 on PR #561).
 *
 * <p>The module here is loaded as {@code Demo} (identify-string {@code demo}) from a JAR whose
 * {@code plugin.yml} declares {@code UltiTools-Demo}, and is uninstalled by that declared name. Its
 * update was staged under the runtime name, so matching the typed argument finds nothing; when the
 * modules folder also cannot be listed, no removed JAR name comes back either, and before this fix
 * the next start applied the update and brought back the module the operator removed.
 */
@DisplayName("An uninstall cancels the module's update by the identity it resolved, on every outcome (round 10)")
@Timeout(value = 60, unit = TimeUnit.SECONDS)
@ExtendWith(TestHelper.UltiToolsStateExtension.class)
class UninstallCancelsByIdentityTest {

    @TempDir
    File serverRoot;

    private File dataFolder;
    private File modules;
    private File transactions;
    private UltiToolsPlugin demo;
    private ModuleUpdateFixtures.CodeSources codeSources;
    private PluginManager pluginManager;

    @BeforeEach
    void setUp() throws IOException {
        dataFolder = ModuleUpdateFixtures.dataFolderIn(serverRoot);
        MockBukkitHelper.ensureCleanState();
        MockBukkit.mock();
        MockBukkit.createMockPlugin();
        modules = ModuleFileTransactions.modulesFolder(dataFolder);
        transactions = ModuleFileTransactions.transactionsFolder(dataFolder);
        File oldJar = moduleJar(new File(modules, "demo-1.0.jar"), "UltiTools-Demo", "1.0", "demo");
        AtomicReference<PluginManager> ref = new AtomicReference<>();
        CommandManager commandManager = mock(CommandManager.class);
        ListenerManager listenerManager = mock(ListenerManager.class);
        TestHelper.mockUltiToolsInstance(ultiTools -> {
            when(ultiTools.getDataFolder()).thenReturn(dataFolder);
            when(ultiTools.getPluginManager()).thenAnswer(invocation -> ref.get());
            when(ultiTools.getCommandManager()).thenReturn(commandManager);
            when(ultiTools.getListenerManager()).thenReturn(listenerManager);
        });
        pluginManager = new PluginManager();
        ref.set(pluginManager);
        demo = loaded("Demo", "demo");
        codeSources = new ModuleUpdateFixtures.CodeSources().with(demo, oldJar);
    }

    @Test
    void ambiguousCrossedNamesOfferRevocationByJar() {
        var journal = new ModuleFileTransactions(dataFolder);
        queueInstall(journal, "alpha", "beta");
        queueInstall(journal, "beta", "alpha");
        var pending = new PendingChanges(journal);
        var before = pending.list();

        for (String alias : List.of("alpha", "beta")) {
            var result = PluginInstallUtils.requestUninstall(alias, null, codeSources);
            assertThat(pending.list()).isEqualTo(before);
            assertThat(result.replies()).singleElement().satisfies(reply -> {
                assertThat(reply.key()).isEqualTo(UpmKeys.UNINSTALL_REFUSED_PENDING_AMBIGUOUS);
                assertThat(PendingTestValues.values(reply.args()).getLast().toString())
                        .contains("beta / alpha / alpha-1.jar", "alpha / beta / beta-1.jar");
            });
        }
        assertThat(pending.revokeByModule("alpha-1.jar").outcome()).isEqualTo(PendingChanges.RevokeResult.Outcome.REVOKED);
        assertThat(pending.list()).singleElement().extracting(PendingChanges.PendingChange::module).isEqualTo("alpha");
    }

    @ParameterizedTest
    @CsvSource({"alpha, beta", "beta, alpha"})
    void ambiguousUninstallPreservesBothInstalls(String shared, String other) {
        var journal = new ModuleFileTransactions(dataFolder);
        queueInstall(journal, shared, "First");
        queueInstall(journal, other, shared);
        var pending = new PendingChanges(journal);
        var before = pending.list();

        var result = PluginInstallUtils.requestUninstall(shared, null, codeSources);

        assertThat(pending.list()).isEqualTo(before);
        assertThat(result.queued()).isFalse();
        assertThat(result.replies()).singleElement().satisfies(reply -> {
            assertThat(reply.key().path()).isEqualTo("upm.uninstall.refused.pending_ambiguous");
            assertThat(PendingTestValues.values(reply.args()).toString()).contains("First", shared, other);
        });
        var retry = PluginInstallUtils.requestUninstall(other, null, codeSources);
        assertThat(PendingTestValues.keys(retry)).containsExactly(UpmKeys.UNINSTALL_CANCELLED_INSTALL);
        assertThat(pending.list()).singleElement().extracting(PendingChanges.PendingChange::module).isEqualTo("First");
    }

    @ParameterizedTest
    @CsvSource({"alpha, First, beta, alpha", "beta, alpha, alpha, First"})
    void ambiguousUninstallPreservesDownload(String stored, String name, String active, String downloadingName) {
        var journal = new ModuleFileTransactions(dataFolder);
        queueInstall(journal, stored, name);
        var result = journal.stageChange(active, "1", downloadingName, null, List::of, ignored -> null,
                catalogue(active, "1"), (link, file, folder) -> {
                    PluginInstallUtils.requestUninstall("alpha", null, codeSources);
                    moduleJar(new File(folder, file), downloadingName, "1", active);
                }, null);

        assertThat(result.getOutcome()).isEqualTo(ModuleFileTransactions.StageResult.Outcome.QUEUED_INSTALL);
        assertThat(new PendingChanges(journal).list()).extracting(PendingChanges.PendingChange::module)
                .containsExactlyInAnyOrder("First", "alpha");
    }

    @Test
    void ambiguousUninstallPreservesTwoActiveDownloads() {
        var journal = new ModuleFileTransactions(dataFolder);
        var first = journal.stageChange("alpha", "1", "First", null, List::of, ignored -> null,
                catalogue("alpha", "1"), (link, file, folder) -> {
                    // Keep both reservations active until the uninstall has replied.
                    var second = journal.stageChange("beta", "1", "alpha", null, List::of, ignored -> null,
                            catalogue("beta", "1"), (url, jar, dir) -> {
                                var result = PluginInstallUtils.requestUninstall("alpha", null, codeSources);
                                assertThat(result.replies()).singleElement().satisfies(reply -> {
                                    assertThat(reply.key()).isEqualTo(UpmKeys.UNINSTALL_REFUSED_PENDING_AMBIGUOUS);
                                    assertThat(PendingTestValues.values(reply.args()).getLast().toString())
                                            .contains("First / alpha", "alpha / beta");
                                });
                                moduleJar(new File(dir, jar), "alpha", "1", "beta");
                            }, null);
                    assertThat(second.getOutcome()).isEqualTo(ModuleFileTransactions.StageResult.Outcome.QUEUED_INSTALL);
                    moduleJar(new File(folder, file), "First", "1", "alpha");
                }, null);

        assertThat(first.getOutcome()).isEqualTo(ModuleFileTransactions.StageResult.Outcome.QUEUED_INSTALL);
        assertThat(new PendingChanges(journal).list()).extracting(PendingChanges.PendingChange::module)
                .containsExactlyInAnyOrder("First", "alpha");
    }

    @ParameterizedTest
    @CsvSource({"Twin, twin, Amber", "Twin, amber, Twin", "blue, amber, blue", "BlueJar, amber, BlueJar"})
    @DisplayName("#1648: a name shared by a loaded module and a pending install removes neither")
    void loadedAndPendingShareAName_refusesAndKeepsBoth(String shared, String pendingKey, String pendingName) throws IOException {
        var journal = new ModuleFileTransactions(dataFolder);
        File jar = loadTwin("blue", "BlueJar");
        queueInstall(journal, pendingKey, pendingName);
        List<String> before = treeOf(transactions);

        var result = PluginInstallUtils.requestUninstall(shared, null, codeSources);

        assertThat(treeOf(transactions)).isEqualTo(before);
        assertThat(jar).exists();
        assertThat(result.queued()).isFalse();
        assertThat(result.replies()).singleElement().satisfies(reply -> {
            assertThat(reply.key().path()).isEqualTo("upm.uninstall.refused.loaded_and_pending");
            assertThat(PendingTestValues.values(reply.args())).startsWith(shared, "Twin / blue")
                    .contains("/upm revoke " + pendingKey).anySatisfy(value -> assertThat(value.toString())
                            .contains(pendingName, pendingKey, pendingKey + "-1.jar"));
        });
        // The command offered for the loaded module selects it and leaves the pending install alone.
        String command = PendingTestValues.values(result.replies().getFirst().args()).getLast().toString();
        String offered = command.substring("/upm uninstall ".length());
        assertThat(offered).isNotEqualTo(shared);
        assertThat(PendingTestValues.keys(PluginInstallUtils.requestUninstall(offered, null, codeSources)))
                .containsExactly(UpmKeys.UNINSTALL_QUEUED);
        assertThat(pending().list()).extracting(PendingChanges.PendingChange::kind)
                .containsExactlyInAnyOrder(PendingChanges.Kind.INSTALL, PendingChanges.Kind.UNINSTALL);
        // The command offered for the pending install cancels only that install.
        assertThat(pending().revokeByModule(pendingKey).outcome()).isEqualTo(PendingChanges.RevokeResult.Outcome.REVOKED);
        assertThat(pending().list()).singleElement().satisfies(item -> {
            assertThat(item.kind()).isEqualTo(PendingChanges.Kind.UNINSTALL);
            assertThat(item.files()).containsExactly(jar.getName());
        });
    }

    @Test
    @DisplayName("#1648: a download that shares the loaded module's name is neither cancelled nor ignored")
    void loadedAndDownloadingShareAName_refusesAndKeepsTheDownload() throws IOException {
        var journal = new ModuleFileTransactions(dataFolder);
        loadTwin("blue", "BlueJar");
        var staged = journal.stageChange("twin", "1", "Amber", null, List::of, ignored -> null,
                catalogue("twin", "1"), (link, file, folder) -> {
                    var result = PluginInstallUtils.requestUninstall("Twin", null, codeSources);
                    assertThat(result.replies()).singleElement().satisfies(reply -> {
                        assertThat(reply.key().path()).isEqualTo("upm.uninstall.refused.loaded_and_pending");
                        assertThat(PendingTestValues.values(reply.args()))
                                .contains("Amber / twin / twin-1.jar", "/upm revoke twin", "/upm uninstall blue");
                    });
                    moduleJar(new File(folder, file), "Amber", "1", "twin");
                }, null);

        assertThat(staged.getOutcome()).isEqualTo(ModuleFileTransactions.StageResult.Outcome.QUEUED_INSTALL);
        assertThat(pending().list()).singleElement().satisfies(item -> {
            assertThat(item.kind()).isEqualTo(PendingChanges.Kind.INSTALL);
            assertThat(item.module()).isEqualTo("Amber");
        });
    }

    @Test
    @DisplayName("#1648: without a name of its own, the loaded module can be uninstalled after the offered revocations")
    void loadedModuleWithoutAUniqueName_offersRevocationsFirst() throws IOException {
        var journal = new ModuleFileTransactions(dataFolder);
        File jar = loadTwin("blue", "Twin");
        // Each pending install takes one of the loaded module's names; the identifier alpha is also a pending name.
        queueInstall(journal, "alpha", "Twin");
        queueInstall(journal, "twin", "alpha");
        queueInstall(journal, "beta", "blue");

        var result = PluginInstallUtils.requestUninstall("Twin", null, codeSources);

        assertThat(pending().list()).hasSize(3);
        assertThat(result.replies()).singleElement().satisfies(reply -> {
            assertThat(reply.key().path()).isEqualTo("upm.uninstall.refused.loaded_and_pending_revoke_first");
            assertThat(PendingTestValues.values(reply.args()))
                    .contains("/upm revoke alpha-1.jar, /upm revoke twin", "/upm uninstall Twin");
        });
        assertThat(pending().revokeByModule("alpha-1.jar").outcome()).isEqualTo(PendingChanges.RevokeResult.Outcome.REVOKED);
        assertThat(pending().revokeByModule("twin").outcome()).isEqualTo(PendingChanges.RevokeResult.Outcome.REVOKED);
        assertThat(PendingTestValues.keys(PluginInstallUtils.requestUninstall("Twin", null, codeSources)))
                .containsExactly(UpmKeys.UNINSTALL_QUEUED);
        assertThat(pending().list()).anySatisfy(item -> assertThat(item.files()).containsExactly(jar.getName()));
    }

    @Test
    @DisplayName("#1648: an identifier another loaded module also reports is not offered")
    void sharedLoadedIdentifier_isNotOffered() throws IOException {
        var journal = new ModuleFileTransactions(dataFolder);
        loadTwin("demo", "Twin");
        queueInstall(journal, "twin", "Amber");

        var result = PluginInstallUtils.requestUninstall("Twin", null, codeSources);

        assertThat(result.replies()).singleElement().satisfies(reply -> {
            assertThat(reply.key().path()).isEqualTo("upm.uninstall.refused.loaded_and_pending_revoke_first");
            assertThat(PendingTestValues.values(reply.args())).contains("/upm revoke twin");
        });
    }

    @Test
    @DisplayName("#1648: names with spaces are quoted in the offered commands")
    void offeredCommandsQuoteNamesWithSpaces() throws IOException {
        var journal = new ModuleFileTransactions(dataFolder);
        loadTwin(null, "Blue Module");
        queueInstall(journal, "twin", "Amber");

        var result = PluginInstallUtils.requestUninstall("Twin", null, codeSources);

        assertThat(PendingTestValues.values(result.replies().getFirst().args()))
                .contains("/upm uninstall \"Blue Module\"");
        assertThat(PendingTestValues.keys(PluginInstallUtils.requestUninstall("Blue Module", null, codeSources)))
                .containsExactly(UpmKeys.UNINSTALL_QUEUED);
    }

    @Test
    @DisplayName("#1648: only waiting installs conflict, not a failed one or the module's own update")
    void failedInstallAndOwnUpdate_doNotRefuse() throws IOException {
        var journal = new ModuleFileTransactions(dataFolder);
        queueInstall(journal, "ultitools-demo", "Amber");
        failTheOnlyRecord();
        stage();

        assertThat(PendingTestValues.keys(PluginInstallUtils.requestUninstall("UltiTools-Demo", null, codeSources)))
                .containsExactly(UpmKeys.UNINSTALL_QUEUED, UpmKeys.UNINSTALL_ALSO_CANCELLED_UPDATE);
    }

    @Test
    @DisplayName("#1648: the offered revocation still selects only the install after the loaded module is queued for removal")
    void offeredRevocationAvoidsTheLoadedModulesNames() throws IOException {
        var journal = new ModuleFileTransactions(dataFolder);
        File jar = moduleJar(new File(modules, "blue-1.0.jar"), "BlueJar", "1.0", "blue");
        codeSources.with(loaded("twin", "blue"), jar);
        queueInstall(journal, "twin", "Amber");

        var result = PluginInstallUtils.requestUninstall("twin", null, codeSources);

        assertThat(PendingTestValues.values(result.replies().getFirst().args()))
                .contains("/upm revoke twin-1.jar", "/upm uninstall blue");
        assertThat(PluginInstallUtils.requestUninstall("blue", null, codeSources).queued()).isTrue();
        assertThat(pending().revokeByModule("twin-1.jar").outcome()).isEqualTo(PendingChanges.RevokeResult.Outcome.REVOKED);
        assertThat(pending().list()).singleElement().extracting(PendingChanges.PendingChange::kind)
                .isEqualTo(PendingChanges.Kind.UNINSTALL);
    }

    @ParameterizedTest
    @CsvSource({", Blue Module", "demo, BlueJar"})
    @DisplayName("#1648: the offered revocation works after the uninstall when the loaded module has no identifier of its own")
    void offeredRevocationWorksWithoutALoadedIdentifier(String identifyString, String declaredName) throws IOException {
        var journal = new ModuleFileTransactions(dataFolder);
        File jar = moduleJar(new File(modules, "blue-1.0.jar"), declaredName, "1.0", identifyString);
        codeSources.with(loaded("twin", identifyString), jar);
        queueInstall(journal, "twin", "Twin");

        var result = PluginInstallUtils.requestUninstall("twin", null, codeSources);

        assertThat(PendingTestValues.values(result.replies().getFirst().args())).contains("/upm revoke twin-1.jar");
        assertThat(PluginInstallUtils.requestUninstall(declaredName, null, codeSources).queued()).isTrue();
        assertThat(pending().revokeByModule("twin-1.jar").outcome()).isEqualTo(PendingChanges.RevokeResult.Outcome.REVOKED);
        assertThat(pending().list()).singleElement().extracting(PendingChanges.PendingChange::kind)
                .isEqualTo(PendingChanges.Kind.UNINSTALL);
    }

    @Test
    @DisplayName("#1648: a revocation offered during a download still works after the JAR replaces the catalogue name")
    void offeredRevocationSurvivesTheDownload() throws IOException {
        var journal = new ModuleFileTransactions(dataFolder);
        codeSources.with(loaded("twin", "blue"), moduleJar(new File(modules, "blue-1.0.jar"), "BlueJar", "1.0", "blue"));
        journal.stageChange("twin", "1", "Amber Shop", null, List::of, ignored -> null,
                catalogue("twin", "1"), (link, file, folder) -> {
                    var result = PluginInstallUtils.requestUninstall("twin", null, codeSources);
                    assertThat(PendingTestValues.values(result.replies().getFirst().args())).contains("/upm revoke twin-1.jar");
                    moduleJar(new File(folder, file), "AmberShop", "1", "twin");
                }, null);

        assertThat(pending().list()).singleElement().extracting(PendingChanges.PendingChange::module).isEqualTo("AmberShop");
        assertThat(pending().revokeByModule("twin-1.jar").outcome()).isEqualTo(PendingChanges.RevokeResult.Outcome.REVOKED);
    }

    /**
     * A and A2 type the shared name, A4 a name only the loaded module has. In the shared-identifier row the
     * identifier belongs to Demo as well, so it does not identify the loaded module.
     */
    @ParameterizedTest
    @CsvSource({"Twin, , Twin, Twin", "Blue, , Twin, Twin", "Blue, , Twin, Blue", "Blue, demo, Twin, Blue"})
    @DisplayName("#1648: a loaded module without its own identifier never swallows an install of the same name")
    void loadedWithoutIdentifier_keepsTheInstallOfTheSameName(String runtimeName, String identifyString,
                                                              String declaredName, String typed) throws IOException {
        var journal = new ModuleFileTransactions(dataFolder);
        File jar = moduleJar(new File(modules, "blue-1.0.jar"), declaredName, "1.0", identifyString);
        codeSources.with(loaded(runtimeName, identifyString), jar);
        queueInstall(journal, "amber", "Twin");
        List<String> before = treeOf(transactions);

        assertRevokeFirst(PluginInstallUtils.requestUninstall(typed, null, codeSources), runtimeName, "amber", typed);

        assertThat(treeOf(transactions)).isEqualTo(before);
        assertThat(pending().list()).singleElement().extracting(PendingChanges.PendingChange::kind)
                .isEqualTo(PendingChanges.Kind.INSTALL);
        revokeThenUninstall("amber", typed, jar, UpmKeys.UNINSTALL_QUEUED);
    }

    @Test
    @DisplayName("#1648: a loaded module without an identifier never cancels a download of the same name")
    void loadedWithoutIdentifier_keepsTheDownloadOfTheSameName() throws IOException {
        var journal = new ModuleFileTransactions(dataFolder);
        File jar = loadTwin(null, "Twin");
        var staged = journal.stageChange("amber", "1", "Twin", null, List::of, ignored -> null,
                catalogue("amber", "1"), (link, file, folder) -> {
                    assertRevokeFirst(PluginInstallUtils.requestUninstall("Twin", null, codeSources), "Twin", "amber", "Twin");
                    moduleJar(new File(folder, file), "Twin", "1", "amber");
                }, null);

        assertThat(staged.getOutcome()).isEqualTo(ModuleFileTransactions.StageResult.Outcome.QUEUED_INSTALL);
        assertThat(pending().list()).singleElement().extracting(PendingChanges.PendingChange::kind)
                .isEqualTo(PendingChanges.Kind.INSTALL);
        revokeThenUninstall("amber", "Twin", jar, UpmKeys.UNINSTALL_QUEUED);
    }

    @Test
    @DisplayName("#1648: an old JAR without an identifier and the install of its own newer version need a revocation first")
    void sameModuleWithoutIdentifierInTheOldJar_keepsTheInstall() throws IOException {
        // Both JARs declare com.example.demo.DemoModule, but only the new one has an identifier.
        File jar = moduleJar(new File(modules, "twin-old.jar"), "Twin", "1.0", null);
        UltiToolsPlugin old = loaded("Twin", null);
        PluginListSeeding.remove(pluginManager, demo);
        codeSources.with(old, jar);
        var staged = new ModuleFileTransactions(dataFolder).stageChange("demo", "2", "Twin", null, () -> List.of(old),
                codeSources, catalogue("demo", "2"), downloading("Twin", "2", "demo"), ignored -> "com.example.demo.DemoModule");
        assertThat(staged.getOutcome()).isEqualTo(ModuleFileTransactions.StageResult.Outcome.QUEUED_INSTALL);
        List<String> before = treeOf(transactions);

        assertRevokeFirst(PluginInstallUtils.requestUninstall("Twin", null, codeSources), "Twin", "demo", "Twin");

        assertThat(treeOf(transactions)).isEqualTo(before);
        revokeThenUninstall("demo", "Twin", jar, UpmKeys.UNINSTALL_QUEUED);
    }

    @Test
    @DisplayName("#1648 control: a failed install of the same name does not refuse an uninstall without an identifier")
    void loadedWithoutIdentifier_ignoresAFailedInstall() throws IOException {
        var journal = new ModuleFileTransactions(dataFolder);
        loadTwin(null, "Twin");
        queueInstall(journal, "amber", "Twin");
        failTheOnlyRecord();

        assertThat(PluginInstallUtils.requestUninstall("Twin", null, codeSources).queued()).isTrue();
    }

    @Test
    @DisplayName("#1648 control: with an identifier, a name only the loaded module has still uninstalls it")
    void loadedWithIdentifier_uninstallsByItsOwnName() throws IOException {
        var journal = new ModuleFileTransactions(dataFolder);
        File jar = moduleJar(new File(modules, "blue-1.0.jar"), "Twin", "1.0", "blue");
        codeSources.with(loaded("Blue", "blue"), jar);
        queueInstall(journal, "amber", "Twin");

        assertThat(PendingTestValues.keys(PluginInstallUtils.requestUninstall("Blue", null, codeSources)))
                .containsExactly(UpmKeys.UNINSTALL_QUEUED);
        assertThat(pending().list()).extracting(PendingChanges.PendingChange::kind)
                .containsExactlyInAnyOrder(PendingChanges.Kind.INSTALL, PendingChanges.Kind.UNINSTALL);
    }

    @ParameterizedTest
    @CsvSource({"twin, Amber, Twin / blue, blue", "amber, Twin, Twin / blue, blue", "amber, Twin, Twin, "})
    @DisplayName("#1906: a name shared by a module that is only on disk and a pending install removes neither")
    void onDiskAndPendingShareAName_refusesAndKeepsBoth(String pendingKey, String pendingName, String onDisk,
                                                        String identifyString) throws IOException {
        var journal = new ModuleFileTransactions(dataFolder);
        File jar = moduleJar(new File(modules, "blue-1.0.jar"), "Twin", "1.0", identifyString);
        queueInstall(journal, pendingKey, pendingName);
        List<String> before = treeOf(transactions);

        assertOnDiskRefusal(PluginInstallUtils.requestUninstall("Twin", null, codeSources), onDisk,
                pendingName + " / " + pendingKey + " / " + pendingKey + "-1.jar", pendingKey);

        assertThat(treeOf(transactions)).isEqualTo(before);
        assertThat(jar).exists();
        revokeThenUninstall(pendingKey, "Twin", jar, UpmKeys.UNINSTALL_QUEUED_NOT_LOADED);
    }

    @Test
    @DisplayName("#1906: a download that shares the name of a module on disk is neither cancelled nor ignored")
    void onDiskAndDownloadingShareAName_refusesAndKeepsTheDownload() throws IOException {
        var journal = new ModuleFileTransactions(dataFolder);
        moduleJar(new File(modules, "blue-1.0.jar"), "Twin", "1.0", "blue");
        var staged = journal.stageChange("twin", "1", "Amber", null, List::of, ignored -> null,
                catalogue("twin", "1"), (link, file, folder) -> {
                    assertOnDiskRefusal(PluginInstallUtils.requestUninstall("Twin", null, codeSources), "Twin / blue",
                            "Amber / twin / twin-1.jar", "twin");
                    moduleJar(new File(folder, file), "Amber", "1", "twin");
                }, null);

        assertThat(staged.getOutcome()).isEqualTo(ModuleFileTransactions.StageResult.Outcome.QUEUED_INSTALL);
        assertThat(pending().list()).singleElement().extracting(PendingChanges.PendingChange::kind)
                .isEqualTo(PendingChanges.Kind.INSTALL);
    }

    @Test
    @DisplayName("#1906 control: an unrelated or failed install does not refuse the uninstall of a module on disk")
    void onDiskWithoutASharedWaitingInstall_isQueued() throws IOException {
        var journal = new ModuleFileTransactions(dataFolder);
        moduleJar(new File(modules, "blue-1.0.jar"), "Twin", "1.0", "blue");
        queueInstall(journal, "twin", "Amber");
        failTheOnlyRecord();
        queueInstall(journal, "green", "Green");

        assertThat(PendingTestValues.keys(PluginInstallUtils.requestUninstall("Twin", null, codeSources)))
                .containsExactly(UpmKeys.UNINSTALL_QUEUED_NOT_LOADED);
    }

    @Test
    @DisplayName("#1906 control: the pending install of the module on disk itself is still cancelled")
    void onDiskWithItsOwnPendingInstall_cancelsTheInstall() throws IOException {
        var journal = new ModuleFileTransactions(dataFolder);
        moduleJar(new File(modules, "blue-1.0.jar"), "Twin", "1.0", "blue");
        queueInstall(journal, "blue", "Twin");

        assertThat(PendingTestValues.keys(PluginInstallUtils.requestUninstall("Twin", null, codeSources)))
                .containsExactly(UpmKeys.UNINSTALL_CANCELLED_INSTALL);
        assertThat(pending().list()).isEmpty();
    }

    @Test
    @DisplayName("#1958: a name that finds the loaded module only when case is ignored can be a pending install's exact name")
    void differentCaseOfALoadedName_doesNotHideThePendingInstall() throws IOException {
        File jar = moduleJar(new File(modules, "amber-1.0.jar"), "Amber", "1.0", "a");
        codeSources.with(loaded("Amber", "a"), jar);
        queueInstall(new ModuleFileTransactions(dataFolder), "b", "amber");
        var before = pending().list();

        var request = PluginInstallUtils.requestUninstall("amber", null, codeSources);

        assertThat(PendingTestValues.keys(request)).containsExactly(UpmKeys.UNINSTALL_REFUSED_LOADED_AND_PENDING);
        assertThat(pending().list()).isEqualTo(before);
        assertThat(jar).exists();
    }

    private static void assertOnDiskRefusal(PluginInstallUtils.PendingResult result, String onDisk, String matches,
                                            String install) {
        assertThat(result.queued()).isFalse();
        assertThat(result.replies()).singleElement().satisfies(reply -> {
            assertThat(reply.key().path()).isEqualTo("upm.uninstall.refused.on_disk_and_pending");
            assertThat(PendingTestValues.values(reply.args())).containsExactly("Twin", onDisk, "blue-1.0.jar", matches,
                    "/upm revoke " + install, "/upm uninstall Twin");
        });
    }

    private static void assertRevokeFirst(PluginInstallUtils.PendingResult result, String loaded, String install, String typed) {
        assertThat(result.queued()).isFalse();
        assertThat(result.replies()).singleElement().satisfies(reply -> {
            assertThat(reply.key().path()).isEqualTo("upm.uninstall.refused.loaded_and_pending_revoke_first");
            assertThat(PendingTestValues.values(reply.args())).containsExactly(typed, loaded,
                    "Twin / " + install + " / " + install + ("demo".equals(install) ? "-2.jar" : "-1.jar"),
                    "/upm revoke " + install, "/upm uninstall " + typed);
        });
    }

    private void revokeThenUninstall(String install, String typed, File jar, com.ultikits.ultitools.text.MessageKey reply) {
        assertThat(pending().revokeByModule(install).outcome()).isEqualTo(PendingChanges.RevokeResult.Outcome.REVOKED);
        assertThat(PendingTestValues.keys(PluginInstallUtils.requestUninstall(typed, null, codeSources)))
                .containsExactly(reply);
        assertThat(pending().list()).singleElement().satisfies(item -> {
            assertThat(item.kind()).isEqualTo(PendingChanges.Kind.UNINSTALL);
            assertThat(item.files()).containsExactly(jar.getName());
        });
    }

    private void failTheOnlyRecord() throws IOException {
        File[] records = transactions.listFiles((dir, name) -> name.endsWith(".json"));
        assertThat(records).hasSize(1);
        Files.writeString(records[0].toPath(), Files.readString(records[0].toPath())
                .replace("\"state\": \"PENDING\"", "\"state\": \"FAILED\""));
        assertThat(pending().list()).singleElement().extracting(PendingChanges.PendingChange::state)
                .isEqualTo(PendingChanges.State.FAILED);
    }

    private File loadTwin(String identifyString, String declaredName) throws IOException {
        File jar = moduleJar(new File(modules, "blue-1.0.jar"), declaredName, "1.0", identifyString);
        codeSources.with(loaded("Twin", identifyString), jar);
        return jar;
    }

    private static void queueInstall(ModuleFileTransactions journal, String key, String name) {
        assertThat(journal.stageChange(key, "1", name, null, List::of, ignored -> null, catalogue(key, "1"),
                downloading(name, "1", key), null).getOutcome())
                .isEqualTo(ModuleFileTransactions.StageResult.Outcome.QUEUED_INSTALL);
    }

    @AfterEach
    void tearDown() throws IOException {
        permissions(modules, "rwx------");
        MockBukkitHelper.safeUnmock();
    }

    private UltiToolsPlugin loaded(String runtimeName, String identifyString) {
        UltiToolsPlugin plugin = loadedModule(runtimeName, "1.0", identifyString);
        doCallRealMethod().when(plugin).unregisterSelf();
        PluginListSeeding.add(pluginManager, plugin);
        return plugin;
    }

    private PendingChanges pending() { return new PendingChanges(new ModuleFileTransactions(dataFolder)); }

    private void stage() {
        ModuleFileTransactions.StageResult result = new ModuleFileTransactions(dataFolder).stageUpdate("demo",
                Collections.singletonList(demo), codeSources, catalogue("demo", "1.1"),
                downloading("UltiTools-Demo", "1.1", "demo"));
        assertThat(result.getOutcome()).isEqualTo(ModuleFileTransactions.StageResult.Outcome.STAGED);
    }

    private static void permissions(File folder, String permissions) throws IOException {
        Path path = folder.toPath();
        if (Files.isDirectory(path)) {
            Set<PosixFilePermission> perms = PosixFilePermissions.fromString(permissions);
            Files.setPosixFilePermissions(path, perms);
        }
    }

    /** Makes the modules folder unlistable but leaves its files reachable by path; skips where that cannot be done. */
    private void makeModulesFolderUnlistable() throws IOException {
        Assumptions.assumeTrue(modules.toPath().getFileSystem().supportedFileAttributeViews().contains("posix"),
                "needs POSIX permissions");
        permissions(modules, "-wx------");
        Assumptions.assumeTrue(modules.list() == null, "permissions are not enforced for this user");
    }

    /** What a start does next: applies what is recorded, before any module loads. */
    private List<String> nextStart() throws IOException {
        permissions(modules, "rwx------");
        new ModuleFileTransactions(dataFolder).applyBeforeLoad();
        return namesIn(modules);
    }

    @Test
    @DisplayName("round 10: by the declared name with an unlistable modules folder, the staged update is cancelled and the next start does not revive the module")
    void unlistableFolderByDeclaredName_keepsTheStagedUpdate() throws IOException {
        stage();
        makeModulesFolderUnlistable();
        var request = PluginInstallUtils.requestUninstall("UltiTools-Demo", null, codeSources);
        assertThat(PendingTestValues.keys(request)).containsExactly(UpmKeys.UNINSTALL_FOLDER_UNREADABLE);
        assertThat(pluginManager.getPluginList()).contains(demo);
        assertThat(pending().list()).singleElement().satisfies(item -> assertThat(item.kind()).isEqualTo(PendingChanges.Kind.UPDATE));
    }

    @Test
    @DisplayName("round 10: by the declared name with the JAR deleted, the staged update is cancelled")
    void deletedByDeclaredName_cancelsTheStagedUpdate() throws IOException {
        stage();
        var request = PluginInstallUtils.requestUninstall("UltiTools-Demo", null, codeSources);
        assertThat(PendingTestValues.keys(request)).containsExactly(UpmKeys.UNINSTALL_QUEUED, UpmKeys.UNINSTALL_ALSO_CANCELLED_UPDATE);
        assertThat(pluginManager.getPluginList()).contains(demo);
        assertThat(treeOf(transactions)).singleElement().asString().startsWith("remove-");
        assertThat(nextStart()).isEmpty();
    }

    @Test
    @DisplayName("round 10: by the declared name with the deletion deferred, the staged update is cancelled and only the removal remains")
    void deferredByDeclaredName_cancelsTheStagedUpdate() throws IOException {
        stage();
        Assumptions.assumeTrue(modules.toPath().getFileSystem().supportedFileAttributeViews().contains("posix"),
                "needs POSIX permissions");
        permissions(modules, "r-x------");
        Assumptions.assumeFalse(Files.isWritable(modules.toPath()), "permissions are not enforced for this user");
        var request = PluginInstallUtils.requestUninstall("UltiTools-Demo", null, codeSources);
        assertThat(PendingTestValues.keys(request)).containsExactly(UpmKeys.UNINSTALL_QUEUED, UpmKeys.UNINSTALL_ALSO_CANCELLED_UPDATE);
        assertThat(pluginManager.getPluginList()).contains(demo);
        assertThat(treeOf(transactions)).singleElement().asString().startsWith("remove-");
        assertThat(nextStart()).isEmpty();
    }

    @Test
    @DisplayName("round 10: a download running when the module is uninstalled by the declared name, folder unlistable, is cancelled")
    void runningDownloadByDeclaredNameUnlistableFolder_isNotCancelled() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<ModuleFileTransactions.StageResult> staging = pool.submit(() ->
                    new ModuleFileTransactions(dataFolder).stageUpdate("demo", Collections.singletonList(demo),
                            codeSources, catalogue("demo", "1.1"), (link, name, folder) -> {
                                entered.countDown();
                                try {
                                    release.await(20, TimeUnit.SECONDS);
                                } catch (InterruptedException e) {
                                    Thread.currentThread().interrupt();
                                    throw new IOException(e);
                                }
                                moduleJar(new File(folder, name), "UltiTools-Demo", "1.1", "demo");
                            }));
            assertThat(entered.await(10, TimeUnit.SECONDS)).isTrue();
            makeModulesFolderUnlistable();

            var request = PluginInstallUtils.requestUninstall("UltiTools-Demo", null, codeSources);
            assertThat(PendingTestValues.keys(request)).containsExactly(UpmKeys.UNINSTALL_FOLDER_UNREADABLE);
            permissions(modules, "rwx------");
            release.countDown();
            assertThat(staging.get(20, TimeUnit.SECONDS).getOutcome()).isEqualTo(ModuleFileTransactions.StageResult.Outcome.STAGED);
            assertThat(pending().list()).singleElement().satisfies(item -> assertThat(item.kind()).isEqualTo(PendingChanges.Kind.UPDATE));
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
    }

    @Test
    @DisplayName("self-review: an identify-string another loaded module also reports never cancels that module's update")
    void sharedIdentifyString_doesNotCancelTheOtherModulesUpdate() throws IOException {
        // A misconfiguration, but a real one: two modules whose plugin.yml files carry the same
        // identify-string. Demo's update is staged; uninstalling Twin must not cancel it -- the
        // identify-string is not Twin's alone, exactly as a name another loaded module owns is not.
        File twinJar = moduleJar(new File(modules, "twin-1.0.jar"), "Twin", "1.0", "demo");
        UltiToolsPlugin twin = loaded("Twin", "demo");
        codeSources.with(twin, twinJar);
        stage();
        var request = PluginInstallUtils.requestUninstall("Twin", null, codeSources);
        assertThat(PendingTestValues.keys(request)).containsExactly(UpmKeys.UNINSTALL_QUEUED);
        assertThat(twinJar).exists();
        assertThat(pending().list()).extracting(PendingChanges.PendingChange::kind)
                .containsExactlyInAnyOrder(PendingChanges.Kind.UPDATE, PendingChanges.Kind.UNINSTALL);
    }

    @Test
    @DisplayName("gate 1 A-P2: a runtime name another loaded module also answers to never cancels that module's update")
    void sharedRuntimeName_doesNotCancelTheOtherModulesUpdate() throws IOException {
        // Two loaded modules both built with the runtime name "Shared" (it is a constructor argument,
        // not metadata). Target's JAR declares "TargetDeclared", so an uninstall by that name selects
        // Target alone; Other's staged update must survive it, exactly as Other's names are not keys.
        File targetJar = moduleJar(new File(modules, "target-1.0.jar"), "TargetDeclared", "1.0", "target");
        UltiToolsPlugin target = loaded("Shared", "target");
        codeSources.with(target, targetJar);
        File otherJar = moduleJar(new File(modules, "other-1.0.jar"), "OtherDeclared", "1.0", "other");
        UltiToolsPlugin other = loaded("Shared", "other");
        codeSources.with(other, otherJar);
        ModuleFileTransactions.StageResult staged = new ModuleFileTransactions(dataFolder).stageUpdate("other",
                Collections.singletonList(other), codeSources, catalogue("other", "1.1"),
                downloading("OtherDeclared", "1.1", "other"));
        assertThat(staged.getOutcome()).isEqualTo(ModuleFileTransactions.StageResult.Outcome.STAGED);
        var request = PluginInstallUtils.requestUninstall("TargetDeclared", null, codeSources);
        assertThat(PendingTestValues.keys(request)).containsExactly(UpmKeys.UNINSTALL_QUEUED);
        assertThat(targetJar).exists();
        assertThat(pending().list()).extracting(PendingChanges.PendingChange::kind)
                .containsExactlyInAnyOrder(PendingChanges.Kind.UPDATE, PendingChanges.Kind.UNINSTALL);
    }

    @Test
    @DisplayName("Codex round 16: a module loaded from a JAR outside the modules folder never cancels the update of a module JAR sharing its file name")
    void externalJarSharingAFileName_doesNotCancelTheOtherModulesUpdate() throws IOException {
        // The external module's JAR has the same file name as Demo's JAR in the modules folder. An
        // update's old JAR is always directly in the modules folder, so the external one's name must
        // never be matched against it.
        File external = moduleJar(new File(serverRoot, "elsewhere/demo-1.0.jar"), "External", "1.0", "external");
        UltiToolsPlugin outside = loaded("External", "external");
        codeSources.with(outside, external);
        stage();
        var request = PluginInstallUtils.requestUninstall("External", null, codeSources);
        assertThat(PendingTestValues.keys(request)).containsExactly(UpmKeys.UNINSTALL_NO_JAR);
        assertThat(pending().list()).singleElement().satisfies(item -> assertThat(item.kind()).isEqualTo(PendingChanges.Kind.UPDATE));
        assertThat(pluginManager.getPluginList()).contains(demo, outside);
    }

    @Test
    @DisplayName("round 19: an update held for the operator refuses /upm uninstall of the module before anything is unloaded or deleted")
    void updateHeldForTheOperator_refusesTheUninstall() throws IOException {
        stage();
        File[] records = transactions.listFiles((dir, name) -> name.endsWith(".json"));
        assertThat(records).hasSize(1);
        String text = new String(Files.readAllBytes(records[0].toPath()), java.nio.charset.StandardCharsets.UTF_8)
                .replace("\"state\": \"PENDING\"", "\"state\": \"NEEDS_OPERATOR\"");
        Files.write(records[0].toPath(), text.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        List<String> tree = treeOf(transactions);
        var request = PluginInstallUtils.requestUninstall("Demo", null, codeSources);
        assertThat(PendingTestValues.keys(request)).containsExactly(UpmKeys.UNINSTALL_REFUSED_HELD_FOR_OPERATOR);
        assertThat(PendingTestValues.values(request.replies().getFirst().args())).contains(records[0].getAbsolutePath());
        assertThat(pluginManager.getPluginList()).contains(demo);
        assertThat(new File(modules, "demo-1.0.jar")).exists();
        assertThat(treeOf(transactions)).isEqualTo(tree);
    }

    @Test
    @DisplayName("round 10 control: uninstalling another module leaves this module's staged update alone")
    void uninstallingAnotherModule_leavesTheUpdate() throws IOException {
        File otherJar = moduleJar(new File(modules, "other-1.0.jar"), "Other", "1.0", "other");
        UltiToolsPlugin other = loaded("Other", "other");
        codeSources.with(other, otherJar);
        stage();
        var request = PluginInstallUtils.requestUninstall("Other", null, codeSources);
        assertThat(PendingTestValues.keys(request)).containsExactly(UpmKeys.UNINSTALL_QUEUED);
        assertThat(otherJar).exists();
        assertThat(pending().list()).extracting(PendingChanges.PendingChange::kind)
                .containsExactlyInAnyOrder(PendingChanges.Kind.UPDATE, PendingChanges.Kind.UNINSTALL);
    }
}
