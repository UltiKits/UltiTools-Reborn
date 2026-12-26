package com.ultikits.ultitools.utils;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.ultikits.ultitools.contract.ContractFixtures;
import com.ultikits.ultitools.contract.ContractSchemas;
import com.ultikits.ultitools.manager.AgentOutboundFeeds;
import com.ultikits.ultitools.manager.EarlyLogCapture;
import com.ultikits.ultitools.websocket.CloudRequest;

/**
 * The welcome rules, the overflow report, inbound errors and the outbound capability gate of
 * {@link AgentProtocol} (D-13, D-15, contract answers 3, 4, 21, SEMANTICS 6, 8, 14, 16, S-51), on a
 * real {@link AgentConnection} driven by fake sockets and a manual clock.
 */
@DisplayName("AgentProtocol: welcome rules, overflow, inbound errors, outbound gate")
class AgentProtocolTest {

    private static final String SERVER_ID = HandshakeEndToEndTest.SERVER_ID;
    private static final String OTHER_SERVER_ID = "01JXXXXSERVER0000000000000";
    private static final double HIGH = Math.nextDown(1.0);

    private final AtomicLong now = new AtomicLong(1_000_000L);
    private final AgentConnectionTest.ManualScheduler scheduler = new AgentConnectionTest.ManualScheduler(now);
    private final List<HandshakeEndToEndTest.FakeAttempt> attempts = new ArrayList<>();
    private final List<String> logs = new ArrayList<>();
    private final List<CloudRequest> replies = new ArrayList<>();
    private final AtomicInteger mismatches = new AtomicInteger();
    private final CloudOutbox outbox = new CloudOutbox(CloudOutbox.DEFAULT_CAPACITY, now::get);
    private final CommandDedupeSet dedupe = new CommandDedupeSet(CommandDedupeSet.DEFAULT_DEDUPE_MAX,
            CommandDedupeSet.DEFAULT_DEDUPE_TTL_MS, now::get);
    private List<String> capabilities = Arrays.asList("telemetry", "logs", "events:players", "events:commands");
    private AgentConnection connection;
    private AgentProtocol protocol;

    @BeforeEach
    void setUp() {
        AgentConnection.Listener listener = new AgentConnection.Listener() {
            @Override
            public void onOpened() {
                protocol = new AgentProtocol(connection, outbox, dedupe, SERVER_ID, () -> capabilities,
                        CloudSession::frameworkSettings, capability -> true, capability -> "refused", now::get,
                        (level, message) -> logs.add(level.getName() + " " + message));
                protocol.addReplyListener(replies::add);
                protocol.onOpen();
            }

            @Override
            public void onText(String text) {
                protocol.onText(text);
            }

            @Override
            public void onStateChanged(AgentConnection.State state) {
                if (state != AgentConnection.State.OPEN && protocol != null) {
                    protocol.onClose();
                }
            }

            @Override
            public void onServerIdMismatch() {
                mismatches.incrementAndGet();
            }
        };
        connection = new AgentConnection(URI.create("wss://api.example.test/v1/agent"), () -> "ucs_SECRET", "6.3.1",
                scheduler, listener, (uri, headers, events) -> {
                    HandshakeEndToEndTest.FakeAttempt attempt = new HandshakeEndToEndTest.FakeAttempt(events, scheduler);
                    attempts.add(attempt);
                    return attempt;
                }, new ReconnectPolicy(() -> HIGH), now::get, AgentConnection.Timing.defaults(),
                (level, message) -> logs.add(level.getName() + " " + message));
    }

    // ------------------------------------------------------------------ helpers

    private HandshakeEndToEndTest.FakeAttempt open() {
        connection.start();
        HandshakeEndToEndTest.FakeAttempt attempt = attempts.get(attempts.size() - 1);
        attempt.accept();
        return attempt;
    }

    private static String hello(HandshakeEndToEndTest.FakeAttempt attempt) {
        return attempt.sent.get(0);
    }

    private static JsonObject welcome(HandshakeEndToEndTest.FakeAttempt attempt, String serverId) {
        return HandshakeEndToEndTest.welcomeFor(hello(attempt), serverId);
    }

    private static JsonObject frame(String text) {
        return JsonParser.parseString(text).getAsJsonObject();
    }

    private List<JsonObject> sentFrames(HandshakeEndToEndTest.FakeAttempt attempt) {
        List<JsonObject> frames = new ArrayList<>();
        for (String text : attempt.sent) {
            if (!"ping".equals(text)) {
                frames.add(frame(text));
            }
        }
        return frames;
    }

    private long pendingDelay() {
        long at = connection.nextRetryAtMillis();
        return at == 0 ? -1 : at - now.get();
    }

    private long count(String prefix) {
        return logs.stream().filter(line -> line.startsWith(prefix)).count();
    }

    // ------------------------------------------------------------------ welcome rules

    @Test
    void truncationWarnsOncePerChangedCapabilitySet() {
        capabilities = new ArrayList<>(IntStream.rangeClosed(0, AgentProtocol.MAX_CAPABILITIES)
                .mapToObj(index -> "test:" + index).toList());
        open();
        protocol.changedCapabilitiesSinceHello();
        protocol.changedCapabilitiesSinceHello();
        assertThat(count("WARNING UltiCloud: more than 64 capabilities")).isEqualTo(1);

        capabilities.set(AgentProtocol.MAX_CAPABILITIES, "test:extra");
        protocol.changedCapabilitiesSinceHello();
        protocol.changedCapabilitiesSinceHello();
        assertThat(count("WARNING UltiCloud: more than 64 capabilities")).isEqualTo(2);

        capabilities.set(AgentProtocol.MAX_CAPABILITIES, "test:" + AgentProtocol.MAX_CAPABILITIES);
        protocol.changedCapabilitiesSinceHello();
        assertThat(count("WARNING UltiCloud: more than 64 capabilities")).isEqualTo(2);
    }

    @Test
    @DisplayName("welcome limits outboxMax 100 and commandDedupeMax 100 bound the outbox and the dedupe set")
    void welcomeLimitsApply() {
        for (int i = 0; i < 150; i++) {
            outbox.enqueue("player.join", HandshakeEndToEndTest.join("069a79f4-44e9-4726-a5be-fca90e38aaf5", "Steve"));
        }
        for (int i = 0; i < 150; i++) {
            dedupe.firstSeen(Ulid.next());
        }
        HandshakeEndToEndTest.FakeAttempt attempt = open();
        JsonObject welcome = welcome(attempt, SERVER_ID);
        JsonObject limits = welcome.getAsJsonObject("payload").getAsJsonObject("limits");
        limits.addProperty("outboxMax", 100);
        limits.addProperty("commandDedupeMax", 100);
        attempt.text(welcome.toString());

        assertThat(protocol.isEstablished()).isTrue();
        assertThat(outbox.unacked()).hasSize(100);
        assertThat(dedupe.snapshot()).hasSize(100);
        assertThat(protocol.limits().outboxMax()).isEqualTo(100);
        assertThat(protocol.channel().limits().commandDedupeMax()).isEqualTo(100);
    }

    @Test
    @DisplayName("a welcome whose limits break the contract is answered invalid_message, closed 1000, normal backoff")
    void outOfBoundsWelcomeIsRefused() {
        HandshakeEndToEndTest.FakeAttempt attempt = open();
        JsonObject welcome = welcome(attempt, SERVER_ID);
        JsonObject bad = ContractFixtures.invalidFrames("welcome").stream()
                .filter(f -> f.path().endsWith("batch-too-large.json")).findFirst().get().frame();
        welcome.getAsJsonObject("payload").add("limits", bad.getAsJsonObject("payload").getAsJsonObject("limits"));
        attempt.text(welcome.toString());
        assertRefused(attempt, welcome.get("id").getAsString());
    }

    @Test
    @DisplayName("a welcome that does not answer the hello is refused the same way")
    void welcomeForAnotherHelloIsRefused() {
        HandshakeEndToEndTest.FakeAttempt attempt = open();
        JsonObject welcome = welcome(attempt, SERVER_ID);
        welcome.addProperty("replyTo", Ulid.next());
        attempt.text(welcome.toString());
        assertRefused(attempt, welcome.get("id").getAsString());
    }

    static Stream<Arguments> invalidWelcomeFixtures() {
        return ContractFixtures.invalidFrames("welcome").stream()
                .map(fixture -> Arguments.of(fixture.path().substring(fixture.path().lastIndexOf('/') + 1), fixture));
    }

    @Test
    @DisplayName("the vendored contract carries both invalid welcome fixtures the parameterised test reads")
    void invalidWelcomeFixturesArePresent() {
        assertThat(ContractFixtures.invalidFrames("welcome")).extracting(ContractFixtures.Fixture::path)
                .anyMatch(path -> path.endsWith("/missing-replyTo.json"))
                .anyMatch(path -> path.endsWith("/batch-too-large.json"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidWelcomeFixtures")
    @DisplayName("every vendored invalid welcome is answered invalid_message and ends the attempt at once")
    void vendoredInvalidWelcomeIsRefusedAtOnce(String name, ContractFixtures.Fixture fixture) {
        HandshakeEndToEndTest.FakeAttempt attempt = open();
        JsonObject frame = fixture.frame();
        assertThat(fixture.expect()).isEqualTo("invalid_message");
        attempt.text(frame.toString());
        // No scheduler advance: the refusal must not wait for the 15 s welcome deadline.
        assertRefused(attempt, frame.get("id").getAsString());
    }

    @Test
    @DisplayName("an unreadable frame before welcome is answered invalid_message without replyTo and ends the attempt")
    void unreadableFrameBeforeWelcomeIsRefused() {
        HandshakeEndToEndTest.FakeAttempt attempt = open();
        attempt.text("{not json");
        assertRefused(attempt, null);
    }

    private void assertRefused(HandshakeEndToEndTest.FakeAttempt attempt, String welcomeId) {
        List<JsonObject> frames = sentFrames(attempt);
        assertThat(frames).hasSize(2);
        JsonObject error = frames.get(1);
        ContractSchemas.assertFrameValid(error);
        assertThat(error.get("type").getAsString()).isEqualTo("error");
        if (welcomeId == null) {
            assertThat(error.has("replyTo")).as("no readable id to answer").isFalse();
        } else {
            assertThat(error.get("replyTo").getAsString()).isEqualTo(welcomeId);
        }
        assertThat(error.getAsJsonObject("payload").get("code").getAsString()).isEqualTo("invalid_message");
        assertThat(attempt.closedWith).isEqualTo(1000);
        assertThat(protocol.isEstablished()).isFalse();
        assertThat(protocol.channel().isOpen()).isFalse();
        assertThat(connection.state()).isEqualTo(AgentConnection.State.BACKOFF);
        assertThat(pendingDelay()).as("normal backoff, attempt 0").isEqualTo(2000);
        assertThat(mismatches.get()).isZero();
    }

    @Test
    @DisplayName("a welcome for another server id stops for good, closed 1000, never retried, reconnect cannot leave it")
    void serverIdMismatchStops() {
        HandshakeEndToEndTest.FakeAttempt attempt = open();
        attempt.text(welcome(attempt, OTHER_SERVER_ID).toString());

        assertThat(attempt.closedWith).isEqualTo(1000);
        assertThat(connection.state()).isEqualTo(AgentConnection.State.SERVER_ID_MISMATCH);
        assertThat(mismatches.get()).isEqualTo(1);
        assertThat(protocol.isEstablished()).isFalse();
        assertThat(sentFrames(attempt)).as("nothing but the hello").hasSize(1);
        scheduler.advance(10 * 60_000L);
        assertThat(attempts).as("no further attempt over ten times the maximum retry delay").hasSize(1);
        assertThat(connection.reconnectNow()).isEqualTo(AgentConnection.ReconnectOutcome.NOT_RUNNING);
        scheduler.runDue();
        assertThat(attempts).hasSize(1);
    }

    // ------------------------------------------------------------------ ack

    private CloudOutbox.Entry enqueueJoin(String name) {
        return outbox.enqueue("player.join", HandshakeEndToEndTest.join("069a79f4-44e9-4726-a5be-fca90e38aaf5", name));
    }

    private static List<String> idsOf(List<CloudOutbox.Entry> entries) {
        List<String> ids = new ArrayList<>();
        for (CloudOutbox.Entry entry : entries) {
            ids.add(entry.id());
        }
        return ids;
    }

    @Test
    @DisplayName("an ack removes exactly the listed ids; an unknown id is ignored and the others stay")
    void ackRemovesExactlyTheListedIds() {
        CloudOutbox.Entry first = enqueueJoin("Steve");
        CloudOutbox.Entry second = enqueueJoin("Alex");
        CloudOutbox.Entry third = enqueueJoin("Notch");
        HandshakeEndToEndTest.FakeAttempt attempt = open();
        attempt.text(welcome(attempt, SERVER_ID).toString());
        assertThat(protocol.isEstablished()).isTrue();

        attempt.text(HandshakeEndToEndTest.ackFor(Arrays.asList(first.id(), third.id(), Ulid.next())).toString());

        assertThat(idsOf(outbox.unacked())).containsExactly(second.id());
        assertThat(sentFrames(attempt)).as("a valid ack is not answered").extracting(f -> f.get("type").getAsString())
                .doesNotContain("error");
    }

    @Test
    @DisplayName("an ack received before welcome removes nothing; the same ack after welcome does")
    void ackBeforeWelcomeIsIgnored() {
        CloudOutbox.Entry first = enqueueJoin("Steve");
        CloudOutbox.Entry second = enqueueJoin("Alex");
        HandshakeEndToEndTest.FakeAttempt attempt = open();
        String ack = HandshakeEndToEndTest.ackFor(Arrays.asList(first.id(), second.id())).toString();

        attempt.text(ack);

        assertThat(idsOf(outbox.unacked())).containsExactly(first.id(), second.id());
        assertThat(sentFrames(attempt)).as("nothing but the hello").hasSize(1);
        assertThat(connection.state()).isEqualTo(AgentConnection.State.OPEN);
        // Control: once welcomed, the same ack drains the outbox.
        attempt.text(welcome(attempt, SERVER_ID).toString());
        attempt.text(HandshakeEndToEndTest.ackFor(Arrays.asList(first.id(), second.id())).toString());
        assertThat(outbox.unacked()).isEmpty();
    }

    @Test
    @DisplayName("an ack over the 500-id bound is answered invalid_message and removes nothing")
    void oversizedAckIsAnsweredAndRemovesNothing() {
        CloudOutbox.Entry kept = enqueueJoin("Steve");
        HandshakeEndToEndTest.FakeAttempt attempt = open();
        attempt.text(welcome(attempt, SERVER_ID).toString());
        List<String> ids = new ArrayList<>();
        ids.add(kept.id());
        for (int i = 0; i < AgentProtocol.MAX_ACK_IDS; i++) {
            ids.add(Ulid.next());
        }
        JsonObject ack = HandshakeEndToEndTest.ackFor(ids);
        int before = attempt.sent.size();

        attempt.text(ack.toString());

        assertThat(idsOf(outbox.unacked())).containsExactly(kept.id());
        assertThat(attempt.sent).hasSize(before + 1);
        JsonObject error = frame(attempt.sent.get(before));
        ContractSchemas.assertFrameValid(error);
        assertThat(error.get("type").getAsString()).isEqualTo("error");
        assertThat(error.get("replyTo").getAsString()).isEqualTo(ack.get("id").getAsString());
        assertThat(error.getAsJsonObject("payload").get("code").getAsString()).isEqualTo("invalid_message");
    }

    // ------------------------------------------------------------------ overflow

    @Test
    @DisplayName("a dropped count of 3 is reported once as outbox.overflow after the resend and cleared")
    void overflowIsReportedOnceAfterResend() {
        outbox.setCapacity(2);
        for (int i = 0; i < 5; i++) {
            outbox.enqueue("player.join", HandshakeEndToEndTest.join("069a79f4-44e9-4726-a5be-fca90e38aaf5", "Steve"));
        }
        assertThat(outbox.droppedSinceLastReport()).isEqualTo(3);
        HandshakeEndToEndTest.FakeAttempt attempt = open();
        JsonObject welcome = welcome(attempt, SERVER_ID);
        welcome.getAsJsonObject("payload").getAsJsonObject("limits").addProperty("outboxMax", 2);
        attempt.text(welcome.toString());

        List<JsonObject> frames = sentFrames(attempt);
        assertThat(frames).extracting(f -> f.get("type").getAsString())
                .containsExactly("hello", "player.join", "player.join", "outbox.overflow");
        JsonObject overflow = frames.get(3);
        ContractSchemas.assertFrameValid(overflow);
        assertThat(overflow.getAsJsonObject("payload").get("dropped").getAsLong()).isEqualTo(3);
        assertThat(outbox.droppedSinceLastReport()).isZero();
    }

    @Test
    @DisplayName("an on-demand welcome drops what the outbox held: joins and leaves are read from the local history")
    void onDemandConnectionDropsTheOutbox() {
        capabilities = Arrays.asList("telemetry", "logs", "events:players", "on-demand");
        outbox.setCapacity(2);
        for (int i = 0; i < 5; i++) {
            enqueueJoin("Steve");
        }
        HandshakeEndToEndTest.FakeAttempt attempt = open();
        JsonObject welcome = welcome(attempt, SERVER_ID);
        welcome.getAsJsonObject("payload").getAsJsonArray("accepted").add("on-demand");
        attempt.text(welcome.toString());

        assertThat(protocol.acceptedCapabilities()).contains("on-demand", "events:players");
        assertThat(outbox.unacked()).isEmpty();
        assertThat(outbox.droppedSinceLastReport()).isZero();
        CloudOutbox.Entry later = enqueueJoin("Alex");
        assertThat(protocol.sendReliable(later)).isTrue();
        assertThat(outbox.unacked()).isEmpty();
        assertThat(sentFrames(attempt)).extracting(f -> f.get("type").getAsString()).containsExactly("hello");

        JsonObject payload = later.payload();
        payload.addProperty("seq", 7);
        assertThat(protocol.sendAt("player.join", payload, 5L)).isTrue();
        JsonObject sent = sentFrames(attempt).getLast();
        ContractSchemas.assertFrameValid(sent);
        assertThat(sent.get("ts").getAsLong()).isEqualTo(5L);
    }

    @Test
    @DisplayName("a gateway without on-demand is not reported as missing something")
    void missingOnDemandIsNotReported() {
        capabilities = Arrays.asList("telemetry", "logs", "events:players", "events:commands", "on-demand");
        HandshakeEndToEndTest.FakeAttempt attempt = open();
        attempt.text(welcome(attempt, SERVER_ID).toString());
        assertThat(hello(attempt)).contains("on-demand");
        assertThat(logs).noneMatch(line -> line.contains("on-demand"));
    }

    @Test
    @DisplayName("a gateway without commands:formatted is not reported: command output stays as it was before 7.12.0")
    void missingFormattedOutputIsNotReported() {
        capabilities = Arrays.asList("telemetry", "logs", "commands", "commands:formatted");
        HandshakeEndToEndTest.FakeAttempt attempt = open();
        JsonObject welcome = welcome(attempt, SERVER_ID);
        welcome.getAsJsonObject("payload").add("accepted", JsonParser.parseString("[\"telemetry\",\"logs\"]"));
        attempt.text(welcome.toString());

        assertThat(hello(attempt)).contains("commands:formatted");
        assertThat(logs).as("control: a capability that is missing is still named")
                .contains("INFO UltiCloud: the cloud did not accept these offered capabilities: commands.");
        assertThat(logs).noneMatch(line -> line.contains("commands:formatted"));
    }

    @Test
    @DisplayName("when the overflow report cannot be handed to the socket the count stays for the next session")
    void overflowCountSurvivesASocketFailure() {
        outbox.setCapacity(1);
        for (int i = 0; i < 4; i++) {
            outbox.enqueue("player.join", HandshakeEndToEndTest.join("069a79f4-44e9-4726-a5be-fca90e38aaf5", "Steve"));
        }
        HandshakeEndToEndTest.FakeAttempt attempt = open();
        JsonObject welcome = welcome(attempt, SERVER_ID);
        welcome.getAsJsonObject("payload").getAsJsonObject("limits").addProperty("outboxMax", 1);
        attempt.open = false;
        attempt.text(welcome.toString());
        assertThat(outbox.droppedSinceLastReport()).isEqualTo(3);
    }

    // ------------------------------------------------------------------ inbound errors

    @Test
    @DisplayName("an error with replyTo reaches the reply listeners and logs one WARNING per code per minute")
    void replyErrorReachesListeners() {
        HandshakeEndToEndTest.FakeAttempt attempt = open();
        attempt.text(welcome(attempt, SERVER_ID).toString());
        String reply = ContractFixtures.text("fixtures/agent/error/valid/reply-invalid-message.json");
        attempt.text(reply);
        attempt.text(reply);

        assertThat(replies).hasSize(2);
        assertThat(replies.get(0).replyTo()).isEqualTo(frame(reply).get("replyTo").getAsString());
        assertThat(replies.get(0).payload().get("code").getAsString()).isEqualTo("invalid_message");
        String warning = "WARNING UltiCloud: the gateway answered a frame with error invalid_message.";
        assertThat(logs.stream().filter(warning::equals)).hasSize(1);
        now.addAndGet(60_000L);
        attempt.text(reply);
        assertThat(logs.stream().filter(warning::equals)).hasSize(2);
        assertThat(sentFrames(attempt)).as("an error is never answered").extracting(f -> f.get("type").getAsString())
                .doesNotContain("error");
        assertThat(logs).noneMatch(line -> line.contains("unrecognized key"));
    }

    @Test
    void rateNoticeDuringReplayRetainsEveryLineAwaitingHandoff() {
        var attempt = open();
        attempt.text(welcome(attempt, SERVER_ID).toString());
        var channel = protocol.channel();
        var feeds = new AgentOutboundFeeds(() -> null, () -> false, () -> true, () -> false,
                () -> null, now::get, null, targets -> { });
        try {
            EarlyLogCapture.start(List.of());
            var capture = Arrays.stream(Logger.getLogger("").getHandlers())
                    .filter(EarlyLogCapture.class::isInstance).findFirst().orElseThrow();
            List<String> expected = IntStream.range(0, 1500).mapToObj(i -> "startup " + i).toList();
            expected.forEach(text -> capture.publish(new LogRecord(Level.INFO, text)));
            feeds.established(channel, Runnable::run, true);
            feeds.agentSecond(channel);
            // A failed socket handoff is definitive. The independent gateway notice has no replyTo.
            int beforeNotice = attempt.sent.size();
            now.addAndGet(1000);
            attempt.open = false;
            feeds.agentSecond(channel);
            attempt.open = true;
            assertThat(attempt.sent).hasSize(beforeNotice);
            attempt.text(ContractFixtures.text("fixtures/agent/error/valid/unsolicited-rate-limited.json"));
            for (int second = 1; second <= 120; second++) {
                now.addAndGet(1000);
                feeds.agentSecond(channel);
                if (second < 4) {
                    assertThat(attempt.sent).hasSize(beforeNotice);
                }
            }
            List<String> delivered = new ArrayList<>();
            for (JsonObject frame : sentFrames(attempt)) {
                if ("log.lines".equals(frame.get("type").getAsString())) {
                    frame.getAsJsonObject("payload").getAsJsonArray("lines").forEach(line ->
                            delivered.add(line.getAsJsonObject().get("message").getAsString()));
                }
            }
            assertThat(delivered).containsExactlyElementsOf(expected);
        } finally {
            feeds.shutdown();
            EarlyLogCapture.release();
        }
    }

    @Test
    void rateNoticePausesOnlyLogHandoffsUntilTheBucketRefills() {
        var attempt = open();
        attempt.text(welcome(attempt, SERVER_ID).toString());
        var channel = protocol.channel();
        JsonObject payload = ContractFixtures.object("fixtures/agent/log.lines/valid/redacted-login.json")
                .getAsJsonObject("payload");
        attempt.text(ContractFixtures.text("fixtures/agent/error/valid/unsolicited-rate-limited.json"));
        assertThat(channel.send("log.lines", payload)).isFalse();
        JsonObject status = ContractFixtures.object("fixtures/agent/status/valid/basic.json").getAsJsonObject("payload");
        assertThat(channel.send("status", status)).isTrue();
        now.addAndGet(3999);
        assertThat(channel.sendTracked("log.lines", payload)).isNull();
        now.incrementAndGet();
        assertThat(channel.send("log.lines", payload)).isTrue();
        assertThat(sentFrames(attempt)).filteredOn(frame -> frame.get("type").getAsString().equals("log.lines"))
                .hasSize(1);
    }

    @Test
    @DisplayName("an unsolicited rate_limited is a FINE notice, at most one INFO per minute")
    void unsolicitedRateLimitedIsQuiet() {
        HandshakeEndToEndTest.FakeAttempt attempt = open();
        attempt.text(welcome(attempt, SERVER_ID).toString());
        String notice = ContractFixtures.text("fixtures/agent/error/valid/unsolicited-rate-limited.json");
        attempt.text(notice);
        attempt.text(notice);
        attempt.text(notice);
        assertThat(count("INFO UltiCloud: the gateway is limiting")).isEqualTo(1);
        assertThat(count("FINE UltiCloud: the gateway is limiting")).isEqualTo(2);
        assertThat(count("WARNING")).isZero();
        assertThat(replies).isEmpty();
        now.addAndGet(60_000L);
        attempt.text(notice);
        assertThat(count("INFO UltiCloud: the gateway is limiting")).isEqualTo(2);
    }

    // ------------------------------------------------------------------ outbound gate

    @Test
    @DisplayName("an up frame whose capability the welcome did not accept is not sent")
    void outboundCapabilityGate() {
        HandshakeEndToEndTest.FakeAttempt attempt = open();
        JsonObject welcome = welcome(attempt, SERVER_ID);
        com.google.gson.JsonArray accepted = new com.google.gson.JsonArray();
        accepted.add("telemetry");
        accepted.add("logs");
        welcome.getAsJsonObject("payload").add("accepted", accepted);
        attempt.text(welcome.toString());
        int before = attempt.sent.size();

        JsonObject command = new JsonObject();
        command.addProperty("command", "login");
        assertThat(protocol.channel().send("player.command", command)).isFalse();
        assertThat(protocol.channel().sendTracked("player.command", command)).isNull();
        assertThat(attempt.sent).hasSize(before);
        // Control: an accepted capability goes out.
        assertThat(protocol.channel().send("log.lines", new JsonObject())).isTrue();
        assertThat(attempt.sent).hasSize(before + 1);
        assertThat(protocol.acceptedCapabilities()).containsExactly("telemetry", "logs");
    }

    @Test
    @DisplayName("a gateway cannot accept a capability the hello did not declare")
    void acceptedIsIntersectedWithTheHello() {
        capabilities = Arrays.asList("telemetry");
        HandshakeEndToEndTest.FakeAttempt attempt = open();
        JsonObject welcome = welcome(attempt, SERVER_ID);
        welcome.getAsJsonObject("payload").getAsJsonArray("accepted").add("commands");
        attempt.text(welcome.toString());
        assertThat(protocol.acceptedCapabilities()).containsExactly("telemetry");
        assertThat(logs).noneMatch(line -> line.startsWith(Level.SEVERE.getName()));
    }

    // ------------------------------------------------------------------ not-accepted notice (#753)

    @Test
    @DisplayName("#753: one INFO line per connect names the offered capabilities the cloud did not accept")
    void notAcceptedCapabilitiesAreLoggedOncePerConnect() {
        HandshakeEndToEndTest.FakeAttempt attempt = open();
        JsonObject welcome = welcome(attempt, SERVER_ID);
        com.google.gson.JsonArray accepted = new com.google.gson.JsonArray();
        accepted.add("telemetry");
        accepted.add("logs");
        welcome.getAsJsonObject("payload").add("accepted", accepted);
        attempt.text(welcome.toString());

        String line = "INFO UltiCloud: the cloud did not accept these offered capabilities:"
                + " events:players, events:commands.";
        assertThat(logs.stream().filter(line::equals)).hasSize(1);
        assertThat(logs.stream().filter(logged -> logged.contains("did not accept"))).hasSize(1);
    }

    @Test
    @DisplayName("#753: no not-accepted line when the cloud accepted everything the server offered")
    void noNoticeWhenEverythingIsAccepted() {
        HandshakeEndToEndTest.FakeAttempt attempt = open();
        attempt.text(welcome(attempt, SERVER_ID).toString());

        assertThat(protocol.acceptedCapabilities()).containsExactlyElementsOf(capabilities);
        assertThat(logs).as("control: the connect itself was logged").contains("INFO UltiCloud: connected.");
        assertThat(logs).noneMatch(line -> line.contains("did not accept"));
    }
}
