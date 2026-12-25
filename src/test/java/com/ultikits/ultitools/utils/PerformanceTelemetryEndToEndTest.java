package com.ultikits.ultitools.utils;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;

/**
 * The {@code performance} object of {@code status} and of the stored minutes, through the production wiring. The
 * in-process gateway checks every frame against its schema, but not whether an optional field needed a capability
 * it refused, so the refusal is asserted here.
 */
@DisplayName("Tick time, entities and chunks on the panel connection")
@Timeout(value = 120, unit = TimeUnit.SECONDS)
@ExtendWith(TestHelper.UltiToolsStateExtension.class)
class PerformanceTelemetryEndToEndTest {

    private static final String CAPABILITY = "telemetry:performance";
    private static final Set<String> KNOWN_BY_ALL = Set.of("at", "playerCount", "tps", "cpuPercent", "memUsedMb");

    @TempDir
    Path temp;

    private V2StubSession session;

    @BeforeEach
    void setUp() {
        MockBukkitHelper.ensureCleanState();
        ServerMock server = MockBukkit.mock();
        session = new V2StubSession(temp, server).onDemand();
    }

    @AfterEach
    void tearDown() throws Exception {
        session.close();
        MockBukkitHelper.safeUnmock();
    }

    @Test
    void aGatewayThatAcceptsItGetsThemInStatusAndHistoryAndOldPointsStayWithout() throws Exception {
        long old = storeOldPoint();
        long newer = storeNewPoint();
        session.start(null);
        assertThat(helloCapabilities()).contains(CAPABILITY);
        session.pass(1500);

        assertThat(newStatus().getAsJsonObject("performance").keySet())
                .containsExactlyInAnyOrder("msptAvg", "msptMax", "entities", "loadedChunks");
        JsonArray points = points(old, newer);
        assertThat(points).hasSize(2);
        assertThat(points.get(0).getAsJsonObject().keySet()).isEqualTo(KNOWN_BY_ALL);
        assertThat(points.get(1).getAsJsonObject().getAsJsonObject("performance").toString())
                .isEqualTo("{\"msptAvg\":38.42,\"msptMax\":112.5,\"entities\":1834,\"loadedChunks\":2116}");
    }

    @Test
    void aLoadedServerKeepsItsTpsAndShowsItsTickTime() throws Exception {
        session.start(null);
        for (int tick = 0; tick < 19; tick++) {
            session.tick(40.0);
        }
        session.tick(47.456);
        session.pass(1500);
        JsonObject status = newStatus();
        // The stub's once-a-second timer runs on the wall clock and is a few milliseconds late.
        assertThat(status.get("tps").getAsDouble()).isGreaterThan(18.0);
        assertThat(status.getAsJsonObject("performance").get("msptAvg").getAsDouble()).isEqualTo(40.37);
        assertThat(status.getAsJsonObject("performance").get("msptMax").getAsDouble()).isEqualTo(47.46);
    }

    @Test
    void aSwitchedOffMonitoringSendsNothingButStillDeclaresTheVersion() throws Exception {
        session.config().set("ultipanel.capabilities.monitoring", false);
        session.start(null);
        session.pass(1500);
        assertThat(helloCapabilities()).contains(CAPABILITY).doesNotContain("telemetry");
        assertThat(session.stub().gateway().received("status")).isEmpty();
    }

    @Test
    void aGatewayThatDoesNotAcceptItGetsNoneOfThem() throws Exception {
        long old = storeOldPoint();
        long newer = storeNewPoint();
        session.refuse(CAPABILITY);
        session.start(null);
        session.pass(1500);
        assertWithout(old, newer);
    }

    @Test
    void anOldGatewayThenANewOne() throws Exception {
        long old = storeOldPoint();
        long newer = storeNewPoint();
        session.refuse(CAPABILITY);
        session.start(null);
        session.pass(1500);
        assertWithout(old, newer);

        session.refuse();
        reconnect();
        assertWith(old, newer);
        assertThat(session.tickBindings()).as("a reconnect must not count every tick twice").isEqualTo(1);
    }

    @Test
    void aNewGatewayThenAnOldOne() throws Exception {
        long old = storeOldPoint();
        long newer = storeNewPoint();
        session.start(null);
        session.pass(1500);
        assertWith(old, newer);

        session.refuse(CAPABILITY);
        reconnect();
        assertWithout(old, newer);
    }

    private void assertWith(long old, long newer) throws InterruptedException {
        assertThat(newStatus().has("performance")).isTrue();
        assertThat(points(old, newer).get(1).getAsJsonObject().has("performance")).isTrue();
    }

    private void assertWithout(long old, long newer) throws InterruptedException {
        assertThat(newStatus().has("performance")).isFalse();
        JsonArray points = points(old, newer);
        assertThat(points).hasSize(2)
                .allSatisfy(point -> assertThat(point.getAsJsonObject().keySet()).isEqualTo(KNOWN_BY_ALL));
    }

    /** Closes the connection from the gateway's side and waits until the same process is connected again. */
    private void reconnect() throws InterruptedException {
        int hellos = session.stub().gateway().received("hello").size();
        session.stub().gateway().closeConnectionsUsing(V2StubSession.CREDENTIAL, 1000, "test");
        session.reply("hello", hellos + 1);
        session.await(() -> CloudAuthManager.status().isConnected(), "connected again");
        session.pass(1500);
    }

    /** Asks for one status on the current connection. */
    private JsonObject newStatus() throws InterruptedException {
        int before = session.stub().gateway().received("status").size();
        session.send("snapshot.request", null, JsonParser.parseString("{\"targets\":[\"status\"]}").getAsJsonObject());
        return session.reply("status", before + 1).getAsJsonObject("payload");
    }

    private JsonArray points(long from, long to) throws InterruptedException {
        int before = session.stub().gateway().received("history.request.result").size();
        session.send("history.request", "metrics-hour", JsonParser.parseString("{\"kind\":\"metrics\",\"from\":" + from
                + ",\"to\":" + to + ",\"limit\":5040}").getAsJsonObject());
        return session.reply("history.request.result", before + 1).getAsJsonObject("payload").getAsJsonObject("data")
                .getAsJsonArray("points");
    }

    private List<String> helloCapabilities() {
        return session.stub().gateway().received("hello").getLast().getAsJsonObject("payload")
                .getAsJsonArray("capabilities").asList().stream().map(name -> name.getAsString()).toList();
    }

    /** Stores a minute as 7.10 wrote it. @return its time */
    private long storeOldPoint() throws IOException {
        return store(10, "");
    }

    private long storeNewPoint() throws IOException {
        return store(5, ",\"performance\":{\"msptAvg\":38.42,\"msptMax\":112.5,\"entities\":1834,"
                + "\"loadedChunks\":2116}");
    }

    private long store(int minutesAgo, String performance) throws IOException {
        Path file = session.serverRoot().resolve(".ultikits/history/metrics.jsonl");
        Files.createDirectories(file.getParent());
        if (!Files.exists(file)) {
            Files.writeString(file, "{\"version\":1,\"serverId\":\"" + V2StubSession.SERVER_ID + "\",\"lastSeq\":0}\n");
        }
        long at = System.currentTimeMillis() / 60_000L * 60_000L - minutesAgo * 60_000L;
        Files.writeString(file, "{\"at\":" + at + ",\"playerCount\":3,\"tps\":19.5,\"cpuPercent\":12.5,"
                + "\"memUsedMb\":1024" + performance + "}\n", java.nio.file.StandardOpenOption.APPEND);
        return at;
    }
}
