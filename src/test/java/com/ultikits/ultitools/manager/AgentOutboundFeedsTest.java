package com.ultikits.ultitools.manager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.lenient;

import java.lang.reflect.Field;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockbukkit.mockbukkit.MockBukkit;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.contract.ContractFixtures;
import com.ultikits.ultitools.utils.MockBukkitHelper;
import com.ultikits.ultitools.utils.TestHelper;
import com.ultikits.ultitools.websocket.CloudChannel;
import com.ultikits.ultitools.websocket.CloudLimits;

/**
 * {@link AgentOutboundFeeds} without a connection (plan 22-22 fix): the main-thread sampler of the v2 session.
 * MockBukkit treats the test thread as the server thread.
 */
@DisplayName("AgentOutboundFeeds: the v2 main-thread sampler")
@SuppressWarnings("PMD.AvoidAccessibilityAlteration") // the test clears the UltiTools singleton
@ExtendWith(TestHelper.UltiToolsStateExtension.class)
class AgentOutboundFeedsTest {

    @BeforeEach
    void setUp() {
        MockBukkitHelper.ensureCleanState();
        MockBukkit.mock();
        final Logger logger = Logger.getLogger("AgentOutboundFeedsTest");
        TestHelper.mockUltiToolsInstance(plugin -> lenient().when(plugin.getLogger()).thenReturn(logger));
    }

    @AfterEach
    void tearDown() throws Exception {
        MockBukkitHelper.safeUnmock();
        Field instance = UltiTools.class.getDeclaredField("ultiTools");
        instance.setAccessible(true);
        instance.set(null, null);
    }

    private static AgentOutboundFeeds feeds(final ServerMonitorManager monitor) {
        var feeds = new AgentOutboundFeeds(() -> monitor, () -> true, () -> false, () -> false, () -> null,
                System::currentTimeMillis, Runnable::run, targets -> { });
        feeds.established(new RecordingChannel(), Runnable::run, false);
        return feeds;
    }

    @Test
    void onlyPanelSnapshotsPauseWhenOfflineOrDisabledAndEachWelcomeSamplesFirst() {
        var enabled = new AtomicBoolean(true);
        var now = new AtomicLong(1000);
        var monitor = org.mockito.Mockito.spy(new ServerMonitorManager(now::get, () -> false));
        var feeds = new AgentOutboundFeeds(() -> monitor, enabled::get, () -> false, () -> false,
                () -> null, () -> 1000L, Runnable::run, targets -> { });
        var channel = new RecordingChannel();
        try {
            feeds.established(channel, Runnable::run, false);
            org.mockito.Mockito.verify(monitor).sampleAndPublishState();
            feeds.mainThreadSecond();
            enabled.set(false);
            org.mockito.Mockito.clearInvocations(monitor);
            for (int i = 0; i < 60; i++) {
                now.addAndGet(2000);
                feeds.mainThreadSecond();
                feeds.agentSecond();
            }
            assertThat(monitor.getCurrentTPS()).isEqualTo(10.0);
            feeds.closed(channel);
            enabled.set(true);
            for (int i = 0; i < 60; i++) {
                now.addAndGet(1000);
                feeds.mainThreadSecond();
            }
            assertThat(monitor.getCurrentTPS()).isEqualTo(20.0);
            org.mockito.Mockito.verify(monitor, org.mockito.Mockito.never()).sampleAndPublishState();
            org.mockito.Mockito.clearInvocations(monitor);
            feeds.established(new RecordingChannel(), Runnable::run, false);
            var order = org.mockito.Mockito.inOrder(monitor);
            order.verify(monitor).sampleAndPublishState();
            order.verify(monitor, org.mockito.Mockito.atLeastOnce()).currentStateSnapshot();
        } finally {
            feeds.shutdown();
        }
    }

    @Test
    void brokenTracesAndOtherFeedErrorsCannotCancelTheTicker() {
        var messages = new ArrayList<String>();
        var channel = new RecordingChannel() {
            @Override public boolean send(String type, JsonObject payload) {
                payload.getAsJsonArray("lines").forEach(line ->
                        messages.add(line.getAsJsonObject().get("message").getAsString()));
                return true;
            }
        };
        var feeds = new AgentOutboundFeeds(() -> null, () -> false, () -> true, () -> true,
                () -> { throw new AssertionError("unavailable error collector"); },
                () -> 1000L, null, targets -> { });
        try {
            feeds.established(channel, Runnable::run, true);
            var capture = logHandler();
            for (Error error : List.of(new NoClassDefFoundError(), new StackOverflowError())) {
                var bad = new LogRecord(Level.WARNING, "bad");
                bad.setThrown(new RuntimeException() {
                    @Override public String getMessage() { throw error; }
                });
                capture.publish(bad);
                feeds.agentSecond(channel);
            }
            capture.publish(new LogRecord(Level.INFO, "next"));
            feeds.agentSecond(channel);
            assertThat(messages).containsExactly("bad\n[stack trace unavailable]",
                    "bad\n[stack trace unavailable]", "next");
        } finally {
            feeds.shutdown();
        }
    }

    @Test
    void overLimitSkipsBothJulFormattingAndStackRenderingButCountsEveryDrop() {
        var renders = new AtomicInteger();
        var formats = new AtomicInteger();
        var record = new LogRecord(Level.WARNING, "message {0}");
        record.setParameters(new Object[]{new Object() {
            @Override public String toString() { formats.incrementAndGet(); return "text"; }
        }});
        record.setThrown(new IllegalStateException() {
            @Override public void printStackTrace(java.io.PrintWriter out) {
                renders.incrementAndGet();
                out.println("trace");
            }
        });
        var feeds = new AgentOutboundFeeds(() -> null, () -> false, () -> true, () -> false,
                () -> null, () -> 1000L, null, targets -> { });
        var channel = new RecordingChannel();
        try {
            feeds.established(channel, Runnable::run, true);
            var capture = logHandler();
            int burst = channel.limits().logBurst();
            for (int i = 0; i < burst + 13; i++) {
                capture.publish(record);
            }
            feeds.agentSecond();
            assertThat(feeds.logBatcher().droppedByRateLimit()).isEqualTo(13);
            assertThat(renders.get()).isEqualTo(burst);
            assertThat(formats.get()).isEqualTo(burst);
        } finally {
            feeds.shutdown();
        }
    }

    @Test
    void queuedReplayContinuesWhileFullBatchesFitTheRateLimit() {
        var now = new AtomicLong(10_000);
        var tasks = new ArrayDeque<Runnable>();
        var sent = new AtomicInteger();
        var welcome = ContractFixtures
                .object("fixtures/agent/welcome/valid/default-limits.json")
                .getAsJsonObject("payload").getAsJsonObject("limits");
        welcome.getAsJsonObject("log").addProperty("batchMaxLines", 1);
        var negotiated = CloudLimits.fromWelcome(welcome);
        var channel = new RecordingChannel() {
            @Override public CloudLimits limits() { return negotiated; }
            @Override public boolean send(String type, JsonObject payload) {
                assertThat(payload.getAsJsonArray("lines").size()).isOne();
                sent.incrementAndGet();
                return true;
            }
        };
        AgentOutboundFeeds feeds = new AgentOutboundFeeds(() -> null, () -> false, () -> true, () -> false,
                () -> null, now::get, null, targets -> { });
        try {
            captureStartupLines(2000);
            feeds.established(channel, tasks::add, true);
            assertThat(tasks).hasSize(1);
            for (int second = 0; second < 40; second++) {
                if (second > 0) {
                    now.addAndGet(1000);
                    feeds.agentSecond(channel);
                }
                int remaining = negotiated.logRatePerSec();
                while (!tasks.isEmpty()) {
                    assertThat(remaining--).isPositive();
                    tasks.removeFirst().run();
                }
                assertThat(sent.get()).isEqualTo(negotiated.logRatePerSec() * (second + 1));
            }
        } finally {
            feeds.shutdown();
            EarlyLogCapture.release();
        }
    }

    @Test
    @DisplayName("construction rejects a null snapshot audit callback")
    void rejectsNullSnapshotReadAtConstruction() {
        assertThatThrownBy(() -> new AgentOutboundFeeds(() -> null, () -> true, () -> false, () -> false,
                () -> null, System::currentTimeMillis, Runnable::run, null))
                .isInstanceOf(NullPointerException.class)
                .hasMessage("snapshotRead");
    }

    @Test
    @DisplayName("the first sample after a late first connection measures 20 ticks, not the time since enable")
    void firstSampleIgnoresTheIdleGapSinceTheMonitorWasCreated() throws Exception {
        var now = new AtomicLong();
        var monitor = new ServerMonitorManager(now::get, () -> false);
        now.addAndGet(60_000);
        var feeds = feeds(monitor);
        TestMainThread.runOffTheMainThread(() -> assertThat(monitor.getCurrentTPS()).isEqualTo(20.0));

        feeds.mainThreadSecond();
        assertThat(monitor.getCurrentTPS()).isEqualTo(20.0);
        now.addAndGet(1_050);
        TestMainThread.runOffTheMainThread(() -> assertThat(monitor.getCurrentTPS()).isEqualTo(20.0));

        now.addAndGet(950);
        feeds.mainThreadSecond();
        assertThat(monitor.getCurrentTPS()).as("a 2 s gap between runs").isEqualTo(10.0);
    }

    @Test
    void tpsFallsWhileTheServerThreadIsBlocked() throws Exception {
        var now = new AtomicLong();
        var monitor = new ServerMonitorManager(now::get, () -> false);
        var feeds = feeds(monitor);
        feeds.mainThreadSecond();
        for (int i = 0; i < 9; i++) {
            now.addAndGet(1_000);
            feeds.mainThreadSecond();
        }

        var readings = new ArrayList<Double>();
        TestMainThread.runOffTheMainThread(() -> {
            for (int i = 0; i < 10; i++) {
                now.addAndGet(1_000);
                readings.add(monitor.getCurrentTPS());
            }
        });
        assertThat(readings.getFirst()).isEqualTo(20.0);
        assertThat(readings.get(4)).isLessThan(20.0);
        assertThat(readings.getLast()).isLessThan(readings.get(4));
        feeds.mainThreadSecond();
        assertThat(monitor.getCurrentTPS()).isEqualTo(10.53);
    }

    @Test
    void agentSendsDueStatusDuringStallWithoutWaitingForServerThread() throws Exception {
        var now = new AtomicLong();
        var monitor = new ServerMonitorManager(now::get, () -> false);
        var feeds = new AgentOutboundFeeds(() -> monitor, () -> true, () -> false, () -> false,
                () -> null, now::get, Runnable::run, targets -> { });
        var statuses = new ArrayList<Double>();
        CloudChannel channel = new RecordingChannel() {
            @Override
            public boolean send(String type, JsonObject payload) {
                if ("status".equals(type)) {
                    statuses.add(payload.get("tps").getAsDouble());
                }
                return true;
            }
        };
        try {
            feeds.established(channel, Runnable::run, false, false, null);
            feeds.mainThreadSecond();
            now.set(1_000);
            feeds.mainThreadSecond();
            TestMainThread.runOffTheMainThread(() -> {
                for (int i = 0; i < 10; i++) {
                    now.addAndGet(1_000);
                    feeds.agentSecond(channel);
                }
            });
            assertThat(statuses).hasSize(2);
            assertThat(statuses.getFirst()).isEqualTo(20.0);
            assertThat(statuses.getLast()).isLessThan(20.0);
            feeds.mainThreadSecond();
            assertThat(statuses).hasSize(2);
        } finally {
            feeds.shutdown();
        }
    }

    @Test
    void pausedTimeDoesNotCountAsAStallEvenAfterWakeup() throws Exception {
        var now = new AtomicLong();
        var paused = new AtomicBoolean();
        var monitor = new ServerMonitorManager(now::get, paused::get);
        var feeds = feeds(monitor);
        feeds.mainThreadSecond();
        now.set(1_000);
        feeds.mainThreadSecond();
        paused.set(true);
        now.addAndGet(90_000);
        TestMainThread.runOffTheMainThread(() -> assertThat(monitor.getCurrentTPS()).isEqualTo(20.0));
        paused.set(false);
        feeds.mainThreadSecond();
        assertThat(monitor.getCurrentTPS()).isEqualTo(20.0);
    }

    /** An empty server pauses after a sprint. The lag after it wakes up counts in full (#2440). */
    @Test
    void lagAfterASprintAndAPauseIsVisible() throws Exception {
        var now = new AtomicLong();
        var paused = new AtomicBoolean();
        var monitor = new ServerMonitorManager(now::get, paused::get);
        var feeds = feeds(monitor);
        feeds.mainThreadSecond();
        for (int i = 0; i < 60; i++) {
            now.addAndGet(i < 30 ? 1_000 : 5);
            feeds.mainThreadSecond();
        }
        paused.set(true);
        now.addAndGet(90_000);
        TestMainThread.runOffTheMainThread(() -> assertThat(monitor.getCurrentTPS()).isEqualTo(20.0));
        paused.set(false);
        feeds.mainThreadSecond();
        for (int i = 0; i < 15; i++) {
            now.addAndGet(2_600);
            feeds.mainThreadSecond();
        }
        assertThat(monitor.getCurrentTPS()).isEqualTo(12.0);
    }

    @Test
    void pauseBetweenStatusFramesIsExcludedOnWakeup() throws Exception {
        var now = new AtomicLong();
        var paused = new AtomicBoolean();
        var monitor = new ServerMonitorManager(now::get, paused::get);
        var feeds = new AgentOutboundFeeds(() -> monitor, () -> true, () -> false, () -> false,
                () -> null, now::get, Runnable::run, targets -> { });
        var channel = new RecordingChannel();
        try {
            feeds.established(channel, Runnable::run, false, false, null);
            feeds.mainThreadSecond();
            paused.set(true);
            TestMainThread.runOffTheMainThread(() -> {
                for (int i = 0; i < 5; i++) {
                    now.addAndGet(1_000);
                    feeds.agentSecond(channel);
                }
            });
            paused.set(false);
            feeds.mainThreadSecond();
            assertThat(monitor.getCurrentTPS()).isEqualTo(20.0);
        } finally {
            feeds.shutdown();
        }
    }

    private static void captureStartupLines(int count) {
        EarlyLogCapture.start(List.of("AgentOutboundFeedsTest"));
        var capture = Arrays.stream(Logger.getLogger("").getHandlers())
                .filter(EarlyLogCapture.class::isInstance).findFirst().orElseThrow();
        for (int i = 0; i < count; i++) {
            var record = new LogRecord(Level.INFO, "startup line " + i);
            record.setInstant(Instant.ofEpochMilli(1000L + i));
            capture.publish(record);
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {200, 201, 500, 2000})
    void startupReplayRespectsBurstAndRefill(int count) {
        var now = new AtomicLong(10_000);
        var sent = new ArrayList<JsonObject>();
        var channel = new RecordingChannel() {
            @Override
            public boolean send(String type, JsonObject payload) {
                var lines = payload.getAsJsonArray("lines");
                assertThat(lines.size()).isLessThanOrEqualTo(limits().logBatchMaxLines());
                lines.forEach(line -> sent.add(line.getAsJsonObject()));
                return true;
            }
        };
        AgentOutboundFeeds feeds = new AgentOutboundFeeds(() -> null, () -> false, () -> true, () -> false,
                () -> null, now::get, null, targets -> { });
        try {
            captureStartupLines(count);
            feeds.established(channel, Runnable::run, true);
            for (int second = 0; second <= 40; second++) {
                feeds.agentSecond(channel);
                assertThat(sent.size()).isLessThanOrEqualTo(200 + 50 * second);
                now.addAndGet(1000);
            }
            assertThat(sent.size()).isEqualTo(count);
            assertThat(feeds.logBatcher().droppedByRateLimit()).isZero();
            for (int i = 0; i < count; i++) {
                assertThat(sent.get(i).get("message").getAsString()).isEqualTo("startup line " + i);
                assertThat(sent.get(i).get("ts").getAsLong()).isEqualTo(1000L + i);
            }
        } finally {
            feeds.shutdown();
            EarlyLogCapture.release();
        }
    }

    @Test
    @DisplayName("a full batch flushes only logs on the agent thread and leaves errors for the periodic send")
    void aFullBatchFlushesOnlyLogsOnTheAgentThread() {
        Object scope = new Object();
        var collector = new ErrorReportCollector(() -> scope);
        var frames = new ArrayList<String>();
        CloudChannel channel = recordingTypes(frames);
        var agentTasks = new ArrayList<Runnable>();
        AgentOutboundFeeds feeds = new AgentOutboundFeeds(() -> null, () -> false, () -> true, () -> true,
                () -> collector, () -> 1L, null, targets -> { });
        try {
            feeds.established(channel, agentTasks::add, true, true, scope);
            collector.reportError(new IllegalStateException("periodic control"), null, null);
            offerFullLogBatch();

            assertThat(frames).as("nothing sent on the logging thread").isEmpty();
            assertThat(agentTasks).as("one flush queued on the agent thread").hasSize(1);
            agentTasks.getFirst().run();
            assertThat(frames).containsExactly("log.lines");

            feeds.agentSecond(channel);
            assertThat(frames).containsExactly("log.lines", "error.report");
        } finally {
            feeds.shutdown();
        }
    }

    @Test
    void oldImmediateFlushLeavesReplacementConnectionsLinesAlone() {
        var oldFrames = new ArrayList<String>();
        var newFrames = new ArrayList<String>();
        var oldTasks = new ArrayList<Runnable>();
        CloudChannel oldChannel = recordingTypes(oldFrames);
        CloudChannel newChannel = recordingTypes(newFrames);
        AgentOutboundFeeds feeds = new AgentOutboundFeeds(() -> null, () -> false, () -> true, () -> false,
                () -> null, () -> 1L, null, targets -> { });
        try {
            feeds.established(oldChannel, oldTasks::add, true, false, null);
            offerFullLogBatch();
            assertThat(oldTasks).hasSize(1);

            feeds.established(newChannel, Runnable::run, true, false, null);
            logHandler().publish(new LogRecord(Level.INFO, "on the replacement connection"));
            oldTasks.getFirst().run();

            assertThat(oldFrames).as("replaced connection did not send the new line").isEmpty();
            assertThat(newFrames).as("stale task did not flush the live connection either").isEmpty();
            feeds.agentSecond(newChannel);
            assertThat(newFrames).containsExactly("log.lines");
        } finally {
            feeds.shutdown();
        }
    }

    @Test
    void errorReportsAreNotAttemptedUntilWelcomeAcceptsErrors() {
        Object scope = new Object();
        var collector = new ErrorReportCollector(() -> scope);
        var refusedFrames = new ArrayList<String>();
        var acceptedFrames = new ArrayList<String>();
        CloudChannel refusedChannel = recordingTypes(refusedFrames);
        CloudChannel acceptedChannel = recordingTypes(acceptedFrames);
        AgentOutboundFeeds feeds = new AgentOutboundFeeds(() -> null, () -> false, () -> false, () -> true,
                () -> collector, () -> 1L, null, targets -> { });
        try {
            collector.reportError(new IllegalStateException("waiting for errors capability"), null, null);
            feeds.established(refusedChannel, Runnable::run, false, false, scope);
            feeds.agentSecond(refusedChannel);
            assertThat(refusedFrames).as("no send attempt, even with a writable channel").isEmpty();

            feeds.closed(refusedChannel);
            feeds.established(acceptedChannel, Runnable::run, false, true, scope);
            feeds.agentSecond(acceptedChannel);
            feeds.agentSecond(acceptedChannel);
            assertThat(acceptedFrames).containsExactly("error.report");
        } finally {
            feeds.shutdown();
        }
    }

    @Test
    @DisplayName("logs declared but not accepted: no line is batched and no flush is attempted")
    void logsNotAcceptedMakesTheStreamInert() {
        final AtomicInteger sends = new AtomicInteger();
        CloudChannel channel = new RecordingChannel() {
            @Override
            public boolean send(String type, JsonObject payload) {
                sends.incrementAndGet();
                return false; // the channel refuses a type the gateway did not accept
            }
        };
        final List<Runnable> agentTasks = new ArrayList<>();
        // The log handler may stay attached across reconnects; its lines must go nowhere.
        AgentOutboundFeeds feeds = new AgentOutboundFeeds(() -> null, () -> false, () -> true, () -> false,
                () -> null, System::currentTimeMillis, null, targets -> { });
        feeds.established(channel, agentTasks::add, false);
        var capture = logHandler();
        for (int i = 0; i < 2000; i++) {
            capture.publish(new LogRecord(Level.INFO, "flood line " + i));
        }
        feeds.agentSecond();
        assertThat(agentTasks).as("no flush queued").isEmpty();
        assertThat(sends.get()).as("no log.lines attempted").isZero();
        final AtomicInteger buffered = new AtomicInteger();
        feeds.logBatcher().flush(new RecordingChannel() {
            @Override
            public boolean send(String type, JsonObject payload) {
                buffered.incrementAndGet();
                return true;
            }
        });
        assertThat(buffered.get()).as("nothing batched").isZero();
        feeds.shutdown();
    }

    @Test
    @DisplayName("a v2 transmitter whose sink is not accepting builds and hands over nothing")
    void aTransmitterIsInertWhileItsSinkIsNotAccepting() {
        final AtomicBoolean accepting = new AtomicBoolean(false);
        final List<String> offered = new ArrayList<>();
        UltiPanelLogTransmitter transmitter = new UltiPanelLogTransmitter(new UltiPanelLogTransmitter.AgentLineSink() {
            @Override
            public void offer(long timestamp, Level level, String message) {
                offered.add(message);
            }

            @Override
            public boolean accepting() {
                return accepting.get();
            }
        });
        transmitter.sendLog("info", "while inert", "server", null);
        assertThat(offered).isEmpty();
        accepting.set(true);
        transmitter.sendLog("info", "while accepting", "server", null);
        assertThat(offered).hasSize(1);
        assertThat(offered.get(0)).contains("while accepting");
    }

    @Test
    void failedErrorHandOffRetriesInOrderWithoutRepeatingSentReports() {
        ErrorReportCollector collector = new ErrorReportCollector();
        AgentOutboundFeeds feeds = new AgentOutboundFeeds(() -> null, () -> false, () -> false, () -> true,
                () -> collector, System::currentTimeMillis, null, targets -> { });
        var first = new IllegalStateException("sent first");
        var second = new IllegalStateException("retry second");
        var third = new IllegalStateException("still pending third");
        for (int occurrence = 0; occurrence < 3; occurrence++) {
            collector.reportError(first, null, null);
        }
        collector.reportError(second, null, null);
        collector.reportError(second, null, null);
        collector.reportError(third, null, null);

        var accepted = new ArrayList<String>();
        var attempted = new ArrayList<String>();
        var writable = new AtomicBoolean(false);
        CloudChannel channel = new RecordingChannel() {
            @Override
            public boolean send(String type, JsonObject payload) {
                String message = payload.get("message").getAsString();
                attempted.add(message);
                if (!writable.get() && !message.equals(first.getMessage())) {
                    return false;
                }
                accepted.add(message);
                return true;
            }
        };
        feeds.established(channel, Runnable::run, false);
        try {
            feeds.agentSecond();
            writable.set(true);
            feeds.agentSecond();
            feeds.agentSecond();
            assertThat(accepted).containsExactly(first.getMessage(), second.getMessage(), third.getMessage());
            assertThat(attempted).containsExactly(first.getMessage(), second.getMessage(), second.getMessage(),
                    third.getMessage());
        } finally {
            feeds.shutdown();
        }
    }

    private static java.util.logging.Handler logHandler() {
        return Arrays.stream(Logger.getLogger("").getHandlers())
                .filter(com.ultikits.ultitools.handler.SystemLogHandler.class::isInstance)
                .findFirst().orElseThrow();
    }

    private static void offerFullLogBatch() {
        var capture = logHandler();
        for (int line = 0; line < CloudLimits.defaults().logBatchMaxLines(); line++) {
            capture.publish(new LogRecord(Level.INFO, "line " + line));
        }
    }

    private static CloudChannel recordingTypes(List<String> frames) {
        return new RecordingChannel() {
            @Override
            public boolean send(String type, JsonObject payload) {
                frames.add(type);
                return true;
            }
        };
    }

    /** A channel that accepts everything and records nothing; tests override what they observe. */
    private static class RecordingChannel implements CloudChannel {
        @Override public boolean isOpen() { return true; }
        @Override public CloudLimits limits() { return CloudLimits.defaults(); }
        @Override public boolean send(String type, JsonObject payload) { return true; }
        @Override public boolean reply(String replyTo, String type, JsonObject payload) { return true; }
        @Override public boolean replyOk(String replyTo, String type, JsonElement data) { return true; }
        @Override public boolean replyPartial(String replyTo, String type, JsonElement data, String code,
                                              String message) { return true; }
        @Override public boolean replyError(String replyTo, String type, String code, String message,
                                            JsonObject details) { return true; }
    }
}
