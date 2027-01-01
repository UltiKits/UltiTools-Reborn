package com.ultikits.ultitools.commands;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.abstracts.command.CommandRuntime;
import com.ultikits.ultitools.abstracts.command.CommandTestExtension;
import com.ultikits.ultitools.entities.UpdateInfo;
import com.ultikits.ultitools.manager.ManagerKeys;
import com.ultikits.ultitools.manager.UpdateManager;
import com.ultikits.ultitools.stub.ClickCallbacks;
import com.ultikits.ultitools.stub.StubCatalogue;
import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.dialog.ButtonRole;
import com.ultikits.ultitools.utils.ModuleFileTransactions;
import com.ultikits.ultitools.utils.ModuleFileTransactions.StartOutcome;
import com.ultikits.ultitools.utils.ModuleUpdateFixtures;
import com.ultikits.ultitools.utils.PendingChanges;
import com.ultikits.ultitools.utils.PendingChanges.Kind;
import com.ultikits.ultitools.utils.PluginInstallUtils;
import com.ultikits.ultitools.utils.PluginInstallUtilsTestAccess;
import com.ultikits.ultitools.utils.TestHelper;
import io.papermc.paper.dialog.DialogResponseView;
import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickCallback;
import org.bukkit.Bukkit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.command.ConsoleCommandSenderMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

/** Updates, pending changes and uninstalls as an operator without the resource pack uses them. */
@Timeout(60)
@ExtendWith({CommandTestExtension.class, TestHelper.UltiToolsStateExtension.class})
class ModuleChangesPageTest {
    private static final String MODULES = "/v1/catalogue/modules";
    private static final String DEMO = MODULES + "/" + StubCatalogue.MODULE;
    private static final String UPDATE_DEMO = "Update Demo to 1.1.0";
    private static final String UNDO_DEMO = "Undo: Demo";
    /** After so many ticks a page takes a click that changes something. */
    private static final int READ_QUESTION = 20;
    @TempDir private Path server;
    private final UpdateManager check = mock(UpdateManager.class);
    private final Map<String, UpdateInfo> updates = new LinkedHashMap<>();
    private File data;
    private ModuleFileTransactions transactions;
    private StubCatalogue catalogue;
    private PendingChanges pending;
    private PlayerMock player;
    private PageProbe probe;

    @BeforeEach void setUp() throws IOException {
        player = MockBukkit.mock().addPlayer();
        player.setOp(true);
        data = server.resolve("plugins/UltiTools").toFile();
        assertThat(new File(data, "plugins").mkdirs()).isTrue();
        UltiTools framework = TestHelper.mockUltiToolsVersion("7.0.0", null);
        lenient().when(framework.getDataFolder()).thenReturn(data);
        transactions = spy(new ModuleFileTransactions(data));
        lenient().when(framework.getModuleFileTransactions()).thenReturn(transactions);
        lenient().when(framework.getUpdateManager()).thenReturn(check);
        lenient().when(check.isCheckComplete()).thenReturn(true);
        lenient().when(check.getModuleUpdates()).thenReturn(updates);
        lenient().when(check.getUnconfirmed()).thenReturn(List.of());
        pending = PluginInstallUtils.pendingChanges();
        catalogue = StubCatalogue.start();
        PluginInstallUtilsTestAccess.setBaseUrl(catalogue.baseUrl());
        probe = new PageProbe(player);
        new PluginInstallCommands(); // Its pages are the ones that the links in chat open.
    }

    @AfterEach void tearDown() {
        try { probe.close(); } finally {
            PluginInstallUtilsTestAccess.resetBaseUrl();
            catalogue.close();
            MockBukkit.unmock();
        }
    }

    private static UpdateInfo info(String name, String identifier, String current, String latest) {
        var info = new UpdateInfo();
        info.setPluginName(name);
        info.setIdentifyString(identifier);
        info.setCurrentVersion(current);
        info.setLatestVersion(latest);
        return info;
    }

    private void demoHasAnUpdate() {
        updates.put("Demo", info("Demo", StubCatalogue.MODULE, "1.0.0", StubCatalogue.VERSION));
    }

    private UltiToolsPlugin load(String name, String identifier) throws IOException {
        ModuleUpdateFixtures.moduleJar(new File(data, "plugins/" + identifier + "-1.0.0.jar"), "'" + name.replace("'", "''") + "'", "1.0.0", identifier);
        var module = ModuleUpdateFixtures.loadedModule(name, "1.0.0", identifier);
        when(probe.manager.getPluginList()).thenReturn(List.of(module));
        return module;
    }

    private void openPage(PageLinks.Target target) throws InterruptedException {
        ClickCallbacks.click(notice(target), player);
        loaded();
    }

    private void loaded() throws InterruptedException {
        probe.until(() -> probe.open() && !probe.screen().contains("Reading") && !probe.screen().contains("Loading"));
        probe.read();
    }

    private Component notice(PageLinks.Target target) {
        PageLinks.send(CommandRuntime.messages(), player, target, Text.of(ManagerKeys.UPDATE_JOIN_NOTICE, Arg.number("count", 1)));
        return player.nextComponentMessage();
    }

    private void askUninstall(String name) throws InterruptedException {
        ClickCallbacks.click(PageLinks.uninstall(player, name), player);
        loaded();
    }

    private static List<String> console() {
        var lines = new ArrayList<String>();
        var console = (ConsoleCommandSenderMock) Bukkit.getConsoleSender();
        for (var line = console.nextComponentMessage(); line != null; line = console.nextComponentMessage()) {
            lines.add(PageProbe.plain(line));
        }
        return lines;
    }

    // ------------------------------------------------------------------ links in chat

    @Test void aNoticeWorksForAYearAndMoreThanOnce() throws Exception {
        var notice = notice(PageLinks.Target.PENDING);

        assertThat(ClickCallbacks.options(notice).uses()).isEqualTo(ClickCallback.UNLIMITED_USES);
        assertThat(ClickCallbacks.options(notice).lifetime()).isEqualTo(Duration.ofDays(365));
        for (int i = 0; i < 2; i++) {
            ClickCallbacks.click(notice, player);
            probe.untilShows("No change is waiting for a restart");
            probe.escape();
        }
    }

    @Test void noticesShareOneLinkInsteadOfPilingUp() {
        assertThat(notice(PageLinks.Target.UPDATES).clickEvent()).isEqualTo(notice(PageLinks.Target.UPDATES).clickEvent())
                .isNotEqualTo(notice(PageLinks.Target.PENDING).clickEvent());
    }

    @Test void aLinkOpensNothingForAFormerOperatorOrAfterTheStop() {
        var notice = notice(PageLinks.Target.UPDATES);
        player.setOp(false);
        ClickCallbacks.click(notice, player);
        assertThat(probe.chat()).contains("permission");

        player.setOp(true);
        probe.disable();
        ClickCallbacks.click(notice, player);
        probe.ticks(20);
        assertThat(probe.shown).isEmpty();
        assertThat(probe.chat()).isNull();
    }

    // ------------------------------------------------------------------ updates

    @Test void theUpdatesPageNamesEveryUpdateAndExplainsTheOneOfUltiTools() throws Exception {
        demoHasAnUpdate();
        when(check.getFrameworkUpdate()).thenReturn(info("UltiTools", null, "7.0.0", "7.1.0"));
        when(check.getUnconfirmed()).thenReturn(List.of("Other"));
        openPage(PageLinks.Target.UPDATES);

        assertThat(probe.screen()).contains("UltiTools 7.0.0 → 7.1.0", "stop the server", "could not confirm the latest version of Other");
        assertThat(probe.buttons()).containsExactly(UPDATE_DEMO, "Module market", "Pending changes");
        assertThat(PageProbe.plain(probe.button(UPDATE_DEMO).tooltip())).contains("1.0.0 → 1.1.0");
    }

    @Test void noUpdatesAndNoAnswerAreDifferentPages() throws Exception {
        openPage(PageLinks.Target.UPDATES);
        assertThat(probe.screen()).contains("No updates available");
        probe.escape();

        when(check.isCheckComplete()).thenReturn(false);
        when(check.isCheckFailed()).thenReturn(true);
        openPage(PageLinks.Target.UPDATES);
        assertThat(probe.screen()).doesNotContain("No updates available", "[Try again]").contains("failed");
        probe.escape();

        when(check.isCheckFailed()).thenReturn(false);
        openPage(PageLinks.Target.UPDATES);
        assertThat(probe.screen()).doesNotContain("No updates available").contains("[Try again]");
    }

    @Test void anOldPageUpdatesToTheVersionItShows() throws Exception {
        demoHasAnUpdate();
        openPage(PageLinks.Target.UPDATES);
        catalogue.serveVendored(DEMO + "/versions", 200, StubCatalogue.versionsPageOf(
                StubCatalogue.versionSample("1.9.0", "https://files.example/demo.jar")));
        probe.click(UPDATE_DEMO);
        probe.untilShows("revoke");

        assertThat(pending.findByModule(StubCatalogue.MODULE).toVersion()).isEqualTo(StubCatalogue.VERSION);
        probe.click("Pending changes");
        probe.untilShows("[" + UNDO_DEMO + "]");
    }

    @Test void twoClicksQueueOneUpdate() throws Exception {
        demoHasAnUpdate();
        openPage(PageLinks.Target.UPDATES);
        var update = probe.button(UPDATE_DEMO).role();
        probe.answer(update, null);
        probe.answer(update, null);
        probe.untilShows("revoke");

        assertThat(catalogue.paths().stream().filter(path -> path.endsWith("/download"))).hasSize(1);
    }

    @Test void updatingAllAsksFirstAndReportsEachModule() throws Exception {
        demoHasAnUpdate();
        updates.put("Gone", info("Gone", "gone", "1.0.0", "2.0.0"));
        openPage(PageLinks.Target.UPDATES);
        probe.click("Update all (2)");
        probe.ticks(READ_QUESTION);
        assertThat(probe.screen()).contains("Update these 2 modules?", "Demo 1.0.0 → 1.1.0", "Gone 1.0.0 → 2.0.0");
        assertThat(pending.list()).isEmpty();

        probe.click("Update all (2)");
        probe.untilShows("revoke");
        assertThat(pending.list()).singleElement().matches(change -> "Demo".equals(change.module()));
        assertThat(probe.screen()).containsIgnoringCase("gone").contains("1 ");
    }

    @Test void aModuleWhoseStateChangedIsLeftAloneWhileTheOthersAreUpdated() throws Exception {
        demoHasAnUpdate();
        updates.put("Gone", info("Gone", "gone", "1.0.0", "2.0.0"));
        openPage(PageLinks.Target.UPDATES);
        probe.click("Update all (2)");
        probe.ticks(READ_QUESTION);
        PluginInstallUtils.installReporting(StubCatalogue.MODULE, StubCatalogue.VERSION, null);
        var before = pending.list();
        probe.click("Update all (2)");
        probe.untilShows("Demo was not updated, because its state changed");

        assertThat(pending.list()).isEqualTo(before);
    }

    @Test void anUpdateOfAModuleWhoseStateChangedDoesNothingAndShowsTheNewState() throws Exception {
        demoHasAnUpdate();
        openPage(PageLinks.Target.UPDATES);
        PluginInstallUtils.installReporting(StubCatalogue.MODULE, StubCatalogue.VERSION, null);
        var before = pending.list();
        probe.click(UPDATE_DEMO);
        probe.untilShows("The state changed in the meantime");

        assertThat(pending.list()).isEqualTo(before);
        assertThat(probe.screen()).contains("Demo: 1.1.0 after restart").doesNotContain("[" + UPDATE_DEMO);
    }

    @Test void anUpdateGoesOnWhenThePlayerQuitsAndTheConsoleLearnsTheResult() throws Exception {
        demoHasAnUpdate();
        openPage(PageLinks.Target.UPDATES);
        var work = probe.holdWork();
        probe.click(UPDATE_DEMO);
        probe.runtime.disconnect(player);
        player.disconnect();
        work.forEach(Runnable::run);
        probe.ticks(20);

        assertThat(pending.list()).hasSize(1);
        assertThat(console()).anyMatch(line -> line.contains("/upm revoke"));
        assertThat(probe.runtime.warnings()).isEmpty();
    }

    @Test void anUpdateThatEndsAfterTheStopIsReportedToTheConsoleOnce() throws Exception {
        demoHasAnUpdate();
        openPage(PageLinks.Target.UPDATES);
        var work = probe.holdWork();
        probe.click(UPDATE_DEMO);
        probe.ticks(15);
        assertThat(probe.screen()).contains("Downloading Demo 1.1.0");
        var log = probe.disable();
        stopsAfterTheFirstCheck();
        Thread.ofPlatform().start(work.getFirst()).join();

        assertThat(pending.list()).hasSize(1);
        assertThat(console()).filteredOn(line -> line.contains("/upm revoke")).hasSize(1);
        assertThat(log).isEmpty();
        assertThat(probe.chat()).isNull();
    }

    /** As if UltiTools were disabled while the first module is being downloaded. */
    private static void stopsAfterTheFirstCheck() {
        when(UltiTools.getInstance().isEnabled()).thenReturn(true, false);
    }

    private List<Runnable> updateDemoAndGone() throws Exception {
        demoHasAnUpdate();
        updates.put("Gone", info("Gone", "gone", "1.0.0", "2.0.0"));
        openPage(PageLinks.Target.UPDATES);
        probe.click("Update all (2)");
        probe.ticks(READ_QUESTION);
        var work = probe.holdWork();
        probe.click("Update all (2)");
        return work;
    }

    @Test void aStopEndsTheUpdateOfAllModulesAfterTheCurrentOneAndReportsEach() throws Exception {
        var work = updateDemoAndGone();
        probe.disable();
        stopsAfterTheFirstCheck();
        int asked = catalogue.paths().size();
        Thread.ofPlatform().start(work.getFirst()).join();

        assertThat(pending.list()).hasSize(1);
        assertThat(catalogue.paths().subList(asked, catalogue.paths().size())).noneMatch(path -> path.contains("gone"));
        assertThat(console()).as("one line for each module and the total").hasSize(3)
                .anyMatch(line -> line.contains("/upm revoke")).anyMatch(line -> line.contains("Gone"));
    }

    @Test void aModuleThatFailsUnexpectedlyDoesNotHideTheResultsOfTheOthers() throws Exception {
        var work = updateDemoAndGone();
        try (var utils = mockStatic(PluginInstallUtils.class, CALLS_REAL_METHODS)) {
            utils.when(() -> PluginInstallUtils.installReporting(eq("gone"), any(), any())).thenThrow(new IllegalStateException("broken"));
            work.getFirst().run();
        }
        probe.untilShows("revoke");

        assertThat(probe.screen()).contains("Gone could not be updated.", "Done: 1 ");
        assertThat(pending.list()).hasSize(1);
    }

    // ------------------------------------------------------------------ pending changes

    private void queueDemo() {
        assertThat(PluginInstallUtils.installReporting(StubCatalogue.MODULE, StubCatalogue.VERSION, null).queued()).isTrue();
    }

    @Test void thePendingPageShowsTheLastStartAndUndoesAChange() throws Exception {
        queueDemo();
        doReturn(List.of(new StartOutcome(Kind.UPDATE, "Old", "1.0", "2.0", StartOutcome.Result.ROLLED_BACK)))
                .when(transactions).startOutcomes();
        openPage(PageLinks.Target.PENDING);
        assertThat(probe.screen()).contains("Old 2.0 did not load; 1.0 was restored", "Demo: Install 1.1.0");

        probe.click(UNDO_DEMO);
        probe.untilShows("No change is waiting for a restart");
        assertThat(pending.list()).isEmpty();
        assertThat(probe.screen()).contains("Demo");
    }

    @Test void theNoticeAboutTheLastStartOpensThePageWithItsResults() throws Exception {
        for (int i = 0; i < 4; i++) {
            load("M" + i, "m" + i);
            assertThat(PluginInstallUtils.requestUninstall("M" + i, null).queued()).isTrue();
        }
        doReturn(List.of(new StartOutcome(Kind.UPDATE, "Old", "1.0", "2.0", StartOutcome.Result.ROLLED_BACK)))
                .when(transactions).startOutcomes();
        openPage(PageLinks.Target.PENDING);
        assertThat(probe.screen()).contains("Page 1 of 2").doesNotContain("Old 2.0");
        probe.escape();

        openPage(PageLinks.Target.LAST_START);
        assertThat(probe.screen()).contains("Page 2 of 2", "Old 2.0 did not load; 1.0 was restored");
    }

    @Test void undoLeavesAChangeAloneThatReplacedTheOneOnThePage() throws Exception {
        queueDemo();
        openPage(PageLinks.Target.PENDING);
        pending.revokeByModule("Demo");
        queueDemo();
        var before = pending.list();
        probe.click(UNDO_DEMO);
        probe.untilShows("The state changed in the meantime");

        assertThat(pending.list()).isEqualTo(before);
        assertThat(probe.buttons()).contains(UNDO_DEMO);
    }

    @Test void twoClicksUndoOneChange() throws Exception {
        queueDemo();
        openPage(PageLinks.Target.PENDING);
        var undo = probe.button(UNDO_DEMO).role();
        probe.answer(undo, null);
        probe.answer(undo, null);
        probe.untilShows("No change is waiting for a restart");

        assertThat(probe.screen()).doesNotContain("The state changed");
    }

    private void queueRemoval(String name) throws IOException {
        load(name, name.toLowerCase(Locale.ROOT));
        assertThat(PluginInstallUtils.requestUninstall(name, null).queued()).isTrue();
    }

    /** The next change moves up to the place of the one that was undone, with its button under the pointer. */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aDoubleClickUndoesOneOfTwoChanges(boolean slow) throws Exception {
        queueRemoval("One");
        queueRemoval("Two");
        openPage(PageLinks.Target.PENDING);
        assertThat(probe.buttons()).startsWith("Undo: One", "Undo: Two");
        var work = probe.holdWork();
        probe.click("Undo: One");
        probe.ticks(slow ? 15 : 1);
        assertThat(probe.buttons().contains("Leave")).as("the waiting screen is open").isEqualTo(slow);
        work.removeFirst().run();
        probe.untilShows("[Undo: Two]");
        probe.until(() -> !probe.buttons().contains("Undo: One"));
        assertThat(probe.buttons()).startsWith("Undo: Two");

        probe.clickAgain("Undo: Two");
        assertThat(work).isEmpty();
        assertThat(pending.list()).singleElement().matches(change -> "Two".equals(change.module()));
        assertThat(probe.buttons()).startsWith("Undo: Two");

        probe.read();
        probe.click("Undo: Two");
        work.removeFirst().run();
        probe.untilShows("No change is waiting for a restart");
        assertThat(pending.list()).isEmpty();
    }

    @Test void aDoubleClickOnTheLinkInChatUndoesNothing() throws Exception {
        queueDemo();
        ClickCallbacks.click(notice(PageLinks.Target.PENDING), player);
        probe.untilShows("[" + UNDO_DEMO + "]");
        probe.clickAgain(UNDO_DEMO);

        assertThat(pending.list()).hasSize(1);
    }

    @Test void aDoubleClickOnBackUpdatesNothing() throws Exception {
        demoHasAnUpdate();
        updates.put("Gone", info("Gone", "gone", "1.0.0", "2.0.0"));
        openPage(PageLinks.Target.UPDATES);
        probe.click("Update all (2)");
        probe.click("Back");
        probe.clickAgain(UPDATE_DEMO);

        assertThat(pending.list()).isEmpty();
        assertThat(probe.buttons()).contains(UPDATE_DEMO);
    }

    @Test void aListThatCannotBeReadEndsWithAnError() throws Exception {
        doThrow(new IllegalStateException("unreadable")).when(transactions).startOutcomes();
        ClickCallbacks.click(notice(PageLinks.Target.PENDING), player);
        probe.until(() -> probe.shown.size() == 1 && !probe.open());

        assertThat(probe.chat()).isNotNull();
    }

    // ------------------------------------------------------------------ uninstalling

    @ParameterizedTest
    @ValueSource(strings = {"Demo", "Two words", "It's \"quoted\" <red>"})
    void anUninstallAsksWarnsAndCanBeUndone(String name) throws Exception {
        load(name, "demo");
        askUninstall(name);
        assertThat(probe.screen()).contains("Uninstall " + name + "?", "until the next restart", "settings and stored data stay");
        assertThat(pending.list()).isEmpty();

        probe.click("Uninstall");
        probe.untilShows("[Pending changes]");
        assertThat(pending.list()).singleElement().matches(change -> change.kind() == Kind.UNINSTALL);
        probe.click("Pending changes");
        probe.untilShows("[Undo: ");
        probe.read();
        probe.click("Undo: " + pending.list().getFirst().module());
        probe.until(() -> pending.list().isEmpty());
    }

    @Test void anUninstallNameMayDifferInCase() throws Exception {
        load("Demo", "demo");
        askUninstall("dEMO");

        assertThat(probe.screen()).contains("Uninstall Demo?");
    }

    @Test void aModuleThatIsGoneIsNotUninstalled() throws Exception {
        askUninstall("Demo");

        assertThat(probe.screen()).contains("does not name exactly one loaded module");
        assertThat(probe.buttons()).containsExactly("Module market");
    }

    @Test void anUninstallThatWaitsAlreadyIsShownInsteadOfAskedAgain() throws Exception {
        load("Demo", "demo");
        askUninstall("Demo");
        PluginInstallUtils.requestUninstall("Demo", null);
        var before = pending.list();
        probe.click("Uninstall");
        probe.untilShows("The state changed in the meantime");
        assertThat(pending.list()).isEqualTo(before).hasSize(1);

        probe.escape();
        askUninstall("Demo");
        assertThat(probe.buttons()).contains(UNDO_DEMO);
        assertThat(probe.screen()).contains("Undo the change that waits for a restart before you uninstall Demo.").doesNotContain("The state changed");
    }

    @Test void theMarketAsksAboutItsOwnModuleIfAnotherOneIsNamedLikeItsIdentifier() throws Exception {
        var alpha = load("Alpha", "demo");
        var other = ModuleUpdateFixtures.loadedModule("demo", "9.0.0", "gamma");
        when(probe.manager.getPluginList()).thenReturn(List.of(alpha, other));
        new PluginInstallCommands().openMarket(player);
        probe.untilShows("[Search]");
        probe.click(probe.buttons().getFirst());
        probe.untilShows("[Uninstall]");
        probe.click("Uninstall");
        probe.untilShows("until the next restart");

        assertThat(probe.screen()).contains("Uninstall Alpha?", "Alpha 1.0.0");
    }

    /** From the chat the question is the first screen of its page, from the market it replaces another page. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void aDoubleClickDoesNotConfirmAnUninstall(boolean market) throws Exception {
        load("Demo", "demo");
        if (market) {
            new PluginInstallCommands().openMarket(player);
            probe.untilShows("[Search]");
            probe.click(probe.buttons().getFirst());
            probe.untilShows("[Uninstall]");
            probe.click("Uninstall");
        } else {
            ClickCallbacks.click(PageLinks.uninstall(player, "Demo"), player);
        }
        probe.untilShows("Uninstall Demo?");
        probe.click("Uninstall");
        probe.ticks(5);
        probe.click("Uninstall");
        probe.ticks(5);
        assertThat(pending.list()).isEmpty();
        assertThat(probe.screen()).contains("Uninstall Demo?");

        probe.ticks(READ_QUESTION);
        probe.click("Uninstall");
        probe.untilShows("[Pending changes]");
        assertThat(pending.list()).hasSize(1);
    }

    @Test void aDoubleClickDoesNotConfirmTheUpdateOfAllModules() throws Exception {
        demoHasAnUpdate();
        updates.put("Gone", info("Gone", "gone", "1.0.0", "2.0.0"));
        openPage(PageLinks.Target.UPDATES);
        int asked = catalogue.paths().size();
        for (int i = 0; i < 3; i++) {
            probe.click("Update all (2)");
            probe.ticks(5);
        }
        assertThat(pending.list()).isEmpty();
        assertThat(catalogue.paths()).hasSize(asked);
        assertThat(probe.screen()).contains("Update these 2 modules?");

        probe.click("Back");
        assertThat(probe.screen()).as("Back works at once").contains("[" + UPDATE_DEMO + "]");
        probe.click("Update all (2)");
        probe.ticks(READ_QUESTION);
        probe.click("Update all (2)");
        probe.untilShows("revoke");
        assertThat(pending.list()).hasSize(1);
    }

    // ------------------------------------------------------------------ operator status

    @Test void aFormerOperatorChangesNothing() throws Exception {
        load("Demo", "demo");
        demoHasAnUpdate();
        openPage(PageLinks.Target.UPDATES);
        refused(UPDATE_DEMO);
        askUninstall("Demo");
        refused("Uninstall");
        assertThat(pending.list()).isEmpty();
    }

    @Test void aFormerOperatorUndoesNothing() throws Exception {
        queueDemo();
        openPage(PageLinks.Target.PENDING);
        refused(UNDO_DEMO);
        assertThat(pending.list()).hasSize(1);
    }

    private void refused(String button) {
        player.setOp(false);
        probe.click(button);
        probe.ticks(20);
        assertThat(probe.open()).isFalse();
        player.setOp(true);
    }

    // ------------------------------------------------------------------ the market

    @Test void theMarketLeadsToBothPagesAndBackToTheSameSearchAndPage() throws Exception {
        demoHasAnUpdate();
        queueDemo();
        String one = "{\"identifier\":\"a.one\",\"name\":\"One\"}";
        catalogue.serveVendored(MODULES, 200, "{\"data\":{\"items\":[" + one + "],\"total\":12}}");
        new PluginInstallCommands().openMarket(player);
        probe.untilShows("[Search]");
        probe.click("Search");
        probe.ticks(2);
        var words = mock(DialogResponseView.class);
        when(words.getText("i0")).thenReturn("abc");
        probe.answer(new ButtonRole.Submit(), words);
        probe.untilShows("[Next]");
        probe.click("Next");
        probe.untilShows("Page 2 of 3");
        assertThat(probe.buttons()).contains("Module updates", "Pending changes (1)");

        probe.click("Pending changes (1)");
        probe.untilShows("[" + UNDO_DEMO + "]");
        probe.click("Module updates");
        probe.untilShows("after restart");
        probe.click("Module market");
        probe.untilShows("Page 2 of 3");
        assertThat(catalogue.requests().getLast().query()).contains("q=abc", "page=2");
    }

    @Test void theMarketOffersToUninstallAnInstalledModuleUntilAChangeWaits() throws Exception {
        load("Demo", "demo");
        new PluginInstallCommands().openMarket(player);
        probe.untilShows("[Search]");
        probe.click(probe.buttons().getFirst());
        probe.untilShows("[Uninstall]");
        probe.click("Uninstall");
        probe.untilShows("Uninstall Demo?");
        probe.ticks(READ_QUESTION);
        probe.click("Uninstall");
        probe.untilShows("[Module market]");
        probe.click("Module market");
        probe.untilShows("[Back]");

        assertThat(probe.buttons()).doesNotContain("Uninstall");
    }
}
