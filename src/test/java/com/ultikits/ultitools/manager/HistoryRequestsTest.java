package com.ultikits.ultitools.manager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.ultikits.ultitools.contract.ContractFixtures;
import com.ultikits.ultitools.contract.RecordingChannel;
import com.ultikits.ultitools.websocket.CloudRequest;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Level;
import java.util.stream.LongStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

/**
 * The pages a panel reads from a server's local history. {@link RecordingChannel} checks every answer against its
 * contract schema.
 */
@Timeout(value = 60, unit = TimeUnit.SECONDS)
class HistoryRequestsTest {

    private static final long START = 1_761_274_800_000L;
    private static final long SEQ = START * 1000;

    @TempDir
    Path temp;

    private final AtomicLong millis = new AtomicLong(START);
    private final RecordingChannel channel = new RecordingChannel();
    private LocalHistory history;
    private HistoryRequests requests;
    private boolean performanceAccepted = true;

    @BeforeEach
    void setUp() {
        history = new LocalHistory(millis::get);
        history.open(temp.resolve("history"), "01JTESTSERVER0000000000000");
        LocalHistoryTest.settle(history);
        requests = new HistoryRequests(history, asked -> asked == channel && performanceAccepted);
    }

    @AfterEach
    void tearDown() {
        history.shutdown();
    }

    @Test
    void anEmptyHistoryAnswersZeroBounds() {
        assertThat(ask("{\"kind\":\"logs\",\"limit\":200}").toString()).isEqualTo("{\"kind\":\"logs\",\"lines\":[],"
                + "\"counts\":{\"DEBUG\":0,\"INFO\":0,\"WARN\":0,\"ERROR\":0,\"CMD\":0},\"earliestSeq\":0,"
                + "\"latestSeq\":0,\"hasMore\":false}");
        assertThat(ask("{\"kind\":\"player_events\",\"limit\":200}").toString()).isEqualTo(
                "{\"kind\":\"player_events\",\"events\":[],\"earliestSeq\":0,\"latestSeq\":0,\"hasMore\":false}");
        assertThat(ask("{\"kind\":\"metrics\",\"from\":0,\"to\":1,\"limit\":1}").toString()).isEqualTo(
                "{\"kind\":\"metrics\",\"points\":[],\"hasMore\":false}");
    }

    @Test
    void theCursorsChooseTheEndThePageStartsFrom() {
        for (int i = 0; i < 10; i++) {
            history.line(START, Level.INFO, "line " + i, null, null);
        }
        assertPage("", 3, true, 0, 1, 2);
        assertPage("\"after\":" + (SEQ + 2) + ",", 3, true, 3, 4, 5);
        assertPage("\"before\":" + (SEQ + 9) + ",", 3, true, 6, 7, 8);
        assertPage("\"before\":" + (SEQ + 3) + ",", 3, false, 0, 1, 2);
        assertPage("\"after\":" + (SEQ + 1) + ",\"before\":" + (SEQ + 4) + ",", 3, false, 2, 3);
        assertPage("\"after\":" + (SEQ + 9) + ",", 3, false);
    }

    @Test
    void theLevelFilterLeavesTheCountsAlone() {
        history.line(START, Level.INFO, "info", null, null);
        history.line(START, Level.WARNING, "warning", null, null);
        history.line(START, Level.SEVERE, "failed", () -> "java.lang.Error", null);
        history.line(START, Level.INFO, "> stop", null, "01JCMD00000000000000000000");
        JsonObject page = ask("{\"kind\":\"logs\",\"levels\":[\"WARN\",\"CMD\"],\"limit\":200}");
        assertThat(seqs(page, "lines")).containsExactly(SEQ + 1, SEQ + 3);
        JsonObject command = page.getAsJsonArray("lines").get(1).getAsJsonObject();
        assertThat(command.get("level").getAsString()).isEqualTo("CMD");
        assertThat(command.get("commandId").getAsString()).isEqualTo("01JCMD00000000000000000000");
        assertThat(page.getAsJsonObject("counts").toString())
                .isEqualTo("{\"DEBUG\":0,\"INFO\":1,\"WARN\":1,\"ERROR\":1,\"CMD\":1}");
        assertThat(page.get("earliestSeq").getAsLong()).isEqualTo(SEQ);
        assertThat(page.get("latestSeq").getAsLong()).isEqualTo(SEQ + 3);
        assertThat(page.get("hasMore").getAsBoolean()).isFalse();
    }

    @Test
    void metricsIncludeBothEndsOfTheRange() {
        for (int minute = 0; minute < 5; minute++) {
            JsonObject point = ContractFixtures.object("fixtures/agent/history.request.result/valid/metrics.json")
                    .getAsJsonObject("payload").getAsJsonObject("data").getAsJsonArray("points").get(0)
                    .getAsJsonObject();
            point.addProperty("at", START + minute * 60_000L);
            history.point(point);
        }
        LocalHistoryTest.settle(history);
        JsonObject page = ask("{\"kind\":\"metrics\",\"from\":" + (START + 60_000L) + ",\"to\":" + (START + 180_000L)
                + ",\"limit\":2}");
        assertThat(page.getAsJsonArray("points")).extracting(point -> point.getAsJsonObject().get("at").getAsLong())
                .containsExactly(START + 60_000L, START + 120_000L);
        assertThat(page.get("hasMore").getAsBoolean()).isTrue();
        page = ask("{\"kind\":\"metrics\",\"from\":" + (START + 60_000L) + ",\"to\":" + (START + 180_000L)
                + ",\"limit\":5040}");
        assertThat(page.getAsJsonArray("points")).hasSize(3);
        assertThat(page.get("hasMore").getAsBoolean()).isFalse();
    }

    @Test
    void theLoadOfAMinuteIsLeftOutForAGatewayThatDidNotAcceptItAndKeptInTheHistory() {
        for (int minute = 0; minute < 3; minute++) {
            history.point(point("metrics-with-performance", minute));
        }
        history.point(point("metrics", 3));
        LocalHistoryTest.settle(history);
        String all = "{\"kind\":\"metrics\",\"from\":" + START + ",\"to\":" + (START + 600_000L) + ",\"limit\":10}";

        performanceAccepted = false;
        assertThat(ask(all).getAsJsonArray("points")).hasSize(4).allSatisfy(point -> assertThat(
                point.getAsJsonObject().keySet()).containsExactly("at", "playerCount", "tps", "cpuPercent",
                "memUsedMb"));
        performanceAccepted = true;
        JsonArray points = ask(all).getAsJsonArray("points");
        assertThat(points.asList().stream().map(point -> point.getAsJsonObject().has("performance")).toList())
                .containsExactly(true, true, true, false);
        assertThat(points.get(0).getAsJsonObject().get("performance"))
                .isEqualTo(point("metrics-with-performance", 0).get("performance"));
    }

    @Test
    void aWeekWithTheLoadOfEveryMinuteFitsItsPages() {
        millis.set(START + 5_100 * 60_000L);
        for (int minute = 0; minute < 5_041; minute++) {
            history.point(point("metrics-with-performance", minute));
        }
        LocalHistoryTest.settle(history);
        JsonObject page = ask("{\"kind\":\"metrics\",\"from\":" + START + ",\"to\":" + (START + 604_800_000L)
                + ",\"limit\":5040}");
        assertThat(frameBytes()).isLessThanOrEqualTo(channel.limits().maxFrameBytes());
        assertThat(page.getAsJsonArray("points")).hasSize(5_040);
        assertThat(page.get("hasMore").getAsBoolean()).isTrue();
    }

    private static JsonObject point(String fixture, int minute) {
        JsonObject point = ContractFixtures.object("fixtures/agent/history.request.result/valid/" + fixture + ".json")
                .getAsJsonObject("payload").getAsJsonObject("data").getAsJsonArray("points").asList().stream()
                .map(JsonElement::getAsJsonObject)
                .filter(stored -> stored.has("performance") == fixture.endsWith("performance")).findFirst()
                .orElseThrow();
        point.addProperty("at", START + minute * 60_000L);
        return point;
    }

    @Test
    void aPageThatWouldNotFitTheFrameLosesItsFarEnd() {
        for (int i = 0; i < 300; i++) {
            history.line(START, Level.INFO, "界".repeat(10_000), null, null);
        }
        JsonObject oldest = ask("{\"kind\":\"logs\",\"limit\":500}");
        assertThat(frameBytes()).isLessThanOrEqualTo(channel.limits().maxFrameBytes());
        assertThat(seqs(oldest, "lines")).hasSizeBetween(100, 299).startsWith(SEQ);
        assertThat(oldest.get("hasMore").getAsBoolean()).isTrue();
        JsonObject newest = ask("{\"kind\":\"logs\",\"before\":" + (SEQ + 300) + ",\"limit\":500}");
        assertThat(seqs(newest, "lines")).hasSizeBetween(100, 299).endsWith(SEQ + 299).isSorted();
        assertThat(newest.get("hasMore").getAsBoolean()).isTrue();
    }

    @Test
    void theNinthWaitingRequestIsRefused() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        history.run(() -> {
            try {
                release.await();
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        });
        for (int i = 0; i < 9; i++) {
            requests.handle(request("{\"kind\":\"logs\",\"limit\":1}"), channel);
        }
        assertThat(channel.frames()).hasSize(1);
        JsonObject refused = channel.frames().getFirst().getAsJsonObject("payload");
        JsonObject expected = ContractFixtures.object("fixtures/agent/history.request.result/valid/busy.json")
                .getAsJsonObject("payload");
        assertThat(refused).isEqualTo(expected);
        release.countDown();
        LocalHistoryTest.settle(history);
        assertThat(channel.frames()).hasSize(9);
        assertThat(ask("{\"kind\":\"logs\",\"limit\":1}").has("lines")).as("the queue has room again").isTrue();
    }

    @Test
    void everyContractExampleIsReadAndEveryInvalidOneRefused() {
        List<ContractFixtures.Fixture> valid = ContractFixtures.validFrames("history.request");
        assertThat(valid).isNotEmpty();
        for (ContractFixtures.Fixture fixture : valid) {
            channel.clear();
            requests.handle(ContractFixtures.request(fixture.frame()), channel);
            LocalHistoryTest.settle(history);
            assertThat(channel.frames().getFirst().getAsJsonObject("payload").get("status").getAsString())
                    .as(fixture.path()).isEqualTo("ok");
        }
        List<ContractFixtures.Fixture> invalid = ContractFixtures.invalidFrames("history.request");
        assertThat(invalid).isNotEmpty();
        for (ContractFixtures.Fixture fixture : invalid) {
            CloudRequest request = ContractFixtures.request(fixture.frame());
            assertThatThrownBy(() -> requests.handle(request, channel)).as(fixture.path())
                    .isInstanceOf(RuntimeException.class);
        }
    }

    private void assertPage(String cursor, int limit, boolean more, long... offsets) {
        JsonObject page = ask("{\"kind\":\"logs\"," + cursor + "\"limit\":" + limit + "}");
        assertThat(seqs(page, "lines")).as(cursor)
                .containsExactlyElementsOf(LongStream.of(offsets).map(offset -> SEQ + offset).boxed().toList());
        assertThat(page.get("hasMore").getAsBoolean()).as(cursor).isEqualTo(more);
        assertThat(page.get("earliestSeq").getAsLong()).isEqualTo(SEQ);
        assertThat(page.get("latestSeq").getAsLong()).isEqualTo(SEQ + 9);
    }

    private JsonObject ask(String payload) {
        channel.clear();
        requests.handle(request(payload), channel);
        LocalHistoryTest.settle(history);
        assertThat(channel.frames()).hasSize(1);
        return channel.frames().getFirst().getAsJsonObject("payload").getAsJsonObject("data");
    }

    private static CloudRequest request(String payload) {
        JsonObject frame = ContractFixtures.object("fixtures/agent/history.request/valid/logs-tail.json");
        frame.add("payload", JsonParser.parseString(payload));
        return ContractFixtures.request(frame);
    }

    private int frameBytes() {
        return channel.frames().getFirst().toString().getBytes(StandardCharsets.UTF_8).length;
    }

    private static List<Long> seqs(JsonObject page, String member) {
        JsonArray entries = page.getAsJsonArray(member);
        return entries.asList().stream().map(JsonElement::getAsJsonObject).map(entry -> entry.get("seq").getAsLong())
                .toList();
    }
}
