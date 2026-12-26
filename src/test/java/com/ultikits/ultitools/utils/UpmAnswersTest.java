package com.ultikits.ultitools.utils;

import static com.ultikits.ultitools.utils.ModuleUpdateFixtures.catalogue;
import static com.ultikits.ultitools.utils.ModuleUpdateFixtures.moduleJar;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import net.kyori.adventure.text.Component;
import org.bukkit.command.CommandSender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockbukkit.mockbukkit.MockBukkit;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.abstracts.command.CommandMessageTestSupport;
import com.ultikits.ultitools.abstracts.command.CommandRuntime;
import com.ultikits.ultitools.abstracts.command.CommandTestExtension;
import com.ultikits.ultitools.commands.PluginInstallCommands;
import com.ultikits.ultitools.manager.ModuleJarIndex;
import com.ultikits.ultitools.manager.PluginManager;
import com.ultikits.ultitools.manager.UpdateManager;
import com.ultikits.ultitools.utils.ModuleFileTransactions.StageResult;
import com.ultikits.ultitools.utils.ModuleFileTransactions.StartOutcome;
import com.ultikits.ultitools.utils.PendingChanges.RevokeResult.Outcome;

/** The answers of {@code /upm} name the module that the command acts on, or say that it did nothing. */
@DisplayName("/upm answers what it did (#2021, #2022, #2023, #2024)")
@ExtendWith(CommandTestExtension.class)
@ExtendWith(TestHelper.UltiToolsStateExtension.class)
class UpmAnswersTest {
    @TempDir
    File serverRoot;

    private File modules;
    private ModuleFileTransactions transactions;
    private PendingChanges pending;
    private final List<UltiToolsPlugin> loaded = new ArrayList<>();
    private final List<String> messages = new ArrayList<>();
    private CommandSender sender;

    @BeforeEach
    void setUp() {
        MockBukkitHelper.ensureCleanState();
        MockBukkit.mock();
        File data = ModuleUpdateFixtures.dataFolderIn(serverRoot);
        modules = ModuleFileTransactions.modulesFolder(data);
        transactions = new ModuleFileTransactions(data);
        pending = new PendingChanges(transactions);
        ModuleJarIndex index = mock(ModuleJarIndex.class);
        when(index.jarsDeclaring(any())).thenReturn(List.of());
        PluginManager manager = mock(PluginManager.class);
        when(manager.getPluginList()).thenAnswer(call -> List.copyOf(loaded));
        when(manager.getModuleJarIndex()).thenReturn(index);
        UpdateManager updates = mock(UpdateManager.class);
        when(updates.isCheckComplete()).thenReturn(true);
        when(updates.getModuleUpdates()).thenReturn(Map.of());
        UltiTools framework = TestHelper.mockUltiToolsInstance();
        when(framework.getDataFolder()).thenReturn(data);
        when(framework.getPluginManager()).thenReturn(manager);
        when(framework.getUpdateManager()).thenReturn(updates);
        when(framework.getModuleFileTransactions()).thenReturn(transactions);
        sender = mock(CommandSender.class);
        doAnswer(call -> messages.add(CommandMessageTestSupport.plain(call.getArgument(0))))
                .when(sender).sendMessage(any(Component.class));
    }

    @AfterEach
    void tearDown() {
        MockBukkitHelper.safeUnmock();
    }

    @ParameterizedTest
    @ValueSource(strings = {"amber", "AMBER", "amb-1", "AMBER-1.0.JAR"})
    @DisplayName("#2021: a pending change is undone whatever the case of the name")
    void revokeIgnoresCase(String argument) throws IOException {
        jar("amber-1.0.jar", "Amber", "amb-1");
        uninstall("Amber");

        assertThat(pending.revokeByModule(argument).outcome()).isEqualTo(Outcome.REVOKED);
        assertThat(pending.list()).isEmpty();
    }

    @Test
    @DisplayName("#2021: an exact name wins; a name that fits several changes only in another case undoes none")
    void revokePrefersTheExactName() {
        install("a", "Amber");
        install("b", "amber");

        var refused = pending.revokeByModule("AMBER");
        assertThat(refused.outcome()).isEqualTo(Outcome.FAILED);
        assertThat(refused.error()).contains("Amber / a", "amber / b");
        assertThat(pending.list()).hasSize(2);

        assertThat(pending.revokeByModule("amber").outcome()).isEqualTo(Outcome.REVOKED);
        assertThat(pending.list()).singleElement().extracting(PendingChanges.PendingChange::module).isEqualTo("Amber");
    }

    @ParameterizedTest
    @ValueSource(strings = {"Twin", "TWIN"})
    @DisplayName("#2022: a name shared by a loaded module and another module's waiting install updates neither")
    void updateListsALoadedModuleAndAnotherWaitingOne(String argument) {
        load("Twin", "amber");
        install("blue", "Twin");
        var before = pending.list();

        update(argument);

        assertThat(messages).singleElement().asString().startsWith("无法更新 " + argument)
                .contains("Twin / amber", "Twin / blue / blue-1.jar", "JAR 文件名", "没有做任何改动");
        assertThat(pending.list()).isEqualTo(before);
    }

    @Test
    @DisplayName("#2022: the exact name of a loaded module is not another module's change that differs in case")
    void updateOfTheExactLoadedNameLeavesTheOtherChangeAlone() {
        load("amber", "a");
        install("b", "Amber");

        update("amber");

        assertThat(messages).containsExactly("没有可用的更新。");
    }

    @Test
    @DisplayName("#2022: two waiting changes with one name are listed, not called unknown")
    void updateListsTwoWaitingChanges() {
        install("amber", "Twin");
        install("blue", "Twin");

        update("Twin");

        assertThat(messages).singleElement().asString().contains("Twin / amber", "Twin / blue", "没有做任何改动");
    }

    @ParameterizedTest
    @ValueSource(strings = {"Twin", "twin", "amber"})
    @DisplayName("#2022: a waiting change of the loaded module itself is still the one that is meant")
    void updateStillFindsTheChangeOfTheLoadedModule(String argument) throws IOException {
        load("Twin", "amber");
        assertThat(PendingTestValues.queueRemoval(transactions, "Twin", "amber", jar("amber-1.0.jar", "Twin", "amber")).queued())
                .isTrue();

        update(argument);

        assertThat(messages.getLast()).contains("Twin 正在等待下次重启时卸载");
    }

    @Test
    void updateStillFindsTheRemovalOfALoadedModuleWithoutAnIdentifier() throws IOException {
        load("twin", null);
        assertThat(PendingTestValues.queueRemoval(transactions, "twin", null, jar("twin-1.0.jar", "twin", null)).queued()).isTrue();

        update("twin");

        assertThat(messages.getLast()).contains("twin 正在等待下次重启时卸载");
    }

    @Test
    @DisplayName("#2023: the removal of a module does not count as the one of another module with the same identifier")
    void uninstallSaysThatTheOtherModuleIsNotQueued() throws IOException {
        File amber = jar("amber-1.0.jar", "Amber", "twin");
        File blue = jar("blue-1.0.jar", "Blue", "twin");
        uninstall("Amber");
        messages.clear();

        uninstall("Blue");

        assertThat(messages).singleElement().asString().contains("Blue", "blue-1.0.jar", "Amber", "amber-1.0.jar",
                "/upm uninstall Blue", "/upm revoke twin").doesNotContain("已在等待下次重启时卸载");
        assertThat(pending.list()).singleElement().satisfies(change ->
                assertThat(change.files()).containsExactly("amber-1.0.jar"));
        transactions.applyBeforeLoad();
        assertThat(amber).doesNotExist();
        assertThat(blue).exists();

        messages.clear();
        uninstall("Blue");
        assertThat(messages).first().asString().contains("已加入待生效清单：Blue");
    }

    @Test
    @DisplayName("#2023: both offered next steps queue the module that was not queued")
    void revokingTheOtherRemovalFirstWorksToo() throws IOException {
        jar("amber-1.0.jar", "Amber", "twin");
        jar("blue-1.0.jar", "Blue", "twin");
        uninstall("Amber");

        assertThat(pending.revokeByModule("twin").outcome()).isEqualTo(Outcome.REVOKED);
        uninstall("Blue");

        assertThat(pending.list()).singleElement().satisfies(change ->
                assertThat(change.files()).containsExactly("blue-1.0.jar"));
    }

    @Test
    @DisplayName("#2023: a copy added after the uninstall was queued is not said to be queued")
    void aCopyAddedLaterIsNamed() throws IOException {
        jar("amber-1.0.jar", "Amber", "amber");
        uninstall("Amber");
        messages.clear();
        uninstall("Amber");
        assertThat(messages).containsExactly("Amber 已在等待下次重启时卸载。");
        jar("amber-2.0.jar", "Amber", "amber");
        messages.clear();

        uninstall("Amber");

        assertThat(messages).singleElement().asString().contains("amber-2.0.jar").doesNotContain("已在等待下次重启时卸载");
    }

    @Test
    @DisplayName("#2023: a JAR replaced under its own name after the uninstall was queued is not said to be queued")
    void aJarReplacedLaterIsNamed() throws IOException {
        File jar = jar("amber-1.0.jar", "Amber", "amber");
        uninstall("Amber");
        moduleJar(jar, "Amber", "2.0", "amber");
        messages.clear();

        uninstall("Amber");

        assertThat(messages).singleElement().asString().startsWith("Amber 的 amber-1.0.jar 没有加入待生效清单")
                .contains("加入清单时的那份 amber-1.0.jar", "/upm revoke amber");
        transactions.applyBeforeLoad();
        assertThat(jar).exists();
    }

    @Test
    @DisplayName("#2023: a running module without a JAR does not borrow the waiting removal of another module")
    void aRunningModuleWithoutAJarIsNotSaidToBeQueued() throws IOException {
        jar("amber-1.0.jar", "Amber", "twin");
        uninstall("Amber");
        load("Blue", "twin");
        messages.clear();

        uninstall("Blue");

        assertThat(messages).first().asString().contains("Blue 正在运行", "没有识别出它的 JAR");
        assertThat(messages).noneMatch(line -> line.contains("已在等待下次重启时卸载"));
        assertThat(pending.list()).singleElement().extracting(PendingChanges.PendingChange::module).isEqualTo("Amber");
    }

    @Test
    @DisplayName("control: a running module whose recorded JAR was deleted since is still waiting to be uninstalled")
    void aRunningModuleWhoseJarIsGoneIsStillQueued() throws IOException {
        load("Amber", "amber");
        File jar = jar("amber-1.0.jar", "Amber", "amber");
        uninstall("Amber");
        Files.delete(jar.toPath());
        messages.clear();

        uninstall("Amber");

        assertThat(messages).containsExactly("Amber 已在等待下次重启时卸载。");
    }

    @Test
    @DisplayName("#2024: a JAR of the recorded size that cannot be read is named, and the uninstall is not counted as done")
    void anUnreadableRenamedJarIsNamed() throws IOException {
        File jar = jar("demo-1.0.0.jar", "Demo", "demo");
        uninstall("Demo");
        File renamed = new File(modules, "demo-old.jar");
        Files.move(jar.toPath(), renamed.toPath());
        Assumptions.assumeTrue(renamed.setReadable(false) && !Files.isReadable(renamed.toPath()),
                "file permissions are not enforced here");

        transactions.applyBeforeLoad();

        assertThat(renamed).exists();
        assertThat(startLog()).singleElement().satisfies(line -> {
            assertThat(line.getLevel()).isEqualTo(Level.WARNING);
            assertThat(line.getMessage()).contains("demo-1.0.0.jar", "demo-old.jar", "无法读取");
        });
        assertThat(transactions.startOutcomes()).singleElement().extracting(StartOutcome::result)
                .isEqualTo(StartOutcome.Result.NOT_APPLIED);
    }

    @Test
    @DisplayName("#2024: a queued JAR that was renamed is kept, named in a warning, and not counted as uninstalled")
    void aRenamedJarIsNamed() throws IOException {
        File jar = jar("demo-1.0.0.jar", "Demo", "demo");
        jar("other.jar", "Omed", "omed");
        uninstall("Demo");
        File renamed = new File(modules, "demo-old.jar");
        Files.move(jar.toPath(), renamed.toPath());

        transactions.applyBeforeLoad();

        assertThat(renamed).exists();
        assertThat(startLog()).singleElement().satisfies(line -> {
            assertThat(line.getLevel()).isEqualTo(Level.WARNING);
            assertThat(line.getMessage()).contains("Demo", "demo-1.0.0.jar", "demo-old.jar").doesNotContain("other.jar");
        });
        assertThat(transactions.startOutcomes()).singleElement().extracting(StartOutcome::result)
                .isEqualTo(StartOutcome.Result.NOT_APPLIED);
        assertThat(pending.list()).isEmpty();
    }

    @Test
    @DisplayName("#2024: a queued JAR that is gone is reported once, and the module counts as uninstalled")
    void aMissingJarIsReported() throws IOException {
        File jar = jar("demo-1.0.0.jar", "Demo", "demo");
        jar("other.jar", "Omed", "omed");
        uninstall("Demo");
        Files.delete(jar.toPath());

        transactions.applyBeforeLoad();

        assertThat(startLog()).singleElement().satisfies(line -> {
            assertThat(line.getLevel()).isEqualTo(Level.WARNING);
            assertThat(line.getMessage()).contains("Demo", "demo-1.0.0.jar").doesNotContain("other.jar");
        });
        assertThat(transactions.startOutcomes()).singleElement().extracting(StartOutcome::result)
                .isEqualTo(StartOutcome.Result.APPLIED);
        transactions.applyBeforeLoad();
        assertThat(startLog()).isEmpty();
    }

    @Test
    @DisplayName("#2024: the other recorded JARs are still deleted")
    void theOtherRecordedJarIsStillDeleted() throws IOException {
        File first = jar("demo-1.jar", "Demo", "demo");
        File second = jar("demo-2.jar", "Demo", "demo");
        Files.writeString(second.toPath(), "x", java.nio.file.StandardOpenOption.APPEND);
        uninstall("Demo");
        File renamed = new File(modules, "kept.jar");
        Files.move(second.toPath(), renamed.toPath());

        transactions.applyBeforeLoad();

        assertThat(first).doesNotExist();
        assertThat(renamed).exists();
        assertThat(startLog()).extracting(LogRecord::getLevel).containsExactlyInAnyOrder(Level.INFO, Level.WARNING);
    }

    private void update(String argument) {
        new PluginInstallCommands().updatePlugin(sender, argument);
    }

    private void uninstall(String argument) {
        new PluginInstallCommands().uninstallPlugin(sender, argument);
    }

    private void load(String name, String identifier) {
        UltiToolsPlugin module = mock(UltiToolsPlugin.class);
        when(module.getPluginName()).thenReturn(name);
        when(module.getIdentifyString()).thenReturn(identifier);
        loaded.add(module);
    }

    private File jar(String file, String name, String identifier) throws IOException {
        return moduleJar(new File(modules, file), name, "1.0", identifier);
    }

    private void install(String identifier, String name) {
        assertThat(transactions.stageChange(identifier, "1", name, null, List::of, module -> null, catalogue(identifier, "1"),
                (link, file, folder) -> moduleJar(new File(folder, file), name, "1", identifier), null).getOutcome())
                .isEqualTo(StageResult.Outcome.QUEUED_INSTALL);
    }

    private List<LogRecord> startLog() {
        var lines = new ArrayList<LogRecord>();
        Logger logger = Logger.getAnonymousLogger();
        logger.setUseParentHandlers(false);
        logger.addHandler(new Handler() {
            @Override
            public void publish(LogRecord line) {
                lines.add(line);
            }

            @Override
            public void flush() {
                // The lines are only kept in memory.
            }

            @Override
            public void close() {
                // The lines are only kept in memory.
            }
        });
        transactions.flushReports(logger, CommandRuntime.messages());
        return lines;
    }
}
