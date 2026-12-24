package com.ultikits.ultitools.manager;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.ultikits.ultitools.contract.RecordingChannel;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

/**
 * The hourly totals on fake clocks. {@link RecordingChannel} checks every frame against its contract schema. The
 * tests call {@link HourlyStats} from their own thread; nothing else uses it.
 */
@Timeout(value = 60, unit = TimeUnit.SECONDS)
class HourlyStatsTest {

    private static final long HOUR = HourlyStats.HOUR_MS;
    /** An hour start. */
    private static final long START = 1_761_274_800_000L;
    private static final String SERVER = "01JTESTSERVER0000000000000";

    @TempDir
    Path temp;

    private final AtomicLong wall = new AtomicLong(START);
    private final AtomicLong nanos = new AtomicLong();
    private final RecordingChannel channel = new RecordingChannel();
    private final List<LocalHistory> opened = new ArrayList<>();
    private LocalHistory history;
    private HourlyStats stats;
    private boolean connected;

    @BeforeEach
    void setUp() {
        restart(SERVER);
    }

    @AfterEach
    void tearDown() {
        opened.forEach(LocalHistory::shutdown);
    }

    @Test
    void anEndedHourIsSentOnceAfterItsDelay() {
        connect();
        run(1800, 2);
        run(900, 5);
        run(900, 0);
        assertThat(channel.frames()).isEmpty();
        run(299, 1);
        assertThat(channel.frames()).as("the delay is 300 seconds here").isEmpty();
        run(2, 1);
        assertThat(sentHours()).containsExactly(hour(START, 3600, 5, 1800 * 2 + 900 * 5));
        run(1000, 1);
        assertThat(channel.frames()).hasSize(1);
        acknowledge();
        run(2300 + 301, 0);
        assertThat(sentHours()).hasSize(2);
        assertThat(sentHours().get(1)).startsWith("{\"hourStart\":" + (START + HOUR) + ",\"onlineSeconds\":3600,");
    }

    @Test
    void unacknowledgedHoursAreSentTogetherAfterTheNextWelcome() {
        run(3 * 3600 + 1200, 1);
        assertThat(channel.frames()).as("no connection accepted it").isEmpty();
        connect();
        assertThat(channel.frames()).hasSize(1);
        assertThat(sentHours()).containsExactly(hour(START, 3600, 1, 3600), hour(START + HOUR, 3600, 1, 3600),
                hour(START + 2 * HOUR, 3600, 1, 3600));

        stats.acknowledged(List.of("01JOTHERFRAME0000000000000"));
        connect();
        assertThat(channel.frames()).as("not acknowledged, so sent again").hasSize(2);
        acknowledge();
        connect();
        assertThat(channel.frames()).as("acknowledged").hasSize(2);
    }

    @Test
    void aWelcomeDoesNotCutTheDelayOfTheHourThatJustEnded() {
        run(2 * 3600 + 10, 1);
        connect();
        assertThat(sentHours()).containsExactly(hour(START, 3600, 1, 3600));
        run(300, 1);
        assertThat(sentHours()).contains(hour(START + HOUR, 3600, 1, 3600));
    }

    @Test
    void aRefusedFrameIsTriedAgain() {
        run(3600 + 400, 1);
        channel.setOpen(false);
        connect();
        stats.send(channel);
        assertThat(channel.frames()).isEmpty();
        channel.setOpen(true);
        stats.send(channel);
        assertThat(channel.frames()).hasSize(1);
    }

    @Test
    void aRestartGoesOnCountingAndSkipsTheTimeInBetween() {
        run(600, 4);
        stats.save();
        wall.addAndGet(600_000L);
        restart(SERVER);
        run(2400 + 301, 1);
        connect();
        assertThat(sentHours()).containsExactly(hour(START, 3000, 4, 600 * 4 + 2400));
    }

    @Test
    void anotherServerStartsFromNothing() {
        run(600, 4);
        stats.save();
        restart("01JOTHERSERVER000000000000");
        assertThat(history.hours()).isEmpty();
    }

    @Test
    void timeWhilePausedIsNotCounted() {
        run(600, 1);
        stats.pause();
        advance(1200);
        stats.reading(1);
        run(1800 + 301, 1);
        connect();
        assertThat(sentHours()).containsExactly(hour(START, 2400, 1, 2400));
    }

    @Test
    void aLateReadingIsSplitAtTheHour() {
        run(3590, 1);
        advance(30);
        stats.reading(1);
        stats.save();
        assertThat(stored(START).get("onlineMs").getAsLong()).isEqualTo(3_600_000L);
        assertThat(stored(START + HOUR).get("onlineMs").getAsLong()).isEqualTo(20_000L);
    }

    @Test
    void aClockThatGoesBackNeverMakesAnHourLongerThanAnHour() {
        run(3600 + 301, 1);
        connect();
        acknowledge();
        wall.set(START + 600_000L);
        run(3000 + 301, 1);
        assertThat(sentHours()).allMatch(hour -> hour.contains("\"onlineSeconds\":3600,"));
        assertThat(stored(START).get("playerMs").getAsLong()).isEqualTo(3_600_000L);
    }

    @Test
    void anHourCountedFurtherBeforeItsAcknowledgementIsSentAgain() {
        run(1800, 1);
        stats.pause();
        advance(3600);
        stats.reading(1);
        connect();
        assertThat(sentHours()).containsExactly(hour(START, 1800, 1, 1800));
        wall.set(START + 1_800_000L);
        run(600, 1);
        wall.set(START + 2 * HOUR);
        stats.reading(1);
        acknowledge();
        channel.clear();
        run(301, 1);
        assertThat(sentHours()).contains(hour(START, 2400, 1, 2400));
    }

    @Test
    void onlySevenDaysAreKept() {
        for (int i = 0; i < 200; i++) {
            advance(3600);
            stats.reading(0);
        }
        connect();
        assertThat(sentHours()).hasSizeBetween(166, 168);
    }

    private void restart(String server) {
        if (history != null) {
            history.shutdown();
        }
        history = new LocalHistory(wall::get);
        opened.add(history);
        history.open(temp.resolve("history"), server);
        LocalHistoryTest.settle(history);
        stats = new HourlyStats(history, wall::get, nanos::get, () -> 300_000L);
        stats.reading(0);
    }

    /** Lets seconds pass with one reading and one chance to send per second. */
    private void run(int seconds, int players) {
        for (int i = 0; i < seconds; i++) {
            advance(1);
            stats.reading(players);
            if (connected) {
                stats.send(channel);
            }
        }
    }

    /** A welcome and the first chance to send after it. */
    private void connect() {
        connected = true;
        stats.connected();
        stats.send(channel);
    }

    private void advance(long seconds) {
        wall.addAndGet(TimeUnit.SECONDS.toMillis(seconds));
        nanos.addAndGet(TimeUnit.SECONDS.toNanos(seconds));
    }

    private void acknowledge() {
        stats.acknowledged(channel.frames().stream().map(frame -> frame.get("id").getAsString()).toList());
    }

    private JsonObject stored(long start) {
        return history.hours().stream().filter(entry -> entry.key() == start).findFirst()
                .map(entry -> JsonParser.parseString(entry.json()).getAsJsonObject()).orElseThrow();
    }

    private List<String> sentHours() {
        List<String> hours = new ArrayList<>();
        for (JsonObject frame : channel.frames()) {
            JsonArray sent = frame.getAsJsonObject("payload").getAsJsonArray("hours");
            sent.forEach(hour -> hours.add(hour.toString()));
        }
        return hours;
    }

    private static String hour(long start, int online, int peak, int players) {
        return "{\"hourStart\":" + start + ",\"onlineSeconds\":" + online + ",\"playerPeak\":" + peak
                + ",\"playerSeconds\":" + players + "}";
    }
}
