package com.ultikits.ultitools.utils;

import static com.ultikits.ultitools.utils.ScheduledTaskTest.DAILY;
import static com.ultikits.ultitools.utils.ScheduledTaskTest.command;
import static com.ultikits.ultitools.utils.ScheduledTaskTest.task;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.ultikits.ultitools.abstracts.command.CommandMessageTestSupport;
import com.ultikits.ultitools.contract.ContractFixtures;
import com.ultikits.ultitools.contract.ContractSchemas;
import com.ultikits.ultitools.entities.Capability;
import com.ultikits.ultitools.manager.CommandExecutionManager;
import com.ultikits.ultitools.manager.RemoteActionLog;
import com.ultikits.ultitools.text.internal.FrameworkMessages;
import com.ultikits.ultitools.websocket.CloudLimits;
import com.ultikits.ultitools.websocket.CloudRequest;
import com.ultikits.ultitools.websocket.SensitiveCommandRegistry;
import java.io.FilterWriter;
import java.io.IOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.stream.Stream;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockito.MockedStatic;

/**
 * The four {@code schedule.*} requests against the real task service and a real file. Every answer goes through the
 * production framing and is checked against the contract's schema. The server thread is under the test's control.
 */
@Timeout(20)
@ExtendWith(TestHelper.UltiToolsStateExtension.class)
class ScheduleRequestHandlerTest {
    private static final String REQUEST_ID = "01JB2Z8Y3K4M5N6P7Q8R9S0TVW";
    private static final String UNKNOWN_ID = "0b9f3c1e-8a55-4d2e-9d63-0c8d8f4d1c11";
    private static final String SCHEDULE = "ultipanel.capabilities.schedule";
    private static final String FIVE = DAILY.formatted("05:00");
    private static final String ANNOUNCE = "{\"kind\":\"announce\",\"text\":\"Good night\"}";
    private static final String RESTART = "{\"kind\":\"restart\",\"warnMinutes\":5}";
    private static final int MAX_FRAME_BYTES = 1_048_576;

    @TempDir
    private Path directory;
    private Path file;
    private Path script;
    private volatile boolean connected = true;
    private final YamlConfiguration config = new YamlConfiguration();
    private final SensitiveCommandRegistry sensitive = new SensitiveCommandRegistry();
    private final Queue<Runnable> serverThread = new ConcurrentLinkedQueue<>();
    private final List<String> sent = Collections.synchronizedList(new ArrayList<>());
    private final List<RemoteActionLog.Entry> audit = Collections.synchronizedList(new ArrayList<>());
    private final List<String> logged = Collections.synchronizedList(new ArrayList<>());
    private final Logger root = Logger.getLogger("com.ultikits.ultitools");
    private final Handler logs = new Handler() {
        @Override
        public void publish(LogRecord record) {
            logged.add(record.getMessage() + " " + record.getThrown());
        }

        @Override
        public void flush() {
            // Nothing is buffered.
        }

        @Override
        public void close() {
            // Nothing to release.
        }
    };
    private ServerMock server;
    private CommandMessageTestSupport messages;
    private AutoCloseable messageScope;
    private BukkitPowerExecutor power;
    private ScheduledTasks tasks;
    private ScheduleRequestHandler handler;
    private FramedChannel channel;

    @BeforeEach
    void setUp() throws IOException {
        MockBukkitHelper.ensureCleanState();
        server = MockBukkit.mock();
        for (Capability capability : new Capability[] {Capability.SCHEDULE, Capability.COMMANDS, Capability.POWER_ACTIONS}) {
            config.set(capability.getConfigPath(), true);
        }
        messages = new CommandMessageTestSupport("en");
        messageScope = FrameworkMessages.overrideForTests(messages.messages(), Locale.ENGLISH);
        TestHelper.mockUltiToolsInstance(plugin -> {
            when(plugin.getConfig()).thenReturn(config);
            when(plugin.getSensitiveCommandRegistry()).thenReturn(sensitive);
        });
        file = directory.resolve("state/schedule.json");
        script = Files.writeString(directory.resolve("start.sh"), "");
        power = new BukkitPowerExecutor(directory.toFile(), () -> "start.sh", () -> { }, () -> { });
        channel = new FramedChannel(sent::add, () -> connected, CloudLimits::defaults, Ulid::next,
                System::currentTimeMillis);
        root.addHandler(logs);
        open("UTC");
    }

    @AfterEach
    void tearDown() throws Exception {
        tasks.close();
        root.removeHandler(logs);
        messageScope.close();
        messages.close();
        MockBukkitHelper.safeUnmock();
    }

    private void open(String zone) {
        if (tasks != null) {
            tasks.close();
        }
        tasks = new ScheduledTasks(file, Clock.fixed(Instant.parse("2026-06-01T04:59:00Z"), ZoneId.of(zone)),
                System::nanoTime, serverThread::add, new CommandExecutionManager(), power, audit::add);
        handler = new ScheduleRequestHandler(tasks, Capability::isEnabled, power::restartSupported, audit::add);
    }

    // ---- requests and answers ----

    private static JsonObject json(String text) {
        return JsonParser.parseString(text).getAsJsonObject();
    }

    private static JsonObject saving(long revision, JsonObject task) {
        JsonObject payload = new JsonObject();
        payload.addProperty("revision", revision);
        payload.add("task", task);
        return payload;
    }

    private static JsonObject deleting(long revision, String id) {
        return json("{\"revision\":" + revision + ",\"id\":\"" + id + "\"}");
    }

    private static JsonObject running(String id) {
        return json("{\"id\":\"" + id + "\"}");
    }

    private void send(String type, JsonObject payload) {
        handler.handle(new CloudRequest(REQUEST_ID, type, 1L, null, payload), channel);
    }

    /** Sends one request, lets both threads finish, and returns the payload of the only answer. */
    private JsonObject answer(String type, JsonObject payload) {
        sent.clear();
        send(type, payload);
        settle();
        return only(type);
    }

    private JsonObject only(String type) {
        List<JsonObject> frames = frames();
        assertThat(frames).as("exactly one answer to " + type).hasSize(1);
        assertThat(frames.getFirst().get("type").getAsString()).isEqualTo(type + ".result");
        return frames.getFirst().getAsJsonObject("payload");
    }

    private List<JsonObject> frames() {
        List<JsonObject> frames = List.copyOf(sent).stream().map(ScheduleRequestHandlerTest::json).toList();
        frames.forEach(ContractSchemas::assertFrameValid);
        return frames;
    }

    private void settle() {
        tasks.submit(() -> null).join();
        for (Runnable next = serverThread.poll(); next != null; next = serverThread.poll()) {
            next.run();
            tasks.submit(() -> null).join();
        }
    }

    private JsonObject list() {
        JsonObject payload = answer("schedule.list", new JsonObject());
        assertThat(payload.get("status").getAsString()).as(payload.toString()).isEqualTo("ok");
        return payload.getAsJsonObject("data");
    }

    /** Creates a task and returns its id. */
    private String create(JsonObject task) {
        JsonObject payload = answer("schedule.save", saving(tasks.snapshot().revision(), task));
        assertThat(payload.get("status").getAsString()).as(payload.toString()).isEqualTo("ok");
        assertThat(payload.getAsJsonObject("data").get("revision").getAsLong()).isEqualTo(tasks.snapshot().revision());
        return payload.getAsJsonObject("data").get("id").getAsString();
    }

    private static JsonObject with(JsonObject task, String key, String value) {
        JsonObject changed = task.deepCopy();
        changed.add(key, JsonParser.parseString(value));
        return changed;
    }

    private static void assertRefused(JsonObject payload, String code, String key, String value) {
        assertThat(payload.get("status").getAsString()).as(payload.toString()).isEqualTo("error");
        assertThat(payload.get("code").getAsString()).as(payload.toString()).isEqualTo(code);
        if (key == null) {
            assertThat(payload.has("details")).isFalse();
        } else {
            assertThat(payload.getAsJsonObject("details").toString()).isEqualTo("{\"" + key + "\":\"" + value + "\"}");
        }
    }

    // ---- schedule.list ----

    @Test
    void theListCarriesTheTasksAsSavedWithTheirNextRunsAndTheSwitches() throws IOException {
        sensitive.register("vault");
        JsonObject task = task(FIVE, command("/vault unlock hunter2"), RESTART);
        String id = create(task);
        create(with(task(DAILY.formatted("06:00"), ANNOUNCE), "enabled", "false"));
        audit.clear();
        byte[] stored = Files.readAllBytes(file);

        JsonObject data = list();

        assertThat(data.get("revision").getAsLong()).isEqualTo(2);
        JsonArray listed = data.getAsJsonArray("tasks");
        assertThat(listed).hasSize(2);
        JsonObject expected = with(with(with(task, "id", "\"" + id + "\""), "lastRun", "null"), "nextRuns",
                "[1780290000000,1780376400000,1780462800000]");
        assertThat(listed.get(0)).as("a hidden argument would be saved back as asterisks").isEqualTo(expected);
        assertThat(listed.get(1).getAsJsonObject().getAsJsonArray("nextRuns")).isEmpty();
        assertThat(data.get("writable").getAsBoolean()).isTrue();
        assertThat(data.get("setting").getAsString()).isEqualTo(SCHEDULE);
        assertThat(data.get("commandsEnabled").getAsBoolean()).isTrue();
        assertThat(data.get("powerEnabled").getAsBoolean()).isTrue();
        assertThat(data.get("restartSupported").getAsBoolean()).isTrue();

        for (Capability capability : new Capability[] {Capability.SCHEDULE, Capability.COMMANDS, Capability.POWER_ACTIONS}) {
            config.set(capability.getConfigPath(), false);
        }
        Files.delete(script);
        data = list();
        assertThat(data.get("writable").getAsBoolean()).isFalse();
        assertThat(data.get("commandsEnabled").getAsBoolean()).isFalse();
        assertThat(data.get("powerEnabled").getAsBoolean()).isFalse();
        assertThat(data.get("restartSupported").getAsBoolean()).as("looked up again for every list").isFalse();
        assertThat(data.getAsJsonArray("tasks")).hasSize(2);
        assertThat(Files.readAllBytes(file)).isEqualTo(stored);
        assertThat(audit).as("reading is not recorded").isEmpty();
    }

    @ParameterizedTest(name = "{0} is reported as {1}, {2} minutes")
    @CsvSource(nullValues = "null", value = {"Asia/Shanghai,Asia/Shanghai,480", "Asia/Kolkata,Asia/Kolkata,330",
        "America/New_York,America/New_York,-240", "UTC,UTC,0", "Etc/GMT-8,Etc/GMT-8,480", "GMT+08:00,null,480",
        "+18:00,null,1080", "-18:00,null,-1080"})
    void theZoneIsNamedOnlyByItsIanaName(String zone, String name, int minutes) {
        open(zone);
        JsonObject data = list();
        assertThat(data.get("timezone")).isEqualTo(name == null ? JsonNull.INSTANCE : JsonParser.parseString("\"" + name + "\""));
        assertThat(data.get("utcOffsetMinutes").getAsInt()).isEqualTo(minutes);
    }

    @Test
    void everyZoneNameOfThisJavaFitsTheContract() {
        assertThat(ZoneId.getAvailableZoneIds()).hasSizeGreaterThan(500)
                .allMatch(id -> id.length() <= 64 && id.matches("[A-Za-z][A-Za-z0-9_+-]*(/[A-Za-z0-9_+-]+){0,2}"));
    }

    /** Fifty tasks with every field at its largest, in the characters that need the most bytes. */
    @Test
    void theLargestListFitsIntoOneFrame() throws IOException {
        JsonArray actions = new JsonArray();
        int left = 4096;
        for (int i = 0; i < 9; i++) {
            int length = i < 8 ? 455 : left;
            actions.add(json(command("\u9f98".repeat(length))));
            left -= length;
        }
        actions.add(json("{\"kind\":\"restart\",\"warnMinutes\":30}"));
        JsonArray all = new JsonArray();
        for (int i = 0; i < 50; i++) {
            JsonObject one = with(task(DAILY.formatted("23:59")), "id", "\"" + UNKNOWN_ID.substring(0, 34) + (10 + i) + "\"");
            one.addProperty("name", "\u9f98".repeat(64));
            one.add("actions", actions);
            one.addProperty("anchor", 0);
            JsonObject last = json("{\"at\":253402300799999,\"outcome\":\"skipped\",\"reason\":\"commands_disabled\"}");
            last.addProperty("message", "\u0001".repeat(500));
            one.add("lastRun", last);
            all.add(one);
        }
        JsonObject stored = json("{\"version\":1,\"revision\":9007199254740991}");
        stored.add("tasks", all);
        Files.createDirectories(file.getParent());
        Files.writeString(file, stored.toString());
        open("America/Argentina/ComodRivadavia");

        JsonObject data = list();

        assertThat(data.getAsJsonArray("tasks")).hasSize(50);
        int bytes = sent.getFirst().getBytes(StandardCharsets.UTF_8).length;
        assertThat(bytes).as("bytes of the frame").isBetween(800_000, MAX_FRAME_BYTES);
    }

    // ---- the switches ----

    @Test
    void whileTheSwitchIsOffNoRequestChangesAnything() throws IOException {
        String id = create(task(FIVE, command("say marker-text")));
        Files.setLastModifiedTime(file, FileTime.fromMillis(1_000_000_000_000L));
        byte[] stored = Files.readAllBytes(file);
        ScheduledTasks.State before = tasks.snapshot();
        config.set(SCHEDULE, false);
        audit.clear();

        JsonObject changed = with(before.tasks().getFirst().toDefinition(), "enabled", "false");
        assertRefused(answer("schedule.save", saving(1, changed)), "disabled_by_config", "setting", SCHEDULE);
        assertRefused(answer("schedule.save", saving(1, task(FIVE, ANNOUNCE))), "disabled_by_config", "setting", SCHEDULE);
        assertRefused(answer("schedule.delete", deleting(1, id)), "disabled_by_config", "setting", SCHEDULE);
        assertRefused(answer("schedule.run", running(id)), "disabled_by_config", "setting", SCHEDULE);
        assertThat(audit).extracting(RemoteActionLog.Entry::getAction)
                .containsExactly("schedule.save", "schedule.save", "schedule.delete", "schedule.run");
        assertThat(audit).allSatisfy(entry -> {
            assertThat(entry.getVerdict()).isEqualTo(RemoteActionLog.Verdict.DENIED);
            assertThat(entry.getCapability()).isEqualTo("SCHEDULE");
            assertThat(entry.getReason()).isEqualTo(Capability.SCHEDULE.refusalMessage());
        });
        assertRefused(answer("schedule.save", json("{\"task\":1}")), "disabled_by_config", "setting", SCHEDULE);

        assertThat(tasks.snapshot()).isSameAs(before);
        assertThat(Files.readAllBytes(file)).isEqualTo(stored);
        assertThat(Files.getLastModifiedTime(file).toMillis()).as("not even rewritten").isEqualTo(1_000_000_000_000L);
        try (Stream<Path> files = Files.list(file.getParent())) {
            assertThat(files).containsExactly(file);
        }
        assertThat(list().get("writable").getAsBoolean()).isFalse();
    }

    @Test
    void theSwitchIsOffUnlessTheOperatorTurnsItOn() {
        config.set(SCHEDULE, null);
        assertRefused(answer("schedule.save", saving(0, task(FIVE, ANNOUNCE))), "disabled_by_config", "setting", SCHEDULE);
        assertThat(file).doesNotExist();
    }

    @Test
    void monitoringDecidesOnlyTheList() {
        config.set(Capability.MONITORING.getConfigPath(), false);
        assertRefused(answer("schedule.list", new JsonObject()), "disabled_by_config", "setting",
                "ultipanel.capabilities.monitoring");
        assertThat(create(task(FIVE, ANNOUNCE))).isNotEmpty();
    }

    @Test
    void anEnabledTaskNeedsTheSwitchesOfItsActionsAndADisabledOneDoesNot() {
        JsonObject commands = task(FIVE, command("say hi"));
        JsonObject restart = task(FIVE, RESTART);
        JsonObject blocked = task(FIVE, command("/minecraft:stop marker-text"));
        assertRefused(answer("schedule.save", saving(0, blocked)), "command_blocked", "matched", "stop");
        assertThat(sent.getFirst()).doesNotContain("marker-text");
        config.set(Capability.COMMANDS.getConfigPath(), false);
        config.set(Capability.POWER_ACTIONS.getConfigPath(), false);
        assertRefused(answer("schedule.save", saving(0, commands)), "disabled_by_config", "setting",
                Capability.COMMANDS.getConfigPath());
        assertRefused(answer("schedule.save", saving(0, restart)), "disabled_by_config", "setting",
                Capability.POWER_ACTIONS.getConfigPath());
        assertThat(file).doesNotExist();

        for (JsonObject one : List.of(commands, restart, blocked)) {
            create(with(one, "enabled", "false"));
        }
        create(task(FIVE, ANNOUNCE));
        assertThat(tasks.snapshot().tasks()).hasSize(4);
        JsonObject again = with(tasks.snapshot().tasks().getFirst().toDefinition(), "enabled", "true");
        assertRefused(answer("schedule.save", saving(4, again)), "disabled_by_config", "setting",
                Capability.COMMANDS.getConfigPath());
    }

    // ---- the content and the revision ----

    static Stream<Arguments> contractCases() {
        return ContractFixtures.object("fixtures/schedule-task-check.json").getAsJsonArray("cases").asList().stream()
                .map(JsonElement::getAsJsonObject).map(one -> Arguments.of(one.get("name").getAsString(), one));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("contractCases")
    void everyContractCaseIsAnsweredAsTheContractSays(String name, JsonObject one) {
        config.set("ultipanel.commands.blocklist", List.of());
        open("UTC");
        JsonObject task = with(one.getAsJsonObject("task"), "id", "null");
        JsonObject payload = answer("schedule.save", saving(0, task));
        if (one.get("valid").getAsBoolean()) {
            assertThat(payload.get("status").getAsString()).as(payload.toString()).isEqualTo("ok");
        } else {
            assertRefused(payload, "invalid_message", null, null);
            assertThat(file).doesNotExist();
        }
    }

    @Test
    void everyInvalidFixtureOfASaveIsRefusedOnTheSaveResult() {
        List<ContractFixtures.Fixture> invalid = ContractFixtures.invalidFrames("schedule.save");
        assertThat(invalid).hasSizeGreaterThan(15);
        for (ContractFixtures.Fixture fixture : invalid) {
            sent.clear();
            handler.handle(ContractFixtures.request(fixture.frame()), channel);
            settle();
            assertRefused(only("schedule.save"), "invalid_message", null, null);
        }
        assertThat(file).doesNotExist();
        assertThat(audit).as("nothing was attempted").isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"schedule.list", "schedule.delete", "schedule.run"})
    void aMalformedRequestWithoutAnErrorOfItsOwnGetsTheGenericOne(String type) {
        List<ContractFixtures.Fixture> invalid = ContractFixtures.invalidFrames(type);
        assertThat(invalid).isNotEmpty();
        for (ContractFixtures.Fixture fixture : invalid) {
            assertThatThrownBy(() -> handler.handle(ContractFixtures.request(fixture.frame()), channel))
                    .isInstanceOfSatisfying(InvalidFrameException.class,
                            refused -> assertThat(refused.code()).isEqualTo("invalid_message"));
        }
        assertThat(sent).isEmpty();
    }

    @Test
    void theContentIsCheckedBeforeTheRevisionAndTheRevisionBeforeTheRest() {
        String id = create(task(FIVE, ANNOUNCE));
        config.set(Capability.COMMANDS.getConfigPath(), false);
        JsonObject bad = with(task(FIVE, RESTART, ANNOUNCE), "id", "\"" + UNKNOWN_ID + "\"");
        JsonObject unknown = with(task(FIVE, command("stop")), "id", "\"" + UNKNOWN_ID + "\"");
        assertRefused(answer("schedule.save", saving(0, bad)), "invalid_message", null, null);
        assertRefused(answer("schedule.save", saving(0, unknown)), "schedule_changed", null, null);
        assertRefused(answer("schedule.save", saving(2, task(FIVE, command("stop")))), "schedule_changed", null, null);
        assertRefused(answer("schedule.save", saving(1, unknown)), "schedule_not_found", null, null);
        assertRefused(answer("schedule.delete", deleting(0, UNKNOWN_ID)), "schedule_changed", null, null);
        assertRefused(answer("schedule.delete", deleting(1, UNKNOWN_ID)), "schedule_not_found", null, null);
        assertThat(tasks.snapshot().revision()).isEqualTo(1);
        JsonObject deleted = answer("schedule.delete", deleting(1, id));
        assertThat(deleted.toString()).isEqualTo("{\"status\":\"ok\",\"data\":{\"revision\":2}}");
        assertThat(list().getAsJsonArray("tasks")).isEmpty();
    }

    @Test
    void theFiftyFirstTaskIsRefused() {
        for (int i = 0; i < 50; i++) {
            create(task(FIVE, ANNOUNCE));
        }
        assertRefused(answer("schedule.save", saving(50, task(FIVE, ANNOUNCE))), "schedule_limit", null, null);
        assertThat(list().getAsJsonArray("tasks")).hasSize(50);
    }

    /** Keeps the task thread busy, so that everything sent meanwhile really waits in its queue together. */
    private CountDownLatch holdTaskThread() {
        CountDownLatch release = new CountDownLatch(1);
        tasks.submit(() -> {
            try {
                release.await();
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
            return null;
        });
        return release;
    }

    @Test
    void ofTwoPagesThatSaveAtTheSameTimeOnlyTheFirstWins() {
        String id = create(task(FIVE, ANNOUNCE));
        JsonObject read = list().getAsJsonArray("tasks").get(0).getAsJsonObject();
        read.remove("nextRuns");
        read.remove("lastRun");
        sent.clear();
        CountDownLatch release = holdTaskThread();
        send("schedule.save", saving(1, with(read, "name", "\"First page\"")));
        send("schedule.save", saving(1, with(read, "onlyWhenEmpty", "true")));
        send("schedule.delete", deleting(1, id));
        assertThat(sent).as("nothing is answered before it is on disk").isEmpty();
        release.countDown();
        settle();

        List<JsonObject> frames = frames();
        assertThat(frames).hasSize(3);
        assertThat(frames.getFirst().getAsJsonObject("payload").get("status").getAsString()).isEqualTo("ok");
        assertRefused(frames.get(1).getAsJsonObject("payload"), "schedule_changed", null, null);
        assertRefused(frames.get(2).getAsJsonObject("payload"), "schedule_changed", null, null);
        open("UTC");
        JsonObject stored = list().getAsJsonArray("tasks").get(0).getAsJsonObject();
        assertThat(stored.get("name").getAsString()).isEqualTo("First page");
        assertThat(stored.get("onlyWhenEmpty").getAsBoolean()).isFalse();
    }

    @Test
    void aSaveRepeatedAfterALostConnectionDoesNotCreateASecondTask() {
        JsonObject create = saving(0, task(FIVE, ANNOUNCE));
        CountDownLatch release = holdTaskThread();
        send("schedule.save", create);
        sent.clear();
        send("schedule.list", new JsonObject());
        assertThat(only("schedule.list").getAsJsonObject("data").get("revision").getAsLong())
                .as("the page still sees the old list and tries again").isZero();
        connected = false;
        release.countDown();
        settle();
        connected = true;

        assertThat(sent).as("the first answer was lost").hasSize(1);
        assertRefused(answer("schedule.save", create), "schedule_changed", null, null);
        assertThat(list().getAsJsonArray("tasks")).hasSize(1);
        assertThat(audit).extracting(RemoteActionLog.Entry::getVerdict)
                .containsExactly(RemoteActionLog.Verdict.ALLOWED, RemoteActionLog.Verdict.DENIED);
    }

    // ---- the file ----

    @Test
    void aFileThatCannotBeWrittenKeepsTheOldTasks() throws IOException {
        String id = create(task(FIVE, ANNOUNCE));
        Files.delete(file);
        Files.createDirectories(file.resolve("in the way"));
        assertRefused(answer("schedule.save", saving(1, task(FIVE, ANNOUNCE))), "write_denied", null, null);
        assertRefused(answer("schedule.delete", deleting(1, id)), "write_denied", null, null);
        JsonObject data = list();
        assertThat(data.get("revision").getAsLong()).isEqualTo(1);
        assertThat(data.getAsJsonArray("tasks")).hasSize(1);
    }

    /** A file this large fails while it is written, not at the flush at its end. */
    @Test
    void aDiskThatFillsUpWhileALargeFileIsWrittenKeepsTheOldTasks() throws IOException {
        String text = "{\"kind\":\"announce\",\"text\":\"" + "x".repeat(1000) + "\"}";
        String id = "";
        for (int i = 0; i < 6; i++) {
            id = create(task(FIVE, text, text, text, text));
        }
        byte[] stored = Files.readAllBytes(file);
        ScheduledTasks.State before = tasks.snapshot();
        MockedStatic<OwnerOnlyAtomicFile> fullDisk = tasks.submit(ScheduleRequestHandlerTest::fillDisk).join();
        assertRefused(answer("schedule.save", saving(6, task(FIVE, ANNOUNCE))), "write_denied", null, null);
        JsonObject update = with(task(FIVE, ANNOUNCE), "id", "\"" + id + "\"");
        assertRefused(answer("schedule.save", saving(6, update)), "write_denied", null, null);
        assertRefused(answer("schedule.delete", deleting(6, id)), "write_denied", null, null);
        assertThat(tasks.snapshot()).isSameAs(before);
        assertThat(file).hasBinaryContent(stored);
        assertThat(file.getParent()).as("no half-written file is left").isDirectoryNotContaining("glob:**.tmp");
        assertThat(audit.subList(6, 9)).extracting(RemoteActionLog.Entry::getReason).containsOnly("write_denied");

        tasks.submit(() -> {
            fullDisk.close();
            return null;
        }).join();
        assertThat(answer("schedule.delete", deleting(6, id)).get("status").getAsString()).isEqualTo("ok");
        assertThat(tasks.snapshot().tasks()).hasSize(5);
    }

    /** Writes the real file, but only its first 20,000 characters fit. Static mocks belong to one thread: the task thread. */
    private static MockedStatic<OwnerOnlyAtomicFile> fillDisk() {
        return mockStatic(OwnerOnlyAtomicFile.class, call -> {
            if (call.getArguments().length != 3) {
                return call.callRealMethod();
            }
            OwnerOnlyAtomicFile.WriterBody body = call.getArgument(2);
            OwnerOnlyAtomicFile.write(call.getArgument(0), call.getArgument(1),
                    out -> body.writeTo(new LittleSpace(out)), null);
            return null;
        });
    }

    private static final class LittleSpace extends FilterWriter {
        private int left = 20_000;

        private LittleSpace(Writer out) {
            super(out);
        }

        private void take(int length) throws IOException {
            left -= length;
            if (left < 0) {
                throw new IOException("No space left on device");
            }
        }

        @Override
        public void write(int character) throws IOException {
            take(1);
            out.write(character);
        }

        @Override
        public void write(char[] buffer, int offset, int length) throws IOException {
            take(length);
            out.write(buffer, offset, length);
        }

        @Override
        public void write(String text, int offset, int length) throws IOException {
            take(length);
            out.write(text, offset, length);
        }
    }

    @Test
    void anUnreadableFileIsReportedByAllFourAndLeftAlone() throws IOException {
        Files.createDirectories(file.getParent());
        Files.writeString(file, "{");
        open("UTC");
        assertRefused(answer("schedule.list", new JsonObject()), "internal_error", null, null);
        assertRefused(answer("schedule.save", saving(0, task(FIVE, ANNOUNCE))), "internal_error", null, null);
        assertRefused(answer("schedule.delete", deleting(0, UNKNOWN_ID)), "internal_error", null, null);
        assertRefused(answer("schedule.run", running(UNKNOWN_ID)), "internal_error", null, null);
        assertThat(file).hasContent("{");
        assertThat(audit).extracting(RemoteActionLog.Entry::getTarget)
                .containsExactly("Nightly restart (new)", UNKNOWN_ID, UNKNOWN_ID);
    }

    // ---- schedule.run ----

    @Test
    void aRunIsAnsweredWhenItStartsAndRecordedOnce() {
        String id = create(with(task(FIVE, ANNOUNCE), "enabled", "false"));
        audit.clear();
        sent.clear();
        send("schedule.run", running(id));
        tasks.submit(() -> null).join();
        assertThat(sent).as("not before the server thread took it").isEmpty();
        settle();
        assertThat(only("schedule.run").toString())
                .isEqualTo("{\"status\":\"ok\",\"data\":{\"started\":true,\"reason\":null}}");
        assertThat(audit).singleElement().satisfies(entry -> {
            assertThat(entry.getAction()).isEqualTo("schedule.run");
            assertThat(entry.getTarget()).isEqualTo("Nightly restart (" + id + ")");
            assertThat(entry.getActor()).isEqualTo("panel");
            assertThat(entry.getVerdict()).isEqualTo(RemoteActionLog.Verdict.ALLOWED);
        });
        assertThat(list().getAsJsonArray("tasks").get(0).getAsJsonObject().getAsJsonObject("lastRun")
                .get("outcome").getAsString()).isEqualTo("succeeded");
    }

    @ParameterizedTest
    @ValueSource(strings = {"commands_disabled", "power_disabled", "power_unsupported", "command_blocked",
        "players_online", "still_running"})
    void aRunThatDoesNotStartSaysWhyAndChangesNothing(String reason) throws IOException {
        String action = "power_disabled".equals(reason) || "power_unsupported".equals(reason)
                || "still_running".equals(reason) ? RESTART : command("say hi");
        String id = create(with(task(FIVE, action), "onlyWhenEmpty", String.valueOf("players_online".equals(reason))));
        switch (reason) {
            case "commands_disabled" -> config.set(Capability.COMMANDS.getConfigPath(), false);
            case "power_disabled" -> config.set(Capability.POWER_ACTIONS.getConfigPath(), false);
            case "power_unsupported" -> Files.delete(script);
            case "command_blocked" -> {
                config.set("ultipanel.commands.blocklist", List.of("say"));
                open("UTC");
            }
            case "players_online" -> server.addPlayer();
            default -> answer("schedule.run", running(id));
        }
        audit.clear();
        assertThat(answer("schedule.run", running(id)).toString())
                .isEqualTo("{\"status\":\"ok\",\"data\":{\"started\":false,\"reason\":\"" + reason + "\"}}");
        assertThat(tasks.snapshot().tasks().getFirst().lastRun()).isNull();
        assertThat(audit).singleElement().satisfies(entry -> {
            assertThat(entry.getAction()).isEqualTo("schedule.run");
            assertThat(entry.getTarget()).isEqualTo("Nightly restart (" + id + ")");
            assertThat(entry.getVerdict()).isEqualTo(RemoteActionLog.Verdict.DENIED);
            assertThat(entry.getReason()).isEqualTo(reason);
        });
    }

    @Test
    void aRunOfAnUnknownTaskIsRefused() {
        assertRefused(answer("schedule.run", running(UNKNOWN_ID)), "schedule_not_found", null, null);
        assertThat(audit).singleElement().extracting(RemoteActionLog.Entry::getReason).isEqualTo("schedule_not_found");
    }

    @Test
    void aRunWaitingForTheServerThreadIsAnsweredWhenTheServerStops() {
        String id = create(task(FIVE, ANNOUNCE));
        sent.clear();
        send("schedule.run", running(id));
        tasks.close();
        assertRefused(only("schedule.run"), "internal_error", null, null);
        sent.clear();
        send("schedule.save", saving(1, task(FIVE, ANNOUNCE)));
        assertRefused(only("schedule.save"), "internal_error", null, null);
    }

    // ---- the action log ----

    @Test
    void eachChangeIsRecordedOnceWithoutTheTextOfItsCommandsAndAnnouncements() {
        String[] actions = {command("say marker-command"), "{\"kind\":\"announce\",\"text\":\"marker-announcement\"}"};
        String id = create(task(FIVE, actions));
        JsonObject renamed = with(with(task(FIVE, actions), "id", "\"" + id + "\""), "name", "\"Renamed\"");
        answer("schedule.save", saving(1, renamed));
        answer("schedule.save", saving(1, renamed));
        answer("schedule.save", saving(2, task(FIVE, command("stop marker-command"))));
        answer("schedule.save", saving(2, task(FIVE, RESTART, command("marker-command"))));
        answer("schedule.delete", deleting(1, id));
        answer("schedule.delete", deleting(2, id));

        String renamedTarget = "Renamed (" + id + ")";
        assertThat(audit).extracting(RemoteActionLog.Entry::getAction, RemoteActionLog.Entry::getTarget,
                RemoteActionLog.Entry::getReason).containsExactly(
                tuple("schedule.save.create", "Nightly restart (" + id + ")", null),
                tuple("schedule.save.update", renamedTarget, null),
                tuple("schedule.save.update", renamedTarget, "schedule_changed"),
                tuple("schedule.save.create", "Nightly restart (new)", "command_blocked"),
                tuple("schedule.delete", renamedTarget, "schedule_changed"),
                tuple("schedule.delete", renamedTarget, null));
        assertThat(audit).allSatisfy(entry -> {
            assertThat(entry.getActor()).isEqualTo("panel");
            assertThat(entry.getCapability()).isEqualTo("SCHEDULE");
        });
        assertThat(logged).as("the server log is uploaded too").noneMatch(line -> line.contains("marker-"));
    }
}
