package com.ultikits.ultitools.commands;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.command.CommandMessageTestSupport;
import com.ultikits.ultitools.abstracts.command.CommandTestExtension;
import com.ultikits.ultitools.command.engine.CommandTestSupport;
import com.ultikits.ultitools.commands.OwedPage.Confirm;
import com.ultikits.ultitools.commands.OwedPage.Details;
import com.ultikits.ultitools.commands.OwedPage.Item;
import com.ultikits.ultitools.commands.OwedPage.Listing;
import com.ultikits.ultitools.exceptions.CommitOutcomeUnknownException;
import com.ultikits.ultitools.manager.OwedItemFixture;
import com.ultikits.ultitools.manager.OwedItemManager;
import com.ultikits.ultitools.manager.OwedItemManager.Unfinished;
import com.ultikits.ultitools.ui.Layout;
import com.ultikits.ultitools.ui.Tone;
import com.ultikits.ultitools.utils.TestHelper;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CountDownLatch;
import java.util.function.IntFunction;
import java.util.stream.IntStream;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.command.ConsoleCommandSenderMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

/** The page of owed items with the real record manager and a real table. The operator is also the player who is owed. */
@Timeout(60)
@ExtendWith({CommandTestExtension.class, TestHelper.UltiToolsStateExtension.class})
class OwedPageTest {
    private static final long STARTED = Instant.parse("2026-06-01T05:00:00Z").toEpochMilli();
    @TempDir private Path folder;
    private PlayerMock player;
    private PageProbe probe;
    private OwedItemFixture owed;

    @BeforeEach void setUp() {
        player = MockBukkit.mock().addPlayer("Alice");
        player.setOp(true);
        TestHelper.mockUltiToolsInstance();
        probe = new PageProbe(player);
        owed = new OwedItemFixture(folder, probe.runtime.scheduler());
        use(owed.manager);
    }

    @AfterEach void tearDown() {
        try { owed.close(); } finally {
            try { probe.close(); } finally { MockBukkit.unmock(); }
        }
    }

    private void use(OwedItemManager manager) { when(probe.manager.getOwedItems()).thenReturn(manager); }

    private String crash(int diamonds, String reason) {
        return owed.crashedDelivery(player.getUniqueId(), reason, List.of(new ItemStack(Material.DIAMOND, diamonds)), STARTED);
    }

    private void open() throws InterruptedException {
        CommandTestSupport.dispatch(new UltiToolsCommands(), player, null, "ul", new String[] {"owed"});
        probe.until(() -> probe.open() && !probe.screen().contains("Loading"));
    }

    /** Opens the last question before the decision. */
    private void ask(String decision) throws InterruptedException {
        open();
        probe.click("Alice");
        probe.click(decision);
        assertThat(probe.buttons()).containsExactly(decision, "Back");
        probe.ticks(20);
    }

    private int diamonds() {
        return Arrays.stream(player.getInventory().getStorageContents()).filter(item -> item != null && item.getType() == Material.DIAMOND)
                .mapToInt(ItemStack::getAmount).sum();
    }

    /** Gives a second delivery every chance to happen. */
    private void settle() throws InterruptedException { settle(20); }

    private void settle(int ticks) throws InterruptedException {
        for (int i = 0; i < ticks; i++) {
            owed.manager.unfinished().toCompletableFuture().join();
            probe.ticks(1);
            Thread.sleep(2);
        }
    }

    private static List<String> console() {
        var lines = new ArrayList<String>();
        var console = (ConsoleCommandSenderMock) Bukkit.getConsoleSender();
        for (var line = console.nextComponentMessage(); line != null; line = console.nextComponentMessage()) {
            lines.add(PageProbe.plain(line));
        }
        return lines;
    }

    private static Unfinished entry(String items, String reason, boolean running) {
        return new Unfinished("id-1", "12345678", new UUID(0, 7), "module:Shop", reason, items, "survival", Instant.ofEpochMilli(STARTED), running);
    }

    @Test void theListLeadsToTheRecordAndTheRiskBeforeAnythingHappens() throws Exception {
        String id = crash(5, "prize\nof the day");
        open();
        assertThat(probe.screen()).isEqualTo("""
                Owed items
                Deliveries with an unknown result: 1
                [Alice]
                """);
        assertThat(PageProbe.plain(probe.button("Alice").tooltip())).contains("5x minecraft:diamond", "Started 2026-");

        probe.click("Alice");
        assertThat(probe.screen()).contains("Alice (" + player.getUniqueId() + ")", "5x minecraft:diamond", "From: module:Shop",
                "Reason: prize of the day", "Started: 2026-", "Server: survival (host:25565)", "Record: " + id, "no result was stored");
        assertThat(probe.buttons()).containsExactly("Back", "Write off", "Deliver again");

        probe.click("Deliver again");
        assertThat(probe.screen()).contains("Alice: 5x minecraft:diamond", "a second time", "survival (host:25565)");
        assertThat(probe.button("Deliver again").tone()).isEqualTo(Tone.DANGER);
        probe.click("Back");
        probe.click("Write off");
        assertThat(probe.screen()).contains("never get them", "cannot be undone");
        assertThat(probe.button("Write off").tone()).isEqualTo(Tone.DANGER);
        assertThat(owed.state(id)).isEqualTo("DELIVERING");
    }

    @Test void itemsAreDeliveredAgainOnce() throws Exception {
        String id = crash(5, "prize");
        ask("Deliver again");
        var decide = probe.button("Deliver again").role();
        probe.answer(decide, null);
        probe.answer(decide, null);
        probe.untilShows("Decision saved");
        assertThat(probe.screen()).contains("owed again");
        probe.until(() -> "DELIVERED".equals(owed.state(id)));
        settle();

        assertThat(diamonds()).isEqualTo(5);
        probe.click("Back to the list");
        probe.untilShows("Nothing to decide");
    }

    @ParameterizedTest
    @ValueSource(strings = {"Write off", "Deliver again"})
    void aDoubleClickDoesNotAnswerTheQuestionItOpens(String decision) throws Exception {
        String id = crash(5, "prize");
        open();
        probe.click("Alice");
        probe.click(decision);
        probe.ticks(5);
        probe.click(decision);
        probe.ticks(5);
        probe.click(decision);
        settle(5);

        assertThat(owed.state(id)).isEqualTo("DELIVERING");
        assertThat(probe.buttons()).containsExactly(decision, "Back");
        assertThat(probe.chat()).isNull();

        probe.ticks(20);
        probe.click(decision);
        probe.untilShows("Decision saved");
    }

    @Test void itemsThatAreWrittenOffAreNotDelivered() throws Exception {
        String id = crash(5, "prize");
        ask("Write off");
        probe.click("Write off");
        probe.untilShows("written off");
        settle();

        assertThat(owed.state(id)).isEqualTo("VOIDED");
        assertThat(diamonds()).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"Deliver again", "Write off"})
    void anOldPageDoesNotDecideAboutALaterAttempt(String decision) throws Exception {
        String id = crash(5, "prize");
        ask(decision);
        owed.attemptAgain(id);
        probe.click(decision);
        probe.untilShows("has changed since");
        settle();

        assertThat(owed.state(id)).isEqualTo("DELIVERING");
        assertThat(diamonds()).isZero();
        assertThat(probe.buttons()).as("the present list").containsExactly("Alice");
    }

    @Test void aRecordThatAnotherOperatorDecidedStaysAsDecided() throws Exception {
        String id = crash(5, "prize");
        ask("Deliver again");
        var record = owed.manager.unfinished().toCompletableFuture().join().getFirst();
        assertThat(owed.manager.resolve(id, record.code(), false, "Bob").toCompletableFuture().join()).isTrue();
        probe.click("Deliver again");
        probe.untilShows("has changed since");
        settle();

        assertThat(owed.state(id)).isEqualTo("VOIDED");
        assertThat(diamonds()).isZero();
        assertThat(probe.screen()).contains("Nothing to decide");
    }

    /** The page and seven other operators decide at the same moment, all about the attempt they have seen. */
    @RepeatedTest(5) void manyDecisionsAtOnceDeliverOnce() throws Exception {
        String id = crash(5, "prize");
        ask("Deliver again");
        String code = owed.manager.unfinished().toCompletableFuture().join().getFirst().code();
        var start = new CountDownLatch(1);
        var others = IntStream.range(0, 7).mapToObj(i -> CompletableFuture.supplyAsync(() -> {
            try { start.await(); } catch (InterruptedException stopped) { Thread.currentThread().interrupt(); }
            return owed.manager.resolve(id, code, true, "Operator " + i).toCompletableFuture().join();
        }, Thread::startVirtualThread)).toList();
        start.countDown();
        probe.click("Deliver again");
        probe.until(() -> probe.open() && (probe.screen().contains("Decision saved") || probe.screen().contains("has changed since")));
        long won = others.stream().filter(CompletableFuture::join).count();
        probe.until(() -> "DELIVERED".equals(owed.state(id)));
        settle();

        assertThat(won + (probe.screen().contains("Decision saved") ? 1 : 0)).isOne();
        assertThat(diamonds()).isEqualTo(5);
    }

    @Test void aFormerOperatorDecidesNothing() throws Exception {
        String id = crash(5, "prize");
        ask("Deliver again");
        player.setOp(false);
        probe.click("Deliver again");
        settle();

        assertThat(probe.open()).isFalse();
        assertThat(owed.state(id)).isEqualTo("DELIVERING");
        assertThat(diamonds()).isZero();
    }

    @Test void aDecisionIsReportedToTheConsoleIfThePlayerQuits() throws Exception {
        String id = crash(5, "prize");
        ask("Write off");
        probe.click("Write off");
        probe.runtime.disconnect(player);
        settle();

        assertThat(owed.state(id)).isEqualTo("VOIDED");
        assertThat(console()).filteredOn(line -> line.contains(id)).hasSize(1);
    }

    @Test void aStoppingServerStoresTheDecisionAndTellsTheConsole() throws Exception {
        String id = crash(5, "prize");
        ask("Write off");
        var release = owed.holdStorage();
        probe.click("Write off");
        assertThat(owed.state(id)).isEqualTo("DELIVERING");
        when(UltiTools.getInstance().isEnabled()).thenReturn(false);
        release.run();
        owed.stop();

        assertThat(owed.state(id)).isEqualTo("VOIDED");
        assertThat(console()).filteredOn(line -> line.contains(id)).hasSize(1);
        probe.ticks(20);
        assertThat(console()).as("reported again").isEmpty();
    }

    @Test void aDeliveryThatIsStillRunningHereCannotBeDecided() throws Exception {
        var manager = mock(OwedItemManager.class);
        when(manager.unfinished()).thenReturn(CompletableFuture.completedFuture(List.of(entry("5x a", "prize", true))));
        use(manager);
        open();
        probe.click(probe.buttons().getFirst());

        assertThat(probe.screen()).contains("still handing out these items");
        assertThat(probe.buttons()).containsExactly("Back");
    }

    @Test void recordsThatCannotBeReadCanBeTriedAgain() throws Exception {
        var manager = mock(OwedItemManager.class);
        when(manager.unfinished()).thenReturn(CompletableFuture.failedFuture(new IllegalStateException("broken on purpose")));
        use(manager);
        open();
        assertThat(probe.screen()).contains("Cannot show the owed items", "could not be read").doesNotContain("broken on purpose");

        use(owed.manager);
        probe.click("Try again");
        probe.untilShows("Nothing to decide");
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void aDecisionThatFailsSaysWhetherItMayHaveTakenEffect(boolean unknown) throws Exception {
        var manager = mock(OwedItemManager.class);
        when(manager.unfinished()).thenReturn(CompletableFuture.completedFuture(List.of(entry("5x a", "prize", false))));
        when(manager.resolve(any(), any(), anyBoolean(), any())).thenReturn(CompletableFuture.failedFuture(new CompletionException(
                unknown ? new CommitOutcomeUnknownException("lost on purpose", null) : new IllegalStateException("broken on purpose"))));
        use(manager);
        open();
        probe.click(probe.buttons().getFirst());
        probe.click("Write off");
        probe.ticks(20);
        probe.click("Write off");
        probe.untilShows("Back to the list");

        assertThat(probe.screen()).contains(unknown ? "may have taken effect" : "nothing was done").doesNotContain("on purpose");
    }

    @Test void aLongListHasPages() throws Exception {
        for (int i = 0; i < 6; i++) { crash(i + 1, "prize " + i); }
        open();
        assertThat(probe.screen()).contains("Page 1 of 2");
        assertThat(probe.buttons()).hasSize(6).endsWith("Next");
        probe.click("Next");
        probe.untilShows("Page 2 of 2");
        assertThat(probe.buttons()).containsExactly("Alice", "Previous");
    }

    /** The longest values that fit into the table, except that the items are cut. */
    @ParameterizedTest
    @ValueSource(strings = {"en", "zh"})
    void theLongestRecordsStayBelowTheSizeLimit(String language) {
        String items = "64x minecraft:waxed_weathered_cut_copper_stairs"
                + ", 64x minecraft:waxed_weathered_cut_copper_stairs".repeat(20_000);
        IntFunction<Unfinished> entry = number -> new Unfinished("00000000-0000-4000-8000-00000000000" + number, "12345678", UUID.randomUUID(), "module:" + "模W".repeat(124),
                "原W".repeat(127), items, "服W".repeat(127), Instant.ofEpochMilli(STARTED), false);
        Item item = assertTimeoutPreemptively(Duration.ofSeconds(5), () -> Item.of(entry.apply(0)));
        assertThat(item.items()).hasSize(5_001).endsWith("…");

        var details = new Details(item, 1, List.of(0));
        try (var text = new CommandMessageTestSupport(language)) {
            for (var view : List.of(new Listing(IntStream.range(0, AdminPages.PAGE_SIZE).mapToObj(entry).map(Item::of).toList(), 2, 3, Integer.MAX_VALUE, item),
                    details, new Confirm(details, true), new Confirm(details, false))) {
                assertThat(ModuleMarketViewsTest.sizeWarnings(text, (Layout<?>) OwedViews.draw(view), Locale.of(language))).isEmpty();
            }
        }
    }
}
