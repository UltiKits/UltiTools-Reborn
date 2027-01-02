package com.ultikits.ultitools.commands;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.ReloadReport;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.abstracts.command.CommandTestExtension;
import com.ultikits.ultitools.api.UltiToolsAPI;
import com.ultikits.ultitools.manager.PluginManager;
import com.ultikits.ultitools.manager.StartProblem;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.Notice;
import com.ultikits.ultitools.utils.CloudAuthManager;
import com.ultikits.ultitools.utils.CloudTestAccess;
import com.ultikits.ultitools.utils.ModuleFileTransactions;
import com.ultikits.ultitools.utils.ModuleFileTransactions.StartOutcome;
import com.ultikits.ultitools.utils.PendingChanges;
import com.ultikits.ultitools.utils.TestHelper;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.logging.SimpleFormatter;
import java.util.logging.StreamHandler;
import java.util.stream.Stream;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.command.ConsoleCommandSenderMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

/** The server status page as an operator without the resource pack uses it. */
@Timeout(60)
@ExtendWith({CommandTestExtension.class, TestHelper.UltiToolsStateExtension.class})
class ServerStatusPageTest {
    private final List<Player> market = new ArrayList<>();
    private final UltiToolsPlugin shop = module("Shop", "2.1.0");
    @TempDir private Path files;
    private PlayerMock player;
    private PageProbe probe;
    private UltiTools framework;

    @BeforeEach void setUp() {
        player = MockBukkit.mock().addPlayer();
        player.setOp(true);
        TestHelper.mockUltiToolsInstance();
        framework = UltiTools.getInstance();
        CloudTestAccess.useTemporaryCredentials(files);
        probe = new PageProbe(player);
        when(probe.manager.getPluginList()).thenReturn(List.of(shop));
    }

    @AfterEach void tearDown() {
        try { probe.close(); } finally {
            CloudTestAccess.reset();
            MockBukkit.unmock();
        }
    }

    private static UltiToolsPlugin module(String name, String version) {
        UltiToolsPlugin plugin = mock(UltiToolsPlugin.class);
        when(plugin.getPluginName()).thenReturn(name);
        when(plugin.getVersion()).thenReturn(version);
        when(plugin.reloadWithReport()).thenReturn(new ReloadReport());
        return plugin;
    }

    private static StartProblem problem(String name, String reason, boolean external) {
        StartProblem problem = mock(StartProblem.class);
        when(problem.getName()).thenReturn(name);
        when(problem.getVersion()).thenReturn("1.4");
        when(problem.getFile()).thenReturn(external ? null : "homewarp-1.4.jar");
        when(problem.isExternal()).thenReturn(external);
        when(problem.getKind()).thenReturn(StartProblem.Kind.CONFIG);
        when(problem.getReason()).thenReturn(reason);
        return problem;
    }

    private void problems(StartProblem... problems) {
        when(probe.manager.getStartProblems()).thenReturn(List.of(problems));
    }

    private void openList() throws InterruptedException {
        new ServerStatusPage(market::add).open(player);
        probe.until(() -> probe.open() && !probe.screen().contains("Reading the server status"));
    }

    private void openShop() throws InterruptedException {
        openList();
        probe.click("Shop");
        probe.untilShows("[Reload]");
        probe.read();
    }

    private void confirmAll() throws InterruptedException {
        openList();
        probe.click("Reload all");
        probe.untilShows("This reloads UltiTools itself");
        probe.read();
    }

    private List<String> console() {
        var lines = new ArrayList<String>();
        var console = (ConsoleCommandSenderMock) Bukkit.getConsoleSender();
        for (var line = console.nextComponentMessage(); line != null; line = console.nextComponentMessage()) {
            lines.add(PageProbe.plain(line));
        }
        return lines;
    }

    @Test void whatDidNotWorkComesBeforeWhatRuns() throws Exception {
        var towns = MockBukkit.createMockPlugin("MyTowns", "4.2");
        problems(problem("HomeWarp", "'maxHomes' is 99", false), problem("MyMarket", "boom", true));
        var transactions = mock(ModuleFileTransactions.class);
        when(transactions.startOutcomes()).thenReturn(Stream.of(StartOutcome.Result.APPLIED, StartOutcome.Result.ROLLED_BACK)
                .map(result -> new StartOutcome(PendingChanges.Kind.UPDATE, "Kits", "1.0", "2.0", result)).toList());
        when(framework.getModuleFileTransactions()).thenReturn(transactions);
        try (MockedStatic<UltiToolsAPI> api = mockStatic(UltiToolsAPI.class)) {
            api.when(() -> UltiToolsAPI.isConnected(towns)).thenReturn(true);
            openList();
        }

        assertThat(probe.screen()).isEqualTo("""
                Server status
                Problems: 3 · Running: 2
                Page 1 of 2
                [HomeWarp (Not started)]
                [MyMarket (Failed)]
                [Kits (Not applied)]
                [Shop]
                [Next]
                [UltiCloud: not linked]
                [Reload all]
                [Module market]
                """);
        assertThat(PageProbe.plain(probe.button("HomeWarp (Not started)").tooltip())).isEqualTo("'maxHomes' is 99 (1.4)");
        probe.click("Next");
        assertThat(probe.buttons()).startsWith("MyTowns").contains("Previous");
    }

    @Test void aProblemShowsItsFileReasonAndFixWithoutAReloadButton() throws Exception {
        problems(problem("HomeWarp", "'maxHomes' is 99", false));
        openList();
        probe.click("HomeWarp (Not started)");
        probe.ticks(2);

        assertThat(probe.screen()).contains("Version 1.4", "File: homewarp-1.4.jar", "\nReason: 'maxHomes' is 99",
                "\nHow to fix: correct the setting");
        assertThat(probe.buttons()).contains("Back").doesNotContain("Reload");
    }

    @Test void aLongNameIsCutOnThePageButNotInTheResult() throws Exception {
        String name = "N".repeat(300);
        when(shop.getPluginName()).thenReturn(name);
        openList();
        probe.click("N".repeat(80) + "…");
        probe.read();
        probe.click("Reload");
        probe.untilShows("Back to the list");

        assertThat(probe.screen().replaceAll("\\s", "")).contains(name);
    }

    @Test void twoEqualRecordsOfTheLastStartAreOneLine() throws Exception {
        var outcome = new StartOutcome(PendingChanges.Kind.UPDATE, "Kits", "1.0", "2.0", StartOutcome.Result.NOT_APPLIED);
        var transactions = mock(ModuleFileTransactions.class);
        when(transactions.startOutcomes()).thenReturn(List.of(outcome, outcome));
        when(framework.getModuleFileTransactions()).thenReturn(transactions);
        openList();

        assertThat(probe.buttons()).containsOnlyOnce("Kits (Not applied)");
    }

    @Test void aChangeBelongsToTheCopyInTheModulesFolderAndNotToTheOneInPlugins() throws Exception {
        problems(problem("Shop", "installed twice", false));
        lastStart(new StartOutcome(PendingChanges.Kind.UPDATE, "Shop", "2.1.0", "2.2.0", StartOutcome.Result.NOT_APPLIED));
        openList();

        assertThat(probe.screen()).contains("Problems: 2 · Running: 1");
        assertThat(probe.buttons()).startsWith("Shop (Not started)", "Shop (Not applied)");
        probe.click("Shop (Not applied)");
        probe.untilShows("[Reload]");
        assertThat(probe.buttons()).contains("Pending changes");
    }

    @Test void aRestoredVersionIsToldAtTheCopyThatFailedWhileTheOneInPluginsRuns() throws Exception {
        problems(problem("Shop", "boom", false));
        when(probe.manager.pluginsFolderJar(shop)).thenReturn(new java.io.File("plugins/Shop-2.1.jar"));
        lastStart(new StartOutcome(PendingChanges.Kind.UPDATE, "Shop", "1.3", "1.4", StartOutcome.Result.ROLLED_BACK));
        openList();

        assertThat(probe.screen()).contains("Problems: 1 · Running: 1");
        assertThat(probe.buttons()).startsWith("Shop (Not started)", "Shop", "UltiCloud: not linked");
        probe.click("Shop (Not started)");
        probe.untilShows("[Pending changes]");
        assertThat(probe.screen().replace('\n', ' ')).containsSubsequence("Reason: boom", "1.3 was restored", "one more restart");
    }

    @Test void anUnappliedChangeIsToldBeforeTheFileInPlugins() throws Exception {
        when(probe.manager.pluginsFolderJar(shop)).thenReturn(new java.io.File("plugins/Shop-2.1.jar"));
        lastStart(new StartOutcome(PendingChanges.Kind.UPDATE, "Shop", "2.1.0", "2.2.0", StartOutcome.Result.NOT_APPLIED));
        openList();
        probe.click("Shop (Not applied)");
        probe.untilShows("[Pending changes]");

        assertThat(probe.screen().replace('\n', ' ')).containsSubsequence("could not be applied", "It runs from Shop-2.1.jar");
    }

    @Test void anUnappliedChangeAndWhatTheServerDoesNotHaveAreBothTold() throws Exception {
        when(probe.manager.missingOnServer(shop)).thenReturn(Text.plain("It uses Note.isLater."));
        when(probe.manager.pluginsFolderJar(shop)).thenReturn(new java.io.File("plugins/Shop-2.1.jar"));
        lastStart(new StartOutcome(PendingChanges.Kind.UPDATE, "Shop", "2.1.0", "2.2.0", StartOutcome.Result.NOT_APPLIED));
        openList();
        probe.click("Shop (Not applied)");
        probe.untilShows("[Pending changes]");

        assertThat(probe.screen().replace('\n', ' ')).containsSubsequence("could not be applied", "It uses Note.isLater.",
                "It does not load a");
        probe.click("Read more");
        probe.untilShows("It runs from Shop-2.1.jar");
    }

    @Test void aModuleInPluginsCountsInTheReloadOfEverything() throws Exception {
        var kits = module("Kits", "1.0");
        when(probe.manager.getPluginList()).thenReturn(List.of(shop, kits));
        when(probe.manager.pluginsFolderJar(kits)).thenReturn(new java.io.File("plugins/Kits-1.0.jar"));
        confirmAll();

        assertThat(probe.screen().replace('\n', ' ')).contains("all loaded modules (2)", "external plugins (0)");
    }

    private void lastStart(StartOutcome... outcomes) {
        var transactions = mock(ModuleFileTransactions.class);
        when(transactions.startOutcomes()).thenReturn(List.of(outcomes));
        when(framework.getModuleFileTransactions()).thenReturn(transactions);
    }

    @Test void aModuleWhoseOlderVersionWasRestoredIsListedOnce() throws Exception {
        problems(problem("HomeWarp", "'maxHomes' is 99", false), problem("Shop", "boom", true));
        lastStart(new StartOutcome(PendingChanges.Kind.UPDATE, "HomeWarp", "1.3", "1.4", StartOutcome.Result.ROLLED_BACK));
        openList();

        assertThat(probe.screen()).contains("Problems: 2 · Running: 1");
        assertThat(probe.buttons()).startsWith("HomeWarp (Not started)", "Shop (Failed)", "Shop");
        probe.click("HomeWarp (Not started)");
        probe.untilShows("[Pending changes]");
        assertThat(probe.screen()).contains("Reason: 'maxHomes' is 99", "1.3", "one more\nrestart");
        assertThat(probe.buttons()).doesNotContain("Reload");
    }

    @Test void aModuleThatRunsInItsOldVersionIsListedOnceAndCanBeReloaded() throws Exception {
        var outcome = new StartOutcome(PendingChanges.Kind.UPDATE, "Shop", "2.1.0", "2.2.0", StartOutcome.Result.NOT_APPLIED);
        lastStart(outcome, outcome);
        openList();

        assertThat(probe.screen()).contains("Problems: 1 · Running: 1");
        assertThat(probe.buttons()).filteredOn(label -> label.startsWith("Shop")).containsExactly("Shop (Not applied)");
        probe.click("Shop (Not applied)");
        probe.untilShows("[Pending changes]");
        probe.read();
        probe.click("Reload");
        probe.untilShows("Module Shop has been reloaded");
        verify(shop).reloadWithReport();
    }

    @Test void everythingCanBeReloadedWhileTheSecondModuleRunsInItsOldVersion() throws Exception {
        var kits = module("Kits", "1.0");
        when(probe.manager.getPluginList()).thenReturn(List.of(kits, shop));
        lastStart(new StartOutcome(PendingChanges.Kind.UPDATE, "Shop", "2.1.0", "2.2.0", StartOutcome.Result.NOT_APPLIED));
        when(framework.reloadPluginsAndReport()).thenReturn(List.of("everything again"));
        confirmAll();
        probe.click("Reload all");
        probe.until(() -> probe.screen().contains("everything again") || probe.screen().contains("out of date"));

        assertThat(probe.screen()).contains("everything again");
        verify(framework).reloadPluginsAndReport();
    }

    @Test void aReplacedModuleStopsTheReloadOfEverything() throws Exception {
        confirmAll();
        var replaced = module("Shop", "2.1.0");
        when(probe.manager.getPluginList()).thenReturn(List.of(replaced));
        probe.click("Reload all");
        probe.untilShows("out of date");

        verify(framework, never()).reloadPluginsAndReport();
    }

    @Test void twoDifferentChangesOfOneModuleAreOneLine() throws Exception {
        lastStart(new StartOutcome(PendingChanges.Kind.UPDATE, "Shop", "2.1.0", "2.2.0", StartOutcome.Result.NOT_APPLIED),
                new StartOutcome(PendingChanges.Kind.UPDATE, "Shop", "2.0.0", "2.1.0", StartOutcome.Result.ROLLED_BACK));
        openList();

        assertThat(probe.buttons()).filteredOn(label -> label.startsWith("Shop")).containsExactly("Shop (Not applied)");
        probe.click("Shop (Not applied)");
        probe.untilShows("[Pending changes]");
        assertThat(probe.screen()).contains("could not be applied", "one more\nrestart");
    }

    @SuppressWarnings("PMD.AvoidAccessibilityAlteration") // puts a module into the real manager without a JAR
    @Test void theResultOfReloadingEverythingIsInTheLanguageOfThePlayer() throws Exception {
        player.setLocale(Locale.SIMPLIFIED_CHINESE);
        var report = new ReloadReport();
        report.partial("prices");
        when(shop.reloadWithReport()).thenReturn(report);
        var modules = new PluginManager();
        var field = PluginManager.class.getDeclaredField("pluginList");
        field.setAccessible(true);
        @SuppressWarnings("unchecked") var loaded = (List<UltiToolsPlugin>) field.get(modules);
        loaded.add(shop);
        when(framework.reloadPluginsAndReport()).thenAnswer(call -> modules.reloadAllAndReport());
        new ServerStatusPage(market::add).open(player);
        probe.untilShows("[全部重载]");
        probe.click("全部重载");
        probe.untilShows("全部重载完之前");
        probe.read();
        probe.click("全部重载");
        probe.untilShows("重载结果");

        assertThat(probe.screen()).contains("已重载 1 个模块，其中 1 个只重载了一部分：", "prices").doesNotContain("reloaded");
    }

    @Test void aServerWithoutModulesSaysWhereToGetOne() throws Exception {
        when(probe.manager.getPluginList()).thenReturn(List.of());
        openList();

        assertThat(probe.screen()).contains("No modules are loaded", "[Module market]").doesNotContain("Page ");
        probe.click("Module market");
        probe.ticks(2);
        assertThat(market).containsExactly(player);
        assertThat(probe.open()).isFalse();
    }

    @Test void aModulePageSaysWhatAReloadDoesAndReportsIt() throws Exception {
        openShop();
        assertThat(probe.screen()).contains("It does not load a");
        probe.click("Reload");
        probe.untilShows("Module Shop has been reloaded");

        verify(shop).reloadWithReport();
        assertThat(probe.buttons()).doesNotContain("Reload again");
        assertThat(probe.chat()).isNull();
        probe.click("Back to the list");
        probe.untilShows("[Shop]");
    }

    @Test void aPartialReloadNamesEveryPartAndCanBeRepeated() throws Exception {
        var report = new ReloadReport();
        report.partial("scoreboard\r\ndid not restart");
        report.partial("prices were not read");
        when(shop.reloadWithReport()).thenReturn(report, new ReloadReport());
        openShop();
        probe.click("Reload");
        probe.untilShows("Partly reloaded");
        assertThat(probe.screen()).contains("did not restart", "prices were not read");

        probe.clickAgain("Reload again");
        verify(shop, times(1)).reloadWithReport();
        assertThat(probe.screen()).contains("Partly reloaded");
        probe.read();
        probe.click("Reload again");
        probe.untilShows("has been reloaded");
    }

    @Test void aFailedReloadGivesTheReason() throws Exception {
        when(shop.reloadWithReport()).thenThrow(new IllegalStateException("broken on purpose"));
        openShop();
        probe.click("Reload");
        probe.untilShows("Reload failed");

        assertThat(probe.screen()).contains("broken on purpose", "[Reload again]");
    }

    @Test void aModuleInThePluginsFolderNamesItsFile() throws Exception {
        when(probe.manager.pluginsFolderJar(shop)).thenReturn(new java.io.File("plugins/Shop-1.0.jar"));
        openShop();
        assertThat(probe.screen()).contains("It does not load a", "It runs from Shop-1.0.jar in the plugins folder");
    }

    @Test void aModuleTellsWhatTheServerDoesNotHave() throws Exception {
        when(probe.manager.missingOnServer(shop)).thenReturn(Text.plain("It uses Note.isLater."));
        openShop();
        assertThat(probe.screen()).contains("It uses Note.isLater.", "It does not load a");
    }

    @Test void aConnectedPluginReloadsLikeAModule() throws Exception {
        var towns = MockBukkit.createMockPlugin("MyTowns", "4.2");
        when(probe.manager.getPluginList()).thenReturn(List.of());
        try (MockedStatic<UltiToolsAPI> api = mockStatic(UltiToolsAPI.class)) {
            api.when(() -> UltiToolsAPI.isConnected(towns)).thenReturn(true);
            api.when(() -> UltiToolsAPI.reload(towns)).thenReturn(new ReloadReport());
            openList();
            probe.click("MyTowns");
            probe.read();
            probe.click("Reload");
            probe.untilShows("External plugin MyTowns has been reloaded");
            assertThat(probe.buttons()).doesNotContain("Reload again");
        }
    }

    @Test void everythingReloadsOnlyAfterAConfirmation() throws Exception {
        when(framework.reloadPluginsAndReport()).thenReturn(List.of("Failed to reload 1 of 2 modules: Kits.", "Shop: partly"));
        confirmAll();
        assertThat(probe.screen()).contains("modules (1)", "plugins (0)", "The server pauses");
        verify(framework, never()).reloadPluginsAndReport();
        probe.click("Reload all");
        probe.untilShows("Result of the reload");

        assertThat(probe.screen()).contains("Failed to reload 1 of 2 modules: Kits.", "Shop: partly");
        verify(framework).reloadPluginsAndReport();
    }

    @Test void aDoubleClickDoesNotConfirmTheReloadOfEverything() throws Exception {
        when(framework.reloadPluginsAndReport()).thenReturn(List.of("All reloaded"));
        openList();
        probe.click("Reload all");
        probe.ticks(5);
        probe.click("Reload all");
        probe.ticks(5);
        verify(framework, never()).reloadPluginsAndReport();
        assertThat(probe.screen()).contains("This reloads UltiTools itself");

        probe.ticks(20);
        probe.click("Reload all");
        probe.untilShows("All reloaded");
        verify(framework, times(1)).reloadPluginsAndReport();
    }

    @Test void aChangeThatWasNotAppliedLeadsToThePendingChanges() throws Exception {
        var outcome = new StartOutcome(PendingChanges.Kind.UPDATE, "Kits", "1.0", "2.0", StartOutcome.Result.NOT_APPLIED);
        var transactions = mock(ModuleFileTransactions.class);
        when(transactions.startOutcomes()).thenReturn(List.of(outcome));
        when(framework.getModuleFileTransactions()).thenReturn(transactions);
        var pages = mock(ModuleMarketPage.class);
        PageLinks.use(pages);
        openList();
        probe.click("Kits (Not applied)");
        probe.untilShows("[Pending changes]");
        probe.click("Pending changes");

        verify(pages).open(player, new ModuleChangesPage.OpenPending(1));
        assertThat(probe.open()).isFalse();
    }

    @Test void aFormerOperatorReloadsNothing() throws Exception {
        openShop();
        player.setOp(false);
        probe.click("Reload");
        probe.ticks(20);

        assertThat(probe.open()).isFalse();
        verify(shop, never()).reloadWithReport();
    }

    @Test void twoClicksReloadOnce() throws Exception {
        openShop();
        var reload = probe.button("Reload").role();
        probe.answer(reload, null);
        probe.answer(reload, null);
        probe.untilShows("has been reloaded");
        probe.ticks(20);

        verify(shop, times(1)).reloadWithReport();
    }

    @Test void anOldPageNeverReloadsAModuleThatWasLoadedAgain() throws Exception {
        openShop();
        var newer = module("Shop", "2.2.0");
        when(probe.manager.getPluginList()).thenReturn(List.of(newer));
        probe.click("Reload");
        probe.untilShows("This page was out of date");

        verify(shop, never()).reloadWithReport();
        verify(newer, never()).reloadWithReport();
        probe.click("Refresh");
        probe.untilShows("[Shop]");
        assertThat(PageProbe.plain(probe.button("Shop").tooltip())).contains("2.2.0");
    }

    @Test void anOldConfirmationReloadsNothingOnceTheModulesChanged() throws Exception {
        confirmAll();
        var kits = module("Kits", "1.0");
        when(probe.manager.getPluginList()).thenReturn(List.of(shop, kits));
        probe.click("Reload all");
        probe.untilShows("This page was out of date");

        verify(framework, never()).reloadPluginsAndReport();
    }

    @Test void aReloadThatTakesThePageAwayIsReportedInChat() throws Exception {
        openShop();
        when(shop.reloadWithReport()).thenAnswer(call -> {
            probe.manager.frameworkUi().show(player, Notice.builder(Text.plain("Shop says hello")).build());
            return new ReloadReport();
        });
        probe.click("Reload");
        probe.ticks(10);

        assertThat(probe.screen()).contains("Shop says hello");
        assertThat(probe.chat()).isEqualTo("Module Shop has been reloaded");
        assertThat(probe.chat()).isNull();
    }

    @Test void aReloadWhosePlayerQuitsIsReportedToTheConsole() throws Exception {
        openShop();
        when(shop.reloadWithReport()).thenAnswer(call -> {
            probe.runtime.disconnect(player);
            return new ReloadReport();
        });
        probe.click("Reload");
        probe.ticks(20);

        assertThat(console()).singleElement().asString().contains("Shop 已重载");
        assertThat(probe.runtime.warnings()).isEmpty();
    }

    @Test void aResultAfterTheStopGoesToTheConsole() throws Exception {
        openShop();
        when(shop.reloadWithReport()).thenAnswer(call -> {
            when(framework.isEnabled()).thenReturn(false);
            return new ReloadReport();
        });
        probe.click("Reload");
        probe.ticks(5);

        assertThat(console()).singleElement().asString().contains("Shop 已重载");
        assertThat(probe.chat()).isNull();
    }

    @Test void aFailedReadSaysSoAndCanBeTriedAgain() throws Exception {
        when(probe.manager.getStartProblems()).thenThrow(new IllegalStateException("broken on purpose")).thenReturn(List.of());
        openList();
        assertThat(probe.screen()).contains("The status could not be read").doesNotContain("broken on purpose");

        probe.click("Try again");
        probe.untilShows("[Shop]");
    }

    @Test void anUnlinkedServerNamesTheConsoleCommandAndOffersNoReconnect() throws Exception {
        openList();
        probe.click("UltiCloud: not linked");
        probe.untilShows("Not linked");

        assertThat(probe.screen()).contains("/ulticloud login in the server console");
        assertThat(probe.buttons()).containsExactly("Back", "Refresh");
    }

    @Test void theLinkShowsNoMoreThanTheStatusCommandAndReconnects() throws Exception {
        CloudTestAccess.storeLinkedCredential("Survival", "01JSERVER");
        openList();
        probe.click("UltiCloud: not connected");
        probe.untilShows("Linked as Survival (server ID 01JSERVER)");
        assertThat(probe.screen()).contains("Connection: not connected", "/ulticloud logout in the server console")
                .doesNotContain("ucs_", "cred-1");

        probe.read();
        probe.click("Reconnect");
        probe.untilShows("Restart the server if you restored");
        assertThat(probe.screen()).contains("Linked as Survival");
        probe.clickAgain("Reconnect");
        assertThat(probe.screen()).contains("Restart the server if you restored");
        probe.read();
        probe.click("Reconnect");
        probe.untilShows("Please wait");
    }

    @Test void noSecretOfTheLinkReachesAPageOrTheLog() throws Exception {
        CloudTestAccess.storeLinkedCredential("Survival", "01JSERVER");
        Path file = files.resolve("credentials.json");
        Files.writeString(file, Files.readString(file).replaceFirst("\\{", "{\"access_token\": \"FAKE-ACCESS-TOKEN\","));
        assertThat(Files.readString(file)).contains("ucs_TESTSECRET", "cred-1", "FAKE-ACCESS-TOKEN");
        var log = new StringBuffer();
        var handler = new StreamHandler(OutputStream.nullOutputStream(), new SimpleFormatter()) {
            @Override public void publish(LogRecord entry) { log.append(getFormatter().format(entry)); }
        };
        handler.setLevel(Level.ALL);
        var root = Logger.getLogger("");
        root.addHandler(handler);
        try {
            root.info("positive control");
            openList();
            probe.click("UltiCloud: not connected");
            probe.untilShows("01JSERVER");
            probe.read();
            probe.click("Reconnect");
            probe.untilShows("Restart the server if you restored");
            probe.click("Back");
            probe.untilShows("[Shop]");
        } finally {
            root.removeHandler(handler);
        }

        // The whole dialogs, with their hover texts and click events.
        String shown = probe.shown.toString() + Mockito.mockingDetails(framework.getLogger()).getInvocations();
        assertThat(shown).contains("01JSERVER").doesNotContain("TESTSECRET", "cred-1", "FAKE-ACCESS");
        assertThat(log.toString()).contains("positive control").doesNotContain("TESTSECRET", "cred-1", "FAKE-ACCESS");
    }

    @Test void anOldPageNeverReconnectsAnotherLink() throws Exception {
        CloudTestAccess.storeLinkedCredential("Survival", "01JSERVER");
        openList();
        probe.click("UltiCloud: not connected");
        probe.untilShows("01JSERVER");
        CloudTestAccess.storeLinkedCredential("Creative", "01JOTHER");
        probe.read();
        probe.click("Reconnect");
        probe.untilShows("linked or unlinked since");

        assertThat(probe.screen()).contains("01JOTHER");
        probe.read();
        probe.click("Reconnect");
        probe.untilShows("Restart the server if you restored");
    }

    /** A login or logout can hold the link for longer than a page waits for a read, which is 8 seconds of real time. */
    @Test void aReconnectThatOutlastsThePageIsReportedInChat() throws Exception {
        CloudTestAccess.storeLinkedCredential("Survival", "01JSERVER");
        openList();
        probe.click("UltiCloud: not connected");
        probe.untilShows("01JSERVER");
        probe.read();
        synchronized (CloudAuthManager.class) {
            probe.click("Reconnect");
            probe.ticks(220);
            assertThat(probe.open()).isFalse();
            assertThat(probe.chat()).isEqualTo("UltiCloud has not answered yet. The result will appear in chat.");
            Thread.sleep(8_500);
            probe.ticks(1);
            assertThat(probe.chat()).isNull();
        }
        var answer = new AtomicReference<String>();
        probe.until(() -> {
            answer.compareAndSet(null, probe.chat());
            return answer.get() != null;
        });

        assertThat(answer.get()).startsWith("Restart the server if you restored");
        assertThat(probe.chat()).isNull();
    }

    /** What a module calls itself and reports is its own text, however long or broken into lines. */
    @ParameterizedTest
    @CsvSource({"' ', -", "W, W", "'a\n', a"})
    void hostileTextNeverHoldsUpTheServer(String unit, String end) throws Exception {
        String text = "x" + unit.repeat(100_000 / unit.length()) + end;
        var report = new ReloadReport();
        report.partial(text);
        when(shop.reloadWithReport()).thenReturn(report);
        problems(problem("Two\nlines", text.substring(0, 400), false));
        openList();
        assertThat(probe.buttons()).contains("Two lines (Not started)");
        probe.click("Shop");
        probe.read();
        var longest = new AtomicReference<>(Duration.ZERO);
        probe.click("Reload");
        for (int i = 0; i < 1000 && !probe.screen().contains("Partly reloaded"); i++) {
            long start = System.nanoTime();
            probe.ticks(1);
            var taken = Duration.ofNanos(System.nanoTime() - start);
            longest.accumulateAndGet(taken, (one, other) -> one.compareTo(other) > 0 ? one : other);
        }

        assertThat(probe.screen()).contains("Partly reloaded");
        assertThat(longest.get()).isLessThan(Duration.ofSeconds(1));
    }
}
