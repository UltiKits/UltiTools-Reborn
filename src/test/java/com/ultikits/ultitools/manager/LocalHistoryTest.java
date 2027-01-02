package com.ultikits.ultitools.manager;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Level;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

/**
 * The history a linked server keeps on its own disk: numbering, restart, retention, damaged and unwritable files,
 * file permissions, and removal when the server is unlinked. The panel's file manager refusing the directory is
 * covered by {@link ProtectedServerFilesParityTest}.
 */
@Timeout(value = 60, unit = TimeUnit.SECONDS)
class LocalHistoryTest {

    private static final long START = 1_761_274_800_000L;
    private static final long DAY = 86_400_000L;
    private static final String SERVER = "01JTESTSERVER0000000000000";
    private static final String UUID = "069a79f4-44e9-4726-a5be-fca90e38aaf5";

    @TempDir
    Path temp;

    private final AtomicLong now = new AtomicLong(START);
    private final List<LocalHistory> opened = new ArrayList<>();

    @AfterEach
    void stop() {
        opened.forEach(LocalHistory::shutdown);
    }

    @Test
    void linesAndPlayerEventsAreNumberedSeparatelyFromTheStartTime() {
        LocalHistory history = open();
        assertThat(history.line(START, Level.INFO, "one", null, null)).isEqualTo(START * 1000);
        assertThat(history.line(START, Level.WARNING, "two", null, null)).isEqualTo(START * 1000 + 1);
        history.player("join", player("Notch"), START);
        settle(history);

        assertThat(history.events()).hasSize(1);
        assertThat(history.events().getFirst().key()).isEqualTo(START * 1000);
        JsonObject line = json(history.lines().get(1));
        assertThat(line.toString()).isEqualTo("{\"seq\":" + (START * 1000 + 1) + ",\"ts\":" + START
                + ",\"level\":\"WARN\",\"message\":\"two\"}");
        assertThat(json(history.events().getFirst()).toString()).isEqualTo("{\"seq\":" + START * 1000 + ",\"ts\":"
                + START + ",\"event\":\"join\",\"playerUuid\":\"" + UUID + "\",\"playerName\":\"Notch\"}");
    }

    @Test
    void aRestartKeepsTheHistoryAndGoesOnCounting() {
        LocalHistory first = open();
        first.line(START, Level.SEVERE, "failed", () -> "java.lang.Error\n\tat a.B", "01JCMD00000000000000000000");
        first.player("leave", player("Notch"), START);
        first.point(point(START, 3));
        first.shutdown();

        now.addAndGet(5_000L);
        LocalHistory second = open();
        assertThat(second.lines()).hasSize(1);
        JsonObject line = json(second.lines().getFirst());
        assertThat(line.get("message").getAsString()).isEqualTo("failed\njava.lang.Error\n\tat a.B");
        assertThat(line.get("commandId").getAsString()).isEqualTo("01JCMD00000000000000000000");
        assertThat(json(second.events().getFirst()).get("event").getAsString()).isEqualTo("leave");
        assertThat(json(second.points().getFirst()).get("playerCount").getAsInt()).isEqualTo(3);
        assertThat(second.line(now.get(), Level.INFO, "again", null, null)).isEqualTo(now.get() * 1000);
    }

    @Test
    void theClockGoingBackDoesNotReuseANumber() {
        LocalHistory first = open();
        long last = first.line(START, Level.INFO, "one", null, null);
        first.player("join", player("Notch"), START);
        first.shutdown();

        now.set(START - DAY);
        LocalHistory second = open();
        assertThat(second.line(now.get(), Level.INFO, "two", null, null)).isEqualTo(last + 1);
        second.player("leave", player("Notch"), now.get());
        settle(second);
        assertThat(second.events().getLast().key()).isEqualTo(START * 1000 + 1);
    }

    @Test
    void theLastNumberSurvivesTheRemovalOfEveryEntry() {
        LocalHistory first = open();
        first.player("join", player("Notch"), START);
        first.shutdown();
        now.set(START + 8 * DAY);
        LocalHistory second = open();
        assertThat(second.events()).isEmpty();
        second.shutdown();

        now.set(START - DAY);
        LocalHistory third = open();
        third.player("join", player("Notch"), now.get());
        settle(third);
        assertThat(third.events().getFirst().key()).isEqualTo(START * 1000 + 1);
    }

    @Test
    void onlyTheNewestLinesAreKeptAndTheFileStaysBounded() throws IOException {
        LocalHistory history = open();
        for (int i = 0; i < 17_000; i++) {
            history.line(START, Level.INFO, "line " + i, null, null);
            if (i % 1000 == 999) {
                settle(history);
            }
        }
        settle(history);
        assertThat(history.lines()).hasSize(5000);
        assertThat(json(history.lines().getLast()).get("message").getAsString()).isEqualTo("line 16999");
        assertThat(Files.readAllLines(file("logs.jsonl")).size()).isBetween(5001, 11_001);
        history.shutdown();
        assertThat(open().lines()).hasSize(5000).first()
                .satisfies(entry -> assertThat(json(entry).get("message").getAsString()).isEqualTo("line 12000"));
    }

    @Test
    void entriesOlderThanSevenDaysLeaveMemoryAndDisk() throws IOException {
        LocalHistory history = open();
        history.player("join", player("Old"), START);
        history.point(point(START, 1));
        settle(history);
        now.set(START + 7 * DAY + 60_000L);
        history.player("join", player("New"), now.get());
        history.point(point(now.get(), 2));
        settle(history);
        assertThat(history.events()).hasSize(1);
        assertThat(history.points()).hasSize(1);
        history.shutdown();
        open();
        assertThat(Files.readString(file("players.jsonl"))).contains("New").doesNotContain("Old");
    }

    @Test
    void theLoadOfAMinuteSurvivesARestartInsideItsBoundsAndAnOlderMinuteHasNone() {
        LocalHistory first = open();
        first.point(point(START - 120_000L, 1));
        first.point(loaded(START - 60_000L, "{\"msptAvg\":40.0,\"msptMax\":null,\"entities\":0,\"loadedChunks\":7}"));
        first.point(loaded(START, "{\"msptAvg\":1e9,\"msptMax\":1e9,\"entities\":99999999999,"
                + "\"loadedChunks\":10000001}"));
        first.shutdown();

        LocalHistory second = open();
        assertThat(second.points()).hasSize(3);
        assertThat(json(second.points().get(0)).has("performance")).isFalse();
        assertThat(json(second.points().get(1)).get("performance").toString())
                .isEqualTo("{\"msptAvg\":40.0,\"msptMax\":null,\"entities\":0,\"loadedChunks\":7}");
        assertThat(json(second.points().get(2)).get("performance").toString()).isEqualTo(
                "{\"msptAvg\":600000.0,\"msptMax\":600000.0,\"entities\":10000000,\"loadedChunks\":10000000}");
    }

    private static JsonObject loaded(long at, String performance) {
        JsonObject point = point(at, 1);
        point.add("performance", JsonParser.parseString(performance));
        return point;
    }

    @Test
    void theSameMinuteIsStoredOnceWithItsLastSample() {
        LocalHistory history = open();
        history.point(point(START, 1));
        history.point(point(START, 4));
        settle(history);
        assertThat(history.points()).hasSize(1);
        assertThat(json(history.points().getFirst()).get("playerCount").getAsInt()).isEqualTo(4);
    }

    @Test
    void aDamagedFileLosesOnlyItsDamagedLines() throws IOException {
        LocalHistory first = open();
        first.line(START, Level.INFO, "kept", null, null);
        first.shutdown();
        Files.writeString(file("logs.jsonl"), "not json\n{\"seq\":\"x\"}\n{\"seq\":5}\n{\"seq\":17612748000",
                StandardOpenOption.APPEND);
        Files.write(file("players.jsonl"), new byte[] {(byte) 0xff, 0, 1, 2, '\n', (byte) 0xc3});

        LocalHistory second = open();
        assertThat(second.lines()).hasSize(1);
        assertThat(second.events()).isEmpty();
        second.line(START, Level.INFO, "after", null, null);
        second.player("join", player("Notch"), START);
        second.shutdown();

        LocalHistory third = open();
        assertThat(third.lines()).hasSize(2);
        assertThat(third.events()).hasSize(1);
        assertThat(Files.readString(file("logs.jsonl"))).doesNotContain("not json");
    }

    @Test
    void aFileOfAnotherServerIsNotShown() {
        LocalHistory first = open();
        first.line(START, Level.INFO, "other server", null, null);
        first.shutdown();

        LocalHistory second = new LocalHistory(now::get);
        opened.add(second);
        second.open(directory(), "01JOTHERSERVER000000000000");
        settle(second);
        assertThat(second.lines()).isEmpty();
    }

    @Test
    void anUnwritableDirectoryKeepsTheHistoryInMemory() throws IOException {
        Files.writeString(directory(), "a file where the directory should be");
        LocalHistory history = open();
        history.line(START, Level.INFO, "one", null, null);
        settle(history);
        assertThat(history.lines()).hasSize(1);
        assertThat(Files.isRegularFile(directory())).isTrue();
    }

    @Test
    void aFileDeletedWhileRunningIsWrittenAgainInFull() throws IOException {
        LocalHistory history = open();
        history.line(START, Level.INFO, "one", null, null);
        settle(history);
        Files.delete(file("logs.jsonl"));
        history.line(START, Level.INFO, "two", null, null);
        settle(history);
        history.shutdown();
        assertThat(Files.readString(file("logs.jsonl"))).contains("one").contains("two");
    }

    @Test
    void filesAreReadableOnlyByTheirOwner() throws IOException {
        org.junit.jupiter.api.Assumptions.assumeTrue(
                temp.getFileSystem().supportedFileAttributeViews().contains("posix"));
        LocalHistory history = open();
        history.line(START, Level.INFO, "one", null, null);
        settle(history);
        assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(file("logs.jsonl"))))
                .isEqualTo("rw-------");
        assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(directory()))).isEqualTo("rwx------");
    }

    @Test
    void discardingDeletesTheFilesAndStopsRecording() {
        LocalHistory history = open();
        history.line(START, Level.INFO, "one", null, null);
        history.player("join", player("Notch"), START);
        settle(history);
        history.discard(directory());
        assertThat(history.recording()).isFalse();
        assertThat(history.line(START, Level.INFO, "two", null, null)).isZero();
        history.shutdown();
        assertThat(file("logs.jsonl")).doesNotExist();
        assertThat(file("players.jsonl")).doesNotExist();
        assertThat(history.lines()).isEmpty();
    }

    @Test
    void discardingAlsoDeletesWhatACrashLeftWhileWriting() throws IOException {
        LocalHistory history = open();
        Files.createDirectories(directory());
        for (String name : List.of("logs.jsonl.tmp", "players.jsonl.tmp", "metrics.jsonl.tmp")) {
            Files.writeString(file(name), "Notch");
        }
        history.discard(directory());
        history.shutdown();
        assertThat(directory()).isEmptyDirectory();
    }

    @Test
    void anotherServerAfterDiscardStartsEmptyAndKeepsCounting() {
        LocalHistory history = open();
        long last = history.line(START, Level.INFO, "one", null, null);
        history.discard(directory());
        history.open(directory(), "01JOTHERSERVER000000000000");
        settle(history);
        assertThat(history.lines()).isEmpty();
        assertThat(history.line(START, Level.INFO, "two", null, null)).isEqualTo(last + 1);
    }

    @Test
    void stoppingKeepsTheEntriesForTheSameServer() throws IOException {
        LocalHistory history = open();
        long last = history.line(START, Level.INFO, "one", null, null);
        history.stop();
        assertThat(history.line(START, Level.INFO, "unlinked", null, null)).isZero();
        history.player("join", player("Notch"), START);
        settle(history);
        assertThat(Files.readString(file("logs.jsonl"))).contains("one");

        history.open(directory(), SERVER);
        settle(history);
        assertThat(history.line(START, Level.INFO, "two", null, null)).isEqualTo(last + 1);
        settle(history);
        assertThat(Files.readString(file("logs.jsonl"))).containsOnlyOnce("one").containsOnlyOnce("two")
                .doesNotContain("unlinked");
        assertThat(history.events()).isEmpty();
    }

    @Test
    void stoppingKeepsAHistoryThatIsOnlyInMemory() {
        LocalHistory history = new LocalHistory(now::get);
        opened.add(history);
        history.open(null, SERVER);
        settle(history);
        history.line(START, Level.INFO, "one", null, null);
        history.stop();
        history.open(null, SERVER);
        settle(history);
        assertThat(history.lines()).hasSize(1);
    }

    @Test
    void anotherServerAfterStoppingFindsNothingOfTheFirst() {
        LocalHistory history = open();
        long last = history.line(START, Level.INFO, "one", null, null);
        history.player("join", player("Notch"), START);
        settle(history);
        history.stop();
        history.open(directory(), "01JOTHERSERVER000000000000");
        settle(history);
        assertThat(file("logs.jsonl")).doesNotExist();
        assertThat(file("players.jsonl")).doesNotExist();
        assertThat(history.lines()).isEmpty();
        assertThat(history.line(START, Level.INFO, "two", null, null)).isEqualTo(last + 1);
    }

    @Test
    void anotherServerAfterARestartRemovesTheOldEntriesFromDisk() throws IOException {
        LocalHistory first = open();
        first.line(START, Level.INFO, "one", null, null);
        first.stop();
        first.shutdown();
        assertThat(Files.readString(file("logs.jsonl"))).contains("one");

        LocalHistory second = new LocalHistory(now::get);
        opened.add(second);
        second.open(directory(), "01JOTHERSERVER000000000000");
        settle(second);
        assertThat(Files.readString(file("logs.jsonl"))).doesNotContain("one").doesNotContain(SERVER);
    }

    @Test
    void discardingDeletesTheFilesOfAnEarlierRunWithoutALink() {
        LocalHistory first = open();
        first.line(START, Level.INFO, "one", null, null);
        first.stop();
        first.shutdown();
        assertThat(file("logs.jsonl")).exists();

        LocalHistory second = new LocalHistory(now::get);
        opened.add(second);
        second.discard(directory());
        second.shutdown();
        assertThat(file("logs.jsonl")).doesNotExist();
    }

    @Test
    void nothingIsWrittenBeforeAServerIsLinked() {
        LocalHistory history = new LocalHistory(now::get);
        opened.add(history);
        assertThat(history.line(START, Level.INFO, "one", null, null)).isZero();
        history.player("join", player("Notch"), START);
        history.shutdown();
        assertThat(directory()).doesNotExist();
    }

    @Test
    void aStackTraceIsRenderedOnceAndNeverOnTheLoggingThread() {
        LocalHistory history = open();
        AtomicInteger rendered = new AtomicInteger();
        List<Thread> threads = new ArrayList<>();
        history.line(START, Level.SEVERE, "failed", () -> {
            rendered.incrementAndGet();
            threads.add(Thread.currentThread());
            return "stack";
        }, null);
        settle(history);
        history.lines().getFirst().json();
        assertThat(rendered).hasValue(1);
        assertThat(threads).doesNotContain(Thread.currentThread());
    }

    @Test
    void loggingDoesNotWaitForTheDisk() throws InterruptedException {
        LocalHistory history = open();
        CountDownLatch release = new CountDownLatch(1);
        history.run(() -> {
            try {
                release.await();
            } catch (InterruptedException stop) {
                Thread.currentThread().interrupt();
            }
        });
        for (int i = 0; i < 6000; i++) {
            assertThat(history.line(START, Level.INFO, "line " + i, null, null)).isPositive();
        }
        assertThat(history.lines()).hasSize(5000);
        release.countDown();
    }

    @Test
    void aLongLineIsCutAndUnpairedSurrogatesDoNotStopTheWriter() throws IOException {
        LocalHistory history = open();
        history.line(START, Level.INFO, "界".repeat(50_000), null, "01JCMD00000000000000000000");
        history.line(START, Level.INFO, "bad \ud800 half", null, null);
        settle(history);
        String longest = history.lines().getFirst().json();
        assertThat(longest.getBytes(StandardCharsets.UTF_8).length).isBetween(8000, 8192);
        assertThat(json(history.lines().getFirst()).get("message").getAsString()).endsWith("…[truncated]");
        assertThat(Files.readString(file("logs.jsonl"))).contains("bad ? half");
    }

    private LocalHistory open() {
        LocalHistory history = new LocalHistory(now::get);
        opened.add(history);
        history.open(directory(), SERVER);
        settle(history);
        assertThat(history.recording()).isTrue();
        return history;
    }

    /** Waits until everything handed over so far is stored and written. */
    static void settle(LocalHistory history) {
        CountDownLatch done = new CountDownLatch(1);
        history.run(() -> {
            history.flush();
            done.countDown();
        });
        try {
            assertThat(done.await(20, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException stop) {
            Thread.currentThread().interrupt();
            throw new AssertionError(stop);
        }
    }

    private Path directory() {
        return temp.resolve("history");
    }

    private Path file(String name) {
        return directory().resolve(name);
    }

    private static JsonObject json(HistoryJournal.Entry entry) {
        return JsonParser.parseString(entry.json()).getAsJsonObject();
    }

    private static JsonObject player(String name) {
        return AgentEventEncoders.playerRef(UUID, name);
    }

    private static JsonObject point(long at, int players) {
        JsonObject point = new JsonObject();
        point.addProperty("at", at - at % 60_000L);
        point.addProperty("playerCount", players);
        point.addProperty("tps", 19.98);
        point.addProperty("cpuPercent", 12.5);
        point.addProperty("memUsedMb", 512);
        return point;
    }
}
