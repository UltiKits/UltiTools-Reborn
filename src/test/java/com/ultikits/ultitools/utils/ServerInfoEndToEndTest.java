package com.ultikits.ultitools.utils;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.ultikits.ultitools.contract.ContractSchemas;
import com.ultikits.ultitools.contract.RecordingChannel;
import com.ultikits.ultitools.manager.PluginJars;
import com.ultikits.ultitools.stub.StubGateway;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;

/**
 * {@code server.info} and the optional fields of {@code plugins.snapshot}, through the production wiring. The
 * in-process gateway checks every frame against its schema, but not whether an optional field needed a capability it
 * refused, so the refusal is asserted here.
 */
@DisplayName("System and plugin information on the panel connection")
@Timeout(value = 120, unit = TimeUnit.SECONDS)
@ExtendWith(TestHelper.UltiToolsStateExtension.class)
class ServerInfoEndToEndTest {

    private static final String DETAILS = "telemetry:plugin-details";
    private static final String INFO = "server:info";
    private static final String SECRET = "S3cret-start-parameter";

    @TempDir
    Path temp;

    private Path plugins;
    private V2StubSession session;

    @BeforeEach
    void setUp() throws Exception {
        MockBukkitHelper.ensureCleanState();
        ServerMock server = MockBukkit.mock();
        MockBukkit.createMockPlugin("Economy");
        plugins = server.getPluginsFolder().toPath();
        Files.createDirectories(plugins);
        PluginJars.write(plugins.resolve("Shop-2.1.jar"), "plugin.yml", """
                name: Shop
                main: x.Shop
                version: 2.1.0
                depend: [Economy, Vault]
                """);
        session = new V2StubSession(temp, server);
    }

    @AfterEach
    void tearDown() throws Exception {
        System.clearProperty("ultitools.test.secret");
        session.close();
        MockBukkitHelper.safeUnmock();
    }

    @Test
    void theServerSaysWhatItRunsOn() throws Exception {
        session.start(null);
        assertThat(helloCapabilities()).contains(INFO, DETAILS);
        JsonObject payload = info();
        assertThat(payload.get("status").getAsString()).isEqualTo("ok");
        JsonObject data = payload.getAsJsonObject("data");
        assertThat(data.getAsJsonObject("java").get("version").getAsString())
                .isEqualTo(System.getProperty("java.version"));
        assertThat(data.getAsJsonObject("testedPaper").get("minecraftVersion").getAsString()).isNotEmpty();
        assertThat(session.actions()).as("a read is not an action").noneMatch(entry -> "server.info".equals(
                entry.getAction()));
    }

    @Test
    void aSwitchedOffMonitoringIsNamedInTheRefusal() throws Exception {
        session.config().set("ultipanel.capabilities.monitoring", false);
        session.start(null);
        assertThat(helloCapabilities()).contains(INFO, DETAILS).doesNotContain("telemetry");
        JsonObject payload = info();
        assertThat(payload.get("code").getAsString()).isEqualTo("disabled_by_config");
        assertThat(payload.getAsJsonObject("details").get("setting").getAsString())
                .isEqualTo("ultipanel.capabilities.monitoring");
        assertThat(session.stub().gateway().received("plugins.snapshot")).isEmpty();
    }

    @Test
    void aFileThatDidNotLoadNamesTheMissingPlugin() throws Exception {
        session.start(null);
        JsonObject first = session.reply("plugins.snapshot", 1).getAsJsonObject("payload");
        assertShop(first);
        assertShop(requestedPlugins());
    }

    @Test
    void theSameOnDemand() throws Exception {
        session.onDemand().start(null);
        assertShop(requestedPlugins());
    }

    @Test
    void anOldGatewayThenANewOne() throws Exception {
        session.refuse(DETAILS, INFO).start(null);
        assertOldFormat(session.reply("plugins.snapshot", 1).getAsJsonObject("payload"));
        assertOldFormat(requestedPlugins());

        session.refuse();
        reconnect();
        assertShop(requestedPlugins());
    }

    @Test
    void aNewGatewayThenAnOldOne() throws Exception {
        session.start(null);
        assertShop(requestedPlugins());
        assertThat(CloudFeatures.installed().gatewayAccepted(new RecordingChannel(), DETAILS))
                .as("an acceptance belongs to its own connection").isFalse();

        session.refuse(DETAILS);
        int earlier = session.connection();
        // The open connection keeps what its gateway accepted, and can send the details until it closes.
        assertShop(requestedPlugins());
        reconnect();
        assertOldFormat(session.replyAfterReconnect(earlier, "plugins.snapshot").getAsJsonObject("payload"));
        assertOldFormat(requestedPlugins());
    }

    @Test
    void aSecretInTheProcessNeverLeaves() throws Exception {
        System.setProperty("ultitools.test.secret", SECRET);
        PluginJars.write(plugins.resolve("Control.jar"), "plugin.yml", "name: Control-" + SECRET.length()
                + "\nversion: 1\n");
        session.start(null);
        info();
        requestedPlugins();
        session.pass(1500);
        String sent = session.stub().gateway().frames().stream().map(StubGateway.Frame::frame)
                .map(JsonObject::toString).collect(Collectors.joining("\n"));
        assertThat(sent).as("the search covers what the feature sends").contains("Control-" + SECRET.length(),
                "\"server.info.result\"");
        assertThat(sent).doesNotContain(SECRET).doesNotContain(plugins.toString());
    }

    private static void assertShop(JsonObject payload) {
        JsonObject economy = named(payload.getAsJsonArray("plugins"), "Economy");
        assertThat(economy.getAsJsonObject("details").keySet())
                .containsExactlyInAnyOrder("authors", "website", "depends", "softDepends", "missing");
        JsonObject shop = named(payload.getAsJsonArray("notLoaded"), "Shop");
        assertThat(shop.toString()).isEqualTo("{\"file\":\"Shop-2.1.jar\",\"name\":\"Shop\",\"version\":\"2.1.0\","
                + "\"reason\":\"missing_dependency\",\"missing\":[\"Vault\"],\"message\":null}");
    }

    private static void assertOldFormat(JsonObject payload) {
        assertThat(payload.keySet()).containsExactly("plugins");
        assertThat(named(payload.getAsJsonArray("plugins"), "Economy").keySet())
                .containsExactlyInAnyOrder("name", "version", "description", "enabled");
    }

    private static JsonObject named(JsonArray entries, String name) {
        for (JsonElement entry : entries) {
            JsonElement value = entry.getAsJsonObject().get("name");
            if (!value.isJsonNull() && name.equals(value.getAsString())) {
                return entry.getAsJsonObject();
            }
        }
        throw new AssertionError("no " + name + " in " + entries);
    }

    /** Closes the connection from the gateway's side and waits until the same process is connected again. */
    private void reconnect() throws InterruptedException {
        int hellos = session.stub().gateway().received("hello").size();
        session.stub().gateway().closeConnectionsUsing(V2StubSession.CREDENTIAL, 1000, "test");
        session.reply("hello", hellos + 1);
        session.await(() -> CloudAuthManager.status().isConnected(), "connected again");
    }

    private JsonObject info() throws InterruptedException {
        session.send("server.info", null, new JsonObject());
        JsonObject frame = session.reply("server.info.result", 1);
        ContractSchemas.assertFrameValid(frame);
        return frame.getAsJsonObject("payload");
    }

    /** Asks for the plugin list and returns the one sent before the answer. */
    private JsonObject requestedPlugins() throws InterruptedException {
        int answers = session.stub().gateway().received("snapshot.request.result").size();
        session.send("snapshot.request", null, JsonParser.parseString("{\"targets\":[\"plugins\"]}")
                .getAsJsonObject());
        session.reply("snapshot.request.result", answers + 1);
        JsonObject frame = session.stub().gateway().received("plugins.snapshot").getLast();
        ContractSchemas.assertFrameValid(frame);
        return frame.getAsJsonObject("payload");
    }

    private List<String> helloCapabilities() {
        return session.stub().gateway().received("hello").getLast().getAsJsonObject("payload")
                .getAsJsonArray("capabilities").asList().stream().map(JsonElement::getAsString).toList();
    }
}
