package com.ultikits.ultitools.utils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.google.gson.JsonArray;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.ultikits.ultitools.contract.ContractFixtures;
import com.ultikits.ultitools.contract.RecordingChannel;
import com.ultikits.ultitools.websocket.CloudChannel;
import com.ultikits.ultitools.websocket.CloudLimits;
import com.ultikits.ultitools.websocket.CloudRequest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.IntStream;
import org.bukkit.Chunk;
import org.bukkit.Material;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/** Every answer is framed by the production {@link FramedChannel}, and that exact frame is checked with the schema. */
@DisplayName("server.scan: the fullest loaded chunks, a little every tick")
@Timeout(value = 60, unit = TimeUnit.SECONDS)
class ServerScanHandlerTest {

    private static final long NOW = 1_766_649_600_000L;

    private final ScanWorldFixture server = new ScanWorldFixture();
    private final RecordingChannel wire = new RecordingChannel();
    private final AtomicBoolean connected = new AtomicBoolean(true);
    private final AtomicBoolean monitoring = new AtomicBoolean(true);
    private final List<Runnable> ticking = new CopyOnWriteArrayList<>();
    private final ScheduledExecutorService timers = mock(ScheduledExecutorService.class);
    private final ScheduledFuture<?> limitTimer = mock(ScheduledFuture.class);
    private final AtomicReference<Runnable> limit = new AtomicReference<>();
    private long now = NOW;
    private int started;
    private ServerScanHandler scans;

    @BeforeEach
    void setUp() {
        when(timers.schedule(any(Runnable.class), eq(20_000L), eq(TimeUnit.MILLISECONDS))).thenAnswer(call -> {
            limit.set(call.getArgument(0));
            return limitTimer;
        });
        doAnswer(call -> {
            call.<Runnable>getArgument(0).run();
            return null;
        }).when(timers).execute(any());
        scans = new ServerScanHandler(task -> {
            started++;
            ticking.add(task);
            return () -> ticking.remove(task);
        }, monitoring::get, timers, () -> List.copyOf(server.worlds), () -> now, server.nanos::get);
    }

    private static CloudChannel channel(RecordingChannel wire, AtomicBoolean open) {
        return new FramedChannel(wire::accept, open::get, CloudLimits::defaults, Ulid::next, () -> NOW);
    }

    private String request() {
        return request(channel(wire, connected));
    }

    private String request(CloudChannel channel) {
        String id = Ulid.next();
        scans.handle(new CloudRequest(id, "server.scan", NOW, null, new JsonObject()), channel);
        return id;
    }

    /** Runs one server tick and returns how long the scan held it, by the fake clock. */
    private long tick() {
        long before = server.nanos.get();
        ticking.forEach(Runnable::run);
        long used = server.nanos.get() - before;
        server.nanos.addAndGet(TimeUnit.MILLISECONDS.toNanos(50) - used);
        return used;
    }

    private void runToEnd() {
        for (int i = 0; !ticking.isEmpty(); i++) {
            assertThat(i).as("ticks").isLessThan(1_000_000);
            tick();
        }
    }

    private List<JsonObject> frames(String type) {
        return wire.frames().stream().filter(frame -> type.equals(frame.get("type").getAsString())).toList();
    }

    private JsonObject onlyPayload() {
        assertThat(frames("server.scan.result")).hasSize(1);
        return frames("server.scan.result").get(0).getAsJsonObject("payload");
    }

    private JsonObject data() {
        JsonObject payload = onlyPayload();
        assertThat(payload.get("status").getAsString()).isEqualTo("ok");
        return payload.getAsJsonObject("data");
    }

    private static List<String> places(JsonObject data) {
        List<String> places = new ArrayList<>();
        data.getAsJsonArray("chunks").forEach(entry -> {
            JsonObject chunk = entry.getAsJsonObject();
            places.add(chunk.get("world").getAsString() + " " + chunk.get("x") + " " + chunk.get("z"));
        });
        return places;
    }

    private void assertStopped() {
        assertThat(ticking).as("tasks on the server thread").isEmpty();
        verify(limitTimer).cancel(false);
    }

    @Test
    @DisplayName("500 cows in one chunk: it is first, with its coordinates, its types and a place to teleport to")
    void findsTheFullestChunk() {
        var world = server.world("world");
        world.chunk(0, 0).entities(EntityType.ZOMBIE, 40).block(Material.CHEST);
        var farm = world.chunk(-12, 40).entities(EntityType.COW, 500).entities(EntityType.PLAYER, 1);
        IntStream.range(0, 3).forEach(i -> farm.block(Material.CHEST));
        farm.block(Material.OAK_SIGN);
        world.chunk(5, 5);
        server.world("world_nether").chunk(1, 1).entities(EntityType.COW, 2);

        String id = request();
        runToEnd();

        assertThat(frames("server.scan.result").get(0).get("replyTo").getAsString()).isEqualTo(id);
        JsonObject data = data();
        assertThat(places(data)).containsExactly("world -12 40", "world 0 0", "world_nether 1 1");
        assertThat(data.getAsJsonArray("chunks").get(0).toString()).isEqualTo("{\"world\":\"world\",\"x\":-12,\"z\":40,"
                + "\"entities\":501,\"blockEntities\":4,\"top\":[{\"type\":\"minecraft:cow\",\"count\":500},"
                + "{\"type\":\"minecraft:chest\",\"count\":3},{\"type\":\"minecraft:oak_sign\",\"count\":1},"
                + "{\"type\":\"minecraft:player\",\"count\":1}],\"at\":{\"x\":-184.5,\"y\":64.0,\"z\":647.25}}");
        assertThat(data.get("entities").toString()).isEqualTo("[{\"type\":\"minecraft:cow\",\"count\":502},"
                + "{\"type\":\"minecraft:zombie\",\"count\":40},{\"type\":\"minecraft:player\",\"count\":1}]");
        assertThat(data.get("blockEntities").toString()).isEqualTo("[{\"type\":\"minecraft:chest\",\"count\":4},"
                + "{\"type\":\"minecraft:oak_sign\",\"count\":1}]");
        assertThat(data.get("complete").getAsBoolean()).isTrue();
        assertThat(data.get("chunksScanned").getAsInt()).isEqualTo(4);
        assertThat(data.get("chunksTotal").getAsInt()).isEqualTo(4);
        assertThat(data.get("startedAt").getAsLong()).isEqualTo(NOW);
        assertThat(server.chunkLoads).isZero();
        assertStopped();
    }

    @Test
    @DisplayName("nothing runs before the first request and nothing is left after the answer")
    void runsOnlyOnRequest() {
        server.world("world").chunk(0, 0);
        assertThat(started).isZero();
        verify(timers, times(0)).schedule(any(Runnable.class), anyLong(), any());
        request();
        assertThat(ticking).hasSize(1);
        runToEnd();
        assertStopped();
        limit.get().run();
        assertThat(frames("server.scan.result")).as("a late limit answers nothing").hasSize(1);
    }

    @Test
    @DisplayName("10,000 chunks are spread over ticks of about 2 ms each")
    void spreadsManyChunks() {
        var world = server.world("world");
        for (int i = 0; i < 10_000; i++) {
            world.chunk(i % 100, i / 100).entities(EntityType.COW, 1);
        }
        request();
        long longest = 0;
        int ticks = 0;
        while (!ticking.isEmpty()) {
            longest = Math.max(longest, tick());
            ticks++;
        }
        assertThat(longest).isLessThan(TimeUnit.MICROSECONDS.toNanos(2_050));
        assertThat(ticks).isBetween(20, 60);
        assertThat(data().get("chunksScanned").getAsInt()).isEqualTo(10_000);
        assertThat(data().get("complete").getAsBoolean()).isTrue();
        List<JsonObject> progress = frames("op.progress");
        assertThat(progress).isNotEmpty();
        assertThat(progress.get(0).getAsJsonObject("payload").get("total").getAsInt()).isEqualTo(10_000);
        assertThat(progress.get(0).getAsJsonObject("payload").get("done").getAsInt()).isBetween(1, 9_999);
    }

    @Test
    @DisplayName("the budget also holds inside one chunk with 20,000 entities and 20,000 block entities")
    void spreadsOneHugeChunk() {
        var chunk = server.world("world").chunk(3, 4).entities(EntityType.COW, 20_000);
        IntStream.range(0, 20_000).forEach(i -> chunk.block(Material.HOPPER));
        request();
        long longest = 0;
        int ticks = 0;
        while (!ticking.isEmpty()) {
            longest = Math.max(longest, tick());
            ticks++;
        }
        assertThat(longest).isLessThan(TimeUnit.MICROSECONDS.toNanos(2_050));
        assertThat(ticks).isBetween(20, 25);
        JsonObject found = data().getAsJsonArray("chunks").get(0).getAsJsonObject();
        assertThat(found.get("entities").getAsInt()).isEqualTo(20_000);
        assertThat(found.get("blockEntities").getAsInt()).isEqualTo(20_000);
        assertThat(server.openedChunks).as("the chunk is read from the server once").isEqualTo(1);
    }

    @Test
    @DisplayName("at the limit the part found so far is sent, with the chunk being counted, as incomplete")
    void answersAtTheLimit() {
        var world = server.world("world");
        world.chunk(0, 0).entities(EntityType.ZOMBIE, 10);
        world.chunk(1, 0).entities(EntityType.COW, 5_000);
        world.chunk(2, 0).entities(EntityType.PIG, 5);
        request();
        tick();
        server.nanos.addAndGet(TimeUnit.SECONDS.toNanos(20) - TimeUnit.MILLISECONDS.toNanos(50));
        limit.get().run();

        JsonObject data = data();
        assertThat(data.get("complete").getAsBoolean()).isFalse();
        assertThat(data.get("durationMs").getAsLong()).isEqualTo(20_000);
        assertThat(data.get("chunksScanned").getAsInt()).isEqualTo(1);
        assertThat(data.get("chunksTotal").getAsInt()).isEqualTo(3);
        assertThat(places(data)).containsExactly("world 1 0", "world 0 0");
        assertThat(data.getAsJsonArray("chunks").get(0).getAsJsonObject().get("entities").getAsInt())
                .isBetween(1_500, 2_100);
        assertStopped();
    }

    @Test
    @DisplayName("a server thread that never gets to the scan does not delay the answer")
    void answersWithoutASingleTick() {
        server.world("world").chunk(0, 0).entities(EntityType.COW, 5);
        request();
        limit.get().run();
        JsonObject data = data();
        assertThat(data.get("complete").getAsBoolean()).isFalse();
        assertThat(data.get("chunksTotal").getAsInt()).isZero();
        assertThat(data.getAsJsonArray("chunks")).isEmpty();
        assertStopped();
    }

    @Test
    @DisplayName("the limit is the contract's timing.scanLimitMs")
    void limitIsTheContracts() {
        assertThat(ContractFixtures.text("PROTOCOL.md"))
                .contains("| `timing.scanLimitMs` | " + ServerScanHandler.LIMIT_MS + " |");
    }

    @Test
    @DisplayName("a request during a scan starts none; each request gets the same result under its own id")
    void sharesTheRunningScan() {
        server.world("world").chunk(0, 0).entities(EntityType.COW, 5_000);
        String first = request();
        tick();
        RecordingChannel other = new RecordingChannel();
        String second = request(channel(other, new AtomicBoolean(true)));
        runToEnd();

        assertThat(started).isEqualTo(1);
        verify(timers, times(1)).schedule(any(Runnable.class), anyLong(), any());
        JsonObject result = frames("server.scan.result").get(0);
        assertThat(result.get("replyTo").getAsString()).isEqualTo(first);
        assertThat(other.frames()).hasSize(1);
        assertThat(other.frames().get(0).get("replyTo").getAsString()).isEqualTo(second);
        assertThat(other.frames().get(0).get("payload")).isEqualTo(result.get("payload"));

        request();
        assertThat(started).as("a request after the answer starts a new scan").isEqualTo(2);
    }

    @Test
    @DisplayName("chunks and worlds that unload during the scan are not loaded again and cost no error")
    void survivesUnloads() {
        var world = server.world("world");
        var half = world.chunk(0, 0).entities(EntityType.COW, 1);
        IntStream.range(0, 5_000).forEach(i -> half.block(Material.CHEST));
        world.chunk(1, 0).block(Material.CHEST);
        world.chunk(2, 0).entities(EntityType.PIG, 3).block(Material.CHEST);
        var gone = server.world("gone");
        gone.chunk(0, 0).entities(EntityType.ZOMBIE, 9).block(Material.CHEST);

        request();
        tick();
        world.loaded.remove(List.of(0, 0));
        world.loaded.remove(List.of(1, 0));
        server.worlds.remove(gone.world);
        runToEnd();

        assertThat(server.chunkLoads).as("chunks loaded by the scan").isZero();
        JsonObject data = data();
        assertThat(places(data)).containsExactly("world 0 0", "world 2 0");
        assertThat(data.get("complete").getAsBoolean()).isTrue();
        assertThat(data.get("chunksScanned").getAsInt()).isEqualTo(4);
        assertThat(data.get("entities").toString()).doesNotContain("zombie");
    }

    @Test
    @DisplayName("a world that unloads before its chunks are listed is left out")
    void survivesAWorldUnloadBeforeListing() {
        var first = server.world("first");
        first.chunk(0, 0).entities(EntityType.COW, 1);
        var second = server.world("second");
        second.chunk(0, 0).entities(EntityType.PIG, 1);
        ChunkCensus census = new ChunkCensus(() -> List.copyOf(server.worlds));
        census.newTick();
        census.step();
        server.worlds.remove(second.world);
        census.newTick();
        while (census.step()) {
            census.newTick();
        }
        JsonObject data = new JsonObject();
        census.finish(data);
        assertThat(places(data)).containsExactly("first 0 0");
        assertThat(data.get("chunksTotal").getAsInt()).isEqualTo(1);
    }

    @Test
    @DisplayName("a block entity broken while its chunk is counted is not reported as air")
    void skipsBrokenBlockEntities() {
        Material[] chest = {Material.CHEST};
        server.world("world").chunk(0, 0).entities(EntityType.COW, 3_000).block(Material.HOPPER).block(chest);
        request();
        tick();
        chest[0] = Material.AIR;
        runToEnd();
        assertThat(data().get("blockEntities").toString())
                .isEqualTo("[{\"type\":\"minecraft:hopper\",\"count\":1}]");
    }

    @Test
    @DisplayName("ties are ordered by world, x and z, and types by id, whatever order the server lists them in")
    void ordersTies() {
        var b = server.world("b");
        b.chunk(0, 0).entities(EntityType.PIG, 1).entities(EntityType.COW, 1).entities(EntityType.BEE, 1);
        var a = server.world("a");
        a.chunk(2, -1).entities(EntityType.COW, 3);
        a.chunk(-1, 5).entities(EntityType.COW, 3);
        a.chunk(2, -3).entities(EntityType.COW, 3);
        request();
        runToEnd();
        assertThat(places(data())).containsExactly("a -1 5", "a 2 -3", "a 2 -1", "b 0 0");
        assertThat(data().getAsJsonArray("chunks").get(3).getAsJsonObject().get("top").toString()).isEqualTo(
                "[{\"type\":\"minecraft:bee\",\"count\":1},{\"type\":\"minecraft:cow\",\"count\":1},"
                        + "{\"type\":\"minecraft:pig\",\"count\":1}]");
    }

    @Test
    @DisplayName("many types with the same count are listed by id")
    void ordersManyTiedTypes() {
        List<EntityType> types = Arrays.stream(EntityType.values()).filter(type -> type != EntityType.UNKNOWN)
                .limit(60).toList();
        var chunk = server.world("world").chunk(0, 0);
        types.forEach(type -> chunk.entities(type, 1));
        request();
        runToEnd();
        List<String> listed = new ArrayList<>();
        data().getAsJsonArray("entities").forEach(entry ->
                listed.add(entry.getAsJsonObject().get("type").getAsString()));
        assertThat(listed).hasSize(60).isSorted();
    }

    @Test
    @DisplayName("lists stop at 200 types, 25 chunks and 5 types a chunk, keeping the most; what cannot be carried goes")
    void narrowsTheLists() {
        List<Material> many = Arrays.stream(Material.values())
                .filter(type -> !type.isLegacy() && !type.isAir()).limit(230).toList();
        var world = server.world("world");
        for (int i = 0; i < 30; i++) {
            var chunk = world.chunk(i, 0);
            for (int type = 0; type < many.size(); type++) {
                if (type < 7 || i == 29) {
                    for (int n = 0; n < 7 - Math.min(type, 6) + i; n++) {
                        chunk.block(many.get(type));
                    }
                }
            }
        }
        server.world("n".repeat(129)).chunk(0, 0).entities(EntityType.COW, 900);
        server.world("w".repeat(128)).chunk(1_875_000, -1_875_000).entities(EntityType.COW, 901);
        server.world("far").chunk(1_875_001, 0).entities(EntityType.COW, 902);

        request();
        runToEnd();

        JsonObject data = data();
        JsonArray chunks = data.getAsJsonArray("chunks");
        assertThat(chunks).hasSize(25);
        assertThat(places(data)).startsWith("world 29 0", "w".repeat(128) + " 1875000 -1875000", "world 28 0")
                .endsWith("world 6 0").noneMatch(place -> place.startsWith("far") || place.startsWith("n"));
        assertThat(chunks.get(0).getAsJsonObject().getAsJsonArray("top")).hasSize(5);
        assertThat(data.getAsJsonArray("blockEntities")).hasSize(200);
        assertThat(data.getAsJsonArray("blockEntities").get(0).getAsJsonObject().get("type").getAsString())
                .isEqualTo(many.get(0).getKey().toString());
        assertThat(data.getAsJsonArray("entities").get(0).getAsJsonObject().get("count").getAsInt()).isEqualTo(2_703);
    }

    @Test
    @DisplayName("a position outside the contract's range is null, one on its edge is kept")
    void narrowsThePosition() {
        double[][] positions = {{30_000_000, 4_096, -30_000_000}, {0, -2_048, 0}, {30_000_000.5, 0, 0},
                {0, 4_096.5, 0}, {0, -2_048.5, 0}, {0, 0, Double.NaN}};
        var world = server.world("world");
        for (int i = 0; i < positions.length; i++) {
            world.chunk(i, 0).entities.add(server.entity(EntityType.ARROW, positions[i][0], positions[i][1],
                    positions[i][2]));
        }
        request();
        runToEnd();
        JsonArray chunks = data().getAsJsonArray("chunks");
        for (int i = 0; i < positions.length; i++) {
            assertThat(chunks.get(i).getAsJsonObject().get("at").isJsonNull()).as("position " + i).isEqualTo(i > 1);
        }
        assertThat(chunks.get(0).getAsJsonObject().get("at")).isNotEqualTo(JsonNull.INSTANCE);
    }

    @Test
    @DisplayName("counts, times and progress beyond the contract's limits are sent as the limit")
    void narrowsTheNumbers() {
        var world = server.world("world");
        var crowd = world.chunk(0, 0);
        crowd.listed = new Entity[10_000_001];
        Arrays.fill(crowd.listed, server.entity(EntityType.COW, 0, 0, 0));
        var unloaded = server.new TestChunk(world, 9, 9);
        world.listed = new Chunk[10_000_001];
        Arrays.fill(world.listed, unloaded.chunk);
        world.listed[10_000_000] = crowd.chunk;
        now = 253_402_300_800_000L;

        request();
        ticking.forEach(Runnable::run); // a scan step without a fake cost runs to the crowd in one tick
        server.nanos.addAndGet(TimeUnit.SECONDS.toNanos(40));
        runToEnd();

        JsonObject progress = frames("op.progress").get(0).getAsJsonObject("payload");
        assertThat(progress.get("total").getAsInt()).isEqualTo(1_000_000);
        assertThat(progress.get("done").getAsInt()).isEqualTo(999_999);
        JsonObject data = data();
        assertThat(data.get("startedAt").getAsLong()).isEqualTo(253_402_300_799_999L);
        assertThat(data.get("durationMs").getAsInt()).isEqualTo(30_000);
        assertThat(data.get("chunksTotal").getAsInt()).isEqualTo(10_000_000);
        assertThat(data.get("chunksScanned").getAsInt()).isEqualTo(10_000_000);
        assertThat(data.getAsJsonArray("chunks").get(0).getAsJsonObject().get("entities").getAsInt())
                .isEqualTo(10_000_000);
        assertThat(data.getAsJsonArray("entities").get(0).getAsJsonObject().get("count").getAsInt())
                .isEqualTo(10_000_000);
    }

    @Test
    @DisplayName("the scan stops without an answer when nobody who asked is connected any more")
    void stopsWithTheConnection() {
        server.world("world").chunk(0, 0).entities(EntityType.COW, 9_000);
        request();
        RecordingChannel other = new RecordingChannel();
        AtomicBoolean otherOpen = new AtomicBoolean(true);
        request(channel(other, otherOpen));
        tick();
        connected.set(false);
        tick();
        assertThat(ticking).as("someone still waits").hasSize(1);
        otherOpen.set(false);
        tick();
        assertStopped();
        limit.get().run();
        assertThat(wire.frames()).isEmpty();
        assertThat(other.frames()).isEmpty();
    }

    @Test
    @DisplayName("monitoring off: refused with the setting before, during and at the limit of a scan")
    void followsTheSwitch() {
        server.world("world").chunk(0, 0).entities(EntityType.COW, 9_000);
        monitoring.set(false);
        request();
        assertThat(started).isZero();
        assertDisabled();

        monitoring.set(true);
        wire.clear();
        request();
        tick();
        monitoring.set(false);
        assertThat(tick()).as("server time after the switch went off").isZero();
        assertDisabled();
        assertStopped();

        monitoring.set(true);
        wire.clear();
        request();
        monitoring.set(false);
        limit.get().run();
        assertDisabled();
        assertThat(ticking).isEmpty();
    }

    private void assertDisabled() {
        JsonObject payload = onlyPayload();
        assertThat(payload.get("code").getAsString()).isEqualTo("disabled_by_config");
        assertThat(payload.getAsJsonObject("details").get("setting").getAsString())
                .isEqualTo("ultipanel.capabilities.monitoring");
    }

    @Test
    @DisplayName("a server call that fails is answered internal_error and leaves nothing running")
    void answersAFailure() {
        var chunk = server.world("world").chunk(0, 0);
        chunk.listed = new Entity[] {null};
        request();
        runToEnd();
        assertThat(onlyPayload().get("code").getAsString()).isEqualTo("internal_error");
        assertStopped();
        chunk.listed = null;
        wire.clear();
        request();
        runToEnd();
        assertThat(data().get("complete").getAsBoolean()).isTrue();
    }

    @Test
    @DisplayName("shutdown stops the running scan and starts no other")
    void stopsAtShutdown() {
        server.world("world").chunk(0, 0).entities(EntityType.COW, 9_000);
        request();
        tick();
        scans.shutdown();
        assertStopped();
        request();
        limit.get().run();
        assertThat(started).isEqualTo(1);
        assertThat(wire.frames()).isEmpty();
    }

    @Test
    @DisplayName("a request with a field is an invalid message and starts nothing")
    void refusesFields() {
        JsonObject payload = new JsonObject();
        payload.addProperty("world", "world");
        assertThatThrownBy(() -> scans.handle(new CloudRequest(Ulid.next(), "server.scan", NOW, null, payload),
                channel(wire, connected))).isInstanceOf(InvalidFrameException.class);
        assertThat(started).isZero();
    }

    @Test
    @DisplayName("requests, ticks and limits on their own threads: every request gets exactly one answer")
    void answersEveryRequestOnceUnderContention() throws Exception {
        var world = server.world("world");
        IntStream.range(0, 50).forEach(i -> world.chunk(i, 0).entities(EntityType.COW, 20));
        ScheduledExecutorService live = Executors.newSingleThreadScheduledExecutor();
        ScheduledExecutorService early = mock(ScheduledExecutorService.class);
        when(early.schedule(any(Runnable.class), anyLong(), any())).thenAnswer(call ->
                live.schedule(call.<Runnable>getArgument(0), 200, TimeUnit.MICROSECONDS));
        doAnswer(call -> {
            live.execute(call.getArgument(0));
            return null;
        }).when(early).execute(any());
        scans = new ServerScanHandler(task -> {
            ticking.add(task);
            return () -> ticking.remove(task);
        }, () -> true, early, () -> List.copyOf(server.worlds), () -> NOW, server.nanos::get);
        AtomicBoolean running = new AtomicBoolean(true);
        Thread serverThread = new Thread(() -> {
            while (running.get()) {
                ticking.forEach(Runnable::run);
            }
        });
        serverThread.start();
        List<String> ids = new ArrayList<>();
        for (int i = 0; i < 1_000; i++) {
            ids.add(request());
        }
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
        while (frames("server.scan.result").size() < ids.size() && System.nanoTime() < end) {
            Thread.sleep(20);
        }
        running.set(false);
        serverThread.join();
        live.shutdown();
        assertThat(live.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
        assertThat(frames("server.scan.result")).extracting(frame -> frame.get("replyTo").getAsString())
                .containsExactlyInAnyOrderElementsOf(ids);
        assertThat(ticking).isEmpty();
    }
}
