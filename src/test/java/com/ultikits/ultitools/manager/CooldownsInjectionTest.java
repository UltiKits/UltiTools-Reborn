package com.ultikits.ultitools.manager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import com.ultikits.testfixtures.cooldowns.external.CooldownPlugin;
import com.ultikits.testfixtures.cooldowns.module.CooldownModule;
import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.api.UltiToolsAPI;
import com.ultikits.ultitools.context.SimpleContainer;
import com.ultikits.ultitools.interfaces.DataStore;
import com.ultikits.ultitools.services.Cooldowns;
import com.ultikits.ultitools.utils.MockBukkitHelper;
import com.ultikits.ultitools.utils.ReflectionUtil;
import java.nio.file.Path;
import java.time.Duration;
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

/** Injection, owner separation and clean-up of {@link Cooldowns}, seen from fixtures using only the public API. */
class CooldownsInjectionTest {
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
        MockBukkit.createMockPlugin("UltiTools");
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
        when(framework.getListenerManager()).thenReturn(mock(ListenerManager.class));
        when(framework.getConfig()).thenReturn(new YamlConfiguration());
        singleton = mockStatic(UltiTools.class, CALLS_REAL_METHODS);
        singleton.when(UltiTools::getInstance).thenReturn(framework);
        singleton.when(UltiTools::getPluginVersion).thenReturn(Integer.MAX_VALUE);
        manager = new PluginManager();
        when(framework.getPluginManager()).thenReturn(manager);
        caches = new PlayerCacheManager();
        ReflectionUtil.setFieldValue(manager, "playerCacheManager", caches);
        PluginManager.moduleLifecycle().registerPlayerQuitListener(manager);
    }

    @AfterEach
    void tearDown() {
        singleton.close();
        parent.close();
        MockBukkitHelper.safeUnmock();
    }

    private CooldownModule load() {
        CooldownModule module = new CooldownModule(folder);
        assertThat(manager.register(module)).isTrue();
        return module;
    }

    @Test
    void moduleAndExternalPluginGetSeparateCooldownsForTheSameKey() {
        CooldownModule module = load();
        CooldownPlugin plugin = MockBukkit.loadSimple(CooldownPlugin.class);
        UltiToolsAPI.connect(plugin);
        try {
            PlayerMock alice = server.addPlayer("Alice");

            assertThat(module.mentions().mention(alice)).isTrue();
            assertThat(module.mentions().mention(alice)).isFalse();
            assertThat(plugin.mentions.mention(alice)).isTrue();
            assertThat(plugin.mentions.mention(alice)).isFalse();
            assertThat(UltiToolsAPI.getBeanRegistry(plugin).getBean(Cooldowns.class).remaining(alice, "mention"))
                    .isPositive();
        } finally {
            UltiToolsAPI.disconnect(plugin);
        }
    }

    @Test
    void quittingClearsOnlyThatPlayersCooldowns() {
        CooldownModule module = load();
        PlayerMock alice = server.addPlayer("Alice");
        PlayerMock bob = server.addPlayer("Bob");
        module.mentions().mention(alice);
        module.mentions().mention(bob);

        alice.disconnect();

        assertThat(module.mentions().remaining(alice)).isEqualTo(Duration.ZERO);
        assertThat(module.mentions().remaining(bob)).isPositive();
    }

    @Test
    void aCooldownStillRunsInAnOrdinaryQuitListener() {
        var mentions = load().mentions();
        var alice = server.addPlayer("Alice");
        assertThat(mentions.mention(alice)).isTrue();
        var seen = new java.util.ArrayList<Duration>();
        server.getPluginManager().registerEvents(new org.bukkit.event.Listener() {
            @org.bukkit.event.EventHandler
            public void quit(org.bukkit.event.player.PlayerQuitEvent event) {
                seen.add(mentions.remaining(event.getPlayer()));
            }
        }, server.getPluginManager().getPlugin("UltiTools"));

        alice.disconnect();

        assertThat(seen).singleElement().satisfies(duration -> assertThat(duration).isPositive());
        assertThat(mentions.remaining(alice)).isZero();
    }

    @Test
    void periodicSweepReachesTheInjectedCooldowns() {
        CooldownModule module = load();
        PlayerMock alice = server.addPlayer("Alice");
        Cooldowns cooldowns = module.getContext().getBean(Cooldowns.class);
        cooldowns.tryStart(alice, "blink", Duration.ofNanos(1));
        while (!cooldowns.remaining(alice, "blink").isZero()) {
            Thread.onSpinWait();
        }

        caches.sweepExpiredEntries();

        assertThat(ReflectionUtil.getFieldValue(cooldowns, "endTimes"))
                .asInstanceOf(org.assertj.core.api.InstanceOfAssertFactories.MAP).isEmpty();
    }

    @Test
    void unloadReleasesTheModulesCooldownsAndTheReplacementStartsFresh() {
        PlayerMock alice = server.addPlayer("Alice");
        CooldownModule old = load();
        old.mentions().mention(alice);
        assertThat(caches.getTrackedBeanCount()).isEqualTo(1);

        manager.unregister(old);
        assertThat(caches.getTrackedBeanCount()).isZero();

        assertThat(load().mentions().mention(alice)).isTrue();
    }

    @Test
    void disconnectReleasesTheConnectionsCooldownsAndAReconnectStartsFresh() {
        PlayerMock alice = server.addPlayer("Alice");
        CooldownPlugin plugin = MockBukkit.loadSimple(CooldownPlugin.class);
        UltiToolsAPI.connect(plugin);
        plugin.mentions.mention(alice);
        assertThat(caches.getTrackedBeanCount()).isEqualTo(1);

        UltiToolsAPI.disconnect(plugin);
        assertThat(caches.getTrackedBeanCount()).isZero();

        UltiToolsAPI.connect(plugin);
        try {
            assertThat(plugin.mentions.mention(alice)).isTrue();
        } finally {
            UltiToolsAPI.disconnect(plugin);
        }
    }
}
