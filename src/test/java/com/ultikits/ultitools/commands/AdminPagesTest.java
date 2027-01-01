package com.ultikits.ultitools.commands;

import static org.assertj.core.api.Assertions.assertThat;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.command.CommandTestExtension;
import com.ultikits.ultitools.commands.AdminPages.Background;
import com.ultikits.ultitools.commands.AdminPages.Waiting;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.Choice;
import com.ultikits.ultitools.ui.UiPage;
import com.ultikits.ultitools.utils.TestHelper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.FieldSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.entity.PlayerMock;
import org.mockito.Mockito;

/** What every administration page does while it waits, whatever it shows. */
@Timeout(30)
@ExtendWith({CommandTestExtension.class, TestHelper.UltiToolsStateExtension.class})
class AdminPagesTest {
    /** The actions of every administration page. */
    private static final List<Class<?>> PAGES = List.of(ModuleMarketPage.Action.class, ModuleChangesPage.Action.class,
            ServerStatusPage.Action.class, SchedulePage.Action.class, OwedPage.Action.class);
    /** The actions that only show a page. */
    private static final Set<Class<?>> SHOWING = Set.of(
            ModuleMarketPage.Show.class, ModuleMarketPage.Load.class, ModuleMarketPage.Open.class, ModuleMarketPage.Leave.class,
            ModuleChangesPage.Show.class, ModuleChangesPage.OpenUpdates.class, ModuleChangesPage.OpenPending.class,
            ModuleChangesPage.OpenUninstall.class, ModuleChangesPage.ToMarket.class,
            ServerStatusPage.Show.class, ServerStatusPage.Load.class, ServerStatusPage.OpenCloud.class,
            ServerStatusPage.OpenMarket.class, ServerStatusPage.OpenPending.class,
            SchedulePage.Show.class, SchedulePage.Load.class, OwedPage.Show.class, OwedPage.Load.class);
    private static final Waiting WAITING = new Waiting(Text.plain("Title"), Text.plain("Please wait"));
    private final List<String> reports = new ArrayList<>();
    private final List<CommandSender> recipients = new ArrayList<>();
    private final List<LogRecord> log = new CopyOnWriteArrayList<>();
    private final Logger logger = Logger.getLogger(AdminPages.class.getName());
    private final Handler handler = new Handler() {
        @Override public void publish(LogRecord record) { log.add(record); }
        @Override public void flush() { /* Kept in memory. */ }
        @Override public void close() { /* No resources. */ }
    };
    private final CompletableFuture<String> work = new CompletableFuture<>();
    private Background<String> background;
    private int clicks;
    private PlayerMock player;
    private PageProbe probe;

    @BeforeEach void setUp() {
        player = MockBukkit.mock().addPlayer();
        player.setOp(true);
        TestHelper.mockUltiToolsInstance();
        probe = new PageProbe(player);
        logger.addHandler(handler);
    }

    @AfterEach void tearDown() {
        logger.removeHandler(handler);
        try { probe.close(); } finally { MockBukkit.unmock(); }
    }

    private UiPage<String, ?> page(String first) {
        return AdminPages.<String, String>guarded(player, first, state ->
                Choice.<String>builder(Text.plain("Page " + state)).option("go", Text.plain("Go")).build(),
                (state, answer, context) -> {
                    clicks++;
                    return AdminPages.next(player, context, WAITING, work, this::page, background);
                });
    }

    private void showPage() {
        page("one").show(probe.manager.frameworkUi(), player);
        probe.ticks(1);
    }

    private void inBackground() { background = new Background<>(Text.plain("Goes on"), (recipient, result) -> {
            recipients.add(recipient);
            reports.add(result);
        }); }

    @Test void thePageReplacesTheWaitingScreen() throws Exception {
        AdminPages.open(player, WAITING, () -> "one", "late", "busy", this::page);
        probe.untilShows("Page one");

        assertThat(probe.shown).hasSize(2);
    }

    @Test void aPlainWaitingScreenOffersNothingButToLeave() throws Exception {
        var gate = new CountDownLatch(1);
        AdminPages.open(player, WAITING, () -> await(gate), "late", "busy", this::page);
        probe.ticks(3);

        assertThat(probe.screen()).contains("Please wait");
        assertThat(probe.buttons()).containsExactly("Leave");
        gate.countDown();
        probe.untilShows("Page done");
    }

    @Test void anAnswerForAPlayerWhoLeftTheWaitingScreenIsDropped() throws Exception {
        var gate = new CountDownLatch(1);
        AdminPages.open(player, WAITING, () -> await(gate), "late", "busy", this::page);
        probe.ticks(3);
        probe.escape();
        gate.countDown();
        Thread.sleep(50);
        probe.ticks(5);

        assertThat(probe.shown).hasSize(1);
        assertThat(probe.chat()).isNull();
    }

    @Test void nothingHappensWithoutOperatorStatus() {
        showPage();
        player.setOp(false);
        probe.click("Go");
        probe.ticks(2);

        assertThat(clicks).isZero();
        assertThat(probe.open()).isFalse();
        assertThat(probe.chat()).isNotBlank();
    }

    @Test void operatorStatusIsCheckedAgainWhenTheWorkEnds() {
        showPage();
        probe.click("Go");
        probe.ticks(15);
        player.setOp(false);
        work.complete("two");
        probe.ticks(2);

        assertThat(probe.open()).isFalse();
        assertThat(probe.shown).hasSize(2);
        assertThat(probe.chat()).isNotBlank();
    }

    @Test void quickWorkShowsNoWaitingScreen() {
        showPage();
        probe.click("Go");
        work.complete("two");
        probe.ticks(30);

        assertThat(probe.screen()).startsWith("Page two");
        assertThat(probe.shown).hasSize(2);
    }

    @Test void slowWorkShowsTheWaitingScreenAndThenTheResult() {
        inBackground();
        showPage();
        probe.click("Go");
        probe.ticks(15);
        assertThat(probe.screen()).contains("Please wait");
        probe.ticks(20);
        assertThat(probe.shown).hasSize(2);

        work.complete("two");
        probe.ticks(2);

        assertThat(probe.screen()).startsWith("Page two");
        assertThat(reports).isEmpty();
        probe.ticks(200);
        assertThat(probe.screen()).startsWith("Page two");
        assertThat(probe.chat()).isNull();
    }

    @Test void workThatTakesTenSecondsGoesOnWithoutAScreenAndIsReportedOnce() {
        inBackground();
        showPage();
        probe.click("Go");
        probe.ticks(205);
        assertThat(probe.open()).isFalse();
        assertThat(probe.chat()).isEqualTo("Goes on");

        work.complete("two");
        probe.ticks(5);

        assertThat(reports).containsExactly("two");
        assertThat(probe.open()).isFalse();
    }

    @Test void leavingTheWaitingScreenStillReportsTheResult() {
        inBackground();
        showPage();
        probe.click("Go");
        probe.ticks(15);
        probe.escape();
        work.complete("two");
        probe.ticks(200);

        assertThat(reports).containsExactly("two");
        assertThat(probe.open()).isFalse();
        assertThat(probe.chat()).isNull();
    }

    @Test void aPlayerWhoQuitsWhileWaitingLeavesAReportAndNoScreen() {
        inBackground();
        showPage();
        probe.click("Go");
        probe.ticks(15);
        probe.runtime.disconnect(player);
        work.complete("two");
        probe.ticks(200);

        assertThat(reports).containsExactly("two");
        assertThat(probe.shown).hasSize(2);
        assertThat(probe.runtime.warnings()).isEmpty();
    }

    @Test void aPlayerWhoQuitsRightAfterTheClickLeavesAReportToo() {
        inBackground();
        showPage();
        probe.click("Go");
        probe.runtime.disconnect(player);
        work.complete("two");
        probe.ticks(200);

        assertThat(reports).containsExactly("two");
    }

    @Test void workThatFailsClosesTheWaitingScreenWithAMessage() {
        showPage();
        probe.click("Go");
        probe.ticks(15);
        work.completeExceptionally(new IllegalStateException("broken on purpose"));
        probe.ticks(2);

        assertThat(probe.open()).isFalse();
        assertThat(probe.chat()).isNotBlank().doesNotContain("broken on purpose");
    }

    /** Every way out of the page at every moment the work can end: the outcome is seen or told, and only once. */
    @ParameterizedTest
    @CsvSource({"ESCAPE, 0", "ESCAPE, 15", "ESCAPE, 205", "DEATH, 3", "DEATH, 15", "QUIT, 3", "QUIT, 15", "QUIT, 205",
        "DEOP, 3", "DEOP, 15", "DEOP, 205", "STAY, 3", "STAY, 13", "STAY, 14", "STAY, 15", "STAY, 198", "STAY, 199", "STAY, 205"})
    void theResultOfBackgroundWorkIsAlwaysReceivedOnce(String exit, int tick) {
        inBackground();
        showPage();
        probe.click("Go");
        probe.ticks(tick);
        leave(exit);
        work.complete("two");
        probe.ticks(30);

        boolean seen = probe.open() && probe.screen().startsWith("Page two");
        assertThat(reports).hasSize(seen ? 0 : 1);
        assertThat(seen).isEqualTo("STAY".equals(exit) && tick < 199);
        if (seen) {
            probe.ticks(200);
            assertThat(probe.chat()).as("nothing is still running").isNull();
        }
    }

    private void leave(String exit) {
        switch (exit) {
            case "ESCAPE" -> probe.escape();
            case "DEATH" -> player.setHealth(0);
            case "QUIT" -> probe.runtime.disconnect(player);
            case "DEOP" -> player.setOp(false);
            default -> { }
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {3, 15, 205})
    void aResultForAFormerOperatorGoesToTheConsole(int tick) {
        inBackground();
        showPage();
        probe.click("Go");
        probe.ticks(tick);
        player.setOp(false);
        work.complete("two");
        probe.ticks(5);

        assertThat(recipients).containsExactly(Bukkit.getConsoleSender());
        assertThat(probe.open()).isFalse();
    }

    @ParameterizedTest
    @ValueSource(ints = {3, 15, 205})
    void backgroundWorkThatFailsIsLoggedAndTold(int tick) {
        inBackground();
        showPage();
        probe.click("Go");
        probe.ticks(tick);
        if (tick == 205) {
            assertThat(probe.chat()).isEqualTo("Goes on");
        }
        work.completeExceptionally(new IllegalStateException("broken on purpose"));
        probe.ticks(5);

        assertThat(probe.open()).isFalse();
        assertThat(probe.chat()).isNotBlank().doesNotContain("broken on purpose");
        assertThat(probe.chat()).isNull();
        assertThat(log.size() + probe.runtime.warnings().size()).isOne();
    }

    @Test void backgroundWorkThatFailsAfterTheStopIsStillLogged() {
        inBackground();
        showPage();
        probe.click("Go");
        probe.ticks(15);
        Mockito.when(UltiTools.getInstance().isEnabled()).thenReturn(false);
        work.completeExceptionally(new IllegalStateException("broken on purpose"));

        assertThat(log).singleElement().satisfies(entry -> assertThat(entry.getThrown()).hasMessage("broken on purpose"));
        assertThat(probe.chat()).isNull();
    }

    @Test void aSecondClickOnTheSameScreenDoesNothing() {
        showPage();
        var go = probe.button("Go").role();
        probe.answer(go, null);
        probe.answer(go, null);

        assertThat(clicks).isOne();
    }

    /** An early click shows the screen again, but must not start the second again: an impatient player would never get through. */
    @Test void aDecisionClickedEveryFewTicksIsStillCarriedOut() {
        record Go() implements AdminPages.Decision { }
        AdminPages.<String, Go>guarded(player, "one", state ->
                Choice.<Go>builder(Text.plain("Page " + state)).option(new Go(), Text.plain("Go")).build(),
                (state, answer, context) -> {
                    clicks++;
                    return CompletableFuture.completedFuture(UiPage.next("two"));
                }).show(probe.manager.frameworkUi(), player);
        probe.ticks(1);
        probe.click("Go");
        assertThat(clicks).as("the first click is early").isZero();

        for (int i = 0; i < 10 && clicks == 0; i++) {
            probe.ticks(3);
            probe.click("Go");
        }
        probe.ticks(1);

        assertThat(clicks).isOne();
        assertThat(probe.screen()).startsWith("Page two");
    }

    /** A new page must be added to {@link #PAGES}, so that its actions are checked below. */
    @Test void everyAdministrationPageIsChecked() throws Exception {
        var found = new ArrayList<String>();
        try (var sources = Files.list(Path.of("src/main/java/com/ultikits/ultitools/commands"))) {
            for (var source : sources.filter(Files::isRegularFile).toList()) {
                if (Files.readString(source).contains("guarded(")) {
                    found.add(source.getFileName().toString());
                }
            }
        }
        found.remove("AdminPages.java");
        assertThat(PAGES).extracting(actions -> actions.getDeclaringClass().getSimpleName() + ".java")
                .containsExactlyInAnyOrderElementsOf(found);
    }

    /** An action that is not in {@link #SHOWING} must be a {@link AdminPages.Decision}. */
    @ParameterizedTest
    @FieldSource("PAGES")
    void everyActionThatDoesMoreThanShowAPageIsADecision(Class<?> actions) {
        assertThat(actions.getPermittedSubclasses()).isNotEmpty()
                .filteredOn(action -> !AdminPages.Decision.class.isAssignableFrom(action)).isSubsetOf(SHOWING);
    }

    @Test void stalledReadsAreLimitedAndEndWithTheLateAnswer() throws Exception {
        var gate = new CountDownLatch(1);
        var stalled = new ArrayList<CompletableFuture<String>>();
        try {
            for (int i = 0; i < 4; i++) {
                stalled.add(AdminPages.read(() -> await(gate), "late", "busy", Duration.ofMillis(50)));
            }
            assertThat(AdminPages.read(() -> "never runs", "late", "busy", Duration.ofSeconds(8))).isCompletedWithValue("busy");
            for (var read : stalled) {
                assertThat(read.get(5, TimeUnit.SECONDS)).isEqualTo("late");
            }
            assertThat(AdminPages.read(() -> "never runs", "late", "busy", Duration.ofSeconds(8)))
                    .as("a read that answered late still runs").isCompletedWithValue("busy");
        } finally {
            gate.countDown();
        }
        probe.until(() -> "runs".equals(AdminPages.read(() -> "runs", "late", "busy", Duration.ofSeconds(8)).join()));
        assertThat(stalled).allSatisfy(read -> assertThat(read).isCompletedWithValue("late"));
    }

    @Test void aFailedReadGivesItsPlaceBack() {
        for (int i = 0; i < 5; i++) {
            var read = AdminPages.read(() -> { throw new IllegalStateException("broken on purpose"); }, "late", "busy", Duration.ofSeconds(8));
            assertThat(read).failsWithin(5, TimeUnit.SECONDS);
        }
    }

    @Test void aStoppingServerDoesNotWaitForARead() {
        assertThat(AdminPages.read(() -> Thread.currentThread().isDaemon(), false, false, Duration.ofSeconds(8)).join()).isTrue();
    }

    private static String await(CountDownLatch gate) {
        try {
            gate.await();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
        return "done";
    }
}
