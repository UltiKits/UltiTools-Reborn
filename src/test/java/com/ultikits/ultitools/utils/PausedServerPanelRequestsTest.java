package com.ultikits.ultitools.utils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.lenient;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockbukkit.mockbukkit.MockBukkit;

import com.google.gson.JsonObject;
import com.ultikits.ultitools.events.EventBus;
import com.ultikits.ultitools.events.PanelMessageEvent;

/**
 * Panel requests on an empty server that Paper has paused: its global region scheduler, which the framework's
 * {@code global()} uses, stands still, and Bukkit's scheduler goes on (#2070).
 */
@DisplayName("Panel requests are carried out while an empty server is paused")
@Timeout(value = 120, unit = TimeUnit.SECONDS)
@ExtendWith(PanelReceiverStateExtension.class)
@ExtendWith(TestHelper.UltiToolsStateExtension.class)
class PausedServerPanelRequestsTest {

    @TempDir
    Path temp;

    private final EventBus events = new EventBus();
    private V2StubSession session;
    private String userDir;

    @BeforeEach
    void setUp() throws Exception {
        MockBukkitHelper.ensureCleanState();
        userDir = System.getProperty("user.dir");
        Files.createDirectories(temp.resolve("server"));
        System.setProperty("user.dir", temp.resolve("server").toAbsolutePath().toString());
        session = new V2StubSession(temp, MockBukkit.mock()).pausedServer();
        for (String key : List.of("commands", "player-actions", "player-bans", "world-settings")) {
            session.config().set("ultipanel.capabilities." + key, true);
        }
        session.responders().registerResponder("ultimail.inbox.list",
                data -> CompletableFuture.completedFuture(new JsonObject()), "UltiMail");
        session.start(plugin -> lenient().when(plugin.getEventBus()).thenReturn(events));
    }

    @AfterEach
    void tearDown() throws Exception {
        try {
            session.close();
        } finally {
            events.shutdown();
            MockBukkitHelper.safeUnmock();
            System.setProperty("user.dir", userDir);
        }
    }

    @Test
    @DisplayName("a command runs once and is answered, and so is every other request that needs the server thread")
    void requestsAreAnswered() throws Exception {
        List<String> requests = List.of("command.execute", "snapshot.request", "player.action", "bans.add",
                "world.settings.get");
        for (String request : requests) {
            session.send(request, null, null);
        }
        session.pass(3_000L);
        assertThat(requests).allSatisfy(request -> assertThat(session.stub().gateway().received(
                "command.execute".equals(request) ? "command.result" : request + ".result")).as(request).hasSize(1));
        assertThat(session.executions()).isEqualTo(1);
    }

    @Test
    @DisplayName("module authors' PanelMessageEvent listeners run, before a command sent after the request")
    void eventsAreDeliveredInOrder() throws Exception {
        List<Integer> commandsBefore = new CopyOnWriteArrayList<>();
        events.subscribe(PanelMessageEvent.class, event -> commandsBefore.add(session.executions()));
        session.send("module.request", "ultimail", null);
        session.reply("module.response", 1);
        session.send("command.execute", "say", null);
        session.reply("command.result", 1);
        assertThat(commandsBefore).containsExactly(0);
    }
}
