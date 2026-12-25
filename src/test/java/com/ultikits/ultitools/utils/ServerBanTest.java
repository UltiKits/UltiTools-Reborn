package com.ultikits.ultitools.utils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.destroystokyo.paper.profile.PlayerProfile;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.ultikits.ultitools.contract.RecordingChannel;
import java.nio.charset.StandardCharsets;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.bukkit.BanEntry;
import org.bukkit.BanList;
import org.bukkit.Bukkit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;

@DisplayName("ServerBan: the server's ban records as the contract's ban object")
class ServerBanTest {

    private static final long NOW = 1_766_649_600_000L;
    private static final long LAST_TIME = 253_402_300_799_999L;
    private static final UUID ID = UUID.fromString("069a79f4-44e9-4726-a5be-fca90e38aaf5");

    @AfterEach
    void tearDown() {
        MockBukkitHelper.safeUnmock();
    }

    static BanEntry<PlayerProfile> entry(UUID id, String name, String reason, String source, Date created,
                                         Date expires) {
        PlayerProfile profile = mock(PlayerProfile.class);
        when(profile.getId()).thenReturn(id);
        @SuppressWarnings("unchecked")
        BanEntry<PlayerProfile> entry = mock(BanEntry.class);
        when(entry.getBanTarget()).thenReturn(profile);
        when(entry.getTarget()).thenReturn(name);
        when(entry.getReason()).thenReturn(reason);
        when(entry.getSource()).thenReturn(source);
        when(entry.getCreated()).thenReturn(created);
        when(entry.getExpiration()).thenReturn(expires);
        return entry;
    }

    /** Sends the ban inside a real result frame, which is checked against the vendored schema. */
    private static JsonObject sent(ServerBan ban) {
        JsonObject data = new JsonObject();
        data.add("ban", ban.toJson());
        data.addProperty("kicked", false);
        RecordingChannel recording = new RecordingChannel();
        FramedChannel channel = new FramedChannel(recording::accept, recording::isOpen, recording::limits, Ulid::next,
                () -> NOW);
        assertThat(channel.replyOk("01JB2Z8Y3K4M5N6P7Q8R9S0TVX", "bans.add.result", data)).isTrue();
        return recording.frames().getFirst().getAsJsonObject("payload").getAsJsonObject("data").getAsJsonObject("ban");
    }

    private static JsonObject sent(String name, String reason, String source, Date created, Date expires) {
        return sent(ServerBan.of(entry(ID, name, reason, source, created, expires), NOW));
    }

    @Test
    void carriesTheRecordAsTheServerKeepsIt() {
        assertThat(sent("Notch", "griefing", "Console", new Date(NOW - 5), new Date(NOW + 5)).toString())
                .isEqualTo("{\"uuid\":\"" + ID + "\",\"name\":\"Notch\",\"reason\":\"griefing\","
                        + "\"bannedBy\":\"Console\",\"createdAt\":" + (NOW - 5) + ",\"expiresAt\":" + (NOW + 5)
                        + ",\"source\":{\"kind\":\"server\"},\"removable\":true}");
    }

    @Test
    void cutsTextAtTheLimitWithoutSplittingACharacter() {
        JsonObject exact = sent("n".repeat(32), "r".repeat(256), "b".repeat(64), null, null);
        assertThat(exact.get("name").getAsString()).hasSize(32);
        assertThat(exact.get("reason").getAsString()).hasSize(256);
        assertThat(exact.get("bannedBy").getAsString()).hasSize(64);

        JsonObject over = sent("n".repeat(33), "r".repeat(255) + "\uD83D\uDE00", "b".repeat(65), null, null);
        assertThat(over.get("name").isJsonNull()).as("a name is never cut").isTrue();
        assertThat(over.get("reason").getAsString()).isEqualTo("r".repeat(255));
        assertThat(over.get("bannedBy").getAsString()).isEqualTo("b".repeat(64));
    }

    @Test
    void whatTheServerDoesNotKnowIsNull() {
        JsonObject blank = sent("has space", " ", "", null, null);
        JsonObject missing = sent(null, null, null, null, null);
        for (JsonObject ban : List.of(blank, missing)) {
            for (String key : List.of("name", "reason", "bannedBy", "createdAt", "expiresAt")) {
                assertThat(ban.get(key)).as(key).matches(JsonElement::isJsonNull);
            }
        }
    }

    @Test
    void timesAfterTheYear9999AreUnknownOrPermanent() {
        JsonObject last = sent("Notch", null, null, new Date(LAST_TIME), new Date(LAST_TIME));
        assertThat(last.get("createdAt").getAsLong()).isEqualTo(LAST_TIME);
        assertThat(last.get("expiresAt").getAsLong()).isEqualTo(LAST_TIME);
        JsonObject after = sent("Notch", null, null, new Date(LAST_TIME + 1), new Date(LAST_TIME + 1));
        assertThat(after.get("createdAt").isJsonNull()).isTrue();
        assertThat(after.get("expiresAt").isJsonNull()).isTrue();
        assertThat(sent("Notch", null, null, new Date(-1), null).get("createdAt").isJsonNull()).isTrue();
    }

    @Test
    void anExpiredOrUnidentifiedRecordIsNoBan() {
        assertThat(ServerBan.of(entry(ID, "Notch", null, null, null, new Date(NOW)), NOW)).isNull();
        assertThat(ServerBan.of(entry(ID, "Notch", null, null, null, new Date(NOW + 1)), NOW)).isNotNull();
        assertThat(ServerBan.of(entry(null, "Notch", null, null, null, null), NOW)).isNull();
    }

    /** Paper builds a profile for the target and refuses names no online-mode account can have. */
    private static BanEntry<PlayerProfile> refusedByPaper(String name) {
        BanEntry<PlayerProfile> entry = entry(null, null, "griefing", "Console", null, null);
        when(entry.getBanTarget()).thenThrow(new IllegalArgumentException("invalid characters: " + name));
        when(entry.getTarget()).thenReturn(name);
        return entry;
    }

    private static UUID offlineId(String name) {
        return UUID.nameUUIDFromBytes(("OfflinePlayer:" + name).getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void aBanWhoseNameHasNoProfileIsListed() {
        String name = "\u5C0F\u660E";
        UUID proxied = UUID.fromString("00000000-0000-0000-0009-01f2a3b4c5d6");
        UUID expired = UUID.randomUUID();
        UUID ordinaryExpired = UUID.randomUUID();
        UUID pardonedMeanwhile = UUID.randomUUID();
        // Paper returns the record of an id without the name.
        Map<UUID, BanEntry<PlayerProfile>> byId = Map.of(
                offlineId(name), entry(null, "", "griefing", "Console", null, null),
                offlineId("has space"), entry(null, "", null, null, null, null),
                proxied, entry(null, "", "xray", "Alex", new Date(NOW - 5), new Date(NOW + 5)),
                expired, entry(null, "", null, null, null, new Date(NOW)));
        Map<UUID, ServerBan> bans = ServerBan.active(List.of(refusedByPaper(name), refusedByPaper("has space"),
                refusedByPaper(".other\u00E9"), entry(ID, "Notch", null, null, null, null),
                entry(ordinaryExpired, "Old", null, null, null, new Date(NOW))),
                () -> Set.of(offlineId(name), offlineId("has space"), proxied, expired, ID, ordinaryExpired,
                        pardonedMeanwhile),
                id -> {
                    assertThat(id).isNotIn(ID, ordinaryExpired);
                    return byId.get(id);
                }, NOW);
        assertThat(bans).containsOnlyKeys(offlineId(name), offlineId("has space"), proxied, ID);
        assertThat(sent(bans.get(proxied)).toString()).as("an id that does not follow from the name")
                .isEqualTo("{\"uuid\":\"" + proxied + "\",\"name\":null,\"reason\":\"xray\",\"bannedBy\":\"Alex\","
                        + "\"createdAt\":" + (NOW - 5) + ",\"expiresAt\":" + (NOW + 5)
                        + ",\"source\":{\"kind\":\"server\"},\"removable\":true}");
        JsonObject listed = sent(bans.get(offlineId(name)));
        assertThat(listed.get("name").getAsString()).isEqualTo(name);
        assertThat(listed.get("reason").getAsString()).isEqualTo("griefing");
        assertThat(sent(bans.get(offlineId("has space"))).get("name").isJsonNull()).isTrue();
    }

    @Test
    void readsTheServersOwnListAndLeavesOutExpiredBans() {
        MockBukkitHelper.ensureCleanState();
        MockBukkit.mock();
        BanList<PlayerProfile> list = Bukkit.getBanList(BanList.Type.PROFILE);
        UUID expired = UUID.randomUUID();
        list.addBan(Bukkit.createProfile(ID, "Notch"), "griefing", (Date) null, "Console");
        list.addBan(Bukkit.createProfile(expired, "Alex"), "old", new Date(NOW - 1), "Console");
        assertThat(ServerBan.active(NOW)).containsOnlyKeys(ID);
        assertThat(ServerBan.active(NOW).get(ID).reason()).isEqualTo("griefing");
    }
}
