package com.ultikits.ultitools.manager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.ultikits.testfixtures.externalconfig.EndpointConverter;
import com.ultikits.testfixtures.externalconfig.ExternalConfigProbe;
import com.ultikits.testfixtures.externalconfig.ExternalConfigProbe.ConditionalBean;
import com.ultikits.testfixtures.externalconfig.ExternalConfigProbe.ConfigConsumer;
import com.ultikits.testfixtures.externalconfig.ForeignConfig;
import com.ultikits.testfixtures.externalconfig.ForeignConverter;
import com.ultikits.testfixtures.externalconfig.ProbeDefaults;
import com.ultikits.testfixtures.externalconfig.ProbeSettings;
import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.AbstractConfigEntity;
import com.ultikits.ultitools.abstracts.ConfigFileStubs;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.api.ExternalPluginAdapter;
import com.ultikits.ultitools.api.UltiToolsAPI;
import com.ultikits.ultitools.config.ConfigOwner;
import com.ultikits.ultitools.config.ConfigOwnerStubs;
import com.ultikits.ultitools.config.convert.ConverterRegistry;
import com.ultikits.ultitools.context.ConditionalRegistrationEvaluator;
import com.ultikits.ultitools.context.PluginCodeSource;
import com.ultikits.ultitools.context.SimpleContainer;
import com.ultikits.ultitools.exceptions.ConfigurationException;
import com.ultikits.ultitools.interfaces.DataStore;
import com.ultikits.ultitools.testutil.LoggedLines;
import com.ultikits.ultitools.text.internal.ConfiguredLocaleResolver;
import com.ultikits.ultitools.text.internal.TextEngine;
import com.ultikits.ultitools.utils.ReflectionUtil;
import java.io.IOException;
import java.net.URI;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.logging.Filter;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.bukkit.Bukkit;
import org.bukkit.Server;
import org.bukkit.plugin.PluginDescriptionFile;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.objenesis.ObjenesisStd;

class ExternalTypedConfigTest {
    private static final String NAME = "ExternalConfigProbe";
    private static final String MAIN = ExternalConfigProbe.class.getName();
    @TempDir Path temporary;
    private final PluginManager manager = new PluginManager();
    private final ConfigManager configs = new ConfigManager();
    private final SimpleContainer parent = new SimpleContainer();
    private final CommandManager commands = mock(CommandManager.class);
    private final Logger frameworkLogger = mock(Logger.class);
    private final TextEngine engine = new TextEngine(
            new ConfiguredLocaleResolver(() -> "auto", () -> "en", frameworkLogger), frameworkLogger);
    private MockedStatic<UltiTools> tools;
    private MockedStatic<Bukkit> bukkit;
    private URLClassLoader loader;
    private JavaPlugin plugin;
    private Path folder;

    @BeforeEach
    void setUp() {
        folder = temporary.resolve("plugins").resolve(NAME);
        parent.registerSingleton(TextEngine.class.getName(), engine);
        var dependencies = mock(DependenceManagers.class);
        when(dependencies.getContext()).thenReturn(parent);
        var framework = mock(UltiTools.class);
        when(framework.getPluginManager()).thenReturn(manager);
        when(framework.getDependenceManagers()).thenReturn(dependencies);
        when(framework.getCommandManager()).thenReturn(commands);
        when(framework.getListenerManager()).thenReturn(mock(ListenerManager.class));
        when(framework.getConfigManager()).thenReturn(configs);
        when(framework.getLogger()).thenReturn(frameworkLogger);
        when(framework.getDataStore()).thenReturn(mock(DataStore.class, CALLS_REAL_METHODS));
        tools = mockStatic(UltiTools.class);
        tools.when(UltiTools::getInstance).thenReturn(framework);
        tools.when(UltiTools::getJavaPluginClassLoader).thenReturn(getClass().getClassLoader());
        bukkit = mockStatic(Bukkit.class);
        bukkit.when(Bukkit::getLogger).thenReturn(Logger.getAnonymousLogger());
    }

    @AfterEach
    void tearDown() throws IOException {
        try (var activeTools = tools; var activeBukkit = bukkit; var activeEngine = engine; var activeLoader = loader) {
            try {
                UltiToolsAPI.disconnectAll();
            } finally {
                parent.close();
            }
        }
    }

    @Test
    void connectGeneratesDefaultsAndInjectsTheSameConfigDiscoveredInTheOwnJar() throws Exception {
        loadProbe(List.of(ConfigConsumer.class));
        UltiToolsAPI.connect(plugin);

        var adapter = connectedAdapter();
        var owner = owner(adapter);
        var settings = settings(adapter);
        Object consumer = adapter.getContext().getBean(loader.loadClass(ConfigConsumer.class.getName()));
        assertThat(consumer.getClass().getField("settings").get(consumer)).isSameAs(settings);
        assertThat(adapter.getContext().getBean("probeSettings")).isSameAs(settings);
        assertThat(adapter.getContext().getBean(loader.loadClass(ConditionalBean.class.getName()))).isNotNull();
        assertThat(configs.getAllConfigEntitiesForOwner(owner)).containsOnlyKeys("settings.yml", "defaults.yml");
        assertThat(ConverterRegistry.forOwner(owner).registeredTypes()).contains(URI.class).doesNotContain(Duration.class);
        assertThat(Files.readString(folder.resolve("settings.yml"))).contains("seconds: 5", "endpoint: urn:default");
        assertThat(Files.readString(folder.resolve("defaults.yml"))).contains("name: field default");
        assertThat(folder.resolve("foreign.yml")).doesNotExist();
    }

    @Test
    void invalidValueRefusesConnectAndLeavesBothExistingFilesByteForByte() throws Exception {
        loadProbe(List.of());
        byte[] bad = "# keep formatting\r\nseconds: 0\r\n".getBytes(StandardCharsets.UTF_8);
        byte[] sibling = "# missing default\r\n{}\r\n".getBytes(StandardCharsets.UTF_8);
        Path settings = Files.write(Files.createDirectories(folder).resolve("settings.yml"), bad);
        Path defaults = Files.write(folder.resolve("defaults.yml"), sibling);

        assertAll(
                () -> assertThatThrownBy(() -> UltiToolsAPI.connect(plugin)).isInstanceOf(IllegalStateException.class)
                        .hasCauseInstanceOf(ConfigurationException.class).hasMessageContainingAll("ULTI-5004", "settings.yml", "seconds"),
                () -> assertThat(Files.readAllBytes(settings)).isEqualTo(bad),
                () -> assertThat(Files.readAllBytes(defaults)).isEqualTo(sibling),
                () -> assertThat(manager.findScopeForDataFolder(plugin.getDataFolder())).isNull(),
                () -> assertThat(manager.getConnectedExternalScanPackages()).isEmpty(),
                () -> assertThat(UltiToolsAPI.isConnected(plugin)).isFalse());
        verify(commands, never()).registerAllExternal(any());
    }

    @Test
    void disconnectReleasesEntitiesReportsUnsavedValuesAndReconnectBuildsNewInstances() throws Exception {
        loadProbe(List.of());
        UltiToolsAPI.connect(plugin);
        var adapter = connectedAdapter();
        var first = settings(adapter);
        first.getClass().getField("seconds").setInt(first, 7);

        UltiToolsAPI.disconnect(plugin);

        assertThat(configs.getAllConfigEntitiesForOwner(owner(adapter))).isNull();
        assertThat(LoggedLines.at(frameworkLogger, Level.WARNING)).anySatisfy(line ->
                assertThat(line).contains("ULTI-5025", "plugin 'ExternalConfigProbe'", "settings.yml",
                        "as the plugin is disconnected: 'seconds'"));
        assertThat(Files.readString(folder.resolve("settings.yml"))).contains("seconds: 5");
        UltiToolsAPI.connect(plugin);
        var attached = ArgumentCaptor.forClass(ExternalPluginAdapter.class);
        verify(commands, times(2)).registerAllExternal(attached.capture());
        assertThat(settings(attached.getValue())).isNotSameAs(first);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void conditionalRegistrationReadsTheExternalFileWithoutFailingOpen(boolean enabled) throws Exception {
        loadProbe(List.of());
        Files.writeString(Files.createDirectories(folder).resolve("settings.yml"), "enabled: " + enabled + "\n");
        Logger logger = Logger.getLogger(ConditionalRegistrationEvaluator.class.getName());
        Filter previous = logger.getFilter();
        var warnings = new ArrayList<String>();
        logger.setFilter(record -> warnings.add(record.getMessage()));
        try {
            UltiToolsAPI.connect(plugin);
            var bean = connectedAdapter().getContext().getBean(loader.loadClass(ConditionalBean.class.getName()));
            assertThat(bean != null).isEqualTo(enabled);
            assertThat(warnings).noneMatch(message -> message.contains("fail-open"));
        } finally {
            logger.setFilter(previous);
        }
    }

    @Test
    void bothCachesUseTheHostTokenAndAreClearedWhileTheAdapterIsStillReachable() throws Exception {
        loadProbe(List.of());
        UltiToolsAPI.connect(plugin);
        var adapter = connectedAdapter();
        var converters = cache(ConverterRegistry.class, "OWNERS");
        var decisions = cache(ConditionalRegistrationEvaluator.class, "STARTUP_DECISIONS");
        assertThat(converters.containsKey(adapter)).isTrue();
        assertThat(decisions.containsKey(adapter)).isTrue();

        UltiToolsAPI.disconnect(plugin);

        assertThat(converters.containsKey(adapter)).isFalse();
        assertThat(decisions.containsKey(adapter)).isFalse();
    }

    @Test
    void configurationDiscoveryDoesNotResolveCodeSourceWhileCreatingTheHost() throws Exception {
        loadProbe(List.of());
        try (var sources = mockStatic(PluginCodeSource.class, CALLS_REAL_METHODS)) {
            var adapter = new ExternalPluginAdapter(plugin);
            var host = new ExternalHost(manager, adapter, new Class<?>[0]);
            sources.verifyNoInteractions();
            var assembly = new HostAssembly(host, new SimpleContainer());
            assertThat(assembly.attach()).isTrue();
            try {
                sources.verify(() -> PluginCodeSource.resolve(plugin.getClass()), times(1));
                assertThat(configs.getAllConfigEntitiesForOwner(owner(adapter))).containsKey("settings.yml");
            } finally {
                manager.unregisterExternal(adapter);
            }
        }
    }

    @Test
    void panelJsonStillIncludesModulesButExcludesAttachedExternalConfigs() throws Exception {
        loadProbe(List.of());
        var module = mock(UltiToolsPlugin.class);
        var moduleFolder = Files.createDirectory(temporary.resolve("module")).toFile();
        ConfigFileStubs.stubConfigFolder(module, moduleFolder);
        when(module.getResourceFolderPath()).thenReturn(moduleFolder.getPath());
        when(module.getPluginName()).thenReturn("ModuleControl");
        try {
            configs.register(module, new ProbeDefaults());
            UltiToolsAPI.connect(plugin);

            assertThat(configs.getAllConfigEntitiesForOwner(owner(connectedAdapter()))).containsKey("settings.yml");
            assertThat(configs.toJson()).contains("ModuleControl", "defaults.yml").doesNotContain(NAME, "settings.yml");
        } finally {
            configs.unregisterAll(module);
        }
    }

    @Test
    void commentsUseTheExternalPluginsOwnCatalogue() throws Exception {
        loadProbe(List.of());
        UltiToolsAPI.connect(plugin);

        assertThat(Files.readString(folder.resolve("settings.yml")))
                .contains("# Probe endpoint documentation").doesNotContain("{config.endpoint}");
    }

    private ExternalPluginAdapter connectedAdapter() {
        var captured = ArgumentCaptor.forClass(ExternalPluginAdapter.class);
        verify(commands).registerAllExternal(captured.capture());
        return captured.getValue();
    }

    private ConfigOwner owner(ExternalPluginAdapter adapter) {
        return ConfigOwnerStubs.plugin(adapter, NAME, folder);
    }

    private AbstractConfigEntity settings(ExternalPluginAdapter adapter) {
        var entities = configs.getAllConfigEntitiesForOwner(owner(adapter));
        assertThat(entities).containsKey("settings.yml");
        return entities.get("settings.yml");
    }

    private static Map<?, ?> cache(Class<?> type, String fieldName) throws Exception {
        return (Map<?, ?>) ReflectionUtil.getFieldValue(null, type.getDeclaredField(fieldName));
    }

    private void loadProbe(List<Class<?>> extraClasses) throws Exception {
        List<Class<?>> classes = new ArrayList<>(List.of(ExternalConfigProbe.class, ProbeSettings.class, ProbeDefaults.class,
                EndpointConverter.class, ConditionalBean.class));
        classes.addAll(extraClasses);
        var pluginJar = jar("plugin", classes, Map.of(
                "messages/en.yml", "config:\n  endpoint: Probe endpoint documentation\n",
                "defaults.yml", "name: packaged resource\n"));
        var foreignJar = jar("foreign", List.of(ForeignConfig.class, ForeignConverter.class), Map.of());
        loader = new ProbeLoader(pluginJar.toUri().toURL(), foreignJar.toUri().toURL());
        plugin = new ObjenesisStd().newInstance(loader.loadClass(MAIN).asSubclass(JavaPlugin.class));
        var description = new PluginDescriptionFile(NAME, "1.0.0", MAIN);
        plugin.init(mock(Server.class), description, folder.toFile(), pluginJar.toFile(), loader,
                description, Logger.getAnonymousLogger());
    }

    private Path jar(String name, List<Class<?>> classes, Map<String, String> resources) throws IOException {
        Path jar = temporary.resolve(name + ".jar");
        try (var output = new JarOutputStream(Files.newOutputStream(jar))) {
            for (Class<?> type : classes) {
                String entry = type.getName().replace('.', '/') + ".class";
                output.putNextEntry(new JarEntry(entry));
                try (var input = type.getResourceAsStream("/" + entry)) {
                    input.transferTo(output);
                }
                output.closeEntry();
            }
            for (var entry : resources.entrySet()) {
                output.putNextEntry(new JarEntry(entry.getKey()));
                output.write(entry.getValue().getBytes(StandardCharsets.UTF_8));
                output.closeEntry();
            }
        }
        return jar;
    }

    private static final class ProbeLoader extends URLClassLoader {
        ProbeLoader(URL own, URL other) {
            super(new URL[]{own, other}, ExternalTypedConfigTest.class.getClassLoader());
        }

        @Override
        protected synchronized Class<?> loadClass(String type, boolean resolve) throws ClassNotFoundException {
            if (!type.startsWith(ExternalConfigProbe.class.getPackageName() + ".")) {
                return super.loadClass(type, resolve);
            }
            var loaded = findLoadedClass(type);
            if (loaded == null) {
                loaded = findClass(type);
            }
            if (resolve) {
                resolveClass(loaded);
            }
            return loaded;
        }
    }
}
