package com.ultikits.ultitools.manager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import com.ultikits.testfixtures.quitcache.QuitProbe;
import com.ultikits.testfixtures.quitcache.external.QuitPlugin;
import com.ultikits.testfixtures.quitcache.module.QuitModule;
import com.ultikits.ultitools.abstracts.command.CommandContext;
import com.ultikits.ultitools.abstracts.command.CommandRuntime;
import com.ultikits.ultitools.abstracts.command.validation.validators.CooldownValidator;
import com.ultikits.ultitools.abstracts.command.validation.validators.UsageLockValidator;
import com.ultikits.ultitools.annotations.command.CmdCD;
import com.ultikits.ultitools.annotations.command.UsageLimit;
import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.api.UltiToolsAPI;
import com.ultikits.ultitools.context.SimpleContainer;
import com.ultikits.ultitools.interfaces.DataStore;
import com.ultikits.ultitools.utils.MockBukkitHelper;
import com.ultikits.ultitools.utils.ReflectionUtil;
import java.nio.file.Path;
import java.util.logging.Handler;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.event.EventException;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import java.util.logging.Logger;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;
import org.mockito.MockedStatic;

/** Dispatch through the same quit listeners that serve modules and connected plugins. */
class PlayerCacheQuitOrderTest {
    private QuitPlugin plugin;
    private QuitModule module;
    private PlayerMock alice;
    @TempDir Path folder;
    private ServerMock server;
    private SimpleContainer parent;
    private PluginManager manager;
    private PlayerCacheManager caches;
    private MockedStatic<UltiTools> singleton;

    @BeforeEach
    void setUp() {
        MockBukkitHelper.ensureCleanState();
        server = MockBukkit.mock();
        var host = MockBukkit.createMockPlugin("UltiTools");
        parent = new SimpleContainer();
        UltiTools framework = mock(UltiTools.class);
        DependenceManagers dependencies = mock(DependenceManagers.class);
        when(dependencies.getContext()).thenReturn(parent);
        when(framework.getDependenceManagers()).thenReturn(dependencies);
        when(framework.getDataFolder()).thenReturn(folder.toFile());
        when(framework.getLogger()).thenReturn(Logger.getAnonymousLogger());
        when(framework.getDataStore()).thenReturn(mock(DataStore.class, CALLS_REAL_METHODS));
        when(framework.getConfigManager()).thenReturn(mock(ConfigManager.class));
        when(framework.getCommandManager()).thenReturn(mock(CommandManager.class));
        when(framework.getListenerManager()).thenReturn(new ListenerManager());
        when(framework.isEnabled()).thenReturn(true);
        when(framework.getServer()).thenReturn(server);
        when(framework.getPluginLoader()).thenReturn(host.getPluginLoader());
        when(framework.getConfig()).thenReturn(new YamlConfiguration());
        singleton = mockStatic(UltiTools.class, CALLS_REAL_METHODS);
        singleton.when(UltiTools::getInstance).thenReturn(framework);
        singleton.when(UltiTools::getPluginVersion).thenReturn(Integer.MAX_VALUE);
        manager = new PluginManager();
        when(framework.getPluginManager()).thenReturn(manager);
        caches = new PlayerCacheManager();
        ReflectionUtil.setFieldValue(manager, "playerCacheManager", caches);
        PluginManager.moduleLifecycle().registerPlayerQuitListener(manager);
        alice = server.addPlayer("Alice");
    }

    @AfterEach
    void tearDown() {
        if (plugin != null) UltiToolsAPI.disconnect(plugin);
        if (module != null) manager.unregister(module);
        singleton.close();
        parent.close();
        MockBukkitHelper.safeUnmock();
    }

    private QuitProbe load(boolean external) {
        QuitProbe probe;
        if (external) {
            plugin = MockBukkit.loadSimple(QuitPlugin.class);
            UltiToolsAPI.connect(plugin);
            probe = UltiToolsAPI.getBeanRegistry(plugin).getBean(QuitPlugin.Sessions.class);
        } else {
            module = new QuitModule(folder);
            assertThat(manager.register(module)).isTrue();
            probe = module.getContext().getBean(QuitModule.Sessions.class);
        }
        probe.entries.put(alice.getUniqueId(), "first");
        return probe;
    }

    @Test
    void aDirectJoinRegistrationInRegisterSelfStillAllowsTheScannedQuitHandler() {
        Handler capture = mock(Handler.class);
        Bukkit.getLogger().addHandler(capture);
        try {
            load(false);
            var listener = module.getContext().getBean(QuitModule.MixedListener.class);
            server.getPluginManager().callEvent(new PlayerJoinEvent(alice, Component.empty()));
            server.getPluginManager().callEvent(quitEvent());
            assertThat(listener.joins).isOne();
            assertThat(listener.quits).isOne();
            org.mockito.Mockito.verify(capture, org.mockito.Mockito.never()).publish(
                    org.mockito.ArgumentMatchers.argThat(record -> record.getMessage().contains("was registered again")));
        } finally {
            Bukkit.getLogger().removeHandler(capture);
        }
    }

    private PlayerQuitEvent quitEvent() {
        return new PlayerQuitEvent(alice, Component.empty(), PlayerQuitEvent.QuitReason.DISCONNECTED);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void quitListenersBelowMonitorStillReadTheEntry(boolean external) {
        var probe = load(external);
        server.getPluginManager().callEvent(quitEvent());
        assertThat(probe.observations).containsExactly("lowest first", "low first", "save first",
                "normal first", "high first", "highest first", "monitor null");
        assertThat(probe.entries).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void anEntryAddedDuringTheQuitDoesNotStayBehind(boolean external) {
        var probe = load(external);
        probe.entries.clear();
        probe.atNormal = () -> probe.entries.computeIfAbsent(alice.getUniqueId(), id -> "late");
        server.getPluginManager().callEvent(quitEvent());
        assertThat(probe.observations).contains("save null", "highest late").doesNotContain("save late");
        assertThat(probe.entries).isEmpty();
    }

    @Test
    void savePlayerDataStillRunsBeforeAnOrdinaryQuitListener() {
        var probe = load(false);
        probe.atNormal = probe.entries::clear;
        server.getPluginManager().callEvent(quitEvent());
        assertThat(probe.observations).containsOnlyOnce("save first").contains("high null");
    }

    @Test
    void aFailingSaveLeavesTheEntryReadableUntilMonitor() {
        var probe = load(false);
        probe.failSave = true;
        server.getPluginManager().callEvent(quitEvent());
        assertThat(probe.observations).containsSubsequence("save first", "normal first", "highest first", "monitor null");
        assertThat(probe.entries).isEmpty();
    }

    @Test
    void aThrowingCommandRefusalDoesNotSkipTheSave() throws Exception {
        var probe = load(false);
        var event = quitEvent();
        var failure = new IllegalStateException("command refusal");
        try (var runtime = mockStatic(CommandRuntime.class, CALLS_REAL_METHODS)) {
            runtime.when(() -> CommandRuntime.playerQuit(alice)).thenThrow(failure);
            // Paper continues dispatching after an exception, MockBukkit's callEvent stops.
            int failures = 0;
            for (var listener : event.getHandlers().getRegisteredListeners()) {
                try {
                    listener.callEvent(event);
                } catch (EventException e) {
                    assertThat(e).hasRootCause(failure);
                    failures++;
                }
            }
            assertThat(failures).isOne();
        }
        assertThat(probe.observations).containsOnlyOnce("save first").contains("monitor null");
        assertThat(probe.entries).isEmpty();
    }

    @Test
    void unloadingTheModuleDuringTheQuitSavesOnceAndLogsNothing() {
        var probe = load(false);
        probe.atNormal = () -> {
            manager.unregister(module);
            module = null;
        };
        Logger logger = Logger.getLogger(PlayerCacheManager.class.getName());
        Handler handler = mock(Handler.class);
        logger.addHandler(handler);
        try {
            server.getPluginManager().callEvent(quitEvent());
            assertThat(probe.observations).containsOnlyOnce("save first");
            assertThat(caches.getTrackedBeanCount()).isZero();
            org.mockito.Mockito.verifyNoInteractions(handler);
        } finally {
            logger.removeHandler(handler);
        }
    }

    @Test
    void aRejoinKeepsTheNewSessionsEntry() {
        var probe = load(false);
        server.getPluginManager().callEvent(quitEvent());
        server.getPluginManager().callEvent(new PlayerJoinEvent(alice, Component.empty()));
        assertThat(probe.entries).containsEntry(alice.getUniqueId(), "joined");
    }

    @CmdCD(60)
    @UsageLimit(UsageLimit.LimitType.SENDER)
    void limitedCommand() {
        // The validators inspect the annotations without executing the command.
    }

    @Test
    void commandCooldownsAndIdleLocksAreClearedBeforeAnOrdinaryQuitListener() throws Exception {
        var probe = load(false);
        var cooldowns = new CooldownValidator();
        var locks = new UsageLockValidator();
        caches.registerBean(cooldowns);
        caches.registerBean(locks);
        var method = getClass().getDeclaredMethod("limitedCommand");
        var call = CommandContext.builder().sender(alice).matchedMethod(method).build();
        cooldowns.applyCooldown(call);
        assertThat(cooldowns.getRemainingCooldown(alice.getUniqueId(), method.toString())).isPositive();
        assertThat(locks.acquireLock(call)).isTrue();
        assertThat(locks.acquireLock(call)).isFalse();
        probe.atNormal = () -> {
            probe.observations.add("cooldown " + cooldowns.getRemainingCooldown(alice.getUniqueId(), method.toString()));
            probe.observations.add("lock " + locks.acquireLock(call));
        };
        server.getPluginManager().callEvent(quitEvent());
        assertThat(probe.observations).contains("cooldown 0", "lock true");
    }
}
