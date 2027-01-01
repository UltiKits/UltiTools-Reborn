package com.ultikits.ultitools.commands;

import static org.assertj.core.api.Assertions.assertThat;

import com.ultikits.ultitools.abstracts.command.CommandMessageTestSupport;
import com.ultikits.ultitools.commands.ModuleChangesPage.Pending;
import com.ultikits.ultitools.commands.ModuleChangesPage.Result;
import com.ultikits.ultitools.commands.ModuleChangesPage.Revoke;
import com.ultikits.ultitools.commands.ModuleChangesPage.Uninstall;
import com.ultikits.ultitools.commands.ModuleChangesPage.Update;
import com.ultikits.ultitools.commands.ModuleChangesPage.UpdateAll;
import com.ultikits.ultitools.commands.ModuleChangesPage.Updates;
import com.ultikits.ultitools.commands.ModuleChangesPage.View;
import com.ultikits.ultitools.entities.UpdateInfo;
import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.ui.Choice;
import com.ultikits.ultitools.ui.Layout;
import com.ultikits.ultitools.utils.ModuleContent;
import com.ultikits.ultitools.utils.ModuleContentKind;
import com.ultikits.ultitools.utils.ModuleFileTransactions.StartOutcome;
import com.ultikits.ultitools.utils.PendingChanges;
import com.ultikits.ultitools.utils.PendingChanges.Kind;
import com.ultikits.ultitools.utils.PendingChanges.PendingChange;
import com.ultikits.ultitools.utils.PendingChanges.State;
import com.ultikits.ultitools.utils.PluginInstallUtils.PendingReply;
import com.ultikits.ultitools.utils.UpmKeys;
import java.io.File;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockbukkit.mockbukkit.MockBukkit;

/** What the screens about module changes hold, and that the longest values fit into one packet. */
class ModuleChangesViewsTest {
    private static final String LONG_NAME = "模块W".repeat(42);
    private static final String LONG_VERSION = "10.20.30-WMWMWMWMWMWMWMWMWMWMW";
    private static final ModuleContent EVERY_KIND = new ModuleContent(Stream.concat(
            Stream.of("enchantment", "datapack", "tag", "unknown"), IntStream.range(4, ModuleContent.MAX_KINDS).mapToObj(i -> "kind" + i))
            .map(kind -> new ModuleContentKind(kind, null)).toList());
    private CommandMessageTestSupport text;

    @BeforeEach void setUp() {
        MockBukkit.mock();
        text = new CommandMessageTestSupport("en");
    }

    @AfterEach void tearDown() {
        text.close();
        MockBukkit.unmock();
    }

    private static PendingChange change(String id, String module, State state, ModuleContent content, String failure, List<String> files) {
        return new PendingChange(id, "r", Kind.UPDATE, module, LONG_VERSION, LONG_VERSION, files, 0L,
                new PendingChanges.Requester("player", "WWWWWWWWWWWWWWWW"), state, failure,
                new File("/srv/" + "long/".repeat(40) + "record.json"), content);
    }

    private static Pending pending(List<StartOutcome> outcomes, List<PendingChange> changes) {
        return new Pending(outcomes, new PendingChanges.Snapshot(changes, 7, 1), 1, PluginInstallCommands.line(ChangesKeys.CHANGED));
    }

    private static Update update(String module, PendingChange pending) {
        return new Update(module, "a.b", LONG_VERSION, LONG_VERSION, pending);
    }

    private List<String> sizeWarnings(View view, String language) {
        return ModuleMarketViewsTest.sizeWarnings(text, (Layout<?>) ModuleChangesViews.draw(view), Locale.of(language));
    }

    private List<Choice<?>> plain(View view) {
        return ModuleMarketViewsTest.plain(text, (Layout<?>) ModuleChangesViews.draw(view));
    }

    private List<String> buttons(View view) {
        return plain(view).stream().flatMap(page -> page.options().stream())
                .map(option -> CommandMessageTestSupport.plain(text.messages().render(option.label(), Locale.ENGLISH))).toList();
    }

    @ParameterizedTest
    @ValueSource(strings = {"en", "zh"})
    void theLargestUpdatePagesStayBelowTheSizeLimit(String language) {
        var framework = new UpdateInfo();
        framework.setCurrentVersion(LONG_VERSION);
        framework.setLatestVersion(LONG_VERSION);
        var modules = IntStream.range(0, 60).mapToObj(i -> update(i + LONG_NAME, null)).toList();
        var note = PluginInstallCommands.line(ChangesKeys.CHANGED);
        var view = new Updates(framework, modules, Collections.nCopies(60, LONG_NAME), 2, note);

        assertThat(sizeWarnings(view, language)).isEmpty();
        assertThat(sizeWarnings(new UpdateAll(modules, view), language)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"en", "zh"})
    void theLargestPendingPagesStayBelowTheSizeLimit(String language) {
        for (State state : State.values()) {
            var items = IntStream.range(0, 20).mapToObj(i -> change("id" + i, LONG_NAME, state, EVERY_KIND, "失败Wm ".repeat(200),
                    Collections.nCopies(20, LONG_NAME + ".jar"))).toList();
            assertThat(sizeWarnings(pending(List.of(), items), language)).as(state.name()).isEmpty();
        }
        var outcome = new StartOutcome(Kind.UPDATE, LONG_NAME, LONG_VERSION, LONG_VERSION, StartOutcome.Result.NEEDS_OPERATOR);
        assertThat(sizeWarnings(pending(Collections.nCopies(20, outcome), List.of()), language)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"en", "zh"})
    void theLargestQuestionAndResultStayBelowTheSizeLimit(String language) {
        assertThat(sizeWarnings(new Uninstall(LONG_NAME, LONG_NAME, LONG_VERSION, null, EVERY_KIND), language)).isEmpty();
        List<PendingReply> lines = Collections.nCopies(6, PluginInstallCommands.line(UpmKeys.REVOKE_FAILED,
                Arg.string("module", LONG_NAME), Arg.string("error", "W".repeat(200))));
        var outcomes = Collections.nCopies(60, new ModuleChangesPage.Outcome(true, lines));
        assertThat(sizeWarnings(new Result(outcomes, 2), language)).isEmpty();
    }

    @Test void twoModulesWithOneNameKeepTheirOwnUndo() {
        var first = change("one", "Same", State.PENDING, ModuleContent.NONE, null, List.of("a.jar"));
        var second = change("two", "Same", State.PENDING, ModuleContent.NONE, null, List.of("b.jar"));

        assertThat(plain(pending(List.of(), List.of(first, second))).getFirst().options()).extracting(option -> (Object) option.value())
                .contains(new Revoke(first, 1), new Revoke(second, 1));
    }

    @ParameterizedTest
    @EnumSource(State.class)
    void onlyAChangeThatCanBeUndoneOffersIt(State state) {
        var change = change("id", "Demo", state, ModuleContent.NONE, "why", List.of());

        assertThat(buttons(pending(List.of(), List.of(change))).contains("Undo: Demo")).isEqualTo(change.revocable());
    }

    @Test void everyChangeIsOnOnePage() {
        var changes = IntStream.range(0, 12).mapToObj(i -> change("id" + i, "M" + i, State.PENDING, ModuleContent.NONE, null, List.of())).toList();
        var outcome = new StartOutcome(Kind.INSTALL, "Old", null, "1", StartOutcome.Result.APPLIED);
        var seen = IntStream.rangeClosed(1, 5).boxed().flatMap(page -> buttons(new Pending(List.of(outcome),
                new PendingChanges.Snapshot(changes, 0, 1), page, null)).stream()).filter(label -> label.startsWith("Undo")).toList();

        assertThat(seen).containsExactlyElementsOf(changes.stream().map(change -> "Undo: " + change.module()).toList());
    }

    @Test void updatingAllLeavesOutWhatWaitsAlready() {
        var waiting = change("id", "Waits", State.PENDING, ModuleContent.NONE, null, List.of());
        var view = new Updates(null, List.of(update("A", null), update("B", null), update("Waits", waiting)), List.of(), 1, null);

        assertThat(buttons(view)).contains("Update all (2)").noneMatch(label -> label.contains("Waits"));
    }
}
