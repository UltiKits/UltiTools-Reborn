package com.ultikits.ultitools.commands;

import static com.ultikits.ultitools.commands.CoreCommandKeys.*;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.command.CommandRuntime;
import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.text.MessageKey;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.utils.ScheduledTask;
import com.ultikits.ultitools.utils.ScheduledTask.LastRun;
import com.ultikits.ultitools.utils.ScheduledTasks;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import org.bukkit.command.CommandSender;

/** {@code /ul schedule}: shows the tasks this server runs on a schedule, and turns all of them off at once. */
final class ScheduleAdmin {
    /** The outcomes and reasons of the panel contract, as an operator reads them. */
    private static final Map<String, MessageKey> WORDS = Map.ofEntries(
            Map.entry("succeeded", UL_SCHEDULE_OUTCOME_SUCCEEDED),
            Map.entry("skipped", UL_SCHEDULE_OUTCOME_SKIPPED),
            Map.entry("failed", UL_SCHEDULE_OUTCOME_FAILED),
            Map.entry("players_online", UL_SCHEDULE_REASON_PLAYERS_ONLINE),
            Map.entry("commands_disabled", UL_SCHEDULE_REASON_COMMANDS_DISABLED),
            Map.entry("power_disabled", UL_SCHEDULE_REASON_POWER_DISABLED),
            Map.entry("power_unsupported", UL_SCHEDULE_REASON_POWER_UNSUPPORTED),
            Map.entry("command_blocked", UL_SCHEDULE_REASON_COMMAND_BLOCKED),
            Map.entry("still_running", UL_SCHEDULE_REASON_STILL_RUNNING),
            Map.entry("error", UL_SCHEDULE_REASON_ERROR),
            Map.entry("cancelled", UL_SCHEDULE_REASON_CANCELLED));

    void list(CommandSender sender) {
        ScheduledTasks tasks = UltiTools.getInstance().getScheduledTasks();
        List<ScheduledTask> all;
        try {
            all = tasks.snapshot().tasks();
        } catch (ScheduledTasks.Refusal unreadable) {
            send(sender, UL_SCHEDULE_UNREADABLE);
            return;
        }
        if (all.isEmpty()) {
            send(sender, UL_SCHEDULE_NONE);
        }
        for (ScheduledTask task : all) {
            List<Long> next = tasks.nextRuns(task);
            LastRun last = task.lastRun();
            send(sender, UL_SCHEDULE_ENTRY, Arg.string("name", task.name()),
                    next.isEmpty() ? Arg.text("next", Text.of(UL_SCHEDULE_DISABLED)) : Arg.string("next", time(next.getFirst())),
                    Arg.text("last", last == null ? Text.of(UL_SCHEDULE_NEVER) : result(last)));
            if (last != null && last.message() != null) {
                send(sender, UL_SCHEDULE_DETAIL, Arg.string("message", last.message()));
            }
        }
    }

    void disableAll(CommandSender requester) {
        // First: nothing about the reply may delay or prevent the stop.
        CompletableFuture<Integer> stored = UltiTools.getInstance().getScheduledTasks().disableAll();
        CommandSender sender = OwedItemsAdmin.recipient(requester);
        stored.whenComplete((count, failure) -> CommandRuntime.messages().send(sender, stopped(count, failure)));
    }

    /** What an operator reads after all tasks were disabled, or why that is not certain to last. */
    static Text stopped(Integer count, Throwable failure) {
        if (failure == null) {
            return Text.of(UL_SCHEDULE_ALL_DISABLED, Arg.number("count", count));
        }
        Throwable cause = failure.getCause() == null ? failure : failure.getCause();
        boolean notStored = cause instanceof ScheduledTasks.Refusal refusal && "write_denied".equals(refusal.code());
        return Text.of(notStored ? UL_SCHEDULE_NOT_STORED : UL_SCHEDULE_UNREADABLE);
    }

    static Text result(LastRun last) {
        Arg outcome = Arg.text("outcome", Text.of(WORDS.get(last.outcome())));
        Arg time = Arg.string("time", time(last.at()));
        return last.reason() == null ? Text.of(UL_SCHEDULE_RESULT, outcome, time)
                : Text.of(UL_SCHEDULE_RESULT_REASON, outcome, Arg.text("reason", Text.of(WORDS.get(last.reason()))), time);
    }

    static String time(long at) {
        return OwedItemsAdmin.TIME.format(Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()));
    }

    private static void send(CommandSender sender, MessageKey key, Arg... arguments) {
        CommandRuntime.messages().send(sender, key, arguments);
    }
}
