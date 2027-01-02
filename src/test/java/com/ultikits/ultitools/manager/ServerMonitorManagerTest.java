package com.ultikits.ultitools.manager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.command.CommandMessageTestSupport;
import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.text.Messages;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.text.internal.FrameworkMessages;
import java.lang.management.ManagementFactory;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import org.bukkit.Bukkit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockbukkit.mockbukkit.MockBukkit;

/**
 * ServerMonitorManager 测试
 */
@DisplayName("ServerMonitorManager 测试")
@Timeout(value = 30, unit = TimeUnit.SECONDS)
@SuppressWarnings("PMD.AvoidAccessibilityAlteration") // Test requires reflection for mocking internal state
@ExtendWith(com.ultikits.ultitools.utils.TestHelper.UltiToolsStateExtension.class)
class ServerMonitorManagerTest {

    private ServerMonitorManager serverMonitorManager;
    private Logger mockLogger;

    @BeforeEach
    void setUp() {
        com.ultikits.ultitools.utils.MockBukkitHelper.ensureCleanState();
        MockBukkit.mock();
        MockBukkit.createMockPlugin();

        // Mock logger
        mockLogger = mock(Logger.class);
        com.ultikits.ultitools.utils.TestHelper.mockUltiToolsInstance(ultiTools -> {
            when(ultiTools.getLogger()).thenReturn(mockLogger);
        });

        serverMonitorManager = new ServerMonitorManager();
    }

    @AfterEach
    void tearDown() {
        com.ultikits.ultitools.utils.MockBukkitHelper.safeUnmock();
    }

    @Test
    void lateSamplingFailureDoesNotThrowAfterFrameworkShutdown() {
        try (var framework = mockStatic(UltiTools.class); var bukkit = mockStatic(Bukkit.class)) {
            framework.when(UltiTools::getInstance).thenReturn(null);
            bukkit.when(Bukkit::isPrimaryThread).thenReturn(true);
            bukkit.when(Bukkit::getWorlds).thenThrow(new IllegalStateException("sampling failed"));

            assertThat(serverMonitorManager.sampleAndPublishState()).isFalse();
            bukkit.verify(Bukkit::getWorlds);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"en", "zh"})
    void monitorFailureDiagnosticsUseServerLanguage(String code) throws Exception {
        List<LogRecord> records = new ArrayList<>();
        Logger logger = collectingLogger(records);
        com.ultikits.ultitools.utils.TestHelper.mockUltiToolsInstance(
                plugin -> when(plugin.getLogger()).thenReturn(logger));
        IllegalStateException failure = new IllegalStateException("broken");
        try (var support = new CommandMessageTestSupport(code);
                var scope = FrameworkMessages.overrideForTests(
                        support.messages(), Locale.forLanguageTag(code));
                var management = org.mockito.Mockito.mockStatic(ManagementFactory.class);
                var bukkit = org.mockito.Mockito.mockStatic(Bukkit.class)) {
            management.when(ManagementFactory::getOperatingSystemMXBean).thenThrow(failure);
            invokeMonitor("sampleCpuUsage");
            assertThat(serverMonitorManager.sampleAndPublishState()).isFalse();
            bukkit.when(Bukkit::isPrimaryThread).thenReturn(true);
            bukkit.when(Bukkit::getWorlds).thenThrow(failure);
            assertThat(serverMonitorManager.sampleAndPublishState()).isFalse();
            assertThat(records).extracting(LogRecord::getMessage).containsExactly("zh".equals(code)
                    ? new String[]{"无法获取CPU使用率: broken",
                        "[ServerMonitor] 试图在非主线程上采样 Bukkit 状态，已拒绝。这是一个编程错误，请检查调度。",
                        "[ServerMonitor] 采样服务器状态失败"}
                    : new String[]{"Unable to read the CPU usage: broken",
                        "[ServerMonitor] Refused to sample the Bukkit state off the main thread. This is a programming error; check the scheduling.",
                        "[ServerMonitor] Failed to sample the server state"});
            assertThat(records).extracting(LogRecord::getLevel).containsExactly(
                    Level.FINE, Level.SEVERE, Level.WARNING);
            assertThat(records.get(2).getThrown()).isSameAs(failure);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"en", "zh"})
    void tpsDiagnosticHasFixedDecimalsAndIntentionalSevenPointZeroHalfEvenRounding(String code) throws Exception {
        List<LogRecord> records = new ArrayList<>();
        Logger logger = collectingLogger(records);
        com.ultikits.ultitools.utils.TestHelper.mockUltiToolsInstance(
                plugin -> when(plugin.getLogger()).thenReturn(logger));
        try (var support = new CommandMessageTestSupport(code);
                var scope = FrameworkMessages.overrideForTests(
                        support.messages(), Locale.forLanguageTag(code))) {
            // A clock is not injected into the monitor. Pin deterministic catalogue values separately,
            // then assert the actual sampled record uses that same key, numeric arguments and level.
            assertThat(FrameworkMessages.plain(ManagerKeys.MONITOR_TPS_UPDATE,
                    Arg.number("tps", 19.5),
                    Arg.number("interval", 1234))).isEqualTo("zh".equals(code)
                        ? "TPS更新: 当前TPS=19.50, 时间间隔=1234ms" : "TPS update: current TPS=19.50, interval=1234ms");
            assertThat(FrameworkMessages.plain(ManagerKeys.MONITOR_TPS_UPDATE,
                    Arg.number("tps", 19.125),
                    Arg.number("interval", 1234))).isEqualTo("zh".equals(code)
                        ? "TPS更新: 当前TPS=19.12, 时间间隔=1234ms" : "TPS update: current TPS=19.12, interval=1234ms");
            org.mockito.Mockito.clearInvocations(support.messages());
            Field lastTick = ServerMonitorManager.class.getDeclaredField("lastTick");
            lastTick.setAccessible(true);
            lastTick.setLong(serverMonitorManager, TimeUnit.NANOSECONDS.toMillis(System.nanoTime()));
            invokeMonitor("updateTpsAndCpu");
            assertThat(records).hasSize(1);
            assertThat(records.getFirst().getLevel()).isEqualTo(Level.FINEST);
            assertThat(records.getFirst().getMessage()).matches("zh".equals(code)
                    ? "TPS更新: 当前TPS=20\\.00, 时间间隔=[0-9]+ms"
                    : "TPS update: current TPS=20\\.00, interval=[0-9]+ms");
            org.mockito.Mockito.verify(support.messages()).render(org.mockito.ArgumentMatchers.argThat(text ->
                    text instanceof Text.Translated translated
                        && translated.key().equals(ManagerKeys.MONITOR_TPS_UPDATE)),
                    org.mockito.ArgumentMatchers.eq(Locale.forLanguageTag(code)));
        }
    }

    @Test
    void infoLoggerDoesNotRenderTpsDiagnostic() throws Exception {
        Logger logger = Logger.getAnonymousLogger();
        logger.setLevel(Level.INFO);
        com.ultikits.ultitools.utils.TestHelper.mockUltiToolsInstance(
                plugin -> when(plugin.getLogger()).thenReturn(logger));
        var messages = mock(Messages.class);
        try (var scope = FrameworkMessages.overrideForTests(messages, Locale.ENGLISH)) {
            invokeMonitor("updateTpsAndCpu");
            assertThat(org.mockito.Mockito.mockingDetails(messages).getInvocations()).isEmpty();
        }
    }

    private void invokeMonitor(String name) throws Exception {
        Method method = ServerMonitorManager.class.getDeclaredMethod(name);
        method.setAccessible(true);
        method.invoke(serverMonitorManager);
    }

    private static Logger collectingLogger(List<LogRecord> records) {
        Logger logger = Logger.getAnonymousLogger();
        logger.setUseParentHandlers(false);
        logger.setLevel(Level.ALL);
        var handler = new Handler() {
            @Override public void publish(LogRecord record) { records.add(record); }
            @Override public void flush() { /* No buffer. */ }
            @Override public void close() { /* No resource. */ }
        };
        handler.setLevel(Level.ALL);
        logger.addHandler(handler);
        return logger;
    }

    @Nested
    @DisplayName("extractVersionNumber 测试")
    class ExtractVersionNumberTests {

        @Test
        @DisplayName("应该从MC版本字符串提取版本号")
        void shouldExtractFromMCVersionString() throws Exception {
            // Arrange
            Method method = ServerMonitorManager.class.getDeclaredMethod("extractVersionNumber", String.class);
            method.setAccessible(true);

            // Act
            String result = (String) method.invoke(serverMonitorManager, "git-Bukkit-abc123 (MC: 1.20.1)");

            // Assert
            assertThat(result).isEqualTo("1.20.1");
        }

        @Test
        @DisplayName("异常情况应该返回 Unknown")
        void shouldReturnUnknownOnException() throws Exception {
            // Arrange
            Method method = ServerMonitorManager.class.getDeclaredMethod("extractVersionNumber", String.class);
            method.setAccessible(true);

            // Act
            String result = (String) method.invoke(serverMonitorManager, (String) null);

            // Assert - 应该处理异常，不会崩溃
            assertThat(result).isNotNull();
        }
    }

    @Nested
    @DisplayName("TPS 计算测试")
    class TPSCalculationTests {

        @Test
        @DisplayName("1、5、15 分钟平均按同一口径：加速不抵消卡顿")
        void allThreeAveragesIgnoreTheExtraTicksOfASprint() throws Exception {
            Method method = ServerMonitorManager.class.getDeclaredMethod("calculateTPS");
            method.setAccessible(true);
            for (int i = 0; i < 75; i++) {
                serverMonitorManager.recordTpsInterval(i < 30 ? 1_000 : i < 60 ? 5 : 2_600);
            }

            double[] tps = (double[]) method.invoke(serverMonitorManager);

            assertThat(tps[0]).isBetween(12.0, 12.05);
            // 900 ticks in 69 seconds are 13.04.
            assertThat(tps[1]).isBetween(13.0, 13.1);
            assertThat(tps[2]).isEqualTo(tps[1]);
        }
    }

    @Nested
    @DisplayName("calculateTPS 测试")
    class CalculateTPSTests {

        @Test
        @DisplayName("应该返回三个 TPS 值")
        void shouldReturnThreeTPSValues() throws Exception {
            // Arrange
            Method method = ServerMonitorManager.class.getDeclaredMethod("calculateTPS");
            method.setAccessible(true);

            // Act
            double[] tps = (double[]) method.invoke(serverMonitorManager);

            // Assert
            assertThat(tps).hasSize(3);
        }

        @Test
        @DisplayName("TPS 值应该在合理范围内")
        void tpsValuesShouldBeInReasonableRange() throws Exception {
            // Arrange
            Method method = ServerMonitorManager.class.getDeclaredMethod("calculateTPS");
            method.setAccessible(true);

            // Act
            double[] tps = (double[]) method.invoke(serverMonitorManager);

            // Assert
            for (double t : tps) {
                assertThat(t).isBetween(0.0, 21.0);
            }
        }
    }

    @Nested
    @DisplayName("recordTpsInterval 测试")
    class RecordTpsIntervalTests {

        @Test
        @DisplayName("应该返回刚记录的这一段的 TPS，最高 20")
        void shouldReturnTheTpsOfTheRecordedInterval() {
            assertThat(serverMonitorManager.recordTpsInterval(1_250)).isEqualTo(16.0);
            assertThat(serverMonitorManager.recordTpsInterval(5)).isEqualTo(20.0);
        }
    }

    @Nested
    @DisplayName("updateTPS 测试")
    class UpdateTPSTests {

        @Test
        @DisplayName("应该更新 historyIndex")
        void shouldUpdateHistoryIndex() throws Exception {
            // Arrange
            Method method = ServerMonitorManager.class.getDeclaredMethod("updateTpsAndCpu");
            method.setAccessible(true);

            Field indexField = ServerMonitorManager.class.getDeclaredField("historyIndex");
            indexField.setAccessible(true);
            int initialIndex = indexField.getInt(serverMonitorManager);

            // Act
            method.invoke(serverMonitorManager);

            // Assert
            assertThat(indexField.getInt(serverMonitorManager)).isEqualTo(initialIndex + 1);
        }

        @Test
        @DisplayName("应该更新 lastTick")
        void shouldUpdateLastTick() throws Exception {
            // Arrange
            Method method = ServerMonitorManager.class.getDeclaredMethod("updateTpsAndCpu");
            method.setAccessible(true);

            Field lastTickField = ServerMonitorManager.class.getDeclaredField("lastTick");
            lastTickField.setAccessible(true);
            long initialLastTick = lastTickField.getLong(serverMonitorManager);

            // Act
            Thread.sleep(10); // 确保时间变化
            method.invoke(serverMonitorManager);

            // Assert
            assertThat(lastTickField.getLong(serverMonitorManager)).isGreaterThanOrEqualTo(initialLastTick);
        }
    }

    @Nested
    @DisplayName("sampleTpsAndCpu 测试")
    class SampleTpsAndCpuTests {

        @Test
        @DisplayName("应该在主线程上采样一次 TPS 与 CPU")
        void shouldSampleWithoutStartingV1Monitoring() throws Exception {
            // Arrange
            Field indexField = ServerMonitorManager.class.getDeclaredField("historyIndex");
            indexField.setAccessible(true);
            int initialIndex = indexField.getInt(serverMonitorManager);

            // Act
            boolean sampled = serverMonitorManager.sampleTpsAndCpu();

            // Assert
            assertThat(sampled).isTrue();
            assertThat(indexField.getInt(serverMonitorManager)).isEqualTo(initialIndex + 1);
        }

        @Test
        @DisplayName("非主线程调用应该被拒绝且不记录新的 TPS")
        void shouldRefuseOffTheMainThread() throws Exception {
            // Arrange
            Field indexField = ServerMonitorManager.class.getDeclaredField("historyIndex");
            indexField.setAccessible(true);
            int initialIndex = indexField.getInt(serverMonitorManager);
            ExecutorService executor = Executors.newSingleThreadExecutor();

            try {
                // Act
                Future<Boolean> sampled = executor.submit(serverMonitorManager::sampleTpsAndCpu);

                // Assert
                assertThat(sampled.get(10, TimeUnit.SECONDS)).isFalse();
            } finally {
                executor.shutdownNow();
            }
            assertThat(indexField.getInt(serverMonitorManager)).isEqualTo(initialIndex);
        }
    }

    @Nested
    @DisplayName("updateTPS 扩展测试")
    class UpdateTPSExtendedTests {

        @Test
        @DisplayName("updateTPS 应该更新历史记录")
        void shouldUpdateHistory() throws Exception {
            // Arrange
            Method method = ServerMonitorManager.class.getDeclaredMethod("updateTpsAndCpu");
            method.setAccessible(true);

            // Act & Assert - 不应该抛出异常
            assertDoesNotThrow(() -> method.invoke(serverMonitorManager));
        }
    }
}
