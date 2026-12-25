package com.ultikits.ultitools.utils;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.gson.JsonObject;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockito.Mockito;

/** {@code server.scan} through the production wiring and the Bukkit scheduler, on the in-process gateway. */
@DisplayName("server.scan on the live connection")
@Timeout(value = 120, unit = TimeUnit.SECONDS)
@ExtendWith(TestHelper.UltiToolsStateExtension.class)
class ServerScanEndToEndTest {

    @TempDir
    Path temp;

    private V2StubSession session;

    @BeforeEach
    void setUp() {
        MockBukkitHelper.ensureCleanState();
        session = new V2StubSession(temp, MockBukkit.mock()).productionMainThread();
    }

    @AfterEach
    void tearDown() throws Exception {
        session.close();
        MockBukkitHelper.safeUnmock();
    }

    @Test
    @DisplayName("a scan is answered on the connection that asked, and reading is not written to the action log")
    void scans() throws Exception {
        session.start(plugin -> Mockito.lenient().when(plugin.isEnabled()).thenReturn(true));
        assertThat(session.reply("hello", 1).toString()).contains("\"server:scan\"");
        String sent = session.send("server.scan", null, null).get("id").getAsString();
        JsonObject reply = session.reply("server.scan.result", 1);
        assertThat(reply.get("replyTo").getAsString()).isEqualTo(sent);
        JsonObject payload = reply.getAsJsonObject("payload");
        assertThat(payload.get("status").getAsString()).isEqualTo("ok");
        assertThat(payload.getAsJsonObject("data").get("complete").getAsBoolean()).isTrue();
        assertThat(session.actions()).isEmpty();
        assertThat(session.stub().accessLog().count("WS-INVALID")).isZero();
    }

    @Test
    @DisplayName("with monitoring off the capability is still declared and the answer names the setting")
    void namesTheSetting() throws Exception {
        session.config().set("ultipanel.capabilities.monitoring", false);
        session.start(plugin -> Mockito.lenient().when(plugin.isEnabled()).thenReturn(true));
        assertThat(session.reply("hello", 1).toString()).contains("\"server:scan\"").doesNotContain("\"telemetry\"");
        session.send("server.scan", null, null);
        JsonObject payload = session.reply("server.scan.result", 1).getAsJsonObject("payload");
        assertThat(payload.get("code").getAsString()).isEqualTo("disabled_by_config");
        assertThat(payload.getAsJsonObject("details").get("setting").getAsString())
                .isEqualTo("ultipanel.capabilities.monitoring");
    }
}
