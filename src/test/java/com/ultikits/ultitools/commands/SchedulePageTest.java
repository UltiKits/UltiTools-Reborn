package com.ultikits.ultitools.commands;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.google.gson.JsonObject;
import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.command.CommandMessageTestSupport;
import com.ultikits.ultitools.abstracts.command.CommandTestExtension;
import com.ultikits.ultitools.command.engine.CommandTestSupport;
import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.Layout;
import com.ultikits.ultitools.ui.Tone;
import com.ultikits.ultitools.utils.ScheduledTask;
import com.ultikits.ultitools.utils.ScheduledTask.LastRun;
import com.ultikits.ultitools.utils.ScheduledTasks;
import com.ultikits.ultitools.utils.TestHelper;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.function.IntFunction;
import java.util.stream.IntStream;
import org.bukkit.Bukkit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.command.ConsoleCommandSenderMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

/** The page of scheduled tasks as an operator without the resource pack uses it. */
@Timeout(30)
@ExtendWith({CommandTestExtension.class, TestHelper.UltiToolsStateExtension.class})
class SchedulePageTest {
    private static final long AT = Instant.parse("2026-06-01T05:00:00Z").toEpochMilli();
    private final ScheduledTasks tasks = mock(ScheduledTasks.class);
    private final CompletableFuture<Integer> stored = new CompletableFuture<>();
    private PlayerMock player;
    private PageProbe probe;

    @BeforeEach void setUp() {
        player = MockBukkit.mock().addPlayer();
        player.setOp(true);
        TestHelper.mockUltiToolsInstance(framework -> when(framework.getScheduledTasks()).thenReturn(tasks));
        probe = new PageProbe(player);
        when(tasks.disableAll()).thenReturn(stored);
        when(tasks.nextRuns(any())).thenAnswer(call ->
                call.getArgument(0, ScheduledTask.class).enabled() ? List.of(AT + 1000) : List.of());
    }

    @AfterEach void tearDown() {
        try { probe.close(); } finally { MockBukkit.unmock(); }
    }

    private static ScheduledTask task(String name, boolean enabled, LastRun last) {
        var definition = new JsonObject();
        definition.addProperty("name", name);
        definition.addProperty("enabled", enabled);
        return new ScheduledTask(definition, null, List.of(), 0, last, 0, 0);
    }

    private void hold(long revision, ScheduledTask... all) {
        when(tasks.snapshot()).thenReturn(new ScheduledTasks.State(revision, List.of(all)));
    }

    private void open() {
        CommandTestSupport.dispatch(new UltiToolsCommands(), player, null, "ul", new String[] {"schedule"});
        probe.ticks(1);
    }

    private void ask() {
        hold(3, task("Nightly", true, null), task("Cleanup", true, null), task("Old", false, null));
        open();
        probe.click("Disable all");
        probe.ticks(20);
    }

    private static List<String> console() {
        var lines = new ArrayList<String>();
        var console = (ConsoleCommandSenderMock) Bukkit.getConsoleSender();
        for (var line = console.nextComponentMessage(); line != null; line = console.nextComponentMessage()) {
            lines.add(PageProbe.plain(line));
        }
        return lines;
    }

    private static ScheduledTasks.Refusal refusal(String code) {
        ScheduledTasks.Refusal refusal = mock(ScheduledTasks.Refusal.class);
        when(refusal.code()).thenReturn(code);
        return refusal;
    }

    @Test void theListNamesEveryTaskAndItsPageHasTheRest() {
        hold(3, task("<red>Nightly", true, null),
                task("Cleanup", false, new LastRun(AT, "failed", "command_blocked", "Action 1:\n'stop' is <blocked>.")));
        open();
        assertThat(probe.screen()).isEqualTo("""
                Scheduled tasks
                Tasks: 2, enabled: 1
                [<red>Nightly]
                [Cleanup (disabled)]
                [Disable all]
                """);
        assertThat(PageProbe.plain(probe.button("<red>Nightly").tooltip())).contains("Next run: 2026-", "Last run: never");

        probe.click("Cleanup (disabled)");
        assertThat(probe.screen()).contains("none while the task is disabled", "failed (a command is on the blocklist), 2026-",
                "Action 1: 'stop' is <blocked>.", "web panel");
        assertThat(probe.buttons()).containsExactly("Back");
    }

    @Test void allTasksAreDisabledOnceAfterTheQuestion() {
        ask();
        assertThat(probe.screen()).contains("This disables 2 task(s).", "countdown to a restart is cancelled", "one by one in the web panel");
        assertThat(probe.button("Disable all").tone()).isEqualTo(Tone.DANGER);
        verify(tasks, never()).disableAll();

        var disable = probe.button("Disable all").role();
        probe.answer(disable, null);
        probe.answer(disable, null);
        verify(tasks).disableAll();
        stored.complete(2);
        probe.ticks(2);
        assertThat(probe.screen()).contains("Tasks disabled", "Disabled 2 scheduled task(s).");

        hold(4, task("Nightly", false, null));
        probe.click("Back to the list");
        assertThat(probe.buttons()).containsExactly("Nightly (disabled)");
        assertThat(probe.chat()).isNull();
    }

    @Test void aDoubleClickDoesNotAnswerTheQuestionItOpens() {
        hold(3, task("Nightly", true, null));
        open();
        probe.click("Disable all");
        probe.ticks(5);
        probe.click("Disable all");
        probe.ticks(5);
        probe.click("Disable all");
        verify(tasks, never()).disableAll();
        assertThat(probe.screen()).contains("Disable all scheduled tasks?");

        probe.click("Back");
        assertThat(probe.screen()).contains("[Nightly]");
        probe.click("Disable all");
        probe.click("Disable all");
        verify(tasks, never()).disableAll();
        probe.ticks(20);
        probe.click("Disable all");
        verify(tasks).disableAll();
    }

    @Test void tasksThatWereChangedMeanwhileAreShownAgainInsteadOfDisabled() {
        ask();
        hold(4, task("New", true, null));
        probe.click("Disable all");

        verify(tasks, never()).disableAll();
        assertThat(probe.screen()).contains("have changed since", "[New]");
    }

    @Test void aFormerOperatorDisablesNothing() {
        ask();
        player.setOp(false);
        probe.click("Disable all");
        probe.ticks(2);

        verify(tasks, never()).disableAll();
        assertThat(probe.open()).isFalse();
    }

    @Test void theResultGoesToTheConsoleIfThePlayerQuits() {
        ask();
        probe.click("Disable all");
        probe.runtime.disconnect(player);
        stored.complete(2);
        probe.ticks(2);

        assertThat(console()).singleElement().asString().contains("2");
    }

    @Test void theResultGoesToTheConsoleIfTheServerStops() {
        ask();
        probe.click("Disable all");
        when(UltiTools.getInstance().isEnabled()).thenReturn(false);
        stored.complete(2);

        assertThat(console()).singleElement().asString().contains("2");
    }

    @Test void aStopThatCouldNotBeSavedCanBeTriedAgain() {
        ask();
        probe.click("Disable all");
        hold(4, task("Nightly", false, null));
        stored.completeExceptionally(refusal("write_denied"));
        probe.ticks(2);
        assertThat(probe.screen()).contains("not disabled for good", "enabled again after the next restart");

        when(tasks.disableAll()).thenReturn(CompletableFuture.completedFuture(0));
        probe.ticks(5);
        probe.click("Try again");
        probe.ticks(5);
        assertThat(probe.screen()).as("a double click does not try again").contains("not disabled for good");
        probe.read();
        probe.click("Try again");
        probe.ticks(2);
        assertThat(probe.screen()).contains("Tasks disabled");
    }

    @Test void anEmptyListSaysWhereToCreateATask() {
        hold(0);
        open();
        assertThat(probe.screen()).contains("No scheduled tasks", "web panel").doesNotContain("Disable all");
    }

    @Test void anUnreadableFileIsNotShownAsAnEmptyList() {
        var unreadable = refusal("internal_error");
        when(tasks.snapshot()).thenThrow(unreadable);
        open();
        assertThat(probe.screen()).contains("Cannot show the scheduled tasks", "start-up log");
    }

    @Test void tasksWithTheSameNameAreBothListed() {
        hold(3, task("Nightly", true, null), task("Nightly", true, null));
        open();
        assertThat(probe.buttons()).containsExactly("Nightly", "Nightly", "Disable all");
    }

    @Test void aLongListHasPages() {
        hold(3, IntStream.rangeClosed(1, 6).mapToObj(i -> task("T" + i, true, null)).toArray(ScheduledTask[]::new));
        open();
        assertThat(probe.buttons()).containsExactly("T1", "T2", "T3", "T4", "T5", "Next", "Disable all");
        probe.click("Next");
        assertThat(probe.screen()).contains("Page 2 of 2");
        assertThat(probe.buttons()).containsExactly("T6", "Previous", "Disable all");
    }

    @ParameterizedTest
    @ValueSource(strings = {"en", "zh"})
    void theLongestTasksStayBelowTheSizeLimit(String language) {
        IntFunction<SchedulePage.Task> task = number -> new SchedulePage.Task(number, "任务W".repeat(21), true, Text.of(ScheduleKeys.NEXT, Arg.string("time", ScheduleAdmin.time(AT))),
                Text.of(ScheduleKeys.LAST, Arg.text("result", ScheduleAdmin.result(new LastRun(AT, "failed", "power_disabled", null)))),
                "详情W".repeat(166));
        var listing = new SchedulePage.Listing(IntStream.range(0, AdminPages.PAGE_SIZE).mapToObj(task).toList(), 2, 10, 50, 50, 1, true);
        try (var text = new CommandMessageTestSupport(language)) {
            for (var view : List.of(listing, new SchedulePage.Details(task.apply(0), 1, List.of(0)), new SchedulePage.Confirm(listing))) {
                assertThat(ModuleMarketViewsTest.sizeWarnings(text, (Layout<?>) ScheduleViews.draw(view), Locale.of(language))).isEmpty();
            }
        }
    }
}
