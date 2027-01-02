package com.ultikits.ultitools.utils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.destroystokyo.paper.profile.PlayerProfile;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.ultikits.ultitools.contract.RecordingChannel;
import com.ultikits.ultitools.websocket.CloudRequest;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Stream;
import org.bukkit.BanList;
import org.bukkit.Bukkit;
import org.bukkit.Statistic;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

/** Every answer passes through a real FramedChannel and is checked against the vendored 2.4.0 schema. */
@DisplayName("PlayerDirectory: everyone who ever played, by UUID")
@Timeout(value = 90, unit = TimeUnit.SECONDS)
class PlayerDirectoryTest {

    private static final String ID = "01JB2Z8Y3K4M5N6P7Q8R9S0TVX";
    private static final long NOW = System.currentTimeMillis();
    private static final long DAY = 86_400_000L;

    @TempDir
    Path world;

    private ServerMock server;
    private final RecordingChannel recording = new RecordingChannel();
    private final FramedChannel channel = new FramedChannel(recording::accept, recording::isOpen, recording::limits,
            Ulid::next, () -> NOW);
    private final AtomicBoolean monitoring = new AtomicBoolean(true);
    private final AtomicLong longestMainTask = new AtomicLong();
    private Executor mainThread = task -> {
        long begin = System.nanoTime();
        task.run();
        longestMainTask.accumulateAndGet(System.nanoTime() - begin, Math::max);
    };
    private PlayerFiles files;
    private PlayerDirectory directory;

    @BeforeEach
    void setUp() throws Exception {
        MockBukkitHelper.ensureCleanState();
        server = MockBukkit.mock();
        files = new PlayerFiles(() -> world);
        Files.createDirectories(world.resolve("players/data"));
    }

    @AfterEach
    void tearDown() {
        if (directory != null) {
            directory.shutdown();
        }
        MockBukkitHelper.safeUnmock();
    }

    // ------------------------------------------------------------------ helpers

    private JsonObject ask(String type, JsonObject payload) throws InterruptedException {
        if (directory == null) {
            directory = new PlayerDirectory(files, mainThread, listener -> server.getPluginManager()
                    .registerEvents(listener, MockBukkit.createMockPlugin("Host" + System.nanoTime())),
                    monitoring::get);
        }
        int before = recording.frames().size();
        directory.handle(request(type, payload), channel);
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (recording.frames().size() == before) {
            assertThat(System.nanoTime()).as("answered in time").isLessThan(end);
            Thread.sleep(1);
        }
        JsonObject frame = recording.frames().getLast();
        assertThat(frame.get("replyTo").getAsString()).isEqualTo(ID);
        return frame.getAsJsonObject("payload");
    }

    private static CloudRequest request(String type, JsonObject payload) {
        return new CloudRequest(ID, type, NOW, null, payload);
    }

    private static JsonObject query(String text, String filter, String sort, String cursor, int limit) {
        JsonObject payload = new JsonObject();
        payload.addProperty("query", text);
        payload.addProperty("filter", filter);
        payload.addProperty("sort", sort);
        payload.addProperty("cursor", cursor);
        payload.addProperty("limit", limit);
        return payload;
    }

    private JsonObject search(String text, String filter, String sort, String cursor, int limit)
            throws InterruptedException {
        return ask("players.search", query(text, filter, sort, cursor, limit));
    }

    /** One page of the finished directory. */
    private JsonObject page(String text, String filter, String sort, String cursor, int limit)
            throws InterruptedException {
        for (int attempt = 0; attempt < 5000; attempt++) {
            JsonObject payload = search(text, filter, sort, cursor, limit);
            assertThat(payload.get("status").getAsString()).as(payload.toString()).isEqualTo("ok");
            JsonObject data = payload.getAsJsonObject("data");
            if (!data.get("indexing").getAsBoolean()) {
                return data;
            }
            Thread.sleep(5);
        }
        throw new AssertionError("the index never finished");
    }

    private JsonObject get(UUID id) throws InterruptedException {
        JsonObject payload = new JsonObject();
        payload.addProperty("uuid", id.toString());
        return ask("players.get", payload);
    }

    private static List<String> names(JsonObject data) {
        List<String> names = new ArrayList<>();
        data.getAsJsonArray("players").forEach(row -> {
            JsonElement name = row.getAsJsonObject().get("name");
            names.add(name.isJsonNull() ? null : name.getAsString());
        });
        return names;
    }

    private UUID saved(String name, long lastSeen) throws Exception {
        UUID id = UUID.randomUUID();
        PlayerFileFixtures.player(world, id, name, NOW - 100 * DAY, lastSeen, new byte[10]);
        return id;
    }

    private static String code(JsonObject payload) {
        assertThat(payload.get("status").getAsString()).as(payload.toString()).isEqualTo("error");
        return payload.get("code").getAsString();
    }

    private void join(Player player) {
        directory.onJoin(new PlayerJoinEvent(player, (net.kyori.adventure.text.Component) null));
    }

    private void quit(Player player) {
        directory.onQuit(new PlayerQuitEvent(player, (net.kyori.adventure.text.Component) null,
                PlayerQuitEvent.QuitReason.DISCONNECTED));
    }

    // ------------------------------------------------------------------ list

    @Test
    void listsOfflinePlayersNewestFirstAfterThoseOnline() throws Exception {
        UUID older = saved("Older", NOW - 2 * DAY);
        saved("Newer", NOW - DAY);
        server.addPlayer("Online");
        JsonObject data = page(null, "all", "last_seen", null, 50);
        assertThat(names(data)).containsExactly("Online", "Newer", "Older");
        assertThat(data.get("total").getAsInt()).isEqualTo(3);
        assertThat(data.get("nextCursor").isJsonNull()).isTrue();
        assertThat(data.getAsJsonArray("players").get(2).toString()).isEqualTo("{\"uuid\":\"" + older
                + "\",\"name\":\"Older\",\"online\":false,\"firstSeenAt\":" + (NOW - 100 * DAY) + ",\"lastSeenAt\":"
                + (NOW - 2 * DAY) + ",\"op\":false,\"banned\":false}");
        assertThat(names(page(null, "online", "last_seen", null, 50))).containsExactly("Online");
    }

    @Test
    void findsPartOfANameInAnyCaseAndSortsByName() throws Exception {
        saved("charlie", NOW);
        saved("Bob_charl", NOW - DAY);
        saved("alice", NOW - 2 * DAY);
        assertThat(names(page("CHARL", "all", "name", null, 50))).containsExactly("Bob_charl", "charlie");
        assertThat(names(page("", "all", "name", null, 50))).containsExactly("alice", "Bob_charl", "charlie");
        assertThat(page("nobody", "all", "name", null, 50).get("total").getAsInt()).isZero();
    }

    @Test
    void readsTheFoldersOfAServerBefore26Dot1() throws Exception {
        UUID id = saved("Veteran", NOW - DAY);
        PlayerFileFixtures.statistics(world, id, "{\"minecraft:play_time\":1200,\"minecraft:deaths\":3}");
        Files.move(world.resolve("players/data"), world.resolve("playerdata"));
        Files.move(world.resolve("players/stats"), world.resolve("stats"));
        assertThat(files.ids()).containsExactly(id);
        assertThat(files.exists(id)).isTrue();
        assertThat(files.read(id).name()).isEqualTo("Veteran");
        assertThat(files.statistics(id).playSeconds()).isEqualTo(60);
        assertThat(files.statistics(id).deaths()).isEqualTo(3);
    }

    @Test
    void joiningUnderANewNameKeepsOneEntryWithTheNewName() throws Exception {
        UUID id = saved("OldName", NOW - DAY);
        assertThat(names(page(null, "all", "name", null, 50))).containsExactly("OldName");
        PlayerMock renamed = new PlayerMock(server, "NewName", id);
        join(renamed);
        JsonObject online = page(null, "all", "name", null, 50);
        assertThat(names(online)).containsExactly("NewName");
        assertThat(online.getAsJsonArray("players").get(0).getAsJsonObject().get("online").getAsBoolean()).isTrue();
        quit(renamed);
        JsonObject row = page("newname", "all", "name", null, 50).getAsJsonArray("players").get(0).getAsJsonObject();
        assertThat(row.get("online").getAsBoolean()).isFalse();
        assertThat(row.get("lastSeenAt").getAsLong()).isGreaterThanOrEqualTo(NOW);
        assertThat(names(page("oldname", "all", "name", null, 50))).isEmpty();
    }

    @Test
    void theRegisteredListenerSeesJoinsAndQuits() throws Exception {
        page(null, "all", "name", null, 50);
        PlayerMock player = server.addPlayer("Late");
        assertThat(names(page(null, "online", "name", null, 50))).containsExactly("Late");
        player.disconnect();
        assertThat(names(page(null, "online", "name", null, 50))).isEmpty();
        assertThat(names(page(null, "all", "name", null, 50))).containsExactly("Late");
    }

    @Test
    void operatorsAndBansAreTheCurrentOnes() throws Exception {
        UUID id = saved("Target", NOW - DAY);
        saved("Other", NOW - DAY);
        assertThat(names(page(null, "op", "name", null, 50))).isEmpty();
        assertThat(names(page(null, "banned", "name", null, 50))).isEmpty();
        PlayerProfile profile = Bukkit.createProfile(id, "Target");
        BanList<PlayerProfile> bans = Bukkit.getBanList(BanList.Type.PROFILE);
        bans.addBan(profile, "griefing", (Date) null, "Console");
        PlayerMock operator = new PlayerMock(server, "Target", id); // MockBukkit only knows operators it has seen
        server.addPlayer(operator);
        operator.disconnect();
        operator.setOp(true);
        assertThat(names(page(null, "op", "name", null, 50))).containsExactly("Target");
        JsonObject row = page(null, "banned", "name", null, 50).getAsJsonArray("players").get(0).getAsJsonObject();
        assertThat(row.get("name").getAsString()).isEqualTo("Target");
        assertThat(row.get("op").getAsBoolean()).isTrue();
        assertThat(row.get("banned").getAsBoolean()).isTrue();
        bans.pardon(profile);
        assertThat(names(page(null, "banned", "name", null, 50))).isEmpty();
    }

    @Test
    void aDamagedFileAndAnUnusableNameAreStillListed() throws Exception {
        UUID damaged = UUID.randomUUID();
        PlayerFileFixtures.write(world.resolve("players/data/" + damaged + ".dat"), new byte[]{1, 2, 3});
        PlayerFileFixtures.write(world.resolve("players/data/" + damaged + "_corrupted_x.dat"), new byte[]{1});
        UUID spaced = saved("has space", NOW - DAY);
        UUID tooLong = saved("n".repeat(33), NOW - DAY);
        UUID longest = saved("n".repeat(32), NOW - DAY);
        JsonObject data = page(null, "all", "name", null, 50);
        assertThat(names(data)).containsExactly("n".repeat(32), null, null, null);
        assertThat(data.toString()).contains(damaged.toString(), spaced.toString(), tooLong.toString(),
                longest.toString());
        try (var written = Files.list(world.resolve("players/data"))) {
            assertThat(written).as("reading never writes").hasSize(5);
        }
    }

    @Test
    void aNameOnlyAnOfflineModeServerAcceptsIsListedAndFound() throws Exception {
        String name = "\u5C0F\u660E";
        UUID id = saved(name, NOW - DAY);
        assertThat(names(page("\u660E", "all", "name", null, 50))).containsExactly(name);
        assertThat(get(id).getAsJsonObject("data").get("name").getAsString()).isEqualTo(name);
    }

    @Test
    void timesTheContractCannotCarryAreNull() throws Exception {
        UUID last = UUID.randomUUID();
        PlayerFileFixtures.player(world, last, "Last", ServerBan.MAX_TIME, ServerBan.MAX_TIME, new byte[0]);
        UUID after = UUID.randomUUID();
        PlayerFileFixtures.player(world, after, "After", ServerBan.MAX_TIME + 1, ServerBan.MAX_TIME + 1, new byte[0]);
        var rows = page(null, "all", "name", null, 50).getAsJsonArray("players");
        assertThat(rows.get(0).getAsJsonObject().get("firstSeenAt").isJsonNull()).isTrue();
        assertThat(rows.get(0).getAsJsonObject().get("lastSeenAt").isJsonNull()).isTrue();
        assertThat(rows.get(1).getAsJsonObject().get("firstSeenAt").getAsLong()).isEqualTo(ServerBan.MAX_TIME);
        assertThat(rows.get(1).getAsJsonObject().get("lastSeenAt").getAsLong()).isEqualTo(ServerBan.MAX_TIME);
    }

    @Test
    void olderFilesFallBackToLastPlayedAndThenToWhenTheyWereWritten() throws Exception {
        UUID played = UUID.randomUUID();
        PlayerFileFixtures.old(world, played, "Played", NOW - 3 * DAY);
        UUID written = UUID.randomUUID();
        PlayerFileFixtures.old(world, written, "Written", null);
        Files.setLastModifiedTime(world.resolve("players/data/" + written + ".dat"),
                FileTime.fromMillis(1_600_000_000_000L));
        UUID both = UUID.randomUUID();
        PlayerFileFixtures.raw(world, both, out -> {
            PlayerFileFixtures.tag(out, 10, "bukkit");
            PlayerFileFixtures.tag(out, 4, "lastPlayed"); out.writeLong(5);
            out.writeByte(0);
            PlayerFileFixtures.tag(out, 10, "Paper");
            PlayerFileFixtures.tag(out, 4, "LastSeen"); out.writeLong(7);
            out.writeByte(0);
        });
        page(null, "all", "name", null, 50);
        assertThat(lastSeen(played)).isEqualTo(NOW - 3 * DAY);
        assertThat(lastSeen(written)).isEqualTo(1_600_000_000_000L);
        assertThat(lastSeen(both)).as("Paper's own value wins").isEqualTo(7);
    }

    private long lastSeen(UUID id) throws InterruptedException {
        return get(id).getAsJsonObject("data").get("lastSeenAt").getAsLong();
    }

    @Test
    void everythingBeforeThePlayersOwnValuesIsSkippedByItsSize() throws Exception {
        UUID id = UUID.randomUUID();
        int[] widths = {0, 1, 2, 4, 8, 4, 8};
        PlayerFileFixtures.raw(world, id, out -> {
            for (int type = 1; type < widths.length; type++) {
                PlayerFileFixtures.tag(out, 9, "list" + type);
                out.writeByte(type);
                out.writeInt(3);
                out.write(new byte[3 * widths[type]]);
            }
            PlayerFileFixtures.tag(out, 9, "strings");
            out.writeByte(8);
            out.writeInt(2);
            out.writeUTF("one");
            out.writeUTF("");
            PlayerFileFixtures.tag(out, 10, "bukkit");
            PlayerFileFixtures.tag(out, 8, "other"); out.writeUTF("text");
            PlayerFileFixtures.tag(out, 4, "another"); out.writeLong(3);
            PlayerFileFixtures.tag(out, 3, "lastKnownName"); out.writeInt(1);
            PlayerFileFixtures.tag(out, 8, "lastKnownName"); out.writeUTF("Found");
            out.writeByte(0);
        });
        assertThat(files.read(id).name()).isEqualTo("Found");
    }

    @Test
    void aFileNestedWithoutEndOnlyLosesItsOwnValues() throws Exception {
        saved("Good", NOW - DAY);
        PlayerFileFixtures.raw(world, UUID.randomUUID(), out -> {
            PlayerFileFixtures.tag(out, 9, "deep");
            for (int i = 0; i < 1_000_000; i++) {
                out.writeByte(9);
                out.writeInt(1);
            }
        });
        assertThat(names(page(null, "all", "name", null, 50))).containsExactly("Good", null);
    }

    // ------------------------------------------------------------------ paging

    @Test
    void pagesNeitherRepeatNorSkipWhilePeopleComeAndGo() throws Exception {
        List<Player> known = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            known.add(new PlayerMock(server, "P" + i, saved("P" + i, NOW - i * DAY)));
        }
        JsonObject page = page(null, "all", "last_seen", null, 2);
        List<String> seen = new ArrayList<>(names(page));
        join(known.get(5));
        join(new PlayerMock(server, "Brand_new", UUID.randomUUID()));
        page = page(null, "all", "last_seen", page.get("nextCursor").getAsString(), 2);
        seen.addAll(names(page));
        assertThat(page.get("total").getAsInt()).isEqualTo(6);
        join(known.get(0));
        quit(known.get(0));
        page = page(null, "all", "last_seen", page.get("nextCursor").getAsString(), 2);
        seen.addAll(names(page));
        assertThat(page.get("nextCursor").isJsonNull()).isTrue();
        assertThat(seen).containsExactly("P0", "P1", "P2", "P3", "P4", "P5");
        assertThat(page(null, "all", "last_seen", null, 50).get("total").getAsInt()).isEqualTo(7);
    }

    @Test
    void anUnknownForeignOrReplacedCursorIsInvalid() throws Exception {
        for (int i = 0; i < 3; i++) {
            saved("P" + i, NOW - i * DAY);
        }
        String cursor = page(null, "all", "name", null, 1).get("nextCursor").getAsString();
        for (String wrong : List.of("p2", UUID.randomUUID() + ".1", cursor + "00", cursor + "x", "\n")) {
            assertThat(code(search(null, "all", "name", wrong, 1))).as(wrong).isEqualTo("invalid_cursor");
        }
        assertThat(code(search(null, "all", "last_seen", cursor, 1))).isEqualTo("invalid_cursor");
        assertThat(code(search("p", "all", "name", cursor, 1))).isEqualTo("invalid_cursor");
        assertThat(names(page(null, "all", "name", cursor, 1))).as("control").containsExactly("P1");
        for (int i = 0; i < PlayerDirectory.MAX_LISTINGS; i++) {
            page(null, "all", "name", null, 1);
        }
        assertThat(code(search(null, "all", "name", cursor, 1))).isEqualTo("invalid_cursor");
    }

    @Test
    void aCursorInUseIsNotReplacedByOtherListings() throws Exception {
        for (int i = 0; i < 3; i++) {
            saved("P" + i, NOW - i * DAY);
        }
        String cursor = page(null, "all", "name", null, 1).get("nextCursor").getAsString();
        for (int i = 0; i < 3 * PlayerDirectory.MAX_LISTINGS; i++) {
            page(null, "all", "last_seen", null, 1);
            assertThat(names(page(null, "all", "name", cursor, 1))).containsExactly("P1");
        }
    }

    // ------------------------------------------------------------------ indexing

    @Test
    void whileTheIndexIsBuiltAnswersSayIndexingWithoutATotal() throws Exception {
        saved("Slow", NOW - DAY);
        CountDownLatch release = new CountDownLatch(1);
        files = new PlayerFiles(() -> {
            try {
                release.await();
            } catch (InterruptedException stopped) {
                Thread.currentThread().interrupt();
            }
            return world;
        });
        server.addPlayer("A");
        server.addPlayer("B");
        JsonObject data = search(null, "all", "name", null, 1).getAsJsonObject("data");
        assertThat(data.get("indexing").getAsBoolean()).isTrue();
        assertThat(data.get("total").isJsonNull()).isTrue();
        assertThat(names(data)).containsExactly("A");
        release.countDown();
        assertThat(page(null, "all", "name", null, 50).get("total").getAsInt()).isEqualTo(3);
        JsonObject second = search(null, "all", "name", data.get("nextCursor").getAsString(), 1)
                .getAsJsonObject("data");
        assertThat(names(second)).containsExactly("B");
        assertThat(second.get("indexing").getAsBoolean()).as("this listing began before the index was done").isTrue();
        assertThat(second.get("total").isJsonNull()).isTrue();
    }

    @Test
    void aFileReadAfterTheJoinDoesNotReplaceTheOnlineEntry() throws Exception {
        UUID id = saved("OldName", NOW - DAY);
        PlayerMock player = new PlayerMock(server, "NewName", id);
        server.addPlayer(player);
        assertThat(names(page(null, "all", "name", null, 50))).containsExactly("NewName");
    }

    @Test
    void aJoinWhileTheFileIsReadWins() throws Exception {
        UUID id = saved("OldName", NOW - DAY);
        PlayerMock player = new PlayerMock(server, "NewName", id);
        AtomicInteger uses = new AtomicInteger();
        files = new PlayerFiles(() -> {
            if (uses.incrementAndGet() == 2) { // the first use lists the folder, the second opens this file
                join(player);
            }
            return world;
        });
        assertThat(names(page(null, "online", "name", null, 50))).containsExactly("NewName");
    }

    @Test
    void anErrorWhileIndexingIsReportedAndTheNextRequestTriesAgain() throws Exception {
        saved("One", NOW - DAY);
        AtomicInteger uses = new AtomicInteger();
        files = new PlayerFiles(() -> {
            if (uses.incrementAndGet() == 1) {
                throw new OutOfMemoryError("test");
            }
            return world;
        });
        JsonObject payload = search(null, "all", "name", null, 50);
        for (int i = 0; i < 1000 && "ok".equals(payload.get("status").getAsString()); i++) {
            Thread.sleep(1);
            payload = search(null, "all", "name", null, 50);
        }
        assertThat(code(payload)).isEqualTo("internal_error");
        assertThat(names(page(null, "all", "name", null, 50))).containsExactly("One");
    }

    @Test
    void anErrorAnywhereElseIsAnsweredToo() throws Exception {
        AtomicBoolean broken = new AtomicBoolean();
        files = new PlayerFiles(() -> {
            if (broken.get()) {
                throw new StackOverflowError("test");
            }
            return world;
        });
        AtomicBoolean refused = new AtomicBoolean(true);
        directory = new PlayerDirectory(files, mainThread, listener -> {
            if (refused.getAndSet(false)) {
                throw new NoClassDefFoundError("test");
            }
        }, monitoring::get);
        assertThat(code(search(null, "all", "name", null, 50))).as("starting").isEqualTo("internal_error");
        page(null, "all", "name", null, 50);
        broken.set(true);
        assertThat(code(get(UUID.randomUUID()))).as("answering").isEqualTo("internal_error");
        PlayerMock player = new PlayerMock(server, "Live") {
            @Override
            public int getPing() {
                throw new IllegalStateException("test");
            }
        };
        server.addPlayer(player);
        join(player);
        assertThat(code(get(player.getUniqueId()))).as("on the server thread").isEqualTo("internal_error");
    }

    @Test
    void shutdownStopsTheIndexAndTheListener() throws Exception {
        for (int i = 0; i < 20; i++) {
            saved("P" + i, NOW);
        }
        AtomicInteger uses = new AtomicInteger();
        CountDownLatch reading = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        files = new PlayerFiles(() -> {
            if (uses.incrementAndGet() == 2) {
                reading.countDown();
                try {
                    release.await();
                } catch (InterruptedException stopped) {
                    Thread.currentThread().interrupt();
                }
            }
            return world;
        });
        search(null, "all", "name", null, 50);
        assertThat(reading.await(20, TimeUnit.SECONDS)).isTrue();
        assertThat(listening()).as("control").isTrue();
        directory.shutdown();
        assertThat(listening()).isFalse();
        release.countDown();
        for (int i = 0; i < 1000 && threads() > 0; i++) {
            Thread.sleep(5);
        }
        assertThat(threads()).isZero();
        assertThat(uses).as("no further file was opened").hasValue(2);
    }

    private boolean listening() {
        return Stream.of(PlayerJoinEvent.getHandlerList(), PlayerQuitEvent.getHandlerList())
                .flatMap(handlers -> Stream.of(handlers.getRegisteredListeners()))
                .anyMatch(registered -> registered.getListener() == directory);
    }

    @Test
    void aMissingPlayerFolderIsAnErrorAndTheNextRequestTriesAgain() throws Exception {
        Files.delete(world.resolve("players/data"));
        JsonObject payload = search(null, "all", "name", null, 50);
        for (int i = 0; i < 1000 && "ok".equals(payload.get("status").getAsString()); i++) {
            assertThat(payload.getAsJsonObject("data").get("indexing").getAsBoolean()).isTrue();
            payload = search(null, "all", "name", null, 50);
        }
        assertThat(code(payload)).isEqualTo("internal_error");
        // Reporting the error starts another scan. Let it finish before creating an empty directory.
        for (Thread thread : Thread.getAllStackTraces().keySet()) {
            if (PlayerDirectory.INDEX_THREAD.equals(thread.getName())) {
                thread.join();
            }
        }
        saved("Back", NOW - DAY);
        for (int i = 0; i < 1000 && !"ok".equals(payload.get("status").getAsString()); i++) {
            payload = search(null, "all", "name", null, 50);
        }
        assertThat(names(page(null, "all", "name", null, 50))).containsExactly("Back");
    }

    // ------------------------------------------------------------------ details

    @Test
    void detailsOfAnOfflinePlayerComeFromTheStatisticsFile() throws Exception {
        UUID id = saved("Notch", NOW - DAY);
        PlayerFileFixtures.statistics(world, id, "{\"minecraft:play_time\":72019,\"minecraft:deaths\":12,"
                + "\"minecraft:player_kills\":1,\"minecraft:leave_game\":25}");
        BanList<PlayerProfile> bans = Bukkit.getBanList(BanList.Type.PROFILE);
        bans.addBan(Bukkit.createProfile(id, "Notch"), "griefing", (Date) null, "Console");
        JsonObject data = get(id).getAsJsonObject("data");
        assertThat(data.get("playSeconds").getAsLong()).isEqualTo(3600);
        assertThat(data.get("deaths").getAsInt()).isEqualTo(12);
        assertThat(data.get("playerKills").getAsInt()).isEqualTo(1);
        assertThat(data.get("mobKills").getAsInt()).as("a counter the file leaves out").isZero();
        assertThat(data.get("sessions").getAsInt()).isEqualTo(25);
        assertThat(data.get("pingMs").isJsonNull()).isTrue();
        assertThat(data.get("banned").getAsBoolean()).isTrue();
        assertThat(data.getAsJsonObject("ban").get("reason").getAsString()).isEqualTo("griefing");
    }

    @Test
    void missingOrDamagedStatisticsAreNullNotZero() throws Exception {
        UUID missing = saved("Missing", NOW - DAY);
        UUID damaged = saved("Damaged", NOW - DAY);
        PlayerFileFixtures.write(world.resolve("players/stats/" + damaged + ".json"), "{oops".getBytes());
        UUID beforeTheFlattening = saved("Veteran", NOW - DAY); // Minecraft 1.12 and older
        PlayerFileFixtures.write(world.resolve("players/stats/" + beforeTheFlattening + ".json"),
                "{\"stat.playOneMinute\":7200000,\"stat.deaths\":31,\"stat.leaveGame\":250}".getBytes());
        for (UUID id : List.of(missing, damaged, beforeTheFlattening)) {
            JsonObject data = get(id).getAsJsonObject("data");
            for (String key : List.of("playSeconds", "deaths", "playerKills", "mobKills", "sessions", "ban")) {
                assertThat(data.get(key).isJsonNull()).as(key).isTrue();
            }
        }
    }

    @Test
    void countersOutsideTheContractAreBounded() throws Exception {
        UUID id = saved("Max", NOW - DAY);
        PlayerFileFixtures.statistics(world, id, "{\"minecraft:play_one_minute\":9000000000000000,"
                + "\"minecraft:deaths\":2147483648,\"minecraft:player_kills\":-1,\"minecraft:mob_kills\":2147483647}");
        JsonObject data = get(id).getAsJsonObject("data");
        assertThat(data.get("playSeconds").getAsLong()).isEqualTo(10_000_000_000L);
        assertThat(data.get("deaths").getAsLong()).isEqualTo(Integer.MAX_VALUE);
        assertThat(data.get("playerKills").getAsLong()).isZero();
        assertThat(data.get("mobKills").getAsLong()).isEqualTo(Integer.MAX_VALUE);
    }

    @Test
    void detailsOfAnOnlinePlayerAreTheLiveValues() throws Exception {
        PlayerMock player = new PlayerMock(server, "Live") {
            @Override
            public int getPing() {
                return 1_000_001;
            }
        };
        server.addPlayer(player);
        player.setStatistic(Statistic.PLAY_ONE_MINUTE, 200);
        player.setStatistic(Statistic.DEATHS, 3);
        player.setStatistic(Statistic.LEAVE_GAME, 4);
        JsonObject data = get(player.getUniqueId()).getAsJsonObject("data");
        assertThat(data.get("online").getAsBoolean()).isTrue();
        assertThat(data.get("playSeconds").getAsLong()).isEqualTo(10);
        assertThat(data.get("deaths").getAsInt()).isEqualTo(3);
        assertThat(data.get("sessions").getAsInt()).as("finished visits and this one").isEqualTo(5);
        assertThat(data.get("pingMs").getAsInt()).isEqualTo(1_000_000);
    }

    @Test
    void aPlayerWhoNeverJoinedIsNotFound() throws Exception {
        assertThat(code(get(UUID.randomUUID()))).isEqualTo("player_not_found");
    }

    // ------------------------------------------------------------------ gates and lifetime

    @Test
    void theMonitoringSwitchIsNamedAndNothingIsRead() throws Exception {
        monitoring.set(false);
        mainThread = task -> {
            throw new AssertionError("nothing may run");
        };
        JsonObject get = new JsonObject();
        get.addProperty("uuid", UUID.randomUUID().toString());
        for (JsonObject payload : List.of(search(null, "all", "name", null, 50), ask("players.get", get))) {
            assertThat(code(payload)).isEqualTo("disabled_by_config");
            assertThat(payload.getAsJsonObject("details").get("setting").getAsString())
                    .isEqualTo("ultipanel.capabilities.monitoring");
        }
    }

    @Test
    void aRequestOutsideTheSchemaIsRefused() {
        directory = new PlayerDirectory(files, mainThread, listener -> { }, monitoring::get);
        for (String payload : List.of("{\"query\":null,\"filter\":\"all\",\"sort\":\"name\",\"limit\":50}",
                "{\"query\":null,\"filter\":\"all\",\"sort\":\"name\",\"cursor\":null,\"limit\":51}",
                "{\"query\":null,\"filter\":\"vip\",\"sort\":\"name\",\"cursor\":null,\"limit\":50}")) {
            assertThatThrownBy(() -> directory.handle(request("players.search",
                    JsonParser.parseString(payload).getAsJsonObject()), channel))
                    .isInstanceOf(InvalidFrameException.class);
        }
        assertThatThrownBy(() -> directory.handle(request("players.get",
                JsonParser.parseString("{\"uuid\":\"Notch\"}").getAsJsonObject()), channel))
                .isInstanceOf(InvalidFrameException.class);
    }

    @Test
    void aClosedConnectionIsNotAnsweredAndShutdownStopsEverything() throws Exception {
        List<Runnable> queued = new ArrayList<>();
        mainThread = queued::add;
        directory = new PlayerDirectory(files, mainThread, listener -> { }, monitoring::get);
        RecordingChannel gone = mock(RecordingChannel.class);
        when(gone.isOpen()).thenReturn(false);
        directory.handle(request("players.search", query(null, "all", "name", null, 50)), gone);
        queued.removeFirst().run();
        directory.shutdown();
        directory.handle(request("players.search", query(null, "all", "name", null, 50)), channel);
        Thread.sleep(200);
        assertThat(recording.frames()).isEmpty();
        org.mockito.Mockito.verify(gone, org.mockito.Mockito.never()).replyOk(org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
        for (int i = 0; i < 200 && threads() > 0; i++) {
            Thread.sleep(20);
        }
        assertThat(threads()).isZero();
    }

    private static long threads() {
        return Thread.getAllStackTraces().keySet().stream().map(Thread::getName).filter(name ->
                name.equals(PlayerDirectory.INDEX_THREAD) || name.equals(PlayerDirectory.ANSWER_THREAD)).count();
    }

    // ------------------------------------------------------------------ size

    @Test
    void tenThousandPlayersArePagedWithinTheTwoSecondLimit() throws Exception {
        Random random = new Random(1);
        byte[] inventory = new byte[8192];
        random.nextBytes(inventory);
        for (int i = 0; i < 10_000; i++) {
            PlayerFileFixtures.player(world, new UUID(random.nextLong(), random.nextLong()),
                    "Player_" + random.nextInt(1_000_000), NOW - 400 * DAY, NOW - random.nextLong(300 * DAY),
                    inventory);
        }
        long begin = System.nanoTime();
        JsonObject page = page(null, "all", "last_seen", null, 50);
        long index = System.nanoTime() - begin;
        assertThat(page.get("total").getAsInt()).isEqualTo(10_000);

        long slowest = 0;
        HashSet<String> ids = new HashSet<>();
        for (String cursor = null; ; ) {
            begin = System.nanoTime();
            page = page(null, "all", "last_seen", cursor, 50);
            slowest = Math.max(slowest, System.nanoTime() - begin);
            page.getAsJsonArray("players").forEach(row -> ids.add(row.getAsJsonObject().get("uuid").getAsString()));
            if (page.get("nextCursor").isJsonNull()) {
                break;
            }
            cursor = page.get("nextCursor").getAsString();
        }
        begin = System.nanoTime();
        page("er_12", "all", "name", null, 50);
        long found = System.nanoTime() - begin;
        System.out.printf("PLAYER-DIRECTORY 10000 players: index %d ms, slowest of 200 pages %d ms, name search %d ms, "
                + "longest server-thread task %d us%n", index / 1_000_000, slowest / 1_000_000, found / 1_000_000,
                longestMainTask.get() / 1000);
        assertThat(ids).hasSize(10_000);
        assertThat(slowest).isLessThan(TimeUnit.SECONDS.toNanos(2));
        assertThat(found).isLessThan(TimeUnit.SECONDS.toNanos(2));
    }
}
