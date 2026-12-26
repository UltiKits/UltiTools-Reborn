package com.ultikits.ultitools.manager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.ultikits.ultitools.contract.ContractFixtures;
import com.ultikits.ultitools.contract.RecordingChannel;
import com.ultikits.ultitools.utils.MockBukkitHelper;
import com.ultikits.ultitools.websocket.CloudRequest;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Level;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.mockbukkit.mockbukkit.MockBukkit;

/**
 * What one on-demand connection uploads, on a fake clock. {@link RecordingChannel} checks every frame against its
 * contract schema.
 */
@Timeout(value = 60, unit = TimeUnit.SECONDS)
class OnDemandFeedTest {

    private static final long START = 1_761_274_800_000L;
    private static final long SEQ = START * 1000;

    @TempDir
    Path temp;

    private final AtomicLong millis = new AtomicLong(START);
    private final AtomicBoolean logsOn = new AtomicBoolean(true);
    private final AtomicBoolean socketTakes = new AtomicBoolean(true);
    private final RecordingChannel channel = new RecordingChannel();
    /** The event times of the frames sent with one. */
    private final List<Long> times = new ArrayList<>();
    private LocalHistory history;
    private OnDemandFeed feed;

    @BeforeEach
    void setUp() {
        MockBukkitHelper.ensureCleanState();
        MockBukkit.mock();
        history = new LocalHistory(millis::get);
        history.open(temp.resolve("history"), "01JTESTSERVER0000000000000");
        LocalHistoryTest.settle(history);
        connect();
    }

    private void connect() {
        ServerMonitorManager monitor = new ServerMonitorManager(millis::get, () -> false);
        AgentTelemetry telemetry = new AgentTelemetry(monitor, () -> true, millis::get, Runnable::run, targets -> { },
                live -> null);
        feed = new OnDemandFeed(channel, (type, payload, ts) -> {
            if (!socketTakes.get()) {
                return false;
            }
            times.add(ts);
            return channel.send(type, payload);
        }, history, logsOn::get, telemetry, () -> TimeUnit.MILLISECONDS.toNanos(millis.get()));
    }

    @AfterEach
    void tearDown() {
        history.shutdown();
        MockBukkitHelper.safeUnmock();
    }

    @Test
    void nothingIsSentBeforeAWatchOrAfterAStop() {
        line("before");
        player("join");
        second(30);
        assertThat(channel.frames()).isEmpty();

        start("live", 180, true, "status", "logs", "player_events");
        assertThat(types()).containsExactly("status", "players.snapshot", "plugins.snapshot", "worlds.snapshot");
        second(1);
        assertThat(frames("log.lines")).as("lines before the watch come from the history").isEmpty();
        assertThat(frames("player.join")).isEmpty();

        channel.clear();
        feed.watch(ContractFixtures.request(
                ContractFixtures.object("fixtures/agent/watch.set/valid/stop.json")));
        line("after the stop");
        player("leave");
        second(30);
        assertThat(channel.frames()).isEmpty();
    }

    @Test
    void liveSendsLinesEachSecondStatusEveryTenAndPlayersAtOnce() {
        start("live", 180, true, "status", "logs", "player_events");
        channel.clear();
        line("one");
        line("two");
        player("join");
        feed.run(false);
        assertThat(types()).containsExactly("player.join");
        JsonObject join = frames("player.join").getFirst().getAsJsonObject("payload");
        assertThat(join.keySet()).containsExactlyInAnyOrder("playerUuid", "playerName", "seq");
        assertThat(join.get("seq").getAsLong()).isEqualTo(SEQ);
        second(1);
        assertThat(messages()).containsExactly("one", "two");
        assertThat(frames("log.lines").getFirst().getAsJsonObject("payload").has("skipped")).isFalse();
        second(9);
        assertThat(frames("status")).hasSize(1);
        second(10);
        assertThat(frames("status")).hasSize(2);
        assertThat(frames("log.lines")).hasSize(1);
    }

    @Test
    void aWatchThatIsNotRenewedEndsByItself() {
        start("live", 60, true, "status", "logs");
        second(40);
        start("live", 60, false, "status", "logs");
        second(59);
        channel.clear();
        line("in time");
        assertThat(feed.watchesStatus()).isTrue();
        second(1);
        assertThat(channel.frames()).as("the watch ended before this second").isEmpty();
        assertThat(feed.watchesStatus()).isFalse();
        second(30);
        assertThat(channel.frames()).isEmpty();
    }

    @Test
    void aWatchThatComesBeforeTheHistoryIsReadSendsOnlyWhatIsNumberedLater() {
        line("old line");
        player("join");
        history.shutdown();
        // The clock went back, so the old numbers are above the start of this run.
        millis.addAndGet(-60_000L);
        history = new LocalHistory(millis::get);
        connect();
        start("live", 180, false, "logs", "player_events");
        second(1);
        assertThat(channel.frames()).isEmpty();

        history.open(temp.resolve("history"), "01JTESTSERVER0000000000000");
        LocalHistoryTest.settle(history);
        assertThat(history.lines()).hasSize(1);
        assertThat(history.events()).hasSize(1);
        player("leave");
        line("new line");
        second(1);
        assertThat(types()).containsExactly("player.leave", "log.lines");
        assertThat(messages()).containsExactly("new line");
        assertThat(frames("log.lines").getFirst().getAsJsonObject("payload").has("skipped")).isFalse();
    }

    @Test
    void theNextStartReplacesTheWholeWatch() {
        start("live", 180, true, "status", "logs", "player_events");
        start("live", 180, false, "logs");
        channel.clear();
        line("line");
        player("join");
        second(20);
        assertThat(types()).containsOnly("log.lines");

        start("live", 180, false, "logs", "player_events");
        second(1);
        assertThat(frames("player.join")).as("events from before it was asked for again").isEmpty();
    }

    @Test
    void statusAddedToARunningWatchStartsAtOnce() {
        start("live", 180, false, "logs");
        channel.clear();
        start("live", 180, false, "status", "logs");
        assertThat(types()).startsWith("status");
        channel.clear();
        second(10);
        assertThat(types()).contains("status");
    }

    @Test
    void aMinuteIsCombinedAndKeepsTheTimeOfEachEvent() {
        start("minute", 180, true, "status", "logs", "player_events");
        channel.clear();
        for (int i = 0; i < 130; i++) {
            line("line " + i);
        }
        second(20);
        player("join");
        second(20);
        start("minute", 180, false, "status", "logs", "player_events");
        second(19);
        assertThat(channel.frames()).as("a renewal does not move the minute").isEmpty();
        second(1);
        assertThat(types()).startsWith("status").containsOnlyOnce("status", "player.join", "log.lines");
        assertThat(times).containsExactly(START + 20_000L);
        assertThat(messages()).hasSize(100).startsWith("line 30").endsWith("line 129");
        JsonObject skipped = frames("log.lines").getFirst().getAsJsonObject("payload").getAsJsonObject("skipped");
        assertThat(skipped.toString()).isEqualTo("{\"fromSeq\":" + SEQ + ",\"toSeq\":" + (SEQ + 29) + ",\"count\":30}");
        channel.clear();
        second(60);
        assertThat(types()).containsOnlyOnce("status").doesNotContain("log.lines", "player.join");
    }

    @Test
    void changingToLiveSendsWhatTheMinuteHeldBack() {
        start("minute", 180, true, "logs", "player_events");
        line("held back");
        player("join");
        channel.clear();
        second(5);
        assertThat(channel.frames()).isEmpty();
        start("live", 180, false, "logs", "player_events");
        assertThat(types()).containsExactly("player.join", "log.lines");
    }

    @Test
    void linesOverTheUploadLimitAreReportedAsSkippedAndStayInTheHistory() {
        start("live", 600, false, "logs");
        for (int i = 0; i < 1000; i++) {
            line("line " + i);
        }
        second(1);
        assertThat(messages()).hasSize(200).startsWith("line 800").endsWith("line 999");
        JsonObject skipped = frames("log.lines").getFirst().getAsJsonObject("payload").getAsJsonObject("skipped");
        assertThat(skipped.get("fromSeq").getAsLong()).isEqualTo(SEQ);
        assertThat(skipped.get("toSeq").getAsLong()).isEqualTo(SEQ + 799);
        assertThat(skipped.get("count").getAsLong()).isEqualTo(800);
        assertThat(history.lines()).hasSize(1000);

        channel.clear();
        for (int second = 0; second < 60; second++) {
            for (int i = 0; i < 80; i++) {
                line("steady");
            }
            second(1);
        }
        assertThat(messages().size()).isBetween(2900, 3050);
        assertThat(accountedFor(SEQ + 1000)).as("every line was sent or named in skipped").isTrue();
    }

    @Test
    void aFullBatchLeavesWithoutWaitingForTheSecond() {
        start("live", 180, false, "logs");
        for (int i = 0; i < 99; i++) {
            assertThat(feed.completesBatch(line("line"))).isFalse();
        }
        assertThat(feed.completesBatch(line("line"))).isTrue();
        feed.run(false);
        assertThat(messages()).hasSize(100);
        for (int i = 0; i < 200; i++) {
            line("line");
        }
        feed.run(false);
        assertThat(feed.completesBatch(line("line"))).as("no room for a batch until the limit recovers").isFalse();
    }

    @Test
    void aRefusedFrameIsSentAgain() {
        start("live", 180, false, "logs", "player_events");
        socketTakes.set(false);
        player("join");
        feed.run(false);
        channel.setOpen(false);
        line("line");
        second(1);
        assertThat(channel.frames()).isEmpty();
        socketTakes.set(true);
        channel.setOpen(true);
        second(1);
        assertThat(types()).containsExactly("player.join", "log.lines");
    }

    @Test
    void theLogSwitchStopsLinesThatWereAlreadyRecorded() {
        start("minute", 180, false, "logs");
        line("recorded while on");
        logsOn.set(false);
        second(60);
        assertThat(frames("log.lines")).isEmpty();
        logsOn.set(true);
        second(60);
        assertThat(messages()).containsExactly("recorded while on");
    }

    @Test
    void longLinesAreSplitOverFramesThatFit() {
        start("live", 180, false, "logs");
        for (int i = 0; i < 180; i++) {
            line("界".repeat(10_000));
        }
        second(1);
        assertThat(frames("log.lines").size()).isGreaterThan(1);
        assertThat(frames("log.lines")).allSatisfy(frame -> assertThat(frame.toString()
                .getBytes(StandardCharsets.UTF_8).length).isLessThanOrEqualTo(channel.limits().maxFrameBytes()));
        assertThat(messages()).hasSize(180);
    }

    @Test
    void anInvalidWatchIsRefusedAndTheCurrentOneStays() {
        start("live", 180, false, "logs");
        List<ContractFixtures.Fixture> fixtures = ContractFixtures.invalidFrames("watch.set");
        assertThat(fixtures).isNotEmpty();
        for (ContractFixtures.Fixture fixture : fixtures) {
            CloudRequest invalid = ContractFixtures.request(fixture.frame());
            assertThatThrownBy(() -> feed.watch(invalid)).as(fixture.path()).isInstanceOf(RuntimeException.class);
        }
        line("still watched");
        second(1);
        assertThat(messages()).containsExactly("still watched");
    }

    private boolean accountedFor(long from) {
        long next = from;
        for (JsonObject frame : frames("log.lines")) {
            JsonObject payload = frame.getAsJsonObject("payload");
            if (payload.has("skipped")) {
                JsonObject skipped = payload.getAsJsonObject("skipped");
                if (skipped.get("fromSeq").getAsLong() != next) {
                    return false;
                }
                next = skipped.get("toSeq").getAsLong() + 1;
            }
            for (var line : payload.getAsJsonArray("lines")) {
                if (line.getAsJsonObject().get("seq").getAsLong() != next++) {
                    return false;
                }
            }
        }
        return true;
    }

    private void start(String rate, int ttl, boolean snapshots, String... data) {
        JsonObject frame = ContractFixtures.object("fixtures/agent/watch.set/valid/start-live.json");
        JsonArray kinds = new JsonArray();
        for (String kind : data) {
            kinds.add(kind);
        }
        JsonObject payload = frame.getAsJsonObject("payload");
        payload.add("data", kinds);
        payload.addProperty("rate", rate);
        payload.addProperty("ttlSeconds", ttl);
        payload.addProperty("snapshots", snapshots);
        feed.watch(ContractFixtures.request(frame));
    }

    /** Lets seconds pass as the two timers would. */
    private void second(int count) {
        for (int i = 0; i < count; i++) {
            millis.addAndGet(1000L);
            feed.run(true);
            feed.runOnMainThread();
        }
    }

    private long line(String message) {
        return history.line(millis.get(), Level.INFO, message, null, null);
    }

    private void player(String event) {
        history.player(event, AgentEventEncoders.playerRef("069a79f4-44e9-4726-a5be-fca90e38aaf5", "Notch"),
                millis.get());
        LocalHistoryTest.settle(history);
    }

    private List<String> types() {
        return channel.frames().stream().map(frame -> frame.get("type").getAsString()).toList();
    }

    private List<JsonObject> frames(String type) {
        return channel.frames().stream().filter(frame -> type.equals(frame.get("type").getAsString())).toList();
    }

    private List<String> messages() {
        List<String> messages = new ArrayList<>();
        frames("log.lines").forEach(frame -> frame.getAsJsonObject("payload").getAsJsonArray("lines")
                .forEach(line -> messages.add(line.getAsJsonObject().get("message").getAsString())));
        return messages;
    }
}
