package com.ultikits.ultitools.utils;

import com.google.gson.JsonElement;
import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.api.UltiToolsAPI;
import com.ultikits.ultitools.context.SimpleContainer;
import com.ultikits.ultitools.interfaces.DataStore;
import com.ultikits.ultitools.manager.CommandManager;
import com.ultikits.ultitools.manager.DependenceManagers;
import com.ultikits.ultitools.manager.ListenerManager;
import com.ultikits.ultitools.manager.PluginManager;
import com.ultikits.ultitools.stub.UltiCloudStub;
import com.ultikits.ultitools.websocket.PanelResponderRegistry;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.PluginDescriptionFile;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockbukkit.mockbukkit.MockBukkit;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

@Timeout(30)
@SuppressWarnings("PMD.AvoidAccessibilityAlteration")
@ExtendWith(TestHelper.UltiToolsStateExtension.class)
class CapabilityObservationTest {
    private static final String SERVER_ID = "01JTESTSERVER0000000000000";
    private static final String CREDENTIAL = "ucs_TESTSECRET";
    private static final String EXTERNAL_NAME = "ExternalProbe";
    private static final String EXTERNAL_VERSION = "2.3.1";
    private static final String EXTERNAL_CAPABILITY = "modules:externalprobe@2.3.1";
    private static final String MODULE_CAPABILITY = "modules:module-probe@1.4.0";
    private static final long CAPABILITY_CHECK_MS = 350;
    private static final long RECONNECT_TIMEOUT_MS = 5_000;
    private static final long QUIET_WINDOW_MS = 2_400;

    @TempDir
    Path temp;

    private final PanelResponderRegistry responders = new PanelResponderRegistry();
    private final SimpleContainer parent = new SimpleContainer();
    private UltiCloudStub.Handle stub;
    private CloudFeatures features;

    @BeforeEach
    void setUp() throws Exception {
        MockBukkitHelper.ensureCleanState();
        MockBukkit.mock();
        parent.refresh();
        PluginManager modules = spy(new PluginManager());
        UltiToolsPlugin module = mock(UltiToolsPlugin.class);
        when(module.getPluginName()).thenReturn("ModuleProbe");
        when(module.getIdentifyString()).thenReturn("module-probe");
        when(module.getVersion()).thenReturn("1.4.0");
        when(modules.getPluginList()).thenReturn(List.of(module));
        when(modules.findRegistrationOwner("ModuleProbe")).thenReturn(module);
        DependenceManagers dependencies = mock(DependenceManagers.class);
        when(dependencies.getContext()).thenReturn(parent);
        var config = new YamlConfiguration();
        var dataFolder = Files.createDirectories(temp.resolve("UltiTools")).toFile();
        var commands = mock(CommandManager.class);
        var dataStore = mock(DataStore.class, CALLS_REAL_METHODS);
        var framework = TestHelper.mockUltiToolsInstance(plugin -> {
            when(plugin.getDescription()).thenReturn(new PluginDescriptionFile("UltiTools", "7.2.0", "test.UltiTools"));
            when(plugin.getConfig()).thenReturn(config);
            when(plugin.getDataFolder()).thenReturn(dataFolder);
            when(plugin.getPluginManager()).thenReturn(modules);
            when(plugin.getPanelResponderRegistry()).thenReturn(responders);
            when(plugin.getDependenceManagers()).thenReturn(dependencies);
            when(plugin.getCommandManager()).thenReturn(commands);
            when(plugin.getListenerManager()).thenReturn(new ListenerManager());
            when(plugin.getDataStore()).thenReturn(dataStore);
        });
        CloudTestAccess.useTemporaryCredentials(Files.createDirectory(temp.resolve("state")));
        stub = UltiCloudStub.start(UltiCloudStub.Options.defaults().accessLog(temp.resolve("access.log"))
                .acceptCredential(CREDENTIAL, SERVER_ID));
        CloudSession.setAgentEndpointOverrideForTesting(URI.create("ws://127.0.0.1:" + stub.httpPort() + "/v1/agent"));
        CloudTestAccess.storeLinkedCredential("Survival", SERVER_ID);
        CloudFeatures.Bindings bindings = CloudFeatures.Bindings.forPlugin(framework);
        bindings.capabilityCheckMillis = CAPABILITY_CHECK_MS;
        bindings.mainTimer = null;
        features = CloudFeatures.start(bindings);
    }

    @AfterEach
    void tearDown() throws Exception {
        CloudTestAccess.reset();
        if (features != null) {
            features.shutdown();
        }
        if (stub != null) {
            stub.close();
        }
        UltiToolsAPI.disconnectAll();
        responders.shutdown();
        parent.close();
        MockBukkitHelper.safeUnmock();
        Field instance = UltiTools.class.getDeclaredField("ultiTools");
        instance.setAccessible(true);
        instance.set(null, null);
    }

    @Test
    void versionLookupIsNotPartOfThePublicPluginManagerApi() {
        assertThat(PluginManager.class.getMethods()).extracting(Method::getName)
                .doesNotContain("findConnectedExternalVersion");
    }

    @Test
    void lateModuleAndExternalResponderBurstAreDeclaredInOneNewHello() throws Exception {
        connect();
        assertThat(declaredInHello(0)).doesNotContain(MODULE_CAPABILITY, EXTERNAL_CAPABILITY);
        JavaPlugin external = connectExternal(EXTERNAL_NAME);
        register("module-probe.echo", "ModuleProbe");
        register("externalprobe.echo", external.getName());
        register("burst-first.echo", "Burst-First");
        register("burst-second.echo", "Burst-Second");
        register("burst-third.echo", "Burst-Third");

        assertThat(stub.gateway().awaitReceived("hello", 2, RECONNECT_TIMEOUT_MS)).hasSize(2);
        assertThat(declaredInHello(1)).contains(MODULE_CAPABILITY, EXTERNAL_CAPABILITY,
                "modules:burst-first@0.0.0", "modules:burst-second@0.0.0", "modules:burst-third@0.0.0");
        register("externalprobe.other", external.getName());
        assertNoFurtherHello(2);
    }

    @Test
    void externalResponderUsesThePluginVersionInTheFirstHello() throws Exception {
        JavaPlugin external = connectExternal(EXTERNAL_NAME);
        register("externalprobe.echo", external.getName());

        connect();

        assertThat(declaredInHello(0)).contains(EXTERNAL_CAPABILITY).doesNotContain("modules:externalprobe@0.0.0");
    }

    @Test
    void disconnectWithdrawsTheExternalCapabilityInOneNewHello() throws Exception {
        JavaPlugin external = connectExternal(EXTERNAL_NAME);
        register("externalprobe.echo", external.getName());
        connect();
        assertThat(declaredInHello(0)).anyMatch(name -> name.startsWith("modules:externalprobe@"));

        UltiToolsAPI.disconnect(external);

        assertThat(responders.ownerModules()).doesNotContain(EXTERNAL_NAME);
        assertThat(stub.gateway().awaitReceived("hello", 2, RECONNECT_TIMEOUT_MS)).hasSize(2);
        assertThat(declaredInHello(1)).noneMatch(name -> name.startsWith("modules:externalprobe@"));
        assertNoFurtherHello(2);
    }

    @Test
    void invalidLateExternalIdIsSkippedAndWarnedOnceWithoutReconnecting() throws Exception {
        assertWarningOnceFor("Invalid_Probe", "invalid_probe.echo", "cannot form a protocol module identifier");
        assertThat(declaredInHello(0)).noneMatch(name -> name.startsWith("modules:"));
    }

    @Test
    void collidingExternalIdentifierWarnsOnceAndKeepsTheDeclaredOwner() throws Exception {
        register("module-probe.echo", "ModuleProbe");
        assertWarningOnceFor("module-probe", "module-probe.external", "collides with");
        assertThat(declaredInHello(0)).contains(MODULE_CAPABILITY).doesNotContain("modules:module-probe@2.3.1");
    }

    private void assertWarningOnceFor(String externalName, String responderType, String message) throws Exception {
        Logger logger = Logger.getLogger(ModuleCapabilities.class.getName());
        List<LogRecord> records = new CopyOnWriteArrayList<>();
        Handler capture = new Handler() {
            @Override public void publish(LogRecord record) { records.add(record); }
            @Override public void flush() { /* Nothing to flush. */ }
            @Override public void close() { /* No resources to release. */ }
        };
        logger.addHandler(capture);
        try {
            connect();
            JavaPlugin external = connectExternal(externalName);
            register(responderType, external.getName());

            assertNoFurtherHello(1);
            assertThat(records).filteredOn(record -> record.getLevel() == Level.WARNING)
                    .extracting(LogRecord::getMessage).singleElement().asString()
                    .contains(externalName, message);
        } finally {
            logger.removeHandler(capture);
        }
    }

    private void connect() throws Exception {
        assertThat(PluginInitiationUtils.resumeSavedCredentialOnStartup()).isTrue();
        PluginInitiationUtils.initWebsocket();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (!CloudAuthManager.status().isConnected() && System.nanoTime() < deadline) {
            Thread.sleep(20);
        }
        assertThat(CloudAuthManager.status().isConnected()).as("the first welcome was processed").isTrue();
    }

    private void assertNoFurtherHello(int expected) throws InterruptedException {
        assertThat(stub.gateway().awaitReceived("hello", expected + 1, QUIET_WINDOW_MS)).hasSize(expected);
    }

    private List<String> declaredInHello(int index) {
        return stub.gateway().received("hello").get(index).getAsJsonObject("payload").getAsJsonArray("capabilities")
                .asList().stream().map(JsonElement::getAsString).toList();
    }

    private static JavaPlugin connectExternal(String name) {
        JavaPlugin external = MockBukkit.createMockPlugin(name, EXTERNAL_VERSION);
        UltiToolsAPI.connect(external);
        return external;
    }

    private void register(String type, String owner) {
        responders.registerResponder(type, CompletableFuture::completedFuture, owner);
    }
}
