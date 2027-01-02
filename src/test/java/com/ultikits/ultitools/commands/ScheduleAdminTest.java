package com.ultikits.ultitools.commands;

import static com.ultikits.ultitools.commands.CoreCommandMessageTestSupport.assertColour;
import static com.ultikits.ultitools.commands.CoreCommandMessageTestSupport.assertLines;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.google.gson.JsonObject;
import com.ultikits.ultitools.abstracts.command.CommandMessageTestSupport;
import com.ultikits.ultitools.utils.ScheduledTask;
import com.ultikits.ultitools.utils.ScheduledTask.LastRun;
import com.ultikits.ultitools.utils.ScheduledTasks;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.command.RemoteConsoleCommandSender;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InOrder;
import org.mockito.Mockito;

class ScheduleAdminTest {
    private static final long AT = Instant.parse("2026-06-01T05:00:00Z").toEpochMilli();
    private static final long NEXT = Instant.parse("2026-06-02T05:00:00Z").toEpochMilli();
    private final ScheduledTasks tasks = mock(ScheduledTasks.class);
    private final Player player = mock(Player.class);

    private static String time(long at) {
        return DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss z").format(Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()));
    }

    private static ScheduledTask task(String name, boolean enabled, LastRun lastRun) {
        JsonObject definition = new JsonObject();
        definition.addProperty("name", name);
        definition.addProperty("enabled", enabled);
        return new ScheduledTask(definition, null, List.of(), 0, lastRun, 0, 0);
    }

    private static ScheduledTasks.Refusal refusal(String code) {
        ScheduledTasks.Refusal refusal = mock(ScheduledTasks.Refusal.class);
        when(refusal.code()).thenReturn(code);
        return refusal;
    }

    private void hold(ScheduledTask... all) {
        when(tasks.snapshot()).thenReturn(new ScheduledTasks.State(3, List.of(all)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"en", "zh"})
    void theListShowsNameNextRunAndLastResult(String language) {
        ScheduledTask nightly = task("<red>Nightly", true, null);
        ScheduledTask failed = task("Clean up", true,
                new LastRun(AT, "failed", "command_blocked", "Action 1: 'stop' is <blocked>."));
        ScheduledTask off = task("Off", false, new LastRun(AT, "succeeded", null, null));
        hold(nightly, failed, off);
        when(tasks.nextRuns(nightly)).thenReturn(List.of(NEXT, NEXT + 1));
        when(tasks.nextRuns(failed)).thenReturn(List.of(NEXT));
        when(tasks.nextRuns(off)).thenReturn(List.of());
        try (var fixture = new CoreCommandMessageTestSupport(language)) {
            when(fixture.plugin.getScheduledTasks()).thenReturn(tasks);
            new UltiToolsCommands().listScheduledTasks(player);
            boolean chinese = "zh".equals(language);
            assertLines(player, chinese
                    ? new String[] {"<red>Nightly - 下次运行：" + time(NEXT) + " - 上次运行：从未运行",
                        "Clean up - 下次运行：" + time(NEXT) + " - 上次运行：失败（有命令在黑名单里），" + time(AT),
                        "    详情：Action 1: 'stop' is <blocked>.",
                        "Off - 下次运行：已停用 - 上次运行：成功，" + time(AT)}
                    : new String[] {"<red>Nightly - next run: " + time(NEXT) + " - last run: never",
                        "Clean up - next run: " + time(NEXT) + " - last run: failed (a command is on the blocklist), " + time(AT),
                        "    Details: Action 1: 'stop' is <blocked>.",
                        "Off - next run: disabled - last run: succeeded, " + time(AT)});
        }
    }

    @Test
    void anEmptyListAndAnUnreadableFileAreToldApart() {
        try (var fixture = new CoreCommandMessageTestSupport("en")) {
            when(fixture.plugin.getScheduledTasks()).thenReturn(tasks);
            hold();
            new UltiToolsCommands().listScheduledTasks(player);
            assertLines(player, "This server has no scheduled tasks.");
            clearInvocations(player);
            ScheduledTasks.Refusal unreadable = refusal("internal_error");
            when(tasks.snapshot()).thenThrow(unreadable);
            new UltiToolsCommands().listScheduledTasks(player);
            assertColour(assertLines(player, "The file with the scheduled tasks could not be read when the server "
                    + "started, so no task runs. See the start-up log.").getFirst(), NamedTextColor.RED);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"en", "zh"})
    void everyReasonOfTheContractHasAText(String language) {
        List<String> reasons = List.of("players_online", "commands_disabled", "power_disabled", "power_unsupported",
                "command_blocked", "still_running", "error", "cancelled");
        hold(reasons.stream().map(reason -> task(reason, false, new LastRun(AT, "skipped", reason, null)))
                .toArray(ScheduledTask[]::new));
        try (var fixture = new CoreCommandMessageTestSupport(language)) {
            when(fixture.plugin.getScheduledTasks()).thenReturn(tasks);
            new UltiToolsCommands().listScheduledTasks(player);
            assertThat(CoreCommandMessageTestSupport.components(player, reasons.size()))
                    .extracting(CommandMessageTestSupport::plain)
                    .allSatisfy(line -> assertThat(line).doesNotContain("ul.schedule", "<"))
                    .doesNotHaveDuplicates();
        }
    }

    @Test
    void disableAllStopsBeforeItRepliesAndSaysHowManyAndWhetherItWasStored() {
        try (var fixture = new CoreCommandMessageTestSupport("en"); var ignored = mockStatic(Bukkit.class)) {
            when(fixture.plugin.getScheduledTasks()).thenReturn(tasks);
            var stored = new CompletableFuture<Integer>();
            when(tasks.disableAll()).thenReturn(stored);
            new UltiToolsCommands().disableScheduledTasks(player);
            verify(tasks).disableAll();
            verify(player, never()).sendMessage(any(Component.class));
            stored.complete(2);
            assertLines(player, "Disabled 2 scheduled task(s). Countdowns to a restart are cancelled.");

            clearInvocations(player);
            ScheduledTasks.Refusal notStored = refusal("write_denied");
            CompletableFuture<Integer> failed = CompletableFuture.supplyAsync(() -> {
                throw notStored;
            }, Runnable::run);
            when(tasks.disableAll()).thenReturn(failed);
            new UltiToolsCommands().disableScheduledTasks(player);
            assertColour(assertLines(player, "The scheduled tasks are stopped, but this could not be saved: they are enabled "
                    + "again after the next restart. See the console for details.").getFirst(), NamedTextColor.RED);

            clearInvocations(player);
            ScheduledTasks.Refusal unreadable = refusal("internal_error");
            when(tasks.disableAll()).thenReturn(CompletableFuture.failedFuture(unreadable));
            new UltiToolsCommands().disableScheduledTasks(player);
            assertLines(player, "The file with the scheduled tasks could not be read when the server started, so no task "
                    + "runs. See the start-up log.");
        }
    }

    /** RCON closes its reply when the command returns; the stop itself must not wait for that detour. */
    @Test
    void aRemoteSenderIsAnsweredInTheConsoleAfterTheStop() {
        CommandSender remote = mock(RemoteConsoleCommandSender.class);
        ConsoleCommandSender console = mock(ConsoleCommandSender.class);
        when(tasks.disableAll()).thenReturn(CompletableFuture.completedFuture(1));
        try (var fixture = new CoreCommandMessageTestSupport("en"); var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(Bukkit::getConsoleSender).thenReturn(console);
            when(fixture.plugin.getScheduledTasks()).thenReturn(tasks);
            new UltiToolsCommands().disableScheduledTasks(remote);
            InOrder order = Mockito.inOrder(tasks, remote, console);
            order.verify(tasks).disableAll();
            order.verify(remote).sendMessage(any(Component.class));
            order.verify(console).sendMessage(any(Component.class));
            assertLines(remote, "Submitted the request. See the server console for the result.");
            assertLines(console, "Disabled 1 scheduled task(s). Countdowns to a restart are cancelled.");
        }
    }
}
