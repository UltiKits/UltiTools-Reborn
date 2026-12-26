package com.ultikits.ultitools;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.times;

import java.io.ByteArrayInputStream;
import java.lang.reflect.Field;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.logging.StreamHandler;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.MockedStatic;

import com.google.gson.JsonArray;
import com.ultikits.ultitools.bootstrap.ModuleClassPath;
import com.ultikits.ultitools.exceptions.PluginModuleException;
import com.ultikits.ultitools.handler.ConsoleMirror;
import com.ultikits.ultitools.handler.ServerLogRedaction;
import com.ultikits.ultitools.manager.EarlyLogCapture;
import com.ultikits.ultitools.manager.LogStreamManager;
import com.ultikits.ultitools.manager.PluginManager;
import com.ultikits.ultitools.utils.CloudTestAccess;
import com.ultikits.ultitools.utils.TestHelper;
import com.ultikits.ultitools.websocket.SensitiveCommandRegistry;

/**
 * #571 item 6a: when {@code UltiTools#onLoad()} throws after it has attached the start-up log
 * capture, nothing else releases it ({@code onEnable} schedules the release), so it stayed on the
 * {@code java.util.logging} root logger, holding records and the plugin class loader, until the
 * next log line after its five-minute limit. A failing {@code onLoad} now detaches the capture and
 * removes the console mirror before the exception leaves it.
 */
@DisplayName("A failing onLoad releases the start-up log capture (#571)")
@ExtendWith(TestHelper.UltiToolsStateExtension.class)
class UltiToolsOnLoadFailureTest {

    @TempDir
    Path state;

    private MockedStatic<UltiTools> instanceMock;
    private MockedStatic<ConsoleMirror> mirrorMock;
    private MockedStatic<ModuleClassPath> classPathMock;
    private Object previousInstance;

    @BeforeEach
    void setUp() throws Exception {
        previousInstance = instanceField().get(null);
        classPathMock = mockStatic(ModuleClassPath.class);
        CloudTestAccess.useTemporaryCredentials(state);
    }

    @AfterEach
    void tearDown() throws Exception {
        EarlyLogCapture.release();
        LogStreamManager.reset();
        ServerLogRedaction.uninstall();
        classPathMock.close();
        if (mirrorMock != null) {
            mirrorMock.close();
        }
        if (instanceMock != null) {
            instanceMock.close();
        }
        instanceField().set(null, previousInstance);
        CloudTestAccess.reset();
    }

    @SuppressWarnings("PMD.AvoidAccessibilityAlteration") // restores the framework singleton the test replaced
    private static Field instanceField() throws NoSuchFieldException {
        Field field = UltiTools.class.getDeclaredField("ultiTools");
        field.setAccessible(true);
        return field;
    }

    private static boolean captureAttached() {
        return Arrays.stream(Logger.getLogger("").getHandlers()).anyMatch(h -> h instanceof EarlyLogCapture);
    }

    @Test
    @DisplayName("an unparsable server JAR location: the exception propagates, the capture and the mirror are gone")
    void failingOnLoadReleasesTheCapture() throws Exception {
        UltiTools plugin = mock(UltiTools.class);
        lenient().when(plugin.getConfig()).thenReturn(new YamlConfiguration());
        lenient().when(plugin.getSensitiveCommandRegistry()).thenReturn(new SensitiveCommandRegistry());
        lenient().when(plugin.getLogger()).thenReturn(Logger.getLogger("UltiToolsOnLoadFailureTest"));
        // A space is legal in a URL but not in a URI, so toURI() throws URISyntaxException.
        classPathMock.when(() -> ModuleClassPath.serverJarOf(org.mockito.ArgumentMatchers.any())).thenReturn(new URL("file:/server dir/paper.jar"));
        doCallRealMethod().when(plugin).onLoad();
        instanceMock = mockStatic(UltiTools.class);
        instanceMock.when(UltiTools::getInstance).thenReturn(plugin);
        mirrorMock = mockStatic(ConsoleMirror.class);
        mirrorMock.when(ConsoleMirror::install).thenReturn(true);
        var handlersBeforeLoad = Logger.getLogger("").getHandlers();

        assertThatThrownBy(plugin::onLoad).isInstanceOf(PluginModuleException.class);

        assertThat(captureAttached()).as("the start-up capture is detached from the root logger").isFalse();
        assertThat(Logger.getLogger("").getHandlers()).containsExactly(handlersBeforeLoad);
        mirrorMock.verify(ConsoleMirror::uninstall);
        assertThat(ServerLogRedaction.isInstalled()).as("the server log redaction is removed").isFalse();
    }

    @Test
    @DisplayName("control: a successful onLoad keeps the capture attached for onEnable")
    void successfulOnLoadKeepsTheCapture() throws Exception {
        UltiTools plugin = mock(UltiTools.class);
        lenient().when(plugin.getConfig()).thenReturn(new YamlConfiguration());
        lenient().when(plugin.getSensitiveCommandRegistry()).thenReturn(new SensitiveCommandRegistry());
        lenient().when(plugin.getLogger()).thenReturn(Logger.getLogger("UltiToolsOnLoadFailureTest"));
        classPathMock.when(() -> ModuleClassPath.serverJarOf(org.mockito.ArgumentMatchers.any())).thenReturn(new URL("file:/server/paper.jar"));
        doCallRealMethod().when(plugin).onLoad();
        instanceMock = mockStatic(UltiTools.class);
        instanceMock.when(UltiTools::getInstance).thenReturn(plugin);
        mirrorMock = mockStatic(ConsoleMirror.class);
        mirrorMock.when(ConsoleMirror::install).thenReturn(true);

        plugin.onLoad();

        assertThat(captureAttached()).isTrue();
        assertThat(ServerLogRedaction.isInstalled()).isTrue();
        mirrorMock.verify(ConsoleMirror::uninstall, org.mockito.Mockito.never());
    }

    /** Another program can create the file between the check and the copy; its settings are then the ones in use. */
    @ParameterizedTest
    @CsvSource({"true", "false"})
    @SuppressWarnings("PMD.AvoidAccessibilityAlteration")
    void aConfigCreatedByAnotherProgramMeanwhileIsNotReportedAsMissing(boolean createdMeanwhile) throws Exception {
        Path folder = state.resolve("UltiTools");
        Path file = folder.resolve("config.yml");
        if (!createdMeanwhile) {
            // Also a FileAlreadyExistsException, from the folder: here nothing was created.
            Files.createSymbolicLink(folder, state.resolve("unmounted"));
        }
        UltiTools plugin = mock(UltiTools.class);
        lenient().when(plugin.getConfig()).thenReturn(new YamlConfiguration());
        lenient().when(plugin.getLogger()).thenReturn(Logger.getLogger("UltiToolsOnLoadFailureTest"));
        lenient().when(plugin.getDataFolder()).thenReturn(folder.toFile());
        doAnswer(call -> {
            if (createdMeanwhile) {
                Files.createDirectories(folder);
                Files.writeString(file, "language: en\n");
            }
            return new ByteArrayInputStream("language: auto\n".getBytes(StandardCharsets.UTF_8));
        }).when(plugin).getResource("config.yml");
        doCallRealMethod().when(plugin).onLoad();
        mirrorMock = mockStatic(ConsoleMirror.class);

        plugin.onLoad();

        Field reason = UltiTools.class.getDeclaredField("configNotCreated");
        reason.setAccessible(true);
        if (createdMeanwhile) {
            assertThat(reason.get(plugin)).isNull();
            assertThat(file).hasContent("language: en");
        } else {
            assertThat(reason.get(plugin)).isInstanceOf(FileAlreadyExistsException.class);
        }
    }

    @ParameterizedTest
    @CsvSource({"true, true", "false, true", "true, false", "false, false"})
    void earlyJulErrorsRespectReportingRatherThanTheLogsSwitch(boolean logs, boolean reporting) {
        CloudTestAccess.storeLinkedCredential("Probe", "01JTESTSERVER0000000000000");
        UltiTools plugin = mock(UltiTools.class);
        var config = new YamlConfiguration();
        config.set("ultipanel.capabilities.logs", logs);
        config.set("ultipanel.logging.error-reporting.enabled", reporting);
        var logger = Logger.getLogger("plugin.StartupReportProbe");
        lenient().when(plugin.getConfig()).thenReturn(config);
        lenient().when(plugin.getLogger()).thenReturn(logger);
        lenient().when(plugin.getErrorReportCollector()).thenCallRealMethod();
        doCallRealMethod().when(plugin).onLoad();
        instanceMock = mockStatic(UltiTools.class);
        instanceMock.when(UltiTools::getInstance).thenReturn(plugin);
        mirrorMock = mockStatic(ConsoleMirror.class);

        plugin.onLoad();
        mirrorMock.verify(ConsoleMirror::install, times(logs || reporting ? 1 : 0));
        assertThat(captureAttached()).isEqualTo(logs);
        logger.log(Level.SEVERE, "test startup error", new IllegalStateException("startup probe"));

        var collector = plugin.getErrorReportCollector();
        JsonArray reports = collector == null ? new JsonArray() : collector.drainErrors(10);
        assertThat(reports).hasSize(reporting ? 1 : 0);
        if (reporting) {
            assertThat(reports.get(0).getAsJsonObject().get("message").getAsString()).isEqualTo("startup probe");
        }
    }

    @ParameterizedTest
    @CsvSource({
            "max-errors-per-batch, 10",
            "dedup-window-seconds, 300",
            "sample-after-count, 10",
            "sample-rate, 0.1"
    })
    @SuppressWarnings("PMD.AvoidAccessibilityAlteration")
    void reloadWarnsAboutTextInNumericErrorSettings(String setting, String fallback) throws Exception {
        var file = state.resolve("config.yml").toFile();
        var config = new YamlConfiguration();
        var records = new ArrayList<LogRecord>();
        var logger = Logger.getAnonymousLogger();
        logger.setUseParentHandlers(false);
        logger.addHandler(new StreamHandler() {
            @Override public void publish(LogRecord record) { records.add(record); }
        });
        var plugin = mock(UltiTools.class);
        lenient().when(plugin.getConfig()).thenReturn(config);
        lenient().when(plugin.getLogger()).thenReturn(logger);
        doCallRealMethod().when(plugin).onLoad();
        doCallRealMethod().when(plugin).reloadPluginsAndReport();
        doAnswer(call -> {
            config.load(file);
            return null;
        }).when(plugin).reloadConfig();
        var modules = UltiTools.class.getDeclaredField("pluginManager");
        modules.setAccessible(true);
        modules.set(plugin, mock(PluginManager.class));
        mirrorMock = mockStatic(ConsoleMirror.class);
        plugin.onLoad();

        String key = "ultipanel.logging.error-reporting." + setting;
        var edited = new YamlConfiguration();
        edited.set(key, "not-a-number");
        edited.save(file);
        plugin.reloadPluginsAndReport();

        assertThat(config.get(key)).isEqualTo("not-a-number");
        assertThat(records).filteredOn(record -> record.getMessage().contains(key)).singleElement().satisfies(record -> {
            assertThat(record.getLevel()).isEqualTo(Level.WARNING);
            assertThat(record.getThrown()).isNull();
            assertThat(record.getMessage()).contains(key + "=not-a-number", "using " + fallback);
        });
    }

    @Test
    @SuppressWarnings("PMD.AvoidAccessibilityAlteration")
    void reloadAppliesTheServerLogRedactionSwitch() throws Exception {
        var config = new YamlConfiguration();
        config.set("logging.redact-sensitive-commands", false);
        var plugin = mock(UltiTools.class);
        lenient().when(plugin.getConfig()).thenReturn(config);
        lenient().when(plugin.getLogger()).thenReturn(Logger.getLogger("ServerLogSwitchProbe"));
        lenient().when(plugin.getSensitiveCommandRegistry()).thenReturn(new SensitiveCommandRegistry());
        doCallRealMethod().when(plugin).onLoad();
        doCallRealMethod().when(plugin).reloadPluginsAndReport();
        var modules = UltiTools.class.getDeclaredField("pluginManager");
        modules.setAccessible(true);
        modules.set(plugin, mock(PluginManager.class));
        instanceMock = mockStatic(UltiTools.class);
        instanceMock.when(UltiTools::getInstance).thenReturn(plugin);
        mirrorMock = mockStatic(ConsoleMirror.class);

        plugin.onLoad();
        assertThat(ServerLogRedaction.isInstalled()).as("switched off before start").isFalse();

        config.set("logging.redact-sensitive-commands", true);
        plugin.reloadPluginsAndReport();
        assertThat(ServerLogRedaction.isInstalled()).as("switched on by reload").isTrue();

        config.set("logging.redact-sensitive-commands", false);
        plugin.reloadPluginsAndReport();
        assertThat(ServerLogRedaction.isInstalled()).as("switched off by reload").isFalse();
    }

    @Test
    @SuppressWarnings("PMD.AvoidAccessibilityAlteration")
    void reloadEnablesReportingWithoutStartingTheLogStream() throws Exception {
        CloudTestAccess.storeLinkedCredential("Probe", "01JTESTSERVER0000000000000");
        var config = new YamlConfiguration();
        config.set("ultipanel.capabilities.logs", false);
        config.set("ultipanel.logging.error-reporting.enabled", false);
        var logger = Logger.getLogger("plugin.ReloadReportProbe");
        var plugin = mock(UltiTools.class);
        lenient().when(plugin.getConfig()).thenReturn(config);
        lenient().when(plugin.getLogger()).thenReturn(logger);
        lenient().when(plugin.getErrorReportCollector()).thenCallRealMethod();
        doCallRealMethod().when(plugin).onLoad();
        doCallRealMethod().when(plugin).reloadPluginsAndReport();
        var modules = UltiTools.class.getDeclaredField("pluginManager");
        modules.setAccessible(true);
        modules.set(plugin, mock(PluginManager.class));
        instanceMock = mockStatic(UltiTools.class);
        instanceMock.when(UltiTools::getInstance).thenReturn(plugin);
        mirrorMock = mockStatic(ConsoleMirror.class);
        plugin.onLoad();

        config.set("ultipanel.logging.error-reporting.enabled", true);
        plugin.reloadPluginsAndReport();
        mirrorMock.verify(ConsoleMirror::install);
        assertThat(captureAttached()).isFalse();
        logger.log(Level.SEVERE, "enabled", new IllegalStateException("enabled reload probe"));
        assertThat(plugin.getErrorReportCollector().drainErrors(10)).hasSize(1);

        config.set("ultipanel.logging.error-reporting.enabled", false);
        plugin.reloadPluginsAndReport();
        mirrorMock.verifyNoMoreInteractions();
        logger.log(Level.SEVERE, "disabled", new IllegalStateException("disabled reload probe"));
        assertThat(plugin.getErrorReportCollector().drainErrors(10)).isEmpty();
    }

    @Test
    void withoutSavedCredentialsLocalFailuresDoNotEnterTheCloudQueue() {
        var config = new YamlConfiguration();
        config.set("ultipanel.capabilities.logs", false);
        var logger = Logger.getLogger("plugin.UnlinkedProbe");
        var plugin = mock(UltiTools.class);
        lenient().when(plugin.getConfig()).thenReturn(config);
        lenient().when(plugin.getLogger()).thenReturn(logger);
        lenient().when(plugin.getErrorReportCollector()).thenCallRealMethod();
        doCallRealMethod().when(plugin).onLoad();
        mirrorMock = mockStatic(ConsoleMirror.class);
        plugin.onLoad();
        logger.log(Level.SEVERE, "local failure", new IllegalStateException("unlinked failure"));

        assertThat(plugin.getErrorReportCollector().drainErrors(10)).isEmpty();
    }

    @Test
    void startupErrorCaptureDoesNotMigrateTheCredentialStore() throws Exception {
        Path legacy = Files.writeString(state.resolve("pre-migration-data.json"), "{}");
        var plugin = mock(UltiTools.class);
        lenient().when(plugin.getConfig()).thenReturn(new YamlConfiguration());
        lenient().when(plugin.getLogger()).thenReturn(Logger.getLogger("PreMigrationProbe"));
        doCallRealMethod().when(plugin).onLoad();
        mirrorMock = mockStatic(ConsoleMirror.class);

        plugin.onLoad();

        assertThat(legacy).exists();
        assertThat(state.resolve("credentials.json")).doesNotExist();
    }

    @Test
    void unreadableCredentialStoreDoesNotAbortStartupErrorCapture() throws Exception {
        Files.createDirectory(state.resolve("credentials.json"));
        var plugin = mock(UltiTools.class);
        var logger = Logger.getLogger("UnreadableCredentialProbe");
        lenient().when(plugin.getConfig()).thenReturn(new YamlConfiguration());
        lenient().when(plugin.getLogger()).thenReturn(logger);
        lenient().when(plugin.getErrorReportCollector()).thenCallRealMethod();
        doCallRealMethod().when(plugin).onLoad();
        mirrorMock = mockStatic(ConsoleMirror.class);

        plugin.onLoad();
        logger.log(Level.SEVERE, "local probe", new IllegalStateException("unreadable credential probe"));

        assertThat(plugin.getErrorReportCollector().drainErrors(10)).isEmpty();
    }

    @Test
    @SuppressWarnings("PMD.AvoidAccessibilityAlteration")
    void reloadUpdatesExistingErrorAndStartupCaptureExclusions() throws Exception {
        CloudTestAccess.storeLinkedCredential("Probe", "01JTESTSERVER0000000000000");
        var config = new YamlConfiguration();
        config.set("ultipanel.capabilities.logs", true);
        config.set("ultipanel.logging.excluded-loggers", List.of("plugin.ReloadExcluded"));
        var excluded = Logger.getLogger("plugin.ReloadExcluded.Child");
        var included = Logger.getLogger("plugin.ReloadIncluded.Child");
        var plugin = mock(UltiTools.class);
        lenient().when(plugin.getConfig()).thenReturn(config);
        lenient().when(plugin.getLogger()).thenReturn(included);
        lenient().when(plugin.getErrorReportCollector()).thenCallRealMethod();
        doCallRealMethod().when(plugin).onLoad();
        doCallRealMethod().when(plugin).reloadPluginsAndReport();
        var modules = UltiTools.class.getDeclaredField("pluginManager");
        modules.setAccessible(true);
        modules.set(plugin, mock(PluginManager.class));
        mirrorMock = mockStatic(ConsoleMirror.class);
        plugin.onLoad();

        excluded.log(Level.SEVERE, "excluded startup record", new IllegalStateException("excluded before"));
        assertThat(plugin.getErrorReportCollector().drainErrors(10)).isEmpty();
        config.set("ultipanel.logging.excluded-loggers", List.of("plugin.ReloadIncluded"));
        plugin.reloadPluginsAndReport();
        excluded.log(Level.SEVERE, "included startup record after reload", new IllegalStateException("included after"));
        included.log(Level.SEVERE, "excluded startup record after reload", new IllegalArgumentException("excluded after"));

        assertThat(plugin.getErrorReportCollector().drainErrors(10).toString())
                .contains("included after").doesNotContain("excluded after");
        List<String> startupRecords = new ArrayList<>();
        EarlyLogCapture.drainInto(new StreamHandler() {
            @Override public void publish(LogRecord record) { startupRecords.add(record.getMessage()); }
        }, () -> { });
        assertThat(startupRecords).contains("included startup record after reload")
                .doesNotContain("excluded startup record", "excluded startup record after reload");
    }
}
