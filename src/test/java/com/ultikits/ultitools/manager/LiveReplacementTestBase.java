package com.ultikits.ultitools.manager;

import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.command.engine.CommandTestSupport;
import com.ultikits.ultitools.interfaces.DataStore;
import com.ultikits.ultitools.interfaces.impl.data.json.JsonStore;
import com.ultikits.ultitools.scheduling.Scheduler;
import com.ultikits.ultitools.scheduling.internal.FrameworkScheduling;
import com.ultikits.ultitools.scheduling.internal.PaperBackend;
import com.ultikits.ultitools.scheduling.internal.PaperSchedulerEngine;
import com.ultikits.ultitools.utils.MockBukkitHelper;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Logger;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.io.TempDir;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockito.MockedStatic;

/** A real plugin manager over a real store, and module copies that each come from a class loader of their own. */
abstract class LiveReplacementTestBase {
    @TempDir Path folder;
    final List<URLClassLoader> loaders = new ArrayList<>();
    CommandTestSupport.Lifecycle lifecycle;
    Scheduler scheduler;
    MockedStatic<UltiTools> singleton;
    UltiTools framework;
    PluginManager plugins;
    DataStore store;

    /** Defines the module's classes itself, as each separately loaded copy does. */
    private static final class CopyLoader extends URLClassLoader {
        private final String modulePackage;

        CopyLoader(URL classes, ClassLoader parent, String modulePackage) {
            super(new URL[]{classes}, parent);
            this.modulePackage = modulePackage;
        }

        @Override
        protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            synchronized (getClassLoadingLock(name)) {
                if (!name.startsWith(modulePackage)) {
                    return super.loadClass(name, resolve);
                }
                Class<?> loaded = findLoadedClass(name);
                return loaded != null ? loaded : findClass(name);
            }
        }
    }

    @BeforeEach
    void setUp() {
        MockBukkitHelper.ensureCleanState();
        MockBukkit.mock();
        var bukkitPlugin = MockBukkit.createMockPlugin("UltiTools");
        scheduler = new PaperSchedulerEngine(bukkitPlugin, bukkitPlugin.getLogger(), PaperBackend.live(bukkitPlugin))
                .newOwner("UltiTools");
        FrameworkScheduling.install(scheduler);
        framework = mock(UltiTools.class);
        ModuleRegistrationFixture.framework(framework, folder.toFile());
        when(framework.getLogger()).thenReturn(Logger.getAnonymousLogger());
        when(framework.getConfigManager()).thenReturn(mock(ConfigManager.class));
        when(framework.getConfig()).thenReturn(new YamlConfiguration());
        lifecycle = CommandTestSupport.lifecycle(framework);
        when(framework.getCommandManager()).thenReturn(new CommandManager());
        singleton = mockStatic(UltiTools.class, CALLS_REAL_METHODS);
        singleton.when(UltiTools::getInstance).thenReturn(framework);
        singleton.when(UltiTools::getPluginVersion).thenReturn(Integer.MAX_VALUE);
        plugins = new PluginManager();
        when(framework.getPluginManager()).thenReturn(plugins);
        openStore();
    }

    void openStore() {
        store = new JsonStore(folder.resolve("jsonDB").toString());
        when(framework.getDataStore()).thenReturn(store);
    }

    @AfterEach
    void tearDown() throws Exception {
        try {
            store.destroyAllOperators();
            for (URLClassLoader loader : loaders) {
                loader.close();
            }
        } finally {
            FrameworkScheduling.uninstall(scheduler);
            singleton.close();
            MockBukkitHelper.safeUnmock();
        }
    }

    /** A loader that defines the classes under {@code modulePackage} itself. */
    ClassLoader newLoader(String modulePackage) {
        var loader = new CopyLoader(getClass().getProtectionDomain().getCodeSource().getLocation(),
                getClass().getClassLoader(), modulePackage);
        loaders.add(loader);
        return loader;
    }

    void restart() {
        List.copyOf(plugins.getPluginList()).forEach(plugins::unregister);
        store.destroyAllOperators();
        openStore();
    }
}
