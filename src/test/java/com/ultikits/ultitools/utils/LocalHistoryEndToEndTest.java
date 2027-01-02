package com.ultikits.ultitools.utils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

import com.google.gson.JsonParser;
import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.commands.CloudLoginCommand;
import com.ultikits.ultitools.commands.CoreCommandMessageTestSupport;
import com.ultikits.ultitools.websocket.SensitiveCommandRegistry;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.bukkit.command.ConsoleCommandSender;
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

    private static final String OTHER_SERVER = "01JOTHERSERVER000000000000";

    @TempDir
    Path temp;

    private ServerMock server;
    private V2StubSession session;

    @BeforeEach
    void setUp() throws Exception {
        MockBukkitHelper.ensureCleanState();
        server = MockBukkit.mock();
        start();
    }

    private void start() throws Exception {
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

        join();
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

    @Test
    @DisplayName("revoke and re-pair keeps the history of the same server and goes on with it")
    void repairingTheSameServerKeepsItsHistory() throws Exception {
        String first = record("before the repair");
        join();
        session.await(() -> text("players.jsonl").contains("Notch"), "the join on disk");

        String code = revoke(V2StubSession.SERVER_ID);
        Logger.getLogger("Minecraft").info("while unlinked");
        new CloudOutboxListener().onJoin(new org.bukkit.event.player.PlayerJoinEvent(server.addPlayer("Steve"),
                (net.kyori.adventure.text.Component) null));
        session.pass(2_500L);
        assertThat(text("logs.jsonl")).contains("before the repair").doesNotContain("while unlinked");
        assertThat(text("players.jsonl")).contains("Notch").doesNotContain("Steve");

        login(code);
        record("after the repair");
        assertThat(text("logs.jsonl")).containsOnlyOnce(first + "\"").doesNotContain("while unlinked");
        assertThat(text("players.jsonl")).containsOnlyOnce("Notch").doesNotContain("Steve");
        assertThat(numbers()).doesNotHaveDuplicates().isSorted();
    }

    @Test
    @DisplayName("the history survives a restart between the revocation and the new link")
    void theHistorySurvivesARestartWhileUnlinked() throws Exception {
        String first = record("before the repair");
        revoke(V2StubSession.SERVER_ID);
        session.close();
        assertThat(text("logs.jsonl")).contains("before the repair");

        start();
        record("after the restart");
        assertThat(text("logs.jsonl")).containsOnlyOnce(first + "\"");
        assertThat(numbers()).doesNotHaveDuplicates().isSorted();
    }

    @Test
    @DisplayName("a link to another server removes the history of the earlier one")
    void anotherServerRemovesTheHistory() throws Exception {
        record("before the repair");
        join();
        session.await(() -> text("players.jsonl").contains("Notch"), "the join on disk");
        login(revoke(OTHER_SERVER));
        session.await(() -> !text("logs.jsonl").contains("before the repair")
                && !text("players.jsonl").contains("Notch"), "the earlier history removed");
        record("on the other server");
        assertThat(text("logs.jsonl")).contains(OTHER_SERVER).doesNotContain(V2StubSession.SERVER_ID)
                .doesNotContain("before the repair");
    }

    @Test
    @DisplayName("/ulticloud logout deletes the history, also after a revocation")
    void logoutDeletesTheHistory() throws Exception {
        record("before the logout");
        revoke(V2StubSession.SERVER_ID);
        assertThat(text("logs.jsonl")).contains("before the logout");
        try (var messages = CoreCommandMessageTestSupport.bind(UltiTools.getInstance(), "en")) {
            new CloudLoginCommand().logout(mock(ConsoleCommandSender.class));
        }
        session.await(() -> !Files.exists(history().resolve("logs.jsonl")), "the files deleted");
    }

    /**
     * Logs {@code marker} with a count until one is on disk; recording can start a moment after the link.
     *
     * @return the first of these lines on disk, which is not always number 1
     */
    private String record(String marker) throws InterruptedException {
        int[] count = {0};
        session.await(() -> {
            if (!text("logs.jsonl").contains(marker)) {
                Logger.getLogger("Minecraft").info(marker + " " + ++count[0]);
                return false;
            }
            return true;
        }, marker + " on disk");
        session.pass(1_200L);
        Matcher first = Pattern.compile(Pattern.quote(marker) + " \\d+").matcher(text("logs.jsonl"));
        assertThat(first.find()).as(marker + " on disk").isTrue();
        return first.group();
    }

    private void join() {
        new CloudOutboxListener().onJoin(new org.bukkit.event.player.PlayerJoinEvent(server.addPlayer("Notch"),
                (net.kyori.adventure.text.Component) null));
    }

    /** "Revoke and re-pair" in the panel. @return the code, which links this server as {@code serverId} */
    private String revoke(String serverId) throws InterruptedException {
        String code = session.stub().deviceAuthority().issueRepairCode(serverId, "Survival");
        session.stub().closeLive(4401, "credential revoked");
        session.await(() -> !CloudAuthManager.status().isLinked(), "the credential rejected");
        session.pass(1_500L);
        return code;
    }

    private void login(String code) throws Exception {
        try (var messages = CoreCommandMessageTestSupport.bind(UltiTools.getInstance(), "en")) {
            new CloudLoginCommand().login(mock(ConsoleCommandSender.class), code);
            session.await(() -> CloudAuthManager.status().isLinked(), "linked with the code");
        }
    }

    /** @return the numbers of the stored console lines, in file order */
    private List<Long> numbers() {
        return text("logs.jsonl").lines().skip(1)
                .map(line -> JsonParser.parseString(line).getAsJsonObject().get("seq").getAsLong()).toList();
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
