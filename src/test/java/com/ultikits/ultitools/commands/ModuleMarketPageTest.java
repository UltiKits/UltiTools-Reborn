package com.ultikits.ultitools.commands;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.command.CommandRuntime;
import com.ultikits.ultitools.abstracts.command.CommandTestExtension;
import com.ultikits.ultitools.stub.StubCatalogue;
import com.ultikits.ultitools.ui.dialog.ButtonRole;
import com.ultikits.ultitools.utils.ModuleFileTransactions;
import com.ultikits.ultitools.utils.ModuleUpdateFixtures;
import com.ultikits.ultitools.utils.PendingChanges;
import com.ultikits.ultitools.utils.PluginInstallUtils;
import com.ultikits.ultitools.utils.PluginInstallUtils.PendingResult;
import com.ultikits.ultitools.utils.PluginInstallUtilsTestAccess;
import com.ultikits.ultitools.utils.TestHelper;
import io.papermc.paper.dialog.DialogResponseView;
import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.bukkit.Bukkit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.command.ConsoleCommandSenderMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

/** The module market as an operator without the resource pack uses it, against a catalogue on the loopback interface. */
@Timeout(60)
@ExtendWith({CommandTestExtension.class, TestHelper.UltiToolsStateExtension.class})
class ModuleMarketPageTest {
    private static final String MODULES = "/v1/catalogue/modules";
    private static final String DEMO = MODULES + "/" + StubCatalogue.MODULE;
    private final List<PendingResult> chat = new CopyOnWriteArrayList<>();
    @TempDir private Path server;
    private StubCatalogue catalogue;
    private PendingChanges pending;
    private PlayerMock player;
    private PageProbe probe;

    @BeforeEach void setUp() throws IOException {
        player = MockBukkit.mock().addPlayer();
        player.setOp(true);
        File data = server.resolve("plugins/UltiTools").toFile();
        assertThat(new File(data, "plugins").mkdirs()).isTrue();
        UltiTools framework = TestHelper.mockUltiToolsVersion("7.0.0", null);
        lenient().when(framework.getDataFolder()).thenReturn(data);
        var transactions = new ModuleFileTransactions(data);
        when(framework.getModuleFileTransactions()).thenReturn(transactions);
        pending = PluginInstallUtils.pendingChanges();
        catalogue = StubCatalogue.start();
        PluginInstallUtilsTestAccess.setBaseUrl(catalogue.baseUrl());
        probe = new PageProbe(player);
    }

    @AfterEach void tearDown() {
        try { probe.close(); } finally {
            PluginInstallUtilsTestAccess.resetBaseUrl();
            catalogue.close();
            MockBukkit.unmock();
        }
    }

    private void openList() throws InterruptedException {
        new ModuleMarketPage(work -> CommandRuntime.scheduler().async().execute(work), (viewer, result) -> chat.add(result)).open(player);
        probe.until(() -> probe.open() && !probe.screen().contains("Loading"));
    }

    private String moduleButton() {
        return probe.buttons().getFirst();
    }

    private void openModule() throws InterruptedException {
        openList();
        probe.click(moduleButton());
        probe.untilShows("[Install ");
        probe.read();
    }

    private static String list(int total, String... entries) {
        return "{\"data\":{\"items\":[" + String.join(",", entries) + "],\"total\":" + total + "}}";
    }

    @Test void theListStartsWithTheModulesAndKeepsTheIntroductionInTheHoverText() throws Exception {
        catalogue.serveVendored(MODULES, 200, list(12,
                "{\"identifier\":\"a.one\",\"name\":\"One\",\"shortDescription\":\"Does one thing.\",\"downloads\":7}",
                "{\"identifier\":\"a.two\",\"name\":\"Two\",\"shortDescription\":\"\"}"));
        openList();

        assertThat(probe.screen()).isEqualTo("""
                Module market
                Modules: 12
                Page 1 of 3
                [One]
                [Two]
                [Next]
                [Search]
                [Sort: Popular]
                [Module updates]
                [Pending changes]
                """);
        assertThat(PageProbe.plain(probe.button("One").tooltip())).contains("Does one thing.", "7");
        assertThat(PageProbe.plain(probe.button("Two").tooltip())).contains("No introduction");
    }

    @Test void anEmptySearchNamesNoPagesAndCanBeCleared() throws Exception {
        openList();
        catalogue.serveVendored(MODULES, 200, list(0));
        probe.click("Search");
        probe.ticks(2);
        var words = mock(DialogResponseView.class);
        when(words.getText("i0")).thenReturn(" a&b ");
        probe.answer(new ButtonRole.Submit(), words);
        probe.untilShows("No module found");

        assertThat(catalogue.requests().getLast().query()).contains("&q=a%26b").doesNotContain("&b");
        assertThat(probe.screen()).doesNotContain("Page ");
        probe.click("Clear");
        probe.until(() -> !catalogue.requests().getLast().query().contains("&q="));
    }

    @Test void aFailedListSaysWhyAndCanBeTriedAgain() throws Exception {
        catalogue.serveVendored(MODULES, 503, "{}");
        openList();
        assertThat(probe.screen()).contains("503");

        catalogue.serveVendored(MODULES, 200, list(1, "{\"identifier\":\"a.one\",\"name\":\"One\"}"));
        probe.click("Try again");
        probe.untilShows("[One]");
    }

    @Test void aPageThatMustWaitForOthersSaysSoInsteadOfBlamingTheNetwork() throws Exception {
        var gate = new CountDownLatch(1);
        try {
            for (int i = 0; i < 4; i++) {
                AdminPages.read(() -> {
                    try { return gate.await(30, TimeUnit.SECONDS); } catch (InterruptedException stopped) { return false; }
                }, false, false);
            }
            openList();
            assertThat(probe.screen()).contains("Busy right now", "[Try again]").doesNotContain("UltiCloud");
        } finally {
            gate.countDown();
        }
        Thread.sleep(50);
        probe.click("Try again");
        probe.untilShows("[Search]");
    }

    @Test void aVersionListThatIsRefusedSaysSoInsteadOfBlamingTheNetwork() throws Exception {
        openList();
        catalogue.serveVendored(DEMO + "/versions", 429, "{}");
        probe.click(moduleButton());
        probe.untilShows("429");

        assertThat(probe.screen()).startsWith("Demo\n");
        assertThat(probe.buttons()).contains("Try again");
    }

    @Test void anOldPageInstallsTheVersionItShows() throws Exception {
        openModule();
        assertThat(probe.buttons()).startsWith("Install " + StubCatalogue.VERSION).endsWith("Back");
        catalogue.serveVendored(DEMO + "/versions", 200, StubCatalogue.versionsPageOf(
                StubCatalogue.versionSample("1.9.0", "https://files.example/demo.jar")));
        probe.click("Install " + StubCatalogue.VERSION);
        probe.untilShows("Back to the list");

        assertThat(pending.findByModule(StubCatalogue.MODULE).toVersion()).isEqualTo(StubCatalogue.VERSION);
        assertThat(probe.screen()).contains("/upm\u00a0revoke\u00a0");
        assertThat(chat).isEmpty();
    }

    @Test void aModuleOfThisServerHasTheNameThatItDeclares() throws Exception {
        catalogue.serveVendored(MODULES, 200, list(2, "{\"identifier\":\"" + StubCatalogue.MODULE + "\",\"name\":\"Harbor Warps\"}",
                "{\"identifier\":\"quiet.chat\",\"name\":\"Quiet Chat\"}"));
        catalogue.serveVendored(DEMO, 200, "{\"data\":{\"identifier\":\"" + StubCatalogue.MODULE + "\",\"name\":\"Harbor Warps\"}}");
        var loaded = ModuleUpdateFixtures.loadedModule("HarborWarps", "0.1.0", StubCatalogue.MODULE);
        when(probe.manager.getPluginList()).thenReturn(List.of(loaded));
        openList();
        assertThat(probe.buttons()).startsWith("HarborWarps (installed)", "Quiet Chat");
        probe.click(moduleButton());
        probe.untilShows("[Update to " + StubCatalogue.VERSION + "]");

        assertThat(probe.screen()).startsWith("HarborWarps\n").doesNotContain("Harbor Warps");
    }

    @Test void aModuleInThePluginsFolderSaysHowToReplaceItInsteadOfOfferingAnUpdate() throws Exception {
        var loaded = ModuleUpdateFixtures.loadedModule("HarborWarps", "0.1.0", StubCatalogue.MODULE);
        when(probe.manager.getPluginList()).thenReturn(List.of(loaded));
        when(probe.manager.pluginsFolderJar(loaded)).thenReturn(new File("plugins/HarborWarps-0.1.0.jar"));
        openList();
        probe.click(moduleButton());
        probe.untilShows("[Back]");

        assertThat(probe.screen()).startsWith("HarborWarps\n").contains("Installed 0.1.0", "Latest version: ")
                .doesNotContain("Chosen version");
        assertThat(probe.screen().replace('\n', ' ')).contains("It runs from HarborWarps-0.1.0.jar in the plugins folder",
                "replace or delete it yourself while the server is stopped");
        assertThat(probe.buttons()).noneMatch(label -> label.startsWith("Update") || label.startsWith("Install")
                || label.equals("Uninstall") || label.equals("Other versions"));
    }

    @Test void aQueuedVersionHasNoInstallButton() throws Exception {
        openModule();
        probe.click("Install " + StubCatalogue.VERSION);
        probe.untilShows("Back to the list");
        probe.click("Back to the list");
        probe.untilShows("[Search]");
        assertThat(moduleButton()).contains("(waiting)");
        probe.click(moduleButton());
        probe.untilShows(StubCatalogue.VERSION + " after restart");

        assertThat(probe.buttons()).noneMatch(label -> label.startsWith("Install"));
    }

    @Test void twoClicksQueueOneInstallation() throws Exception {
        openModule();
        var install = probe.button("Install " + StubCatalogue.VERSION).role();
        probe.answer(install, null);
        probe.answer(install, null);
        probe.untilShows("Back to the list");
        probe.ticks(20);

        assertThat(pending.snapshot().entries()).hasSize(1);
        assertThat(catalogue.paths().stream().filter(path -> path.endsWith("/download"))).hasSize(1);
    }

    @Test void aSlowDownloadNamesTheModuleAndVersion() throws Exception {
        openModule();
        var work = probe.holdWork();
        probe.click("Install " + StubCatalogue.VERSION);
        probe.ticks(15);
        assertThat(probe.screen()).startsWith("Demo\n").contains("Downloading Demo " + StubCatalogue.VERSION);

        probe.ticks(200);
        assertThat(probe.open()).isFalse();
        assertThat(probe.chat()).contains("result");
        work.forEach(Runnable::run);
        probe.ticks(5);
        assertThat(chat).singleElement().matches(PendingResult::queued);
    }

    @Test void aFormerOperatorInstallsNothing() throws Exception {
        openModule();
        player.setOp(false);
        probe.click("Install " + StubCatalogue.VERSION);
        probe.ticks(20);

        assertThat(probe.open()).isFalse();
        assertThat(pending.snapshot().entries()).isEmpty();
    }

    @Test void anInstallationThatEndsAfterThePlayerLeftThePageIsReportedInChat() throws Exception {
        openModule();
        var work = probe.holdWork();
        probe.click("Install " + StubCatalogue.VERSION);
        probe.escape();
        work.forEach(Runnable::run);
        probe.ticks(20);

        assertThat(chat).singleElement().matches(PendingResult::queued);
        assertThat(probe.open()).isFalse();
    }

    @Test void anInstallationGoesOnWhenThePlayerQuits() throws Exception {
        openModule();
        var work = probe.holdWork();
        probe.click("Install " + StubCatalogue.VERSION);
        probe.runtime.disconnect(player);
        work.forEach(Runnable::run);
        probe.ticks(20);

        assertThat(chat).hasSize(1);
        assertThat(pending.snapshot().entries()).hasSize(1);
        assertThat(probe.runtime.warnings()).isEmpty();
    }

    /** A backtracking search takes seconds for this line, and the page is drawn on the server thread. */
    @Test void aHostileIntroductionNeverHoldsUpTheServer() throws Exception {
        openList();
        String line = " ".repeat(1600) + "-".repeat(1600) + "a";
        catalogue.serveVendored(DEMO, 200, "{\"data\":{\"identifier\":\"demo\",\"name\":\"Demo\",\"description\":\"x\\n" + line + "\"}}");

        long longest = 0;
        probe.click(moduleButton());
        for (int i = 0; i < 1000 && !(probe.open() && probe.screen().contains("[Back]")); i++) {
            long start = System.nanoTime();
            probe.ticks(1);
            longest = Math.max(longest, System.nanoTime() - start);
            Thread.sleep(5);
        }
        assertThat(probe.screen()).contains("[Back]");
        assertThat(Duration.ofNanos(longest)).isLessThan(Duration.ofSeconds(1));
    }

    @Test void aLineBreakInANameOrSummaryBecomesASpace() throws Exception {
        catalogue.serveVendored(MODULES, 200, list(1,
                "{\"identifier\":\"a.one\",\"name\":\"Two\\nlines\",\"shortDescription\":\"First\\r\\nsecond\"}"));
        openList();

        assertThat(moduleButton()).isEqualTo("Two lines");
        assertThat(PageProbe.plain(probe.button("Two lines").tooltip())).startsWith("First second");
    }

    @Test void aStoppingServerWaitsForAnInstallationLikeForTheCommand() throws Exception {
        var commands = new PluginInstallCommands();
        commands.openMarket(player);
        probe.until(() -> probe.open() && !probe.screen().contains("Loading"));
        probe.click(moduleButton());
        probe.untilShows("[Install ");
        probe.read();
        var work = probe.holdWork();
        probe.click("Install " + StubCatalogue.VERSION);
        assertThat(work).hasSize(1);

        var stopping = Thread.ofVirtual().start(commands::awaitAsyncCommands);
        assertThat(stopping.join(Duration.ofMillis(200))).as("stops without waiting").isFalse();
        work.getFirst().run();
        assertThat(stopping.join(Duration.ofSeconds(5))).isTrue();
        assertThat(pending.snapshot().entries()).hasSize(1);
    }

    /** Runs the work on a worker thread and checks that the console alone has the result, once. */
    private void endsAfterTheStop(Runnable work) throws InterruptedException {
        var thrown = new AtomicReference<Throwable>();
        Thread.ofPlatform().uncaughtExceptionHandler((thread, failure) -> thrown.set(failure)).start(work).join();

        assertThat(thrown.get()).isNull();
        assertThat(pending.snapshot().entries()).hasSize(1);
        var lines = new ArrayList<String>();
        var console = (ConsoleCommandSenderMock) Bukkit.getConsoleSender();
        for (var line = console.nextComponentMessage(); line != null; line = console.nextComponentMessage()) {
            lines.add(PageProbe.plain(line));
        }
        assertThat(lines).filteredOn(line -> line.contains("/upm revoke")).hasSize(1);
        assertThat(probe.chat()).isNull();
    }

    @Test void anInstallationFromThePageThatEndsAfterTheStopIsReportedToTheConsole() throws Exception {
        new PluginInstallCommands().openMarket(player);
        probe.until(() -> probe.open() && !probe.screen().contains("Loading"));
        probe.click(moduleButton());
        probe.untilShows("[Install ");
        probe.read();
        var work = probe.holdWork();
        probe.click("Install " + StubCatalogue.VERSION);
        probe.ticks(15);
        assertThat(probe.screen()).contains("Downloading");
        var log = probe.disable();

        endsAfterTheStop(work.getFirst());
        assertThat(log).isEmpty();
    }

    @Test void anInstallationFromTheCommandThatEndsAfterTheStopIsReportedToTheConsole() throws Exception {
        probe.disable();

        endsAfterTheStop(() -> new PluginInstallCommands().installPlugin(player, StubCatalogue.MODULE));
        assertThat(Bukkit.getScheduler().getPendingTasks()).isEmpty();
    }

    @Test void aRefusedDownloadQueuesNothingAndOffersTheSameVersionAgain() throws Exception {
        openModule();
        catalogue.mode(StubCatalogue.Mode.BROKEN_STREAM);
        probe.click("Install " + StubCatalogue.VERSION);
        probe.untilShows("[Try again]");
        assertThat(pending.snapshot().entries()).isEmpty();

        catalogue.mode(StubCatalogue.Mode.NORMAL);
        int asked = catalogue.paths().size();
        probe.clickAgain("Try again");
        assertThat(catalogue.paths()).as("a double click does not try again").hasSize(asked);
        assertThat(probe.buttons()).contains("Try again");
        probe.read();
        probe.click("Try again");
        probe.untilShows("revoke");
        assertThat(pending.findByModule(StubCatalogue.MODULE).toVersion()).isEqualTo(StubCatalogue.VERSION);
    }
}
