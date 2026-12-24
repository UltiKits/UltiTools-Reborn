package com.ultikits.ultitools.utils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.lenient;

import com.ultikits.ultitools.websocket.SensitiveCommandRegistry;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;

/** The local history of a server linked through the production wiring, on the in-process gateway. */
@DisplayName("Local history of a linked server")
@Timeout(value = 120, unit = TimeUnit.SECONDS)
@ExtendWith(TestHelper.UltiToolsStateExtension.class)
class LocalHistoryEndToEndTest {

    @TempDir
    Path temp;

    private ServerMock server;
    private V2StubSession session;

    @BeforeEach
    void setUp() throws Exception {
        MockBukkitHelper.ensureCleanState();
        server = MockBukkit.mock();
        SensitiveCommandRegistry registry = new SensitiveCommandRegistry();
        registry.register("login");
        session = new V2StubSession(temp, server);
        session.start(plugin -> lenient().when(plugin.getSensitiveCommandRegistry()).thenReturn(registry));
    }

    @AfterEach
    void tearDown() throws Exception {
        session.close();
        MockBukkitHelper.safeUnmock();
    }

    @Test
    void linesAndPlayersReachTheStateDirectoryRedactedAndLeaveWithTheLink() throws Exception {
        session.await(() -> {
            Logger.getLogger("Minecraft").info("Notch issued server command: /login secret");
            return text("logs.jsonl").contains("/login ***");
        }, "the console line on disk");
        assertThat(text("logs.jsonl")).doesNotContain("secret");

        CloudOutboxListener listener = new CloudOutboxListener();
        var player = server.addPlayer("Notch");
        listener.onJoin(new org.bukkit.event.player.PlayerJoinEvent(player, (net.kyori.adventure.text.Component) null));
        session.await(() -> text("players.jsonl").contains("\"event\":\"join\"")
                && text("players.jsonl").contains("Notch"), "the join on disk");

        CloudSession.current().discardCloudState();
        session.await(() -> !Files.exists(history().resolve("logs.jsonl"))
                && !Files.exists(history().resolve("players.jsonl")), "the files deleted");
    }

    @Test
    void aSwitchedOffPlayerEventCapabilityIsNotRecorded() throws Exception {
        session.config().set("ultipanel.capabilities.player-events", false);
        new CloudOutboxListener().onJoin(new org.bukkit.event.player.PlayerJoinEvent(server.addPlayer("Notch"),
                (net.kyori.adventure.text.Component) null));
        session.await(() -> {
            Logger.getLogger("Minecraft").info("a later line");
            return text("logs.jsonl").contains("a later line");
        }, "a later line on disk");
        assertThat(text("players.jsonl")).doesNotContain("Notch");
    }

    private Path history() {
        return session.serverRoot().resolve(".ultikits").resolve("history");
    }

    private String text(String name) {
        Path file = history().resolve(name);
        try {
            return Files.exists(file) ? Files.readString(file) : "";
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }
}
