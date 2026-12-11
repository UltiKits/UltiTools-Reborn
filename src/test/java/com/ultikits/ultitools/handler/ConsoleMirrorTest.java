package com.ultikits.ultitools.handler;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Collections;
import java.util.concurrent.TimeUnit;
import java.util.logging.Handler;
import java.util.logging.Logger;

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.config.LoggerConfig;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.craftbukkit.util.ForwardLogHandler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;

import com.google.gson.JsonObject;
import com.ultikits.ultitools.manager.AgentOutboundFeeds;
import com.ultikits.ultitools.manager.EarlyLogCapture;
import com.ultikits.ultitools.manager.ErrorReportCollector;
import com.ultikits.ultitools.manager.LogStreamManager;
import com.ultikits.ultitools.manager.UltiPanelLogTransmitter;
import com.ultikits.ultitools.utils.TestHelper;
import com.ultikits.ultitools.websocket.CloudChannel;
import com.ultikits.ultitools.websocket.PanelConnectionLog;

/**
 * The panel's log stream mirrors the server console (as of 6.3.0): Paper prints its own output
 * through Log4j, so {@link ConsoleMirror} feeds Log4j's root-logger events into the same
 * {@link SystemLogHandler} that handles {@code java.util.logging} records. These tests run against
 * the real Log4j core context of the test JVM, with the test stand-in for Paper's
 * {@code ForwardLogHandler} on the JUL root logger, as on a real server.
 */
@DisplayName("ConsoleMirror -- the panel log stream mirrors the server console")
@Timeout(value = 30, unit = TimeUnit.SECONDS)
@ExtendWith(TestHelper.UltiToolsStateExtension.class)
class ConsoleMirrorTest {

    private static final String PLUGIN_LOGGER = "ConsoleMirrorTestPlugin";

    private UltiPanelLogTransmitter transmitter;
    private SystemLogHandler handler;
    private ForwardLogHandler forward;
    private LoggerContext context;
    private Level previousRootLevel;

    @BeforeEach
    void setUp() {
        transmitter = mock(UltiPanelLogTransmitter.class);
        Logger pluginLogger = Logger.getLogger(PLUGIN_LOGGER);
        TestHelper.mockUltiToolsInstance(ultiTools -> lenient().when(ultiTools.getLogger()).thenReturn(pluginLogger));

        context = (LoggerContext) LogManager.getContext(LogManager.class.getClassLoader(), false);
        LoggerConfig root = context.getConfiguration().getRootLogger();
        previousRootLevel = root.getLevel();
        root.setLevel(Level.INFO);
        context.updateLoggers();

        // As on Paper: the JUL root logger forwards every record into Log4j.
        forward = new ForwardLogHandler();
        Logger.getLogger("").addHandler(forward);

        handler = new SystemLogHandler(transmitter);
        Logger.getLogger("").addHandler(handler);

        assertThat(ConsoleMirror.install()).as("the mirror installs on a Log4j core context").isTrue();
    }

    @AfterEach
    void tearDown() {
        ConsoleMirror.uninstall();
        EarlyLogCapture.release();
        Logger root = Logger.getLogger("");
        for (Handler each : root.getHandlers()) {
            if (each instanceof SystemLogHandler || each instanceof ForwardLogHandler) {
                root.removeHandler(each);
            }
        }
        context.getConfiguration().getRootLogger().setLevel(previousRootLevel);
        context.updateLoggers();
    }

    @Test
    @DisplayName("a vanilla-style Log4j INFO line reaches the transmitter, ANSI colour stripped")
    void vanillaLog4jLine_reachesTransmitter() {
        LogManager.getLogger("net.minecraft.server.MinecraftServer")
                .info("\u001B[38;5;9mThere are 0 of a max of 10 players online: \u001B[0m");

        verify(transmitter).sendLog(eq("info"), eq("There are 0 of a max of 10 players online: "),
                eq("server"), isNull());
    }

    @Test
    @DisplayName("a module's reply to the console sender (Log4j root logger) reaches the transmitter")
    void consoleSenderReply_reachesTransmitter() {
        // Paper's console sender logs every message it is sent through a logger named after the
        // Log4j root logger (TerminalConsoleCommandSender, read from Paper 1.21.11's bytecode).
        LogManager.getLogger(LogManager.getRootLogger().getName()).info("Cannot delete the default world!");

        verify(transmitter).sendLog(eq("info"), eq("Cannot delete the default world!"), eq("server"), isNull());
    }

    @Test
    @DisplayName("a plugin (JUL) line arrives exactly once, although Paper also forwards it into Log4j")
    void julPluginLine_arrivesExactlyOnce() {
        Logger.getLogger(PLUGIN_LOGGER).info("module enabled");

        verify(transmitter, times(1)).sendLog(eq("info"), eq("module enabled"), anyString(), isNull());
    }

    @Test
    @DisplayName("a configured excluded logger applies to Log4j lines")
    void excludedLogger_appliesToLog4jLines() {
        handler.addExcludedLogger("net.minecraft.server");

        LogManager.getLogger("net.minecraft.server.MinecraftServer").info("excluded line");
        LogManager.getLogger("com.example.Other").info("kept line");

        verify(transmitter, never()).sendLog(anyString(), eq("excluded line"), anyString(), any());
        verify(transmitter).sendLog(eq("info"), eq("kept line"), anyString(), isNull());
    }

    @Test
    @DisplayName("the enabled-level filter applies to Log4j lines")
    void levelFilter_appliesToLog4jLines() {
        handler.removeEnabledLevel("info");

        LogManager.getLogger("net.minecraft.server.MinecraftServer").info("info line");
        LogManager.getLogger("net.minecraft.server.MinecraftServer").warn("warn line");

        verify(transmitter, never()).sendLog(anyString(), eq("info line"), anyString(), any());
        verify(transmitter).sendLog(eq("warning"), eq("warn line"), eq("server"), isNull());
    }

    @Test
    @DisplayName("a panel-connection line is not re-transmitted through the Log4j copy either")
    void panelConnectionLine_isNotRetransmitted() {
        PanelConnectionLog.log(java.util.logging.Level.SEVERE, "Rate limit exceeded");

        verify(transmitter, never()).sendLog(anyString(), eq("Rate limit exceeded"), anyString(), any());
    }

    @Test
    @DisplayName("the WebSocket library's and the transmitter's own Log4j lines are never re-transmitted")
    void ownTransportLines_areNotRetransmitted() {
        LogManager.getLogger("org.java_websocket.WebSocketImpl").error("websocket failure");
        LogManager.getLogger("com.ultikits.ultitools.manager.UltiPanelLogTransmitter").warn("transmitter line");

        verify(transmitter, never()).sendLog(anyString(), eq("websocket failure"), anyString(), any());
        verify(transmitter, never()).sendLog(anyString(), eq("transmitter line"), anyString(), any());
    }

    @Test
    @DisplayName("an error with an exception is reported once, from either logging framework")
    void errorWithException_isReportedOnce() {
        ErrorReportCollector errorReportCollector = mock(ErrorReportCollector.class);
        Handler reporter = SystemLogHandler.errorReportHandler(() -> errorReportCollector, Collections.emptyList());
        Logger root = Logger.getLogger("");
        IllegalStateException julFailure = new IllegalStateException("jul failure");
        IllegalStateException log4jFailure = new IllegalStateException("log4j failure");
        root.addHandler(reporter);
        try {
            Logger.getLogger(PLUGIN_LOGGER).log(java.util.logging.Level.SEVERE, "plugin failed", julFailure);
            LogManager.getLogger("net.minecraft.server.MinecraftServer").error("server failed", log4jFailure);
        } finally {
            root.removeHandler(reporter);
        }

        verify(errorReportCollector, times(1)).reportError(same(julFailure), anyString(), any());
        verify(errorReportCollector, times(1)).reportError(same(log4jFailure), anyString(), any());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void capturesLog4jAndJulWithoutStreaming(boolean logsEnabled) {
        Logger.getLogger("").removeHandler(handler);
        ConsoleMirror.uninstall();
        var config = new YamlConfiguration();
        config.set("ultipanel.capabilities.logs", logsEnabled);
        ErrorReportCollector collector = new ErrorReportCollector();
        var plugin = TestHelper.mockUltiToolsInstance(framework -> {
            lenient().when(framework.getConfig()).thenReturn(config);
            lenient().when(framework.getErrorReportCollector()).thenReturn(collector);
        });
        LogStreamManager.startErrorCapture(plugin);
        assertThat(ConsoleMirror.isInstalled()).isTrue();
        CloudChannel channel = mock(CloudChannel.class);
        lenient().when(channel.isOpen()).thenReturn(true);
        when(channel.send(eq("error.report"), any())).thenReturn(true);
        AgentOutboundFeeds feeds = new AgentOutboundFeeds(() -> null, () -> false, () -> logsEnabled, () -> true,
                () -> collector, System::currentTimeMillis, null, targets -> { });
        try {
            if (logsEnabled) {
                CloudChannel streaming = mock(CloudChannel.class);
                lenient().when(streaming.isOpen()).thenReturn(true);
                lenient().when(streaming.send(eq("log.lines"), any())).thenReturn(true);
                feeds.established(streaming, Runnable::run, true);
                LogManager.getRootLogger().info("streaming control");
                feeds.agentSecond();
                verify(streaming).send(eq("log.lines"), any());
                feeds.closed(streaming);
            }
            feeds.established(channel, Runnable::run, false);
            LogManager.getRootLogger().error("Command exception: /probe", new IllegalStateException("log4j probe"));
            Logger.getLogger(PLUGIN_LOGGER).log(java.util.logging.Level.SEVERE, "plugin failed",
                    new IllegalStateException("jul probe"));
            feeds.agentSecond();

            var reports = ArgumentCaptor.forClass(JsonObject.class);
            verify(channel, times(2)).send(eq("error.report"), reports.capture());
            assertThat(reports.getAllValues()).extracting(report -> report.get("message").getAsString())
                    .containsExactlyInAnyOrder("log4j probe", "jul probe");
            assertThat(reports.getAllValues()).allSatisfy(report -> {
                assertThat(report.get("occurrences").getAsInt()).isEqualTo(1);
                assertThat(report.get("stackTrace").getAsString()).contains(report.get("message").getAsString());
            });
            verify(channel, never()).send(eq("log.lines"), any());
        } finally {
            feeds.shutdown();
            LogStreamManager.reset();
        }
    }

    @Test
    void aLateWelcomeAfterResetDoesNotReinstallTheMirror() {
        ConsoleMirror.uninstall();
        var plugin = TestHelper.mockUltiToolsInstance();
        LogStreamManager.startErrorCapture(plugin);
        assertThat(ConsoleMirror.isInstalled()).isTrue();
        LogStreamManager.reset();
        assertThat(ConsoleMirror.isInstalled()).isFalse();
        AgentOutboundFeeds feeds = new AgentOutboundFeeds(() -> null, () -> false, () -> false, () -> true,
                () -> null, System::currentTimeMillis, null, targets -> { });
        try {
            feeds.established(mock(CloudChannel.class), Runnable::run, false);
            assertThat(ConsoleMirror.isInstalled()).isFalse();
        } finally {
            feeds.shutdown();
        }
    }

    @Test
    void log4jErrorCaptureOutlivesLogStreamShutdownButNotReset() {
        ErrorReportCollector collector = new ErrorReportCollector();
        TestHelper.mockUltiToolsInstance(framework ->
                lenient().when(framework.getErrorReportCollector()).thenReturn(collector));
        var manager = LogStreamManager.getInstance();
        try {
            manager.shutdown();
            LogManager.getRootLogger().error("after log stream stop", new IllegalStateException("stream probe"));

            var reports = collector.drainErrors(10);
            assertThat(reports).hasSize(1);
            assertThat(reports.get(0).getAsJsonObject().get("stackTrace").getAsString()).contains("stream probe");

            LogStreamManager.reset();
            assertThat(ConsoleMirror.isInstalled()).isFalse();
            LogManager.getRootLogger().error("after reset", new IllegalStateException("reset probe"));
            assertThat(collector.drainErrors(10)).isEmpty();
        } finally {
            LogStreamManager.reset();
        }
    }

    @Test
    @DisplayName("before the stream starts, Log4j lines are kept by the early capture and replayed")
    void earlyCapture_keepsLog4jLines() {
        Logger.getLogger("").removeHandler(handler);
        EarlyLogCapture.start(Collections.<String>emptyList());

        LogManager.getLogger("net.minecraft.server.MinecraftServer").info("Preparing level \"world\"");
        EarlyLogCapture.drainInto(handler.replayHandler(), () -> Logger.getLogger("").addHandler(handler));

        verify(transmitter).replayLog(eq("info"), eq("Preparing level \"world\""), eq("server"), isNull(), anyLong());
    }

    @Test
    @DisplayName("installing twice leaves one appender; uninstall removes it and restores Paper's handler")
    void uninstall_removesAppenderAndRestoresForwardHandler() {
        assertThat(ConsoleMirror.install()).isTrue();
        assertThat(context.getConfiguration().getRootLogger().getAppenders())
                .containsKey(ConsoleMirror.APPENDER_NAME);

        ConsoleMirror.uninstall();

        assertThat(ConsoleMirror.isInstalled()).isFalse();
        assertThat(context.getConfiguration().getRootLogger().getAppenders())
                .doesNotContainKey(ConsoleMirror.APPENDER_NAME);
        assertThat(Logger.getLogger("").getHandlers()).contains(forward);

        LogManager.getLogger("net.minecraft.server.MinecraftServer").info("after shutdown");
        verify(transmitter, never()).sendLog(anyString(), eq("after shutdown"), anyString(), any());
    }
}
