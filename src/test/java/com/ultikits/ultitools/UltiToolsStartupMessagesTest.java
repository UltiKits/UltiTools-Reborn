package com.ultikits.ultitools;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.ultikits.ultitools.interfaces.DataStore;
import com.ultikits.ultitools.manager.EarlyLogCapture;
import com.ultikits.ultitools.manager.UpdateManager;
import com.ultikits.ultitools.scheduling.Scheduler;
import com.ultikits.ultitools.scheduling.TaskContext;
import com.ultikits.ultitools.scheduling.internal.FrameworkScheduling;
import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.text.MessageKey;
import com.ultikits.ultitools.text.internal.ConfiguredLocaleResolver;
import com.ultikits.ultitools.text.internal.FrameworkMessages;
import com.ultikits.ultitools.text.internal.TextEngine;
import com.ultikits.ultitools.utils.CloudAuthManager;
import com.ultikits.ultitools.utils.CloudTestAccess;
import com.ultikits.ultitools.utils.CommonUtils;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.stream.Stream;
import org.bukkit.Bukkit;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Isolated;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;

@Isolated // Captures the task's stdout and stderr as well as JUL records.
@SuppressWarnings("PMD.AvoidAccessibilityAlteration")
public class UltiToolsStartupMessagesTest {
    private static final String FIXTURE_UUID = "d9b7e3c5a1f8b6d4e2c9a7f5b3d1e8c6";
    private static final String OVERRIDE_MARKER = "OWNER-TEMPLATE-PROBE";
    @TempDir Path directory;

    @ParameterizedTest
    @CsvSource({"en,an unnamed server", "zh,未命名服务器"})
    void startupUsesTheStatusLabelForAnUnnamedServer(String code, String label) throws Exception {
        var plugin = mock(UltiTools.class);
        when(plugin.getDataFolder()).thenReturn(directory.toFile());
        try (var common = mockStatic(CommonUtils.class)) {
            common.when(CommonUtils::getUltiToolsUUID).thenReturn(FIXTURE_UUID);
            var output = runStartupWithFixtures(plugin, code, true, directory.resolve("messages"), null);
            assertThat(output.records()).extracting(LogRecord::getMessage)
                    .contains("UltiCloud: linked as " + label + " (server ID fixture-id); connecting.");
        }
    }

    @ParameterizedTest(name = "{0}, linked={1}, override={2}")
    @CsvSource({"en,true,false", "en,true,true", "en,false,false", "en,false,true",
                "zh,true,false", "zh,true,true", "zh,false,false", "zh,false,true"})
    void startupOmitsUuidButKeepsStatusStorageAndVersion(String code, boolean linked, boolean override)
            throws Exception {
        Path messages = Files.createDirectory(directory.resolve("messages"));
        if (override) {
            Files.writeString(messages.resolve(code + ".yml"), "startup:\n  server_uuid: '" + OVERRIDE_MARKER + " <uuid>'\n");
        }
        try (var common = mockStatic(CommonUtils.class)) {
            common.when(CommonUtils::getUltiToolsUUID).thenReturn(FIXTURE_UUID);
            var output = runStartup(mock(UltiTools.class), code, linked, directory);
            boolean en = "en".equals(code);
            assertThat(output.templateProbe()).isEqualTo((override ? OVERRIDE_MARKER : en ? "Server UUID:" : "服务器UUID:") + " probe");
            assertThat(output.records().stream().filter(r -> r.getLevel() == Level.INFO).map(LogRecord::getMessage))
                    .containsSubsequence(linked ? "UltiCloud: linked as Test (server ID fixture-id); connecting."
                                    : "UltiCloud: Not linked. Use /ulticloud login to link this server.",
                            en ? "Data Storage Method: json" : "数据存储方式：json",
                            en ? "UltiTools-API enabled, current version: 7.0.0-SNAPSHOT" : "UltiTools-API已启动，当前版本：7.0.0-SNAPSHOT");
            assertThat(output.updateManagers()).isOne();
            assertThat(output.text().anyMatch(text -> containsUuidPart(text, FIXTURE_UUID)))
                    .as("startup output must not contain any six-character UUID fragment").isFalse();
            assertThat(output.text().anyMatch(text -> text.contains("Server UUID:") || text.contains("服务器UUID:")
                    || text.contains(OVERRIDE_MARKER))).as("no success label or owner template").isFalse();
            assertThat(output.records().stream().filter(r -> r.getLevel() == Level.INFO).count())
                    .as("no replacement success line").isEqualTo(3);
            common.verify(CommonUtils::getUltiToolsUUID, times(1));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"en", "zh"})
    void startupKeepsIOExceptionWarningAndArgument(String code) throws Exception {
        String prefix = "en".equals(code) ? "Could not obtain the server UUID!" : "获取服务器UUID失败！";
        try (var common = mockStatic(CommonUtils.class)) {
            common.when(CommonUtils::getUltiToolsUUID).thenThrow(new IOException("fixture-io-error"), new IOException((String) null));
            for (String reason : Arrays.asList("fixture-io-error", null)) {
                var output = runStartup(mock(UltiTools.class), code, false, directory);
                assertThat(output.records().stream().filter(r -> r.getLevel() == Level.WARNING).map(LogRecord::getMessage))
                        .containsExactly(prefix + reason);
                assertThat(output.updateManagers()).isOne();
            }
        }
    }

    public static boolean containsUuidPart(String text, String uuid) {
        String normalized = text.toLowerCase(Locale.ROOT);
        for (int i = 0; i <= uuid.length() - 6; i++) {
            if (normalized.contains(uuid.substring(i, i + 6))) {
                return true;
            }
        }
        return false;
    }

    public static String recordText(LogRecord record) {
        var trace = new StringWriter();
        if (record.getThrown() != null) {
            record.getThrown().printStackTrace(new PrintWriter(trace));
        }
        return record.getMessage() + "\n" + Arrays.deepToString(record.getParameters()) + "\n" + trace;
    }

    public record StartupOutput(List<LogRecord> records, String console, String templateProbe, int updateManagers) {
        Stream<String> text() {
            return Stream.concat(records.stream().map(UltiToolsStartupMessagesTest::recordText), Stream.of(console));
        }
    }

    /** Runs the scheduled callback with credentials and message overrides rooted in a temporary test directory. */
    public static StartupOutput runStartup(UltiTools plugin, String code, boolean linked, Path fixture) throws Exception {
        when(plugin.getDataFolder()).thenReturn(fixture.toFile());
        CloudTestAccess.useTemporaryCredentials(fixture);
        try {
            return runStartupWithFixtures(plugin, code, linked, fixture.resolve("messages"), "Test");
        } finally {
            CloudTestAccess.reset();
        }
    }

    private static StartupOutput runStartupWithFixtures(UltiTools plugin, String code, boolean linked, Path messages, String name)
            throws Exception {
        var scheduler = mock(Scheduler.class);
        var global = mock(TaskContext.class);
        when(scheduler.global()).thenReturn(global);
        var store = mock(DataStore.class);
        when(store.getStoreType()).thenReturn("json");
        Field field = UltiTools.class.getDeclaredField("dataStore");
        field.setAccessible(true);
        field.set(plugin, store);
        List<LogRecord> records = new ArrayList<>();
        var handler = new Handler() {
            @Override public void publish(LogRecord record) { records.add(record); }
            @Override public void flush() { /* No buffered output. */ }
            @Override public void close() { /* No external resource. */ }
        };
        Logger logger = Logger.getAnonymousLogger();
        logger.setLevel(Level.ALL);
        logger.setUseParentHandlers(false);
        logger.addHandler(handler);
        when(plugin.getLogger()).thenReturn(logger);
        var env = new YamlConfiguration();
        env.set("version", "7.0.0-SNAPSHOT");
        var resolver = new ConfiguredLocaleResolver(() -> "auto", () -> code, logger);
        FrameworkScheduling.install(scheduler);
        try (var engine = new TextEngine(resolver, logger, UltiTools.class.getProtectionDomain().getCodeSource().getLocation(), messages);
             var scope = FrameworkMessages.overrideForTests(engine.messagesFor(MessageKey.FRAMEWORK_NAMESPACE), Locale.forLanguageTag(code));
             var tools = mockStatic(UltiTools.class);
             var cloud = mockStatic(CloudAuthManager.class);
             var bukkit = mockStatic(Bukkit.class);
             var updates = mockConstruction(UpdateManager.class)) {
            tools.when(UltiTools::getInstance).thenReturn(plugin);
            tools.when(UltiTools::getEnv).thenReturn(env);
            var status = mock(CloudAuthManager.CloudStatus.class);
            when(status.isLinked()).thenReturn(linked);
            when(status.getServerName()).thenReturn(name);
            when(status.getServerId()).thenReturn("fixture-id");
            cloud.when(CloudAuthManager::status).thenReturn(status);
            bukkit.when(Bukkit::getPluginManager).thenReturn(mock(org.bukkit.plugin.PluginManager.class));
            String probe = FrameworkMessages.plain(UltiToolsKeys.STARTUP_SERVER_UUID, Arg.string("uuid", "probe"));
            records.clear();
            invoke(plugin, "scheduleStartupMessages");
            var task = ArgumentCaptor.forClass(Runnable.class);
            verify(global).run(task.capture());
            var bytes = new ByteArrayOutputStream();
            PrintStream previousOut = System.out;
            PrintStream previousErr = System.err;
            Logger root = Logger.getLogger("");
            try (var stream = new PrintStream(bytes, true, StandardCharsets.UTF_8)) {
                root.addHandler(handler);
                System.setOut(stream);
                System.setErr(stream);
                task.getValue().run();
            } finally {
                System.setOut(previousOut);
                System.setErr(previousErr);
                root.removeHandler(handler);
            }
            bukkit.verify(Bukkit::getScheduler, never());
            return new StartupOutput(List.copyOf(records), bytes.toString(StandardCharsets.UTF_8), probe, updates.constructed().size());
        } finally {
            FrameworkScheduling.uninstall(scheduler);
        }
    }

    @Test
    void earlyCaptureReleaseUsesFrameworkDuration() throws Exception {
        var scheduler = mock(Scheduler.class);
        var global = mock(TaskContext.class);
        when(scheduler.global()).thenReturn(global);
        FrameworkScheduling.install(scheduler);
        try (var bukkit = mockStatic(Bukkit.class)) {
            var method = UltiTools.class.getDeclaredMethod("releaseEarlyLogCapture", boolean.class);
            method.setAccessible(true);
            method.invoke(mock(UltiTools.class), true);
            var delay = ArgumentCaptor.forClass(Duration.class);
            verify(global).runLater(delay.capture(), any(Runnable.class));
            assertThat(delay.getValue()).isEqualTo(Duration.ofMillis(EarlyLogCapture.RELEASE_AFTER_MS + 1000L));
            bukkit.verify(Bukkit::getScheduler, never());
        } finally {
            FrameworkScheduling.uninstall(scheduler);
        }
    }

    private static void invoke(UltiTools plugin, String name) throws Exception {
        var method = UltiTools.class.getDeclaredMethod(name);
        method.setAccessible(true);
        method.invoke(plugin);
    }
}
