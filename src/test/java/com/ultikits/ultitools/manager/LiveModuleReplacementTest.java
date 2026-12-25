package com.ultikits.ultitools.manager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.ultikits.testfixtures.livereplacement.ModuleCopy;
import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.command.engine.CommandTestSupport;
import com.ultikits.ultitools.command.engine.RecordingCommands;
import com.ultikits.ultitools.interfaces.DataStore;
import com.ultikits.ultitools.interfaces.impl.data.json.JsonStore;
import com.ultikits.ultitools.interfaces.impl.data.sqlite.SQLiteDataStore;
import com.ultikits.ultitools.scheduling.Scheduler;
import com.ultikits.ultitools.scheduling.internal.FrameworkScheduling;
import com.ultikits.ultitools.scheduling.internal.PaperBackend;
import com.ultikits.ultitools.scheduling.internal.PaperSchedulerEngine;
import com.ultikits.ultitools.utils.MockBukkitHelper;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;
import java.util.logging.Logger;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;

/**
 * Replaces a running module through {@link PluginManager#register(UltiToolsPlugin)} with a copy from
 * another class loader, over real stores and the real command engine (#1961, #1981).
 */
class LiveModuleReplacementTest {
    private static final String MODULE_PACKAGE = "com.ultikits.testfixtures.livereplacement.module.";
    private static final Predicate<ModuleCopy> STARTS = copy -> true;

    @TempDir Path folder;
    private final List<URLClassLoader> loaders = new ArrayList<>();
    private CommandTestSupport.Lifecycle lifecycle;
    private RecordingCommands commands;
    private Scheduler scheduler;
    private MockedStatic<UltiTools> singleton;
    private UltiTools framework;
    private PluginManager plugins;
    private DataStore store;

    /** Defines the module's classes itself, as each separately loaded copy does. */
    private static final class CopyLoader extends URLClassLoader {
        CopyLoader(URL classes, ClassLoader parent) {
            super(new URL[]{classes}, parent);
        }

        @Override
        protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            synchronized (getClassLoadingLock(name)) {
                if (!name.startsWith(MODULE_PACKAGE)) {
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
        useStore("json");
    }

    @AfterEach
    void tearDown() throws Exception {
        store.destroyAllOperators();
        FrameworkScheduling.uninstall(scheduler);
        singleton.close();
        for (URLClassLoader loader : loaders) {
            loader.close();
        }
        MockBukkitHelper.safeUnmock();
    }

    private void useStore(String type) {
        store = "json".equals(type) ? new JsonStore(folder.resolve("jsonDB").toString()) : new SQLiteDataStore();
        when(framework.getDataStore()).thenReturn(store);
    }

    private UltiToolsPlugin copy(String version, Predicate<ModuleCopy> start) throws Exception {
        var loader = new CopyLoader(getClass().getProtectionDomain().getCodeSource().getLocation(),
                getClass().getClassLoader());
        loaders.add(loader);
        return (UltiToolsPlugin) loader.loadClass(MODULE_PACKAGE + "StockModule")
                .getDeclaredConstructor(String.class, String.class, Predicate.class)
                .newInstance(folder.toString(), version, start);
    }

    /** The version that answers the command and its alias right now, or "none". */
    private String answeringVersion() {
        Set<String> answers = new LinkedHashSet<>();
        for (String label : List.of("livestock", "ls")) {
            var sender = mock(CommandSender.class);
            try {
                commands.getDispatcher().execute(label + " version", CommandTestSupport.source(sender));
                var reply = ArgumentCaptor.forClass(String.class);
                verify(sender).sendMessage(reply.capture());
                answers.add(reply.getValue());
            } catch (CommandSyntaxException unknown) {
                answers.add("none");
            }
        }
        return String.join(" and ", answers);
    }

    private UltiToolsPlugin runningCopyWithDeliveredCommands() throws Exception {
        var running = copy("1.0.0", STARTS);
        assertThat(plugins.register(running)).isTrue();
        commands = lifecycle.fire();
        assertThat(answeringVersion()).isEqualTo("1.0.0");
        return running;
    }

    @Test
    void aHandRegisteredCommandMovesToTheNewCopy() throws Exception {
        runningCopyWithDeliveredCommands();
        List<String> whileStarting = new ArrayList<>();
        var newer = copy("2.0.0", copy -> whileStarting.add(answeringVersion()));

        assertThat(plugins.register(newer)).isTrue();

        assertThat(whileStarting).as("the running copy answers until the new one has started").containsExactly("1.0.0");
        assertThat(answeringVersion()).isEqualTo("2.0.0");
        assertThat(framework.getCommandManager().getPluginByLabel("ls")).isSameAs(newer);
        plugins.unregister(newer);
        assertThat(answeringVersion()).isEqualTo("none");
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void aCopyThatFailsToStartLeavesTheCommandWithTheRunningOne(boolean throwing) throws Exception {
        var older = runningCopyWithDeliveredCommands();
        List<String> whileStarting = new ArrayList<>();

        assertThat(plugins.register(copy("2.0.0", copy -> {
            whileStarting.add(answeringVersion());
            if (throwing) {
                throw new IllegalStateException("does not start");
            }
            return false;
        }))).isFalse();

        assertThat(whileStarting).containsExactly("1.0.0");
        assertThat(answeringVersion()).isEqualTo("1.0.0");
        assertThat(framework.getCommandManager().getPluginByLabel("ls")).isSameAs(older);
        assertThat(plugins.register(copy("3.0.0", STARTS))).isTrue();
        assertThat(answeringVersion()).as("a later attempt still takes over").isEqualTo("3.0.0");
    }

    @ParameterizedTest
    @ValueSource(strings = {"json", "sqlite"})
    void theNewCopyReadsWhatTheRunningOneHasNotFlushed(String type) throws Exception {
        useStore(type);
        var older = copy("1.0.0", STARTS);
        assertThat(plugins.register(older)).isTrue();
        ((ModuleCopy) older).store(2);
        var newer = copy("2.0.0", copy -> {
            copy.store(copy.amount() + 1);
            return true;
        });
        assertThat(newer.getClass()).isNotSameAs(older.getClass());

        assertThat(plugins.register(newer)).isTrue();

        assertThat(((ModuleCopy) newer).amount()).isEqualTo(3);
        assertThat(amountAfterRestart(type)).isEqualTo(3);
    }

    @ParameterizedTest
    @ValueSource(strings = {"json", "sqlite"})
    void aCopyThatFailsToStartDoesNotOverwriteLaterChangesOfTheRunningOne(String type) throws Exception {
        useStore(type);
        var older = copy("1.0.0", STARTS);
        assertThat(plugins.register(older)).isTrue();
        ((ModuleCopy) older).store(2);

        assertThat(plugins.register(copy("2.0.0", copy -> {
            copy.store(copy.amount() + 1);
            return false;
        }))).isFalse();
        ((ModuleCopy) older).store(7);

        assertThat(((ModuleCopy) older).amount()).isEqualTo(7);
        assertThat(amountAfterRestart(type)).isEqualTo(7);
        if ("json".equals(type)) {
            try (var rows = Files.list(folder.resolve("jsonDB/LiveStock/live_stock"))) {
                assertThat(rows).singleElement().satisfies(row -> assertThat(row).hasFileName("gold.json"));
            }
        }
    }

    @Test
    void aCopyRegisteredAfterAnUnloadReadsWhatTheFirstOneHasNotFlushed() throws Exception {
        var first = copy("1.0.0", STARTS);
        assertThat(plugins.register(first)).isTrue();
        ((ModuleCopy) first).store(2);
        plugins.unregister(first);

        var second = copy("1.0.0", STARTS);
        assertThat(plugins.register(second)).isTrue();

        assertThat(((ModuleCopy) second).amount()).isEqualTo(2);
    }

    @Test
    void theReplacementIsRefusedWhenPendingChangesCannotBeWritten() throws Exception {
        var older = copy("1.0.0", STARTS);
        assertThat(plugins.register(older)).isTrue();
        ((ModuleCopy) older).store(2);
        Path blocked = Files.createDirectories(folder.resolve("jsonDB/LiveStock")).resolve(".ultitools-journal");
        Files.writeString(blocked, "not a directory");

        assertThat(plugins.register(copy("2.0.0", STARTS))).isFalse();

        assertThat(plugins.getPluginList()).containsExactly(older);
        assertThat(((ModuleCopy) older).amount()).isEqualTo(2);
        Files.delete(blocked);
        assertThat(amountAfterRestart("json")).as("the pending change is still written later").isEqualTo(2);
    }

    private int amountAfterRestart(String type) throws Exception {
        for (UltiToolsPlugin loaded : List.copyOf(plugins.getPluginList())) {
            plugins.unregister(loaded);
        }
        store.destroyAllOperators();
        useStore(type);
        var restarted = copy("9.0.0", STARTS);
        assertThat(plugins.register(restarted)).isTrue();
        return ((ModuleCopy) restarted).amount();
    }
}
