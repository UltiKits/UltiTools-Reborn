package com.ultikits.ultitools.manager;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.contract.ContractFixtures;
import com.ultikits.ultitools.contract.RecordingChannel;
import com.ultikits.ultitools.utils.MockBukkitHelper;
import com.ultikits.ultitools.utils.TestHelper;
import com.ultikits.ultitools.websocket.SensitiveCommandRegistry;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;

/**
 * What a linked server records in its {@link LocalHistory}, connected or not, and that a gateway without on-demand
 * uploads still gets the same lines as before.
 */
@Timeout(value = 60, unit = TimeUnit.SECONDS)
@SuppressWarnings("PMD.AvoidAccessibilityAlteration") // the test re-publishes the UltiTools singleton
@ExtendWith(TestHelper.UltiToolsStateExtension.class)
class AgentOutboundFeedsHistoryTest {

    private static final long START = 1_761_274_800_000L;
    private static final String SERVER = "01JTESTSERVER0000000000000";
    private static final Logger CONSOLE = Logger.getLogger("Minecraft");

    @TempDir
    Path temp;

    private final AtomicLong now = new AtomicLong(START);
    private final AtomicBoolean logs = new AtomicBoolean(true);
    private final AtomicBoolean telemetry = new AtomicBoolean(true);
    private RecordingChannel channel;
    private ServerMock server;
    private AgentOutboundFeeds feeds;

    @BeforeEach
    void setUp() {
        MockBukkitHelper.ensureCleanState();
        server = MockBukkit.mock();
        SensitiveCommandRegistry registry = new SensitiveCommandRegistry();
        registry.register("login", "//setpw");
        YamlConfiguration config = new YamlConfiguration();
        TestHelper.mockUltiToolsInstance(plugin -> {
            org.mockito.Mockito.lenient().when(plugin.getConfig()).thenReturn(config);
            org.mockito.Mockito.lenient().when(plugin.getLogger()).thenReturn(Logger.getAnonymousLogger());
            org.mockito.Mockito.lenient().when(plugin.getSensitiveCommandRegistry()).thenReturn(registry);
        });
        ServerMonitorManager monitor = new ServerMonitorManager(now::get, () -> false);
        feeds = new AgentOutboundFeeds(() -> monitor, telemetry::get, logs::get, () -> false, () -> null,
                now::get, Runnable::run, targets -> { });
    }

    @AfterEach
    void tearDown() throws Exception {
        feeds.shutdown();
        EarlyLogCapture.release();
        MockBukkitHelper.safeUnmock();
        Field instance = UltiTools.class.getDeclaredField("ultiTools");
        instance.setAccessible(true);
        instance.set(null, null);
    }

    @Test
    void linesAreRecordedWithoutAConnectionAndStayRedacted() throws Exception {
        open();
        feeds.serverLoaded();
        settle();
        CONSOLE.info("Notch issued server command: /login secret");
        settle();
        assertThat(messages()).containsExactly("Notch issued server command: /login ***");
        feeds.shutdown();
        assertThat(Files.readString(temp.resolve("history/logs.jsonl"))).contains("/login ***")
                .doesNotContain("secret");
    }

    @Test
    void everyRecordedAndUploadedFormOfASensitiveCommandIsRedacted() throws Exception {
        open();
        feeds.serverLoaded();
        settle();
        connectOnDemand();
        watchLogs();

        CONSOLE.info("Notch issued server command: /execute as @s run login secret");
        CONSOLE.info("Notch issued server command: /execute as @s run say public");
        feeds.recordCommand("01JB2Z8Y3K4M5N6P7Q8R9S0TV1", "return run login secret");
        feeds.recordCommand("01JB2Z8Y3K4M5N6P7Q8R9S0TV2", "//setpw secret");
        feeds.recordCommand("01JB2Z8Y3K4M5N6P7Q8R9S0TV3", "execute as @s run say public");
        settle();

        String[] expected = {
                "Notch issued server command: /execute as @s run login ***",
                "Notch issued server command: /execute as @s run say public",
                "> return run login ***",
                "> /setpw ***",
                "> execute as @s run say public"};
        assertThat(messages()).containsExactly(expected);
        feeds.agentSecond();
        assertThat(sent()).containsExactly(expected);
        feeds.shutdown();
        assertThat(Files.readString(temp.resolve("history/logs.jsonl"))).contains("login ***").doesNotContain("secret");
    }

    @Test
    void startupLinesAreRecordedOnceTheServerHasLoadedWithTheirOwnTime() {
        EarlyLogCapture.start(List.of());
        LogRecord early = new LogRecord(Level.INFO, "early line");
        early.setLoggerName("Minecraft");
        early.setInstant(java.time.Instant.ofEpochMilli(START - 5_000L));
        CONSOLE.log(early);
        open();
        settle();
        assertThat(messages()).as("commands are registered while modules load").isEmpty();

        feeds.serverLoaded();
        settle();
        CONSOLE.info("later line");
        settle();
        assertThat(messages()).containsExactly("early line", "later line");
        assertThat(feeds.history().lines().getFirst().time()).isEqualTo(START - 5_000L);
    }

    @Test
    void aGatewayWithoutOnDemandStillGetsTheStartupLinesOnceAndInOrder() {
        EarlyLogCapture.start(List.of());
        CONSOLE.info("early line");
        open();
        feeds.serverLoaded();
        settle();
        CONSOLE.info("before the welcome");
        connect();
        settle();
        CONSOLE.info("after the welcome");
        feeds.agentSecond();
        assertThat(sent()).containsExactlyInAnyOrder("early line", "before the welcome", "after the welcome");

        connect();
        settle();
        feeds.agentSecond();
        assertThat(sent()).as("a reconnect does not repeat them").isEmpty();
    }

    @Test
    void theUploadLimitDoesNotLimitTheHistory() {
        open();
        connect();
        settle();
        for (int i = 0; i < 300; i++) {
            CONSOLE.info("line " + i);
        }
        settle();
        assertThat(messages()).hasSize(300);
        assertThat(feeds.logBatcher().droppedByRateLimit()).isGreaterThanOrEqualTo(100);
    }

    @Test
    void aSwitchedOffCapabilityIsNotRecorded() {
        logs.set(false);
        telemetry.set(false);
        open();
        feeds.serverLoaded();
        CONSOLE.info("line");
        feeds.mainThreadSecond();
        now.addAndGet(60_000L);
        feeds.mainThreadSecond();
        settle();
        assertThat(feeds.history().lines()).isEmpty();
        assertThat(feeds.history().points()).isEmpty();
    }

    @Test
    void theLastReadingOfEachMinuteIsRecordedWithoutAConnection() {
        open();
        settle();
        feeds.mainThreadSecond();
        server.addPlayer();
        now.addAndGet(59_000L);
        feeds.mainThreadSecond();
        assertThat(feeds.history().points()).isEmpty();
        now.addAndGet(1_000L);
        feeds.mainThreadSecond();
        settle();
        assertThat(feeds.history().points()).hasSize(1);
        JsonObject point = JsonParser.parseString(feeds.history().points().getFirst().json()).getAsJsonObject();
        assertThat(point.keySet()).containsExactly("at", "playerCount", "tps", "cpuPercent", "memUsedMb",
                "performance");
        assertThat(point.getAsJsonObject("performance").get("msptAvg")).as("no tick was measured")
                .isEqualTo(com.google.gson.JsonNull.INSTANCE);
        assertThat(point.get("at").getAsLong()).isEqualTo(START);
        assertThat(point.get("playerCount").getAsInt()).isOne();

        feeds.shutdown();
        assertThat(feeds.history().points()).as("the running minute is kept at shutdown").hasSize(2);
    }

    @Test
    void theRunningHourIsWrittenAtShutdown() throws Exception {
        open();
        settle();
        server.addPlayer("Notch");
        feeds.mainThreadSecond();
        feeds.mainThreadSecond();
        feeds.shutdown();
        assertThat(Files.readString(temp.resolve("history/hourly.jsonl")))
                .contains("{\"hourStart\":" + START + ",\"onlineMs\":").contains("\"playerPeak\":1,");
    }

    @Test
    void unlinkingDeletesTheHistory() {
        open();
        feeds.serverLoaded();
        settle();
        CONSOLE.info("line");
        settle();
        assertThat(temp.resolve("history/logs.jsonl")).exists();
        feeds.historyDiscarded(temp.resolve("history"));
        feeds.shutdown();
        assertThat(temp.resolve("history/logs.jsonl")).doesNotExist();
    }

    private void open() {
        feeds.historyOpened(temp.resolve("history"), SERVER);
    }

    private void connect() {
        channel = new RecordingChannel();
        feeds.established(channel, Runnable::run, true);
    }

    private void connectOnDemand() {
        channel = new RecordingChannel();
        feeds.establishedOnDemand(channel, Runnable::run, false, null,
                (type, payload, ts) -> channel.send(type, payload));
    }

    /** The panel starts watching the console live. */
    private void watchLogs() {
        JsonObject frame = ContractFixtures.object("fixtures/agent/watch.set/valid/start-live.json");
        JsonArray kinds = new JsonArray();
        kinds.add("logs");
        frame.getAsJsonObject("payload").add("data", kinds);
        feeds.watchRequests().handle(ContractFixtures.request(frame), channel);
    }

    /** @return the messages of every {@code log.lines} frame of the current connection */
    private List<String> sent() {
        List<String> messages = new ArrayList<>();
        for (JsonObject frame : channel.frames()) {
            if ("log.lines".equals(frame.get("type").getAsString())) {
                frame.getAsJsonObject("payload").getAsJsonArray("lines").forEach(line ->
                        messages.add(line.getAsJsonObject().get("message").getAsString()));
            }
        }
        messages.removeIf(AgentOutboundFeedsHistoryTest::ownLine);
        return messages;
    }

    /** The framework reports its own logging configuration when the capture is attached. */
    private static boolean ownLine(String message) {
        return message.startsWith("ultitools:");
    }

    private void settle() {
        LocalHistoryTest.settle(feeds.history());
    }

    private List<String> messages() {
        return feeds.history().lines().stream().map(entry -> JsonParser.parseString(entry.json()).getAsJsonObject()
                .get("message").getAsString()).filter(message -> !ownLine(message)).toList();
    }
}
