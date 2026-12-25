package com.ultikits.ultitools.utils;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.ultikits.ultitools.contract.ContractFixtures;
import com.ultikits.ultitools.contract.RecordingChannel;
import com.ultikits.ultitools.entities.Capability;
import com.ultikits.ultitools.manager.RemoteActionLog;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Date;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerKickEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

/** Each answer goes through the real frame writer and is checked against the vendored schema as it is recorded. */
@DisplayName("BansHandler: paging, limits, one winner, failed writes")
@ExtendWith(TestHelper.UltiToolsStateExtension.class)
class BansHandlerTest {

    private static final long NOW = 1_766_649_600_000L;
    private static final long LAST_TIME = 253_402_300_799_999L;

    private static final String CHINESE = "\u5C0F\u660E";

    @TempDir
    Path temp;

    private final Set<Capability> on = EnumSet.of(Capability.MONITORING, Capability.PLAYER_BANS);
    private final List<RemoteActionLog.Entry> log = new ArrayList<>();
    private final PlayerActionHandlerTest.QueuedMainThread mainThread = new PlayerActionHandlerTest.QueuedMainThread();
    private final RecordingChannel recording = new RecordingChannel();
    private PaperBanList.Server server;
    private PaperBanList bans;
    private Path file;
    private AgentMessageRouter router;
    private FramedChannel channel;

    @BeforeEach
    void setUp() {
        MockBukkitHelper.ensureCleanState();
        server = MockBukkit.mock(new PaperBanList.Server());
        TestHelper.mockUltiToolsInstance();
        file = temp.resolve("banned-players.json");
        bans = new PaperBanList(file);
        server.bans = bans;
        BansHandler handler = new BansHandler(mainThread, file, on::contains, log::add, () -> NOW);
        router = new AgentMessageRouter("players:bans"::equals, capability -> "off");
        for (String type : List.of("bans.list", "bans.add", "bans.remove")) {
            router.register(type, handler);
        }
        channel = new FramedChannel(recording::accept, recording::isOpen, recording::limits, Ulid::next, () -> NOW);
    }

    @AfterEach
    void tearDown() {
        MockBukkitHelper.safeUnmock();
    }

    private void send(String type, JsonObject payload) {
        JsonObject frame = new JsonObject();
        frame.addProperty("v", 2);
        frame.addProperty("id", Ulid.next());
        frame.addProperty("type", type);
        frame.addProperty("ts", NOW);
        frame.add("payload", payload);
        router.dispatch(frame.toString(), channel);
    }

    private JsonObject answer() {
        mainThread.drain(server);
        List<JsonObject> frames = recording.frames();
        assertThat(frames).hasSize(1);
        recording.clear();
        return frames.getFirst().getAsJsonObject("payload");
    }

    private JsonObject list(String query, String cursor, int limit) {
        JsonObject payload = new JsonObject();
        payload.addProperty("query", query);
        payload.addProperty("cursor", cursor);
        payload.addProperty("limit", limit);
        send("bans.list", payload);
        assertThat(mainThread.isEmpty()).as("reading the list takes no main thread time").isTrue();
        return answer();
    }

    private static JsonObject addition(UUID id, String name, String reason, Long expiresAt) {
        JsonObject payload = new JsonObject();
        payload.addProperty("uuid", id.toString());
        payload.addProperty("name", name);
        payload.addProperty("reason", reason);
        payload.addProperty("expiresAt", expiresAt);
        return payload;
    }

    private JsonObject add(UUID id, String name, String reason, Long expiresAt) {
        send("bans.add", addition(id, name, reason, expiresAt));
        return answer();
    }

    private void sendRemove(UUID id) {
        JsonObject payload = new JsonObject();
        payload.addProperty("uuid", id.toString());
        send("bans.remove", payload);
    }

    private JsonObject remove(UUID id) {
        sendRemove(id);
        return answer();
    }

    private static String code(JsonObject payload) {
        return payload.has("code") ? payload.get("code").getAsString() : payload.get("status").getAsString();
    }

    private PlayerActionEndToEndTest.KickablePlayer online(String name) {
        server.joining = true;
        PlayerActionEndToEndTest.KickablePlayer player = new PlayerActionEndToEndTest.KickablePlayer(server, name,
                offlineId(name));
        server.addPlayer(player);
        server.joining = false;
        return player;
    }

    private static List<String> names(JsonObject data) {
        List<String> names = new ArrayList<>();
        data.getAsJsonArray("bans").forEach(ban -> names.add(ban.getAsJsonObject().get("name").getAsString()));
        return names;
    }

    @Test
    @DisplayName("the list is newest first with unknown times last, and leaves out expired bans")
    void orderAndExpiry() {
        bans.put(UUID.randomUUID(), "old", null, "Server", new Date(NOW - 20), null);
        bans.put(UUID.randomUUID(), "unknown", null, "Server", null, null);
        bans.put(UUID.randomUUID(), "new", null, "Server", new Date(NOW - 10), new Date(NOW + 1));
        bans.put(UUID.randomUUID(), "over", null, "Server", new Date(NOW - 5), new Date(NOW));
        JsonObject data = list(null, null, 50).getAsJsonObject("data");
        assertThat(names(data)).containsExactly("new", "old", "unknown");
        assertThat(data.get("total").getAsInt()).isEqualTo(3);
        assertThat(data.get("nextCursor").isJsonNull()).isTrue();
        assertThat(data.getAsJsonArray("bans").get(0).getAsJsonObject().get("bannedBy").getAsString())
                .as("a ban made elsewhere keeps its source").isEqualTo("Server");
    }

    @Test
    @DisplayName("paging neither repeats nor skips an unchanged ban while others are added and lifted")
    void pagingSurvivesChanges() {
        Set<String> expected = new HashSet<>();
        for (int i = 0; i < 9; i++) {
            // Three share a time and three have none, so the player id must decide inside both groups.
            bans.put(UUID.randomUUID(), "p" + i, null, null, i < 3 ? new Date(NOW - i) : i < 6 ? new Date(NOW - 50)
                    : null, null);
            expected.add("p" + i);
        }
        List<String> seen = new ArrayList<>();
        String cursor = null;
        int pages = 0;
        do {
            JsonObject data = list(null, cursor, 2).getAsJsonObject("data");
            JsonObject last = data.getAsJsonArray("bans").get(data.getAsJsonArray("bans").size() - 1)
                    .getAsJsonObject();
            seen.addAll(names(data));
            cursor = data.get("nextCursor").isJsonNull() ? null : data.get("nextCursor").getAsString();
            bans.put(UUID.randomUUID(), "added" + pages, null, null, new Date(NOW), null);
            server.getBanList(org.bukkit.BanList.Type.PROFILE)
                    .pardon(server.createProfile(UUID.fromString(last.get("uuid").getAsString())));
            pages++;
        } while (cursor != null);
        assertThat(seen).doesNotHaveDuplicates().containsExactlyInAnyOrderElementsOf(expected);
        assertThat(pages).isEqualTo(5);
    }

    @Test
    @DisplayName("the name search ignores case, matches anywhere and counts only its matches")
    void search() {
        bans.put(UUID.randomUUID(), "Notch", null, null, new Date(NOW - 1), null);
        bans.put(UUID.randomUUID(), "TopNOTCHer", null, null, new Date(NOW - 2), null);
        bans.put(UUID.randomUUID(), "Alex", null, null, new Date(NOW - 3), null);
        bans.put(UUID.randomUUID(), null, null, null, new Date(NOW - 4), null);
        JsonObject data = list("notch", null, 1).getAsJsonObject("data");
        assertThat(names(data)).containsExactly("Notch");
        assertThat(data.get("total").getAsInt()).isEqualTo(2);
        assertThat(list("", null, 50).getAsJsonObject("data").get("total").getAsInt()).isEqualTo(4);
    }

    @ParameterizedTest
    @ValueSource(strings = {"x", "-", ":", "1:069a79f4", "1:------------------------------------",
            "9999999999999999:069a79f4-44e9-4726-a5be-fca90e38aaf5"})
    void anUnreadableCursorIsRefused(String cursor) {
        assertThat(code(list(null, cursor, 50))).isEqualTo("invalid_cursor");
    }

    @Test
    @DisplayName("a full page of values at and over every limit is one valid frame")
    void aFullPageAtTheLimits() {
        for (int i = 0; i < 60; i++) {
            bans.put(UUID.randomUUID(), "n".repeat(16), "\u0001".repeat(300), "\u5c01".repeat(70),
                    new Date(LAST_TIME + 1), new Date(LAST_TIME + 1));
        }
        JsonObject data = list(null, null, 50).getAsJsonObject("data");
        assertThat(data.getAsJsonArray("bans")).hasSize(50);
        JsonObject first = data.getAsJsonArray("bans").get(0).getAsJsonObject();
        assertThat(first.get("reason").getAsString()).hasSize(256);
        assertThat(first.get("bannedBy").getAsString()).hasSize(64);
        assertThat(first.get("createdAt")).isEqualTo(JsonNull.INSTANCE);
        assertThat(first.get("expiresAt")).isEqualTo(JsonNull.INSTANCE);
        String next = data.get("nextCursor").getAsString();
        assertThat(names(list(null, next, 50).getAsJsonObject("data"))).hasSize(10);
    }

    @Test
    @DisplayName("an offline player is banned with the given name, reason and end; nobody is kicked")
    void offlinePlayer() {
        UUID id = UUID.randomUUID();
        JsonObject data = add(id, "Notch", "griefing", LAST_TIME).getAsJsonObject("data");
        assertThat(data.get("kicked").getAsBoolean()).isFalse();
        JsonObject ban = data.getAsJsonObject("ban");
        assertThat(ban.get("name").getAsString()).isEqualTo("Notch");
        assertThat(ban.get("reason").getAsString()).isEqualTo("griefing");
        assertThat(ban.get("bannedBy").getAsString()).isEqualTo("UltiPanel");
        assertThat(ban.get("expiresAt").getAsLong()).isEqualTo(LAST_TIME);
        assertThat(bans.get(id).getExpiration()).isEqualTo(new Date(LAST_TIME));
    }

    @Test
    @DisplayName("a request without name, reason or end is a permanent ban")
    void nullsMeanUnknownAndPermanent() {
        UUID id = UUID.randomUUID();
        JsonObject ban = add(id, null, null, null).getAsJsonObject("data").getAsJsonObject("ban");
        for (String key : List.of("name", "reason", "expiresAt")) {
            assertThat(ban.get(key)).as(key).isEqualTo(JsonNull.INSTANCE);
        }
        assertThat(bans.get(id).getExpiration()).isNull();
    }

    private static UUID offlineId(String name) {
        return UUID.nameUUIDFromBytes(("OfflinePlayer:" + name).getBytes(StandardCharsets.UTF_8));
    }

    @Test
    @DisplayName("an online player with a Chinese name is banned, kicked, answered and listed by name")
    void onlineChineseName() {
        PlayerActionEndToEndTest.KickablePlayer player = online(CHINESE);
        UUID id = player.getUniqueId();
        JsonObject answer = add(id, CHINESE, "x", null);
        assertThat(code(answer)).as(answer.toString()).isEqualTo("ok");
        assertThat(answer.getAsJsonObject("data").get("kicked").getAsBoolean()).isTrue();
        assertThat(answer.getAsJsonObject("data").getAsJsonObject("ban").get("name").getAsString())
                .isEqualTo(CHINESE);
        assertThat(code(add(id, CHINESE, "y", null))).isEqualTo("already_banned");
        assertThat(names(list(null, null, 50).getAsJsonObject("data"))).containsExactly(CHINESE);
    }

    @Test
    @DisplayName("an offline player with a Chinese name is banned under the name the server remembers")
    void offlineChineseName() {
        UUID id = offlineId(CHINESE);
        server.knownNames.put(id, CHINESE);
        JsonObject answer = add(id, CHINESE, "x", null);
        assertThat(code(answer)).as(answer.toString()).isEqualTo("ok");
        assertThat(answer.getAsJsonObject("data").getAsJsonObject("ban").get("name").getAsString())
                .isEqualTo(CHINESE);
        assertThat(names(list(CHINESE, null, 50).getAsJsonObject("data"))).containsExactly(CHINESE);
    }

    @Test
    @DisplayName("a refused name the server no longer remembers is left out; the ban is made and listed")
    void forgottenChineseName() {
        UUID id = offlineId(CHINESE);
        assertThat(code(add(id, CHINESE, "x", null))).isEqualTo("ok");
        JsonObject listed = list(null, null, 50).getAsJsonObject("data").getAsJsonArray("bans").get(0)
                .getAsJsonObject();
        assertThat(listed.get("uuid").getAsString()).isEqualTo(id.toString());
        assertThat(listed.get("name")).isEqualTo(JsonNull.INSTANCE);
    }

    @Test
    @DisplayName("a Chinese name whose id is not the offline-mode one is listed without a name and lifted by id")
    void chineseNameWithAnotherId() {
        UUID id = UUID.randomUUID();
        server.knownNames.put(id, CHINESE);
        assertThat(code(add(id, CHINESE, "x", null))).isEqualTo("ok");
        JsonObject data = list(null, null, 50).getAsJsonObject("data");
        assertThat(data.get("total").getAsInt()).isEqualTo(1);
        JsonObject listed = data.getAsJsonArray("bans").get(0).getAsJsonObject();
        assertThat(listed.get("uuid").getAsString()).isEqualTo(id.toString());
        assertThat(listed.get("name")).isEqualTo(JsonNull.INSTANCE);
        assertThat(listed.get("reason").getAsString()).isEqualTo("x");
        assertThat(code(remove(id))).isEqualTo("ok");
        assertThat(bans.size()).isZero();
    }

    @Test
    @DisplayName("a ban the game made for a Chinese name is lifted by id and disturbs nobody else's ban")
    void banMadeInGameForAChineseName() {
        UUID id = offlineId(CHINESE);
        UUID other = UUID.randomUUID();
        bans.put(id, CHINESE, "by the console", "Server", new Date(NOW - 1), null);
        assertThat(code(add(other, "Notch", null, null))).isEqualTo("ok");
        assertThat(names(list(null, null, 50).getAsJsonObject("data"))).containsExactlyInAnyOrder(CHINESE, "Notch");
        assertThat(code(remove(other))).isEqualTo("ok");
        assertThat(code(remove(id))).isEqualTo("ok");
        assertThat(bans.size()).isZero();
    }

    @Test
    @DisplayName("the kicked player sees the reason in the text the server also shows at the next join")
    void kickedPlayerSeesTheReason() {
        List<PlayerKickEvent> kicks = new ArrayList<>();
        server.getPluginManager().registerEvents(new Listener() {
            @EventHandler
            public void onKick(PlayerKickEvent event) {
                kicks.add(event);
            }
        }, MockBukkit.createMockPlugin());
        PlayerActionEndToEndTest.KickablePlayer steve = online("Steve");
        PlayerActionEndToEndTest.KickablePlayer alex = online("Alex");
        String reason = "&cno " + (char) 0x00A7 + "c";
        assertThat(add(steve.getUniqueId(), "Steve", reason, null).getAsJsonObject("data").get("kicked")
                .getAsBoolean()).isTrue();
        assertThat(alex.isClosing()).isFalse();
        add(alex.getUniqueId(), "Alex", null, null);
        assertThat(kicks).extracting(PlayerKickEvent::reason).containsExactly(
                Component.translatable("multiplayer.disconnect.banned.reason", Component.text(reason)),
                Component.translatable("multiplayer.disconnect.banned.reason",
                        Component.translatable("multiplayer.disconnect.banned.reason.default")));
        assertThat(kicks).extracting(PlayerKickEvent::getCause).containsOnly(PlayerKickEvent.Cause.BANNED);
    }

    @Test
    @DisplayName("a kick another plugin cancels or breaks leaves the ban in force and answers kicked: false")
    void cancelledOrFailingKick() {
        server.getPluginManager().registerEvents(new Listener() {
            @EventHandler
            public void onKick(PlayerKickEvent event) {
                event.setCancelled(true);
            }
        }, MockBukkit.createMockPlugin());
        PlayerActionEndToEndTest.KickablePlayer steve = online("Steve");
        PlayerMock broken = new PlayerMock(server, "Alex") {
            @Override
            public void kick(Component message, PlayerKickEvent.Cause cause) {
                throw new IllegalStateException("broken");
            }
        };
        server.addPlayer(broken);
        for (UUID id : List.of(steve.getUniqueId(), broken.getUniqueId())) {
            assertThat(add(id, null, "x", null).getAsJsonObject("data").get("kicked").getAsBoolean()).isFalse();
            assertThat(bans.get(id)).isNotNull();
        }
        assertThat(log).extracting(RemoteActionLog.Entry::getVerdict)
                .containsOnly(RemoteActionLog.Verdict.ALLOWED);
    }

    @Test
    @DisplayName("two bans of one player waiting together: the first wins and stays unchanged")
    void oneOfTwoBansWins() {
        UUID id = UUID.randomUUID();
        send("bans.add", addition(id, "Notch", "first", null));
        send("bans.add", addition(id, "Notch", "second", null));
        assertThat(bans.size()).as("nothing changes off the main thread").isZero();
        mainThread.drain(server);
        assertThat(recording.frames()).extracting(frame -> code(frame.getAsJsonObject("payload")))
                .containsExactly("ok", "already_banned");
        assertThat(bans.get(id).getReason()).isEqualTo("first");
    }

    @Test
    @DisplayName("two lifts of one ban waiting together: the second finds no ban")
    void oneOfTwoLiftsWins() {
        UUID id = UUID.randomUUID();
        bans.put(id, "Notch", "by the console", "Server", new Date(NOW - 1), null);
        sendRemove(id);
        sendRemove(id);
        mainThread.drain(server);
        assertThat(recording.frames()).extracting(frame -> code(frame.getAsJsonObject("payload")))
                .containsExactly("ok", "not_banned");
        assertThat(bans.size()).isZero();
    }

    @Test
    @DisplayName("an expired ban counts as none: it can be banned again and not lifted")
    void expiredBan() {
        UUID id = UUID.randomUUID();
        bans.put(id, "Notch", "old", "Server", new Date(NOW - 9), new Date(NOW));
        assertThat(code(remove(id))).isEqualTo("not_banned");
        assertThat(code(add(id, "Notch", "new", null))).isEqualTo("ok");
        assertThat(bans.get(id).getReason()).isEqualTo("new");
    }

    @Test
    void anEndThatHasPassedIsRefused() {
        assertThat(code(add(UUID.randomUUID(), "Notch", null, NOW))).isEqualTo("internal_error");
        assertThat(bans.size()).isZero();
    }

    @ParameterizedTest
    @EnumSource(PaperBanList.FailedWrite.class)
    @DisplayName("a ban the server could not save is in force, and the answer says so")
    void unsavedBan(PaperBanList.FailedWrite failure) {
        PlayerActionEndToEndTest.KickablePlayer steve = online("Steve");
        bans.put(UUID.randomUUID(), "Other", null, null, null, null);
        bans.failure = failure;
        JsonObject answer = add(steve.getUniqueId(), "Steve", "x", null);
        assertThat(code(answer)).isEqualTo("internal_error");
        assertThat(answer.get("message").getAsString()).isEqualTo(BansHandler.BANNED_NOT_SAVED);
        assertThat(bans.get(steve.getUniqueId()).getReason()).isEqualTo("x");
        assertThat(bans.size()).isEqualTo(2);
        assertThat(steve.isClosing()).isTrue();
        assertOneAllowed("bans.add", steve.getUniqueId());
        assertThat(names(list(null, null, 50).getAsJsonObject("data"))).containsExactlyInAnyOrder("Steve", "Other");
        assertThat(code(add(steve.getUniqueId(), "Steve", "x", null))).isEqualTo("already_banned");
    }

    @ParameterizedTest
    @EnumSource(PaperBanList.FailedWrite.class)
    @DisplayName("a lift the server could not save has taken effect, and the answer says so")
    void unsavedLift(PaperBanList.FailedWrite failure) {
        UUID id = UUID.randomUUID();
        bans.put(id, "Notch", "by the console", "Server", new Date(NOW - 7), null);
        bans.put(UUID.randomUUID(), "Other", null, null, null, null);
        bans.failure = failure;
        JsonObject answer = remove(id);
        assertThat(code(answer)).isEqualTo("internal_error");
        assertThat(answer.get("message").getAsString()).isEqualTo(BansHandler.LIFTED_NOT_SAVED);
        assertThat(bans.get(id)).isNull();
        assertThat(bans.size()).isEqualTo(1);
        assertOneAllowed("bans.remove", id);
        assertThat(names(list(null, null, 50).getAsJsonObject("data"))).containsExactly("Other");
        assertThat(code(remove(id))).isEqualTo("not_banned");
    }

    private void assertOneAllowed(String action, UUID id) {
        assertThat(log).singleElement().satisfies(entry -> {
            assertThat(entry.getVerdict()).isEqualTo(RemoteActionLog.Verdict.ALLOWED);
            assertThat(entry.getAction()).isEqualTo(action);
            assertThat(entry.getTarget()).isEqualTo(id.toString());
        });
    }

    @ParameterizedTest
    @EnumSource(PaperBanList.FailedWrite.class)
    @DisplayName("the next change the server can save also saves the ones it could not")
    void nextWriteSavesEarlierChanges(PaperBanList.FailedWrite failure) throws Exception {
        UUID banned = UUID.randomUUID();
        UUID lifted = UUID.randomUUID();
        UUID next = UUID.randomUUID();
        bans.put(lifted, "Notch", null, "Server", new Date(NOW - 7), null);
        bans.failure = failure;
        assertThat(code(add(banned, "Steve", "x", null))).isEqualTo("internal_error");
        assertThat(code(remove(lifted))).isEqualTo("internal_error");
        bans.failure = null;
        assertThat(code(add(next, "Alex", null, null))).isEqualTo("ok");
        assertThat(savedIds()).containsExactlyInAnyOrder(banned.toString(), next.toString());

        bans.failure = failure;
        assertThat(code(remove(banned))).isEqualTo("internal_error");
        bans.failure = null;
        assertThat(code(remove(next))).isEqualTo("ok");
        assertThat(savedIds()).isEmpty();
    }

    private List<String> savedIds() throws Exception {
        List<String> ids = new ArrayList<>();
        JsonParser.parseString(Files.readString(file)).getAsJsonArray()
                .forEach(item -> ids.add(item.getAsJsonObject().get("uuid").getAsString()));
        return ids;
    }

    @Test
    @DisplayName("an older record of the player still in the file does not pass for the ban that was not saved")
    void olderRecordIsNotTheNewBan() {
        UUID id = UUID.randomUUID();
        bans.put(id, "Notch", null, "Server", new Date(NOW - 7000), new Date(NOW - 1000));
        bans.failure = PaperBanList.FailedWrite.READ_ONLY;
        assertThat(add(id, "Notch", null, null).get("message").getAsString()).isEqualTo(BansHandler.BANNED_NOT_SAVED);
    }

    @Test
    @DisplayName("another record that mentions the player's id in its reason does not look like the player's ban")
    void anIdInsideAReasonIsNoRecord() {
        UUID id = UUID.randomUUID();
        bans.put(UUID.randomUUID(), "Alt", "alt of \"uuid\": \"" + id + "\"", null, null, null);
        bans.put(id, "Notch", null, null, null, null);
        assertThat(code(remove(id))).isEqualTo("ok");
    }

    @Test
    @DisplayName("a change waiting when the connection closes is not made")
    void closedConnection() {
        UUID id = UUID.randomUUID();
        send("bans.add", addition(id, "Notch", null, null));
        recording.setOpen(false);
        mainThread.drain(server);
        assertThat(bans.size()).isZero();
        assertThat(log).isEmpty();
    }

    @Test
    @DisplayName("every invalid contract example is refused before anything is scheduled")
    void invalidExamples() {
        for (String type : List.of("bans.list", "bans.add", "bans.remove")) {
            List<ContractFixtures.Fixture> invalid = ContractFixtures.invalidFrames(type);
            assertThat(invalid).isNotEmpty();
            for (ContractFixtures.Fixture fixture : invalid) {
                router.dispatch(fixture.frame().toString(), channel);
                assertThat(mainThread.isEmpty()).as(fixture.path()).isTrue();
                assertThat(code(answer())).as(fixture.path()).isEqualTo(fixture.expect());
            }
        }
        assertThat(log).isEmpty();
    }
}
