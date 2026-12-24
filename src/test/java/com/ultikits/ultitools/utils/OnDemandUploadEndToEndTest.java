package com.ultikits.ultitools.utils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.lenient;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.ultikits.ultitools.websocket.SensitiveCommandRegistry;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;
import net.kyori.adventure.text.Component;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;

/** Uploading only while watched, through the production wiring, on the in-process gateway. */
@DisplayName("On-demand upload")
@Timeout(value = 120, unit = TimeUnit.SECONDS)
@ExtendWith(TestHelper.UltiToolsStateExtension.class)
class OnDemandUploadEndToEndTest {

    private static final String[] UPLOADS = {"status", "players.snapshot", "plugins.snapshot", "worlds.snapshot",
        "log.lines", "player.join", "player.leave", "player.command", "outbox.overflow"};

    @TempDir
    Path temp;

    private ServerMock server;
    private V2StubSession session;

    @BeforeEach
    void setUp() {
        MockBukkitHelper.ensureCleanState();
        server = MockBukkit.mock();
    }

    @AfterEach
    void tearDown() throws Exception {
        session.close();
        MockBukkitHelper.safeUnmock();
    }

    @Test
    void nothingIsUploadedUntilWatchedAndTheHistoryHasTheRest() throws Exception {
        start(new V2StubSession(temp, server).onDemand());
        awaitCapture();
        console("before the watch");
        new CloudOutboxListener().onJoin(new PlayerJoinEvent(server.addPlayer("Notch"), (Component) null));
        playerCommand("/spawn");
        JsonObject recorded = awaitHistory("before the watch");
        session.pass(2500);
        assertThat(uploads()).isEmpty();

        session.send("watch.set", "start-live", null);
        for (String type : new String[]{"status", "players.snapshot", "plugins.snapshot", "worlds.snapshot"}) {
            session.reply(type, 1);
        }
        console("while watched");
        session.await(() -> messages().contains("while watched"), "the watched line");
        assertThat(messages()).doesNotContain("before the watch");
        JsonObject line = lines().stream().filter(l -> l.get("message").getAsString().equals("while watched"))
                .findFirst().orElseThrow();
        assertThat(line.get("seq").getAsLong()).isGreaterThan(recorded.get("latestSeq").getAsLong());
        new CloudOutboxListener().onJoin(new PlayerJoinEvent(server.addPlayer("Alex"), (Component) null));
        assertThat(session.reply("player.join", 1).getAsJsonObject("payload").get("playerName").getAsString())
                .isEqualTo("Alex");
        playerCommand("/home");
        assertThat(session.reply("player.command", 1).getAsJsonObject("payload").get("name").getAsString())
                .isEqualTo("home");

        session.send("watch.set", "stop", null);
        session.pass(500);
        int sent = uploads().size();
        console("after the stop");
        playerCommand("/spawn");
        session.pass(2500);
        assertThat(uploads()).hasSize(sent);
        awaitHistory("after the stop");
    }

    @Test
    void anOlderGatewayGetsTheContinuousUploads() throws Exception {
        start(new V2StubSession(temp, server));
        session.reply("status", 1);
        console("unwatched");
        session.await(() -> messages().contains("unwatched"), "the line");
        assertThat(lines()).noneMatch(line -> line.has("seq"));
        assertThat(session.stub().gateway().received("stats.hourly")).isEmpty();
        new CloudOutboxListener().onJoin(new PlayerJoinEvent(server.addPlayer("Notch"), (Component) null));
        assertThat(session.reply("player.join", 1).getAsJsonObject("payload").has("seq")).isFalse();
    }

    @Test
    void aPanelCommandIsOneRedactedLineAndASwitchedOffKindIsRefused() throws Exception {
        V2StubSession prepared = new V2StubSession(temp, server).onDemand().realCommands();
        prepared.config().set("ultipanel.capabilities.commands", true);
        start(prepared);
        JsonObject command = session.send("command.execute", null,
                JsonParser.parseString("{\"command\":\"login secret\"}").getAsJsonObject());
        JsonObject page = awaitHistory("> login ***");
        assertThat(page.toString()).doesNotContain("secret");
        List<JsonObject> commandLines = new ArrayList<>();
        page.getAsJsonArray("lines").forEach(line -> {
            if ("CMD".equals(line.getAsJsonObject().get("level").getAsString())) {
                commandLines.add(line.getAsJsonObject());
            }
        });
        assertThat(commandLines).hasSize(1);
        assertThat(commandLines.getFirst().get("commandId")).isEqualTo(command.get("id"));

        session.config().set("ultipanel.capabilities.logs", false);
        session.send("history.request", "logs-tail", null);
        JsonObject refusal = session.reply("error", 1);
        assertThat(refusal.getAsJsonObject("payload").get("code").getAsString()).isEqualTo("capability_not_accepted");
    }

    @Test
    void theArgumentsOfASensitivePanelCommandAreNeverKept() throws Exception {
        V2StubSession prepared = new V2StubSession(temp, server).onDemand().realCommands();
        prepared.config().set("ultipanel.capabilities.commands", true);
        start(prepared);
        awaitCapture();
        for (String typed : List.of("/ login secret", "login\u00A0secret", "/\u00A0Login \u00A0 secret",
                "say /login secret")) {
            JsonObject payload = new JsonObject();
            payload.addProperty("command", typed);
            session.send("command.execute", null, payload);
        }
        JsonObject page = awaitHistory("> say /login ***");
        List<String> commands = new ArrayList<>();
        page.getAsJsonArray("lines").forEach(line -> {
            if ("CMD".equals(line.getAsJsonObject().get("level").getAsString())) {
                commands.add(line.getAsJsonObject().get("message").getAsString());
            }
        });
        assertThat(commands).containsExactly("> login ***", "> login ***", "> Login ***", "> say /login ***");
        assertThat(page.toString()).doesNotContain("secret");
        Path file = session.serverRoot().resolve(".ultikits/history/logs.jsonl");
        session.await(() -> text(file).contains("> say /login ***"), "the commands on disk");
        assertThat(text(file)).doesNotContain("secret");
    }

    @Test
    void anEndedHourIsSentAfterTheWelcomeAndKeptUntilAcknowledged() throws Exception {
        long hourStart = (System.currentTimeMillis() / 3_600_000L - 2L) * 3_600_000L;
        Path file = temp.resolve("server/.ultikits/history/hourly.jsonl");
        Files.createDirectories(file.getParent());
        Files.writeString(file, "{\"version\":1,\"serverId\":\"" + V2StubSession.SERVER_ID + "\",\"lastSeq\":0}\n"
                + "{\"hourStart\":" + hourStart + ",\"onlineMs\":3600000,\"playerPeak\":3,\"playerMs\":7200000,"
                + "\"sent\":false}\n");
        start(new V2StubSession(temp, server).onDemand());
        assertThat(session.serverRoot().resolve(".ultikits/history/hourly.jsonl")).isEqualTo(file);
        JsonObject hour = session.reply("stats.hourly", 1).getAsJsonObject("payload").getAsJsonArray("hours").get(0)
                .getAsJsonObject();
        assertThat(hour.toString()).isEqualTo("{\"hourStart\":" + hourStart
                + ",\"onlineSeconds\":3600,\"playerPeak\":3,\"playerSeconds\":7200}");
        session.await(() -> text(file).contains("\"sent\":true"), "the acknowledgement on disk");
        session.pass(1500);
        assertThat(session.stub().gateway().received("stats.hourly")).hasSize(1);
    }

    private static String text(Path file) {
        try {
            return Files.exists(file) ? Files.readString(file) : "";
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    private void playerCommand(String command) {
        new CloudOutboxListener().onCommand(new PlayerCommandPreprocessEvent(server.addPlayer(), command,
                new HashSet<>()));
    }

    private void start(V2StubSession prepared) throws Exception {
        session = prepared;
        SensitiveCommandRegistry registry = new SensitiveCommandRegistry();
        registry.register("login");
        session.start(plugin -> lenient().when(plugin.getSensitiveCommandRegistry()).thenReturn(registry));
    }

    /** The capture attaches on the history thread shortly after the connection is established. */
    private void awaitCapture() throws InterruptedException {
        for (int attempt = 0; attempt < 40; attempt++) {
            console("probe");
            if (page().toString().contains("probe")) {
                return;
            }
            session.pass(100);
        }
        throw new AssertionError("the log capture did not attach");
    }

    private static void console(String message) {
        Logger.getLogger("Minecraft").info(message);
    }

    /** Reads the newest lines until {@code message} is among them. */
    private JsonObject awaitHistory(String message) throws InterruptedException {
        JsonObject page = null;
        for (int attempt = 0; attempt < 40; attempt++) {
            page = page();
            if (page.toString().contains(message)) {
                return page;
            }
            session.pass(100);
        }
        throw new AssertionError("not in the history: " + message + "; last page: " + page);
    }

    private JsonObject page() throws InterruptedException {
        int answers = session.stub().gateway().received("history.request.result").size();
        session.send("history.request", "logs-tail", JsonParser.parseString(
                "{\"kind\":\"logs\",\"before\":9007199254740991,\"limit\":500}").getAsJsonObject());
        return session.reply("history.request.result", answers + 1).getAsJsonObject("payload").getAsJsonObject("data");
    }

    private List<JsonObject> uploads() {
        List<JsonObject> frames = new ArrayList<>();
        for (String type : UPLOADS) {
            frames.addAll(session.stub().gateway().received(type));
        }
        return frames;
    }

    private List<JsonObject> lines() {
        List<JsonObject> lines = new ArrayList<>();
        session.stub().gateway().received("log.lines").forEach(frame -> frame.getAsJsonObject("payload")
                .getAsJsonArray("lines").forEach(line -> lines.add(line.getAsJsonObject())));
        return lines;
    }

    private List<String> messages() {
        return lines().stream().map(line -> line.get("message").getAsString()).toList();
    }
}
