package com.ultikits.ultitools.manager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.ultikits.ultitools.contract.ContractFixtures;
import com.ultikits.ultitools.contract.RecordingChannel;
import com.ultikits.ultitools.websocket.CloudChannel;
import com.ultikits.ultitools.websocket.CloudLimits;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Contract rules for log egress: per-line byte limit with the {@code …[truncated]} suffix, batch
 * line count, frame byte budget, the local token bucket, the bounded closed-channel buffer and the
 * once-a-minute FINE summary of locally dropped lines.
 */
class AgentLogBatcherTest {

    private static final long START = 1761274800000L;
    private static final String SUFFIX = "…[truncated]";

    @Test
    void offersAndResetsDoNotWaitForTheSocketOrLoseTheNextSession() {
        var batcher = new AgentLogBatcher(() -> START);
        var channel = mock(CloudChannel.class);
        when(channel.isOpen()).thenReturn(true);
        when(channel.limits()).thenReturn(CloudLimits.defaults());
        when(channel.send(eq("log.lines"), any())).thenAnswer(call -> {
            assertThat(Thread.holdsLock(batcher)).as("socket handoff under the offer lock").isFalse();
            batcher.reset();
            batcher.offer(START, Level.INFO, "next session");
            return true;
        });
        batcher.offer(START, Level.INFO, "first session");
        batcher.flush(channel);
        var next = new RecordingChannel();
        batcher.flush(next);
        assertThat(onlyLines(next.frames().getFirst()).get(0).getAsJsonObject().get("message").getAsString())
                .isEqualTo("next session");
    }

    @Test
    void aResetWhileReadingLimitsKeepsTheNewSessionsLinesOffTheOldSocket() {
        var batcher = new AgentLogBatcher(() -> START);
        var old = mock(CloudChannel.class);
        when(old.isOpen()).thenReturn(true);
        when(old.limits()).thenAnswer(call -> {
            assertThat(Thread.holdsLock(batcher)).isFalse();
            batcher.reset();
            batcher.offer(START, Level.INFO, "new session");
            return CloudLimits.defaults();
        });
        batcher.flush(old);
        verify(old, never()).send(any(), any());
        var next = new RecordingChannel();
        batcher.flush(next);
        assertThat(onlyLines(next.frames().getFirst())).hasSize(1);
    }

    @Test
    void aRefusedSendRestoresTheOriginalPrefixAheadOfConcurrentOffers() {
        var batcher = new AgentLogBatcher(() -> START);
        batcher.offer(START, Level.INFO, "live");
        batcher.offerReplay(START, Level.INFO, "startup");
        var refused = mock(CloudChannel.class);
        when(refused.isOpen()).thenReturn(true);
        when(refused.limits()).thenReturn(CloudLimits.defaults());
        when(refused.send(eq("log.lines"), any())).thenAnswer(call -> {
            batcher.offer(START, Level.INFO, "later");
            assertThat(batcher.flush(refused)).isFalse();
            return false;
        });
        batcher.flush(refused);
        var next = new RecordingChannel();
        batcher.flush(next);
        assertThat(onlyLines(next.frames().getFirst()))
                .extracting(line -> line.getAsJsonObject().get("message").getAsString())
                .containsExactly("live", "later", "startup");
    }

    @Test
    void randomLinesMatchPreviousGsonBinarySearchByteForByte() {
        var random = new java.util.Random(1705);
        var alphabet = new String[]{"a", "界", "é", "🌙", "\\", "\"", "\b", "\n", "\f", "\r", "\t",
                "\u0001", "\u001f", "\u2028", "\u2029", "<>&='", "\ud800", "\udfff"};
        var channel = mock(CloudChannel.class);
        when(channel.isOpen()).thenReturn(true);
        var got = new ArrayList<JsonObject>();
        when(channel.send(eq("log.lines"), any())).thenAnswer(call -> {
            JsonObject payload = call.getArgument(1);
            got.add(payload.getAsJsonArray("lines").get(0).getAsJsonObject());
            return true;
        });
        for (int n = 0; n < 300; n++) {
            int max = random.nextInt(256, 8193);
            var line = new JsonObject();
            line.addProperty("ts", n % 2 == 0 ? START : 1);
            line.addProperty("level", "INFO");
            var input = new StringBuilder();
            int length = random.nextInt(4000);
            for (int i = 0; i < length; i++) {
                input.append(alphabet[random.nextInt(alphabet.length)]);
            }
            String original = input.toString();
            line.addProperty("message", original);
            if (utf8(line.toString()) > max) {
                int low = 0;
                int high = original.codePointCount(0, original.length());
                while (low <= high) {
                    int middle = (low + high) >>> 1;
                    line.addProperty("message", original.substring(0, original.offsetByCodePoints(0, middle)) + SUFFIX);
                    if (utf8(line.toString()) <= max) {
                        low = middle + 1;
                    } else {
                        high = middle - 1;
                    }
                }
                line.addProperty("message", original.substring(0, original.offsetByCodePoints(0, high)) + SUFFIX);
            }
            when(channel.limits()).thenReturn(limits(50, 200, max, 100, 1048576));
            var batcher = new AgentLogBatcher(() -> START);
            batcher.offer(line.get("ts").getAsLong(), Level.INFO, original);
            batcher.flush(channel);
            assertThat(got.get(n).toString().getBytes(StandardCharsets.UTF_8))
                    .as("sample %s, limit %s", n, max).isEqualTo(line.toString().getBytes(StandardCharsets.UTF_8));
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 100})
    void replaySurvivesCompressedGatewayArrivalTimes(int batchSize) {
        AtomicLong clock = new AtomicLong(START);
        AgentLogBatcher batcher = new AgentLogBatcher(clock::get);
        CloudChannel channel = mock(CloudChannel.class);
        CloudLimits limits = limits(50, 200, 8192, batchSize, 1048576);
        when(channel.isOpen()).thenReturn(true);
        when(channel.limits()).thenReturn(limits);
        List<String> delivered = new ArrayList<>();
        List<String> rejected = new ArrayList<>();
        // The initial burst takes 20 ms longer to arrive than the following frames.
        AtomicLong lastArrival = new AtomicLong(START + 20);
        AtomicLong credit = new AtomicLong(limits.logBurst() * 1000L);
        when(channel.send(eq("log.lines"), any())).thenAnswer(call -> {
            long arrival = Math.max(START + 20, clock.get());
            long elapsed = arrival - lastArrival.getAndSet(arrival);
            credit.set(Math.min(limits.logBurst() * 1000L, credit.get() + elapsed * limits.logRatePerSec()));
            JsonObject payload = call.getArgument(1);
            for (var line : payload.getAsJsonArray("lines")) {
                String text = line.getAsJsonObject().get("message").getAsString();
                if (credit.get() >= 1000) {
                    credit.addAndGet(-1000);
                    delivered.add(text);
                } else {
                    rejected.add(text);
                }
            }
            return true; // A socket handoff succeeds even when the gateway drops a line.
        });
        batcher.reset(limits);
        for (int i = 0; i < 1500; i++) {
            batcher.offerReplay(START + i, Level.INFO, "startup " + i);
        }
        for (int tick = 0; tick <= 120; tick++) {
            clock.set(tick == 0 ? START : START + 420 + (tick - 1) * 1000L);
            int frames = 0;
            while (batcher.flush(channel)) {
                assertThat(++frames).isLessThan(limits.logBurst());
            }
        }
        assertThat(rejected).as("rate_limited").isEmpty();
        assertThat(delivered).hasSize(1500);
        for (int i = 0; i < delivered.size(); i++) {
            assertThat(delivered.get(i)).isEqualTo("startup " + i);
        }
        assertThat(batcher.droppedByRateLimit()).isZero();
    }

    @Test
    void warningsJustAfterReplayFlushesReachTheNextFrame() {
        AtomicLong clock = new AtomicLong(START);
        AgentLogBatcher batcher = new AgentLogBatcher(clock::get);
        RecordingChannel channel = new RecordingChannel();
        batcher.reset(channel.limits());
        for (int i = 0; i < 2000; i++) {
            batcher.offerReplay(START + i, Level.INFO, "startup");
        }
        for (int second = 0; second <= 31; second++) {
            clock.set(START + second * 1000L);
            batcher.flush(channel);
            if (second >= 3 && second <= 30) {
                clock.addAndGet(10);
                batcher.offer(clock.get(), Level.WARNING, "warning " + second);
            }
        }
        List<String> warnings = new ArrayList<>();
        for (JsonObject frame : channel.frames()) {
            for (var line : onlyLines(frame)) {
                if ("WARN".equals(line.getAsJsonObject().get("level").getAsString())) {
                    warnings.add(line.getAsJsonObject().get("message").getAsString());
                }
            }
        }
        assertThat(warnings).hasSize(28);
        assertThat(batcher.droppedByRateLimit()).isZero();
    }

    @Test
    void mixedFramesStayWithinTheGatewayBucketAtSendTime() {
        AtomicLong clock = new AtomicLong(START);
        AgentLogBatcher batcher = new AgentLogBatcher(clock::get);
        RecordingChannel channel = new RecordingChannel();
        channel.setLimits(limits(20, 30, 8192, 100, 65536));
        batcher.reset(channel.limits());
        for (int i = 0; i < 50; i++) {
            batcher.offerReplay(START + i, Level.INFO, "early " + i);
        }
        int available = channel.limits().logBurst();
        clock.addAndGet(500);
        batcher.offer(clock.get(), Level.WARNING, "live");
        for (int second = 1; second <= 3; second++) {
            clock.set(START + second * 1000L);
            batcher.flush(channel);
            int sent = onlyLines(channel.frames().get(second - 1)).size();
            assertThat(sent).as("gateway budget at second %d", second).isLessThanOrEqualTo(available);
            available = Math.min(channel.limits().logBurst(), available - sent + channel.limits().logRatePerSec());
        }
        assertThat(sizes(channel.frames())).containsExactly(20, 20, 11);
        assertThat(batcher.droppedByRateLimit()).isZero();
    }

    @Test
    void refusedReplayRetainsItsQueueAndRateCapacity() {
        AtomicLong clock = new AtomicLong(START);
        AgentLogBatcher batcher = new AgentLogBatcher(clock::get);
        RecordingChannel channel = new RecordingChannel();
        channel.setLimits(limits(1, 1, 8192, 1, 65536));
        batcher.reset(channel.limits());
        var refused = mock(CloudChannel.class);
        when(refused.isOpen()).thenReturn(true);
        when(refused.limits()).thenReturn(channel.limits());

        batcher.offerReplay(START, Level.INFO, "startup");
        batcher.flush(refused);
        batcher.offer(START, Level.WARNING, "live");
        batcher.flush(channel);
        clock.addAndGet(1000);
        batcher.flush(channel);
        assertThat(sizes(channel.frames())).containsExactly(1, 1);
        assertThat(onlyLines(channel.frames().getFirst()).get(0).getAsJsonObject().get("message").getAsString())
                .isEqualTo("live");
    }

    @Test
    void frameSplitKeepsUnsentReplayOutOfTheLiveQueue() {
        AtomicLong clock = new AtomicLong(START);
        AgentLogBatcher batcher = new AgentLogBatcher(clock::get);
        RecordingChannel channel = new RecordingChannel();
        channel.setLimits(limits(10, 10, 8192, 10, 65536));
        batcher.reset(channel.limits());
        for (int i = 0; i < 10; i++) {
            batcher.offerReplay(START + i, Level.INFO, "a".repeat(8000));
        }
        batcher.flush(channel);
        assertThat(sizes(channel.frames())).containsExactly(8);
        clock.addAndGet(900);
        offerMany(batcher, 9, START + 100);
        batcher.flush(channel);
        clock.addAndGet(1000);
        drain(batcher, channel);

        assertThat(batcher.droppedByRateLimit()).isZero();
        assertThat(sizes(channel.frames())).containsExactly(8, 10, 1);
        assertThat(onlyLines(channel.frames().get(1)).get(9).getAsJsonObject().get("ts").getAsLong())
                .isEqualTo(START + 8);
        assertThat(onlyLines(channel.frames().get(2)).get(0).getAsJsonObject().get("ts").getAsLong())
                .isEqualTo(START + 9);
    }

    @Test
    void overlongMessagesAreCutToTheLineLimitAndMarked() {
        for (int lineMaxBytes : new int[] {8192, 256}) {
            AgentLogBatcher batcher = new AgentLogBatcher(() -> START);
            RecordingChannel channel = new RecordingChannel();
            channel.setLimits(limits(50, 200, lineMaxBytes, 100, 1048576));

            String message = multiByteMessage();
            batcher.offer(START, Level.INFO, message);
            batcher.flush(channel);

            JsonArray lines = onlyLines(channel.frames().get(0));
            assertThat(lines).hasSize(1);
            JsonObject line = lines.get(0).getAsJsonObject();
            String cut = line.get("message").getAsString();
            assertThat(utf8(line.toString())).isLessThanOrEqualTo(lineMaxBytes);
            assertThat(cut).endsWith(SUFFIX).startsWith("漢😀ab").hasSizeLessThan(message.length());
            assertThat(hasLoneSurrogate(cut)).as("a cut never splits a surrogate pair").isFalse();
        }
    }

    @Test
    void aBufferedMessageIsBoundedAndStillCutToTheSameText() {
        StringBuilder huge = new StringBuilder("漢😀ab");
        while (huge.length() < 1_000_000) {
            huge.append("0123456789😀");
        }
        String whole = huge.toString();
        String control = whole.substring(0, 20_000);
        for (int lineMaxBytes : new int[] {8192, 256}) {
            AgentLogBatcher batcher = new AgentLogBatcher(() -> START);
            batcher.offer(START, Level.INFO, whole);
            assertThat(batcher.bufferedMessageChars())
                    .as("#753: the buffer keeps at most 8193 code points of one message")
                    .isLessThanOrEqualTo(2L * (AgentLogBatcher.MAX_LINE_MAX_BYTES + 1));

            RecordingChannel channel = new RecordingChannel();
            channel.setLimits(limits(50, 200, lineMaxBytes, 100, 1048576));
            batcher.flush(channel);
            AgentLogBatcher controlBatcher = new AgentLogBatcher(() -> START);
            controlBatcher.offer(START, Level.INFO, control);
            RecordingChannel controlChannel = new RecordingChannel();
            controlChannel.setLimits(limits(50, 200, lineMaxBytes, 100, 1048576));
            controlBatcher.flush(controlChannel);

            String cut = onlyLines(channel.frames().get(0)).get(0).getAsJsonObject().get("message").getAsString();
            assertThat(cut).endsWith(SUFFIX).isEqualTo(onlyLines(controlChannel.frames().get(0)).get(0)
                    .getAsJsonObject().get("message").getAsString());
        }
    }

    @Test
    void aMessageOfOnlySurrogatePairsJustOverTheBoundIsKeptWhole() {
        StringBuilder pairs = new StringBuilder();
        for (int i = 0; i < AgentLogBatcher.MAX_LINE_MAX_BYTES; i++) {
            pairs.append("😀");
        }
        AgentLogBatcher batcher = new AgentLogBatcher(() -> START);
        batcher.offer(START, Level.INFO, pairs.toString());
        assertThat(batcher.bufferedMessageChars()).isEqualTo(pairs.length());
    }

    @Test
    void outOfRangeTimestampsCannotInvalidateAWholeBatch() {
        AgentLogBatcher batcher = new AgentLogBatcher(() -> START);
        RecordingChannel channel = new RecordingChannel();
        batcher.offer(Long.MIN_VALUE, Level.INFO, "negative timestamp");
        batcher.offer(Long.MAX_VALUE, Level.WARNING, "too large timestamp");
        batcher.offer(START, Level.INFO, "ordinary timestamp");
        batcher.flush(channel);

        assertThat(channel.frames()).hasSize(1);
        JsonArray lines = onlyLines(channel.frames().get(0));
        assertThat(lines).hasSize(3);
        assertThat(lines.get(0).getAsJsonObject().get("ts").getAsLong()).isZero();
        assertThat(lines.get(1).getAsJsonObject().get("ts").getAsLong()).isEqualTo(8640000000000000L);
        assertThat(lines.get(2).getAsJsonObject().get("ts").getAsLong()).isEqualTo(START);
    }

    @Test
    void aBatchNeverExceedsTheLineCountAndTheFramesFollowOneAnother() {
        AtomicLong clock = new AtomicLong(START);
        AgentLogBatcher batcher = new AgentLogBatcher(clock::get);
        RecordingChannel channel = new RecordingChannel();
        channel.setLimits(limits(1000, 1000, 8192, 100, 1048576));
        batcher.flush(channel);
        clock.addAndGet(1000L);

        for (int i = 0; i < 250; i++) {
            batcher.offer(START, Level.INFO, "line " + i);
        }
        batcher.flush(channel);
        batcher.flush(channel);
        batcher.flush(channel);

        List<JsonObject> frames = channel.frames();
        assertThat(frames).hasSize(3);
        assertThat(sizes(frames)).containsExactly(100, 100, 50);
    }

    @Test
    void aFrameNeverExceedsTheFrameByteBudget() {
        AtomicLong clock = new AtomicLong(START);
        AgentLogBatcher batcher = new AgentLogBatcher(clock::get);
        RecordingChannel channel = new RecordingChannel();
        channel.setLimits(limits(1000, 1000, 8192, 100, 65536));
        batcher.flush(channel);
        clock.addAndGet(1000L);

        StringBuilder message = new StringBuilder();
        for (int i = 0; i < 8000; i++) {
            message.append('a');
        }
        for (int i = 0; i < 250; i++) {
            batcher.offer(START, Level.INFO, message.toString());
        }
        drain(batcher, channel);

        List<JsonObject> frames = channel.frames();
        assertThat(frames).isNotEmpty();
        int total = 0;
        for (JsonObject frame : frames) {
            assertThat(utf8(frame.toString())).isLessThanOrEqualTo(65536);
            int size = onlyLines(frame).size();
            assertThat(size).isLessThanOrEqualTo(100).isPositive();
            total += size;
        }
        assertThat(total).isEqualTo(250);
        assertThat(sizes(frames)).anySatisfy(size -> assertThat(size).isLessThan(100));
    }

    @Test
    void theLocalTokenBucketDropsOverTheLimitCountsThemAndTellsNobody() {
        AtomicLong clock = new AtomicLong(START);
        AgentLogBatcher batcher = new AgentLogBatcher(clock::get);
        RecordingChannel channel = new RecordingChannel();

        try (LogCapture capture = new LogCapture(AgentLogBatcher.class)) {
            offerMany(batcher, 500, START);
            drain(batcher, channel);
            assertThat(batcher.droppedByRateLimit()).isEqualTo(300);
            assertThat(capture.fines()).hasSize(1);
            assertThat(capture.fines().get(0)).contains("dropped 300 log line(s)");

            clock.addAndGet(1000L);
            offerMany(batcher, 100, START);
            drain(batcher, channel);
            assertThat(batcher.droppedByRateLimit()).isEqualTo(350);
            assertThat(capture.fines()).as("at most one summary per minute").hasSize(1);
            assertThat(totalLines(channel.frames())).isEqualTo(250);

            clock.addAndGet(61_000L);
            offerMany(batcher, 500, START);
            drain(batcher, channel);
            assertThat(capture.fines()).hasSize(2);
            assertThat(capture.fines().get(1)).contains("dropped 650 log line(s)");
        }

        for (JsonObject frame : channel.frames()) {
            assertThat(frame.get("type").getAsString()).isEqualTo("log.lines");
            JsonObject payload = frame.getAsJsonObject("payload");
            assertThat(payload.keySet()).containsExactly("lines");
            for (int i = 0; i < onlyLines(frame).size(); i++) {
                JsonObject line = onlyLines(frame).get(i).getAsJsonObject();
                assertThat(line.keySet()).containsExactlyInAnyOrder("ts", "level", "message");
            }
        }
    }

    @Test
    void aFullBatchIsReportedSoTheCallerCanFlushWithoutWaitingForTheTick() {
        AtomicLong clock = new AtomicLong(START);
        AgentLogBatcher batcher = new AgentLogBatcher(clock::get);
        RecordingChannel channel = new RecordingChannel();
        channel.setLimits(limits(1000, 200, 8192, 10, 1048576));
        // A flush with nothing buffered is how the batcher learns a connection's limits.
        batcher.flush(channel);
        clock.addAndGet(1000L);

        for (int i = 0; i < 9; i++) {
            assertThat(batcher.offer(START, Level.INFO, "line " + i)).as("line %d", i).isFalse();
        }
        assertThat(batcher.offer(START, Level.INFO, "line 9")).as("the tenth line fills the batch").isTrue();

        batcher.flush(channel);
        assertThat(sizes(channel.frames())).containsExactly(10);
        assertThat(batcher.offer(START, Level.INFO, "line 10")).as("a flush empties the batch").isFalse();
    }

    @Test
    void aBurstAboveOneBatchPerSecondIsNotDroppedWhenTheCallerFlushesOnAFullBatch() {
        AtomicLong clock = new AtomicLong(START);
        AgentLogBatcher batcher = new AgentLogBatcher(clock::get);
        RecordingChannel channel = new RecordingChannel();
        // Ten batches a second: anything held back for a whole tick overflows the burst-sized buffer.
        channel.setLimits(limits(1000, 200, 8192, 100, 1048576));
        batcher.flush(channel);

        for (int i = 0; i < 1000; i++) {
            clock.addAndGet(1L);
            if (batcher.offer(START + i, Level.INFO, "line " + i)) {
                batcher.flush(channel);
            }
        }
        batcher.flush(channel);

        assertThat(batcher.droppedByRateLimit()).as("the bucket admitted every line").isZero();
        assertThat(totalLines(channel.frames())).isEqualTo(1000);
        assertThat(sizes(channel.frames())).hasSize(10).containsOnly(100);
    }

    @Test
    void aClosedChannelBuffersAtMostOneBurstAndDropsTheOldest() {
        AtomicLong clock = new AtomicLong(START);
        AgentLogBatcher batcher = new AgentLogBatcher(clock::get);
        RecordingChannel channel = new RecordingChannel();
        channel.setLimits(limits(1000, 100, 256, 100, 1048576));
        channel.setOpen(false);
        // A flush with nothing buffered is how the batcher learns a connection's limits.
        batcher.flush(channel);

        offerNamed(batcher, 0, 100);
        clock.addAndGet(1000L);
        offerNamed(batcher, 100, 100);
        assertThat(batcher.droppedByRateLimit()).isEqualTo(100);
        batcher.flush(channel);
        assertThat(channel.frames()).isEmpty();

        channel.setOpen(true);
        batcher.flush(channel);
        JsonArray lines = onlyLines(channel.frames().get(0));
        assertThat(lines).hasSize(100);
        assertThat(lines.get(0).getAsJsonObject().get("message").getAsString()).isEqualTo("line 100");
        assertThat(lines.get(99).getAsJsonObject().get("message").getAsString()).isEqualTo("line 199");
    }

    @Test
    void liveAndReplayShareNegotiatedTokens() {
        AtomicLong clock = new AtomicLong(START);
        AgentLogBatcher batcher = new AgentLogBatcher(clock::get);
        RecordingChannel channel = new RecordingChannel();
        channel.setLimits(limits(2, 3, 8192, 10, 1048576));
        batcher.reset(channel.limits());
        for (int i = 0; i < 5; i++) {
            batcher.offerReplay(START + i, Level.INFO, "early " + i);
        }
        drain(batcher, channel);
        assertThat(sizes(channel.frames())).containsExactly(2);

        clock.addAndGet(1000);
        batcher.offer(clock.get(), Level.WARNING, "live");
        drain(batcher, channel);
        assertThat(sizes(channel.frames())).containsExactly(2, 2);
        JsonArray second = onlyLines(channel.frames().get(1));
        assertThat(second.get(0).getAsJsonObject().get("message").getAsString()).isEqualTo("live");
        assertThat(second.get(1).getAsJsonObject().get("message").getAsString()).isEqualTo("early 2");
        assertThat(batcher.droppedByRateLimit()).isZero();
    }

    @Test
    void replayKeepsTheOldestRecordsAndEndsWithTheSession() {
        AgentLogBatcher batcher = new AgentLogBatcher(() -> START);
        RecordingChannel channel = new RecordingChannel();
        for (int i = 0; i <= EarlyLogCapture.MAX_RECORDS; i++) {
            batcher.offerReplay(START + i, Level.INFO, "early " + i);
        }
        assertThat(batcher.droppedByRateLimit()).isOne();
        batcher.flush(channel);
        assertThat(onlyLines(channel.frames().getFirst()).get(0).getAsJsonObject()
                .get("message").getAsString()).isEqualTo("early 0");
        batcher.reset();
        channel.clear();
        batcher.flush(channel);
        assertThat(channel.frames()).isEmpty();
    }

    @Test
    void resetClearsTheBufferAndRefillsTheBucket() {
        AgentLogBatcher batcher = new AgentLogBatcher(() -> START);
        RecordingChannel channel = new RecordingChannel();

        offerMany(batcher, 500, START);
        batcher.reset();
        batcher.flush(channel);
        assertThat(channel.frames()).isEmpty();
        assertThat(batcher.droppedByRateLimit()).isZero();

        offerMany(batcher, 200, START);
        drain(batcher, channel);
        assertThat(totalLines(channel.frames())).isEqualTo(200);
        assertThat(batcher.droppedByRateLimit()).isZero();
    }

    @Test
    void everyFlushReadsTheLimitsOfTheChannelItSendsOn() {
        AgentLogBatcher batcher = new AgentLogBatcher(() -> START);
        RecordingChannel first = new RecordingChannel();
        first.setLimits(limits(1000, 1000, 8192, 100, 1048576));
        for (int i = 0; i < 150; i++) {
            batcher.offer(START, Level.INFO, "line " + i);
        }
        batcher.flush(first);
        assertThat(sizes(first.frames())).containsExactly(100);

        RecordingChannel second = new RecordingChannel();
        second.setLimits(limits(1000, 1000, 8192, 10, 1048576));
        batcher.flush(second);
        assertThat(sizes(second.frames())).containsExactly(10);
    }

    private static CloudLimits limits(int ratePerSec, int burst, int lineMaxBytes, int batchMaxLines,
                                      int maxFrameBytes) {
        JsonObject json = ContractFixtures.object("fixtures/agent/welcome/valid/default-limits.json")
                .getAsJsonObject("payload").getAsJsonObject("limits");
        json.addProperty("maxFrameBytes", maxFrameBytes);
        JsonObject log = json.getAsJsonObject("log");
        log.addProperty("ratePerSec", ratePerSec);
        log.addProperty("burst", burst);
        log.addProperty("lineMaxBytes", lineMaxBytes);
        log.addProperty("batchMaxLines", batchMaxLines);
        return CloudLimits.fromWelcome(json);
    }

    /** 20 000 characters of four-byte and three-byte code points plus ASCII. */
    private static String multiByteMessage() {
        StringBuilder text = new StringBuilder();
        for (int repeat = 0; repeat < 5000; repeat++) {
            text.append('漢').append("😀").append("ab");
        }
        return text.toString();
    }

    private static void offerMany(AgentLogBatcher batcher, int count, long ts) {
        for (int i = 0; i < count; i++) {
            batcher.offer(ts, Level.INFO, "line " + i);
        }
    }

    private static void offerNamed(AgentLogBatcher batcher, int from, int count) {
        for (int i = from; i < from + count; i++) {
            batcher.offer(START, Level.INFO, "line " + i);
        }
    }

    /** Flushes until the buffer stops producing frames, so a batch limit is not mistaken for a cap. */
    private static void drain(AgentLogBatcher batcher, RecordingChannel channel) {
        int before = channel.frames().size();
        while (true) {
            batcher.flush(channel);
            int after = channel.frames().size();
            if (after == before) {
                return;
            }
            before = after;
        }
    }

    private static int totalLines(List<JsonObject> frames) {
        int total = 0;
        for (JsonObject frame : frames) {
            total += onlyLines(frame).size();
        }
        return total;
    }

    private static List<Integer> sizes(List<JsonObject> frames) {
        List<Integer> sizes = new ArrayList<>();
        for (JsonObject frame : frames) {
            sizes.add(onlyLines(frame).size());
        }
        return sizes;
    }

    private static JsonArray onlyLines(JsonObject frame) {
        return frame.getAsJsonObject("payload").getAsJsonArray("lines");
    }

    private static int utf8(String text) {
        return text.getBytes(StandardCharsets.UTF_8).length;
    }

    private static boolean hasLoneSurrogate(String text) {
        for (int index = 0; index < text.length(); index++) {
            char character = text.charAt(index);
            if (Character.isHighSurrogate(character)) {
                if (index + 1 >= text.length() || !Character.isLowSurrogate(text.charAt(index + 1))) {
                    return true;
                }
                index++;
            } else if (Character.isLowSurrogate(character)) {
                return true;
            }
        }
        return false;
    }

    /** Captures the batcher's own FINE lines, which must never travel through the channel. */
    private static final class LogCapture extends Handler implements AutoCloseable {
        private final Logger logger = Logger.getLogger(AgentLogBatcher.class.getName());
        private final Level previousLevel = logger.getLevel();
        private final boolean previousParents = logger.getUseParentHandlers();
        private final List<LogRecord> records = new ArrayList<>();

        private LogCapture(Class<?> type) {
            assertThat(type).isEqualTo(AgentLogBatcher.class);
            logger.setUseParentHandlers(false);
            logger.setLevel(Level.ALL);
            setLevel(Level.ALL);
            logger.addHandler(this);
        }

        private List<String> fines() {
            List<String> messages = new ArrayList<>();
            for (LogRecord record : records) {
                if (record.getLevel().equals(Level.FINE)) {
                    messages.add(String.format(Locale.ROOT, "%s", record.getMessage()));
                }
            }
            return messages;
        }

        @Override
        public void publish(LogRecord record) {
            records.add(record);
        }

        @Override
        public void flush() {
        }

        @Override
        public void close() {
            logger.removeHandler(this);
            logger.setLevel(previousLevel);
            logger.setUseParentHandlers(previousParents);
        }
    }
}
