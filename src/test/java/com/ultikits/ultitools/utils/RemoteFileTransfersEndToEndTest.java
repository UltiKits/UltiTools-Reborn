package com.ultikits.ultitools.utils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockbukkit.mockbukkit.MockBukkit;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.ultikits.ultitools.contract.ContractFixtures;
import com.ultikits.ultitools.contract.ContractSchemas;
import com.ultikits.ultitools.manager.FileOperationManager;
import com.ultikits.ultitools.manager.OutboundTestAccess;
import com.ultikits.ultitools.websocket.CloudLimits;

/** File transfers from the stub gateway, through the production wiring, to the disk and back. */
@DisplayName("files:transfer end to end: gateway to disk and back")
@ExtendWith(TestHelper.UltiToolsStateExtension.class)
@Timeout(value = 90, unit = TimeUnit.SECONDS)
class RemoteFileTransfersEndToEndTest {

    private static final int CHUNK = 262_144;
    private static final String READ = "ultipanel.capabilities.file-read";
    private static final String WRITE = "ultipanel.capabilities.file-write";

    @TempDir
    Path temp;
    private final AtomicLong clock = new AtomicLong();
    private V2StubSession session;
    private ServerRoot.TestScope root;
    private Path plugins;

    @BeforeEach
    void setUp() throws Exception {
        MockBukkitHelper.ensureCleanState();
        session = new V2StubSession(temp, MockBukkit.mock()).transferClock(clock::get);
        root = ServerRoot.overrideForTestBoot(session.serverRoot().toFile());
        plugins = Files.createDirectories(session.serverRoot().resolve("plugins"));
        session.config().set(READ, true);
        session.config().set(WRITE, true);
    }

    @AfterEach
    void tearDown() throws Exception {
        try {
            session.close();
        } finally {
            root.close();
            MockBukkitHelper.safeUnmock();
        }
    }

    @Test
    @DisplayName("with both switches off the capability is declared, every request names its setting and an abort is ok")
    void switchedOffIsDeclaredAndRefused() throws Exception {
        session.config().set(READ, false);
        session.config().set(WRITE, false);
        session.start(null);
        assertThat(session.reply("hello", 1).getAsJsonObject("payload").getAsJsonArray("capabilities").toString())
                .contains("\"files:transfer\"").doesNotContain("files:read");
        String[][] requests = {{"files.download.open", "basic", READ}, {"files.download.chunk", "first", READ},
                {"files.upload.open", "basic", WRITE}, {"files.upload.chunk", "last-chunk", WRITE},
                {"files.upload.commit", "basic", WRITE}};
        for (String[] request : requests) {
            JsonObject reply = answer(request[0], request[1], null);
            assertThat(reply.get("code").getAsString()).as(request[0]).isEqualTo("disabled_by_config");
            assertThat(reply.getAsJsonObject("details").get("setting").getAsString()).isEqualTo(request[2]);
        }
        assertThat(abort(UUID.randomUUID().toString()).get("status").getAsString()).isEqualTo("ok");
        assertThat(session.actions()).as("only the commit is recorded").hasSize(1);
    }

    @Test
    @DisplayName("a file of several chunks goes up and comes down unchanged; a third transfer is refused meanwhile")
    void roundTrip() throws Exception {
        session.start(null);
        byte[] bytes = random(2 * CHUNK + 77);
        String up = openUpload("plugins/new.bin", bytes);
        for (int index = 0; index < 3; index++) {
            ok(chunk(up, index, bytes));
        }
        String second = openUpload("plugins/second.bin", bytes);
        assertThat(sendOpenUpload("plugins/third.bin", bytes).get("code").getAsString()).isEqualTo("rate_limited");
        assertThat(plugins).as("nothing on disk before the commit").isEmptyDirectory();
        ok(commit(up));
        assertThat(Files.readAllBytes(plugins.resolve("new.bin"))).isEqualTo(bytes);

        JsonObject payload = new JsonObject();
        payload.addProperty("path", "plugins/new.bin");
        JsonObject opened = ok(answer("files.download.open", "basic", payload));
        assertThat(opened.get("sha256").getAsString()).isEqualTo(sha256(bytes));
        String down = opened.get("transferId").getAsString();
        for (int index = 0; index < 3; index++) {
            JsonObject wanted = id(down);
            wanted.addProperty("index", index);
            assertThat(Base64.getDecoder().decode(ok(answer("files.download.chunk", "first", wanted)).get("data")
                    .getAsString())).isEqualTo(part(bytes, index));
        }
        ok(abort(down));
        ok(abort(second));
        assertThat(OutboundTestAccess.openTransfers(session.transfers())).isZero();
        assertThat(plugins).isDirectoryNotContaining(path -> !path.endsWith("new.bin"));
        assertThat(session.stub().accessLog().count("WS-INVALID")).isZero();
    }

    @Test
    @DisplayName("a broken connection ends its transfers: nothing on disk, nothing held, both places free on the next one")
    void aBrokenConnectionEndsItsTransfers() throws Exception {
        session.start(null);
        byte[] bytes = random(100);
        String up = openUpload("plugins/a.bin", bytes);
        ok(chunk(up, 0, bytes));
        openUpload("plugins/b.bin", bytes);
        var before = session.transfers();
        assertThat(OutboundTestAccess.openTransfers(before)).isEqualTo(2);
        session.stub().gateway().closeLive(1001, "going away");
        session.await(() -> OutboundTestAccess.openTransfers(before) == 0, "the transfers to end");
        session.reply("hello", 2);
        session.await(() -> session.transfers() != before && CloudAuthManager.status().isConnected(), "connected again");

        assertThat(commit(up).get("code").getAsString()).isEqualTo("transfer_not_found");
        openUpload("plugins/a.bin", bytes);
        openUpload("plugins/b.bin", bytes);
        assertThat(plugins).isEmptyDirectory();
    }

    @Test
    @DisplayName("disabling the framework ends the transfers")
    void disablingEndsTheTransfers() throws Exception {
        session.start(null);
        ok(chunk(openUpload("plugins/a.bin", random(100)), 0, random(100)));
        assertThat(OutboundTestAccess.openTransfers(session.transfers())).isEqualTo(1);
        CloudFeatures.installed().shutdown();
        assertThat(OutboundTestAccess.openTransfers(session.transfers())).isZero();
        assertThat(plugins).isEmptyDirectory();
    }

    @Test
    @DisplayName("an idle transfer ends by itself, without any further request")
    void idleTransfersEndByThemselves() throws Exception {
        session.start(null);
        byte[] bytes = random(100);
        String up = openUpload("plugins/a.bin", bytes);
        clock.set(59_999);
        ok(chunk(up, 0, bytes));
        clock.set(119_998);
        session.pass(2_500);
        assertThat(OutboundTestAccess.openTransfers(session.transfers())).as("one millisecond early").isEqualTo(1);
        clock.set(119_999);
        session.await(() -> OutboundTestAccess.openTransfers(session.transfers()) == 0, "the transfer to end");
        assertThat(commit(up).get("code").getAsString()).isEqualTo("transfer_not_found");
        assertThat(plugins).isEmptyDirectory();
    }

    @Test
    @DisplayName("the production binding serves transfers, idle by a clock that counts milliseconds")
    void productionBindingAndClock() throws Exception {
        FileOperationManager files = new FileOperationManager();
        session.productionTransfers().start(plugin -> when(plugin.getFileOperationManager()).thenReturn(files));
        byte[] bytes = random(100);
        String up = openUpload("plugins/a.bin", bytes);
        session.transfers().expire();
        ok(chunk(up, 0, bytes));

        LongSupplier production = OutboundTestAccess.clockOf(session.transfers());
        long outerStart = System.nanoTime();
        long start = production.getAsLong();
        long innerStart = System.nanoTime();
        session.pass(100);
        long innerNanos = System.nanoTime() - innerStart;
        long measured = production.getAsLong() - start;
        long outerNanos = System.nanoTime() - outerStart;
        assertThat(measured).isBetween(TimeUnit.NANOSECONDS.toMillis(innerNanos) - 1,
                TimeUnit.NANOSECONDS.toMillis(outerNanos) + 1).isGreaterThan(50);

        ok(abort(up));
        assertThat(OutboundTestAccess.openTransfers(session.transfers())).isZero();
    }

    @Test
    @DisplayName("on a connection that did not accept the capability all six requests are refused, the abort included")
    void notAcceptedRefusesAll() throws Exception {
        session.start(null);
        session.stub().gateway().refuseCapabilities(Set.of("files:transfer"));
        int hellos = session.stub().gateway().received("hello").size();
        CloudSession.current().invalidate();
        CloudTestAccess.storeLinkedCredential("Survival", V2StubSession.SERVER_ID);
        PluginInitiationUtils.resumeSavedCredentialOnStartup();
        PluginInitiationUtils.initWebsocket();
        session.reply("hello", hellos + 1);
        session.await(() -> CloudAuthManager.status().isConnected(), "connected again");

        String[][] requests = {{"files.download.open", "basic"}, {"files.download.chunk", "first"},
                {"files.upload.open", "basic"}, {"files.upload.chunk", "last-chunk"}, {"files.upload.commit", "basic"},
                {"files.transfer.abort", "basic"}};
        for (int i = 0; i < requests.length; i++) {
            String id = session.send(requests[i][0], requests[i][1], null).get("id").getAsString();
            JsonObject error = session.reply("error", i + 1);
            assertThat(error.get("replyTo").getAsString()).as(requests[i][0]).isEqualTo(id);
            assertThat(error.getAsJsonObject("payload").get("code").getAsString()).as(requests[i][0])
                    .isEqualTo("capability_not_accepted");
        }
        assertThat(OutboundTestAccess.openTransfers(session.transfers())).isZero();
    }

    @Test
    @DisplayName("a full chunk fits the contract's frame; on a smaller frame limit nothing larger than it is sent")
    void framesStayWithinTheLimit() throws Exception {
        session.start(null);
        Files.write(plugins.resolve("a.bin"), random(CHUNK));
        for (int limit : new int[] {1_048_576, 65_536}) {
            JsonObject limits = ContractFixtures.validFrames("welcome").get(0).frame().getAsJsonObject("payload")
                    .getAsJsonObject("limits");
            limits.addProperty("maxFrameBytes", limit);
            List<String> sent = new ArrayList<>();
            FramedChannel channel = new FramedChannel(sent::add, () -> true, () -> CloudLimits.fromWelcome(limits),
                    Ulid::next, System::currentTimeMillis);
            var transfers = OutboundTestAccess.transfers(session.serverRoot().toFile(), entry -> { }, clock::get);
            JsonObject open = ContractFixtures.object("fixtures/agent/files.download.open/valid/basic.json");
            open.getAsJsonObject("payload").addProperty("path", "plugins/a.bin");
            transfers.handle(ContractFixtures.request(open), channel);
            JsonObject wanted = ContractFixtures.object("fixtures/agent/files.download.chunk/valid/first.json");
            wanted.getAsJsonObject("payload").add("transferId", JsonParser.parseString(sent.get(0)).getAsJsonObject()
                    .getAsJsonObject("payload").getAsJsonObject("data").get("transferId"));
            transfers.handle(ContractFixtures.request(wanted), channel);
            assertThat(sent).hasSize(2).allSatisfy(text -> {
                assertThat(text.getBytes(StandardCharsets.UTF_8).length).isLessThanOrEqualTo(limit);
                ContractSchemas.assertFrameValid(JsonParser.parseString(text).getAsJsonObject());
            });
            assertThat(sent.get(1)).contains(limit == 65_536 ? "payload_too_large" : "files.download.chunk.result");
        }
    }

    // ------------------------------------------------------------------------------------------------ helpers

    private String openUpload(String path, byte[] content) throws InterruptedException {
        return ok(sendOpenUpload(path, content)).get("transferId").getAsString();
    }

    private JsonObject sendOpenUpload(String path, byte[] content) throws InterruptedException {
        JsonObject payload = new JsonObject();
        payload.addProperty("path", path);
        payload.addProperty("sizeBytes", content.length);
        payload.addProperty("sha256", sha256(content));
        return answer("files.upload.open", "basic", payload);
    }

    private JsonObject chunk(String id, int index, byte[] content) throws InterruptedException {
        JsonObject payload = id(id);
        payload.addProperty("index", index);
        payload.addProperty("data", Base64.getEncoder().encodeToString(part(content, index)));
        return answer("files.upload.chunk", "last-chunk", payload);
    }

    private JsonObject commit(String id) throws InterruptedException {
        return answer("files.upload.commit", "basic", id(id));
    }

    private JsonObject abort(String id) throws InterruptedException {
        return answer("files.transfer.abort", "basic", id(id));
    }

    private static JsonObject id(String id) {
        JsonObject payload = new JsonObject();
        payload.addProperty("transferId", id);
        return payload;
    }

    private static JsonObject ok(JsonObject payload) {
        assertThat(payload.get("status").getAsString()).as(payload.toString()).isEqualTo("ok");
        return payload.getAsJsonObject("data");
    }

    private JsonObject answer(String type, String fixture, JsonObject payload) throws InterruptedException {
        int before = session.stub().gateway().received(type + ".result").size();
        String id = session.send(type, fixture, payload).get("id").getAsString();
        JsonObject frame = session.reply(type + ".result", before + 1);
        ContractSchemas.assertFrameValid(frame);
        assertThat(frame.get("replyTo").getAsString()).isEqualTo(id);
        return frame.getAsJsonObject("payload");
    }

    private static byte[] part(byte[] content, int index) {
        return Arrays.copyOfRange(content, index * CHUNK, Math.min(content.length, (index + 1) * CHUNK));
    }

    private static byte[] random(int size) {
        byte[] bytes = new byte[size];
        Random random = new Random(size);
        random.nextBytes(bytes);
        return bytes;
    }

    private static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (java.security.NoSuchAlgorithmException unattainable) {
            throw new IllegalStateException(unattainable);
        }
    }
}
