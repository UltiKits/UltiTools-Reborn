package com.ultikits.ultitools.utils;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.ultikits.ultitools.manager.RemoteActionLog;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockbukkit.mockbukkit.MockBukkit;

/** Every frame the framework sends here is checked against the vendored schema by the stub gateway. */
@DisplayName("bans.list, bans.add and bans.remove end to end on the stub gateway")
@Timeout(value = 120, unit = TimeUnit.SECONDS)
@ExtendWith(TestHelper.UltiToolsStateExtension.class)
class BansEndToEndTest {

    private static final String SWITCH = "ultipanel.capabilities.player-bans";

    @TempDir
    Path temp;

    private PaperBanList.Server server;
    private V2StubSession session;

    @BeforeEach
    void setUp() {
        MockBukkitHelper.ensureCleanState();
        server = MockBukkit.mock(new PaperBanList.Server());
        session = new V2StubSession(temp, server);
        server.bans = new PaperBanList(session.serverRoot().resolve("banned-players.json"));
    }

    @AfterEach
    void tearDown() throws Exception {
        session.close();
        MockBukkitHelper.safeUnmock();
    }

    private JsonObject ask(String type, String payload, int count) throws InterruptedException {
        // The first-page and permanent fixtures carry the nulls: the stub reads a null override as "remove the key".
        String fixture = "bans.list".equals(type) ? "first-page" : "bans.add".equals(type) ? "permanent" : null;
        String id = session.send(type, fixture, JsonParser.parseString(payload).getAsJsonObject()).get("id")
                .getAsString();
        JsonObject reply = session.reply(type + ".result", count);
        assertThat(reply.get("replyTo").getAsString()).isEqualTo(id);
        return reply.getAsJsonObject("payload");
    }

    private static String add(UUID id, String name, String reason) {
        JsonObject payload = new JsonObject();
        payload.addProperty("uuid", id.toString());
        payload.addProperty("name", name);
        payload.addProperty("reason", reason);
        return payload.toString();
    }

    private static void assertDisabled(JsonObject payload, String setting) {
        assertThat(payload.get("status").getAsString()).isEqualTo("error");
        assertThat(payload.get("code").getAsString()).isEqualTo("disabled_by_config");
        assertThat(payload.getAsJsonObject("details").get("setting").getAsString()).isEqualTo(setting);
        assertThat(payload.get("message").getAsString()).contains(setting);
    }

    @Test
    @DisplayName("shipped defaults: the capability is declared, the list is readable, changes name the switch")
    void shippedDefaults() throws Exception {
        session.start(null);
        UUID id = UUID.randomUUID();
        assertThat(session.reply("hello", 1).getAsJsonObject("payload").getAsJsonArray("capabilities").toString())
                .contains("\"players:bans\"");

        JsonObject list = ask("bans.list", "{}", 1).getAsJsonObject("data");
        assertThat(list.get("writable").getAsBoolean()).isFalse();
        assertThat(list.get("setting").getAsString()).isEqualTo(SWITCH);

        assertDisabled(ask("bans.add", add(id, "Notch", "griefing"), 1), SWITCH);
        assertDisabled(ask("bans.remove", "{\"uuid\":\"" + id + "\"}", 1), SWITCH);
        assertThat(server.bans.size()).isZero();
        assertThat(session.actions()).extracting(RemoteActionLog.Entry::getVerdict)
                .containsExactly(RemoteActionLog.Verdict.DENIED, RemoteActionLog.Verdict.DENIED);

        session.config().set("ultipanel.capabilities.monitoring", false);
        assertDisabled(ask("bans.list", "{}", 2), "ultipanel.capabilities.monitoring");
    }

    @Test
    @DisplayName("an online player is banned, removed and seeing the reason; the ban is listed and lifted again")
    void banListAndLift() throws Exception {
        session.config().set(SWITCH, true);
        session.start(null);
        PlayerActionEndToEndTest.KickablePlayer player =
                new PlayerActionEndToEndTest.KickablePlayer(server, "Notch");
        server.addPlayer(player);
        UUID id = player.getUniqueId();

        JsonObject added = ask("bans.add", add(id, "Notch", "griefing"), 1).getAsJsonObject("data");
        assertThat(added.get("kicked").getAsBoolean()).isTrue();
        assertThat(player.isClosing()).isTrue();
        assertThat(server.bans.get(id).getSource()).as("the panel matches this exact text").isEqualTo("UltiPanel");
        assertThat(Files.readString(session.serverRoot().resolve("banned-players.json"))).contains(id.toString());

        JsonObject again = ask("bans.add", add(id, "Notch", "another reason"), 2);
        assertThat(again.get("code").getAsString()).isEqualTo("already_banned");
        assertThat(server.bans.get(id).getReason()).isEqualTo("griefing");

        JsonObject list = ask("bans.list", "{}", 1).getAsJsonObject("data");
        assertThat(list.get("writable").getAsBoolean()).isTrue();
        assertThat(list.get("total").getAsInt()).isEqualTo(1);
        assertThat(list.getAsJsonArray("bans").get(0)).isEqualTo(added.get("ban"));

        assertThat(ask("bans.remove", "{\"uuid\":\"" + id + "\"}", 1).getAsJsonObject("data").size()).isZero();
        assertThat(ask("bans.remove", "{\"uuid\":\"" + id + "\"}", 2).get("code").getAsString())
                .isEqualTo("not_banned");
        assertThat(server.bans.size()).isZero();

        assertThat(session.actions()).extracting(entry -> entry.getCapability() + " " + entry.getAction() + " "
                + entry.getTarget() + " " + entry.getActor() + " " + entry.getVerdict()).isEqualTo(List.of(
                "PLAYER_BANS bans.add " + id + " panel ALLOWED", "PLAYER_BANS bans.add " + id + " panel DENIED",
                "PLAYER_BANS bans.remove " + id + " panel ALLOWED",
                "PLAYER_BANS bans.remove " + id + " panel DENIED"));
        assertThat(session.actions()).noneMatch(entry -> String.valueOf(entry.getReason()).contains("griefing"));
    }
}
