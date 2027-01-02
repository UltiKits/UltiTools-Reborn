package com.ultikits.ultitools.utils;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.ultikits.ultitools.compat.Platform;
import com.ultikits.ultitools.contract.ContractSchemas;
import com.ultikits.ultitools.manager.RemoteActionLog;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;
import org.bukkit.Difficulty;
import org.bukkit.GameRule;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;

/** The three world requests from the stub gateway, through the production wiring, to a world and back. */
@DisplayName("worlds:settings end to end: gateway to world and back")
@ExtendWith(TestHelper.UltiToolsStateExtension.class)
@Timeout(value = 60, unit = TimeUnit.SECONDS)
class WorldSettingsEndToEndTest {

    private static final String SWITCH = "ultipanel.capabilities.world-settings";
    private static final String MONITORING = "ultipanel.capabilities.monitoring";

    @TempDir
    Path temp;
    private V2StubSession session;
    private PaperWorld world;

    @BeforeEach
    void setUp() throws Exception {
        MockBukkitHelper.ensureCleanState();
        ServerMock server = MockBukkit.mock();
        world = PaperWorld.named("world");
        server.addWorld(world);
        session = new V2StubSession(temp, server);
    }

    @AfterEach
    void tearDown() throws Exception {
        session.close();
        MockBukkitHelper.safeUnmock();
    }

    @Test
    @DisplayName("the capability is declared while its switch is off, and every write names the switch")
    void switchedOffIsDeclaredReadableAndRefusesWrites() throws Exception {
        session.start(null);
        JsonArray declared = session.reply("hello", 1).getAsJsonObject("payload").getAsJsonArray("capabilities");
        assertThat(declared.toString()).contains("\"worlds:settings\"");

        JsonObject read = answer("world.settings.get", "basic");
        assertThat(read.get("status").getAsString()).as(read.toString()).isEqualTo("ok");
        assertThat(read.getAsJsonObject("data").get("writable").getAsBoolean()).isFalse();
        assertThat(read.getAsJsonObject("data").get("setting").getAsString()).isEqualTo(SWITCH);
        assertThat(session.actions()).as("a read is not recorded").isEmpty();

        assertDisabled(answer("world.settings.update", "every-target"), SWITCH);
        assertDisabled(answer("world.save", "basic"), SWITCH);
        assertThat(world.saves).isEmpty();
        assertThat(session.actions()).extracting(RemoteActionLog.Entry::getAction)
                .containsExactly("world.settings.update", "world.save");
        assertThat(session.actions()).allSatisfy(entry -> {
            assertThat(entry.getVerdict()).isEqualTo(RemoteActionLog.Verdict.DENIED);
            assertThat(entry.getCapability()).isEqualTo("WORLD_SETTINGS");
            assertThat(entry.getTarget()).startsWith("world");
        });
    }

    @Test
    @DisplayName("monitoring off refuses the read and names monitoring; writes follow their own switch")
    void monitoringOffRefusesOnlyTheRead() throws Exception {
        session.config().set(MONITORING, false);
        session.config().set(SWITCH, true);
        session.start(null);

        assertDisabled(answer("world.settings.get", "basic"), MONITORING);
        assertThat(answer("world.save", "basic").get("status").getAsString()).isEqualTo("ok");
        assertThat(world.saves).containsExactly(true);
    }

    @Test
    @DisplayName("an update reaches the world and the next read reports it")
    void updateThenRead() throws Exception {
        session.config().set(SWITCH, true);
        session.start(null);
        JsonObject payload = JsonParser.parseString("{\"world\":\"world\",\"changes\":["
                + "{\"target\":\"rule\",\"id\":\"" + Platform.ruleId(GameRule.KEEP_INVENTORY) + "\",\"value\":true},"
                + "{\"target\":\"difficulty\",\"value\":\"hard\"},{\"target\":\"pvp\",\"value\":false},"
                + "{\"target\":\"time\",\"value\":6000},{\"target\":\"weather\",\"value\":\"thunder\"}]}")
                .getAsJsonObject();
        session.send("world.settings.update", "every-target", payload);
        JsonObject result = session.reply("world.settings.update.result", 1);
        ContractSchemas.assertFrameValid(result);
        assertThat(result.getAsJsonObject("payload").get("status").getAsString()).as(result.toString())
                .isEqualTo("ok");
        assertThat(world.getGameRuleValue(GameRule.KEEP_INVENTORY)).isTrue();
        assertThat(world.getDifficulty()).isEqualTo(Difficulty.HARD);

        JsonObject data = answer("world.settings.get", "basic").getAsJsonObject("data");
        assertThat(data.get("difficulty").getAsString()).isEqualTo("hard");
        assertThat(data.get("pvp").getAsBoolean()).isFalse();
        assertThat(data.get("time").getAsLong()).isEqualTo(6000L);
        assertThat(data.get("weather").getAsString()).isEqualTo("thunder");
        assertThat(data.get("writable").getAsBoolean()).isTrue();
        assertThat(session.stub().accessLog().count("WS-INVALID")).isZero();
    }

    private JsonObject answer(String type, String fixture) throws Exception {
        JsonObject payload = new JsonObject();
        payload.addProperty("world", "world");
        String id = session.send(type, fixture, payload).get("id").getAsString();
        JsonObject frame = session.reply(type + ".result", 1);
        ContractSchemas.assertFrameValid(frame);
        assertThat(frame.get("replyTo").getAsString()).isEqualTo(id);
        return frame.getAsJsonObject("payload");
    }

    private static void assertDisabled(JsonObject payload, String setting) {
        assertThat(payload.get("status").getAsString()).as(payload.toString()).isEqualTo("error");
        assertThat(payload.get("code").getAsString()).isEqualTo("disabled_by_config");
        assertThat(payload.getAsJsonObject("details").get("setting").getAsString()).isEqualTo(setting);
    }
}
