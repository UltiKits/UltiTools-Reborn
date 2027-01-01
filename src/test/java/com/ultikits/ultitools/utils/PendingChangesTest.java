package com.ultikits.ultitools.utils;

import static com.ultikits.ultitools.utils.ModuleUpdateFixtures.catalogue;
import static com.ultikits.ultitools.utils.ModuleUpdateFixtures.loadedModule;
import static com.ultikits.ultitools.utils.ModuleUpdateFixtures.moduleJar;
import static com.ultikits.ultitools.utils.ModuleUpdateFixtures.treeOf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.File;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.ArrayList;

import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.command.RemoteConsoleCommandSender;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.manager.FrameworkMessagesExtension;
import com.ultikits.ultitools.abstracts.command.CommandMessageTestSupport;
import com.ultikits.ultitools.abstracts.command.CommandRuntime;
import com.ultikits.ultitools.commands.PluginInstallCommands;
import com.ultikits.ultitools.scheduling.Scheduler;
import com.ultikits.ultitools.scheduling.TaskContext;
import com.ultikits.ultitools.utils.ModuleFileTransactions.CrashPoints;
import com.ultikits.ultitools.utils.ModuleFileTransactions.FileOps;
import com.ultikits.ultitools.utils.ModuleFileTransactions.StageResult;
import com.ultikits.ultitools.utils.ModuleFileTransactions.StartOutcome;
import com.ultikits.ultitools.utils.PendingChanges.Kind;
import com.ultikits.ultitools.utils.PendingChanges.RevokeResult.Outcome;
import com.ultikits.ultitools.utils.PendingChanges.State;
import com.google.gson.JsonParser;

class PendingChangesTest {
    @TempDir File server;
    private File data;
    private File modules;
    private File records;
    private ModuleFileTransactions transactions;
    private PendingChanges pending;
    private File oldJar;
    private List<UltiToolsPlugin> loaded;

    @BeforeEach
    void setUp() {
        data = ModuleUpdateFixtures.dataFolderIn(server);
        modules = ModuleFileTransactions.modulesFolder(data);
        records = ModuleFileTransactions.transactionsFolder(data);
        transactions = new ModuleFileTransactions(data);
        pending = new PendingChanges(transactions);
        loaded = List.of();
    }

    @AfterEach
    void resetLedger() {
        ModuleContentLedgers.install(ModuleContentLedger.NONE);
    }

    @ParameterizedTest
    @CsvSource({"alpha, beta", "beta, alpha"})
    @ExtendWith(FrameworkMessagesExtension.class)
    void ambiguousModuleNameLeavesBothInstallsIntact(String shared, String other) {
        queueInstall(shared, "First");
        queueInstall(other, shared);
        var before = pending.list();

        var result = pending.revokeByModule(shared);

        assertThat(result.outcome()).isEqualTo(Outcome.FAILED);
        assertThat(result.error()).contains("First", shared, other, "/upm revoke", ".jar");
        assertThat(pending.list()).isEqualTo(before);
        assertThat(pending.revokeByModule(other).outcome()).isEqualTo(Outcome.REVOKED);
        assertThat(pending.revokeByModule(shared).before().module()).isEqualTo("First");
    }

    @ParameterizedTest
    @CsvSource({"alpha, beta", "beta, alpha"})
    void ambiguousLookupDoesNotSelectAnIdentifier(String shared, String other) {
        queueInstall(shared, "First");
        queueInstall(other, shared);

        assertThat(transactions.pendingIdentifyString(shared)).isNull();
        assertThat(pending.findByModule(shared)).isNull();
        assertThat(transactions.pendingIdentifyString("First")).isEqualTo(shared);
        assertThat(transactions.pendingIdentifyString(other)).isEqualTo(other);
        var change = pending.findByModule(other);
        assertThat(pending.revoke(change.id(), change.revision(), true).outcome()).isEqualTo(Outcome.REVOKED);
        assertThat(pending.list()).singleElement().extracting(PendingChanges.PendingChange::module).isEqualTo("First");
    }

    @Test
    @ExtendWith(FrameworkMessagesExtension.class)
    void ambiguousRevokeUsesThePlayersLocaleForTheRetryHint() {
        queueInstall("alpha", "First");
        queueInstall("beta", "alpha");
        var player = mock(Player.class);
        var playerId = java.util.UUID.randomUUID();
        when(player.getUniqueId()).thenReturn(playerId);
        when(player.locale()).thenReturn(Locale.SIMPLIFIED_CHINESE);
        var replies = new ArrayList<String>();
        doAnswer(call -> replies.add(CommandMessageTestSupport.plain(call.getArgument(0))))
                .when(player).sendMessage(any(Component.class));
        try (var text = new CommandMessageTestSupport("en");
             var runtime = mockStatic(CommandRuntime.class);
             var bukkit = mockStatic(Bukkit.class);
             var framework = mockStatic(UltiTools.class)) {
            runtime.when(CommandRuntime::messages).thenReturn(text.messages());
            var scheduler = mock(Scheduler.class);
            var async = mock(TaskContext.class);
            when(scheduler.async()).thenReturn(async);
            runtime.when(CommandRuntime::scheduler).thenReturn(scheduler);
            bukkit.when(Bukkit::isPrimaryThread).thenReturn(true);
            bukkit.when(() -> Bukkit.getPlayer(playerId)).thenReturn(player);
            var instance = mock(UltiTools.class);
            when(instance.isEnabled()).thenReturn(true);
            framework.when(UltiTools::getInstance).thenReturn(instance);
            when(instance.getModuleFileTransactions()).thenReturn(transactions);
            new PluginInstallCommands().revoke(player, "alpha");
            var worker = org.mockito.ArgumentCaptor.forClass(Runnable.class);
            verify(async).run(worker.capture());
            worker.getValue().run();
        }
        assertThat(replies).singleElement().asString()
                .contains("未能撤销", "匹配到多项变更", "First", "beta", "请在 /upm revoke 后指定唯一的模块名")
                .doesNotContain("multiple changes match", "Run /upm revoke");
    }

    @Test
    void ambiguousRevokeLeavesBothStoredAndDownloadingInstallsIntact() {
        queueInstall("alpha", "First");
        var result = transactions.stageChange("beta", "1", "alpha", null,
                List::of, ignored -> null, catalogue("beta", "1"), (link, name, folder) -> {
                    assertThat(pending.list()).extracting(PendingChanges.PendingChange::state)
                            .containsExactlyInAnyOrder(State.PENDING, State.DOWNLOADING);
                    assertThat(pending.revokeByModule("alpha").outcome()).isEqualTo(Outcome.FAILED);
                    assertThat(pending.findByModule("alpha")).isNull();
                    assertThat(transactions.pendingIdentifyString("alpha")).isNull();
                    moduleJar(new File(folder, name), "alpha", "1", "beta");
                }, null);

        assertThat(result.getOutcome()).isEqualTo(StageResult.Outcome.QUEUED_INSTALL);
        assertThat(pending.list()).extracting(PendingChanges.PendingChange::module)
                .containsExactlyInAnyOrder("First", "alpha");
    }

    private void queueInstall(String key, String name) {
        assertThat(transactions.stageChange(key, "1", name, new PendingChanges.Requester("console", null),
                List::of, ignored -> null, catalogue(key, "1"), ModuleUpdateFixtures.downloading(name, "1", key),
                null).getOutcome()).isEqualTo(StageResult.Outcome.QUEUED_INSTALL);
    }

    @Test
    void installsOnlyAtStartupAndCommitsWhenThatJarLoads() throws IOException {
        assertThat(stage("1.1", true).getOutcome()).isEqualTo(StageResult.Outcome.QUEUED_INSTALL);
        var change = pending.list().getFirst();
        assertThat(change.kind()).isEqualTo(Kind.INSTALL);
        assertThat(change.state()).isEqualTo(State.PENDING);
        assertThat(change.requestedAt()).isPositive();
        assertThat(change.requestedBy()).isEqualTo(new PendingChanges.Requester("player", "Operator"));
        assertThat(change.fromVersion()).isNull();
        assertThat(change.id()).startsWith("install-");
        assertThat(change.recordFile()).exists();
        assertThat(treeOf(modules)).isEmpty();
        transactions.applyBeforeLoad();
        assertThat(Files.readString(change.recordFile().toPath())).contains("APPLIED");
        var target = new File(modules, "demo-1.1.jar");
        assertThat(target).exists();
        var module = loadedModule("Demo", "1.1", "demo");
        transactions.observeAfterLoad(List.of(module), ignored -> target);
        assertThat(transactions.startOutcomes()).containsExactly(
                new StartOutcome(Kind.INSTALL, "Demo", null, "1.1", StartOutcome.Result.APPLIED));
        assertThat(treeOf(records)).isEmpty();
    }

    @Test
    void installRetryIdentifiesRecoveredUninstallByRuntimeName() throws IOException {
        oldJar = moduleJar(new File(modules, "demo-1.jar"), "Demo", "1", "demo");
        var identity = new ModuleFileTransactions.RemovedModule(List.of(), List.of("Demo"), List.of(oldJar.getName()));
        assertThat(ModuleFileTransactions.underLock(() -> transactions.queueRemoval("Demo", null, "1",
                identity, List.of(oldJar), List.of(), mock(ConsoleCommandSender.class), false)).queued()).isTrue();
        Path legacy = pending.list().getFirst().recordFile().toPath();
        String original = Files.readString(legacy);
        Files.writeString(legacy, "{");

        var first = transactions.stageChange("demo", "2", "Catalogue", null, () -> loaded, ignored -> oldJar,
                catalogue("demo", "2"), (link, name, folder) -> {
                    throw new IOException("Download interrupted");
                }, null);
        assertThat(first.getOutcome()).isEqualTo(StageResult.Outcome.FAILED);

        Files.writeString(legacy, original);
        Supplier<StageResult> install = () -> transactions.stageChange(
                "demo", "2", "Catalogue", null, () -> loaded, ignored -> oldJar,
                catalogue("demo", "2"), (link, name, folder) -> moduleJar(new File(folder, name), "Demo", "2", "demo"), null);
        var retry = install.get();
        assertThat(retry.getOutcome()).isEqualTo(StageResult.Outcome.PENDING_UNINSTALL);
        assertThat(retry.getModuleName()).isEqualTo("Demo");
        assertThat(Files.readString(legacy)).isEqualTo(original);
        assertThat(pending.revokeByModule(retry.getModuleName()).outcome()).isEqualTo(Outcome.REVOKED);
        assertThat(install.get().getOutcome()).isEqualTo(StageResult.Outcome.QUEUED_INSTALL);
    }

    @Test
    void forcesTheTemporaryJournalBeforeReplacingTheRecord() throws IOException {
        FileChannel channel = mock(FileChannel.class);
        transactions = new ModuleFileTransactions(modules, records, FileOps.DEFAULT, reached -> {
            if (CrashPoints.BEFORE_RECORD_MOVED.equals(reached)) {
                assertThatCode(() -> verify(channel).force(true)).doesNotThrowAnyException();
            }
        });
        try (var channels = mockStatic(FileChannel.class, CALLS_REAL_METHODS)) {
            channels.when(() -> FileChannel.open(any(Path.class), eq(StandardOpenOption.WRITE))).thenReturn(channel);
            assertThat(stage("1.1", true).getOutcome()).isEqualTo(StageResult.Outcome.QUEUED_INSTALL);
        }
        verify(channel).close();
    }

    @Test
    @ExtendWith(FrameworkMessagesExtension.class)
    void installCollisionRecordsAMessageKeyAndOnlyTheJarName() throws IOException {
        assertThat(stage("1.1", true).getOutcome()).isEqualTo(StageResult.Outcome.QUEUED_INSTALL);
        var path = pending.list().getFirst().recordFile().toPath();
        moduleJar(new File(modules, "demo-1.1.jar"), "Demo", "1.0", "demo");
        transactions.applyBeforeLoad();

        assertThat(pending.list()).singleElement().satisfies(change -> {
            assertThat(change.state()).isEqualTo(State.FAILED);
            assertThat(change.failure()).isEqualTo("a file already exists: demo-1.1.jar");
        });
        assertThat(Files.readString(path)).contains("upm.pending.failure.target_exists", "demo-1.1.jar")
                .doesNotContain(modules.getAbsolutePath());
    }

    @Test
    void installCollisionAlsoWritesTheReasonForLegacyReaders() throws IOException {
        assertThat(stage("1.1", true).getOutcome()).isEqualTo(StageResult.Outcome.QUEUED_INSTALL);
        var path = pending.list().getFirst().recordFile().toPath();
        moduleJar(new File(modules, "demo-1.1.jar"), "Demo", "1.0", "demo");
        transactions.applyBeforeLoad();

        var record = JsonParser.parseString(Files.readString(path)).getAsJsonObject();
        assertThat(record.has("failure")).isTrue();
        assertThat(record.get("failure").getAsString()).isEqualTo("a file already exists: demo-1.1.jar");
    }

    @Test
    void aHandEditedInvalidFailureKeyDoesNotHideOtherPendingChanges() throws IOException {
        assertThat(stage("1.1", true).getOutcome()).isEqualTo(StageResult.Outcome.QUEUED_INSTALL);
        var path = pending.list().getFirst().recordFile().toPath();
        assertThat(transactions.stageChange("other", "1.0", "Other", new PendingChanges.Requester("console", null),
                List::of, ignored -> null, catalogue("other", "1.0"),
                (link, name, folder) -> moduleJar(new File(folder, name), "Other", "1.0", "other"), null).getOutcome())
                .isEqualTo(StageResult.Outcome.QUEUED_INSTALL);
        var record = JsonParser.parseString(Files.readString(path)).getAsJsonObject();
        record.addProperty("state", "FAILED");
        record.add("failureMessage", JsonParser.parseString("""
                {"key":{"namespace":"ultitools","path":"INVALID!"},"files":"demo-1.1.jar"}
                """));
        Files.writeString(path, record.toString());

        assertThat(pending.list()).extracting(PendingChanges.PendingChange::module).containsExactly("Other");
    }

    @Test
    void readsLegacyEnglishFailure() throws IOException {
        assertThat(stage("1.1", true).getOutcome()).isEqualTo(StageResult.Outcome.QUEUED_INSTALL);
        var path = pending.list().getFirst().recordFile().toPath();
        var record = com.google.gson.JsonParser.parseString(Files.readString(path)).getAsJsonObject();
        record.addProperty("state", "FAILED");
        record.addProperty("failure", "A JAR already exists: demo-1.1.jar");
        Files.writeString(path, record.toString());

        assertThat(new PendingChanges(new ModuleFileTransactions(data)).list()).singleElement()
                .extracting(PendingChanges.PendingChange::failure).isEqualTo("A JAR already exists: demo-1.1.jar");
    }

    @ParameterizedTest
    @ValueSource(strings = {CrashPoints.AFTER_INSTALL_MOVED, CrashPoints.AFTER_INSTALL_APPLIED_RECORDED})
    void restartAfterFirstMoveEitherFinishesApplyingOrRollsBackUnconfirmed(String point) throws IOException {
        stage("1.1", true);
        var interrupted = new ModuleFileTransactions(modules, records, FileOps.DEFAULT, reached -> {
            if (reached.equals(point)) {
                throw new AssertionError(point);
            }
        });
        assertThatThrownBy(interrupted::applyBeforeLoad).isInstanceOf(AssertionError.class).hasMessage(point);
        var restarted = new ModuleFileTransactions(data);
        restarted.applyBeforeLoad();
        if (CrashPoints.AFTER_INSTALL_MOVED.equals(point)) {
            var target = new File(modules, "demo-1.1.jar");
            assertThat(target).exists();
            restarted.observeAfterLoad(List.of(loadedModule("Demo", "1.1", "demo")), ignored -> target);
            assertThat(restarted.startOutcomes().getFirst().result()).isEqualTo(StartOutcome.Result.APPLIED);
        } else {
            assertThat(treeOf(modules)).isEmpty();
            assertThat(restarted.startOutcomes().getFirst().result()).isEqualTo(StartOutcome.Result.ROLLED_BACK);
            assertThat(restarted.pendingReports()).anyMatch(line -> line.getKey().equals(UpmKeys.START_INSTALL_UNCONFIRMED.translationKey()));
        }
        assertThat(treeOf(records)).isEmpty();
        assertThat(treeOf(modules)).noneMatch(name -> name.endsWith(".part"));
    }

    @Test
    void targetOccupiedAfterQueuingFailsOnlyOnceAndIsNeverOverwritten() throws IOException {
        assertThat(stage("1.1", true).getOutcome()).isEqualTo(StageResult.Outcome.QUEUED_INSTALL);
        Files.createDirectories(modules.toPath());
        var target = modules.toPath().resolve("demo-1.1.jar");
        Files.writeString(target, "not the staged JAR");
        transactions.applyBeforeLoad();
        assertThat(transactions.startOutcomes()).containsExactly(
                new StartOutcome(Kind.INSTALL, "Demo", null, "1.1", StartOutcome.Result.NOT_APPLIED));
        assertThat(transactions.pendingReports()).extracting(ModuleFileTransactions.Report::getKey)
                .containsExactly(UpmKeys.START_INSTALL_TARGET_EXISTS.translationKey());
        assertThat(Files.readString(target)).isEqualTo("not the staged JAR");

        var next = new ModuleFileTransactions(data);
        next.applyBeforeLoad();
        assertThat(next.startOutcomes()).isEmpty();
        assertThat(next.pendingReports()).isEmpty();
        assertThat(Files.readString(target)).isEqualTo("not the staged JAR");
        Files.delete(target);
        var later = new ModuleFileTransactions(data);
        later.applyBeforeLoad();
        assertThat(target).doesNotExist();
        assertThat(later.startOutcomes()).isEmpty();
        assertThat(stage("1.1", true).getOutcome()).isEqualTo(StageResult.Outcome.QUEUED_INSTALL);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aDeniedInstallRecordWriteRemovesTheJarBeforeLoading(boolean previouslyApplied) throws IOException {
        assertThat(stage("2", true).getOutcome()).isEqualTo(StageResult.Outcome.QUEUED_INSTALL);
        var target = new File(modules, "demo-2.jar");
        if (previouslyApplied) {
            transactions.applyBeforeLoad();
            assertThat(target).exists();
            assertThat(Files.readString(pending.list().getFirst().recordFile().toPath())).contains("APPLIED");
        }
        var denied = new ModuleFileTransactions(modules, records, FileOps.DEFAULT, point -> {
            if (CrashPoints.BEFORE_RECORD_MOVED.equals(point)) {
                throw new SecurityException("injected: access denied");
            }
        });

        denied.applyBeforeLoad();
        assertThat(target).doesNotExist();
        assertThat(treeOf(records)).isEmpty();
        assertThat(denied.startOutcomes()).containsExactly(
                new StartOutcome(Kind.INSTALL, "Demo", null, "2", StartOutcome.Result.ROLLED_BACK));
        assertThat(denied.pendingReports()).anySatisfy(report ->
                assertThat(report.getArgs()).anyMatch(arg -> arg.toString().contains("injected: access denied")));
    }

    @Test
    void anInstallThatCannotRollBackWarnsThatItsJarCouldNotBeRemoved() throws IOException {
        assertThat(stage("2", true).getOutcome()).isEqualTo(StageResult.Outcome.QUEUED_INSTALL);
        transactions.applyBeforeLoad();
        var target = new File(modules, "demo-2.jar");
        var ops = new FileOps() {
            @Override public void move(Path from, Path to) throws IOException {
                if (from.equals(target.toPath())) {
                    throw new IOException("injected: the JAR cannot be moved back");
                }
                DEFAULT.move(from, to);
            }
            @Override public void delete(Path path) throws IOException {
                DEFAULT.delete(path);
            }
        };
        var denied = new ModuleFileTransactions(modules, records, ops, point -> {
            if (CrashPoints.BEFORE_RECORD_MOVED.equals(point)) {
                throw new SecurityException("injected: access denied");
            }
        });

        denied.applyBeforeLoad();
        assertThat(target).exists();
        assertThat(denied.startOutcomes()).containsExactly(
                new StartOutcome(Kind.INSTALL, "Demo", null, "2", StartOutcome.Result.NOT_APPLIED));
        assertThat(denied.pendingReports()).anySatisfy(report -> {
            assertThat(report.getKey()).isEqualTo(UpmKeys.START_INSTALL_ROLLBACK_DEFERRED.translationKey());
            assertThat(report.getLevel()).isEqualTo(Level.SEVERE);
            assertThat(report.getArgs()).anyMatch(arg -> arg.toString().contains("the JAR cannot be moved back"));
        });
    }

    @Test
    void installingForARunningModuleCanUpdateItsOwnSameNameJar() throws IOException {
        loaded = List.of(loadedModule("Demo", "1.0", "demo"));
        oldJar = moduleJar(new File(modules, "demo-1.1.jar"), "Demo", "1.0", "demo");
        byte[] original = Files.readAllBytes(oldJar.toPath());

        assertThat(stage("1.1", true).getOutcome()).isEqualTo(StageResult.Outcome.STAGED);
        assertThat(pending.list()).singleElement().satisfies(change -> {
            assertThat(change.kind()).isEqualTo(Kind.UPDATE);
            assertThat(change.fromVersion()).isEqualTo("1.0");
            assertThat(change.toVersion()).isEqualTo("1.1");
        });
        assertThat(Files.readAllBytes(oldJar.toPath())).isEqualTo(original);
    }

    @ParameterizedTest
    @CsvSource({
        "none, false, install, 2, QUEUED_INSTALL, INSTALL, 2",
        "none, true, install, 1, ALREADY_CURRENT, none, none",
        "none, true, install, 2, STAGED, UPDATE, 2",
        "none, true, update, 2, STAGED, UPDATE, 2",
        "none, false, update, 2, FAILED, none, none",
        "install, false, install, 2, ALREADY_STAGED, INSTALL, 2",
        "install, false, install, 3, REPLACED_INSTALL, INSTALL, 3",
        "install, false, update, 2, ALREADY_STAGED, INSTALL, 2",
        "install, false, update, 3, REPLACED_INSTALL, INSTALL, 3",
        "update, true, install, 1, CANCELLED_UPDATE, none, none",
        "update, true, install, 2, ALREADY_STAGED, UPDATE, 2",
        "update, true, install, 3, REPLACED_UPDATE, UPDATE, 3",
        "update, true, update, 2, ALREADY_STAGED, UPDATE, 2",
        "update, true, update, 3, REPLACED_UPDATE, UPDATE, 3",
        "uninstall, true, install, 1, CANCELLED_UNINSTALL_SAME, none, none",
        "uninstall, true, install, 3, CANCELLED_UNINSTALL, UPDATE, 3",
        "uninstall, true, update, 3, PENDING_UNINSTALL, UNINSTALL, none"
    })
    void installAndUpdateKeepAtMostOneChange(String previous, boolean running, String action, String version,
                                            StageResult.Outcome expected, String kind, String to) throws IOException {
        prepare(previous, running);
        assertThat(stage(version, action.equals("install")).getOutcome()).isEqualTo(expected);
        if (kind.equals("none")) {
            assertThat(pending.list()).isEmpty();
        } else {
            assertThat(pending.list()).singleElement().satisfies(item -> {
                assertThat(item.kind()).isEqualTo(Kind.valueOf(kind));
                assertThat(item.toVersion()).isEqualTo(to.equals("none") ? null : to);
            });
        }
    }

    @Test
    void installRefusesAnUnreadableUninstallUntilItCanReplaceIt() throws IOException {
        prepare("uninstall", true);
        var record = pending.list().getFirst().recordFile().toPath();
        byte[] original = Files.readAllBytes(record);
        Files.writeString(record, "{");

        var result = stage("2", true);

        assertThat(result.getOutcome()).isEqualTo(StageResult.Outcome.FAILED);
        assertThat(result.getReasonKey()).isEqualTo(UpmKeys.REASON_RECORD_UNREADABLE);
        assertThat(PendingTestValues.values(List.of(result.getReasonArgs())).getFirst())
                .isEqualTo(record.toAbsolutePath().toString());
        assertThat(treeOf(records)).containsExactly(record.getFileName().toString());
        assertThat(Files.readString(record)).isEqualTo("{");
        Files.write(record, original);
        assertThat(stage("2", true).getOutcome()).isEqualTo(StageResult.Outcome.CANCELLED_UNINSTALL);
        new ModuleFileTransactions(data).applyBeforeLoad();
        assertThat(ModuleUpdateFixtures.namesIn(modules)).containsExactly("demo-2.jar");
    }

    @Test
    void uninstallNamesTheUnreadableUpdateRecord() throws IOException {
        prepare("update", true);
        var record = pending.list().getFirst().recordFile().toPath();
        Files.writeString(record, "{");

        var result = remove();

        assertThat(result.queued()).isFalse();
        var reply = result.replies().getFirst();
        assertThat(reply.key()).isEqualTo(UpmKeys.UNINSTALL_NOT_RECORDED);
        assertThat(String.valueOf(PendingTestValues.values(reply.args()).getLast()))
                .contains(record.toAbsolutePath().toString());
        assertThat(Files.readString(record)).isEqualTo("{");
    }

    @Test
    void unrelatedUnreadableRecordDoesNotBlockStaging() throws IOException {
        prepare("uninstall", true);
        Files.writeString(pending.list().getFirst().recordFile().toPath(), "{");

        assertThat(transactions.stageChange("other", "1.0", "Other", new PendingChanges.Requester("console", null),
                List::of, ignored -> null, catalogue("other", "1.0"),
                (link, name, folder) -> moduleJar(new File(folder, name), "Other", "1.0", "other"), null).getOutcome())
                .isEqualTo(StageResult.Outcome.QUEUED_INSTALL);
    }

    @ParameterizedTest
    @CsvSource({
        "none,false,module_not_found,false", "none,true,queued,true", "install,false,cancelled_install,false",
        "update,true,queued,true", "uninstall,true,already_queued,true"
    })
    void uninstallCancelsInstallsOrReplacesUpdatesWithoutTouchingTheRunningModules(
            String previous, boolean running, String suffix, boolean remains) throws IOException {
        prepare(previous, running);
        var result = remove();
        assertThat(result.replies().getFirst().key().path()).isEqualTo("upm.uninstall." + suffix);
        assertThat(pending.list()).hasSize(remains ? 1 : 0);
        if (previous.equals("update")) {
            assertThat(result.replies()).extracting(PluginInstallUtils.PendingReply::key)
                    .containsExactly(UpmKeys.UNINSTALL_QUEUED, UpmKeys.UNINSTALL_ALSO_CANCELLED_UPDATE);
        }
        if (running) {
            assertThat(oldJar).exists();
            assertThat(pending.list().getFirst().files()).containsExactly("demo-1.jar");
        }
    }

    @ParameterizedTest
    @CsvSource({"install,false", "update,true", "uninstall,true"})
    void revokeCancelsEveryPendingKindWithoutAdvancingGeneration(String kind, boolean running) throws IOException {
        prepare(kind, running);
        long generation = transactions.pendingGeneration();
        var previous = pending.list().getFirst();
        assertThat(pending.revoke(previous.id(), "0".repeat(16), true).outcome()).isEqualTo(Outcome.CHANGED);
        assertThat(pending.list()).containsExactly(previous);
        assertThat(pending.revoke(previous.id(), previous.revision(), true).outcome()).isEqualTo(Outcome.REVOKED);
        assertThat(pending.revoke(previous.id(), null, false).outcome()).isEqualTo(Outcome.NOT_FOUND);
        assertThat(transactions.pendingGeneration()).isEqualTo(generation);
    }

    @ParameterizedTest
    @CsvSource({"FAILED,NOT_REVOCABLE", "NEEDS_OPERATOR,NOT_REVOCABLE", "APPLIED,NOT_REVOCABLE",
        "COMMITTING,NOT_REVOCABLE", "ROLLING_BACK,NOT_REVOCABLE"})
    void revisionIsFromTheRecordBytesAndEachStateDecidesRevocability(String state, Outcome expected) throws IOException {
        stage("2", true);
        var first = pending.list().getFirst();
        assertThat(pending.list().getFirst().revision()).isEqualTo(first.revision());
        stage("3", true);
        var replacement = pending.list().getFirst();
        assertThat(replacement.revision()).isNotEqualTo(first.revision());
        var path = replacement.recordFile().toPath();
        byte[] bytes = Files.readAllBytes(path);
        Files.writeString(path, Files.readString(path) + " ");
        assertThat(Files.size(path)).isEqualTo(bytes.length + 1);
        assertThat(pending.list().getFirst().revision()).isNotEqualTo(replacement.revision());
        Files.writeString(path, Files.readString(path).replace("PENDING", state));
        var changed = pending.list().getFirst();
        assertThat(changed.revocable()).isFalse();
        assertThat(pending.revoke(changed.id(), changed.revision(), true).outcome()).isEqualTo(expected);
        assertThat(pending.revokeByModule(changed.module()).outcome()).isEqualTo(expected);
        assertThat(pending.list()).containsExactly(changed);
    }

    @Test
    void aDownloadRevokedBeforePublishingCannotCreateARecord() throws Exception {
        var entered = new CountDownLatch(1);
        var released = new CountDownLatch(1);
        try (var executor = Executors.newSingleThreadExecutor()) {
            var download = executor.submit(() -> transactions.stageChange("demo", "2", "Demo", null,
                    () -> loaded, ignored -> oldJar, catalogue("demo", "2"), (link, name, folder) -> {
                        entered.countDown();
                        try {
                            if (!released.await(10, TimeUnit.SECONDS)) {
                                throw new IOException("release timed out");
                            }
                        } catch (InterruptedException interrupted) {
                            Thread.currentThread().interrupt();
                            throw new IOException(interrupted);
                        }
                        moduleJar(new File(folder, name), "Demo", "2", "demo");
                    }, null));
            try {
                assertThat(entered.await(10, TimeUnit.SECONDS)).isTrue();
                var item = pending.list().getFirst();
                assertThat(item.state()).isEqualTo(State.DOWNLOADING);
                assertThat(item.revision()).isNull();
                assertThat(pending.revoke(item.id(), null, true).outcome()).isEqualTo(Outcome.REVOKED);
            } finally {
                released.countDown();
            }
            assertThat(download.get(10, TimeUnit.SECONDS).getReasonKey()).isEqualTo(UpmKeys.REASON_CANCELLED_WHILE_DOWNLOADING);
        }
        assertThat(pending.list()).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({
        "none,false,upm.revoke.done.downloading",
        "none,true,upm.uninstall.queued",
        "install,false,upm.uninstall.cancelled_install",
        "update,true,upm.uninstall.also_cancelled_update",
        "uninstall,true,upm.uninstall.already_queued"
    })
    void aLaterUninstallCancelsTheInFlightDownloadAndKeepsOnlyTheRequestedRemoval(
            String previous, boolean running, String removalReply) throws Exception {
        prepare(previous, running);
        var entered = new CountDownLatch(1);
        var released = new CountDownLatch(1);
        PluginInstallUtils.PendingResult removal;
        try (var executor = Executors.newSingleThreadExecutor()) {
            var work = executor.submit(() -> transactions.stageChange("demo", "3", "Demo", null,
                    () -> loaded, ignored -> oldJar, catalogue("demo", "3"), (link, name, folder) -> {
                        entered.countDown();
                        try {
                            if (!released.await(10, TimeUnit.SECONDS)) {
                                throw new IOException("release timed out");
                            }
                        } catch (InterruptedException interrupted) {
                            Thread.currentThread().interrupt();
                            throw new IOException(interrupted);
                        }
                        moduleJar(new File(folder, name), "Demo", "3", "demo");
                    }, null));
            try {
                assertThat(entered.await(10, TimeUnit.SECONDS)).isTrue();
                assertThat(pending.list()).singleElement().satisfies(item -> {
                    assertThat(item.state()).isEqualTo(State.DOWNLOADING);
                    assertThat(item.toVersion()).isEqualTo("3");
                });
                assertThat(stage("4", true).getOutcome()).isEqualTo(StageResult.Outcome.BUSY);
                assertThat(stage("4", false).getOutcome()).isEqualTo(StageResult.Outcome.BUSY);
                removal = remove();
            } finally {
                released.countDown();
            }
            assertThat(work.get(10, TimeUnit.SECONDS).getReasonKey()).isEqualTo(UpmKeys.REASON_CANCELLED_WHILE_DOWNLOADING);
        }
        if (running) {
            assertThat(oldJar).exists();
            assertThat(pending.list()).singleElement().satisfies(item -> {
                assertThat(item.kind()).isEqualTo(Kind.UNINSTALL);
                assertThat(item.state()).isEqualTo(State.PENDING);
                assertThat(item.files()).containsExactly("demo-1.jar");
                assertThat(treeOf(records)).containsExactly(item.recordFile().getName());
            });
        } else {
            assertThat(pending.list()).isEmpty();
            assertThat(treeOf(records)).isEmpty();
        }
        assertThat(removal.replies()).extracting(reply -> reply.key().path())
                .contains(removalReply, "upm.revoke.done.downloading");
    }

    @ParameterizedTest
    @CsvSource({
        "en,This uninstall was dropped,Run /upm uninstall again",
        "zh,这次卸载已放弃,请重新运行 /upm uninstall"
    })
    void aRemovalSkippedOnIdentityMismatchExplainsTheOutcomeAndHowToRetry(
            String language, String outcome, String retry) throws IOException {
        prepare("none", true);
        assertThat(remove().queued()).isTrue();
        Files.writeString(oldJar.toPath(), "replacement");
        transactions.applyBeforeLoad();
        assertThat(oldJar).hasContent("replacement");
        assertThat(pending.list()).isEmpty();
        assertThat(transactions.startOutcomes()).containsExactly(
                new StartOutcome(Kind.UNINSTALL, "Demo", "1", null, StartOutcome.Result.NOT_APPLIED));
        var report = transactions.pendingReports().getFirst();
        assertThat(report.getKey()).isEqualTo(UpmKeys.START_REMOVAL_SKIPPED.translationKey());
        try (var text = new CommandMessageTestSupport(language)) {
            var rendered = text.messages().render(UpmKeys.START_REMOVAL_SKIPPED, Locale.forLanguageTag(language),
                    java.util.Arrays.copyOf(report.getArgs(), report.getArgs().length, com.ultikits.ultitools.text.Arg[].class));
            assertThat(CommandMessageTestSupport.plain(rendered)).contains(outcome, retry,
                    "en".equals(language) ? "can still load" : "模块仍会加载");
        }
    }

    @Test
    void onlyOneOfTwoConcurrentRevokesWins() throws Exception {
        stage("2", true);
        var entry = pending.list().getFirst();
        var start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            java.util.concurrent.Callable<Outcome> revoke = () -> {
                if (!start.await(10, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("start timed out");
                }
                return pending.revoke(entry.id(), null, false).outcome();
            };
            var first = executor.submit(revoke);
            var second = executor.submit(revoke);
            start.countDown();
            assertThat(List.of(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(Outcome.REVOKED, Outcome.NOT_FOUND);
        }
    }

    @Test
    void requesterUsesServerSenderKindAndBoundsRemoteName() {
        Player player = mock(Player.class);
        when(player.getName()).thenReturn("operator");
        var remote = mock(RemoteConsoleCommandSender.class);
        when(remote.getName()).thenReturn("r".repeat(90));
        assertThat(PendingChanges.Requester.from(player)).isEqualTo(new PendingChanges.Requester("player", "operator"));
        assertThat(PendingChanges.Requester.from(mock(ConsoleCommandSender.class)))
                .isEqualTo(new PendingChanges.Requester("console", null));
        assertThat(PendingChanges.Requester.from(remote)).isEqualTo(new PendingChanges.Requester("remote", "r".repeat(64)));
    }

    @Test
    void uninstallAndListQueryCustomContentWithThePluginDescriptorName() throws IOException {
        prepare("none", true);
        List<String> queried = new ArrayList<>();
        ModuleContent warning = new ModuleContent(List.of(new ModuleContentKind("enchantment", 2)));
        ModuleContentLedgers.install((identifier, name) -> {
            queried.add(name);
            return warning;
        });
        assertThat(remove().content()).isEqualTo(warning);
        assertThat(pending.findByModule("demo").content()).isEqualTo(warning);
        assertThat(remove().content()).isEqualTo(warning);
        assertThat(queried).containsExactly("Demo", "Demo", "Demo");
    }

    @Test
    void startReportsCanFallBackToKeyAndArgumentValues() throws IOException {
        stage("2", true);
        transactions.applyBeforeLoad();
        transactions.observeAfterLoad(List.of(), ignored -> null);
        var logs = new ArrayList<String>();
        Logger logger = Logger.getAnonymousLogger();
        logger.setUseParentHandlers(false);
        logger.addHandler(new Handler() {
            @Override public void publish(LogRecord message) { logs.add(message.getMessage()); }
            @Override public void flush() { /* Untimed capture. */ }
            @Override public void close() { /* No resource. */ }
        });
        transactions.flushReports(logger, null);
        assertThat(logs).singleElement().asString().contains(UpmKeys.START_INSTALL_ROLLED_BACK.translationKey(), "Demo", "2");
    }

    @ParameterizedTest
    @ValueSource(strings = {"en", "zh"})
    void startupUsesTheConsoleFallbackLanguageAndPureText(String language) throws IOException {
        stage("2", true);
        transactions.applyBeforeLoad();
        transactions.observeAfterLoad(List.of(loadedModule("Demo", "2", "demo")), ignored -> new File(modules, "demo-2.jar"));
        var logs = new ArrayList<String>();
        var logger = Logger.getAnonymousLogger();
        logger.setUseParentHandlers(false);
        logger.addHandler(new Handler() {
            @Override public void publish(LogRecord line) { logs.add(line.getMessage()); }
            @Override public void flush() { /* No buffering. */ }
            @Override public void close() { /* No resources. */ }
        });
        try (var bukkit = org.mockito.Mockito.mockStatic(org.bukkit.Bukkit.class);
             var text = new CommandMessageTestSupport(language)) {
            bukkit.when(org.bukkit.Bukkit::getConsoleSender).thenReturn(mock(ConsoleCommandSender.class));
            transactions.flushReports(logger, text.messages());
        }
        assertThat(logs).containsExactly("en".equals(language) ? "Module Demo 2 is installed: this start loaded it."
                : "模块 Demo 2 已安装：本次启动已加载。");
    }

    @Test
    void revisionCheckedRevokeDoesNotCancelAConcurrentReplacement() throws Exception {
        stage("1.0", true);
        var old = pending.list().getFirst();
        var downloading = new CountDownLatch(1);
        var finish = new CountDownLatch(1);
        try (var pool = Executors.newSingleThreadExecutor()) {
            var staged = pool.submit(() -> transactions.stageChange("demo", "1.1", "Demo", null,
                    List::of, ignored -> null, catalogue("demo", "1.1"), (url, name, folder) -> {
                        downloading.countDown();
                        try {
                            if (!finish.await(10, TimeUnit.SECONDS)) {
                                throw new IOException("test download timed out");
                            }
                        } catch (InterruptedException interrupted) {
                            Thread.currentThread().interrupt();
                            throw new IOException(interrupted);
                        }
                        moduleJar(new File(folder, name), "Demo", "1.1", "demo");
                    }, null));
            try {
                assertThat(downloading.await(10, TimeUnit.SECONDS)).isTrue();
                assertThat(pending.revoke(old.id(), old.revision(), true).outcome()).isEqualTo(Outcome.CHANGED);
            } finally {
                finish.countDown();
            }
            assertThat(staged.get(10, TimeUnit.SECONDS).getOutcome()).isEqualTo(StageResult.Outcome.REPLACED_INSTALL);
            assertThat(pending.list()).singleElement().satisfies(entry -> {
                assertThat(entry.toVersion()).isEqualTo("1.1");
                assertThat(entry.revision()).isNotEqualTo(old.revision());
            });
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"UPDATE", "REMOVE"})
    void legacyRecordsWithoutRequesterMetadataCanStillBeListedAndApplied(String kind) throws Exception {
        oldJar = moduleJar(new File(modules, "demo-1.jar"), "Demo", "1", "demo");
        loaded = List.of(loadedModule("Demo", "1", "demo"));
        if ("REMOVE".equals(kind)) {
            assertThat(remove().queued()).isTrue();
        } else {
            assertThat(stage("2", false).getOutcome()).isEqualTo(StageResult.Outcome.STAGED);
        }
        var record = pending.list().getFirst().recordFile().toPath();
        var json = com.google.gson.JsonParser.parseString(Files.readString(record)).getAsJsonObject();
        for (String key : List.of("requestedAt", "requestedBy", "fromVersion", "removalIdentifyString")) {
            json.remove(key);
        }
        if ("REMOVE".equals(kind)) {
            json.addProperty("key", "Demo");
            var bytes = java.security.MessageDigest.getInstance("SHA-256")
                    .digest("REMOVE:Demo".getBytes(java.nio.charset.StandardCharsets.UTF_8));
            record = Files.move(record, record.resolveSibling("remove-" + java.util.HexFormat.of().formatHex(bytes, 0, 8) + ".json"));
        }
        Files.writeString(record, json.toString());
        assertThat(pending.list()).singleElement().satisfies(entry -> {
            assertThat(entry.module()).isEqualTo("Demo");
            assertThat(entry.requestedAt()).isNull();
            assertThat(entry.requestedBy()).isNull();
            assertThat(entry.fromVersion()).isNull();
        });
        transactions.applyBeforeLoad();
        assertThat(oldJar).doesNotExist();
        if ("UPDATE".equals(kind)) {
            assertThat(new File(modules, "demo-2.jar")).exists();
        } else {
            assertThat(record).doesNotExist();
        }
    }

    @ParameterizedTest
    @CsvSource({
        "true,Demo,DemoPlus,FAILED", "false,Demo,DemoPlus,FAILED",
        "true,DemoPlus,Demo,STAGED", "false,DemoPlus,Demo,QUEUED_INSTALL"
    })
    void unreadableLegacyUninstallMatchesOnlyTheRuntimeName(boolean running, String runtimeName,
                                                            String displayName, StageResult.Outcome expected) throws IOException {
        String hash = ModuleTransactionJournal.sha256("REMOVE:Demo").substring(0, 16);
        Files.createDirectories(records.toPath());
        var legacy = Files.writeString(records.toPath().resolve("remove-" + hash + ".json"), "{");
        if (running) {
            loaded = List.of(loadedModule(runtimeName, "1", "demo"));
            oldJar = moduleJar(new File(modules, "demo-1.jar"), runtimeName, "1", "demo");
        }

        var result = transactions.stageChange("demo", "2", displayName, null, () -> loaded,
                ignored -> oldJar, catalogue("demo", "2"),
                (link, name, folder) -> moduleJar(new File(folder, name), runtimeName, "2", "demo"), null);

        assertThat(result.getOutcome()).isEqualTo(expected);
        assertThat(Files.readString(legacy)).isEqualTo("{");
        if (expected == StageResult.Outcome.FAILED) {
            assertThat(result.getReasonKey()).isEqualTo(UpmKeys.REASON_RECORD_UNREADABLE);
            assertThat(PendingTestValues.values(List.of(result.getReasonArgs())).getFirst())
                    .isEqualTo(legacy.toAbsolutePath().toString());
        }
    }

    @Test
    void crashPointPropertyOnlyArmsKnownNames() {
        final String property = "ultitools.upm.testCrashAt";
        String original = System.getProperty(property);
        var logger = Logger.getLogger(ModuleFileTransactions.class.getName());
        var warnings = new ArrayList<LogRecord>();
        Handler capture = new Handler() {
            @Override public void publish(LogRecord line) { warnings.add(line); }
            @Override public void flush() { /* No buffering. */ }
            @Override public void close() { /* No resources. */ }
        };
        logger.addHandler(capture);
        try {
            System.clearProperty(property);
            assertThat(CrashPoints.fromSystemProperty()).isSameAs(CrashPoints.NONE);
            assertThat(warnings).isEmpty();
            System.setProperty(property, "not-a-crash-point");
            assertThat(CrashPoints.fromSystemProperty()).isSameAs(CrashPoints.NONE);
            assertThat(warnings).singleElement().satisfies(warning -> {
                assertThat(warning.getLevel()).isEqualTo(Level.WARNING);
                assertThat(warning.getMessage()).isEqualTo("Ignoring unknown ultitools.upm.testCrashAt test crash point.");
            });
            for (String name : List.of(CrashPoints.AFTER_INSTALL_MOVED, CrashPoints.AFTER_DATA_ISOLATION,
                    CrashPoints.AFTER_DATA_RESTORED)) {
                System.setProperty(property, name);
                assertThat(CrashPoints.fromSystemProperty()).isNotSameAs(CrashPoints.NONE);
            }
            assertThat(warnings).hasSize(1);
        } finally {
            logger.removeHandler(capture);
            if (original == null) {
                System.clearProperty(property);
            } else {
                System.setProperty(property, original);
            }
        }
    }

    private void prepare(String kind, boolean running) throws IOException {
        if (running) {
            oldJar = moduleJar(new File(modules, "demo-1.jar"), "Demo", "1", "demo");
            loaded = List.of(loadedModule("Demo", "1", "demo"));
        }
        switch (kind) {
            case "install" -> assertThat(stage("2", true).getOutcome()).isEqualTo(StageResult.Outcome.QUEUED_INSTALL);
            case "update" -> assertThat(stage("2", false).getOutcome()).isEqualTo(StageResult.Outcome.STAGED);
            case "uninstall" -> assertThat(remove().queued()).isTrue();
            default -> { /* No earlier record. */ }
        }
    }

    private StageResult install(String id, String version, String name) {
        return transactions.stageChange(id, version, name, null, List::of, ignored -> null, catalogue(id, version),
                ModuleUpdateFixtures.downloading(name, version, id), null);
    }

    private PluginInstallUtils.PendingResult uninstallPending(String name) {
        return ModuleFileTransactions.underLock(() -> transactions.queueRemoval(name, null, null,
                new ModuleFileTransactions.RemovedModule(name), List.of(), List.of(), null, false));
    }

    @Test
    void uninstallSelectsStoredIdentifierBeforeDownloadAlias() {
        assertThat(install("beta", "1.0", "beta").getOutcome()).isEqualTo(StageResult.Outcome.QUEUED_INSTALL);
        var result = transactions.stageChange("alpha", "1.0", "beta", null, List::of, ignored -> null,
                catalogue("alpha", "1.0"), (link, name, folder) -> {
                    uninstallPending("beta");
                    moduleJar(new File(folder, name), "Alpha", "1.0", "alpha");
                }, null);
        assertThat(result.getOutcome()).isEqualTo(StageResult.Outcome.QUEUED_INSTALL);
        assertThat(pending.list()).singleElement().satisfies(entry -> assertThat(entry.module()).isEqualTo("Alpha"));
    }

    @Test
    void ambiguousUninstallKeepsBothInstalls() {
        assertThat(install("alpha", "1", "Shared").getOutcome()).isEqualTo(StageResult.Outcome.QUEUED_INSTALL);
        assertThat(install("beta", "1", "Shared").getOutcome()).isEqualTo(StageResult.Outcome.QUEUED_INSTALL);
        uninstallPending("Shared");
        assertThat(pending.list()).hasSize(2);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void unrelatedRemovalCannotReplaceAnOccupiedJournalFile(boolean legacyFirst) throws IOException {
        File legacy = moduleJar(new File(modules, "legacy.jar"), "beta", "1", null);
        File identified = moduleJar(new File(modules, "identified.jar"), "BetaRuntime", "1", "beta");
        File first = legacyFirst ? legacy : identified;
        File second = legacyFirst ? identified : legacy;
        assertThat(PendingTestValues.queueRemoval(transactions, legacyFirst ? "beta" : "BetaRuntime",
                legacyFirst ? null : "beta", first).queued()).isTrue();
        var result = PendingTestValues.queueRemoval(transactions, legacyFirst ? "BetaRuntime" : "beta",
                legacyFirst ? "beta" : null, second);
        assertThat(PendingTestValues.keys(result)).containsExactly(UpmKeys.UNINSTALL_NOT_RECORDED);
        transactions.applyBeforeLoad();
        assertThat(first).doesNotExist();
        assertThat(second).exists();
    }

    @Test
    void pendingInstallReservesItsTarget() {
        assertThat(install("maps-1.0.0", "2.0.0", "First").getOutcome()).isEqualTo(StageResult.Outcome.QUEUED_INSTALL);
        assertThat(install("maps", "1.0.0-2.0.0", "Second").getOutcome()).isEqualTo(StageResult.Outcome.BUSY);
        assertThat(pending.list()).singleElement().satisfies(entry -> assertThat(entry.module()).isEqualTo("First"));
    }

    @Test
    void downloadReservesItsTarget() {
        var first = transactions.stageChange("maps-1.0.0", "2.0.0", "First", null, List::of, ignored -> null,
                catalogue("maps-1.0.0", "2.0.0"), (link, name, folder) -> {
                    assertThat(install("maps", "1.0.0-2.0.0", "Second").getOutcome()).isEqualTo(StageResult.Outcome.BUSY);
                    moduleJar(new File(folder, name), "First", "2.0.0", "maps-1.0.0");
                }, null);
        assertThat(first.getOutcome()).isEqualTo(StageResult.Outcome.QUEUED_INSTALL);
    }

    @Test
    void revokeRefusesSharedNamesAndAcceptsIdentifiers() throws IOException {
        File jar = moduleJar(new File(modules, "old.jar"), "Shared", "1", "alpha");
        assertThat(PendingTestValues.queueRemoval(transactions, "Shared", "alpha", jar).queued()).isTrue();
        assertThat(install("beta", "2", "Shared").getOutcome()).isEqualTo(StageResult.Outcome.QUEUED_INSTALL);
        var refused = pending.revokeByModule("Shared");
        assertThat(refused.outcome()).isEqualTo(Outcome.FAILED);
        assertThat(refused.error()).contains("alpha", "beta");
        assertThat(pending.list()).hasSize(2);
        assertThat(pending.findByModule("Shared")).isNull();
        assertThat(transactions.pendingIdentifyString("Shared")).isNull();
        assertThat(pending.revokeByModule("alpha").before().kind()).isEqualTo(Kind.UNINSTALL);
        assertThat(pending.list()).singleElement().satisfies(entry -> assertThat(entry.kind()).isEqualTo(Kind.INSTALL));
    }

    @Test
    void uninstallHintUsesTheIdentifier() throws IOException {
        File jar = moduleJar(new File(modules, "old.jar"), "Shared", "1", "alpha");
        var result = PendingTestValues.queueRemoval(transactions, "Shared", "alpha", jar);
        assertThat(PendingTestValues.values(result.replies().getFirst().args())).contains("alpha");
        assertThat(result.warningModule()).isEqualTo("alpha");
    }

    private StageResult stage(String version, boolean install) {
        return transactions.stageChange("demo", install ? version : null, install ? "Demo" : null,
                new PendingChanges.Requester("player", "Operator"), () -> loaded, ignored -> oldJar,
                catalogue("demo", version), (link, name, folder) -> moduleJar(new File(folder, name), "Demo", version, "demo"), null);
    }

    private PluginInstallUtils.PendingResult remove() {
        var identity = new ModuleFileTransactions.RemovedModule(List.of("demo"), List.of("Demo"), List.of("demo-1.jar"));
        return ModuleFileTransactions.underLock(() -> transactions.queueRemoval("Demo", "demo", loaded.isEmpty() ? null : "1",
                identity, oldJar == null ? List.of() : List.of(oldJar), List.of(), mock(ConsoleCommandSender.class), !loaded.isEmpty()));
    }
}
