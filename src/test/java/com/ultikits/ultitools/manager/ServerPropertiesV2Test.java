package com.ultikits.ultitools.manager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.never;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockbukkit.mockbukkit.MockBukkit;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.ultikits.ultitools.contract.ContractFixtures;
import com.ultikits.ultitools.entities.Capability;
import com.ultikits.ultitools.contract.RecordingChannel;
import com.ultikits.ultitools.utils.AgentMessageRouter;
import com.ultikits.ultitools.utils.MockBukkitHelper;
import com.ultikits.ultitools.utils.TestHelper;

/**
 * The protocol 2.1.0 {@code properties.get} / {@code properties.update} surface over the existing
 * line-preserving {@link ServerPropertiesManager} rewrite.
 *
 * <p>Two things are pinned here beyond the happy path. The optimistically concurrent write: an
 * update carries the version the panel read, and a file whose bytes no longer hash to it is
 * answered {@code file_changed} with every byte intact. And the maintainer's decision that
 * {@code online-mode} and {@code white-list} are never remotely writable: rejected by the strict
 * payload shape at the router and, independently, refused by the manager's own write path if a
 * future caller bypasses it.</p>
 */
@DisplayName("UltiCloud v2 properties.get / properties.update")
@Timeout(value = 60, unit = TimeUnit.SECONDS)
@ExtendWith(TestHelper.UltiToolsStateExtension.class)
class ServerPropertiesV2Test {

    private static final String SAMPLE = "motd=A Minecraft Server\n"
            + "max-players=20\n"
            + "difficulty=normal\n"
            + "gamemode=survival\n"
            + "spawn-protection=16\n"
            + "pvp=true\n"
            + "view-distance=10\n"
            + "online-mode=true\n"
            + "white-list=false\n"
            + "spawn-animals=true\n"
            + "rcon.password=secret123\n"
            + "server-port=25565\n";

    @TempDir
    Path tmp;

    private Path propsFile;
    private ServerPropertiesManager properties;
    private RemotePropertiesHandler handler;
    private AgentMessageRouter router;
    private RecordingChannel channel;
    private List<RemoteActionLog.Entry> audit;
    /** Whether the server is disabling, as the handler's read-audit check sees it. */
    private volatile boolean disabling;

    @BeforeEach
    void setUp() throws IOException {
        MockBukkitHelper.ensureCleanState();
        MockBukkit.mock();
        MockBukkit.createMockPlugin();

        Logger logger = mock(Logger.class);
        TestHelper.mockUltiToolsInstance(ultiTools -> {
            lenient().when(ultiTools.getLogger()).thenReturn(logger);
            lenient().when(ultiTools.getConfig()).thenReturn(new YamlConfiguration());
        });

        propsFile = tmp.resolve("server.properties");
        Files.write(propsFile, SAMPLE.getBytes(StandardCharsets.UTF_8));
        properties = spy(new ServerPropertiesManager(tmp.toFile()));
        audit = Collections.synchronizedList(new ArrayList<RemoteActionLog.Entry>());
        handler = new RemotePropertiesHandler(properties, audit::add, () -> !disabling);
        router = new AgentMessageRouter(capability -> true, capability -> "disabled");
        router.register("properties.get", handler);
        router.register("properties.update", handler);
        channel = new RecordingChannel();
    }

    @AfterEach
    void tearDown() {
        MockBukkitHelper.safeUnmock();
    }

    // --------------------------------------------------------------------------------------
    // properties.get
    // --------------------------------------------------------------------------------------

    @Test
    @DisplayName("get answers the present readable keys typed, the 12 writable keys and the raw-bytes version")
    void getAnswersTypedValuesAndTheWritableSet() throws IOException {
        JsonObject frame = ContractFixtures.object("fixtures/agent/properties.get/valid/all.json");
        router.dispatch(frame.toString(), channel);

        JsonObject payload = only(channel).getAsJsonObject("payload");
        assertThat(payload.get("status").getAsString()).isEqualTo("ok");
        JsonObject data = payload.getAsJsonObject("data");
        JsonObject values = data.getAsJsonObject("values");

        assertThat(values.get("motd").getAsString()).isEqualTo("A Minecraft Server");
        assertThat(values.get("max-players").getAsInt()).isEqualTo(20);
        assertThat(values.get("difficulty").getAsString()).isEqualTo("normal");
        assertThat(values.get("gamemode").getAsString()).isEqualTo("survival");
        assertThat(values.get("spawn-protection").getAsInt()).isEqualTo(16);
        assertThat(values.get("view-distance").getAsInt()).isEqualTo(10);
        assertThat(values.get("pvp").getAsBoolean()).isTrue();
        assertThat(values.get("online-mode").getAsBoolean()).isTrue();
        assertThat(values.get("white-list").getAsBoolean()).isFalse();
        assertThat(values.has("allow-flight")).isFalse();
        assertThat(values.has("rcon.password")).isFalse();
        assertThat(values.has("server-port")).isFalse();

        assertThat(strings(data.getAsJsonArray("writable"))).containsExactly(
                "motd", "max-players", "difficulty", "gamemode", "spawn-protection", "view-distance",
                "simulation-distance", "pvp", "allow-flight", "spawn-monsters", "allow-nether",
                "enable-command-block");
        assertThat(data.get("version").getAsString())
                .isEqualTo(RemoteFilesEndToEndTest.sha256(Files.readAllBytes(propsFile)));
    }

    @Test
    @DisplayName("a value that does not parse to its key's type is left out, not reported wrongly")
    void unparseableValuesAreOmitted() throws IOException {
        Files.write(propsFile, ("motd=Hi\nmax-players=lots\ndifficulty=weird\nview-distance=999\n"
                + "pvp=maybe\ngamemode=Survival\n").getBytes(StandardCharsets.UTF_8));

        router.dispatch(ContractFixtures.object("fixtures/agent/properties.get/valid/all.json").toString(), channel);

        JsonObject payload = only(channel).getAsJsonObject("payload");
        assertThat(payload.get("status").getAsString()).isEqualTo("ok");
        JsonObject values = payload.getAsJsonObject("data").getAsJsonObject("values");
        assertThat(values.has("motd")).isTrue();
        assertThat(values.has("max-players")).isFalse();
        assertThat(values.has("difficulty")).isFalse();
        assertThat(values.has("view-distance")).isFalse();
        assertThat(values.has("pvp")).isFalse();
        assertThat(values.get("gamemode").getAsString()).isEqualTo("survival");
    }

    @Test
    @DisplayName("a missing server.properties is not_found and a non-UTF-8 one is file_not_editable")
    void getRefusesAbsentAndNonEditableFiles() throws IOException {
        Files.delete(propsFile);
        assertGetError("not_found");

        Files.write(propsFile, new byte[]{'m', 'o', 't', 'd', '=', (byte) 0xE9, '\n'});
        assertGetError("file_not_editable");
    }

    // --------------------------------------------------------------------------------------
    // properties.update
    // --------------------------------------------------------------------------------------

    @Test
    @DisplayName("an update with the current version rewrites only the named lines and answers the new version")
    void updateWithCurrentVersionRewritesOnlyNamedLines() throws IOException {
        String baseVersion = RemoteFilesEndToEndTest.sha256(Files.readAllBytes(propsFile));
        JsonObject frame = ContractFixtures.object("fixtures/agent/properties.update/valid/motd-and-view-distance.json");
        frame.getAsJsonObject("payload").addProperty("baseVersion", baseVersion);
        router.dispatch(frame.toString(), channel);

        JsonObject payload = only(channel).getAsJsonObject("payload");
        assertThat(payload.get("status").getAsString()).isEqualTo("ok");
        JsonObject data = payload.getAsJsonObject("data");
        assertThat(keyOutcomes(data)).containsExactly("motd=true", "view-distance=true", "pvp=true");

        String expected = SAMPLE.replace("motd=A Minecraft Server", "motd=Welcome")
                .replace("view-distance=10", "view-distance=12")
                .replace("pvp=true", "pvp=false");
        assertThat(new String(Files.readAllBytes(propsFile), StandardCharsets.UTF_8)).isEqualTo(expected);
        assertThat(data.get("version").getAsString())
                .isEqualTo(RemoteFilesEndToEndTest.sha256(Files.readAllBytes(propsFile)));
        assertThat(data.get("version").getAsString()).isNotEqualTo(baseVersion);
    }

    @Test
    @DisplayName("a stale version is file_changed and every byte of the operator's file survives")
    void staleVersionLeavesTheFileUntouched() throws IOException {
        String stale = RemoteFilesEndToEndTest.sha256(new byte[0]);
        byte[] before = Files.readAllBytes(propsFile);
        JsonObject frame = ContractFixtures.object("fixtures/agent/properties.update/valid/motd-and-view-distance.json");
        frame.getAsJsonObject("payload").addProperty("baseVersion", stale);
        router.dispatch(frame.toString(), channel);

        JsonObject payload = only(channel).getAsJsonObject("payload");
        assertThat(payload.get("status").getAsString()).isEqualTo("error");
        assertThat(payload.get("code").getAsString()).isEqualTo("file_changed");
        assertThat(Files.readAllBytes(propsFile)).isEqualTo(before);
    }

    @Test
    @DisplayName("a key the file does not define fails on its own while the others are applied")
    void absentKeyMakesTheReplyPartial() throws IOException {
        String baseVersion = RemoteFilesEndToEndTest.sha256(Files.readAllBytes(propsFile));
        JsonObject changes = new JsonObject();
        changes.addProperty("motd", "Partial");
        changes.addProperty("allow-flight", true);
        router.dispatch(updateRequest(baseVersion, changes).toString(), channel);

        JsonObject payload = only(channel).getAsJsonObject("payload");
        assertThat(payload.get("status").getAsString()).isEqualTo("partial");
        assertThat(keyOutcomes(payload.getAsJsonObject("data")))
                .containsExactly("motd=true", "allow-flight=false");
        JsonArray keys = payload.getAsJsonObject("data").getAsJsonArray("keys");
        assertThat(keys.get(1).getAsJsonObject().get("message").getAsString()).isNotEmpty();
        assertThat(new String(Files.readAllBytes(propsFile), StandardCharsets.UTF_8))
                .isEqualTo(SAMPLE.replace("motd=A Minecraft Server", "motd=Partial"));
    }

    @Test
    @DisplayName("every invalid properties.update fixture is invalid_message and the file is untouched")
    void invalidUpdateFixturesNeverTouchTheFile() throws IOException {
        byte[] before = Files.readAllBytes(propsFile);
        for (ContractFixtures.Fixture fixture : ContractFixtures.invalidFrames("properties.update")) {
            channel.clear();
            router.dispatch(fixture.frame().toString(), channel);
            JsonObject frame = only(channel);
            assertThat(frame.get("type").getAsString()).as(fixture.path()).isEqualTo("error");
            assertThat(frame.getAsJsonObject("payload").get("code").getAsString())
                    .as(fixture.path()).isEqualTo("invalid_message");
        }
        assertThat(Files.readAllBytes(propsFile)).isEqualTo(before);
    }

    @Test
    @DisplayName("empty changes with the real baseVersion replies to the request without entering the writer")
    void emptyChangesWithMatchingVersionNeverReachTheFile() throws IOException {
        byte[] before = Files.readAllBytes(propsFile);
        java.nio.file.attribute.FileTime modified = Files.getLastModifiedTime(propsFile);
        JsonObject request = updateRequest(RemoteFilesEndToEndTest.sha256(before), new JsonObject());
        router.dispatch(request.toString(), channel);

        JsonObject reply = only(channel);
        assertThat(reply.get("replyTo").getAsString()).isEqualTo(request.get("id").getAsString());
        assertThat(reply.get("type").getAsString()).isEqualTo("error");
        assertThat(reply.getAsJsonObject("payload").get("code").getAsString()).isEqualTo("invalid_message");
        verify(properties, never()).updateWithBaseVersion(anyString(), anyMap());
        assertThat(Files.readAllBytes(propsFile)).isEqualTo(before);
        assertThat(Files.getLastModifiedTime(propsFile)).isEqualTo(modified);
    }

    /**
     * Empty changes fail through the shared payload-validation path (an unchecked invalid_message
     * the router answers), like every other schema check, instead of replying from the handler
     * itself (issue #764).
     */
    @Test
    @DisplayName("empty changes fail through the shared payload-validation path, not a handler-local reply")
    void emptyChangesThrowTheSharedValidationFailure() throws IOException {
        byte[] before = Files.readAllBytes(propsFile);
        JsonObject frame = updateRequest(RemoteFilesEndToEndTest.sha256(before), new JsonObject());
        com.ultikits.ultitools.websocket.CloudRequest request = new com.ultikits.ultitools.websocket.CloudRequest(
                frame.get("id").getAsString(), "properties.update", frame.get("ts").getAsLong(), null,
                frame.getAsJsonObject("payload"));

        RuntimeException thrown = org.junit.jupiter.api.Assertions.assertThrows(RuntimeException.class,
                () -> handler.handle(request, channel));

        assertThat(thrown.getClass().getSimpleName()).isEqualTo("InvalidFrameException");
        assertThat(channel.frames()).as("the handler itself sends nothing").isEmpty();
        verify(properties, never()).updateWithBaseVersion(anyString(), anyMap());
    }

    @Test
    @DisplayName("the manager refuses online-mode, white-list and any key outside the 12 even when called directly")
    void directUpdateRefusesTheTwoSecurityKeys() throws IOException {
        String baseVersion = RemoteFilesEndToEndTest.sha256(Files.readAllBytes(propsFile));
        Map<String, String> changes = new LinkedHashMap<>();
        changes.put("online-mode", "false");
        changes.put("white-list", "true");
        changes.put("spawn-animals", "false");
        changes.put("motd", "Still Applied");

        ServerPropertiesManager.PropertiesUpdateResult result =
                properties.updateWithBaseVersion(baseVersion, changes);

        assertThat(result.getOutcome()).isEqualTo(ServerPropertiesManager.PropertiesUpdateResult.Outcome.PARTIAL);
        assertThat(result.getKeys()).hasSize(4);
        for (ServerPropertiesManager.PropertyKeyResult key : result.getKeys()) {
            assertThat(key.isOk()).as(key.getKey()).isEqualTo("motd".equals(key.getKey()));
        }
        String text = new String(Files.readAllBytes(propsFile), StandardCharsets.UTF_8);
        assertThat(text).contains("online-mode=true\nwhite-list=false\nspawn-animals=true\n");
        assertThat(text).contains("motd=Still Applied");
    }

    @Test
    @DisplayName("properties.get rejects any payload field with invalid_message")
    void getRejectsParameters() {
        ContractFixtures.Fixture fixture = ContractFixtures.invalidFrames("properties.get").get(0);
        channel.clear();
        router.dispatch(fixture.frame().toString(), channel);
        assertThat(only(channel).getAsJsonObject("payload").get("code").getAsString()).isEqualTo("invalid_message");
    }

    // --------------------------------------------------------------------------------------
    // the action log
    // --------------------------------------------------------------------------------------

    @Test
    @DisplayName("a completed update is allowed in the action log with key names only, never values")
    void completedUpdateIsAuditedWithKeyNamesOnly() throws IOException {
        String baseVersion = RemoteFilesEndToEndTest.sha256(Files.readAllBytes(propsFile));
        JsonObject changes = new JsonObject();
        changes.addProperty("motd", "secret value");
        router.dispatch(updateRequest(baseVersion, changes).toString(), channel);

        JsonObject payload = only(channel).getAsJsonObject("payload");
        assertThat(payload.get("status").getAsString()).isIn("ok", "partial");
        assertThat(audit).hasSize(1);
        RemoteActionLog.Entry entry = audit.get(0);
        assertThat(entry.getCapability()).isEqualTo(Capability.SERVER_PROPERTIES.name());
        assertThat(entry.getAction()).isEqualTo("properties.update");
        assertThat(entry.getTarget()).isEqualTo("motd");
        assertThat(entry.getActor()).isEqualTo("panel");
        assertThat(entry.getVerdict()).isEqualTo(RemoteActionLog.Verdict.ALLOWED);
        assertThat(entry.getTarget()).doesNotContain("secret");
    }

    @Test
    @DisplayName("a stale-version update is denied in the action log with the text the panel received")
    void staleUpdateIsAuditedAsDenied() throws IOException {
        String stale = RemoteFilesEndToEndTest.sha256(new byte[0]);
        JsonObject changes = new JsonObject();
        changes.addProperty("motd", "Welcome");
        router.dispatch(updateRequest(stale, changes).toString(), channel);

        JsonObject payload = only(channel).getAsJsonObject("payload");
        assertThat(payload.get("code").getAsString()).isEqualTo("file_changed");
        assertThat(audit).hasSize(1);
        assertThat(audit.get(0).getVerdict()).isEqualTo(RemoteActionLog.Verdict.DENIED);
        assertThat(audit.get(0).getTarget()).isEqualTo("motd");
        assertThat(audit.get(0).getReason()).isEqualTo(payload.get("message").getAsString());
    }

    @Test
    @DisplayName("a served get is one allowed entry naming server.properties, never a value")
    void servedGetIsAuditedAsAllowed() {
        router.dispatch(ContractFixtures.object("fixtures/agent/properties.get/valid/all.json").toString(), channel);

        assertThat(only(channel).getAsJsonObject("payload").get("status").getAsString()).isEqualTo("ok");
        assertThat(audit).hasSize(1);
        RemoteActionLog.Entry entry = audit.get(0);
        assertThat(entry.getCapability()).isEqualTo(Capability.SERVER_PROPERTIES.name());
        assertThat(entry.getAction()).isEqualTo("properties.get");
        assertThat(entry.getTarget()).isEqualTo("server.properties");
        assertThat(entry.getActor()).isEqualTo("panel");
        assertThat(entry.getVerdict()).isEqualTo(RemoteActionLog.Verdict.ALLOWED);
        assertThat(entry.getReason()).isNull();
    }

    @Test
    @DisplayName("a refused get is one denied entry with the text the panel received; a malformed one records nothing")
    void refusedGetIsAuditedAsDenied() throws IOException {
        Files.delete(propsFile);
        assertGetError("not_found");
        assertThat(audit).hasSize(1);
        assertThat(audit.get(0).getAction()).isEqualTo("properties.get");
        assertThat(audit.get(0).getVerdict()).isEqualTo(RemoteActionLog.Verdict.DENIED);
        assertThat(audit.get(0).getReason())
                .isEqualTo(only(channel).getAsJsonObject("payload").get("message").getAsString());

        Files.write(propsFile, new byte[]{'m', 'o', 't', 'd', '=', (byte) 0xE9, '\n'});
        assertGetError("file_not_editable");
        assertThat(audit).hasSize(2);
        assertThat(audit.get(1).getVerdict()).isEqualTo(RemoteActionLog.Verdict.DENIED);
        assertThat(audit.get(1).getReason())
                .isEqualTo(only(channel).getAsJsonObject("payload").get("message").getAsString());

        channel.clear();
        router.dispatch(ContractFixtures.invalidFrames("properties.get").get(0).frame().toString(), channel);
        assertThat(only(channel).getAsJsonObject("payload").get("code").getAsString()).isEqualTo("invalid_message");
        assertThat(audit).hasSize(2);
    }

    @Test
    @DisplayName("while the server disables a get is answered but not recorded")
    void getWhileDisablingIsAnsweredButNotAudited() throws IOException {
        disabling = true;
        router.dispatch(ContractFixtures.object("fixtures/agent/properties.get/valid/all.json").toString(), channel);
        assertThat(only(channel).getAsJsonObject("payload").get("status").getAsString()).isEqualTo("ok");
        Files.delete(propsFile);
        assertGetError("not_found");
        assertThat(audit).isEmpty();
    }

    // --------------------------------------------------------------------------------------
    // helpers
    // --------------------------------------------------------------------------------------

    private void assertGetError(String code) {
        channel.clear();
        router.dispatch(ContractFixtures.object("fixtures/agent/properties.get/valid/all.json").toString(), channel);
        JsonObject payload = only(channel).getAsJsonObject("payload");
        assertThat(payload.get("status").getAsString()).isEqualTo("error");
        assertThat(payload.get("code").getAsString()).isEqualTo(code);
    }

    private static JsonObject updateRequest(String baseVersion, JsonObject changes) {
        JsonObject frame = ContractFixtures.object("fixtures/agent/properties.update/valid/motd-and-view-distance.json");
        JsonObject payload = new JsonObject();
        payload.addProperty("baseVersion", baseVersion);
        payload.add("changes", changes);
        frame.add("payload", payload);
        return frame;
    }

    private static String[] keyOutcomes(JsonObject data) {
        JsonArray keys = data.getAsJsonArray("keys");
        String[] outcomes = new String[keys.size()];
        for (int i = 0; i < keys.size(); i++) {
            JsonObject entry = keys.get(i).getAsJsonObject();
            outcomes[i] = entry.get("key").getAsString() + "=" + entry.get("ok").getAsBoolean();
        }
        return outcomes;
    }

    private static List<String> strings(JsonArray array) {
        List<String> values = new ArrayList<>();
        for (JsonElement element : array) {
            values.add(element.getAsString());
        }
        return values;
    }

    private static JsonObject only(RecordingChannel recorded) {
        assertThat(recorded.frames()).hasSize(1);
        return recorded.frames().get(0);
    }
}
