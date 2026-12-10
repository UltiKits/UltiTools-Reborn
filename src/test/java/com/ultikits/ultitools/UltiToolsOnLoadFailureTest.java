package com.ultikits.ultitools;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.times;

import java.lang.reflect.Field;
import java.net.URL;
import java.util.Arrays;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.MockedStatic;

import com.google.gson.JsonArray;
import com.ultikits.ultitools.bootstrap.ModuleClassPath;
import com.ultikits.ultitools.exceptions.PluginModuleException;
import com.ultikits.ultitools.handler.ConsoleMirror;
import com.ultikits.ultitools.manager.EarlyLogCapture;
import com.ultikits.ultitools.manager.LogStreamManager;
import com.ultikits.ultitools.manager.PluginManager;
import com.ultikits.ultitools.utils.TestHelper;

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

    private MockedStatic<UltiTools> instanceMock;
    private MockedStatic<ConsoleMirror> mirrorMock;
    private MockedStatic<ModuleClassPath> classPathMock;
    private Object previousInstance;

    @BeforeEach
    void setUp() throws Exception {
        previousInstance = instanceField().get(null);
        classPathMock = mockStatic(ModuleClassPath.class);
    }

    @AfterEach
    void tearDown() throws Exception {
        EarlyLogCapture.release();
        LogStreamManager.reset();
        classPathMock.close();
        if (mirrorMock != null) {
            mirrorMock.close();
        }
        if (instanceMock != null) {
            instanceMock.close();
        }
        instanceField().set(null, previousInstance);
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
    }

    @Test
    @DisplayName("control: a successful onLoad keeps the capture attached for onEnable")
    void successfulOnLoadKeepsTheCapture() throws Exception {
        UltiTools plugin = mock(UltiTools.class);
        lenient().when(plugin.getConfig()).thenReturn(new YamlConfiguration());
        lenient().when(plugin.getLogger()).thenReturn(Logger.getLogger("UltiToolsOnLoadFailureTest"));
        classPathMock.when(() -> ModuleClassPath.serverJarOf(org.mockito.ArgumentMatchers.any())).thenReturn(new URL("file:/server/paper.jar"));
        doCallRealMethod().when(plugin).onLoad();
        instanceMock = mockStatic(UltiTools.class);
        instanceMock.when(UltiTools::getInstance).thenReturn(plugin);
        mirrorMock = mockStatic(ConsoleMirror.class);
        mirrorMock.when(ConsoleMirror::install).thenReturn(true);

        plugin.onLoad();

        assertThat(captureAttached()).isTrue();
        mirrorMock.verify(ConsoleMirror::uninstall, org.mockito.Mockito.never());
    }

    @ParameterizedTest
    @CsvSource({"true, true", "false, true", "true, false", "false, false"})
    void earlyJulErrorsRespectReportingRatherThanTheLogsSwitch(boolean logs, boolean reporting) {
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

    @Test
    @SuppressWarnings("PMD.AvoidAccessibilityAlteration")
    void reloadEnablesReportingWithoutStartingTheLogStream() throws Exception {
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
}
