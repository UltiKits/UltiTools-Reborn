package com.ultikits.ultitools.utils;

import static com.ultikits.ultitools.utils.ScheduledTaskTest.DAILY;
import static com.ultikits.ultitools.utils.ScheduledTaskTest.command;
import static com.ultikits.ultitools.utils.ScheduledTaskTest.task;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

import com.google.gson.JsonArray;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.ultikits.ultitools.abstracts.command.CommandMessageTestSupport;
import com.ultikits.ultitools.contract.ContractSchemas;
import com.ultikits.ultitools.entities.Capability;
import com.ultikits.ultitools.manager.CommandExecutionManager;
import com.ultikits.ultitools.manager.RemoteActionLog;
import com.ultikits.ultitools.text.internal.FrameworkMessages;
import com.ultikits.ultitools.utils.ScheduledTask.LastRun;
import com.ultikits.ultitools.websocket.SensitiveCommandRegistry;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;
import org.mockito.MockedStatic;

/**
 * Scheduled tasks against real commands and a real file. The wall clock, the countdown clock and the server thread are
 * under the test's control; the task thread is the production one.
 */
@Timeout(10)
@ExtendWith(TestHelper.UltiToolsStateExtension.class)
class ScheduledTasksTest {
    private static final String ANNOUNCE = "{\"kind\":\"announce\",\"text\":\"<red>Good night\"}";
    private static final String FIVE = DAILY.formatted("05:00");

    @TempDir
    private Path directory;
    private Path file;
    private Path script;
    private final AtomicLong nanos = new AtomicLong();
    private final TestClock clock = new TestClock();
    private final Queue<Runnable> serverThread = new ConcurrentLinkedQueue<>();
    private final List<String> done = Collections.synchronizedList(new ArrayList<>());
    private final List<RemoteActionLog.Entry> audit = Collections.synchronizedList(new ArrayList<>());
    private final List<LogRecord> logged = Collections.synchronizedList(new ArrayList<>());
    private final YamlConfiguration config = new YamlConfiguration();
    private final SensitiveCommandRegistry sensitive = new SensitiveCommandRegistry();
    private final Handler logs = new Handler() {
        @Override
        public void publish(LogRecord record) {
            logged.add(record);
        }

        @Override
        public void flush() {
            // Nothing is buffered.
        }

        @Override
        public void close() {
            // Nothing is held open.
        }
    };
    private ServerMock server;
    private CommandMessageTestSupport messages;
    private AutoCloseable messageScope;
    private CommandExecutionManager commands;
    private ScheduledTasks tasks;
    /** While set, the server thread takes no work, as when Bukkit's scheduler is not available. */
    private volatile boolean serverUnavailable;
    private MockedStatic<OwnerOnlyAtomicFile> fullDisk;

    private static final class TestClock extends Clock {
        private volatile Instant now = Instant.parse("2026-06-01T04:59:00Z");

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    @BeforeEach
    void setUp() throws IOException {
        MockBukkitHelper.ensureCleanState();
        server = MockBukkit.mock(spy(new ServerMock()));
        doAnswer(invocation -> {
            Consumer<? super Component> feedback = invocation.getArgument(0);
            CommandSender sender = mock(CommandSender.class);
            doAnswer(message -> {
                feedback.accept(message.getArgument(0));
                return null;
            }).when(sender).sendMessage(any(Component.class));
            return sender;
        }).when(server).createCommandSender(any());
        config.set(Capability.COMMANDS.getConfigPath(), true);
        config.set(Capability.POWER_ACTIONS.getConfigPath(), true);
        messages = new CommandMessageTestSupport("en");
        messageScope = FrameworkMessages.overrideForTests(messages.messages(), Locale.ENGLISH);
        RemoteActionLog actionLog = mock(RemoteActionLog.class);
        doAnswer(call -> audit.add(call.getArgument(0))).when(actionLog).record(any());
        TestHelper.mockUltiToolsInstance(plugin -> {
            when(plugin.getConfig()).thenReturn(config);
            when(plugin.getRemoteActionLog()).thenReturn(actionLog);
            when(plugin.getSensitiveCommandRegistry()).thenReturn(sensitive);
        });
        commands = new CommandExecutionManager();
        file = directory.resolve("state/schedule.json");
        script = Files.writeString(directory.resolve("start.sh"), "");
        Logger.getLogger(ScheduledTasks.class.getName()).addHandler(logs);
        register("first", (sender, args) -> done.add("first " + String.join(" ", args)));
        register("second", (sender, args) -> done.add("second"));
        tasks = open();
    }

    @AfterEach
    void tearDown() throws Exception {
        tasks.close();
        Logger.getLogger(ScheduledTasks.class.getName()).removeHandler(logs);
        messageScope.close();
        messages.close();
        MockBukkitHelper.safeUnmock();
    }

    private ScheduledTasks open() {
        return new ScheduledTasks(file, clock, nanos::get, this::toServerThread, commands,
                new BukkitPowerExecutor(directory.toFile(), () -> "start.sh", () -> done.add("STOP"), this::restarted),
                audit::add);
    }

    private void toServerThread(Runnable work) {
        if (serverUnavailable) {
            throw new IllegalStateException("no scheduler");
        }
        serverThread.add(work);
    }

    /** What the restart finds on disk is what the next start will read. */
    private void restarted() {
        try {
            done.add("RESTART, stored: " + (Files.isRegularFile(file) ? Files.readString(file).contains("\"succeeded\"") : "no file"));
        } catch (IOException failure) {
            throw new IllegalStateException(failure);
        }
    }

    private void register(String name, BiConsumer<CommandSender, String[]> body, String... aliases) {
        register(name, true, body, aliases);
    }

    private void register(String name, boolean accepted, BiConsumer<CommandSender, String[]> body, String... aliases) {
        Command command = new Command(name, "", "", List.of(aliases)) {
            @Override
            public boolean execute(CommandSender sender, String label, String[] args) {
                body.accept(sender, args);
                return accepted;
            }
        };
        server.getCommandMap().register("test", command);
    }

    private static String restart(int warnMinutes) {
        return "{\"kind\":\"restart\",\"warnMinutes\":" + warnMinutes + "}";
    }

    private String add(JsonObject task) {
        return tasks.save(tasks.snapshot().revision(), task).join().id();
    }

    private JsonObject definition(String id) {
        return current(id).toDefinition();
    }

    private ScheduledTask current(String id) {
        return tasks.snapshot().tasks().stream().filter(task -> task.id().equals(id)).findFirst().orElseThrow();
    }

    private void set(String id, String key, Object value) {
        JsonObject task = definition(id);
        task.add(key, JsonParser.parseString(value.toString()));
        tasks.save(tasks.snapshot().revision(), task).join();
    }

    private void waitForTaskThread() {
        tasks.submit(() -> null).join();
    }

    /** Lets both threads finish everything they handed each other. */
    private void settle() {
        waitForTaskThread();
        for (Runnable next = serverThread.poll(); next != null; next = serverThread.poll()) {
            next.run();
            waitForTaskThread();
        }
    }

    private void tickOnly() {
        tasks.submit(() -> {
            tasks.tick();
            return null;
        }).join();
    }

    private void at(String time) {
        clock.now = Instant.parse(time.contains("T") ? time : "2026-06-01T" + time + "Z");
        tickOnly();
        settle();
    }

    private void countDown(Duration step) {
        nanos.addAndGet(step.toNanos());
        tickOnly();
        settle();
    }

    private void assertLast(String id, String outcome, String reason) {
        LastRun last = current(id).lastRun();
        assertThat(last).isNotNull();
        assertThat(last.outcome()).isEqualTo(outcome);
        assertThat(last.reason()).isEqualTo(reason);
    }

    private static void assertRefused(CompletableFuture<?> answer, String code, String detail) {
        assertThatThrownBy(answer::join).isInstanceOf(CompletionException.class)
                .cause().isInstanceOfSatisfying(ScheduledTasks.Refusal.class, refusal -> {
                    assertThat(refusal.code()).isEqualTo(code);
                    assertThat(refusal.detail()).isEqualTo(detail);
                });
    }

    private List<String> warnings() {
        return logged.stream().filter(one -> one.getLevel().intValue() >= Level.WARNING.intValue())
                .map(LogRecord::getMessage).toList();
    }

    // ---- when a task runs ----

    @Test
    void aDueTaskRunsItsActionsOnceInOrderAndStoresTheResult() throws IOException {
        PlayerMock player = server.addPlayer();
        String id = add(task(FIVE, command("/first a"), ANNOUNCE, command("second")));
        at("04:59:59.999");
        assertThat(done).isEmpty();

        at("05:00:00.400");
        at("05:00:01.400");
        at("05:00:59");

        assertThat(done).containsExactly("first a", "second");
        assertThat(player.nextMessage()).isEqualTo("<red>Good night");
        assertThat(current(id).lastRun())
                .isEqualTo(new LastRun(Instant.parse("2026-06-01T05:00:00Z").toEpochMilli(), "succeeded", null, null));
        assertThat(tasks.snapshot().revision()).as("a run does not change the revision").isEqualTo(1);
        assertThat(Files.readString(file)).contains("\"succeeded\"");
        assertThat(Files.getPosixFilePermissions(file)).hasSize(2);

        at("2026-06-02T05:00:00Z");
        assertThat(done).containsExactly("first a", "second", "first a", "second");
    }

    @Test
    void aTaskRunsUpToSixtySecondsLateAndIsMissedAfterThat() {
        String id = add(task(FIVE, command("first")));
        at("05:01:00");
        assertThat(done).hasSize(1);

        at("2026-06-02T05:01:00.001Z");
        assertThat(done).hasSize(1);
        assertThat(current(id).lastRun().at()).isEqualTo(Instant.parse("2026-06-01T05:00:00Z").toEpochMilli());
        assertThat(logged).extracting(LogRecord::getMessage).filteredOn(line -> line.contains("2026-06-02T05:00:00Z")).hasSize(1);
        at("2026-06-03T05:00:00Z");
        assertThat(done).hasSize(2);
    }

    @Test
    void aTaskIsAlsoMissedWhenTheServerThreadWasBlockedForLonger() {
        String id = add(task(FIVE, command("first")));
        clock.now = Instant.parse("2026-06-01T05:00:00Z");
        tickOnly();
        clock.now = Instant.parse("2026-06-01T05:01:00.001Z");
        settle();
        assertThat(done).isEmpty();
        assertThat(current(id).lastRun()).isNull();
        at("2026-06-02T05:00:00Z");
        assertThat(done).as("the missed run does not block the next one").hasSize(1);
    }

    @Test
    void settingTheClockBackDoesNotRunTheSameMomentAgain() {
        add(task(FIVE, command("first")));
        at("05:00:00");
        at("04:50:00");
        at("05:00:00");
        at("05:00:30");
        assertThat(done).hasSize(1);

        at("04:50:00");
        tasks.close();
        tasks = open();
        at("05:00:00");
        assertThat(done).as("not after a restart either").hasSize(1);
        at("2026-06-02T05:00:00Z");
        assertThat(done).hasSize(2);
    }

    @Test
    void aMomentThatOnlyPassedByAWrongClockStillRuns() {
        add(task(FIVE, command("first")));
        at("06:00:00");
        assertThat(done).isEmpty();
        at("04:58:00");
        at("05:00:00");
        assertThat(done).hasSize(1);
    }

    @Test
    void runsMissedWhileTheServerWasStoppedAreNotMadeUp() {
        String id = add(task(FIVE, command("first")));
        tasks.close();
        clock.now = Instant.parse("2026-06-01T05:00:10Z");
        tasks = open();
        at("05:00:11");
        assertThat(done).isEmpty();
        assertThat(tasks.nextRuns(current(id)).getFirst()).isEqualTo(Instant.parse("2026-06-02T05:00:00Z").toEpochMilli());
    }

    @ParameterizedTest
    @ValueSource(strings = {"name", "when", "enabled", "delete"})
    void aChangeInTheSecondATaskIsDueDoesNotLoseThatRun(String change) {
        String id = add(task(FIVE, command("first")));
        add(task(FIVE, command("second")));
        clock.now = Instant.parse("2026-06-01T05:00:00.300Z");
        switch (change) {
            case "name" -> set(id, "name", "\"Renamed\"");
            case "when" -> set(id, "when", DAILY.formatted("06:00"));
            case "enabled" -> set(id, "enabled", false);
            default -> tasks.delete(tasks.snapshot().revision(), id).join();
        }
        at("05:00:00.500");
        at("05:00:01.500");

        if ("name".equals(change) || "when".equals(change)) {
            assertThat(done).containsExactlyInAnyOrder("first ", "second");
            assertLast(id, "succeeded", null);
            assertThat(tasks.nextRuns(current(id)).getFirst()).isEqualTo(Instant.parse(
                    "name".equals(change) ? "2026-06-02T05:00:00Z" : "2026-06-01T06:00:00Z").toEpochMilli());
        } else {
            assertThat(done).as("a task that was turned off in time does not run").containsExactly("second");
        }
    }

    @Test
    void anIntervalKeepsItsRhythmAcrossARestartAndStartsAgainWhenEnabledOrChanged() {
        String id = add(task("{\"kind\":\"interval\",\"minutes\":10}", command("first")));
        at("05:03:00");
        tasks.close();
        tasks = open();
        assertThat(tasks.nextRuns(current(id)).getFirst()).isEqualTo(Instant.parse("2026-06-01T05:09:00Z").toEpochMilli());

        set(id, "name", "\"Renamed\"");
        assertThat(tasks.nextRuns(current(id)).getFirst()).isEqualTo(Instant.parse("2026-06-01T05:09:00Z").toEpochMilli());
        set(id, "when", "{\"kind\":\"interval\",\"minutes\":20}");
        assertThat(tasks.nextRuns(current(id)).getFirst()).isEqualTo(Instant.parse("2026-06-01T05:23:00Z").toEpochMilli());
        set(id, "enabled", false);
        assertThat(tasks.nextRuns(current(id))).isEmpty();
        at("05:04:00");
        set(id, "enabled", true);
        assertThat(tasks.nextRuns(current(id)).getFirst()).isEqualTo(Instant.parse("2026-06-01T05:24:00Z").toEpochMilli());
    }

    @Test
    void aDisabledTaskDoesNotRun() {
        JsonObject task = task(FIVE, command("first"));
        task.addProperty("enabled", false);
        add(task);
        at("05:00:00");
        assertThat(done).isEmpty();
    }

    // ---- the checks before a run ----

    @ParameterizedTest
    @ValueSource(strings = {"commands_disabled", "command_blocked", "power_disabled", "power_unsupported", "players_online"})
    void aRunThatFailsACheckDoesNothingAtAll(String reason) throws IOException {
        JsonObject definition = task(FIVE, command("first"), ANNOUNCE, command("second"), restart(0));
        definition.addProperty("onlyWhenEmpty", true);
        String id = add(definition);
        switch (reason) {
            case "commands_disabled" -> config.set(Capability.COMMANDS.getConfigPath(), false);
            // An alias on the blocklist also blocks the command's other names, as for command.execute.
            case "command_blocked" -> {
                register("third", (sender, args) -> done.add("third"), "aliasofthird");
                set(id, "actions", "[" + command("first") + "," + command("third") + "]");
                commands.setBlockedCommands(Set.of("aliasofthird"));
            }
            case "power_disabled" -> config.set(Capability.POWER_ACTIONS.getConfigPath(), false);
            case "power_unsupported" -> Files.delete(script);
            default -> server.addPlayer();
        }
        at("05:00:00");

        assertThat(done).isEmpty();
        assertLast(id, "skipped", reason);
        assertThat(audit).singleElement().satisfies(entry -> {
            assertThat(entry.getAction()).isEqualTo("schedule.run");
            assertThat(entry.getVerdict()).isEqualTo(RemoteActionLog.Verdict.DENIED);
            assertThat(entry.getReason()).contains(reason);
        });

        assertThat(manualRun(id)).isEqualTo(reason);
        assertThat(done).isEmpty();
    }

    private String manualRun(String id) {
        CompletableFuture<String> started = tasks.run(id);
        settle();
        return started.join();
    }

    @Test
    void theSwitchesOnlyMatterToTasksThatUseThem() {
        config.set(Capability.COMMANDS.getConfigPath(), false);
        config.set(Capability.POWER_ACTIONS.getConfigPath(), false);
        String id = add(task(FIVE, ANNOUNCE));
        server.addPlayer();
        at("05:00:00");
        assertLast(id, "succeeded", null);
    }

    @Test
    void anActionThatFailsStopsTheRunBeforeTheRestart() {
        register("broken", (sender, args) -> {
            throw new IllegalStateException("no database");
        });
        String id = add(task(FIVE, command("first"), command("broken"), command("second"), restart(0)));
        at("05:00:00");
        countDown(Duration.ofSeconds(1));
        assertThat(done).containsExactly("first ");
        assertLast(id, "failed", "error");
        assertThat(current(id).lastRun().message()).startsWith("Action 2");
        assertThat(manualRun(id)).as("the task is not left running").isNull();
    }

    @Test
    void aCommandBlockedWhileTheTaskRunsStopsIt() {
        register("tighten", (sender, args) -> commands.setBlockedCommands(Set.of("second")));
        String id = add(task(FIVE, command("tighten"), command("second")));
        at("05:00:00");
        assertThat(done).isEmpty();
        assertLast(id, "failed", "command_blocked");
    }

    @Test
    void commandsRunAsPanelCommandsAndANestedRefusalIsOnlyOutput() {
        register("wrapper", (sender, args) -> {
            done.add("panel " + CommandExecutionManager.isPanelDispatch());
            done.add("refused " + CommandExecutionManager.refusePanelCommand(sender, "ulticloud login"));
        });
        String id = add(task(FIVE, command("wrapper"), command("second")));
        at("05:00:00");
        assertThat(done).containsExactly("panel true", "refused true", "second");
        assertLast(id, "succeeded", null);
        assertThat(audit).filteredOn(entry -> entry.getVerdict() == RemoteActionLog.Verdict.DENIED)
                .singleElement().extracting(RemoteActionLog.Entry::getActor).isEqualTo("schedule:Nightly restart");
    }

    @Test
    void theActionLogNamesTheTaskAndKeepsCommandTextToTheCommandsOwnEntry() {
        sensitive.register("secretcmd");
        register("secretcmd", (sender, args) -> {
            throw new IllegalStateException("bad argument hunter2");
        });
        String id = add(task(FIVE, command("first marker77"), command("secretcmd hunter2")));
        at("05:00:00");

        assertThat(audit).extracting(RemoteActionLog.Entry::getAction)
                .containsExactly("execute_command", "execute_command", "schedule.run");
        assertThat(audit.get(0).getActor()).isEqualTo("schedule:Nightly restart");
        assertThat(audit.get(0).getTarget()).isEqualTo("first marker77");
        assertThat(audit.get(2).getTarget()).contains("Nightly restart", id).doesNotContain("marker77");
        assertThat(audit).allSatisfy(entry -> assertThat(entry.getTarget() + entry.getReason()).doesNotContain("hunter2"));
        assertThat(current(id).lastRun().message()).doesNotContain("hunter2");
        assertThat(logged).allSatisfy(line -> assertThat(line.getMessage()).doesNotContain("hunter2", "marker77"));
    }

    @Test
    void aRefusedCommandThatPrintsItsSecretDoesNotGetItIntoTheResult() {
        sensitive.register("secretcmd");
        register("secretcmd", false, (sender, args) -> sender.sendMessage(Component.text("Unknown: " + args[0])));
        String id = add(task(FIVE, command("secretcmd hunter2")));
        at("05:00:00");
        assertLast(id, "failed", "error");
        assertThat(current(id).lastRun().message()).isEqualTo("Action 1 failed.");
        assertThat(logged).allSatisfy(line -> assertThat(line.getMessage()).doesNotContain("hunter2"));
    }

    @Test
    void outputWithHalfACharacterCanStillBeStored() throws IOException {
        register("half", (sender, args) -> {
            throw new IllegalStateException("cut \uD83D");
        });
        String id = add(task(FIVE, command("half")));
        at("05:00:00");
        assertThat(Files.readString(file)).contains("cut ?");
        tasks.close();
        tasks = open();
        assertLast(id, "failed", "error");
    }

    // ---- the restart ----

    @Test
    void aRestartWarnsCountsDownAndStoresItsResultFirst() {
        PlayerMock player = server.addPlayer();
        String id = add(task(FIVE, command("first"), restart(5)));
        at("05:00:00");
        assertThat(done).containsExactly("first ");
        assertThat(player.nextMessage()).contains("5 minutes");
        assertThat(current(id).lastRun()).isNull();
        for (int second = 1; second < 300; second++) {
            countDown(Duration.ofSeconds(1));
        }
        assertThat(done).containsExactly("first ");
        for (String expected : List.of("3 minutes", "2 minutes", "1 minute", "30 seconds", "10 seconds")) {
            assertThat(player.nextMessage()).contains(expected);
        }
        assertThat(player.nextMessage()).isNull();

        countDown(Duration.ofSeconds(1));
        assertThat(done).containsExactly("first ", "RESTART, stored: true");
        assertThat(audit.getLast().getVerdict()).isEqualTo(RemoteActionLog.Verdict.ALLOWED);
        countDown(Duration.ofSeconds(5));
        assertThat(done).hasSize(2);

        // The restart stops the server from inside the restart call; that must not rewrite the result.
        tasks.close();
        tasks = open();
        assertLast(id, "succeeded", null);
        at("05:00:40");
        assertThat(done).hasSize(2);
    }

    @Test
    void aRestartWithoutWarningStartsAtOnce() {
        add(task(FIVE, restart(0)));
        at("05:00:00");
        assertThat(done).containsExactly("RESTART, stored: true");
    }

    @Test
    void theServerIsNotRestartedWhenTheResultCannotBeStored() throws IOException {
        String id = add(task(FIVE, restart(1)));
        at("05:00:00");
        breakFile();
        countDown(Duration.ofMinutes(1));
        assertThat(done).isEmpty();
        assertLast(id, "failed", "error");
        assertThat(current(id).lastRun().message()).contains("not restarted", ".ultikits/schedule.json");
        assertThat(warnings()).as("the operator is told why there was no restart").anyMatch(line ->
                line.contains("Nightly restart (" + id + ")") && line.contains(current(id).lastRun().message()));
        assertThat(manualRun(id)).isNull();
    }

    /** Above the size of the write buffers the disk fails while Gson is writing, not at the flush after it. */
    @Test
    void aRestartOnAFullDiskIsNotReportedAsDoneWhenTheFileIsLarge() {
        String id = add(task(FIVE, restart(1)));
        addLargeTasks();
        at("05:00:00");
        fillDisk();
        countDown(Duration.ofMinutes(1));
        assertThat(done).isEmpty();
        assertLast(id, "failed", "error");
        assertThat(current(id).lastRun().message()).contains("not restarted", ".ultikits/schedule.json");

        freeDisk();
        assertThat(manualRun(id)).as("the task does not count as running").isNull();
        countDown(Duration.ofMinutes(1));
        assertThat(done).containsExactly("RESTART, stored: true");
    }

    @Test
    void disableAllOnAFullDiskIsNotReportedAsStoredWhenTheFileIsLarge() {
        addLargeTasks();
        fillDisk();
        String id = tasks.snapshot().tasks().getFirst().id();
        assertRefused(tasks.save(6, task(FIVE, ANNOUNCE)), "write_denied", null);
        assertRefused(tasks.delete(6, id), "write_denied", null);
        assertRefused(tasks.disableAll(), "write_denied", null);
        assertRefused(tasks.disableAll(), "write_denied", null);

        freeDisk();
        assertThat(tasks.disableAll().join()).as("none was still enabled").isZero();
        tasks.close();
        tasks = open();
        assertThat(tasks.snapshot().tasks()).as("the last answer was true after a restart too")
                .hasSize(6).noneMatch(ScheduledTask::enabled);
    }

    private void addLargeTasks() {
        String text = "{\"kind\":\"announce\",\"text\":\"" + "x".repeat(1000) + "\"}";
        for (int i = 0; i < 6; i++) {
            add(task(DAILY.formatted("12:00"), text, text, text, text));
        }
    }

    /** Static mocks belong to one thread, so this one is made and closed on the task thread. */
    private void fillDisk() {
        tasks.submit(() -> {
            fullDisk = mockStatic(OwnerOnlyAtomicFile.class, call -> {
                try (Writer out = new BufferedWriter(new FullDisk())) {
                    call.<OwnerOnlyAtomicFile.WriterBody>getArgument(2).writeTo(out);
                }
                return null;
            });
            return null;
        }).join();
    }

    private void freeDisk() {
        tasks.submit(() -> {
            fullDisk.close();
            return null;
        }).join();
    }

    private static final class FullDisk extends Writer {
        @Override
        public void write(char[] buffer, int offset, int length) throws IOException {
            throw new IOException("No space left on device");
        }

        @Override
        public void flush() {
            // Nothing is buffered.
        }

        @Override
        public void close() {
            // Nothing is held open.
        }
    }

    @Test
    void aRunThatCannotReachTheServerThreadDoesNotCountAsRunningForEver() {
        String id = add(task(FIVE, restart(1)));
        serverUnavailable = true;
        at("05:00:00");
        assertThatThrownBy(() -> tasks.run(id).join()).as("the manual run is answered").isInstanceOf(CompletionException.class);
        serverUnavailable = false;
        assertThat(manualRun(id)).isNull();

        serverUnavailable = true;
        countDown(Duration.ofMinutes(1));
        serverUnavailable = false;
        assertThat(done).isEmpty();
        assertLast(id, "failed", "error");
        assertThat(manualRun(id)).isNull();
    }

    /** A directory that is not empty cannot be replaced by a file, so every write fails. */
    private void breakFile() throws IOException {
        Files.delete(file);
        Files.createDirectories(file.resolve("in-the-way"));
    }

    private void repairFile() throws IOException {
        Files.delete(file.resolve("in-the-way"));
        Files.delete(file);
    }

    @ParameterizedTest
    @ValueSource(strings = {"disable all", "disable", "delete", "no restart", "power switch", "script"})
    void aRestartIsCheckedAgainWhenTheCountdownEnds(String change) throws IOException {
        PlayerMock player = server.addPlayer();
        String id = add(task(FIVE, restart(10)));
        at("05:00:00");
        player.nextMessage();
        switch (change) {
            case "disable all" -> tasks.disableAll().join();
            case "disable" -> {
                set(id, "enabled", false);
                set(id, "enabled", true);
            }
            case "delete" -> tasks.delete(tasks.snapshot().revision(), id).join();
            case "no restart" -> set(id, "actions", "[" + ANNOUNCE + "]");
            case "power switch" -> config.set(Capability.POWER_ACTIONS.getConfigPath(), false);
            default -> Files.delete(script);
        }
        String reason = switch (change) {
            case "power switch" -> "power_disabled";
            case "script" -> "power_unsupported";
            default -> "cancelled";
        };
        if ("cancelled".equals(reason)) {
            countDown(Duration.ofSeconds(1));
            assertThat(player.nextMessage()).as("the players learn it at once").contains("cancelled");
        }
        countDown(Duration.ofMinutes(10));
        countDown(Duration.ofMinutes(10));
        assertThat(done).isEmpty();
        if ("delete".equals(change)) {
            assertThat(warnings()).anyMatch(line -> line.contains("Nightly restart") && line.contains("cancelled"));
        } else {
            assertLast(id, "failed", reason);
        }
    }

    @Test
    void changingAnythingElseDoesNotStopTheRestart() {
        String id = add(task(FIVE, restart(1)));
        at("05:00:00");
        set(id, "name", "\"Renamed\"");
        set(id, "actions", "[" + restart(30) + "]");
        countDown(Duration.ofMinutes(1));
        assertThat(done).hasSize(1);
        assertLast(id, "succeeded", null);
    }

    @Test
    void aManualRunOfADisabledTaskIsNotCancelledBecauseItIsDisabled() {
        JsonObject definition = task(FIVE, restart(1));
        definition.addProperty("enabled", false);
        String id = add(definition);
        assertThat(manualRun(id)).isNull();
        set(id, "name", "\"Renamed\"");
        countDown(Duration.ofMinutes(1));
        assertThat(done).hasSize(1);
    }

    @Test
    void disableAllAlsoStopsAManualRestartOfADisabledTask() {
        JsonObject definition = task(FIVE, restart(1));
        definition.addProperty("enabled", false);
        String id = add(definition);
        manualRun(id);
        tasks.disableAll().join();
        countDown(Duration.ofMinutes(1));
        assertThat(done).isEmpty();
        assertLast(id, "failed", "cancelled");
    }

    // ---- disable all against the other threads ----

    @Test
    void disableAllStopsATaskThatIsAlreadyOnItsWayToTheServerThread() {
        String id = add(task(FIVE, command("first")));
        clock.now = Instant.parse("2026-06-01T05:00:00Z");
        tickOnly();
        tasks.disableAll().join();
        settle();
        assertThat(done).isEmpty();
        assertThat(current(id).enabled()).isFalse();
        assertThat(tasks.snapshot().revision()).isEqualTo(2);
    }

    @Test
    void disableAllWinsEvenWhileTheTaskThreadIsStuck() {
        add(task(FIVE, command("first")));
        CountDownLatch disk = new CountDownLatch(1);
        clock.now = Instant.parse("2026-06-01T05:00:00Z");
        tasks.submit(() -> {
            awaitQuietly(disk);
            tasks.tick();
            return null;
        });
        CompletableFuture<Integer> disabled = tasks.disableAll();
        assertThat(disabled).isNotDone();
        disk.countDown();
        assertThat(disabled.join()).isEqualTo(1);
        settle();
        assertThat(done).isEmpty();
    }

    private static void awaitQuietly(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    @Test
    void disableAllBetweenTheStoredResultAndTheRestartStillStopsIt() {
        String id = add(task(FIVE, restart(1)));
        at("05:00:00");
        nanos.addAndGet(Duration.ofMinutes(1).toNanos());
        tickOnly();
        assertLast(id, "succeeded", null);
        CountDownLatch disk = new CountDownLatch(1);
        tasks.submit(() -> {
            awaitQuietly(disk);
            return null;
        });
        CompletableFuture<Integer> disabled = tasks.disableAll();
        serverThread.remove().run();
        assertThat(done).isEmpty();
        disk.countDown();
        disabled.join();
        settle();
        assertLast(id, "failed", "cancelled");
    }

    @Test
    void disableAllWorksForThisStartWhenItCannotBeStored() throws IOException {
        String id = add(task(FIVE, command("first"), restart(1)));
        at("05:00:00");
        breakFile();
        assertRefused(tasks.disableAll(), "write_denied", null);
        countDown(Duration.ofMinutes(1));
        at("2026-06-02T05:00:00Z");
        assertThat(done).containsExactly("first ");
        assertThat(current(id).enabled()).isFalse();

        repairFile();
        assertThat(tasks.disableAll().join()).isZero();
        tasks.close();
        tasks = open();
        assertThat(current(id).enabled()).as("the second attempt stored it").isFalse();
    }

    @Test
    void disableAllChangesTheRevisionOnceAndKeepsTheTasks() {
        add(task(FIVE, command("first")));
        String second = add(task(FIVE, ANNOUNCE));
        assertThat(tasks.disableAll().join()).isEqualTo(2);
        assertThat(tasks.snapshot().revision()).isEqualTo(3);
        assertThat(tasks.snapshot().tasks()).hasSize(2).noneMatch(ScheduledTask::enabled);
        assertThat(tasks.disableAll().join()).isZero();
        assertThat(tasks.snapshot().revision()).isEqualTo(3);
        set(second, "enabled", true);
        at("05:00:00");
        assertLast(second, "succeeded", null);
    }

    // ---- runs that overlap, manual runs ----

    @Test
    void aTaskThatIsStillCountingDownSkipsItsNextRun() {
        String id = add(task("{\"kind\":\"interval\",\"minutes\":5}", restart(30)));
        at("05:04:00");
        at("05:09:00");
        assertLast(id, "skipped", "still_running");
        assertThat(current(id).lastRun().at()).isEqualTo(Instant.parse("2026-06-01T05:09:00Z").toEpochMilli());
        LastRun before = current(id).lastRun();
        assertThat(manualRun(id)).isEqualTo("still_running");
        assertThat(current(id).lastRun()).isEqualTo(before);
        countDown(Duration.ofMinutes(30));
        assertThat(done).hasSize(1);
    }

    @Test
    void aManualRunAnswersWhenItStartsAndLeavesLastRunAloneWhenItDoesNot() {
        JsonObject definition = task(FIVE, command("first"));
        definition.addProperty("enabled", false);
        String id = add(definition);
        assertThat(manualRun(id)).isNull();
        assertThat(done).hasSize(1);
        LastRun last = current(id).lastRun();
        assertThat(last.at()).isEqualTo(clock.millis());

        config.set(Capability.COMMANDS.getConfigPath(), false);
        assertThat(manualRun(id)).isEqualTo("commands_disabled");
        assertThat(current(id).lastRun()).isEqualTo(last);
        assertRefused(tasks.run("0b9f3c1e-8a55-4d2e-9d63-0c8d8f4d1c11"), "schedule_not_found", null);
    }

    // ---- saving and deleting ----

    @Test
    void aSaveNeedsTheCurrentRevisionAndAKnownTask() {
        String id = add(task(FIVE, ANNOUNCE));
        JsonObject changed = definition(id);
        changed.addProperty("name", "Other");
        assertRefused(tasks.save(0, changed), "schedule_changed", null);
        assertRefused(tasks.delete(0, id), "schedule_changed", null);
        assertThat(current(id).name()).isEqualTo("Nightly restart");
        changed.addProperty("id", "0b9f3c1e-8a55-4d2e-9d63-0c8d8f4d1c11");
        assertRefused(tasks.save(1, changed), "schedule_not_found", null);
        assertRefused(tasks.delete(1, "0b9f3c1e-8a55-4d2e-9d63-0c8d8f4d1c11"), "schedule_not_found", null);
        JsonObject invalid = task(FIVE, restart(0), ANNOUNCE);
        assertRefused(tasks.save(0, invalid), "invalid_message", null);
        assertThat(tasks.delete(1, id).join()).isEqualTo(2);
        assertThat(tasks.snapshot().tasks()).isEmpty();
    }

    @Test
    void theFiftyFirstTaskIsRefused() {
        for (int i = 0; i < 50; i++) {
            add(task(FIVE, ANNOUNCE));
        }
        assertRefused(tasks.save(50, task(FIVE, ANNOUNCE)), "schedule_limit", null);
        set(tasks.snapshot().tasks().getFirst().id(), "name", "\"Still editable\"");
        assertThat(tasks.snapshot().tasks()).hasSize(50).first().extracting(ScheduledTask::name).isEqualTo("Still editable");
    }

    @Test
    void savingChecksTheSwitchesAndTheBlocklistUnlessTheTaskIsDisabled() {
        JsonObject both = task(FIVE, command("test:stop now"), restart(0));
        assertRefused(tasks.save(0, both), "command_blocked", "stop");
        assertRefused(tasks.save(0, task(FIVE, command("ulticloud login"))), "command_blocked", "ulticloud");
        config.set(Capability.COMMANDS.getConfigPath(), false);
        assertRefused(tasks.save(0, both), "disabled_by_config", "ultipanel.capabilities.commands");
        config.set(Capability.POWER_ACTIONS.getConfigPath(), false);
        assertRefused(tasks.save(0, task(FIVE, restart(0))), "disabled_by_config", "ultipanel.capabilities.power-actions");
        both.addProperty("enabled", false);
        String id = add(both);
        JsonObject enabled = definition(id);
        enabled.addProperty("enabled", true);
        assertRefused(tasks.save(1, enabled), "disabled_by_config", "ultipanel.capabilities.commands");
    }

    @Test
    void aSaveThatCannotBeWrittenChangesNothing() throws IOException {
        String id = add(task(FIVE, command("first")));
        breakFile();
        JsonObject disabled = definition(id);
        disabled.addProperty("enabled", false);
        assertRefused(tasks.save(1, disabled), "write_denied", null);
        assertRefused(tasks.delete(1, id), "write_denied", null);
        assertThat(tasks.snapshot().revision()).isEqualTo(1);
        at("05:00:00");
        assertThat(done).hasSize(1);
    }

    @Test
    void aFullListPassesTheContractSchema() {
        String id = add(task(FIVE, command("first"), ANNOUNCE, restart(30)));
        add(task("{\"kind\":\"interval\",\"minutes\":5}", ANNOUNCE));
        config.set(Capability.COMMANDS.getConfigPath(), false);
        at("05:00:00");
        assertLast(id, "skipped", "commands_disabled");
        JsonArray list = new JsonArray();
        for (ScheduledTask task : tasks.snapshot().tasks()) {
            JsonObject one = task.toDefinition();
            JsonArray next = new JsonArray();
            tasks.nextRuns(task).forEach(next::add);
            one.add("nextRuns", next);
            one.add("lastRun", task.lastRunJson());
            list.add(one);
        }
        JsonObject data = JsonParser.parseString("{\"utcOffsetMinutes\":0,\"writable\":false,"
                + "\"setting\":\"ultipanel.capabilities.schedule\",\"commandsEnabled\":true,\"powerEnabled\":true,"
                + "\"restartSupported\":true}").getAsJsonObject();
        data.add("timezone", JsonNull.INSTANCE);
        data.addProperty("revision", tasks.snapshot().revision());
        data.add("tasks", list);
        JsonObject frame = JsonParser.parseString("{\"v\":2,\"id\":\"01ARZ3NDEKTSV4RRFFQ69G5FAV\",\"type\":"
                + "\"schedule.list.result\",\"ts\":1,\"replyTo\":\"01ARZ3NDEKTSV4RRFFQ69G5FAV\",\"payload\":{\"status\":\"ok\"}}")
                .getAsJsonObject();
        frame.getAsJsonObject("payload").add("data", data);
        ContractSchemas.assertFrameValid(frame);
    }

    // ---- the file ----

    @ParameterizedTest
    @ValueSource(strings = {"", "null", "not json", "[]", "{}", "{\"version\":2,\"revision\":1,\"tasks\":[]}",
        "{\"version\":1,\"revision\":1,\"tasks\":[{}]}", "{\"version\":1,\"revision\":1,\"tasks\":[],\"extra\":1}",
        "duplicate", "too many", "too large", "not utf-8", "a directory", "invalid content"})
    void anUnreadableFileIsNeitherAnEmptyListNorOverwritten(String content) throws IOException {
        String id = add(task(FIVE, command("first")));
        tasks.close();
        String stored = Files.readString(file);
        String one = stored.substring(stored.indexOf("[{\"id\"") + 1, stored.lastIndexOf(']'));
        byte[] bytes = (switch (content) {
            case "duplicate" -> stored.replace(one, one + "," + one);
            case "too many" -> {
                List<String> many = new ArrayList<>();
                for (int i = 0; i < 51; i++) {
                    many.add(one.replace(id, new java.util.UUID(0, i).toString()));
                }
                yield stored.replace(one, String.join(",", many));
            }
            case "too large" -> stored + " ".repeat(4 * 1024 * 1024);
            case "invalid content" -> stored.replace("first", "/");
            default -> content;
        }).getBytes(StandardCharsets.UTF_8);
        if ("not utf-8".equals(content)) {
            bytes = stored.replace("Nightly", "N\u00e4chtlich").getBytes(StandardCharsets.ISO_8859_1);
        }
        assertThat(bytes).as("the case really differs").isNotEqualTo(stored.getBytes(StandardCharsets.UTF_8));
        Files.delete(file);
        if ("a directory".equals(content)) {
            Files.createDirectory(file);
        } else {
            Files.write(file, bytes);
        }
        logged.clear();
        tasks = open();

        assertThatThrownBy(tasks::snapshot).isInstanceOfSatisfying(ScheduledTasks.Refusal.class,
                refusal -> assertThat(refusal.code()).isEqualTo("internal_error"));
        assertRefused(tasks.save(1, task(FIVE, ANNOUNCE)), "internal_error", null);
        assertRefused(tasks.delete(1, id), "internal_error", null);
        assertRefused(tasks.run(id), "internal_error", null);
        assertRefused(tasks.disableAll(), "internal_error", null);
        at("05:00:00");
        tasks.close();

        assertThat(done).isEmpty();
        assertThat(warnings()).singleElement().asString().contains(file.toString());
        if ("a directory".equals(content)) {
            assertThat(file).isEmptyDirectory();
        } else {
            assertThat(Files.readAllBytes(file)).isEqualTo(bytes);
        }
    }

    @Test
    void aFileFromANewerVersionIsNamedAsSuchEvenWithNewFields() throws IOException {
        tasks.close();
        Files.createDirectories(file.getParent());
        Files.writeString(file, "{\"version\":2,\"revision\":1,\"tasks\":[],\"extra\":1}");
        tasks = open();
        assertThat(warnings()).singleElement().asString().contains("newer version of UltiTools");
    }

    @Test
    void aFileThatIsUnchangedReadsBackAsTheSameTasks() {
        add(task(FIVE, command("first"), ANNOUNCE, restart(3)));
        add(task("{\"kind\":\"interval\",\"minutes\":7}", ANNOUNCE));
        ScheduledTasks.State before = tasks.snapshot();
        tasks.close();
        tasks = open();
        assertThat(tasks.snapshot()).isEqualTo(before);
        assertThat(logged).isEmpty();
    }

    // ---- stopping ----

    @Test
    void closingFinishesAcceptedSavesRecordsACountdownAndEndsTheThread() throws InterruptedException {
        String counting = add(task(FIVE, restart(5)));
        at("05:00:00");
        CountDownLatch disk = new CountDownLatch(1);
        tasks.submit(() -> {
            awaitQuietly(disk);
            return null;
        });
        CompletableFuture<ScheduledTasks.Saved> accepted = tasks.save(1, task(FIVE, ANNOUNCE));
        Thread.ofVirtual().start(() -> {
            try {
                Thread.sleep(200);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
            disk.countDown();
        });
        tasks.close();

        assertThat(accepted).as("closing waits for the disk").isDone();
        assertThat(accepted.join().revision()).isEqualTo(2);
        for (Thread thread : Thread.getAllStackTraces().keySet()) {
            if (thread.getName().equals("UltiTools-Schedule")) {
                // The executor reports its end a moment before its thread is gone.
                assertThat(thread.join(Duration.ofSeconds(3))).as("the task thread ends").isTrue();
            }
        }
        assertRefused(tasks.save(2, task(FIVE, ANNOUNCE)), "internal_error", null);
        tasks = open();
        assertThat(tasks.snapshot().tasks()).hasSize(2);
        assertLast(counting, "failed", "cancelled");
        assertThat(done).isEmpty();
    }

    @Test
    void aManualRunThatNeverReachedTheServerThreadIsAnsweredWhenClosing() {
        String id = add(task(FIVE, command("first")));
        CompletableFuture<String> started = tasks.run(id);
        waitForTaskThread();
        tasks.close();
        assertRefused(started, "internal_error", null);
        serverThread.forEach(Runnable::run);
        assertThat(done).as("nothing starts after closing").isEmpty();
    }

    /** Paper stops the framework's own global scheduler while the server is empty and paused, but not Bukkit's. */
    @Test
    void theProductionServiceNeedsNoFrameworkScheduler() {
        CredentialStore.setTargetPathForTesting(directory.resolve("state/credentials.json"));
        var plugin = com.ultikits.ultitools.UltiTools.getInstance();
        when(plugin.getCommandExecutionManager()).thenReturn(commands);
        ScheduledTasks live = ScheduledTasks.start(plugin);
        try {
            String id = live.save(0, task(FIVE, command("first"))).join().id();
            CompletableFuture<String> started = live.run(id);
            live.submit(() -> null).join();
            assertThat(started).isNotDone();
            Bukkit.getScheduler().getPendingTasks().forEach(pending -> assertThat(pending.getOwner()).isSameAs(plugin));
            assertThat(Bukkit.getScheduler().getPendingTasks()).hasSize(1);
            server.getScheduler().performOneTick();
            assertThat(started.join()).isNull();
            assertThat(done).hasSize(1);
        } finally {
            live.close();
            CredentialStore.setTargetPathForTesting(null);
        }
    }

    @Test
    void theProductionServiceStartsADueTaskByItself() throws Exception {
        String id = add(task("{\"kind\":\"interval\",\"minutes\":5}", command("first")));
        String stored = Files.readString(file);
        // Due a good second after the start; the production clock is the real one.
        long anchor = System.currentTimeMillis() - Duration.ofMinutes(5).toMillis() + 1200;
        Files.writeString(file, stored.replaceFirst("\"anchor\":\\d+", "\"anchor\":" + anchor));
        CredentialStore.setTargetPathForTesting(file.resolveSibling("credentials.json"));
        var plugin = com.ultikits.ultitools.UltiTools.getInstance();
        when(plugin.getCommandExecutionManager()).thenReturn(commands);
        ScheduledTasks live = ScheduledTasks.start(plugin);
        try {
            assertThat(live.snapshot().tasks()).singleElement().extracting(ScheduledTask::id).isEqualTo(id);
            while (Bukkit.getScheduler().getPendingTasks().isEmpty()) {
                // The class time-out ends this when the task is never started.
                Thread.sleep(20);
            }
            server.getScheduler().performOneTick();
            assertThat(done).hasSize(1);
        } finally {
            live.close();
            CredentialStore.setTargetPathForTesting(null);
        }
    }
}
