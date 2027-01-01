package com.ultikits.ultitools.commands;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.command.CommandRuntime;
import com.ultikits.ultitools.commands.AdminPages.Background;
import com.ultikits.ultitools.commands.AdminPages.Waiting;
import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.UiPage;
import com.ultikits.ultitools.utils.ScheduledTask;
import com.ultikits.ultitools.utils.ScheduledTasks;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.stream.IntStream;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

/** Shows an operator the scheduled tasks and disables all of them. The tasks are in memory, so nothing waits to be read. */
final class SchedulePage {

    /** One task as it was when the page was drawn. {@code number} tells tasks with the same name apart. */
    record Task(int number, String name, boolean enabled, Text next, Text last, @Nullable String message) {
        static Task of(ScheduledTasks tasks, List<ScheduledTask> all, int number) {
            var task = all.get(number);
            var next = tasks.nextRuns(task);
            var last = task.lastRun();
            return new Task(number, task.name(), task.enabled(), next.isEmpty() ? Text.of(ScheduleKeys.NEXT_NONE)
                    : Text.of(ScheduleKeys.NEXT, Arg.string("time", ScheduleAdmin.time(next.getFirst()))),
                    Text.of(ScheduleKeys.LAST, Arg.text("result", last == null ? Text.of(CoreCommandKeys.UL_SCHEDULE_NEVER)
                            : ScheduleAdmin.result(last))),
                    last == null || last.message() == null ? null : ModuleMarketPage.oneLine(last.message()));
        }
    }

    /** One screen. */
    sealed interface View { }
    /** {@code revision} changes with every change of a task, but not with a run. */
    record Listing(List<Task> tasks, int page, int pages, int total, int enabled, long revision, boolean changed) implements View { }
    record Details(Task task, int from, List<Integer> starts) implements View { }
    record Confirm(Listing from) implements View, AdminPages.Question { }
    /** {@code revision} is that of the tasks after the attempt. */
    record Result(Text message, boolean done, long revision) implements View { }
    record Unreadable() implements View { }

    /** What a click does. */
    sealed interface Action { }
    record Show(View view) implements Action { }
    record Load(int page) implements Action { }
    record DisableAll(long revision) implements Action, AdminPages.Decision { }

    void open(Player player) {
        page(player, load(1, false)).show(UltiTools.getInstance().getPluginManager().frameworkUi(), player);
    }

    private static UiPage<View, Action> page(Player player, View first) {
        return AdminPages.<View, Action>guarded(player, UiPage.of(first).view(ScheduleViews::draw),
                (view, action, context) -> act(player, action, context));
    }

    private static CompletionStage<Optional<View>> act(Player player, Action action, UiPage.Context context) {
        return switch (action) {
            case Show show -> CompletableFuture.completedFuture(UiPage.next(show.view()));
            case Load load -> CompletableFuture.completedFuture(UiPage.next(load(load.page(), false)));
            case DisableAll disable -> disableAll(player, disable, context);
        };
    }

    private static ScheduledTasks tasks() {
        return UltiTools.getInstance().getScheduledTasks();
    }

    private static View load(int page, boolean changed) {
        ScheduledTasks tasks = tasks();
        ScheduledTasks.State state;
        try {
            state = tasks.snapshot();
        } catch (ScheduledTasks.Refusal unreadable) {
            return new Unreadable();
        }
        var all = state.tasks();
        int pages = Math.max(1, Math.ceilDiv(all.size(), AdminPages.PAGE_SIZE));
        int shown = Math.min(page, pages);
        int first = (shown - 1) * AdminPages.PAGE_SIZE;
        return new Listing(IntStream.range(first, Math.min(all.size(), first + AdminPages.PAGE_SIZE)).mapToObj(number -> Task.of(tasks, all, number)).toList(),
                shown, pages, all.size(), (int) all.stream().filter(ScheduledTask::enabled).count(), state.revision(), changed);
    }

    /** Disables the tasks the operator has seen. After a change the operator sees the new list first. */
    private static CompletionStage<Optional<View>> disableAll(Player player, DisableAll action, UiPage.Context context) {
        ScheduledTasks tasks = tasks();
        if (tasks.snapshot().revision() != action.revision()) {
            return CompletableFuture.completedFuture(UiPage.next(load(1, true)));
        }
        // The tasks stop before this returns. Closing the tasks waits for the file, so a server that stops does too.
        CompletableFuture<View> work = tasks.disableAll().handle((count, failure) ->
                new Result(ScheduleAdmin.stopped(count, failure), failure == null, tasks.snapshot().revision()));
        return AdminPages.next(player, context, new Waiting(Text.of(ScheduleKeys.TITLE), Text.of(ScheduleKeys.SAVING)), work,
                view -> page(player, view), new Background<>(Text.of(ScheduleKeys.STILL_SAVING),
                        (recipient, view) -> CommandRuntime.messages().send(recipient, ((Result) view).message())));
    }
}
