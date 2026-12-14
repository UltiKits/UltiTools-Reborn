package com.ultikits.ultitools.manager;

import com.ultikits.ultitools.utils.MockBukkitHelper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.annotations.PostConstruct;
import com.ultikits.ultitools.context.SimpleContainer;
import com.ultikits.ultitools.exceptions.ContainerException;
import com.ultikits.ultitools.exceptions.ErrorCode;
import com.ultikits.ultitools.exceptions.UltiToolsException;

import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;

/**
 * Tests for ErrorReportCollector.
 */
@DisplayName("ErrorReportCollector")
@ExtendWith(com.ultikits.ultitools.utils.TestHelper.UltiToolsStateExtension.class)
class ErrorReportCollectorTest {

    private ServerMock server;
    private ErrorReportCollector collector;

    @BeforeEach
    void setUp() {
        MockBukkitHelper.ensureCleanState();
        server = MockBukkit.mock();
        MockBukkit.createMockPlugin();

        // Mock serverMonitorManager
        ServerMonitorManager mockSmm = mock(ServerMonitorManager.class);
        when(mockSmm.getCurrentTPS()).thenReturn(20.0);
        com.ultikits.ultitools.utils.TestHelper.mockUltiToolsInstance(ultiTools -> {
            when(ultiTools.getServerMonitorManager()).thenReturn(mockSmm);
        });

        collector = new ErrorReportCollector();
        // Don't call init() — avoid scheduler thread in tests. Set enabled directly.
        setField(collector, "enabled", true);
    }

    @AfterEach
    void tearDown() {
        collector.shutdown();
        MockBukkitHelper.safeUnmock();
    }

    @Test
    void reloadChangesTheRunningDedupResetPeriod() throws InterruptedException {
        var config = new YamlConfiguration();
        when(UltiTools.getInstance().getConfig()).thenReturn(config);
        String key = "ultipanel.logging.error-reporting.dedup-window-seconds";
        config.set("ultipanel.logging.error-reporting.sample-after-count", Integer.MAX_VALUE);
        config.set(key, 60);
        collector.init();
        var failure = new IllegalArgumentException("repeat across a reloaded window");
        var trigger = TriggerContext.scheduled("dedup probe");
        collector.reportError(failure, "Probe", trigger);
        assertThat(collector.drainErrors(10)).hasSize(1);
        collector.reportError(failure, "Probe", trigger);
        assertThat(collector.drainErrors(10)).isEmpty();

        config.set(key, 1);
        collector.loadConfiguration();
        long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        JsonArray reports;
        do {
            Thread.sleep(50);
            reports = collector.drainErrors(10);
        } while (reports.isEmpty() && System.nanoTime() < limit);

        assertThat(reports).hasSize(1);
    }

    @Test
    void repeatsDuringAndAfterDeliveryReachTheNextWindow() throws Exception {
        var failure = new IllegalStateException("repeat");
        var counts = new ArrayList<Integer>();
        collector.reportError(failure, "Probe", null);
        collector.sendPendingReports(10, null, payload -> {
            counts.add(payload.get("occurrences").getAsInt());
            collector.reportError(failure, "Probe", null);
            return true;
        });
        collector.reportError(failure, "Probe", null);
        collector.sendPendingReports(10, null, payload -> counts.add(payload.get("occurrences").getAsInt()));
        assertThat(counts).containsExactly(1);

        resetWindow();
        collector.sendPendingReports(10, null, payload -> counts.add(payload.get("occurrences").getAsInt()));
        assertThat(counts).containsExactly(1, 2);
    }

    @Test
    void repeatAfterLegacyDrainSurvivesWindowReset() throws Exception {
        var failure = new IllegalStateException("repeat");
        collector.reportError(failure, null, null);
        assertThat(collector.drainErrors(10)).hasSize(1);
        collector.reportError(failure, null, null);
        assertThat(collector.drainErrors(10)).isEmpty();

        resetWindow();
        var reports = collector.drainErrors(10);
        assertThat(reports).hasSize(1);
        assertThat(reports.get(0).getAsJsonObject().get("occurrenceCount").getAsInt()).isOne();
    }

    @SuppressWarnings("PMD.AvoidAccessibilityAlteration")
    private void resetWindow() throws Exception {
        var reset = ErrorReportCollector.class.getDeclaredMethod("resetDedupWindow");
        reset.setAccessible(true);
        reset.invoke(collector);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "-3", "-2147483649", "2147483648", "1.5", "'0'", "not-a-number"})
    void invalidBatchLimitWarnsAndKeepsDeliveryWorking(String yaml) throws Exception {
        var config = new YamlConfiguration();
        config.loadFromString("limit: " + yaml);
        Object invalid = config.get("limit");
        when(UltiTools.getInstance().getConfig()).thenReturn(config);
        var logger = UltiTools.getInstance().getLogger();
        String key = "ultipanel.logging.error-reporting.max-errors-per-batch";
        config.set(key, invalid);
        collector.init();
        verify(logger).warning(contains(key + "=" + invalid + " must be a positive integer, using 10"));
        for (int i = 0; i < 13; i++) {
            collector.reportError(createExceptionAtLine("failure", i), null, null);
        }
        var sent = new ArrayList<JsonObject>();
        collector.sendPendingReports(20, null, sent::add);
        assertThat(sent).hasSize(10);

        config.set(key, 2);
        collector.loadConfiguration();
        config.set(key, invalid);
        collector.loadConfiguration();
        verify(logger).warning(contains(key + "=" + invalid + " must be a positive integer, using 2"));
        collector.sendPendingReports(20, null, sent::add);
        assertThat(sent).hasSize(12);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void refusedHandoffMergesRepeatsBeforeRetry(boolean reset) throws Exception {
        var failure = new IllegalStateException("retry");
        collector.reportError(failure, "Probe", null);
        collector.sendPendingReports(10, null, payload -> {
            collector.reportError(failure, "Probe", null);
            assertThat(payload.get("occurrences").getAsInt()).isOne();
            return false;
        });
        if (reset) {
            resetWindow();
        }

        var counts = new ArrayList<Integer>();
        collector.sendPendingReports(10, null, payload -> counts.add(payload.get("occurrences").getAsInt()));
        collector.sendPendingReports(10, null, payload -> counts.add(payload.get("occurrences").getAsInt()));
        assertThat(counts).containsExactly(2);
    }

    @Test
    void warnsOnceDuringStartupAndAgainOnReload() {
        var config = new YamlConfiguration();
        when(UltiTools.getInstance().getConfig()).thenReturn(config);
        var logger = UltiTools.getInstance().getLogger();
        String key = "ultipanel.logging.error-reporting.max-errors-per-batch";
        config.set(key, 0);

        collector.loadConfiguration();
        collector.init();
        verify(logger).warning(contains(key + "=0"));
        collector.loadConfiguration();
        verify(logger, times(2)).warning(contains(key + "=0"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"-1", "1.5", "2147483648", "not-a-number"})
    void invalidSamplingSettingsRetainThePreviousPolicy(String yaml) throws Exception {
        var config = new YamlConfiguration();
        when(UltiTools.getInstance().getConfig()).thenReturn(config);
        String count = "ultipanel.logging.error-reporting.sample-after-count";
        String rate = "ultipanel.logging.error-reporting.sample-rate";
        config.set(count, 1);
        config.set(rate, 0.0);
        collector.init();

        config.loadFromString("value: " + yaml);
        Object invalid = config.get("value");
        config.set(count, invalid);
        config.set(rate, invalid);
        collector.loadConfiguration();

        var logger = UltiTools.getInstance().getLogger();
        verify(logger).warning(contains(count + "=" + invalid + " must be a non-negative integer, using 1"));
        verify(logger).warning(contains(rate + "=" + invalid + " must be between 0 and 1, using 0.0"));
        var failure = new IllegalStateException("sampling");
        collector.reportError(failure, null, null);
        collector.reportError(failure, null, null);
        var reports = collector.drainErrors(10);
        assertThat(reports).hasSize(1);
        assertThat(reports.get(0).getAsJsonObject().get("occurrenceCount").getAsInt()).isOne();
    }

    @Test
    void invalidDedupWindowDoesNotPartiallyApplyReload() {
        var config = new YamlConfiguration();
        when(UltiTools.getInstance().getConfig()).thenReturn(config);
        config.set("ultipanel.logging.error-reporting.enabled", false);
        config.set("ultipanel.logging.error-reporting.dedup-window-seconds", 0);

        collector.loadConfiguration();
        collector.reportError(new IllegalStateException("report after invalid reload"), "Probe",
                TriggerContext.scheduled("dedup probe"));

        assertThat(collector.drainErrors(10)).hasSize(1);
    }

    @Nested
    @DisplayName("TriggerContext")
    class TriggerContextTests {

        @Test
        @DisplayName("command() captures player info as strings")
        void commandCapturesPlayerInfo() {
            Player mockPlayer = mock(Player.class);
            when(mockPlayer.getName()).thenReturn("Steve");
            java.util.UUID uuid = java.util.UUID.randomUUID();
            when(mockPlayer.getUniqueId()).thenReturn(uuid);

            TriggerContext ctx = TriggerContext.command(mockPlayer, "/uc msg Hello");

            assertThat(ctx.getTriggerType()).isEqualTo(TriggerContext.TriggerType.COMMAND);
            assertThat(ctx.getTriggerDetail()).isEqualTo("/uc msg Hello");
            assertThat(ctx.getPlayerName()).isEqualTo("Steve");
            assertThat(ctx.getPlayerUUID()).isEqualTo(uuid.toString());
        }

        @Test
        @DisplayName("command() with non-player sender has null player info")
        void commandNonPlayer() {
            CommandSender sender = mock(CommandSender.class);
            TriggerContext ctx = TriggerContext.command(sender, "/uc reload");

            assertThat(ctx.getTriggerType()).isEqualTo(TriggerContext.TriggerType.COMMAND);
            assertThat(ctx.getPlayerName()).isNull();
            assertThat(ctx.getPlayerUUID()).isNull();
        }

        @Test
        @DisplayName("event() creates event context")
        void eventContext() {
            TriggerContext ctx = TriggerContext.event("InventoryOpenEvent");
            assertThat(ctx.getTriggerType()).isEqualTo(TriggerContext.TriggerType.EVENT);
            assertThat(ctx.getTriggerDetail()).isEqualTo("InventoryOpenEvent");
        }

        @Test
        @DisplayName("aop() creates aop context")
        void aopContext() {
            TriggerContext ctx = TriggerContext.aop("MyService", "doStuff");
            assertThat(ctx.getTriggerType()).isEqualTo(TriggerContext.TriggerType.AOP);
            assertThat(ctx.getTriggerDetail()).isEqualTo("MyService.doStuff()");
        }

        @Test
        @DisplayName("scheduled() creates scheduled context")
        void scheduledContext() {
            TriggerContext ctx = TriggerContext.scheduled("AutoSave");
            assertThat(ctx.getTriggerType()).isEqualTo(TriggerContext.TriggerType.SCHEDULED);
        }

        @Test
        @DisplayName("uncaught() creates uncaught context")
        void uncaughtContext() {
            TriggerContext ctx = TriggerContext.uncaught("unknown");
            assertThat(ctx.getTriggerType()).isEqualTo(TriggerContext.TriggerType.UNCAUGHT);
        }
    }

    public static class FailingInnerCallback {
        @PostConstruct
        void start() {
            throw new IllegalStateException("inner callback failed");
        }
    }

    record DependentCallback(SimpleContainer container) {
        @PostConstruct
        void start() {
            container.getBean("failingInnerCallback");
        }
    }

    @Nested
    @DisplayName("reportError")
    class ReportErrorTests {

        @Test
        @DisplayName("reports a basic exception")
        void reportsBasicException() {
            RuntimeException ex = new RuntimeException("test error");
            collector.reportError(ex, "TestModule", TriggerContext.uncaught("test"));

            JsonArray errors = collector.drainErrors(10);
            assertThat(errors.size()).isEqualTo(1);

            JsonObject error = errors.get(0).getAsJsonObject();
            assertThat(error.get("message").getAsString()).isEqualTo("test error");
            assertThat(error.get("moduleName").getAsString()).isEqualTo("TestModule");
            assertThat(error.get("errorCode").getAsString()).isEqualTo("UNKNOWN");
            assertThat(error.get("triggerType").getAsString()).isEqualTo("UNCAUGHT");
            assertThat(error.get("fingerprint").getAsString()).isNotEmpty();
            assertThat(error.get("stackTrace").getAsString()).contains("RuntimeException");
            assertThat(error.get("occurrenceCount").getAsInt()).isEqualTo(1);
        }

        @Test
        void nestedPostConstructReportKeepsGuidanceOnce() {
            SimpleContainer container = new SimpleContainer();
            container.registerBean(FailingInnerCallback.class);
            var failure = assertThrows(ContainerException.class,
                    () -> container.registerSingleton("outer", new DependentCallback(container)));

            collector.reportError(failure, "FixtureModule", TriggerContext.uncaught("module initialization"));

            JsonObject report = collector.drainErrors(10).get(0).getAsJsonObject();
            String message = report.get("message").getAsString();
            String stack = report.get("stackTrace").getAsString();
            assertThat(message).contains(DependentCallback.class.getName() + "#start()");
            assertThat(message + "\n" + stack).containsOnlyOnce("How to fix:")
                    .containsOnlyOnce("Where to read:")
                    .contains(ErrorCode.BEAN_POST_CONSTRUCT_FAILED.getFixText());
            assertThat(stack).contains("ContainerException:", "ContainerBeanAssembly.invokePostConstructMethods");
            assertThat(report.get("errorCode").getAsString()).isEqualTo("ULTI-2009");
            assertThat(failure).hasCauseInstanceOf(java.lang.reflect.InvocationTargetException.class)
                    .hasRootCauseMessage("inner callback failed");
        }

        @Test
        @DisplayName("returns immediately when disabled")
        void returnsWhenDisabled() {
            setField(collector, "enabled", false);
            collector.reportError(new RuntimeException("test"), "Module", TriggerContext.uncaught("test"));
            JsonArray errors = collector.drainErrors(10);
            assertThat(errors.size()).isEqualTo(0);
        }

        @Test
        @DisplayName("returns immediately for null throwable")
        void returnsForNull() {
            collector.reportError(null, "Module", TriggerContext.uncaught("test"));
            JsonArray errors = collector.drainErrors(10);
            assertThat(errors.size()).isEqualTo(0);
        }

        @Test
        @DisplayName("captures UltiToolsException error code")
        void capturesErrorCode() {
            UltiToolsException ex = new TestUltiToolsException(ErrorCode.DATA_ACCESS_ERROR, "DB fail");
            collector.reportError(ex, "TestModule", TriggerContext.uncaught("test"));

            JsonArray errors = collector.drainErrors(10);
            assertThat(errors.get(0).getAsJsonObject().get("errorCode").getAsString())
                    .isEqualTo("ULTI-3000");
        }

        @Test
        @DisplayName("truncates long messages")
        void truncatesLongMessages() {
            StringBuilder longMsg = new StringBuilder();
            for (int i = 0; i < 600; i++) {
                longMsg.append("x");
            }
            RuntimeException ex = new RuntimeException(longMsg.toString());
            collector.reportError(ex, "Module", TriggerContext.uncaught("test"));

            JsonArray errors = collector.drainErrors(10);
            String message = errors.get(0).getAsJsonObject().get("message").getAsString();
            assertThat(message.length()).isLessThanOrEqualTo(500);
        }

        @Test
        void messageAndStackTruncationNeverSplitSurrogatePairs() {
            String emoji = new String(Character.toChars(0x1f600));
            String message = String.join("", java.util.Collections.nCopies(499, "m")) + emoji;
            IllegalStateException failure = new IllegalStateException(message);
            String prefix = failure.toString() + System.lineSeparator() + "\tat ";
            String frameClass = String.join("", java.util.Collections.nCopies(2047 - prefix.length(), "s"))
                    + emoji;
            failure.setStackTrace(new StackTraceElement[] {
                    new StackTraceElement(frameClass, "fail", "Fixture.java", 1)
            });
            collector.reportError(failure, null, null);

            JsonObject payload = collector.drainErrorReportPayloads(10).get(0);
            assertThat(payload.get("message").getAsString()).hasSize(499);
            String stack = payload.get("stackTrace").getAsString();
            assertThat(stack).hasSize(2047);
            assertThat(Character.isHighSurrogate(stack.charAt(stack.length() - 1))).isFalse();
        }

        @Test
        @DisplayName("captures player info from TriggerContext")
        void capturesPlayerInfo() {
            Player mockPlayer = mock(Player.class);
            when(mockPlayer.getName()).thenReturn("Alex");
            java.util.UUID uuid = java.util.UUID.randomUUID();
            when(mockPlayer.getUniqueId()).thenReturn(uuid);

            TriggerContext ctx = TriggerContext.command(mockPlayer, "/home set");
            collector.reportError(new RuntimeException("fail"), "Module", ctx);

            JsonArray errors = collector.drainErrors(10);
            JsonObject error = errors.get(0).getAsJsonObject();
            assertThat(error.get("playerName").getAsString()).isEqualTo("Alex");
            assertThat(error.get("playerUUID").getAsString()).isEqualTo(uuid.toString());
            assertThat(error.get("triggerType").getAsString()).isEqualTo("COMMAND");
            assertThat(error.get("triggerDetail").getAsString()).isEqualTo("/home set");
        }

        @Test
        @DisplayName("captures server state (memory)")
        void capturesServerState() {
            collector.reportError(new RuntimeException("fail"), "Module", TriggerContext.uncaught("test"));

            JsonArray errors = collector.drainErrors(10);
            JsonObject error = errors.get(0).getAsJsonObject();
            assertThat(error.get("serverMemoryPct").getAsDouble()).isGreaterThanOrEqualTo(0);
        }

        @Test
        @DisplayName("does not throw for any exception during reporting")
        void doesNotThrow() {
            assertDoesNotThrow(() ->
                    collector.reportError(new RuntimeException("test"), null, null));
        }
    }

    @Test
    @SuppressWarnings("PMD.AvoidAccessibilityAlteration")
    void queuedAcrossResetKeepsCountsWhenRetrySpansTwoWindows() throws Exception {
        var reset = ErrorReportCollector.class.getDeclaredMethod("resetDedupWindow");
        reset.setAccessible(true);
        var failure = new IllegalStateException("retry");
        var counts = new ArrayList<Integer>();
        collector.reportError(failure, null, null);
        collector.sendPendingReports(10, null, payload -> false);
        reset.invoke(collector);
        collector.reportError(failure, null, null);
        reset.invoke(collector);

        collector.sendPendingReports(10, null, payload -> counts.add(payload.get("occurrences").getAsInt()));
        collector.reportError(failure, null, null);
        collector.sendPendingReports(10, null, payload -> counts.add(payload.get("occurrences").getAsInt()));
        reset.invoke(collector);
        collector.sendPendingReports(10, null, payload -> counts.add(payload.get("occurrences").getAsInt()));
        assertThat(counts.stream().mapToInt(Integer::intValue).sum()).as("delivered counts %s", counts).isEqualTo(3);
    }

    @Test
    void queuedAcrossResetKeepsCountsBeyondDirectDrainLimit() {
        var failure = createExceptionAtLine("queued", 42);
        collector.reportError(failure, null, null);
        collector.reportError(failure, null, null);
        collector.reportError(createExceptionAtLine("other", 43), null, null);
        clearDedupMap(collector);
        collector.reportError(failure, null, null);
        clearDedupMap(collector);

        // A one-report drain inspects only the first two entries.
        assertThat(collector.drainErrors(1).get(0).getAsJsonObject().get("occurrenceCount").getAsInt()).isEqualTo(2);
        collector.reportError(failure, null, null);
        var remaining = collector.drainErrors(10);
        assertThat(remaining.get(0).getAsJsonObject().get("occurrenceCount").getAsInt()).isEqualTo(2);
    }

    @Test
    void queuedAcrossResetIsKnownAfterDrain() {
        var failure = new IllegalStateException("queued");
        collector.reportError(failure, null, null);
        clearDedupMap(collector);

        assertThat(collector.drainErrors(10)).hasSize(1);
        collector.reportError(failure, null, null);
        assertThat(collector.drainErrors(10)).isEmpty();
    }

    @Test
    void queuedAcrossResetIsKnownAfterSuccessfulRetry() {
        var failure = new IllegalStateException("retry");
        collector.reportError(failure, "Probe", null);
        collector.sendPendingReports(10, null, payload -> false);
        clearDedupMap(collector);

        var sent = new ArrayList<JsonObject>();
        collector.sendPendingReports(10, null, sent::add);
        collector.reportError(failure, "Probe", null);
        collector.sendPendingReports(10, null, sent::add);
        assertThat(sent).hasSize(1);
    }

    @Test
    void queuedAcrossResetKeepsNewerCountsDuringHandoff() {
        var failure = new IllegalStateException("in flight");
        collector.reportError(failure, null, null);
        collector.sendPendingReports(10, null, payload -> {
            clearDedupMap(collector);
            collector.reportError(failure, null, null);
            return true;
        });
        collector.reportError(failure, null, null);

        var counts = new ArrayList<Integer>();
        collector.sendPendingReports(10, null, payload -> counts.add(payload.get("occurrences").getAsInt()));
        assertThat(counts).containsExactly(2);
    }

    @Nested
    @DisplayName("Deduplication")
    class DedupTests {

        @Test
        @DisplayName("same exception deduplicates within window")
        void sameExceptionDeduplicates() {
            RuntimeException ex = createExceptionAtLine("test", 42);
            collector.reportError(ex, "Module", TriggerContext.uncaught("test"));
            collector.reportError(ex, "Module", TriggerContext.uncaught("test"));
            collector.reportError(ex, "Module", TriggerContext.uncaught("test"));

            JsonArray errors = collector.drainErrors(10);
            assertThat(errors.size()).isEqualTo(1);
            assertThat(errors.get(0).getAsJsonObject().get("occurrenceCount").getAsInt()).isEqualTo(3);
        }

        @Test
        @DisplayName("different exceptions create separate entries")
        void differentExceptionsNotDeduped() {
            collector.reportError(createExceptionAtLine("error1", 10), "Module", TriggerContext.uncaught("test"));
            collector.reportError(createExceptionAtLine("error2", 20), "Module", TriggerContext.uncaught("test"));

            JsonArray errors = collector.drainErrors(10);
            assertThat(errors.size()).isEqualTo(2);
        }

        @Test
        @DisplayName("drainErrors merges same fingerprint in queue")
        void drainMergesSameFingerprint() {
            // Report same error, then clear dedup map, then report again
            RuntimeException ex = createExceptionAtLine("test", 42);
            collector.reportError(ex, "Module", TriggerContext.uncaught("test"));

            // Force clear dedup map (simulating window reset)
            clearDedupMap(collector);

            collector.reportError(ex, "Module", TriggerContext.uncaught("test"));

            // Both should be in queue, drain should merge them
            JsonArray errors = collector.drainErrors(10);
            assertThat(errors.size()).isEqualTo(1);
            assertThat(errors.get(0).getAsJsonObject().get("occurrenceCount").getAsInt()).isEqualTo(2);
        }
    }

    @Nested
    @DisplayName("Rate limiting")
    class RateLimitTests {

        @Test
        @DisplayName("drainErrors returns at most maxErrorsPerBatch")
        void maxErrorsPerBatch() {
            setField(collector, "maxErrorsPerBatch", 3);

            for (int i = 0; i < 10; i++) {
                collector.reportError(createExceptionAtLine("error" + i, i), "Module",
                        TriggerContext.uncaught("test"));
            }

            JsonArray errors = collector.drainErrors(100);
            assertThat(errors.size()).isLessThanOrEqualTo(3);
        }

        @Test
        @DisplayName("a full drain leaves every remaining report in the queue")
        void fullDrainPreservesEveryReport() {
            setField(collector, "maxErrorsPerBatch", 2);

            for (int index = 0; index < 5; index++) {
                collector.reportError(createExceptionAtLine("error" + index, index), "Module",
                        TriggerContext.uncaught("test"));
            }

            List<String> messages = new ArrayList<>();
            for (int batch = 0; batch < 3; batch++) {
                JsonArray errors = collector.drainErrors(100);
                assertThat(errors.size()).isLessThanOrEqualTo(2);
                errors.forEach(error -> messages.add(error.getAsJsonObject().get("message").getAsString()));
            }
            assertThat(messages).containsExactlyInAnyOrder("error0", "error1", "error2", "error3", "error4");
        }

        @Test
        @DisplayName("errors sorted by count descending")
        void sortedByCount() {
            RuntimeException frequent = createExceptionAtLine("frequent", 10);
            RuntimeException rare = createExceptionAtLine("rare", 20);

            // Make 'frequent' have higher count
            collector.reportError(frequent, "Module", TriggerContext.uncaught("test"));
            collector.reportError(frequent, "Module", TriggerContext.uncaught("test"));
            collector.reportError(frequent, "Module", TriggerContext.uncaught("test"));
            collector.reportError(rare, "Module", TriggerContext.uncaught("test"));

            JsonArray errors = collector.drainErrors(10);
            assertThat(errors.size()).isEqualTo(2);
            // First should be the frequent one
            assertThat(errors.get(0).getAsJsonObject().get("occurrenceCount").getAsInt())
                    .isGreaterThan(errors.get(1).getAsJsonObject().get("occurrenceCount").getAsInt());
        }
    }

    @Nested
    @DisplayName("Sampling")
    class SamplingTests {

        @Test
        @DisplayName("accepts all before sampleAfterCount")
        void acceptsAllBefore() {
            setField(collector, "sampleAfterCount", 5);

            RuntimeException ex = createExceptionAtLine("test", 42);
            for (int i = 0; i < 5; i++) {
                collector.reportError(ex, "Module", TriggerContext.uncaught("test"));
            }

            JsonArray errors = collector.drainErrors(10);
            assertThat(errors.size()).isEqualTo(1);
            assertThat(errors.get(0).getAsJsonObject().get("occurrenceCount").getAsInt()).isEqualTo(5);
        }

        @Test
        @DisplayName("sampling reduces reports after threshold")
        void samplingReduces() {
            setField(collector, "sampleAfterCount", 5);
            setField(collector, "sampleRate", 0.0); // 0% sample rate = reject all after threshold

            for (int i = 0; i < 20; i++) {
                RuntimeException ex = createExceptionAtLine("test", 42);
                collector.reportError(ex, "Module", TriggerContext.uncaught("test"));
            }

            // After 5 occurrences, all should be rejected (0% sample rate)
            // So the dedup count stays at 5
            JsonArray errors = collector.drainErrors(10);
            assertThat(errors.size()).isEqualTo(1);
            assertThat(errors.get(0).getAsJsonObject().get("occurrenceCount").getAsInt()).isEqualTo(5);
        }
    }

    @Nested
    @DisplayName("drainErrors")
    class DrainTests {

        @Test
        @DisplayName("returns empty array when disabled")
        void emptyWhenDisabled() {
            collector.reportError(new RuntimeException("test"), "Module", TriggerContext.uncaught("test"));
            setField(collector, "enabled", false);

            JsonArray errors = collector.drainErrors(10);
            assertThat(errors.size()).isEqualTo(0);
        }

        @Test
        @DisplayName("returns empty array when queue is empty")
        void emptyWhenNoErrors() {
            JsonArray errors = collector.drainErrors(10);
            assertThat(errors.size()).isEqualTo(0);
        }

        @Test
        @DisplayName("drains all available errors when under limit")
        void drainsAll() {
            collector.reportError(createExceptionAtLine("a", 1), "Module", TriggerContext.uncaught("test"));
            collector.reportError(createExceptionAtLine("b", 2), "Module", TriggerContext.uncaught("test"));

            JsonArray errors = collector.drainErrors(10);
            assertThat(errors.size()).isEqualTo(2);

            // Second drain should be empty
            JsonArray errors2 = collector.drainErrors(10);
            assertThat(errors2.size()).isEqualTo(0);
        }
    }

    @Nested
    @DisplayName("JSON output")
    class JsonTests {

        @Test
        @DisplayName("JSON contains all expected fields")
        void jsonHasAllFields() {
            Player mockPlayer = mock(Player.class);
            when(mockPlayer.getName()).thenReturn("Steve");
            when(mockPlayer.getUniqueId()).thenReturn(java.util.UUID.randomUUID());

            TriggerContext ctx = TriggerContext.command(mockPlayer, "/test cmd");
            collector.reportError(new RuntimeException("test msg"), "TestModule", ctx);

            JsonArray errors = collector.drainErrors(10);
            JsonObject error = errors.get(0).getAsJsonObject();

            assertThat(error.has("fingerprint")).isTrue();
            assertThat(error.has("errorCode")).isTrue();
            assertThat(error.has("message")).isTrue();
            assertThat(error.has("stackTrace")).isTrue();
            assertThat(error.has("moduleName")).isTrue();
            assertThat(error.has("className")).isTrue();
            assertThat(error.has("methodName")).isTrue();
            assertThat(error.has("triggerType")).isTrue();
            assertThat(error.has("triggerDetail")).isTrue();
            assertThat(error.has("playerName")).isTrue();
            assertThat(error.has("playerUUID")).isTrue();
            assertThat(error.has("serverTPS")).isTrue();
            assertThat(error.has("serverMemoryPct")).isTrue();
            assertThat(error.has("playerCount")).isTrue();
            assertThat(error.has("occurrenceCount")).isTrue();
            assertThat(error.has("timestamp")).isTrue();
            assertThat(error.has("isFramework")).isTrue();
        }
    }

    @Nested
    @DisplayName("isFramework classification")
    class IsFrameworkTests {

        @Test
        @DisplayName("framework error: null module name with framework stack trace")
        void frameworkErrorNullModule() {
            RuntimeException ex = new RuntimeException("framework error");
            ex.setStackTrace(new StackTraceElement[]{
                    new StackTraceElement("com.ultikits.ultitools.manager.PluginManager",
                            "loadPlugin", "PluginManager.java", 42),
                    new StackTraceElement("com.ultikits.ultitools.UltiTools",
                            "onEnable", "UltiTools.java", 100)
            });
            collector.reportError(ex, null, TriggerContext.uncaught("test"));

            JsonArray errors = collector.drainErrors(10);
            assertThat(errors.get(0).getAsJsonObject().get("isFramework").getAsBoolean()).isTrue();
        }

        @Test
        @DisplayName("framework error: empty module name with framework stack trace")
        void frameworkErrorEmptyModule() {
            RuntimeException ex = new RuntimeException("framework error");
            ex.setStackTrace(new StackTraceElement[]{
                    new StackTraceElement("com.ultikits.ultitools.aop.ExceptionInterceptor",
                            "intercept", "ExceptionInterceptor.java", 50)
            });
            collector.reportError(ex, "", TriggerContext.uncaught("test"));

            JsonArray errors = collector.drainErrors(10);
            assertThat(errors.get(0).getAsJsonObject().get("isFramework").getAsBoolean()).isTrue();
        }

        @Test
        @DisplayName("framework error: 'UltiTools' module name with framework stack trace")
        void frameworkErrorUltiToolsModule() {
            RuntimeException ex = new RuntimeException("framework error");
            ex.setStackTrace(new StackTraceElement[]{
                    new StackTraceElement("com.ultikits.ultitools.commands.UltiToolsCommands",
                            "execute", "UltiToolsCommands.java", 10)
            });
            collector.reportError(ex, "UltiTools", TriggerContext.uncaught("test"));

            JsonArray errors = collector.drainErrors(10);
            assertThat(errors.get(0).getAsJsonObject().get("isFramework").getAsBoolean()).isTrue();
        }

        @Test
        @DisplayName("module error: named module with module stack trace")
        void moduleErrorNamedModule() {
            RuntimeException ex = new RuntimeException("module error");
            ex.setStackTrace(new StackTraceElement[]{
                    new StackTraceElement("com.ultikits.plugins.ultichat.ChatListener",
                            "onChat", "ChatListener.java", 30),
                    new StackTraceElement("org.bukkit.plugin.EventExecutor",
                            "execute", "EventExecutor.java", 10)
            });
            collector.reportError(ex, "UltiChat", TriggerContext.event("AsyncPlayerChatEvent"));

            JsonArray errors = collector.drainErrors(10);
            assertThat(errors.get(0).getAsJsonObject().get("isFramework").getAsBoolean()).isFalse();
        }

        @Test
        @DisplayName("module error: named module even with framework stack trace")
        void moduleErrorNamedModuleFrameworkStack() {
            RuntimeException ex = new RuntimeException("module error from framework stack");
            ex.setStackTrace(new StackTraceElement[]{
                    new StackTraceElement("com.ultikits.ultitools.manager.PluginManager",
                            "loadPlugin", "PluginManager.java", 42)
            });
            collector.reportError(ex, "UltiChat", TriggerContext.uncaught("test"));

            JsonArray errors = collector.drainErrors(10);
            // Module name is not "UltiTools"/null/empty, so not framework
            assertThat(errors.get(0).getAsJsonObject().get("isFramework").getAsBoolean()).isFalse();
        }

        @Test
        @DisplayName("module error: UltiTools module name but non-framework stack trace")
        void ultiToolsModuleWithExternalStack() {
            RuntimeException ex = new RuntimeException("external stack error");
            ex.setStackTrace(new StackTraceElement[]{
                    new StackTraceElement("org.bukkit.craftbukkit.CraftServer",
                            "dispatchCommand", "CraftServer.java", 100)
            });
            collector.reportError(ex, "UltiTools", TriggerContext.uncaught("test"));

            JsonArray errors = collector.drainErrors(10);
            // Module is "UltiTools" but top stack is not com.ultikits.ultitools.*
            assertThat(errors.get(0).getAsJsonObject().get("isFramework").getAsBoolean()).isFalse();
        }

        @Test
        @DisplayName("framework error with empty stack trace defaults to true when module is framework")
        void frameworkErrorEmptyStackTrace() {
            RuntimeException ex = new RuntimeException("no stack");
            ex.setStackTrace(new StackTraceElement[0]);
            collector.reportError(ex, "UltiTools", TriggerContext.uncaught("test"));

            JsonArray errors = collector.drainErrors(10);
            assertThat(errors.get(0).getAsJsonObject().get("isFramework").getAsBoolean()).isTrue();
        }
    }

    @Nested
    @DisplayName("Queue overflow")
    class QueueOverflowTests {

        @Test
        void pendingRetryStillCountsTowardTheQueueBound() {
            for (int index = 0; index < 200; index++) {
                collector.reportError(createExceptionAtLine("initial " + index, index), null, null);
            }
            collector.sendPendingReports(10, null, payload -> false);
            collector.reportError(createExceptionAtLine("overflow", 200), null, null);

            var sent = new ArrayList<String>();
            for (int batch = 0; batch < 21; batch++) {
                collector.sendPendingReports(10, null, payload -> sent.add(payload.get("message").getAsString()));
            }
            assertThat(sent).hasSize(200).doesNotHaveDuplicates().doesNotContain("overflow");
        }

        @Test
        @ResourceLock(Resources.SYSTEM_ERR)
        void linkChangeClearsPendingRetryWithoutDrainingThroughTheOldConnection() {
            Object previousLink = new Object();
            var link = new AtomicReference<>(previousLink);
            var scoped = new ErrorReportCollector(link::get);
            scoped.reportError(createExceptionAtLine("old link", 1), null, null);
            scoped.sendPendingReports(10, previousLink, payload -> false);

            var console = new ByteArrayOutputStream();
            var previous = System.err;
            try (var stderr = new PrintStream(console, true, StandardCharsets.UTF_8)) {
                System.setErr(stderr);
                link.set(new Object());
                scoped.reportError(createExceptionAtLine("new link", 2), null, null);
            } finally {
                System.setErr(previous);
            }

            var sent = new ArrayList<String>();
            scoped.sendPendingReports(10, previousLink, payload -> sent.add(payload.get("message").getAsString()));
            assertThat(sent).isEmpty();
            scoped.sendPendingReports(10, link.get(), payload -> sent.add(payload.get("message").getAsString()));
            assertThat(sent).containsExactly("new link");
            assertThat(console.toString(StandardCharsets.UTF_8).lines()).containsExactly(
                    "[UltiPanel] ErrorReportCollector: Discarded 1 unsent error reports because the cloud link changed or was cleared");
        }

        @Test
        @DisplayName("rejects errors when queue is full")
        void rejectsWhenQueueFull() {
            // Fill the queue to MAX_QUEUE_SIZE (200)
            for (int i = 0; i < 200; i++) {
                collector.reportError(createExceptionAtLine("error" + i, i), "Module",
                        TriggerContext.uncaught("test"));
            }

            // The total queue size stays bounded.
            collector.reportError(createExceptionAtLine("overflow", 999), "Module",
                    TriggerContext.uncaught("test"));

            // Drain all and count unique entries
            JsonArray errors = collector.drainErrors(200);
            // Should not exceed 200 (some may be less due to maxErrorsPerBatch limit)
            assertThat(errors.size()).isLessThanOrEqualTo(200);
        }

        @Test
        @ResourceLock(Resources.SYSTEM_ERR)
        void logsQueueOverflowWithoutWaitingForADrain() {
            for (int index = 0; index < 200; index++) {
                collector.reportError(createExceptionAtLine("initial", index), null, null);
            }

            var captured = new ByteArrayOutputStream();
            var previous = System.err;
            try (var stderr = new PrintStream(captured, true, StandardCharsets.UTF_8)) {
                System.setErr(stderr);
                collector.reportError(createExceptionAtLine("overflow", 200), null, null);
            } finally {
                System.setErr(previous);
            }
            assertThat(captured.toString(StandardCharsets.UTF_8).lines())
                    .containsExactly("[UltiPanel] ErrorReportCollector: Dropped 1 error reports because the queue was full");
        }

        @Test
        @ResourceLock(Resources.SYSTEM_ERR)
        void dedupWindowResetLogsTrailingDropsEvenWithoutNewReportsOrDrains() throws Exception {
            var elapsed = new AtomicLong();
            collector = new ErrorReportCollector(elapsed::get);
            for (int index = 0; index < 200; index++) {
                collector.reportError(createExceptionAtLine("initial", index), null, null);
            }

            var captured = new ByteArrayOutputStream();
            var previous = System.err;
            try (var stderr = new PrintStream(captured, true, StandardCharsets.UTF_8)) {
                System.setErr(stderr);
                collector.reportError(createExceptionAtLine("overflow", 200), null, null);
                collector.reportError(createExceptionAtLine("trailing", 201), null, null);
                collector.reportError(createExceptionAtLine("trailing", 202), null, null);
                assertThat(captured.toString(StandardCharsets.UTF_8).lines()).hasSize(1);
                elapsed.set(TimeUnit.SECONDS.toNanos(300));
                resetWindow();
                resetWindow();
            } finally {
                System.setErr(previous);
            }
            assertThat(captured.toString(StandardCharsets.UTF_8).lines())
                    .containsExactly("[UltiPanel] ErrorReportCollector: Dropped 1 error reports because the queue was full",
                            "[UltiPanel] ErrorReportCollector: Dropped 2 error reports because the queue was full");
        }

        @Test
        @ResourceLock(Resources.SYSTEM_ERR)
        void logsAdmissionAndRequeueDropsUnderOneRateLimit() {
            var elapsed = new AtomicLong();
            collector = new ErrorReportCollector(elapsed::get);
            setField(collector, "maxErrorsPerBatch", 2);
            var queue = spy(new ConcurrentLinkedQueue<ErrorReportCollector.ErrorReport>());
            setField(collector, "errorQueue", queue);
            for (int index = 0; index < 200; index++) {
                collector.reportError(createExceptionAtLine("initial", index), null, null);
            }

            var polls = new AtomicInteger();
            doAnswer(call -> {
                var report = call.callRealMethod();
                if (polls.incrementAndGet() == 4) {
                    for (int index = 200; index < 204; index++) {
                        collector.reportError(createExceptionAtLine("refill", index), null, null);
                    }
                }
                return report;
            }).when(queue).poll();

            var captured = new ByteArrayOutputStream();
            var previous = System.err;
            try (var stderr = new PrintStream(captured, true, StandardCharsets.UTF_8)) {
                System.setErr(stderr);
                collector.reportError(createExceptionAtLine("overflow", 999), null, null);
                assertThat(captured.toString(StandardCharsets.UTF_8).lines()).hasSize(1);
                assertThat(collector.drainErrors(2).size()).isEqualTo(2);
                assertThat(queue).hasSize(200);
                elapsed.set(TimeUnit.MILLISECONDS.toNanos(999));
                assertThat(collector.drainErrors(2).size()).isEqualTo(2);
                assertThat(captured.toString(StandardCharsets.UTF_8).lines()).hasSize(1);
                elapsed.set(TimeUnit.SECONDS.toNanos(1));
                assertThat(collector.drainErrors(2).size()).isEqualTo(2);
            } finally {
                System.setErr(previous);
            }
            assertThat(captured.toString(StandardCharsets.UTF_8).lines())
                    .containsExactly("[UltiPanel] ErrorReportCollector: Dropped 1 error reports because the queue was full",
                            "[UltiPanel] ErrorReportCollector: Dropped 2 error reports because the queue was full");
        }
    }

    @Nested
    @DisplayName("Stack trace formatting")
    class StackTraceTests {

        @Test
        @DisplayName("includes cause chain in stack trace")
        void includesCauseChain() {
            RuntimeException cause = new RuntimeException("root cause");
            cause.setStackTrace(new StackTraceElement[]{
                    new StackTraceElement("com.example.DataAccess", "query", "DataAccess.java", 50)
            });
            RuntimeException ex = new RuntimeException("wrapper error", cause);
            ex.setStackTrace(new StackTraceElement[]{
                    new StackTraceElement("com.example.Service", "handle", "Service.java", 20)
            });

            collector.reportError(ex, "Module", TriggerContext.uncaught("test"));

            JsonArray errors = collector.drainErrors(10);
            String stackTrace = errors.get(0).getAsJsonObject().get("stackTrace").getAsString();
            assertThat(stackTrace).contains("wrapper error");
            assertThat(stackTrace).contains("Caused by");
            assertThat(stackTrace).contains("root cause");
        }

        @Test
        @DisplayName("truncates stack trace to max length")
        void truncatesStackTrace() {
            RuntimeException ex = new RuntimeException("deep stack");
            StackTraceElement[] frames = new StackTraceElement[100];
            for (int i = 0; i < 100; i++) {
                frames[i] = new StackTraceElement(
                        "com.example.very.long.package.name.Class" + i,
                        "veryLongMethodNameThatTakesUpLotsOfSpace" + i,
                        "VeryLongFileName" + i + ".java", i);
            }
            ex.setStackTrace(frames);

            collector.reportError(ex, "Module", TriggerContext.uncaught("test"));

            JsonArray errors = collector.drainErrors(10);
            String stackTrace = errors.get(0).getAsJsonObject().get("stackTrace").getAsString();
            assertThat(stackTrace.length()).isLessThanOrEqualTo(2048);
        }
    }

    // ===== Test helpers =====

    /**
     * Concrete UltiToolsException for testing.
     */
    private static class TestUltiToolsException extends UltiToolsException {
        TestUltiToolsException(ErrorCode errorCode, String message) {
            super(errorCode, message);
        }
    }

    /**
     * Create an exception with a predictable stack trace for fingerprinting.
     */
    private RuntimeException createExceptionAtLine(String message, int pseudoLine) {
        RuntimeException ex = new RuntimeException(message);
        ex.setStackTrace(new StackTraceElement[]{
                new StackTraceElement("com.test.TestClass", "method" + pseudoLine, "TestClass.java", pseudoLine),
                new StackTraceElement("com.test.TestClass", "caller", "TestClass.java", 100),
                new StackTraceElement("com.test.TestClass", "main", "TestClass.java", 200)
        });
        return ex;
    }

    /**
     * Set a private field via reflection.
     */
    @SuppressWarnings({"PMD.AvoidAccessibilityAlteration", "PMD.AvoidThrowingRawExceptionTypes"})
    private void setField(Object obj, String fieldName, Object value) {
        try {
            Field field = obj.getClass().getDeclaredField(fieldName);
            field.setAccessible(true);
            field.set(obj, value);
        } catch (Exception e) {
            throw new RuntimeException("Failed to set field " + fieldName, e);
        }
    }

    /**
     * Clear the dedup map (simulates window reset).
     */
    @SuppressWarnings({"PMD.AvoidAccessibilityAlteration", "unchecked", "PMD.AvoidThrowingRawExceptionTypes"})
    private void clearDedupMap(ErrorReportCollector collector) {
        try {
            Field field = ErrorReportCollector.class.getDeclaredField("dedupMap");
            field.setAccessible(true);
            ((ConcurrentHashMap<String, ?>) field.get(collector)).clear();
        } catch (Exception e) {
            throw new RuntimeException("Failed to clear dedup map", e);
        }
    }
}
