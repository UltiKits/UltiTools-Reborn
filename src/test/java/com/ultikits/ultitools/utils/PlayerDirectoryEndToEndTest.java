package com.ultikits.ultitools.utils;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.gson.JsonObject;
import java.nio.file.Files;
import java.nio.file.Path;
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

/** The player directory through the production wiring, on the in-process gateway. */
@DisplayName("Player directory on the live connection")
@Timeout(value = 120, unit = TimeUnit.SECONDS)
@ExtendWith(TestHelper.UltiToolsStateExtension.class)
class PlayerDirectoryEndToEndTest {

    @TempDir
    Path temp;

    private V2StubSession session;

    @BeforeEach
    void setUp() throws Exception {
        MockBukkitHelper.ensureCleanState();
        session = new V2StubSession(temp, MockBukkit.mock());
        Files.createDirectories(session.serverRoot().resolve("world/players/data"));
    }

    @AfterEach
    void tearDown() throws Exception {
        session.close();
        MockBukkitHelper.safeUnmock();
    }

    @Test
    void anOfflinePlayerIsFoundAndNoReadIsLogged() throws Exception {
        UUID id = UUID.randomUUID();
        long lastSeen = System.currentTimeMillis() - 86_400_000L;
        PlayerFileFixtures.player(session.serverRoot().resolve("world"), id, "Notch", lastSeen, lastSeen, new byte[0]);
        session.start(plugin -> org.mockito.Mockito.lenient().when(plugin.isEnabled()).thenReturn(true));
        JsonObject data = null;
        for (int count = 1; data == null || data.get("indexing").getAsBoolean(); count++) {
            JsonObject payload = new JsonObject();
            payload.addProperty("query", "NOT");
            session.send("players.search", "first-page", payload);
            JsonObject answer = session.reply("players.search.result", count).getAsJsonObject("payload");
            assertThat(answer.get("status").getAsString()).as(session.pluginLog().stream()
                    .map(java.util.logging.LogRecord::getMessage).toList().toString()).isEqualTo("ok");
            data = answer.getAsJsonObject("data");
        }
        assertThat(data.get("total").getAsInt()).isEqualTo(1);
        JsonObject payload = new JsonObject();
        payload.addProperty("uuid", id.toString());
        String sent = session.send("players.get", null, payload).get("id").getAsString();
        JsonObject reply = session.reply("players.get.result", 1);
        assertThat(reply.get("replyTo").getAsString()).isEqualTo(sent);
        assertThat(reply.getAsJsonObject("payload").getAsJsonObject("data").get("lastSeenAt").getAsLong())
                .isEqualTo(lastSeen);
        assertThat(session.actions()).isEmpty();
        assertThat(session.stub().accessLog().count("WS-INVALID")).isZero();
    }

    @Test
    void withMonitoringOffTheCapabilityIsDeclaredAndTheAnswerNamesTheSetting() throws Exception {
        session.config().set("ultipanel.capabilities.monitoring", false);
        session.start(null);
        assertThat(session.reply("hello", 1).toString()).contains("\"players:directory\"").doesNotContain("\"telemetry\"");
        session.send("players.search", null, null);
        session.send("players.get", null, null);
        for (String type : new String[]{"players.search.result", "players.get.result"}) {
            JsonObject payload = session.reply(type, 1).getAsJsonObject("payload");
            assertThat(payload.get("code").getAsString()).isEqualTo("disabled_by_config");
            assertThat(payload.getAsJsonObject("details").get("setting").getAsString())
                    .isEqualTo("ultipanel.capabilities.monitoring");
        }
    }
}
