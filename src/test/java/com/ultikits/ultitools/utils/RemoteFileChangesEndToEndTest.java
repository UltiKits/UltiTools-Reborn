package com.ultikits.ultitools.utils;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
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
import com.ultikits.ultitools.contract.ContractSchemas;
import com.ultikits.ultitools.manager.RemoteActionLog;

/** The three file changes from the stub gateway, through the production wiring, to the disk and back. */
@DisplayName("files:manage end to end: gateway to disk and back")
@ExtendWith(TestHelper.UltiToolsStateExtension.class)
@Timeout(value = 60, unit = TimeUnit.SECONDS)
class RemoteFileChangesEndToEndTest {

    private static final String SWITCH = "ultipanel.capabilities.file-write";

    @TempDir
    Path temp;
    private V2StubSession session;
    private ServerRoot.TestScope root;
    private Path plugins;

    @BeforeEach
    void setUp() throws Exception {
        MockBukkitHelper.ensureCleanState();
        session = new V2StubSession(temp, MockBukkit.mock());
        root = ServerRoot.overrideForTestBoot(session.serverRoot().toFile());
        plugins = Files.createDirectories(session.serverRoot().resolve("plugins"));
        Files.writeString(plugins.resolve("a.txt"), "source\n");
    }

    @AfterEach
    void tearDown() throws Exception {
        try {
            session.close();
        } finally {
            root.close();
            MockBukkitHelper.safeUnmock();
        }
    }

    @Test
    @DisplayName("with file-write off the capability is declared and every request names the setting")
    void switchedOffIsDeclaredAndRefused() throws Exception {
        session.start(null);
        assertThat(session.reply("hello", 1).getAsJsonObject("payload").getAsJsonArray("capabilities").toString())
                .contains("\"files:manage\"").doesNotContain("files:write");
        for (JsonObject answer : new JsonObject[] {create("plugins/n.txt"),
                change("files.move", "plugins/a.txt", "plugins/b.txt"),
                change("files.copy", "plugins/a.txt", "plugins/b.txt")}) {
            assertThat(answer.get("code").getAsString()).isEqualTo("disabled_by_config");
            assertThat(answer.getAsJsonObject("details").get("setting").getAsString()).isEqualTo(SWITCH);
        }
        assertThat(plugins).isDirectoryNotContaining(path -> !path.endsWith("a.txt"));
        assertThat(session.actions()).extracting(RemoteActionLog.Entry::getVerdict)
                .containsOnly(RemoteActionLog.Verdict.DENIED).hasSize(3);
    }

    @Test
    @DisplayName("create, copy and move reach the disk; a taken name and a protected name change nothing")
    void changesReachTheDisk() throws Exception {
        session.config().set(SWITCH, true);
        session.start(null);
        assertThat(create("plugins/n.txt").get("status").getAsString()).isEqualTo("ok");
        assertThat(change("files.copy", "plugins/a.txt", "plugins/b.txt").get("status").getAsString()).isEqualTo("ok");
        assertThat(change("files.move", "plugins/a.txt", "plugins/c.txt").get("status").getAsString()).isEqualTo("ok");
        assertThat(plugins.resolve("a.txt")).doesNotExist();
        assertThat(plugins.resolve("b.txt")).hasContent("source\n");
        assertThat(plugins.resolve("c.txt")).hasContent("source\n");

        JsonObject taken = change("files.move", "plugins/c.txt", "plugins/n.txt");
        assertThat(taken.get("code").getAsString()).isEqualTo("already_exists");
        JsonObject jar = change("files.move", "plugins/c.txt", "plugins/c.jar");
        assertThat(jar.get("code").getAsString()).isEqualTo("path_not_allowed");
        assertThat(jar.get("message").getAsString()).contains("'c.jar' has a protected extension");
        assertThat(plugins.resolve("n.txt")).isEmptyFile();
        assertThat(plugins.resolve("c.txt")).hasContent("source\n");
        assertThat(session.actions()).hasSize(5);
        assertThat(session.stub().accessLog().count("WS-INVALID")).isZero();
    }

    @Test
    @DisplayName("on a connection that did not accept the capability a request changes nothing")
    void notAcceptedChangesNothing() throws Exception {
        session.config().set(SWITCH, true);
        session.start(null);
        session.stub().gateway().refuseCapabilities(Set.of("files:manage"));
        int hellos = session.stub().gateway().received("hello").size();
        CloudSession.current().invalidate();
        CloudTestAccess.storeLinkedCredential("Survival", V2StubSession.SERVER_ID);
        PluginInitiationUtils.resumeSavedCredentialOnStartup();
        PluginInitiationUtils.initWebsocket();
        session.reply("hello", hellos + 1);
        session.await(() -> CloudAuthManager.status().isConnected(), "connected again");

        String id = session.send("files.move", "basic", paths("plugins/a.txt", "plugins/b.txt")).get("id").getAsString();
        JsonObject error = session.reply("error", 1);
        assertThat(error.get("replyTo").getAsString()).isEqualTo(id);
        assertThat(error.getAsJsonObject("payload").get("code").getAsString()).isEqualTo("capability_not_accepted");
        assertThat(new String(Files.readAllBytes(plugins.resolve("a.txt")), StandardCharsets.UTF_8))
                .isEqualTo("source\n");
    }

    private JsonObject create(String path) throws InterruptedException {
        JsonObject payload = new JsonObject();
        payload.addProperty("path", path);
        payload.addProperty("type", "file");
        return answer("files.create", "file", payload);
    }

    private JsonObject change(String type, String from, String to) throws InterruptedException {
        return answer(type, "basic", paths(from, to));
    }

    private static JsonObject paths(String from, String to) {
        JsonObject payload = new JsonObject();
        payload.addProperty("from", from);
        payload.addProperty("to", to);
        return payload;
    }

    private JsonObject answer(String type, String fixture, JsonObject payload) throws InterruptedException {
        int before = session.stub().gateway().received(type + ".result").size();
        String id = session.send(type, fixture, payload).get("id").getAsString();
        JsonObject frame = session.reply(type + ".result", before + 1);
        ContractSchemas.assertFrameValid(frame);
        assertThat(frame.get("replyTo").getAsString()).isEqualTo(id);
        return frame.getAsJsonObject("payload");
    }
}
