package com.ultikits.ultitools.manager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.ultikits.testfixtures.externalconfig.BoundCooldownProbe;
import com.ultikits.testfixtures.externalconfig.BoundScheduleProbe;
import com.ultikits.testfixtures.externalconfig.DirectoryConfigProbe;
import com.ultikits.testfixtures.externalconfig.DurationProbe;
import com.ultikits.testfixtures.externalconfig.EndpointConverter;
import com.ultikits.testfixtures.externalconfig.ExternalConfigProbe;
import com.ultikits.testfixtures.externalconfig.ExternalConfigProbe.ConditionalBean;
import com.ultikits.testfixtures.externalconfig.ExternalConfigProbe.ConfigConsumer;
import com.ultikits.testfixtures.externalconfig.ExternalConfigProbe.LateSettingsFile;
import com.ultikits.testfixtures.externalconfig.ForeignConfig;
import com.ultikits.testfixtures.externalconfig.ForeignConverter;
import com.ultikits.testfixtures.externalconfig.InvalidBoundScheduleProbe;
import com.ultikits.testfixtures.externalconfig.InvalidReloadHookProbe;
import com.ultikits.testfixtures.externalconfig.ModuleConfigAdmissionProbe;
import com.ultikits.testfixtures.externalconfig.ProbeDefaults;
import com.ultikits.testfixtures.externalconfig.ProbeDurations;
import com.ultikits.testfixtures.externalconfig.ProbeEndpoints;
import com.ultikits.testfixtures.externalconfig.ProbeLanguage;
import com.ultikits.testfixtures.externalconfig.ProbeRecords;
import com.ultikits.testfixtures.externalconfig.ProbeRegistrySettings;
import com.google.gson.JsonObject;
import com.ultikits.testfixtures.externalconfig.ProbeRenames;
import com.ultikits.testfixtures.externalconfig.ProbeRules;
import com.ultikits.ultitools.config.ConfigEntryPresenceException;
import com.ultikits.ultitools.config.EntryPresence;
import com.ultikits.testfixtures.externalconfig.ProbeSettings;
import com.ultikits.testfixtures.externalconfig.ProbeTexts;
import com.ultikits.testfixtures.externalconfig.ReloadHookProbe;
import com.ultikits.testfixtures.externalconfig.SwitchedProbe;
import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.AbstractConfigEntity;
import com.ultikits.ultitools.abstracts.ConfigFileStubs;
import com.ultikits.ultitools.abstracts.ReloadReport;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.abstracts.command.BaseCommandExecutor;
import com.ultikits.ultitools.abstracts.command.CommandMessageTestSupport;
import com.ultikits.ultitools.abstracts.command.ConfigBoundCooldownState;
import com.ultikits.ultitools.api.ExternalPluginAdapter;
import com.ultikits.ultitools.api.UltiToolsAPI;
import com.ultikits.ultitools.command.engine.CommandTestSupport;
import com.ultikits.ultitools.commands.UltiToolsCommands;
import com.ultikits.ultitools.config.ConfigOwner;
import com.ultikits.ultitools.config.ConfigOwnerStubs;
import com.ultikits.ultitools.config.ConfigWriteRefusedException;
import com.ultikits.ultitools.config.convert.ConverterRegistry;
import com.ultikits.ultitools.config.document.AtomicConfigWriter;
import com.ultikits.ultitools.config.document.OperatorFileWriter;
import com.ultikits.ultitools.context.ConditionalRegistrationEvaluator;
import com.ultikits.ultitools.context.PluginCodeSource;
import com.ultikits.ultitools.context.SimpleContainer;
import com.ultikits.ultitools.exceptions.ConfigurationException;
import com.ultikits.ultitools.exceptions.PluginModuleException;
import com.ultikits.ultitools.interfaces.ConfigChangeListener;
import com.ultikits.ultitools.interfaces.DataStore;
import com.ultikits.ultitools.scheduling.Scheduler;
import com.ultikits.ultitools.scheduling.internal.FrameworkScheduling;
import com.ultikits.ultitools.testutil.LoggedLines;
import com.ultikits.ultitools.text.ConfigText;
import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.text.Messages;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.text.internal.ConfiguredLocaleResolver;
import com.ultikits.ultitools.text.internal.FrameworkMessages;
import com.ultikits.ultitools.text.internal.TextEngine;
import com.ultikits.ultitools.utils.ReflectionUtil;
import com.ultikits.ultitools.utils.MockBukkitHelper;
import com.ultikits.ultitools.utils.ResourceHashSidecar;
import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.logging.Filter;
import java.util.logging.Level;
import java.util.logging.Logger;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Server;
import org.bukkit.Sound;
import org.bukkit.block.BlockFace;
import org.bukkit.block.Block;
import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.event.block.BlockExpEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginDescriptionFile;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffectType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.objenesis.ObjenesisStd;

@ExtendWith(FrameworkMessagesExtension.class)
class ExternalTypedConfigTest {
    private static final String NAME = "ExternalConfigProbe";
    private static final String MAIN = ExternalConfigProbe.class.getName();
    @TempDir Path temporary;
    private final PluginManager manager = new PluginManager();
    private final ConfigManager configs = new ConfigManager();
    private final SimpleContainer parent = new SimpleContainer();
    private final CommandManager commands = mock(CommandManager.class);
    private final Logger frameworkLogger = mock(Logger.class);
    private final CommandMessageTestSupport commandMessages = new CommandMessageTestSupport("en");
    private final TextEngine engine = new TextEngine(
            new ConfiguredLocaleResolver(() -> "auto", () -> "en", frameworkLogger), frameworkLogger);
    private MockedStatic<UltiTools> tools;
    private MockedStatic<Bukkit> bukkit;
    private ServerMock schedulerServer;
    private Scheduler commandScheduler;
    private URLClassLoader loader;
    private JavaPlugin plugin;
    private Path folder;

    @BeforeEach
    void setUp() throws IOException {
        folder = temporary.resolve("plugins").resolve(NAME);
        parent.registerSingleton(TextEngine.class.getName(), engine);
        parent.registerSingleton(Messages.class.getName(), commandMessages.messages());
        var dependencies = mock(DependenceManagers.class);
        when(dependencies.getContext()).thenReturn(parent);
        var framework = mock(UltiTools.class);
        when(framework.getPluginManager()).thenReturn(manager);
        when(framework.reloadPluginsAndReport()).thenAnswer(call -> manager.reloadAllAndReport());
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

    @Test
    void fullReloadReschedulesBoundExternalTaskAtTheUpdatedPeriod() throws Exception {
        var server = startScheduler();
        loadProbe(List.of(BoundScheduleProbe.class));
        UltiToolsAPI.connect(plugin);
        var task = probeBean(BoundScheduleProbe.class);
        server.getScheduler().performTicks(21);
        assertThat(runs(task)).isEqualTo(1);
        Files.writeString(folder.resolve("settings.yml"), "bindingSeconds: 2\n");

        new UltiToolsCommands().reloadAll(mock(CommandSender.class));

        server.getScheduler().performTicks(19);
        assertThat(runs(task)).isEqualTo(1);
        server.getScheduler().performOneTick();
        assertThat(runs(task)).isEqualTo(2);
        server.getScheduler().performTicks(60);
        assertThat(runs(task)).isEqualTo(3);
        server.getScheduler().performOneTick();
        assertThat(runs(task)).isEqualTo(3);
    }

    @Test
    void apiReloadSwitchesAnExternalCommandListenerAndTaskTogether() throws Exception {
        var server = startScheduler();
        var framework = UltiTools.getInstance();
        when(framework.isEnabled()).thenReturn(true);
        var frameworkLoader = MockBukkit.createMockPlugin().getPluginLoader();
        when(framework.getPluginLoader()).thenReturn(frameworkLoader);
        when(framework.getServer()).thenReturn(server);
        when(framework.getListenerManager()).thenReturn(new ListenerManager());
        commandScheduler = manager.getTaskManager().schedulerFor(this, "framework command test");
        FrameworkScheduling.install(commandScheduler);
        loadProbe(List.of(SwitchedProbe.class, SwitchedProbe.Events.class, SwitchedProbe.Task.class));
        Files.createDirectories(folder);
        Files.writeString(folder.resolve("settings.yml"), "enabled: false\n");
        UltiToolsAPI.connect(plugin);
        var executor = (BaseCommandExecutor) probeBean(SwitchedProbe.class);
        var beans = List.of(executor, probeBean(SwitchedProbe.Events.class), probeBean(SwitchedProbe.Task.class));

        useSwitchedFeature(server, executor);
        for (Object bean : beans) { assertThat(runs(bean)).as(bean.getClass().getName()).isZero(); }

        Files.writeString(folder.resolve("settings.yml"), "enabled: true\n");
        assertThat(UltiToolsAPI.reload(plugin).isPartial()).isFalse();
        useSwitchedFeature(server, executor);
        for (Object bean : beans) { assertThat(runs(bean)).as(bean.getClass().getName()).isOne(); }

        Files.writeString(folder.resolve("settings.yml"), "enabled: false\n");
        assertThat(UltiToolsAPI.reload(plugin).isPartial()).isFalse();
        useSwitchedFeature(server, executor);
        for (Object bean : beans) { assertThat(runs(bean)).as(bean.getClass().getName()).isOne(); }

        UltiToolsAPI.disconnect(plugin);
        assertThat((Map<?, ?>) ReflectionUtil.getFieldValue(framework.getListenerManager(), "switches")).isEmpty();
    }

    /** Runs the command, fires the event and lets the task's one-tick delay pass, once each. */
    private static void useSwitchedFeature(ServerMock server, BaseCommandExecutor executor) throws Exception {
        CommandTestSupport.dispatch(executor, server.addPlayer(), null, "switchedprobe", new String[]{"go"});
        var event = new BlockExpEvent(mock(Block.class), 1);
        for (var entry : event.getHandlers().getRegisteredListeners()) { entry.callEvent(event); }
        server.getScheduler().performTicks(2);
    }

    @Test
    void apiReloadChangesCooldownForNewExternalCommandInvocations() throws Exception {
        var server = startScheduler();
        commandScheduler = manager.getTaskManager().schedulerFor(this, "framework command test");
        FrameworkScheduling.install(commandScheduler);
        loadProbe(List.of(BoundCooldownProbe.class));
        UltiToolsAPI.connect(plugin);
        var executor = (BaseCommandExecutor) probeBean(BoundCooldownProbe.class);
        var firstPlayer = server.addPlayer();
        for (int invocation = 0; invocation < 2; invocation++) {
            CommandTestSupport.dispatch(executor, firstPlayer, null, "boundprobe", new String[]{"go"});
        }
        assertThat(runs(executor)).isEqualTo(1);
        Files.writeString(folder.resolve("settings.yml"), "bindingSeconds: 0\n");

        assertThat(UltiToolsAPI.reload(plugin).isPartial()).isFalse();

        var newPlayer = server.addPlayer();
        for (int invocation = 0; invocation < 2; invocation++) {
            CommandTestSupport.dispatch(executor, newPlayer, null, "boundprobe", new String[]{"go"});
        }
        assertThat(runs(executor)).isEqualTo(3);
    }

    @Test
    void anExternalPluginReadsBindsAndReloadsDurations() throws Exception {
        var server = startScheduler();
        commandScheduler = manager.getTaskManager().schedulerFor(this, "framework command test");
        FrameworkScheduling.install(commandScheduler);
        loadProbe(List.of(DurationProbe.class, DurationProbe.Task.class, ProbeDurations.class));
        Files.createDirectories(folder);
        Path file = folder.resolve("durations.yml");
        String older = "# from an older version\r\ncooldown: 30\r\nevery: 1s\r\n";
        Files.writeString(file, older);
        UltiToolsAPI.connect(plugin);
        var executor = (BaseCommandExecutor) probeBean(DurationProbe.class);
        var task = probeBean(DurationProbe.Task.class);

        assertThat(Files.readString(file)).isEqualTo(older);
        assertThat(ConfigBoundCooldownState.seconds(executor)).containsValue(30);
        server.getScheduler().performTicks(41);
        assertThat(runs(task)).isEqualTo(3);

        Files.writeString(file, "cooldown: 2m\nevery: 1500ms\n");
        assertThat(UltiToolsAPI.reload(plugin).getPartialReasons()).singleElement().asString().contains("every", "1s500ms");
        assertThat(ConfigBoundCooldownState.seconds(executor)).containsValue(120);
        var player = server.addPlayer();
        for (int invocation = 0; invocation < 2; invocation++) {
            CommandTestSupport.dispatch(executor, player, null, "durationprobe", new String[]{"go"});
        }
        assertThat(runs(executor)).isEqualTo(1);

        UltiToolsAPI.disconnect(plugin);
        Files.writeString(file, "cooldown: 2m\nevery: 1500ms\n");
        assertThatThrownBy(() -> UltiToolsAPI.connect(plugin)).hasMessageContainingAll("ULTI-5004", "every", "value 1s500ms");

        String empty = "cooldown:\nevery:\n";
        Files.writeString(file, empty);
        clearInvocations(commands);
        UltiToolsAPI.connect(plugin);
        assertThat(ConfigBoundCooldownState.seconds((BaseCommandExecutor) probeBean(DurationProbe.class))).containsValue(300);
        var defaulted = probeBean(DurationProbe.Task.class);
        server.getScheduler().performTicks(101);
        assertThat(runs(defaulted)).isEqualTo(2);
        assertThat(Files.readString(file)).isEqualTo(empty);
    }

    @Test
    @SuppressWarnings("unchecked") // The fixture class is loaded by the plugin's own class loader.
    void anExternalPluginReadsSavesAndReloadsTextsOfItsOperator() throws Exception {
        loadProbe(List.of(ProbeTexts.class));
        Files.createDirectories(folder);
        Path file = folder.resolve("texts.yml");
        String text = "# mine\r\njoin: \"&eWelcome {player}\" # hi\r\nlines:\r\n- 7\r\n-\r\nseconds: 5\r\n";
        Files.writeString(file, text);
        UltiToolsAPI.connect(plugin);
        var config = (AbstractConfigEntity) probeBean(ProbeTexts.class);
        var join = config.getClass().getField("join");
        assertThat(join.get(config)).isEqualTo(ConfigText.of("&eWelcome {player}"));
        assertThat((List<Object>) config.getClass().getField("lines").get(config))
                .containsExactly(ConfigText.of("7"), ConfigText.of(""));

        config.changeAndSave("seconds", 6);
        assertThat(Files.readString(file)).isEqualTo(text.replace("seconds: 5", "seconds: 6"));
        Files.writeString(file, "join:\nlines: []\nseconds: 6\n");
        assertThat(UltiToolsAPI.reload(plugin).isPartial()).isFalse();
        assertThat(join.get(config)).isEqualTo(ConfigText.of(""));
    }

    @Test
    void outOfRangeScheduleBindingRollsBackConnectAndPreservesCompleteFiles() throws Exception {
        startScheduler();
        loadProbe(List.of(BoundScheduleProbe.class));
        UltiToolsAPI.connect(plugin);
        UltiToolsAPI.disconnect(plugin);
        clearInvocations(commands);

        Path settingsFile = folder.resolve("settings.yml");
        Path defaultsFile = folder.resolve("defaults.yml");
        String valid = Files.readString(settingsFile);
        byte[] invalid = valid.replace("bindingSeconds: 5", "bindingSeconds: 0").getBytes(StandardCharsets.UTF_8);
        byte[] sibling = Files.readAllBytes(defaultsFile);
        Files.write(settingsFile, invalid);

        assertAll(
                () -> assertThatThrownBy(() -> UltiToolsAPI.connect(plugin)).isInstanceOf(IllegalStateException.class)
                        .hasCauseInstanceOf(ConfigurationException.class)
                        .hasMessageContainingAll("ULTI-5004", NAME, "BoundScheduleProbe.tick", "bindingSeconds", "value 0",
                                "fix the value and connect again"),
                () -> assertThat(Files.readAllBytes(settingsFile)).isEqualTo(invalid),
                () -> assertThat(Files.readAllBytes(defaultsFile)).isEqualTo(sibling),
                () -> assertThat(manager.findScopeForDataFolder(plugin.getDataFolder())).isNull(),
                () -> assertThat(manager.getConnectedExternalScanPackages()).isEmpty(),
                () -> assertThat(UltiToolsAPI.isConnected(plugin)).isFalse());
        verify(commands, never()).registerAllExternal(any());

        Files.writeString(settingsFile, valid);
        UltiToolsAPI.connect(plugin);
        assertThat(UltiToolsAPI.isConnected(plugin)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void refusedScheduleBindingDoesNotPersistExternalDefaults(boolean invalidDeclaration) throws Exception {
        loadProbe(List.of(invalidDeclaration ? InvalidBoundScheduleProbe.class : BoundScheduleProbe.class));
        Files.createDirectories(folder);
        Path settings = folder.resolve("settings.yml");
        Path defaults = folder.resolve("defaults.yml");
        Files.writeString(settings, "# operator setting\r\nbindingSeconds: 0\r\n");
        byte[] before = MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(settings));

        assertThatThrownBy(() -> UltiToolsAPI.connect(plugin)).isInstanceOf(IllegalStateException.class)
                .hasCauseInstanceOf(invalidDeclaration ? PluginModuleException.class : ConfigurationException.class)
                .hasMessageContaining(invalidDeclaration ? "ULTI-5000" : "ULTI-5004");
        assertAll(
                () -> assertThat(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(settings)))
                        .isEqualTo(before),
                () -> assertThat(defaults).doesNotExist());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void refusedModuleDoesNotPersistDefaultsOrExtractConfiguration(boolean invalidDeclaration) throws Exception {
        Class<? extends UltiToolsPlugin> module = loadModuleProbe(invalidDeclaration, 0);
        Path settings = moduleConfigFolder().resolve("config/settings.yml");
        Files.createDirectories(settings.getParent());
        Files.writeString(settings, "# supplied by the operator\r\nsupplied: 2\r\n");
        byte[] before = sha256(settings);
        var logger = mock(Logger.class);
        bukkit.when(Bukkit::getLogger).thenReturn(logger);

        assertThat(manager.register(module)).isFalse();

        assertAll(
                () -> assertThat(LoggedLines.at(logger, Level.WARNING)).anySatisfy(line -> assertThat(line)
                        .contains(invalidDeclaration ? "ULTI-5000" : "ULTI-5004")),
                () -> assertThat(sha256(settings)).isEqualTo(before),
                () -> assertThat(moduleConfigFolder().resolve("config/default-only.yml")).doesNotExist(),
                () -> assertThat(moduleConfigFolder().resolve("config/bundled.yml")).doesNotExist(),
                () -> assertThat(moduleConfigFolder().resolve("config/unbound.yml")).doesNotExist());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void moduleConstructorReadsUnboundFile(boolean retry) throws Exception {
        startScheduler();
        var module = loadModuleProbe(false, retry ? 0 : 2, false, true);
        Path directory = moduleConfigFolder().resolve("config");
        assertThat(directory).doesNotExist();
        if (retry) {
            assertThat(manager.register(module)).isFalse();
            assertThat(directory.resolve("bundled.yml")).doesNotExist();
            Files.createDirectories(directory);
            Files.writeString(directory.resolve("bundled.yml"), "period: 2\nenabled: true\n");
        }

        assertThat(manager.register(module)).isTrue();
        var active = manager.getPluginList().getFirst();
        try {
            var type = loader.loadClass(ModuleConfigAdmissionProbe.ResourceReader.class.getName());
            assertThat(type.getField("value").get(active.getContext().getBean(type))).isEqualTo("unused: true\n");
        } finally {
            manager.unregister(active);
        }
    }

    @Test
    void refusedModuleKeepsConstructorEditForRetry() throws Exception {
        startScheduler();
        var module = loadModuleProbe(false, 0, false, true);
        var reader = loader.loadClass(ModuleConfigAdmissionProbe.ResourceReader.class.getName());
        Path directory = moduleConfigFolder().resolve("config");
        String edit = "unused: false\n";
        reader.getField("edit").set(null, edit);

        assertThat(manager.register(module)).isFalse();
        assertThat(Files.readString(directory.resolve("unbound.yml"))).isEqualTo(edit);
        assertThat(directory.resolve("bundled.yml")).doesNotExist();

        reader.getField("edit").set(null, null);
        Files.writeString(directory.resolve("bundled.yml"), "period: 2\nenabled: true\n");
        assertThat(manager.register(module)).isTrue();
        var active = manager.getPluginList().getFirst();
        try {
            assertThat(reader.getField("value").get(active.getContext().getBean(reader))).isEqualTo(edit);
        } finally {
            manager.unregister(active);
        }
    }

    @Test
    void partialBundledWriteDoesNotBlockRetry() throws Exception {
        startScheduler();
        var module = loadModuleProbe(false, 2, false, true);
        Path directory = moduleConfigFolder().resolve("config");
        Path file = directory.resolve("unbound.yml");
        try (var files = mockStatic(Files.class, call -> {
            if (call.getMethod().getName().equals("newOutputStream")
                    && directory.equals(call.<Path>getArgument(0).getParent())) {
                try (java.io.OutputStream output = (java.io.OutputStream) call.callRealMethod()) {
                    output.write('u');
                }
                throw new IOException("No space left on device");
            }
            return call.callRealMethod();
        })) {
            assertThat(manager.register(module)).isFalse();
        }
        assertThat(file).doesNotExist();
        assertThat(directory).isEmptyDirectory();

        assertThat(manager.register(module)).isTrue();
        try {
            assertThat(Files.readString(file)).isEqualTo("unused: true\n");
        } finally {
            manager.unregister(manager.getPluginList().getFirst());
        }
    }

    @Test
    void externalConstructorReadsSavedResource() throws Exception {
        var reader = ExternalConfigProbe.ResourceReader.class;
        loadProbe(List.of(reader));
        plugin.saveResource("config/unbound.yml", false);
        UltiToolsAPI.connect(plugin);
        var bean = probeBean(reader);
        assertThat(bean.getClass().getField("value").get(bean)).isEqualTo("external: true\n");
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void duplicateDottedSettingRefusesModuleRegistration(boolean nested) throws Exception {
        startScheduler();
        Class<? extends UltiToolsPlugin> module = loadModuleProbe(false, 2);
        Path settings = moduleConfigFolder().resolve("config/settings.yml");
        Files.createDirectories(settings.getParent());
        String original = "features.chat: false\nfeatures:\n  chat: " + nested + "\n";
        Files.writeString(settings, original);
        var logger = mock(Logger.class);
        bukkit.when(Bukkit::getLogger).thenReturn(logger);

        assertThat(manager.register(module)).isFalse();
        assertThat(manager.getPluginList()).isEmpty();
        assertThat(LoggedLines.at(logger, Level.WARNING)).anySatisfy(line -> assertThat(line)
                .contains("ULTI-5004", "config/settings.yml", "'features.chat'", "two forms")
                .doesNotContain("true", "false"));
        assertThat(Files.readString(settings)).isEqualTo(original);
    }

    @Test
    void previousPathOnDiskWinsOverTheBundledCurrentKey() throws Exception {
        startScheduler();
        Class<? extends UltiToolsPlugin> module = loadModuleProbe(false, 2);
        Path file = moduleConfigFolder().resolve("config/bundled.yml");
        Files.createDirectories(file.getParent());
        Files.writeString(file, "interval: 9\nenabled: true\n");
        assertThat(manager.register(module)).isTrue();
        var active = manager.getPluginList().getFirst();
        try {
            var type = loader.loadClass(ModuleConfigAdmissionProbe.Bundled.class.getName()).asSubclass(AbstractConfigEntity.class);
            assertThat(type.getField("period").getInt(active.getConfig(type))).isEqualTo(9);
            assertThat(Files.readString(file)).contains("interval: 9", "period: 9");
        } finally {
            manager.unregister(active);
        }
    }

    @Test
    void acceptedModulePersistsTheSameBytesAsDirectConstruction() throws Exception {
        startScheduler();
        Class<? extends UltiToolsPlugin> module = loadModuleProbe(false, 2);
        var framework = UltiTools.getInstance();
        var direct = module.getDeclaredConstructor().newInstance();
        Path directFolder = moduleConfigFolder();
        assertThat(directFolder.resolve("config/bundled.yml")).hasContent("period: 2\nenabled: true");
        assertThat(directFolder.resolve("config/unbound.yml")).hasContent("unused: true");
        configs.unregisterAll(direct);
        when(framework.getDataFolder()).thenReturn(temporary.resolve("accepted").toFile());

        assertThat(manager.register(module)).isTrue();

        try {
            var condition = loader.loadClass(ModuleConfigAdmissionProbe.ConditionalService.class.getName());
            assertThat(manager.getPluginList().getFirst().getContext().getBean(condition)).isNotNull();
            for (String file : List.of("settings.yml", "bundled.yml", "default-only.yml", "unbound.yml")) {
                assertThat(Files.readAllBytes(moduleConfigFolder().resolve("config").resolve(file)))
                        .isEqualTo(Files.readAllBytes(directFolder.resolve("config").resolve(file)));
            }
        } finally {
            manager.unregister(manager.getPluginList().getFirst());
        }
    }

    private static byte[] sha256(Path file) throws Exception {
        return MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void modulePostConstructSavesOnlyPublishAfterBindingValidation(boolean accepted) throws Exception {
        if (accepted) { startScheduler(); }
        Class<? extends UltiToolsPlugin> module = loadModuleProbe(false, accepted ? 2 : 0, true);
        Path settings = moduleConfigFolder().resolve("config/settings.yml");
        Files.createDirectories(settings.getParent());
        String original = "# supplied by the operator\r\nsupplied: 2\r\n";
        Files.writeString(settings, original);
        var warnings = new ArrayList<String>();
        var loggers = List.of(Logger.getLogger(ConfigManager.class.getName()),
                Logger.getLogger(OperatorFileWriter.class.getName()));
        var filters = loggers.stream().map(Logger::getFilter).toList();
        loggers.forEach(logger -> logger.setFilter(record -> {
            if (record.getLevel() == Level.WARNING) { warnings.add(record.getMessage()); }
            return true;
        }));
        try {
            assertThat(manager.register(module)).isEqualTo(accepted);
            if (!accepted) {
                assertThat(Files.readAllBytes(settings)).isEqualTo(original.getBytes(StandardCharsets.UTF_8));
                return;
            }
            var active = manager.getPluginList().getFirst();
            try {
                var type = loader.loadClass(ModuleConfigAdmissionProbe.Settings.class.getName())
                        .asSubclass(AbstractConfigEntity.class);
                assertAll(
                        () -> assertThat(Files.readString(settings)).contains("# supplied by the operator", "supplied: 3", "defaulted: 9"),
                        () -> assertThat(warnings).noneMatch(message -> message.contains("settings.yml")),
                        () -> assertThat(active.getConfig(type).isFileModifiedSinceSnapshot()).isFalse());
            } finally {
                manager.unregister(active);
            }
        } finally {
            for (int index = 0; index < loggers.size(); index++) {
                loggers.get(index).setFilter(filters.get(index));
            }
        }
    }

    private Class<? extends UltiToolsPlugin> loadDirectoryProbe(Map<String, String> resources) throws Exception {
        when(UltiTools.getInstance().getDataFolder()).thenReturn(temporary.toFile());
        tools.when(UltiTools::getPluginVersion).thenReturn(720);
        var module = DirectoryConfigProbe.class;
        var entries = new java.util.LinkedHashMap<String, String>();
        entries.put("plugin.yml", "name: DirectoryConfigProbe\nversion: 1.0.0\napi-version: 720\nmain: " + module.getName() + "\n");
        entries.putAll(resources);
        var url = jar("directory", List.of(module, ProbeLanguage.class), entries).toUri().toURL();
        loader = new ProbeLoader(url, url);
        return loader.loadClass(module.getName()).asSubclass(UltiToolsPlugin.class);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void directoryOverrideMustMatchScannedPath(boolean installed) throws Exception {
        startScheduler();
        var module = loadDirectoryProbe(Map.of(
                "config/lang/en.yml", "greeting: hello\n",
                "config/fr.yml", "greeting: bonjour\n"));
        module.getField("overridePath").set(null, "config");
        Path folder = temporary.resolve("pluginConfig/DirectoryConfigProbe/config");
        if (installed) {
            Files.createDirectories(folder);
        }
        assertThat(manager.register(module)).isFalse();
        assertThat(folder.resolve("fr.yml")).doesNotExist();
    }

    @Test
    void bundledDirectoryMatchesOverride() throws Exception {
        startScheduler();
        String path = "config/lang/en.yml";
        var module = loadDirectoryProbe(Map.of(path, "greeting: hello\n"));
        Path file = temporary.resolve("pluginConfig/DirectoryConfigProbe").resolve(path);
        assertThat(file.getParent()).doesNotExist();
        for (int start = 0; start < 2; start++) {
            assertThat(manager.register(module)).isTrue();
            var active = manager.getPluginList().getFirst();
            try {
                var language = loader.loadClass(ProbeLanguage.class.getName())
                        .asSubclass(AbstractConfigEntity.class);
                assertThat(language.getField("greeting").get(active.getConfig(path, language))).isEqualTo("hello");
                assertThat(file).isRegularFile();
            } finally {
                manager.unregister(active);
            }
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"config", "res"})
    void dottedJarDirectoryAllowsChildExtraction(String root) throws Exception {
        startScheduler();
        String directory = root + "/lang.d/";
        var resources = new java.util.LinkedHashMap<String, String>();
        resources.put("config/lang/en.yml", "greeting: default\n");
        resources.put(directory, "");
        resources.put(directory + "en.yml", "greeting: hello\n");
        var module = loadDirectoryProbe(resources);
        assertThat(manager.register(module)).isTrue();
        try {
            Path folder = temporary.resolve("pluginConfig/DirectoryConfigProbe").resolve(directory);
            assertThat(folder).isDirectory();
            assertThat(Files.readString(folder.resolve("en.yml"))).isEqualTo("greeting: hello\n");
        } finally {
            manager.unregister(manager.getPluginList().getFirst());
        }
    }

    private Path moduleConfigFolder() {
        return UltiTools.getInstance().getDataFolder().toPath().resolve("pluginConfig/ModuleConfigAdmissionProbe");
    }

    @Test
    void lateOperatorEditLeavesStartupSavesUnsavedWithoutChangingAdmission() throws Exception {
        startScheduler();
        Class<? extends UltiToolsPlugin> module = loadModuleProbe(false, 2, true);
        Path settings = moduleConfigFolder().resolve("config/settings.yml");
        Files.createDirectories(settings.getParent());
        Files.writeString(settings, "supplied: 2\r\n");
        byte[] operator = "# edited after validation\r\nsupplied: 4\r\n".getBytes(StandardCharsets.UTF_8);
        try (var writer = mockStatic(AtomicConfigWriter.class, CALLS_REAL_METHODS)) {
            writer.when(() -> AtomicConfigWriter.finishStartupMaintenance(eq(settings), anyString())).thenAnswer(call -> {
                if (Files.exists(moduleConfigFolder().resolve("config/unbound.yml"))) { Files.write(settings, operator); }
                return call.callRealMethod();
            });

            assertThat(manager.register(module)).isTrue();
            var active = manager.getPluginList().getFirst();
            try {
                var type = loader.loadClass(ModuleConfigAdmissionProbe.Settings.class.getName())
                        .asSubclass(AbstractConfigEntity.class);
                var entity = active.getConfig(type);
                assertAll(
                        () -> assertThat(Files.readAllBytes(settings)).isEqualTo(operator),
                        () -> assertThat(type.getField("defaulted").getInt(entity)).isEqualTo(9),
                        () -> assertThat(entity.isModifiedSinceSnapshot()).isTrue(),
                        () -> assertThat(entity.isFileModifiedSinceSnapshot()).isTrue());
            } finally {
                manager.unregister(active);
            }
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void commitMaintenanceFailureDoesNotUndoModuleAdmission(boolean failSidecar) throws Exception {
        startScheduler();
        Class<? extends UltiToolsPlugin> module = loadModuleProbe(false, 2);
        Path directory = moduleConfigFolder().resolve("config");
        Path settings = directory.resolve("settings.yml");
        byte[] original = "# supplied by the operator\r\nsupplied: 2\r\n".getBytes(StandardCharsets.UTF_8);
        Files.write(Files.createDirectories(directory).resolve("settings.yml"), original);
        Logger logger = Logger.getLogger(ConfigManager.class.getName());
        Filter previous = logger.getFilter();
        var warnings = new ArrayList<String>();
        logger.setFilter(record -> {
            if (record.getLevel() == Level.WARNING) { warnings.add(record.getMessage()); }
            return previous == null || previous.isLoggable(record);
        });
        try (var sidecar = mockStatic(ResourceHashSidecar.class, CALLS_REAL_METHODS);
             var writer = mockStatic(AtomicConfigWriter.class, CALLS_REAL_METHODS)) {
            var refusal = new SecurityException("Commit maintenance denied");
            if (failSidecar) {
                sidecar.when(() -> ResourceHashSidecar.recordAll(any(File.class), anyMap())).thenAnswer(call -> {
                    Map<String, String> hashes = call.getArgument(1);
                    if (hashes.containsKey("config/bundled.yml")) { throw refusal; }
                    return call.callRealMethod();
                });
            } else {
                writer.when(() -> AtomicConfigWriter.finishStartupMaintenance(eq(settings), anyString())).thenThrow(refusal);
            }

            assertThat(manager.register(module)).isTrue();
            try {
                assertAll(
                        () -> assertThat(Files.readString(settings)).contains("# supplied by the operator", "supplied: 2", "defaulted: 7"),
                        () -> assertThat(directory.resolve("bundled.yml")).hasContent("period: 2\nenabled: true"),
                        () -> assertThat(warnings).anySatisfy(line -> assertThat(line).contains("SecurityException",
                                failSidecar ? "resource hashes" : "configuration file maintenance")));
            } finally {
                manager.unregister(manager.getPluginList().getFirst());
            }
        } finally {
            logger.setFilter(previous);
        }
    }

    private Class<? extends UltiToolsPlugin> loadModuleProbe(boolean invalidDeclaration, int bundledPeriod) throws Exception {
        return loadModuleProbe(invalidDeclaration, bundledPeriod, false);
    }

    private Class<? extends UltiToolsPlugin> loadModuleProbe(boolean invalidDeclaration, int bundledPeriod, boolean saveAtStartup)
            throws Exception {
        return loadModuleProbe(invalidDeclaration, bundledPeriod, saveAtStartup, false);
    }

    private Class<? extends UltiToolsPlugin> loadModuleProbe(boolean invalidDeclaration, int bundledPeriod,
            boolean saveAtStartup, boolean readResource) throws Exception {
        var framework = UltiTools.getInstance();
        when(framework.getDataFolder()).thenReturn(temporary.resolve("module").toFile());
        tools.when(UltiTools::getPluginVersion).thenReturn(720);
        var module = ModuleConfigAdmissionProbe.class;
        var schedule = invalidDeclaration ? ModuleConfigAdmissionProbe.InvalidSchedule.class : ModuleConfigAdmissionProbe.Schedule.class;
        var classes = new ArrayList<Class<?>>(List.of(module, schedule, ModuleConfigAdmissionProbe.Settings.class,
                ModuleConfigAdmissionProbe.Bundled.class, ModuleConfigAdmissionProbe.DefaultOnly.class,
                ModuleConfigAdmissionProbe.ConditionalService.class));
        if (readResource) { classes.add(ModuleConfigAdmissionProbe.ResourceReader.class); }
        if (saveAtStartup) { classes.add(ModuleConfigAdmissionProbe.SaveDuringStartup.class); }
        var moduleJar = jar("module", classes, Map.of(
                "plugin.yml", "name: ModuleConfigAdmissionProbe\nversion: 1.0.0\napi-version: 720\nmain: " + module.getName() + "\n",
                "config/bundled.yml", "period: " + bundledPeriod + "\n",
                "config/unbound.yml", "unused: true\n"));
        loader = new ProbeLoader(moduleJar.toUri().toURL(), moduleJar.toUri().toURL());
        return loader.loadClass(module.getName()).asSubclass(UltiToolsPlugin.class);
    }

    @Test
    void disconnectRetiresTheExternalBoundTaskAfterReschedule() throws Exception {
        var server = startScheduler();
        loadProbe(List.of(BoundScheduleProbe.class));
        UltiToolsAPI.connect(plugin);
        var task = probeBean(BoundScheduleProbe.class);
        server.getScheduler().performOneTick();
        assertThat(runs(task)).isEqualTo(1);
        Files.writeString(folder.resolve("settings.yml"), "bindingSeconds: 2\n");
        assertThat(UltiToolsAPI.reload(plugin).isPartial()).isFalse();
        server.getScheduler().performTicks(40);
        assertThat(runs(task)).isEqualTo(2);

        UltiToolsAPI.disconnect(plugin);
        server.getScheduler().performTicks(200);

        assertThat(runs(task)).isEqualTo(2);
    }

    @Test
    void failedStartupWriteKeepsThePresenceOfKeysInTheExternalFile() throws Exception {
        loadProbe(List.of());
        UltiToolsAPI.connect(plugin);
        UltiToolsAPI.disconnect(plugin);
        clearInvocations(commands);
        Path file = folder.resolve("settings.yml");
        String content = "seconds: 7\n";
        Files.writeString(file, content);
        var filePermissions = Files.getPosixFilePermissions(file);
        var folderPermissions = Files.getPosixFilePermissions(folder);
        try {
            Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("r--------"));
            Files.setPosixFilePermissions(folder, PosixFilePermissions.fromString("r-x------"));
            UltiToolsAPI.connect(plugin);
        } finally {
            Files.setPosixFilePermissions(folder, folderPermissions);
            Files.setPosixFilePermissions(file, filePermissions);
        }

        var settings = settings(connectedAdapter());
        assertThat(Files.readString(file)).as("the startup write failed").isEqualTo(content);
        assertThat(seconds(settings)).isEqualTo(7);
        assertThat(settings.isPresentInFile("seconds")).isTrue();
        assertThat(settings.isPresentInFile("enabled")).isFalse();
    }

    private ServerMock startScheduler() {
        bukkit.close();
        MockBukkitHelper.ensureCleanState();
        schedulerServer = MockBukkit.mock();
        var host = MockBukkit.createMockPlugin();
        bukkit = mockStatic(Bukkit.class, CALLS_REAL_METHODS);
        ReflectionUtil.setFieldValue(manager, "taskManager", new TaskManager(host));
        return schedulerServer;
    }

    private Object probeBean(Class<?> type) throws ClassNotFoundException {
        return connectedAdapter().getContext().getBean(loader.loadClass(type.getName()));
    }

    private static int runs(Object bean) throws ReflectiveOperationException {
        return bean.getClass().getField("runs").getInt(bean);
    }

    @Test
    @SuppressWarnings("unchecked") // The fixture class is loaded by the plugin's own class loader.
    void connectedPluginCanPersistTwoEntriesFromAnEmptyMap() throws Exception {
        loadProbe(List.of(ProbeRules.class));
        UltiToolsAPI.connect(plugin);
        var config = (AbstractConfigEntity) probeBean(ProbeRules.class);
        var field = config.getClass().getField("rules");
        var rules = (Map<String, String>) field.get(config);
        assertThat(Files.readString(folder.resolve("rules.yml"))).contains("rules: {}");
        rules.put("first", "hello");
        config.saveOperatorMapEntry("rules", "first");
        rules.put("second", "world");
        config.saveOperatorMapEntry("rules", "second");
        assertThat(Files.readString(folder.resolve("rules.yml"))).contains("rules:\n  first: hello\n  second: world");

        assertThat(UltiToolsAPI.reload(plugin).isPartial()).isFalse();
        assertThat(field.get(config)).isEqualTo(Map.of("first", "hello", "second", "world"));
    }

    @Test
    void connectedPluginBindsRegistryValuesAndExplainsRemovedKeys() throws Exception {
        startScheduler();
        loadProbe(List.of(ProbeRegistrySettings.class));
        String text = "sound:\n  open: BLOCK_ANVIL_LAND\neffects: [slowness]\nface: south\ncount: 1\nmessages:\n  prefix: x\n";
        Path file = Files.writeString(Files.createDirectories(folder).resolve("registry.yml"), text);
        Logger logger = Logger.getLogger(AbstractConfigEntity.class.getName());
        Filter previous = logger.getFilter();
        var warnings = new ArrayList<String>();
        logger.setFilter(record -> {
            warnings.add(record.getMessage());
            return previous == null || previous.isLoggable(record);
        });
        try {
            UltiToolsAPI.connect(plugin);
        } finally {
            logger.setFilter(previous);
        }

        var config = probeBean(ProbeRegistrySettings.class);
        assertThat(config.getClass().getField("open").get(config)).isSameAs(Sound.BLOCK_ANVIL_LAND);
        assertThat(config.getClass().getField("effects").get(config)).isEqualTo(List.of(PotionEffectType.SLOWNESS));
        assertThat(config.getClass().getField("face").get(config)).isEqualTo(BlockFace.SOUTH);
        assertThat(warnings).singleElement().asString().contains(NAME, "file 'registry.yml', key 'messages.prefix'",
                "; removed, now: messages/<locale>.yml; left unchanged");
        assertThat(Files.readString(file)).isEqualTo(text);
    }

    @Test
    @SuppressWarnings("unchecked") // The fixture class is loaded by the plugin's own class loader.
    void connectedPluginChangesItsMapOnlyAfterTheFileWasWritten() throws Exception {
        loadProbe(List.of(ProbeRules.class));
        UltiToolsAPI.connect(plugin);
        var config = (AbstractConfigEntity) probeBean(ProbeRules.class);
        var field = config.getClass().getField("rules");

        config.putOperatorEntry("rules", "first", "hello");
        assertThat((Map<String, String>) field.get(config)).isEqualTo(Map.of("first", "hello"));

        Files.writeString(folder.resolve("rules.yml"), "rules: &shared\n  first: hello\nother: *shared\n");
        assertThatThrownBy(() -> config.putOperatorEntry("rules", "second", "world"))
                .isInstanceOf(ConfigWriteRefusedException.class);
        assertThat((Map<String, String>) field.get(config)).isEqualTo(Map.of("first", "hello"));
    }

    @Test
    void fullReloadUpdatesExternalConfigAndNotifiesListenerOnceAfterModules() throws Exception {
        loadProbe(List.of());
        UltiToolsAPI.connect(plugin);
        var settings = settings(connectedAdapter());
        var order = new ArrayList<String>();
        settings.addChangeListener(changed -> order.add("external"));
        seedReloadingModule(order);
        writeSettings(folder, 8);

        new UltiToolsCommands().reloadAll(mock(CommandSender.class));

        assertThat(seconds(settings)).isEqualTo(8);
        assertThat(order).containsExactly("module", "external");
    }

    @Test
    void externalBeanHooksRunOnReload() throws Exception {
        loadProbe(List.of(ReloadHookProbe.class));
        UltiToolsAPI.connect(plugin);
        var bean = probeBean(ReloadHookProbe.class);
        var calls = (List<?>) bean.getClass().getField("calls").get(bean);
        var settings = settings(connectedAdapter());
        assertThat(calls).as("the first load is not a change").isEmpty();
        writeSettings(folder, 8);

        assertThat(UltiToolsAPI.reload(plugin).isPartial()).isFalse();
        writeSettings(folder, 9);
        var sender = mock(CommandSender.class);
        new UltiToolsCommands().reloadPlugin(sender, NAME);
        settings.reload();

        assertThat(calls).asString().isEqualTo("[config 8, reload 8, config 9, reload 9, config 9]");
        assertThat(commandReplies(sender)).singleElement().asString().contains("the probe did not restart");
    }

    @Test
    void unsupportedReloadHookRefusesTheConnection() throws Exception {
        loadProbe(List.of(InvalidReloadHookProbe.class));

        assertThatThrownBy(() -> UltiToolsAPI.connect(plugin))
                .hasStackTraceContaining("@OnReload method 'restart' on " + InvalidReloadHookProbe.class.getName());
        assertThat(UltiToolsAPI.isConnected(plugin)).isFalse();
    }

    @Test
    void invalidExternalConfigIsNamedAndDoesNotStopOtherHosts() throws Exception {
        loadProbe(List.of());
        UltiToolsAPI.connect(plugin);
        var invalid = settings(connectedAdapter());
        var listener = mock(ConfigChangeListener.class);
        invalid.addChangeListener(listener);
        Path otherFolder = folder.resolveSibling("OtherConfigProbe");
        var other = instantiateProbe("OtherConfigProbe", otherFolder);
        UltiToolsAPI.connect(other);
        var adapters = ArgumentCaptor.forClass(ExternalPluginAdapter.class);
        verify(commands, times(2)).registerAllExternal(adapters.capture());
        var valid = configs.getAllConfigEntitiesForOwner(
                ConfigOwner.forExternal(adapters.getValue(), null, null)).get("settings.yml");
        var order = new ArrayList<String>();
        seedReloadingModule(order);
        writeSettings(folder, 0);
        writeSettings(otherFolder, 9);
        var sender = mock(CommandSender.class);

        new UltiToolsCommands().reloadAll(sender);

        assertThat(replies(sender)).anySatisfy(line -> assertThat(line)
                .contains("Failed to reload 1 of 2 external plugins", NAME));
        assertThat(replies(sender)).contains("All 1 modules reloaded.");
        assertThat(seconds(invalid)).isEqualTo(5);
        assertThat(seconds(valid)).isEqualTo(9);
        assertThat(order).containsExactly("module");
        verify(listener, never()).onConfigReload(any());
    }

    @Test
    void reloadSummaryKeepsDetailsWithTheirHeadingAndPreservesUnrelatedConsolePunctuation() throws Exception {
        loadProbe(List.of());
        UltiToolsAPI.connect(plugin);
        var module = mock(UltiToolsPlugin.class);
        when(module.getPluginName()).thenReturn("PartialModule");
        var partial = new ReloadReport();
        partial.partial("module reason");
        when(module.reloadWithReport()).thenReturn(partial);
        PluginListSeeding.add(manager, module);
        var sender = mock(CommandSender.class);
        var console = mock(ConsoleCommandSender.class);
        bukkit.when(Bukkit::getConsoleSender).thenReturn(console);
        var messages = commandMessages.messages();
        var externalSuccess = "External plugins reloaded:";
        doReturn(Component.text(externalSuccess)).when(messages)
                .render(Text.of(ManagerKeys.RELOAD_EXTERNAL_SUMMARY_ALL, Arg.number("total", 1)), Locale.ENGLISH);
        try (var catalogue = FrameworkMessages.overrideForTests(messages, Locale.ENGLISH)) {
            var command = new UltiToolsCommands();
            command.reloadAll(sender);
            command.reloadAll(console);

            assertAll(
                    () -> assertThat(replies(sender)).containsExactly("Reloaded 1 modules; 1 only partially:",
                            "Module PartialModule reloaded partially; not reloaded: module reason", externalSuccess),
                    () -> assertThat(replies(console)).containsExactly(
                            "Reloaded 1 modules; 1 only partially", externalSuccess));
        }
    }

    @Test
    void externalReloadApiMatchesNamedCommandAndRefusesWrongThreadOrDisconnectedPlugin() throws Exception {
        loadProbe(List.of());
        assertThatThrownBy(() -> UltiToolsAPI.reload(plugin)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("not connected");
        UltiToolsAPI.connect(plugin);
        var settings = settings(connectedAdapter());
        bukkit.when(Bukkit::getServer).thenReturn(mock(Server.class));
        bukkit.when(Bukkit::isPrimaryThread).thenReturn(true);
        writeSettings(folder, 7);

        assertThat(UltiToolsAPI.reload(plugin).isPartial()).isFalse();
        assertThat(seconds(settings)).isEqualTo(7);

        writeSettings(folder, 8);
        var sender = mock(CommandSender.class);
        ReloadReport refused;
        bukkit.when(Bukkit::isPrimaryThread).thenReturn(false);
        try {
            refused = UltiToolsAPI.reload(plugin);
            new UltiToolsCommands().reloadPlugin(sender, NAME);
        } finally {
            bukkit.when(Bukkit::isPrimaryThread).thenReturn(true);
        }
        assertThat(refused.getPartialReasons()).hasSize(1).first().asString().contains("off the server thread");
        assertThat(commandReplies(sender)).singleElement().asString().contains(refused.getPartialReasons().getFirst());
        assertThat(seconds(settings)).isEqualTo(7);
    }

    @Test
    void valueReplacedByItsDefaultIsNamedInTheReloadReport() throws Exception {
        loadProbe(List.of());
        UltiToolsAPI.connect(plugin);
        var settings = settings(connectedAdapter());
        Files.writeString(folder.resolve("settings.yml"), "seconds: soon\n");
        String problem = "File 'settings.yml', key 'seconds', declared as int: found text soon";

        ReloadReport report = UltiToolsAPI.reload(plugin);
        var sender = mock(CommandSender.class);
        new UltiToolsCommands().reloadPlugin(sender, NAME);
        var all = mock(CommandSender.class);
        new UltiToolsCommands().reloadAll(all);

        assertThat(seconds(settings)).isEqualTo(5);
        assertThat(report.getPartialReasons()).singleElement().asString().contains(problem)
                .doesNotContain("\n", "ULTI-");
        assertThat(commandReplies(sender)).singleElement().asString().contains("reloaded partially", problem);
        assertThat(replies(all)).anySatisfy(line -> assertThat(line).contains(NAME, problem));

        writeSettings(folder, 6);
        assertThat(UltiToolsAPI.reload(plugin).isPartial()).as("a corrected file leaves nothing to report").isFalse();
    }

    private static final String PREVIOUS = "costs:\n  apple: 5\n  pear: 7\n  plum: oops # keep\nmax: 3\ndebug: true\n";

    private AbstractConfigEntity renamed(boolean external) throws Exception {
        Files.createDirectories(folder);
        Files.writeString(folder.resolve("renames.yml"), PREVIOUS);
        if (external) {
            loadProbe(List.of(ProbeRenames.class));
            UltiToolsAPI.connect(plugin);
            return (AbstractConfigEntity) probeBean(ProbeRenames.class);
        }
        var module = mock(UltiToolsPlugin.class);
        when(module.getPluginName()).thenReturn("Renamed");
        when(module.getResourceFolderPath()).thenReturn(folder.toString());
        ConfigFileStubs.stubConfigFolder(module, folder.toFile());
        var entity = new ProbeRenames();
        entity.init(module);
        return entity;
    }

    private static void panel(AbstractConfigEntity entity, String key, int value) throws Exception {
        JsonObject patch = new JsonObject();
        patch.addProperty(key, value);
        var write = entity.preparePanelWrite(patch);
        write.commit();
        write.acknowledge();
    }

    private void assertPrices(AbstractConfigEntity entity, Map<String, Integer> expected) throws Exception {
        assertThat(Files.readString(folder.resolve("renames.yml"))).contains("  plum: oops # keep\n");
        entity.reload();
        assertThat(entity.getClass().getField("prices").get(entity)).isEqualTo(expected);
    }

    @ParameterizedTest @ValueSource(booleans = {false, true})
    void putKeepsPreviousEntries(boolean external) throws Exception {
        var entity = renamed(external);
        entity.putOperatorEntry("prices", "fig", 9);
        assertPrices(entity, Map.of("apple", 5, "pear", 7, "fig", 9));
    }

    @ParameterizedTest @ValueSource(booleans = {false, true})
    void panelKeepsPreviousEntries(boolean external) throws Exception {
        var entity = renamed(external);
        panel(entity, "prices.apple", 6);
        assertPrices(entity, Map.of("apple", 6, "pear", 7));
    }

    @ParameterizedTest @ValueSource(booleans = {false, true})
    void removeUsesPreviousEntries(boolean external) throws Exception {
        var entity = renamed(external);
        entity.removeOperatorEntry("prices", "apple");
        assertPrices(entity, Map.of("pear", 7));
    }

    @ParameterizedTest @ValueSource(booleans = {false, true})
    void presenceChecksPreviousEntries(boolean external) throws Exception {
        var entity = renamed(external);
        assertThatThrownBy(() -> entity.putOperatorEntry("prices", "apple", 9, EntryPresence.MUST_BE_ABSENT))
                .isInstanceOf(ConfigEntryPresenceException.class);
        entity.putOperatorEntry("prices", "apple", 8, EntryPresence.MUST_BE_PRESENT);
        assertPrices(entity, Map.of("apple", 8, "pear", 7));
    }

    @ParameterizedTest @ValueSource(booleans = {false, true})
    @SuppressWarnings("unchecked") // The fixture can belong to the external plugin's class loader.
    void saveAfterReloadUsesPreviousEntries(boolean external) throws Exception {
        var entity = renamed(external);
        Files.writeString(folder.resolve("renames.yml"), PREVIOUS);
        entity.reload();
        var type = entity.getClass();
        type.getField("limit").setInt(entity, 44);
        ((Map<String, Integer>) type.getField("prices").get(entity)).put("apple", 8);
        entity.save();
        assertThat(Files.readString(folder.resolve("renames.yml"))).contains("max: 44", "  apple: 8");
        assertPrices(entity, Map.of("apple", 8, "pear", 7));
        assertThat(type.getField("limit").getInt(entity)).isEqualTo(44);
    }

    @ParameterizedTest @ValueSource(booleans = {false, true})
    void panelPreservesScalarWhenWritingSibling(boolean external) throws Exception {
        var entity = renamed(external);
        panel(entity, "debug.amount", 8);
        entity.reload();
        assertThat(entity.getClass().getField("enabled").getBoolean(entity)).isTrue();
        assertThat(entity.getClass().getField("amount").getInt(entity)).isEqualTo(8);
    }

    @ParameterizedTest @ValueSource(booleans = {false, true})
    void commandExpandsPreviousScalar(boolean external) throws Exception {
        var entity = renamed(external);
        entity.changeAndSave("debug.enabled", false);
        entity.reload();
        assertThat(Files.readString(folder.resolve("renames.yml"))).contains("debug:\n  enabled: false");
    }

    @Test
    void previousPathsEnableTheFirstScanEvenWhenWritingIsRefused() throws Exception {
        Files.createDirectories(folder);
        String yaml = "active: &flag true\nseconds: 3\nbindingSeconds: 5\nendpoint: urn:default\n";
        Files.writeString(folder.resolve("settings.yml"), yaml);
        Files.writeString(folder.resolve("records.yml"), "warps:\n  shop:\n    price: 8\n");
        loadProbe(List.of(ProbeRecords.class, ProbeRecords.Warp.class));
        UltiToolsAPI.connect(plugin);
        var adapter = connectedAdapter();
        assertThat(adapter.getContext().getBean(loader.loadClass(ConditionalBean.class.getName()))).isNotNull();
        assertThat(settings(adapter).isPresentInFile("enabled")).isTrue();
        assertThat(Files.readString(folder.resolve("settings.yml"))).isEqualTo(yaml);
        var type = loader.loadClass(ProbeRecords.class.getName()).asSubclass(AbstractConfigEntity.class);
        assertThat(type.getField("warps").get(adapter.getContext().getBean(type))).hasToString("{shop=Warp[cost=8, permission=null]}");
    }

    @Test
    void recordsInAnExternalPluginsConfigurationAreReadAndReported() throws Exception {
        Files.createDirectories(folder);
        Files.writeString(folder.resolve("records.yml"), "warps:\n  shop:\n    cost: 5\n");
        loadProbe(List.of(ProbeRecords.class, ProbeRecords.Warp.class));
        UltiToolsAPI.connect(plugin);
        var type = loader.loadClass(ProbeRecords.class.getName()).asSubclass(AbstractConfigEntity.class);
        var settings = connectedAdapter().getContext().getBean(type);
        var warps = type.getField("warps");
        assertThat(warps.get(settings)).as("an absent @Nullable component").hasToString("{shop=Warp[cost=5, permission=null]}");

        Files.writeString(folder.resolve("records.yml"), "warps:\n  shop:\n    cost: 2.5\n  mine:\n    cost: 1\n");
        assertThat(UltiToolsAPI.reload(plugin).getPartialReasons()).singleElement().asString()
                .contains("File 'records.yml', key 'warps.shop.cost', declared as int: found Double 2.5",
                        "the whole entry 'warps.shop' is left out");
        assertThat(warps.get(settings)).hasToString("{mine=Warp[cost=1, permission=null]}");
    }

    @Test
    void reloadAfterDisconnectThrowsNotConnected() throws Exception {
        loadProbe(List.of());
        UltiToolsAPI.connect(plugin);
        assertThat(UltiToolsAPI.reload(plugin).isPartial()).isFalse();
        UltiToolsAPI.disconnect(plugin);

        assertThatThrownBy(() -> UltiToolsAPI.reload(plugin)).isInstanceOf(IllegalStateException.class)
                .hasMessageContainingAll(NAME, "not connected");
    }

    @Test
    void namedExternalReloadFailureRepliesOnceWithCanonicalNameAndCause() throws Exception {
        loadProbe(List.of());
        UltiToolsAPI.connect(plugin);
        var settings = settings(connectedAdapter());
        writeSettings(folder, 0);
        var sender = mock(CommandSender.class);

        new UltiToolsCommands().reloadPlugin(sender, "externalconfigprobe");

        assertThat(commandReplies(sender)).singleElement().asString().contains(
                "External plugin " + NAME + " failed to reload:", "settings.yml", "seconds", "out of range");
        assertThat(seconds(settings)).isEqualTo(5);
    }

    @Test
    void reloadAndReplyAnswersThePluginsOwnReloadCommand() throws Exception {
        loadProbe(List.of());
        var sender = mock(CommandSender.class);
        assertThatThrownBy(() -> UltiToolsAPI.reloadAndReply(plugin, sender)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("not connected");
        verifyNoInteractions(sender);
        UltiToolsAPI.connect(plugin);
        var settings = settings(connectedAdapter());

        writeSettings(folder, 9);
        UltiToolsAPI.reloadAndReply(plugin, sender);
        writeSettings(folder, 0);
        UltiToolsAPI.reloadAndReply(plugin, sender);

        assertThat(seconds(settings)).isEqualTo(9);
        assertThat(commandReplies(sender)).satisfiesExactly(
                done -> assertThat(done).isEqualTo("External plugin " + NAME + " has been reloaded"),
                failed -> assertThat(failed).contains("External plugin " + NAME + " failed to reload:", "out of range"));
    }

    @Test
    void namedReloadIsCaseInsensitiveAndCompletionListsOnlyConnectedExternalPlugins() throws Exception {
        loadProbe(List.of());
        var command = new UltiToolsCommands();
        var sender = mock(CommandSender.class);
        when(sender.isOp()).thenReturn(true);
        assertThat(completions(command, sender)).doesNotContain(NAME);
        UltiToolsAPI.connect(plugin);
        var settings = settings(connectedAdapter());
        writeSettings(folder, 9);

        command.reloadPlugin(sender, "externalconfigprobe");

        assertAll(
                () -> assertThat(seconds(settings)).isEqualTo(9),
                () -> assertThat(commandReplies(sender)).singleElement().asString().contains(NAME, "reloaded"),
                () -> assertThat(completions(command, sender)).contains(NAME));
        UltiToolsAPI.disconnect(plugin);
        assertThat(completions(command, sender)).doesNotContain(NAME);
    }

    @Test
    void fullReloadRefreshesExternalMessageOverridesAndThenTheirConfigComments() throws Exception {
        loadProbe(List.of());
        UltiToolsAPI.connect(plugin);
        Path settings = folder.resolve("settings.yml");
        assertThat(Files.readString(settings)).contains("# Probe endpoint documentation");
        Files.writeString(Files.createDirectories(folder.resolve("messages")).resolve("en.yml"),
                "config:\n  endpoint: Operator override\n");

        new UltiToolsCommands().reloadAll(mock(CommandSender.class));

        assertThat(Files.readString(settings)).contains("# Operator override")
                .doesNotContain("# Probe endpoint documentation");
    }

    private void seedReloadingModule(List<String> order) {
        var module = mock(UltiToolsPlugin.class);
        when(module.getPluginName()).thenReturn("ReloadingModule");
        when(module.reloadWithReport()).thenAnswer(call -> {
            order.add("module");
            return new ReloadReport();
        });
        PluginListSeeding.add(manager, module);
    }

    private static void writeSettings(Path directory, int seconds) throws IOException {
        Files.writeString(directory.resolve("settings.yml"), "seconds: " + seconds + "\n");
    }

    private static int seconds(AbstractConfigEntity entity) throws ReflectiveOperationException {
        return entity.getClass().getField("seconds").getInt(entity);
    }

    private static List<String> replies(CommandSender sender) {
        var messages = ArgumentCaptor.forClass(String.class);
        verify(sender, atLeastOnce()).sendMessage(messages.capture());
        return messages.getAllValues();
    }

    private static List<String> commandReplies(CommandSender sender) {
        var messages = ArgumentCaptor.forClass(Component.class);
        verify(sender, atLeastOnce()).sendMessage(messages.capture());
        return messages.getAllValues().stream().map(CommandMessageTestSupport::plain).toList();
    }

    private static List<String> completions(UltiToolsCommands command, CommandSender sender) {
        return CommandTestSupport.suggest(command, sender, null, "ul", new String[]{"reload", "External"});
    }

    @AfterEach
    void tearDown() throws IOException {
        try (var activeTools = tools; var activeBukkit = bukkit; var activeEngine = engine; var activeLoader = loader) {
            try {
                UltiToolsAPI.disconnectAll();
            } finally {
                parent.close();
                commandMessages.close();
            }
        } finally {
            if (commandScheduler != null) {
                FrameworkScheduling.uninstall(commandScheduler);
                manager.getTaskManager().cancelAll(this);
            }
            if (schedulerServer != null) {
                MockBukkitHelper.safeUnmock();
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
    void lateOperatorFileBlocksPublicationWithoutChangingStartupAdmission() throws Exception {
        loadProbe(List.of(LateSettingsFile.class));
        Logger logger = Logger.getLogger(ConfigManager.class.getName());
        Filter previous = logger.getFilter();
        var warnings = new ArrayList<String>();
        logger.setFilter(record -> {
            if (record.getLevel() == Level.WARNING) {
                warnings.add(record.getMessage());
            }
            return previous == null || previous.isLoggable(record);
        });
        try {
            UltiToolsAPI.connect(plugin);
            assertAll(
                    () -> assertThat(connectedAdapter().getContext()
                            .getBean(loader.loadClass(ConditionalBean.class.getName()))).isNotNull(),
                    () -> assertThat(Files.readAllBytes(folder.resolve("settings.yml")))
                            .isEqualTo(LateSettingsFile.CONTENTS.getBytes(StandardCharsets.UTF_8)),
                    () -> assertThat(warnings).anySatisfy(line -> assertThat(line).contains("settings.yml",
                            "was not written to disk", "uses the prepared configuration", "restart")));
        } finally {
            logger.setFilter(previous);
        }
    }

    @Test
    void conditionDoesNotSeeDefaultsTheWriteGateRefuses() throws Exception {
        loadProbe(List.of());
        String anchored = "seconds: &operator 5\r\n";
        Path settings = Files.writeString(Files.createDirectories(folder).resolve("settings.yml"), anchored);

        UltiToolsAPI.connect(plugin);

        var adapter = connectedAdapter();
        assertThat(adapter.getContext().getBean(loader.loadClass(ConditionalBean.class.getName()))).isNull();
        assertThat(Files.readString(settings)).isEqualTo(anchored);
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
    void missingNestedDirectoryAtConnectHasNoDefaultEntry() throws Exception {
        loadProbe(List.of(ProbeLanguage.class));
        UltiToolsAPI.connect(plugin);
        var type = loader.loadClass(ProbeLanguage.class.getName()).asSubclass(AbstractConfigEntity.class);
        assertThat(folder.resolve("config/lang")).doesNotExist();
        assertThat(configs.getConfigEntitiesForOwner(owner(connectedAdapter()), type)).isEmpty();
    }

    @Test
    void directoryConfigurationFollowsItsFilesOnReload() throws Exception {
        loadProbe(List.of(ProbeEndpoints.class));
        Path directory = Files.createDirectories(folder.resolve("endpoints"));
        Path first = Files.createFile(directory.resolve("first.yml"));
        UltiToolsAPI.connect(plugin);
        var host = owner(connectedAdapter());
        var type = loader.loadClass(ProbeEndpoints.class.getName()).asSubclass(AbstractConfigEntity.class);
        String reason = "removed files that are no longer in use: endpoints/first.yml";

        Files.delete(first);
        Path added = Files.createFile(directory.resolve("second.yml"));
        assertThat(UltiToolsAPI.reload(plugin).getPartialReasons()).containsExactly(reason);
        assertThat(configs.getConfigEntitiesForOwner(host, type)).extracting(AbstractConfigEntity::getConfigFilePath)
                .containsExactly("endpoints/second.yml");
        assertThat(Files.readString(added)).contains("# Probe endpoint documentation").doesNotContain("{config.endpoint}");

        Files.createFile(first);
        assertThat(UltiToolsAPI.reload(plugin).isPartial()).isFalse();
        Files.delete(first);
        var sender = mock(CommandSender.class);
        new UltiToolsCommands().reloadPlugin(sender, NAME);
        assertThat(commandReplies(sender)).singleElement().asString().contains("reloaded partially", reason);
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
                "config/unbound.yml", "external: true\n",
                "defaults.yml", "name: packaged resource\n"));
        var foreignJar = jar("foreign", List.of(ForeignConfig.class, ForeignConverter.class), Map.of());
        loader = new ProbeLoader(pluginJar.toUri().toURL(), foreignJar.toUri().toURL());
        plugin = instantiateProbe(NAME, folder);
        var bukkitPlugins = mock(org.bukkit.plugin.PluginManager.class);
        when(bukkitPlugins.getPlugins()).thenReturn(new Plugin[]{plugin});
        bukkit.when(Bukkit::getPluginManager).thenReturn(bukkitPlugins);
    }

    private JavaPlugin instantiateProbe(String name, Path directory) throws ClassNotFoundException {
        var instance = new ObjenesisStd().newInstance(loader.loadClass(MAIN).asSubclass(JavaPlugin.class));
        var description = new PluginDescriptionFile(name, "1.0.0", MAIN);
        instance.init(mock(Server.class), description, directory.toFile(), temporary.resolve("plugin.jar").toFile(), loader,
                description, Logger.getAnonymousLogger());
        return instance;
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

        /** As on a server: neither Paper nor the framework ships the JetBrains annotations a plugin compiles against. */
        @Override
        public URL getResource(String name) {
            return name.startsWith("org/jetbrains/annotations/") ? null : super.getResource(name);
        }

        @Override
        protected synchronized Class<?> loadClass(String type, boolean resolve) throws ClassNotFoundException {
            if (type.startsWith("org.jetbrains.annotations.")) { throw new ClassNotFoundException(type); }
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
