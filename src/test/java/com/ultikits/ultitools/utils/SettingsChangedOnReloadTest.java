package com.ultikits.ultitools.utils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.File;
import java.lang.reflect.Field;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.PluginDescriptionFile;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockbukkit.mockbukkit.MockBukkit;

import com.google.gson.JsonObject;
import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.entities.Capability;
import com.ultikits.ultitools.manager.RemoteActionLog;
import com.ultikits.ultitools.manager.LogStreamManager;
import com.ultikits.ultitools.manager.PluginManager;
import com.ultikits.ultitools.stub.UltiCloudStub;
import com.ultikits.ultitools.websocket.PanelConnectionLog;

/**
 * Plan 22-22 Task 3 (S-53, contract {@code handshake.ts}, SEMANTICS 20): {@code /ul reload} reports a changed
 * {@code ultipanel.capabilities.power-actions} once, as {@code settings.changed}, on the open connection; an unchanged
 * value is not repeated; a reload while offline sends nothing and the next hello carries the new value. The reload is
 * driven through the real {@code UltiTools#reloadPluginsAndReport()}.
 * <p>
 * A reload that adds or removes a declared capability closes the connection normally (1000) and reconnects, so the
 * next hello declares the new set (backend decision: capabilities are negotiated only at the handshake); then no
 * {@code settings.changed} is sent, because the new hello carries the settings.
 */
@DisplayName("settings.changed on /ul reload")
@Timeout(value = 120, unit = TimeUnit.SECONDS)
@SuppressWarnings("PMD.AvoidAccessibilityAlteration") // the test re-publishes the UltiTools singleton and its fields
@ExtendWith(TestHelper.UltiToolsStateExtension.class)
class SettingsChangedOnReloadTest {

    static final String SERVER_ID = "01JTESTSERVER0000000000000";
    private static final String CREDENTIAL = "ucs_TESTSECRET";
    /** Never due while a test runs: the tests start the check themselves with {@link #runCapabilityChecks()}. */
    private static final long CAPABILITY_CHECK_MILLIS = TimeUnit.DAYS.toMillis(1);

    @TempDir
    Path temp;

    private UltiCloudStub.Handle stub;
    private CloudFeatures features;
    private UltiTools plugin;
    private final List<AgentConnection.Handle> openedSockets = new CopyOnWriteArrayList<>();
    private final List<CapabilityCheck> capabilityChecks = new CopyOnWriteArrayList<>();
    private final YamlConfiguration config = new YamlConfiguration();
    private RemoteActionLog actionLog;

    @BeforeEach
    void setUp() throws Exception {
        MockBukkitHelper.ensureCleanState();
        MockBukkit.mock();
        // Isolate credential and outbox files from both the plugin data folder and the checkout.
        Path state = temp.resolve("server").resolve("fixture-state");
        Files.createDirectories(state);
        final File dataFolder = Files.createDirectories(temp.resolve("server").resolve("plugins").resolve("UltiTools"))
                .toFile();
        final Logger logger = Logger.getLogger("SettingsChangedOnReloadTest." + System.nanoTime());
        logger.setUseParentHandlers(false);
        logger.addHandler(new Handler() {
            @Override public void publish(LogRecord record) { }
            @Override public void flush() { }
            @Override public void close() { }
        });
        config.set("language", "en");
        config.set(Capability.POWER_ACTIONS.getConfigPath(), false);
        plugin = TestHelper.mockUltiToolsInstance(tools -> {
            lenient().when(tools.getLogger()).thenReturn(logger);
            lenient().when(tools.getConfig()).thenReturn(config);
            lenient().when(tools.getDataFolder()).thenReturn(dataFolder);
            lenient().when(tools.getDescription()).thenReturn(new PluginDescriptionFile(
                    "UltiTools", "6.3.1-SNAPSHOT", "com.ultikits.ultitools.UltiTools"));
            try {
                doCallRealMethod().when(tools).reloadPluginsAndReport();
            } catch (java.io.IOException impossible) {
                throw new AssertionError(impossible);
            }
        });
        PluginManager modules = mock(PluginManager.class);
        when(modules.reloadAllAndReport()).thenReturn(Collections.<String>emptyList());
        setField(plugin, "pluginManager", modules);
        CloudTestAccess.useTemporaryCredentials(state);
        stub = UltiCloudStub.start(UltiCloudStub.Options.defaults().accessLog(temp.resolve("access.log"))
                .acceptCredential(CREDENTIAL, SERVER_ID));
        CloudSession.setAgentEndpointOverrideForTesting(new URI("ws://127.0.0.1:" + stub.httpPort() + "/v1/agent"));
        stub.gateway().refuseCapabilities(Set.of("link"));
        recordSockets();
        CloudTestAccess.storeLinkedCredential("Survival", SERVER_ID);
        CloudFeatures.Bindings bindings = bindings();
        features = CloudFeatures.start(bindings);
        setField(plugin, "cloudFeatures", features);
    }

    @AfterEach
    void tearDown() throws Exception {
        CloudSession.current().invalidate();
        features.shutdown();
        LogStreamManager.reset();
        if (actionLog != null) {
            actionLog.shutdown();
        }
        stub.close();
        CloudTestAccess.reset();
        MockBukkitHelper.safeUnmock();
        setField(null, "ultiTools", null);
    }

    private static CloudFeatures.Bindings bindings() {
        CloudFeatures.Bindings bindings = CloudFeatures.Bindings.forTesting();
        bindings.capabilityCheckMillis = CAPABILITY_CHECK_MILLIS;
        return bindings;
    }

    private static void setField(Object target, String name, Object value) throws Exception {
        Field field = UltiTools.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    @Test
    void reloadChangesLiveLogFiltersOnTheOpenSocket() throws Exception {
        var logger = Logger.getLogger("LiveReloadProbe.child");
        config.set("ultipanel.logging.levels", List.of("info"));
        LogStreamManager.startErrorCapture(plugin);
        connect();
        awaitLine(logger, Level.INFO, "before reload control");

        config.set("ultipanel.logging.excluded-loggers", List.of("LiveReloadProbe"));
        config.set("ultipanel.logging.levels", List.of("warning"));
        plugin.reloadPluginsAndReport();
        logger.warning("excluded warning after reload");
        var other = Logger.getLogger("OtherLiveReloadProbe");
        other.info("excluded level after reload");
        awaitLine(other, Level.WARNING, "after reload control");
        assertThat(stub.gateway().received("log.lines").toString())
                .doesNotContain("excluded warning after reload", "excluded level after reload");
        assertThat(hellos()).isEqualTo(1);

        config.set("ultipanel.logging.excluded-loggers", null);
        config.set("ultipanel.logging.levels", null);
        plugin.reloadPluginsAndReport();
        awaitLine(logger, Level.INFO, "defaults restored after reload");
        assertThat(hellos()).isEqualTo(1);
    }

    private void awaitLine(Logger logger, Level level, String text) throws InterruptedException {
        await(() -> {
            if (stub.gateway().received("log.lines").toString().contains(text)) {
                return true;
            }
            logger.log(level, text);
            return false;
        }, text);
    }

    @Test
    void reloadChangesAuditRotationWithoutAddingASecondWriter() throws Exception {
        actionLog = new RemoteActionLog();
        setField(plugin, "remoteActionLog", actionLog);
        config.set("ultipanel.logging.action-log.max-size-bytes", 16384);
        config.set("ultipanel.logging.action-log.max-files", 1);
        actionLog.init(plugin.getDataFolder());
        Path security = plugin.getDataFolder().toPath().resolve("security");
        recordAuditProbe("before reload");
        assertThat(security.resolve("action.log.1")).doesNotExist();

        config.set("ultipanel.logging.action-log.max-size-bytes", 256);
        config.set("ultipanel.logging.action-log.max-files", 2);
        plugin.reloadPluginsAndReport();
        recordAuditProbe("after reload");

        Path archive = security.resolve("action.log.1");
        assertThat(archive).exists();
        assertThat(Files.readAllLines(archive)).hasSize(2);
        try (var files = Files.list(security)) {
            assertThat(files.map(path -> path.getFileName().toString()).toList())
                    .containsOnly("action.log.0", "action.log.1", "action.log.0.lck");
        }
    }

    private void recordAuditProbe(String marker) {
        actionLog.record(RemoteActionLog.Entry.allowed(Capability.COMMANDS, "command.execute",
                marker + "a".repeat(256), "panel"));
    }

    private void recordSockets() {
        var sockets = AgentConnection.realSockets(AgentConnection.CONNECT_TIMEOUT_MS, PanelConnectionLog::log);
        CloudSession.setAgentRuntimeForTesting(this::agentExecutor, (uri, headers, events) -> {
            var socket = sockets.open(uri, headers, events);
            // Record the framework's request, not which peer won the closing handshake.
            var recorded = mock(AgentConnection.Handle.class, delegatesTo(socket));
            openedSockets.add(recorded);
            return recorded;
        }, null);
    }

    /** The periodic capability check of one connection; the framework cancels it when the connection closes. */
    private record CapabilityCheck(ScheduledExecutorService agent, Runnable task, ScheduledFuture<?> schedule) { }

    /** The agent executor of the framework, which also records the capability check of every connection. */
    private ScheduledExecutorService agentExecutor() {
        return new ScheduledThreadPoolExecutor(1, runnable -> {
            Thread thread = new Thread(runnable, "UltiTools-Cloud-Agent");
            thread.setDaemon(true);
            return thread;
        }) {
            @Override
            public ScheduledFuture<?> scheduleWithFixedDelay(Runnable task, long initialDelay, long delay, TimeUnit unit) {
                ScheduledFuture<?> schedule = super.scheduleWithFixedDelay(task, initialDelay, delay, unit);
                if (unit.toMillis(delay) == CAPABILITY_CHECK_MILLIS) {
                    capabilityChecks.add(new CapabilityCheck(this, task, schedule));
                }
                return schedule;
            }
        };
    }

    /**
     * Waits until the framework has handled the welcome of the open connection. {@code isConnected()} is true a little
     * earlier: a setting changed in between is reported by the welcome handling, before any reload (#2044).
     */
    private CapabilityCheck awaitWelcomeHandled() throws InterruptedException {
        await(() -> capabilityChecks.stream().anyMatch(check -> !check.schedule().isCancelled()), "the welcome handling");
        return capabilityChecks.stream().filter(check -> !check.schedule().isCancelled()).findFirst().orElseThrow();
    }

    /** Runs the capability check of the open connection; a change must be seen twice before it reconnects. */
    private void runCapabilityChecks() throws Exception {
        CapabilityCheck check = awaitWelcomeHandled();
        for (int run = 0; run < 3; run++) {
            check.agent().submit(check.task()).get();
        }
    }

    private void connect() throws Exception {
        assertThat(PluginInitiationUtils.resumeSavedCredentialOnStartup()).isTrue();
        PluginInitiationUtils.initWebsocket();
        await(() -> CloudAuthManager.status().isConnected(), "connected");
        awaitWelcomeHandled();
        assertThat(openedSockets).as("the first opened socket completed the first handshake").hasSize(1);
    }

    private boolean helloPower(int index) {
        return stub.gateway().received("hello").get(index).getAsJsonObject("payload").getAsJsonObject("settings")
                .get("powerActionsEnabled").getAsBoolean();
    }

    @Test
    @DisplayName("connected: a reload that turns power actions on sends exactly one settings.changed; an unchanged one none")
    void changedReloadSendsOneSettingsChanged() throws Exception {
        connect();
        assertThat(helloPower(0)).isFalse();

        config.set(Capability.POWER_ACTIONS.getConfigPath(), true);
        plugin.reloadPluginsAndReport();
        await(() -> !stub.gateway().received("settings.changed").isEmpty(), "settings.changed");
        JsonObject payload = stub.gateway().received("settings.changed").get(0).getAsJsonObject("payload");
        assertThat(payload.toString()).isEqualTo("{\"powerActionsEnabled\":true}");
        assertThat(hellos()).as("only a setting changed: no new handshake").isEqualTo(1);
        verify(openedSockets.getFirst(), never()).closeAttempt(anyInt(), anyString());

        plugin.reloadPluginsAndReport();
        runCapabilityChecks();
        Thread.sleep(1000L);
        assertThat(stub.gateway().received("settings.changed")).as("unchanged: nothing repeated").hasSize(1);
        assertThat(hellos()).as("unchanged: no new handshake").isEqualTo(1);
        verify(openedSockets.getFirst(), never()).closeAttempt(anyInt(), anyString());
        assertThat(stub.accessLog().count("WS-INVALID")).isZero();
    }

    @Test
    @DisplayName("a reload with power actions unchanged sends nothing")
    void unchangedReloadSendsNothing() throws Exception {
        connect();
        plugin.reloadPluginsAndReport();
        runCapabilityChecks();
        Thread.sleep(1000L);
        assertThat(stub.gateway().received("settings.changed")).isEmpty();
        assertThat(hellos()).as("unchanged capabilities: the connection stays").isEqualTo(1);
        verify(openedSockets.getFirst(), never()).closeAttempt(anyInt(), anyString());
    }

    @Test
    @DisplayName("a reload that switches a capability on closes normally, and the next hello declares it")
    void capabilityAddedOnReloadReconnects() throws Exception {
        config.set(Capability.LOGS.getConfigPath(), false);
        connect();
        assertThat(helloCapabilities(0)).doesNotContain("logs");

        config.set(Capability.LOGS.getConfigPath(), true);
        plugin.reloadPluginsAndReport();
        assertReconnected();
        assertThat(helloCapabilities(1)).contains("logs");
        assertThat(stub.gateway().awaitReceived("settings.changed", 1, 500L)).isEmpty();
    }

    @Test
    @DisplayName("a reload that switches a capability off closes normally, and the next hello no longer declares it")
    void capabilityRemovedOnReloadReconnects() throws Exception {
        config.set(Capability.PLAYER_EVENTS.getConfigPath(), true);
        connect();
        assertThat(helloCapabilities(0)).contains("events:players", "events:commands");

        config.set(Capability.PLAYER_EVENTS.getConfigPath(), false);
        plugin.reloadPluginsAndReport();
        assertReconnected();
        assertThat(helloCapabilities(1)).doesNotContain("events:players", "events:commands");
        assertThat(stub.gateway().received("settings.changed")).isEmpty();
    }

    @Test
    @DisplayName("a capability and power actions changed together: one reconnect, the new hello carries both")
    void capabilityAndPowerChangedTogetherReconnectOnce() throws Exception {
        config.set(Capability.LOGS.getConfigPath(), false);
        connect();

        config.set(Capability.LOGS.getConfigPath(), true);
        config.set(Capability.POWER_ACTIONS.getConfigPath(), true);
        plugin.reloadPluginsAndReport();
        assertReconnected();
        assertThat(helloCapabilities(1)).contains("logs");
        assertThat(helloPower(1)).isTrue();
        assertThat(stub.gateway().awaitReceived("settings.changed", 1, 1000L)).isEmpty();
        assertThat(hellos()).isEqualTo(2);
        assertSecondSocketStayedOpen();
    }

    @Test
    @DisplayName("offline: a capability changed by a reload sends nothing, and the next hello declares the new set")
    void offlineCapabilityChangeIsCarriedByTheNextHello() throws Exception {
        config.set(Capability.LOGS.getConfigPath(), false);
        plugin.reloadPluginsAndReport();
        assertThat(stub.gateway().received(null)).as("nothing sent while offline").isEmpty();

        connect();
        assertThat(helloCapabilities(0)).doesNotContain("logs");
        runCapabilityChecks();
        Thread.sleep(1000L);
        assertThat(hellos()).isEqualTo(1);
        assertThat(stub.gateway().received("settings.changed")).isEmpty();
    }

    private int hellos() {
        return stub.gateway().received("hello").size();
    }

    private List<String> helloCapabilities(int index) {
        List<String> names = new ArrayList<>();
        stub.gateway().received("hello").get(index).getAsJsonObject("payload").getAsJsonArray("capabilities")
                .forEach(name -> names.add(name.getAsString()));
        return names;
    }

    private void assertReconnected() throws InterruptedException {
        var hellos = stub.gateway().awaitReceived("hello", 2, 30_000L);
        assertThat(hellos).as("the second hello").hasSize(2);
        verify(openedSockets.getFirst()).closeAttempt(1000, "capabilities changed");
        await(() -> CloudAuthManager.status().isConnected(), "reconnected after the second welcome");
        var declared = helloCapabilities(1);
        assertThat(declared).contains("link");
        var protocol = CloudSession.current().agentProtocol();
        // The stub gateway accepts on-demand only when asked to.
        assertThat(protocol.acceptedCapabilities()).containsExactlyInAnyOrderElementsOf(declared.stream()
                .filter(name -> !"link".equals(name) && !"on-demand".equals(name)).toList());
    }

    private void assertSecondSocketStayedOpen() throws Exception {
        runCapabilityChecks();
        assertThat(openedSockets).hasSize(2);
        verify(openedSockets.get(1), never()).closeAttempt(anyInt(), anyString());
    }

    @Test
    @DisplayName("offline: a reload sends nothing, and the next hello carries the new value without a settings.changed")
    void offlineReloadIsCarriedByTheNextHello() throws Exception {
        config.set(Capability.POWER_ACTIONS.getConfigPath(), true);
        plugin.reloadPluginsAndReport();
        assertThat(stub.gateway().received(null)).as("nothing sent while offline").isEmpty();

        connect();
        assertThat(helloPower(0)).isTrue();
        Thread.sleep(1000L);
        assertThat(stub.gateway().received("settings.changed")).isEmpty();
    }

    @Test
    @DisplayName("power actions changed after the hello was built and before the welcome: one settings.changed")
    void changeBetweenHelloAndWelcomeIsReportedAtTheWelcome() throws Exception {
        features.shutdown();
        CloudFeatures.Bindings bindings = bindings();
        final java.util.concurrent.atomic.AtomicInteger reads = new java.util.concurrent.atomic.AtomicInteger();
        // The hello reads the switch first (off); the operator turns it on before the welcome arrives.
        bindings.powerEnabled = () -> reads.getAndIncrement() > 0;
        features = CloudFeatures.start(bindings);
        setField(plugin, "cloudFeatures", features);
        connect();
        assertThat(helloPower(0)).isFalse();

        await(() -> !stub.gateway().received("settings.changed").isEmpty(), "settings.changed at the welcome");
        assertThat(stub.gateway().received("settings.changed").get(0).getAsJsonObject("payload").toString())
                .isEqualTo("{\"powerActionsEnabled\":true}");
        Thread.sleep(1000L);
        assertThat(stub.gateway().received("settings.changed")).hasSize(1);
    }

    @Test
    @DisplayName("a capability switched after the hello was built and before the welcome: one reconnect, the new hello "
            + "declares it")
    void capabilityChangedBetweenHelloAndWelcomeReconnectsOnce() throws Exception {
        features.shutdown();
        CloudFeatures.Bindings bindings = bindings();
        final java.util.concurrent.atomic.AtomicInteger logsReads = new java.util.concurrent.atomic.AtomicInteger();
        // The first hello reads the logs switch first (off); the operator turns it on before the welcome arrives.
        bindings.switches = capability -> capability == Capability.LOGS ? logsReads.getAndIncrement() > 0
                : capability.isEnabled();
        features = CloudFeatures.start(bindings);
        setField(plugin, "cloudFeatures", features);
        assertThat(PluginInitiationUtils.resumeSavedCredentialOnStartup()).isTrue();
        PluginInitiationUtils.initWebsocket();

        assertReconnected();
        assertThat(helloCapabilities(0)).doesNotContain("logs");
        assertThat(helloCapabilities(1)).contains("logs");
        assertSecondSocketStayedOpen();
    }

    private static void await(BooleanSupplier condition, String what) throws InterruptedException {
        long end = System.currentTimeMillis() + 30_000L;
        while (!condition.getAsBoolean()) {
            if (System.currentTimeMillis() > end) {
                throw new AssertionError("timed out waiting for " + what);
            }
            Thread.sleep(20);
        }
    }
}
