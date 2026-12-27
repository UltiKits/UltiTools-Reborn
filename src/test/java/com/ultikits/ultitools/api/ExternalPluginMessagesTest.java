package com.ultikits.ultitools.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.ultikits.testfixtures.externalmessages.MessagesProbePlugin;
import com.ultikits.testfixtures.externalmessages.MessagesProbePlugin.ProbeBinding;
import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.bootstrap.BootstrapFixtures;
import com.ultikits.ultitools.context.SimpleContainer;
import com.ultikits.ultitools.exceptions.PluginModuleException;
import com.ultikits.ultitools.interfaces.DataStore;
import com.ultikits.ultitools.interfaces.impl.data.sqlite.SQLiteDataStore;
import com.ultikits.ultitools.manager.CommandManager;
import com.ultikits.ultitools.manager.DependenceManagers;
import com.ultikits.ultitools.manager.ListenerManager;
import com.ultikits.ultitools.manager.PluginListSeeding;
import com.ultikits.ultitools.manager.PluginManager;
import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.text.ConfigText;
import com.ultikits.ultitools.text.MessageKey;
import com.ultikits.ultitools.text.Messages;
import com.ultikits.ultitools.text.internal.CatalogueLoader;
import com.ultikits.ultitools.text.internal.ConfiguredLocaleResolver;
import com.ultikits.ultitools.text.internal.TextEngine;
import com.ultikits.ultitools.text.internal.TextEngineFixture;
import com.ultikits.ultitools.utils.PluginYmlReader;
import java.io.IOException;
import java.io.StringReader;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.stream.Stream;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.assertj.core.api.InstanceOfAssertFactories;
import org.bukkit.Bukkit;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.bukkit.plugin.PluginDescriptionFile;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.MockedStatic;
import org.objenesis.ObjenesisStd;

class ExternalPluginMessagesTest {
    private static final String MAIN = MessagesProbePlugin.class.getName();
    private static final Map<String, String> CATALOGUE = Map.of(
            "messages/en.yml", "greeting: Hello from the plugin\n",
            "messages/zh.yml", "greeting: 插件向你问好\n");
    @TempDir Path temporary;
    private final List<URLClassLoader> loaders = new ArrayList<>();
    private final List<String> warnings = new ArrayList<>();
    private MockedStatic<UltiTools> tools;
    private MockedStatic<Bukkit> bukkit;
    private TextEngine engine;
    private CatalogueLoader catalogueLoader;
    private SimpleContainer parent;
    private PluginManager manager;
    private Messages frameworkMessages;
    private ListenerManager listeners;

    @BeforeEach
    void setUp() {
        Logger logger = Logger.getAnonymousLogger();
        logger.setFilter(record -> {
            if (Level.WARNING.equals(record.getLevel())) {
                warnings.add(record.getMessage());
            }
            return true;
        });
        // Keep the server fallback distinct from English so source-language tests exercise that fallback.
        catalogueLoader = spy(new CatalogueLoader());
        engine = TextEngineFixture.withLoader(new ConfiguredLocaleResolver(() -> "auto", () -> "de", logger),
                logger, catalogueLoader);
        frameworkMessages = engine.messagesFor(MessageKey.FRAMEWORK_NAMESPACE);
        parent = new SimpleContainer();
        parent.registerSingleton(Messages.class.getName(), frameworkMessages);
        parent.registerSingleton(TextEngine.class.getName(), engine);
        parent.refresh();

        manager = new PluginManager();
        CommandManager commands = mock(CommandManager.class);
        listeners = mock(ListenerManager.class);
        DependenceManagers dependencies = mock(DependenceManagers.class);
        when(dependencies.getContext()).thenReturn(parent);
        UltiTools framework = mock(UltiTools.class);
        when(framework.getPluginManager()).thenReturn(manager);
        when(framework.getDependenceManagers()).thenReturn(dependencies);
        when(framework.getCommandManager()).thenReturn(commands);
        when(framework.getListenerManager()).thenReturn(listeners);
        when(framework.getDataStore()).thenReturn(mock(DataStore.class, CALLS_REAL_METHODS));
        tools = mockStatic(UltiTools.class);
        tools.when(UltiTools::getInstance).thenReturn(framework);
        tools.when(UltiTools::getJavaPluginClassLoader).thenReturn(getClass().getClassLoader());
        bukkit = mockStatic(Bukkit.class);
        bukkit.when(Bukkit::getLogger).thenReturn(logger);
    }

    @AfterEach
    void tearDown() throws IOException {
        try (var activeTools = tools; var activeBukkit = bukkit; var activeEngine = engine) {
            try {
                UltiToolsAPI.disconnectAll();
            } finally {
                parent.close();
            }
        } finally {
            UltiToolsAPI.reset();
            for (URLClassLoader loader : loaders) {
                loader.close();
            }
        }
    }

    @Test
    void ownCatalogueIsAvailableDuringScanAndRendersForEachRecipient() throws Exception {
        JavaPlugin plugin = plugin("GreetingProbe", CATALOGUE);
        Path overrides = Files.createDirectories(messagesDirectory(plugin));
        Files.writeString(overrides.resolve("zh.yml"), "greeting: 服主的问候\n");

        UltiToolsAPI.connect(plugin);

        ProbeBinding binding = binding(plugin);
        Messages messages = binding.messages();
        assertThat(messages.namespace()).isEqualTo("greetingprobe");
        assertThat(messages.key("greeting")).isEqualTo(MessageKey.of("greetingprobe", "greeting"));
        assertThat(binding.definedDuringScan()).isTrue();
        assertThat(renderFor(messages, Locale.US)).isEqualTo("Hello from the plugin");
        assertThat(renderFor(messages, Locale.SIMPLIFIED_CHINESE)).isEqualTo("服主的问候");
        assertThat(binding.logLine()).isEqualTo(renderFor(messages, engine.fallback()));
        assertThat(Files.readString(overrides.resolve("reference/zh.yml"))).contains("插件向你问好");
        assertThat(Files.readString(overrides.resolve("zh.yml"))).isEqualTo("greeting: 服主的问候\n");

        UltiToolsAPI.disconnect(plugin);

        assertThat(messages.isDefined(messages.key("greeting"), Locale.ENGLISH)).isFalse();
        assertThat(UltiToolsAPI.isConnected(plugin)).isFalse();
        assertThat(overrides.resolve("zh.yml")).exists();
    }

    @Test
    void jarWithoutTopLevelYmlKeepsTheParentInstanceAndCreatesNoDataDirectory() throws Exception {
        JavaPlugin plugin = plugin("NoCatalogueProbe", Map.of("messages/", "",
                "messages/en.yaml", "greeting: ignored\n", "messages/nested/en.yml", "greeting: ignored\n"));

        UltiToolsAPI.connect(plugin);

        assertThat(binding(plugin).messages()).isSameAs(frameworkMessages);
        UltiToolsAPI.reloadMessages(plugin);
        assertThat(plugin.getDataFolder()).doesNotExist();
    }

    /** Without a catalogue of its own, a plugin's keys name the framework's messages. */
    @Test
    void aPluginWithoutACatalogueShowsTextsOfItsConfigurationButHasNoMessageForABlankOne() throws Exception {
        JavaPlugin plugin = plugin("NoCatalogueProbe", Map.of());
        UltiToolsAPI.connect(plugin);
        Messages messages = binding(plugin).messages();

        assertThat(PlainTextComponentSerializer.plainText().serialize(messages.render(
                ConfigText.of("&aHi {player}").with(Arg.string("player", "Alex")), Locale.US))).isEqualTo("Hi Alex");
        assertThat(PlainTextComponentSerializer.plainText().serialize(messages.render(
                ConfigText.of("").orMessage(messages.key("join")), Locale.US))).isEqualTo("ultitools:join");
    }

    @Test
    void jarWithOnlyNonLocaleFilesKeepsTheParentInstanceWithoutClaimingANamespace() throws Exception {
        JavaPlugin plugin = plugin("NonLocaleProbe", Map.of(
                "messages/config.yml", "greeting: Ignored config\n",
                "messages/messages_en.yml", "greeting: Ignored translation\n"));

        UltiToolsAPI.connect(plugin);

        assertThat(binding(plugin).messages()).isSameAs(frameworkMessages);
        UltiToolsAPI.reloadMessages(plugin);
        assertThat(plugin.getDataFolder()).doesNotExist();
        engine.publish(moduleCatalogue(plugin.getName()), this);
        assertThat(renderFor(engine.messagesFor("nonlocaleprobe"), Locale.US)).isEqualTo("Hello from the module");
    }

    @Test
    void jarWithMixedFilesPublishesOnlyRecognizedLocales() throws Exception {
        Map<String, String> resources = new LinkedHashMap<>(CATALOGUE);
        resources.put("messages/zh-CN.yml", "greeting: 中国大陆的问候\n");
        resources.put("messages/config.yml", "greeting: Ignored config\n");
        resources.put("messages/messages_en.yml", "greeting: Ignored translation\n");
        JavaPlugin plugin = plugin("MixedCatalogueProbe", resources);

        UltiToolsAPI.connect(plugin);

        Messages messages = binding(plugin).messages();
        assertThat(renderFor(messages, Locale.US)).isEqualTo("Hello from the plugin");
        assertThat(renderFor(messages, Locale.SIMPLIFIED_CHINESE)).isEqualTo("中国大陆的问候");
        try (var references = Files.list(messagesDirectory(plugin).resolve("reference"))) {
            assertThat(references.map(path -> path.getFileName().toString()).toList())
                    .containsExactlyInAnyOrder("en.yml", "zh.yml", "zh-CN.yml");
        }
        UltiToolsAPI.reloadMessages(plugin);
        assertThat(renderFor(messages, Locale.SIMPLIFIED_CHINESE)).isEqualTo("中国大陆的问候");
        assertThat(warnings).noneMatch(warning -> warning.contains("config.yml") || warning.contains("messages_en.yml"));
    }

    @Test
    void reloadAndDuplicateConnectKeepTheSamePublishedView() throws Exception {
        JavaPlugin plugin = plugin("ReloadProbe", CATALOGUE);
        assertThatThrownBy(() -> UltiToolsAPI.reloadMessages(plugin)).isInstanceOf(IllegalStateException.class)
                .hasMessage("Plugin ReloadProbe is not connected to UltiTools");
        UltiToolsAPI.connect(plugin);
        Messages messages = binding(plugin).messages();
        Path override = messagesDirectory(plugin).resolve("en.yml");
        Path reference = messagesDirectory(plugin).resolve("reference/en.yml");
        String referenceText = Files.readString(reference);
        Files.writeString(override, "greeting: Reloaded override\n");

        UltiToolsAPI.connect(plugin);

        assertThat(binding(plugin).messages()).isSameAs(messages);
        assertThat(renderFor(messages, Locale.US)).isEqualTo("Hello from the plugin");
        UltiToolsAPI.reloadMessages(plugin);
        assertThat(renderFor(messages, Locale.US)).isEqualTo("Reloaded override");
        assertThat(Files.readString(reference)).isEqualTo(referenceText);

        UltiToolsAPI.onPluginDisable(plugin);
        assertThat(messages.isDefined(messages.key("greeting"), Locale.ENGLISH)).isFalse();
        UltiToolsAPI.connect(plugin);
        assertThat(renderFor(binding(plugin).messages(), Locale.US)).isEqualTo("Reloaded override");
    }

    @ParameterizedTest
    @ValueSource(strings = {"plugin.yml", "paper-plugin.yml"})
    void readsSourceLanguageFromThePluginsOwnDescriptor(String descriptor) throws Exception {
        JavaPlugin plugin = plugin("FrenchProbe", Map.of(descriptor, "source-language: fr\n",
                "messages/fr.yml", "greeting: Bonjour\n"));

        UltiToolsAPI.connect(plugin);

        assertThat(renderFor(binding(plugin).messages(), Locale.JAPAN)).isEqualTo("Bonjour");
    }

    @Test
    void invalidSourceLanguageFallsBackToEnglish() throws Exception {
        JavaPlugin plugin = plugin("InvalidSourceProbe", Map.of("plugin.yml", "source-language: not-a-locale\n",
                "messages/en.yml", "greeting: Hello from the plugin\n"));

        UltiToolsAPI.connect(plugin);

        assertThat(renderFor(binding(plugin).messages(), Locale.JAPAN)).isEqualTo("Hello from the plugin");
        assertThat(warnings).contains("External plugin 'InvalidSourceProbe' has invalid source-language 'not-a-locale'; using en");
    }

    @ParameterizedTest
    @MethodSource("malformedDescriptors")
    void descriptorOnlyUltiToolsCannotReadKeepsTheConnectionAndCatalogue(String descriptor, String line,
            boolean classDirectory) throws Exception {
        assertThatCode(() -> new PluginDescriptionFile(new StringReader(
                "name: OddDescriptorProbe\nversion: '1'\nmain: fixture.Main\n" + line)))
                .as("the server itself accepts this descriptor").doesNotThrowAnyException();
        JavaPlugin plugin = plugin("OddDescriptorProbe", Map.of(descriptor, "name: OddDescriptorProbe\n" + line,
                "messages/en.yml", "greeting: Hello from the plugin\n"), classDirectory);

        UltiToolsAPI.connect(plugin);

        assertThat(UltiToolsAPI.isConnected(plugin)).isTrue();
        assertThat(renderFor(binding(plugin).messages(), Locale.JAPAN)).isEqualTo("Hello from the plugin");
        assertThat(warnings).filteredOn(warning -> warning.startsWith("External plugin 'OddDescriptorProbe'"))
                .singleElement().asString().contains(" has a " + descriptor + " UltiTools cannot read (")
                .endsWith("; using en as the source language of its messages");
    }

    @ParameterizedTest
    @MethodSource("com.ultikits.ultitools.bootstrap.BootstrapFixtures#malformedDescriptorLines")
    void descriptorOnlyUltiToolsCannotReadDoesNotStopAPluginWithoutACatalogue(String line) throws Exception {
        JavaPlugin plugin = plugin("OddDescriptorProbe", Map.of("plugin.yml", "name: OddDescriptorProbe\n" + line));

        List<String> descriptorWarnings = new ArrayList<>();
        Logger reader = Logger.getLogger(PluginYmlReader.class.getName());
        reader.setFilter(record -> descriptorWarnings.add(record.getMessage()));
        try {
            UltiToolsAPI.connect(plugin);
        } finally {
            reader.setFilter(null);
        }

        assertThat(UltiToolsAPI.isConnected(plugin)).isTrue();
        assertThat(binding(plugin).messages()).isSameAs(frameworkMessages);
        assertThat(descriptorWarnings).singleElement().asString()
                .startsWith("[UltiTools-API] External plugin 'OddDescriptorProbe': Malformed plugin.yml in ")
                .endsWith("; UltiTools cannot read its softdepend list").doesNotContain("module", "ULTI-6006");
    }

    private static Stream<Arguments> malformedDescriptors() {
        return Stream.of("plugin.yml", "paper-plugin.yml").flatMap(descriptor -> BootstrapFixtures.malformedDescriptorLines()
                .flatMap(line -> Stream.of(true, false).map(directory -> Arguments.of(descriptor, line, directory))));
    }

    @Test
    void aLoadedLegacyModuleWithoutAPublicationRejectsTheExternalConnection() throws Exception {
        JavaPlugin plugin = plugin("LegacyProbe", CATALOGUE);
        UltiToolsPlugin legacy = mock(UltiToolsPlugin.class);
        when(legacy.getPluginName()).thenReturn("LegacyProbe");
        PluginListSeeding.add(manager, legacy);
        Messages view = engine.messagesFor("legacyprobe");

        assertThatThrownBy(() -> UltiToolsAPI.connect(plugin)).isInstanceOf(IllegalStateException.class)
                .hasCauseInstanceOf(PluginModuleException.class)
                .hasRootCauseMessage("External plugin 'LegacyProbe' cannot use message namespace 'legacyprobe': "
                        + "it is already used by module 'LegacyProbe'");
        assertThat(UltiToolsAPI.isConnected(plugin)).isFalse();
        assertThat(manager.getPluginList()).containsExactly(legacy);
        assertThat(view.isDefined(view.key("greeting"), Locale.ENGLISH)).isFalse();
        assertThat(plugin.getDataFolder()).doesNotExist();
    }

    @Test
    void anAlreadyPublishedModuleWithTheExactSameNameRejectsTheExternalConnection() throws Exception {
        JavaPlugin plugin = plugin("MatchingProbe", CATALOGUE);
        var module = moduleCatalogue("MatchingProbe");
        engine.publish(module, this);

        assertThatThrownBy(() -> UltiToolsAPI.connect(plugin)).isInstanceOf(IllegalStateException.class)
                .hasCauseInstanceOf(PluginModuleException.class)
                .hasRootCauseMessage("External plugin 'MatchingProbe' cannot use message namespace 'matchingprobe': "
                        + "it is already used by module 'MatchingProbe'");
        assertThat(UltiToolsAPI.isConnected(plugin)).isFalse();
        assertThat(manager.findScopeForDataFolder(plugin.getDataFolder())).isNull();
        assertThat(plugin.getDataFolder()).doesNotExist();
        assertThat(renderFor(engine.messagesFor("matchingprobe"), Locale.US)).isEqualTo("Hello from the module");
    }

    @ParameterizedTest(name = "namespace refusal before SQLite storage, class directory = {0}")
    @ValueSource(booleans = {false, true})
    void refusedNamespaceNeverOpensSqliteStorage(boolean classDirectory) throws Exception {
        JavaPlugin plugin = plugin("StorageProbe", CATALOGUE, classDirectory);
        Path folder = plugin.getDataFolder().toPath();
        var store = new SQLiteDataStore();
        when(UltiTools.getInstance().getDataStore()).thenReturn(store);
        engine.publish(moduleCatalogue(plugin.getName()), this);
        assertThat(folder).doesNotExist();
        try {
            assertThatThrownBy(() -> UltiToolsAPI.connect(plugin))
                    .hasRootCauseMessage("External plugin 'StorageProbe' cannot use message namespace 'storageprobe': "
                            + "it is already used by module 'StorageProbe'");
            assertAll(
                    () -> assertThat(folder).doesNotExist(),
                    () -> assertThat(folder.resolve("data.db")).doesNotExist(),
                    () -> assertThat(store).extracting("dataSourceMap")
                            .asInstanceOf(InstanceOfAssertFactories.MAP).isEmpty());
        } finally {
            store.destroyAllOperators();
        }
    }

    @Test
    void externalNamespaceCannotBeTakenByAnotherExternalOrALaterModule() throws Exception {
        JavaPlugin owner = plugin("ConflictProbe", CATALOGUE);
        JavaPlugin other = plugin("CONFLICTPROBE", CATALOGUE);
        var preparedModule = moduleCatalogue("ConflictProbe");
        UltiToolsAPI.connect(owner);

        assertThatThrownBy(() -> UltiToolsAPI.connect(other)).isInstanceOf(IllegalStateException.class)
                .hasRootCauseMessage("External plugin 'CONFLICTPROBE' cannot use message namespace 'conflictprobe': "
                        + "it is already used by external plugin 'ConflictProbe'");
        assertThatThrownBy(() -> moduleCatalogue("ConflictProbe")).isInstanceOf(PluginModuleException.class)
                .hasMessageContaining("already used by external plugin 'ConflictProbe'");
        assertThatThrownBy(() -> engine.publish(preparedModule, this)).isInstanceOf(PluginModuleException.class)
                .hasMessageContaining("already used by external plugin 'ConflictProbe'");
        assertThat(other.getDataFolder()).doesNotExist();
        assertThat(UltiToolsAPI.isConnected(other)).isFalse();
        assertThat(renderFor(binding(owner).messages(), Locale.US)).isEqualTo("Hello from the plugin");
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void rollsBackALateFailureWithoutWritingReferencesAndAllowsRetry(boolean existingOverride) throws Exception {
        JavaPlugin plugin = plugin("LateFailureProbe", CATALOGUE);
        Path messages = messagesDirectory(plugin);
        if (existingOverride) {
            Files.createDirectories(messages);
            Files.writeString(messages.resolve("en.yml"), "greeting: Keep this override\n");
        }
        LinkageError failure = new LinkageError("late registration failure");
        doAnswer(call -> {
            ExternalPluginAdapter adapter = call.getArgument(0);
            assertThat(adapter.getContext().getBean(ProbeBinding.class).definedDuringScan()).isTrue();
            assertThat(messages.resolve("reference")).doesNotExist();
            throw failure;
        }).doNothing().when(listeners).registerAllExternal(any());

        assertThatThrownBy(() -> UltiToolsAPI.connect(plugin)).isSameAs(failure);
        assertThat(UltiToolsAPI.isConnected(plugin)).isFalse();
        assertThat(manager.findScopeForDataFolder(plugin.getDataFolder())).isNull();
        assertThat(engine.messagesFor("latefailureprobe").isDefined(
                MessageKey.of("latefailureprobe", "greeting"), Locale.ENGLISH)).isFalse();
        assertThat(messages.resolve("reference")).doesNotExist();
        if (existingOverride) {
            assertThat(Files.readString(messages.resolve("en.yml"))).isEqualTo("greeting: Keep this override\n");
        } else {
            assertThat(plugin.getDataFolder()).doesNotExist();
        }

        UltiToolsAPI.connect(plugin);
        assertThat(messages.resolve("reference/en.yml")).exists();
    }

    @Test
    void keepsConnectionAndCatalogueWhenReferenceWritingThrows() throws Exception {
        JavaPlugin plugin = plugin("ReferenceFailureProbe", CATALOGUE);
        Path messages = messagesDirectory(plugin);
        doThrow(new IllegalStateException("reference write failed"))
                .when(catalogueLoader).writeReferences(any(), eq(messages));

        UltiToolsAPI.connect(plugin);

        assertThat(UltiToolsAPI.isConnected(plugin)).isTrue();
        Messages published = binding(plugin).messages();
        assertThat(published.namespace()).isEqualTo("referencefailureprobe");
        assertThat(renderFor(published, Locale.US)).isEqualTo("Hello from the plugin");
        verify(catalogueLoader).writeReferences(any(), eq(messages));
        assertThat(warnings).containsOnlyOnce("Could not refresh message references for external plugin 'ReferenceFailureProbe'");
        assertThat(messages.resolve("reference/en.yml")).doesNotExist();

        UltiToolsAPI.disconnect(plugin);
        assertThat(UltiToolsAPI.isConnected(plugin)).isFalse();
        assertThat(published.isDefined(published.key("greeting"), Locale.ENGLISH)).isFalse();
    }

    @Test
    void disconnectWithdrawsTheCatalogueWhenTheManagerIsUnavailable() throws Exception {
        JavaPlugin plugin = plugin("MissingManagerProbe", CATALOGUE);
        UltiToolsAPI.connect(plugin);
        ExternalPluginAdapter adapter = UltiToolsAPI.getAdapter(plugin);
        Messages messages = binding(plugin).messages();
        assertThat(messages.isDefined(messages.key("greeting"), Locale.ENGLISH)).isTrue();
        UltiTools framework = UltiTools.getInstance();
        when(framework.getPluginManager()).thenReturn(null);
        try {
            UltiToolsAPI.disconnect(plugin);

            assertThat(UltiToolsAPI.isConnected(plugin)).isFalse();
            assertThat(messages.isDefined(messages.key("greeting"), Locale.ENGLISH)).isFalse();
            assertThat(messagesDirectory(plugin).resolve("reference/en.yml")).exists();
        } finally {
            when(framework.getPluginManager()).thenReturn(manager);
            manager.unregisterExternal(adapter);
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void frameworkShutdownWithdrawsAllCataloguesEvenWhenADisconnectFails(boolean repeatFailure) throws Exception {
        JavaPlugin first = plugin("FirstProbe", CATALOGUE);
        JavaPlugin second = plugin("SecondProbe", CATALOGUE);
        UltiToolsAPI.connect(first);
        UltiToolsAPI.connect(second);
        Messages firstMessages = binding(first).messages();
        Messages secondMessages = binding(second).messages();
        IllegalStateException error = new IllegalStateException("listener teardown failed");
        doThrow(error).when(listeners).unregisterExternalOwner(UltiToolsAPI.getAdapter(first));
        if (repeatFailure) {
            doThrow(error).when(listeners).unregisterExternalOwner(UltiToolsAPI.getAdapter(second));
        }

        assertThatCode(manager::close).doesNotThrowAnyException();
        assertThat(error.getSuppressed()).isEmpty();
        assertThat(firstMessages.isDefined(firstMessages.key("greeting"), Locale.ENGLISH)).isFalse();
        assertThat(secondMessages.isDefined(secondMessages.key("greeting"), Locale.ENGLISH)).isFalse();
        assertThat(UltiToolsAPI.isConnected(first)).isFalse();
        assertThat(UltiToolsAPI.isConnected(second)).isFalse();
    }

    @Test
    void disconnectAllStillThrowsAfterAttemptingBothPlugins() throws Exception {
        JavaPlugin first = plugin("FirstProbe", CATALOGUE);
        JavaPlugin second = plugin("SecondProbe", CATALOGUE);
        UltiToolsAPI.connect(first);
        UltiToolsAPI.connect(second);
        var failure = new IllegalStateException("both listener teardowns failed");
        doThrow(failure).when(listeners).unregisterExternalOwner(UltiToolsAPI.getAdapter(first));
        doThrow(failure).when(listeners).unregisterExternalOwner(UltiToolsAPI.getAdapter(second));

        assertThatThrownBy(UltiToolsAPI::disconnectAll).isSameAs(failure);
        assertThat(failure.getSuppressed()).isEmpty();
        assertThat(UltiToolsAPI.isConnected(first)).isFalse();
        assertThat(UltiToolsAPI.isConnected(second)).isFalse();
    }

    private TextEngine.Prepared moduleCatalogue(String name) throws IOException {
        Path source = temporary.resolve("module");
        Path messages = Files.createDirectories(source.resolve("messages"));
        Files.writeString(messages.resolve("en.yml"), "greeting: Hello from the module\n");
        return engine.prepare(MessageKey.namespaceFor(name), name, source.toUri().toURL(),
                temporary.resolve("module-overrides"), Locale.ENGLISH);
    }

    private static ProbeBinding binding(JavaPlugin plugin) {
        return UltiToolsAPI.getAdapter(plugin).getContext().getBean(ProbeBinding.class);
    }

    private static String renderFor(Messages messages, Locale locale) {
        Player recipient = mock(Player.class);
        when(recipient.locale()).thenReturn(locale);
        return PlainTextComponentSerializer.plainText().serialize(messages.render(messages.key("greeting"), recipient));
    }

    private static Path messagesDirectory(JavaPlugin plugin) {
        return plugin.getDataFolder().toPath().resolve("messages");
    }

    private JavaPlugin plugin(String name, Map<String, String> resources) throws Exception {
        return plugin(name, resources, false);
    }

    private JavaPlugin plugin(String name, Map<String, String> resources, boolean classDirectory) throws Exception {
        Path jar = temporary.resolve(name + ".jar");
        var classes = List.of(MAIN, MessagesProbePlugin.ProbeConfiguration.class.getName());
        writeFixtureJar(jar, classes, resources);
        Path source = classDirectory ? writeFixtureDirectory(classes, resources) : jar;
        class FixtureLoader extends URLClassLoader {
            FixtureLoader(URL source) {
                super(new URL[]{source}, ExternalPluginMessagesTest.class.getClassLoader());
            }

            @Override
            protected Class<?> loadClass(String type, boolean resolve) throws ClassNotFoundException {
                if (!classes.contains(type)) {
                    return super.loadClass(type, resolve);
                }
                synchronized (getClassLoadingLock(type)) {
                    Class<?> loaded = findLoadedClass(type);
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
        FixtureLoader loader = new FixtureLoader(source.toUri().toURL());
        loaders.add(loader);
        JavaPlugin plugin = new ObjenesisStd().newInstance(loader.loadClass(MAIN).asSubclass(JavaPlugin.class));
        PluginDescriptionFile description = new PluginDescriptionFile(name, "1.0.0", MAIN);
        PluginDescriptionFile legacy = resources.containsKey("paper-plugin.yml") ? null : description;
        plugin.init(mock(Server.class), legacy, temporary.resolve(name).toFile(), jar.toFile(), loader,
                description, Logger.getAnonymousLogger());
        return plugin;
    }

    private static void writeFixtureJar(Path jar, List<String> classes, Map<String, String> resources) throws IOException {
        try (JarOutputStream output = new JarOutputStream(Files.newOutputStream(jar))) {
            for (String type : classes) {
                String entry = type.replace('.', '/') + ".class";
                output.putNextEntry(new JarEntry(entry));
                try (var input = MessagesProbePlugin.class.getResourceAsStream("/" + entry)) {
                    input.transferTo(output);
                }
                output.closeEntry();
            }
            for (var resource : resources.entrySet()) {
                output.putNextEntry(new JarEntry(resource.getKey()));
                output.write(resource.getValue().getBytes(StandardCharsets.UTF_8));
                output.closeEntry();
            }
        }
    }

    private Path writeFixtureDirectory(List<String> classes, Map<String, String> resources) throws IOException {
        Path source = temporary.resolve("classes");
        for (String type : classes) {
            String entry = type.replace('.', '/') + ".class";
            Path target = source.resolve(entry);
            Files.createDirectories(target.getParent());
            try (var input = MessagesProbePlugin.class.getResourceAsStream("/" + entry)) {
                Files.copy(input, target);
            }
        }
        for (var resource : resources.entrySet()) {
            Path target = source.resolve(resource.getKey());
            Files.createDirectories(target.getParent());
            Files.writeString(target, resource.getValue());
        }
        return source;
    }
}
