package com.ultikits.ultitools.manager;

import static com.ultikits.ultitools.manager.RemoteFileChangesTest.assertError;
import static com.ultikits.ultitools.manager.RemoteFileChangesTest.ok;
import static com.ultikits.ultitools.manager.RemoteFilesEndToEndTest.sha256;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

import java.io.IOException;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Logger;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockbukkit.mockbukkit.MockBukkit;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.ultikits.ultitools.contract.ContractFixtures;
import com.ultikits.ultitools.contract.RecordingChannel;
import com.ultikits.ultitools.entities.Capability;
import com.ultikits.ultitools.utils.AgentMessageRouter;
import com.ultikits.ultitools.utils.MockBukkitHelper;
import com.ultikits.ultitools.utils.TestHelper;

/**
 * {@code files.download.*}, {@code files.upload.*} and {@code files.transfer.abort} (contract 2.5.0) through
 * {@link AgentMessageRouter}: what the panel is told, what is on disk and what is still held in memory. Every reply is
 * schema-checked by {@link RecordingChannel}.
 */
@DisplayName("UltiCloud v2 file transfers")
@Timeout(value = 60, unit = TimeUnit.SECONDS)
@SuppressWarnings("PMD.AvoidAccessibilityAlteration") // reads the table of open transfers
@ExtendWith(TestHelper.UltiToolsStateExtension.class)
class RemoteFileTransfersTest {

    private static final int CHUNK = 262_144;
    private static final int MAX = 10_485_760;
    private static final String READ = Capability.FILE_READ.getConfigPath();
    private static final String WRITE = Capability.FILE_WRITE.getConfigPath();

    @TempDir
    Path tmp;

    private final YamlConfiguration config = new YamlConfiguration();
    private final List<RemoteActionLog.Entry> audit = Collections.synchronizedList(new ArrayList<>());
    private final AtomicLong clock = new AtomicLong(5_000L);
    private RemoteFileChanges changes;
    private RemoteFileTransfers transfers;
    private AgentMessageRouter router;
    private RecordingChannel channel;

    @BeforeEach
    void setUp() throws Exception {
        MockBukkitHelper.ensureCleanState();
        MockBukkit.mock();
        MockBukkit.createMockPlugin();
        config.set(READ, true);
        config.set(WRITE, true);
        Logger logger = mock(Logger.class);
        TestHelper.mockUltiToolsInstance(ultiTools -> {
            lenient().when(ultiTools.getLogger()).thenReturn(logger);
            lenient().when(ultiTools.getConfig()).thenReturn(config);
        });
        Files.createDirectories(tmp.resolve("plugins/sub"));
        FileOperationManager files = new FileOperationManager();
        RemoteFileChangesTest.pointManagerAt(files, tmp, tmp.resolve("plugins"), tmp.resolve("logs"));
        changes = new RemoteFileOperations(files, tmp.toFile(), audit::add, () -> true).changes();
        transfers = new RemoteFileTransfers(changes, clock::get);
        router = new AgentMessageRouter(capability -> true, capability -> "disabled");
        for (String type : RemoteFileTransfers.TYPES) {
            router.register(type, (request, reply) -> {
                transfers.arrived(request);
                transfers.handle(request, reply);
            });
        }
        channel = new RecordingChannel();
    }

    @AfterEach
    void tearDown() {
        MockBukkitHelper.safeUnmock();
    }

    // ---------------------------------------------------------------------------------------- the whole way

    @ParameterizedTest
    @ValueSource(ints = {0, 1, CHUNK - 1, CHUNK, CHUNK + 1, 3 * CHUNK, MAX})
    @DisplayName("a file of any size up to the limit goes up and comes down again byte for byte")
    void roundTrip(int size) throws IOException {
        byte[] bytes = random(size);
        String up = openUpload("plugins/sub/new.bin", bytes);
        for (int index = 0; index < chunks(size); index++) {
            ok(sendChunk(up, index, chunk(bytes, index)));
            assertThat(tree()).as("nothing on disk before the commit").isEmpty();
        }
        JsonObject committed = ok(commit(up));
        assertThat(committed.get("path").getAsString()).isEqualTo("plugins/sub/new.bin");
        assertThat(committed.get("sizeBytes").getAsInt()).isEqualTo(size);
        if (size <= 393_216) {
            assertThat(committed.get("version").getAsString()).isEqualTo(sha256(bytes));
        } else {
            assertThat(committed.get("version").isJsonNull()).isTrue();
        }
        assertThat(tree()).containsExactly("plugins/sub/new.bin");
        assertThat(Files.readAllBytes(tmp.resolve("plugins/sub/new.bin"))).isEqualTo(bytes);

        JsonObject opened = ok(openDownload("plugins/sub/new.bin"));
        assertThat(opened.get("sizeBytes").getAsInt()).isEqualTo(size);
        assertThat(opened.get("sha256").getAsString()).isEqualTo(sha256(bytes));
        String down = opened.get("transferId").getAsString();
        byte[] received = new byte[size];
        int position = 0;
        for (int index = 0; index < chunks(size); index++) {
            byte[] part = Base64.getDecoder().decode(ok(getChunk(down, index)).get("data").getAsString());
            System.arraycopy(part, 0, received, position, part.length);
            position += part.length;
        }
        assertThat(position).isEqualTo(size);
        assertThat(received).isEqualTo(bytes);
        if (chunks(size) < 40) {
            assertError(getChunk(down, chunks(size)), "invalid_message");
        }
    }

    @Test
    @DisplayName("an uploaded file has the permissions of any other new file, not those of a temporary one")
    void newFilePermissions() throws IOException {
        Path other = Files.createFile(tmp.resolve("other"));
        Assumptions.assumeTrue(Files.getFileStore(other).supportsFileAttributeView("posix"));
        upload("plugins/new.txt", bytes("x"));
        assertThat(Files.getPosixFilePermissions(tmp.resolve("plugins/new.txt")))
                .isEqualTo(Files.getPosixFilePermissions(other));
    }

    @Test
    @DisplayName("a download shows the file as it was when it was opened, and a chunk can be asked for again")
    void aDownloadIsASnapshot() throws IOException {
        byte[] bytes = random(CHUNK + 10);
        Files.write(tmp.resolve("plugins/a.bin"), bytes);
        String id = ok(openDownload("plugins/a.bin")).get("transferId").getAsString();
        Files.write(tmp.resolve("plugins/a.bin"), new byte[5]);
        Files.delete(tmp.resolve("plugins/a.bin"));
        for (int index : new int[] {1, 0, 1, 1}) {
            assertThat(ok(getChunk(id, index)).get("data").getAsString()).isEqualTo(base64(chunk(bytes, index)));
        }
    }

    // ---------------------------------------------------------------------------------------- chunks

    @Test
    @DisplayName("every golden case of file-chunk-check.json gets its verdict, and an invalid chunk does not end the upload")
    void goldenChunkCases() {
        int seen = 0;
        for (JsonElement element : ContractFixtures.object("fixtures/file-chunk-check.json").getAsJsonArray("cases")) {
            JsonObject golden = element.getAsJsonObject();
            String name = golden.get("name").getAsString();
            int size = golden.get("sizeBytes").getAsInt();
            int index = golden.get("index").getAsInt();
            String data = golden.has("data") ? golden.get("data").getAsString()
                    : base64(new byte[golden.get("rawBytes").getAsInt()]);
            byte[] zeros = new byte[size];
            String id = openUpload("plugins/golden", zeros);
            for (int before = 0; before < Math.min(index, chunks(size)); before++) {
                ok(sendChunk(id, before, chunk(zeros, before)));
            }
            JsonObject reply = sendChunk(id, index, data);
            if (golden.get("valid").getAsBoolean()) {
                assertThat(reply.get("status").getAsString()).as(name).isEqualTo("ok");
            } else {
                assertThat(reply.get("code").getAsString()).as(name).isEqualTo("invalid_message");
                assertThat(open()).as(name).containsKey(id);
            }
            ok(abort(id));
            seen++;
        }
        assertThat(seen).isEqualTo(14);
    }

    @ParameterizedTest
    @ValueSource(ints = {4, 5})
    @DisplayName("a chunk of the right length without its base64 padding is refused")
    void paddingIsRequired(int size) {
        String padded = base64(new byte[size]);
        String id = openUpload("plugins/a.bin", new byte[size]);
        assertError(sendChunk(id, 0, padded.replace("=", "")), "invalid_message");
        ok(sendChunk(id, 0, padded));
        ok(commit(id));
    }

    @Test
    @DisplayName("an upload takes the next chunk or the last one again unchanged; anything else leaves it as it was")
    void chunkOrder() throws IOException {
        byte[] bytes = random(3 * CHUNK);
        String id = openUpload("plugins/a.bin", bytes);
        assertError(sendChunk(id, 1, chunk(bytes, 1)), "invalid_message");
        ok(sendChunk(id, 0, chunk(bytes, 0)));
        ok(sendChunk(id, 0, chunk(bytes, 0)));
        assertError(sendChunk(id, 2, chunk(bytes, 2)), "invalid_message");
        ok(sendChunk(id, 1, chunk(bytes, 1)));
        assertError(sendChunk(id, 0, chunk(bytes, 0)), "invalid_message");
        byte[] different = chunk(bytes, 1);
        different[CHUNK - 1] ^= 1;
        assertError(sendChunk(id, 1, different), "invalid_message");
        assertError(sendChunk(id, 1, "=" + base64(chunk(bytes, 1)).substring(1)), "invalid_message");
        ok(sendChunk(id, 2, chunk(bytes, 2)));
        ok(sendChunk(id, 2, chunk(bytes, 2)));
        ok(commit(id));
        assertThat(Files.readAllBytes(tmp.resolve("plugins/a.bin"))).isEqualTo(bytes);
    }

    // ---------------------------------------------------------------------------------------- how a transfer ends

    @Test
    @DisplayName("ends: a successful commit")
    void endsWithTheCommit() {
        String other = openUpload("plugins/other", bytes("x"));
        String id = upload("plugins/a.txt", bytes("content"));
        assertEnded(id, other);
        assertThat(tree()).containsExactly("plugins/a.txt");
    }

    @Test
    @DisplayName("ends: a commit refused because not everything arrived or the content differs; no file appears")
    void endsWithAChecksumMismatch() {
        String other = openUpload("plugins/other", bytes("x"));
        String id = openUpload("plugins/a.bin", random(CHUNK + 1));
        ok(sendChunk(id, 0, new byte[CHUNK]));
        assertThat(assertError(commit(id), "checksum_mismatch")).contains("not arrived");
        assertEnded(id, other);

        id = openUpload("plugins/a.txt", bytes("content"));
        ok(sendChunk(id, 0, bytes("CONTENT")));
        assertThat(assertError(commit(id), "checksum_mismatch")).contains("SHA-256");
        assertEnded(id, other);
        assertThat(tree()).isEmpty();
    }

    @Test
    @DisplayName("ends: a commit whose write fails leaves neither the file nor a temporary one")
    void endsWithAFailedWrite() {
        String other = openUpload("plugins/other", bytes("x"));
        changes.useForTesting(new RemoteFileChanges.Disk() {
            @Override
            OutputStream open(Path temporary) throws IOException {
                Files.write(temporary, bytes("half"));
                throw new IOException("No space left on device");
            }
        }, RemoteFileChanges.COPY_DEADLINE_MS);
        String id = openUpload("plugins/a.txt", bytes("content"));
        ok(sendChunk(id, 0, bytes("content")));
        assertError(commit(id), "write_denied");
        assertEnded(id, other);
        assertThat(tree()).isEmpty();
    }

    @Test
    @DisplayName("the content is on the disk before the file gets its name; if that fails there is no file")
    void theContentIsForcedBeforeTheName() throws IOException {
        List<String> steps = new ArrayList<>();
        AtomicBoolean broken = new AtomicBoolean();
        changes.useForTesting(new RemoteFileChanges.Disk() {
            @Override
            void force(Path written) throws IOException {
                steps.add("force " + Files.size(written));
                if (broken.get()) {
                    throw new IOException("Input/output error");
                }
                super.force(written);
            }

            @Override
            void link(Path link, Path existing) throws IOException {
                steps.add("name");
                super.link(link, existing);
            }
        }, RemoteFileChanges.COPY_DEADLINE_MS);
        ok(commit(sent("plugins/a.txt")));
        assertThat(steps).containsExactly("force 7", "name");
        broken.set(true);
        assertError(commit(sent("plugins/b.txt")), "write_denied");
        assertThat(steps).containsExactly("force 7", "name", "force 7");
        assertThat(tree()).containsExactly("plugins/a.txt");
    }

    private String sent(String path) {
        String id = openUpload(path, bytes("content"));
        ok(sendChunk(id, 0, bytes("content")));
        return id;
    }

    @Test
    @DisplayName("ends: a commit while file-write is off, although it is refused; a chunk refused so does not end it")
    void endsWithACommitWhileSwitchedOff() {
        String other = openUpload("plugins/other", bytes("x"));
        String id = openUpload("plugins/a.txt", bytes("content"));
        config.set(WRITE, false);
        assertDisabled(sendChunk(id, 0, bytes("content")), WRITE);
        assertThat(open()).containsKey(id);
        assertDisabled(commit(id), WRITE);
        config.set(WRITE, true);
        assertEnded(id, other);
        assertThat(tree()).isEmpty();
    }

    @Test
    @DisplayName("ends: an abort, for both directions, also while the switches are off; aborting again is ok too")
    void endsWithAnAbort() throws IOException {
        write("plugins/a.txt", "content");
        String up = openUpload("plugins/b.txt", bytes("content"));
        String down = ok(openDownload("plugins/a.txt")).get("transferId").getAsString();
        config.set(READ, false);
        config.set(WRITE, false);
        ok(abort(up));
        ok(abort(down));
        ok(abort(down));
        ok(abort(UUID.randomUUID().toString()));
        config.set(READ, true);
        config.set(WRITE, true);
        assertThat(open()).isEmpty();
        assertError(commit(up), "transfer_not_found");
        assertError(getChunk(down, 0), "transfer_not_found");
        assertThat(tree()).containsExactly("plugins/a.txt");
    }

    @Test
    @DisplayName("ends: the connection closed or the framework is disabled; nothing can be opened after that")
    void endsWithTheConnection() throws IOException {
        write("plugins/a.txt", "content");
        String up = openUpload("plugins/b.txt", bytes("content"));
        ok(sendChunk(up, 0, bytes("content")));
        String down = ok(openDownload("plugins/a.txt")).get("transferId").getAsString();
        transfers.close();
        assertThat(open()).isEmpty();
        assertError(commit(up), "transfer_not_found");
        assertError(getChunk(down, 0), "transfer_not_found");
        openDownload("plugins/a.txt");
        assertThat(open()).as("an open that finishes after the close is dropped as well").isEmpty();
        assertThat(tree()).containsExactly("plugins/a.txt");
    }

    @Test
    @DisplayName("ends: 60 seconds without a request; any chunk request, a refused one included, starts them again")
    void endsWhenIdle() throws IOException {
        byte[] bytes = random(CHUNK + 1);
        Files.write(tmp.resolve("plugins/a.bin"), bytes);
        String up = openUpload("plugins/b.bin", bytes);
        String down = ok(openDownload("plugins/a.bin")).get("transferId").getAsString();
        pass(59_999);
        ok(sendChunk(up, 0, chunk(bytes, 0)));
        ok(getChunk(down, 0));
        pass(59_999);
        ok(sendChunk(up, 0, chunk(bytes, 0)));
        ok(getChunk(down, 0));
        pass(59_999);
        assertError(sendChunk(up, 9, chunk(bytes, 0)), "invalid_message");
        pass(1);
        assertThat(open()).as("only the download was idle for 60 seconds").containsOnlyKeys(up);
        assertError(getChunk(down, 0), "transfer_not_found");
        pass(59_999);
        assertThat(open()).isEmpty();
        assertError(commit(up), "transfer_not_found");
        assertThat(tree()).containsExactly("plugins/a.bin");
    }

    @Test
    @DisplayName("a transfer is idle by when its requests arrive, not by when a busy worker gets to them")
    void waitingInTheQueueIsNotIdle() {
        String id = openUpload("plugins/a.txt", bytes("content"));
        clock.addAndGet(50_000);
        transfers.arrived(ContractFixtures.request(chunkFrame(id, 0, base64(bytes("content")))));
        pass(30_000);
        assertThat(open()).containsKey(id);
        pass(30_000);
        assertThat(open()).isEmpty();
    }

    // ---------------------------------------------------------------------------------------- what is refused

    @Test
    @DisplayName("two transfers at a time, uploads and downloads together; a third is rate_limited until one ends")
    void twoAtATime() throws IOException {
        write("plugins/a.txt", "content");
        String up = openUpload("plugins/b.txt", bytes("content"));
        String down = ok(openDownload("plugins/a.txt")).get("transferId").getAsString();
        assertError(openDownload("plugins/a.txt"), "rate_limited");
        assertError(sendOpenUpload("plugins/c.txt", bytes("content")), "rate_limited");
        ok(abort(down));
        String next = openUpload("plugins/c.txt", bytes("content"));
        assertError(openDownload("plugins/a.txt"), "rate_limited");
        ok(abort(up));
        ok(abort(next));
        ok(openDownload("plugins/a.txt"));
    }

    @Test
    @DisplayName("the id of one direction is unknown to the other, which leaves the transfer alone")
    void directionsAreSeparate() throws IOException {
        write("plugins/a.txt", "content");
        String up = openUpload("plugins/b.txt", bytes("content"));
        String down = ok(openDownload("plugins/a.txt")).get("transferId").getAsString();
        assertError(getChunk(up, 0), "transfer_not_found");
        assertError(sendChunk(down, 0, bytes("content")), "transfer_not_found");
        assertError(commit(down), "transfer_not_found");
        ok(getChunk(down, 0));
        ok(sendChunk(up, 0, bytes("content")));
        ok(commit(up));
    }

    @Test
    @DisplayName("a file above the limit is refused with the limit, one byte above included")
    void tooLargeNamesTheLimit() throws IOException {
        Path big = tmp.resolve("plugins/big.bin");
        for (long size : new long[] {MAX + 1L, 40L << 30}) {
            try (RandomAccessFile sparse = new RandomAccessFile(big.toFile(), "rw")) {
                sparse.setLength(size);
            }
            JsonObject reply = openDownload("plugins/big.bin");
            assertError(reply, "file_too_large");
            assertThat(reply.getAsJsonObject("details").get("maxBytes").getAsInt()).isEqualTo(MAX);
        }
        assertThat(open()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"plugins/X.json.zip", "modules/wallet.db.snapshot", "snapshot.json"})
    @DisplayName("no file of a data snapshot is downloaded, and no setting changes that")
    void dataSnapshotsAreNotDownloaded(String file) throws IOException {
        String snapshot = "plugins/UltiTools/snapshots/2026-12-28_040512-daily/";
        write(snapshot + file, "copy");
        write("plugins/UltiTools/snapshots-old/" + file, "own");
        assertThat(assertError(openDownload(snapshot + file), "path_not_allowed"))
                .contains("data snapshots directory", "cannot be changed through configuration");
        assertThat(open()).isEmpty();
        ok(openDownload("plugins/UltiTools/snapshots-old/" + file));
    }

    @Test
    @DisplayName("directories, missing files, protected files, outside links and pipes are not downloaded")
    void whatIsNotDownloaded() throws Exception {
        write("plugins/data.json", "secret");
        write("plugins/x.jar", "jar");
        write("outside/secret.txt", "secret");
        Files.createSymbolicLink(tmp.resolve("plugins/link"), tmp.resolve("outside/secret.txt"));
        Files.createSymbolicLink(tmp.resolve("plugins/innocent"), tmp.resolve("plugins/data.json"));
        assertThat(assertError(openDownload("plugins/sub"), "is_directory")).contains("downloaded");
        assertError(openDownload("plugins/none"), "not_found");
        for (String path : new String[] {"plugins/data.json", "plugins/x.jar", "plugins/link", "plugins/innocent",
                "outside/secret.txt", "server.properties", ".ultikits/credentials.json"}) {
            assertError(openDownload(path), "path_not_allowed");
        }
        Path pipe = tmp.resolve("plugins/pipe");
        Assumptions.assumeTrue(new ProcessBuilder("mkfifo", pipe.toString()).start().waitFor() == 0);
        // Open for reading and writing, so that opening it again would not block a broken version of the check.
        try (RandomAccessFile keptOpen = new RandomAccessFile(pipe.toFile(), "rw")) {
            assertThat(assertError(openDownload("plugins/pipe"), "path_not_allowed")).contains("not a regular file");
        }
        assertThat(open()).isEmpty();
    }

    @Test
    @DisplayName("an unreadable file is internal_error and takes no place")
    void unreadableFile() throws IOException {
        write("plugins/a.txt", "content");
        Path file = tmp.resolve("plugins/a.txt");
        Assumptions.assumeTrue(Files.getFileStore(file).supportsFileAttributeView("posix"));
        Files.setPosixFilePermissions(file, java.util.Set.of());
        Assumptions.assumeFalse(Files.isReadable(file), "needs a user who is not root");
        assertError(openDownload("plugins/a.txt"), "internal_error");
        assertThat(open()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"plugins/a.jar", "plugins/a.JAR", "plugins/a.sh", "plugins/ops.json", "plugins/data.json",
            "plugins/UltiTools/security/x.txt", "world/x.txt", "plugins/sub/config.yml.tmp-0123456789abcdef",
            "plugins/sub/a.jar.part", "plugins/sub/messages/reference/en.yml"})
    @DisplayName("a protected or outside target is refused when the upload is opened")
    void refusedTargets(String target) throws IOException {
        Files.createDirectories(tmp.resolve(target).getParent());
        assertError(sendOpenUpload(target, bytes("x")), "path_not_allowed");
        assertThat(open()).isEmpty();
        assertThat(tree()).isEmpty();
    }

    @Test
    @DisplayName("an upload to a name longer than the file system allows is refused for its length")
    void tooLongTarget() throws IOException {
        Files.createDirectories(tmp.resolve("plugins/UltiTools"));
        Files.writeString(tmp.resolve("plugins/UltiTools/config.yml"), "language: en\n");
        assertThat(assertError(sendOpenUpload("plugins/" + "a".repeat(252) + ".yml", bytes("x")), "path_not_allowed"))
                .contains("longer than 255 bytes").doesNotContain("config.yml");
        assertThat(open()).isEmpty();
    }

    @Test
    @DisplayName("an existing file or directory, a missing parent and a file as parent have their own codes")
    void targetShapes() throws IOException {
        write("plugins/a.txt", "keep me");
        assertError(sendOpenUpload("plugins/a.txt", bytes("x")), "already_exists");
        assertError(sendOpenUpload("plugins/sub", bytes("x")), "already_exists");
        assertError(sendOpenUpload("plugins/none/x", bytes("x")), "not_found");
        assertError(sendOpenUpload("plugins/a.txt/x", bytes("x")), "not_a_directory");
        assertThat(open()).isEmpty();
    }

    @Test
    @DisplayName("a target that appeared after the opening is kept: the commit is already_exists")
    void aTargetThatAppearedIsKept() throws IOException {
        String id = openUpload("plugins/a.txt", bytes("content"));
        ok(sendChunk(id, 0, bytes("content")));
        write("plugins/a.txt", "keep me");
        assertError(commit(id), "already_exists");
        assertThat(tmp.resolve("plugins/a.txt")).hasContent("keep me");
        assertThat(tree()).containsExactly("plugins/a.txt");
        assertThat(open()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("a target that appears in the very last moment is kept, with and without hard links")
    void aTargetThatAppearsAtTheStepIsKept(boolean hardLinks) throws IOException {
        changes.useForTesting(new RemoteFileChanges.Disk() {
            @Override
            void link(Path link, Path existing) throws IOException {
                Files.write(link, bytes("keep me"));
                if (!hardLinks) {
                    throw new UnsupportedOperationException();
                }
                super.link(link, existing);
            }
        }, RemoteFileChanges.COPY_DEADLINE_MS);
        String id = openUpload("plugins/a.txt", bytes("content"));
        ok(sendChunk(id, 0, bytes("content")));
        assertError(commit(id), "already_exists");
        assertThat(tmp.resolve("plugins/a.txt")).hasContent("keep me");
        assertThat(tree()).containsExactly("plugins/a.txt");
    }

    @Test
    @DisplayName("the directory is resolved again at the commit: swapped for a link to outside or a protected place, nothing is written")
    void theDirectoryIsResolvedAgain() throws IOException {
        Files.createDirectories(tmp.resolve("outside"));
        Files.createDirectories(tmp.resolve("plugins/UltiTools/security"));
        for (String elsewhere : new String[] {"outside", "plugins/UltiTools/security"}) {
            Path directory = Files.createDirectories(tmp.resolve("plugins/dir"));
            String id = openUpload("plugins/dir/a.txt", bytes("content"));
            ok(sendChunk(id, 0, bytes("content")));
            Files.delete(directory);
            Files.createSymbolicLink(directory, tmp.resolve(elsewhere));
            assertError(commit(id), "path_not_allowed");
            assertThat(tmp.resolve(elsewhere)).isEmptyDirectory();
            assertThat(open()).isEmpty();
            Files.delete(directory);
        }
        String id = openUpload("plugins/sub/a.txt", bytes("content"));
        ok(sendChunk(id, 0, bytes("content")));
        Files.delete(tmp.resolve("plugins/sub"));
        assertError(commit(id), "not_found");
    }

    @Test
    @DisplayName("a switch that is off refuses its own direction and names the setting")
    void switchesNameTheSetting() throws IOException {
        write("plugins/a.txt", "content");
        String down = ok(openDownload("plugins/a.txt")).get("transferId").getAsString();
        config.set(READ, false);
        assertDisabled(openDownload("plugins/a.txt"), READ);
        assertDisabled(getChunk(down, 0), READ);
        openUpload("plugins/b.txt", bytes("x"));
        config.set(READ, true);
        config.set(WRITE, false);
        assertDisabled(sendOpenUpload("plugins/c.txt", bytes("x")), WRITE);
        ok(getChunk(down, 0));
    }

    @Test
    @DisplayName("every invalid fixture is invalid_message and changes nothing")
    void invalidFixtures() {
        for (String type : RemoteFileTransfers.TYPES) {
            List<ContractFixtures.Fixture> invalid = ContractFixtures.invalidFrames(type);
            assertThat(invalid).as(type).isNotEmpty();
            for (ContractFixtures.Fixture fixture : invalid) {
                channel.clear();
                router.dispatch(fixture.frame().toString(), channel);
                assertThat(channel.frames()).as(fixture.path()).hasSize(1);
                assertThat(channel.frames().get(0).getAsJsonObject("payload").get("code").getAsString())
                        .as(fixture.path()).isEqualTo("invalid_message");
            }
        }
        assertThat(open()).isEmpty();
        assertThat(audit).isEmpty();
    }

    @Test
    @DisplayName("the action log has one entry per commit, refused ones included, and none for anything else")
    void onlyCommitsAreRecorded() throws IOException {
        write("plugins/taken.txt", "keep me");
        upload("plugins/a.txt", bytes("content"));
        String id = ok(openDownload("plugins/a.txt")).get("transferId").getAsString();
        ok(getChunk(id, 0));
        ok(abort(id));
        assertError(openDownload("plugins/none"), "not_found");
        assertError(sendOpenUpload("plugins/taken.txt", bytes("x")), "already_exists");
        String refused = openUpload("plugins/b.txt", bytes("content"));
        String mismatch = assertError(commit(refused), "checksum_mismatch");
        String unknown = assertError(commit(refused), "transfer_not_found");
        assertThat(audit).extracting(entry -> entry.getAction() + "|" + entry.getTarget() + "|" + entry.getVerdict()
                        + "|" + entry.getReason())
                .containsExactly("files.upload.commit|plugins/a.txt|ALLOWED|" + audit.get(0).getReason(),
                        "files.upload.commit|plugins/b.txt|DENIED|" + mismatch,
                        "files.upload.commit|files.upload.commit|DENIED|" + unknown);
        assertThat(audit).allSatisfy(entry -> {
            assertThat(entry.getCapability()).isEqualTo("FILE_WRITE");
            assertThat(entry.getActor()).isEqualTo("panel");
        });
    }

    // ---------------------------------------------------------------------------------------- two at once

    @Test
    @DisplayName("a target directory swapped for a link while the commit writes gets nothing")
    void theDirectoryIsSwappedDuringTheCommit() throws IOException {
        Path directory = Files.createDirectories(tmp.resolve("plugins/dir"));
        changes.useForTesting(new RemoteFileChanges.Disk() {
            @Override
            OutputStream open(Path temporary) throws IOException {
                OutputStream out = super.open(temporary);
                Files.move(directory, tmp.resolve("plugins/moved"));
                Files.createSymbolicLink(directory, tmp.resolve("plugins/sub"));
                Files.createFile(tmp.resolve("plugins/sub").resolve(temporary.getFileName()));
                return out;
            }
        }, RemoteFileChanges.COPY_DEADLINE_MS);
        String id = openUpload("plugins/dir/a.txt", bytes("content"));
        ok(sendChunk(id, 0, bytes("content")));
        assertError(commit(id), "write_denied");
        assertThat(tmp.resolve("plugins/sub")).isEmptyDirectory();
        assertThat(tmp.resolve("plugins/moved/a.txt")).doesNotExist();
        assertThat(open()).isEmpty();
    }

    @Test
    @DisplayName("a connection that closes in the middle of a commit does not stop it: the file appears complete")
    void aCloseDuringTheCommit() throws Exception {
        CountDownLatch writing = new CountDownLatch(1);
        CountDownLatch goOn = new CountDownLatch(1);
        changes.useForTesting(new RemoteFileChanges.Disk() {
            @Override
            OutputStream open(Path temporary) throws IOException {
                writing.countDown();
                await(goOn);
                return super.open(temporary);
            }
        }, RemoteFileChanges.COPY_DEADLINE_MS);
        byte[] bytes = random(CHUNK);
        String id = openUpload("plugins/a.bin", bytes);
        ok(sendChunk(id, 0, bytes));
        Thread worker = new Thread(() -> commit(id));
        worker.start();
        await(writing);
        assertThat(open()).as("the commit has already taken the transfer").isEmpty();
        assertThat(tmp.resolve("plugins/a.bin")).doesNotExist();
        transfers.close();
        transfers.expire();
        goOn.countDown();
        worker.join(30_000);
        assertThat(tree()).containsExactly("plugins/a.bin");
        assertThat(Files.readAllBytes(tmp.resolve("plugins/a.bin"))).isEqualTo(bytes);
    }

    @Test
    @DisplayName("a close racing an open or a commit leaves no transfer behind and never half a file")
    void closeRaces() throws Exception {
        for (int round = 0; round < 200; round++) {
            RemoteFileTransfers racing = new RemoteFileTransfers(changes, clock::get);
            transfers = racing;
            byte[] bytes = random(CHUNK);
            String id = openUpload("plugins/race.bin", bytes);
            ok(sendChunk(id, 0, bytes));
            boolean opening = round % 2 == 0;
            CountDownLatch start = new CountDownLatch(1);
            Thread closer = new Thread(() -> {
                await(start);
                racing.close();
            });
            closer.start();
            start.countDown();
            if (opening) {
                sendOpenUpload("plugins/second.bin", bytes);
            } else {
                commit(id);
            }
            closer.join(30_000);
            assertThat(open()).isEmpty();
            Path target = tmp.resolve("plugins/race.bin");
            if (Files.exists(target)) {
                assertThat(Files.readAllBytes(target)).isEqualTo(bytes);
                Files.delete(target);
            }
            assertThat(tree()).isEmpty();
        }
    }

    // ---------------------------------------------------------------------------------------- helpers

    /** The place is free again, the content is no longer held, and the id is unknown; {@code other} is untouched. */
    private void assertEnded(String id, String other) {
        assertThat(open()).containsOnlyKeys(other);
        assertError(sendChunk(id, 0, bytes("x")), "transfer_not_found");
        assertError(commit(id), "transfer_not_found");
        ok(abort(openUpload("plugins/free-place", bytes("x"))));
    }

    /** The one table of transfers: what is not in it holds neither a place nor memory. */
    @SuppressWarnings("unchecked")
    private Map<String, ?> open() {
        try {
            Field field = RemoteFileTransfers.class.getDeclaredField("open");
            field.setAccessible(true);
            return (Map<String, ?>) field.get(transfers);
        } catch (ReflectiveOperationException changed) {
            throw new AssertionError(changed);
        }
    }

    private void pass(long millis) {
        clock.addAndGet(millis);
        transfers.expire();
    }

    private static void assertDisabled(JsonObject reply, String setting) {
        assertError(reply, "disabled_by_config");
        assertThat(reply.getAsJsonObject("details").get("setting").getAsString()).isEqualTo(setting);
    }

    private String upload(String path, byte[] content) {
        String id = openUpload(path, content);
        for (int index = 0; index < chunks(content.length); index++) {
            ok(sendChunk(id, index, chunk(content, index)));
        }
        ok(commit(id));
        return id;
    }

    private String openUpload(String path, byte[] content) {
        return ok(sendOpenUpload(path, content)).get("transferId").getAsString();
    }

    private JsonObject sendOpenUpload(String path, byte[] content) {
        JsonObject frame = frame("files.upload.open", "basic");
        frame.getAsJsonObject("payload").addProperty("path", path);
        frame.getAsJsonObject("payload").addProperty("sizeBytes", content.length);
        frame.getAsJsonObject("payload").addProperty("sha256", sha256(content));
        return send(frame);
    }

    private JsonObject openDownload(String path) {
        JsonObject frame = frame("files.download.open", "basic");
        frame.getAsJsonObject("payload").addProperty("path", path);
        return send(frame);
    }

    private JsonObject getChunk(String id, int index) {
        JsonObject frame = named("files.download.chunk", "first", id);
        frame.getAsJsonObject("payload").addProperty("index", index);
        return send(frame);
    }

    private JsonObject sendChunk(String id, int index, byte[] content) {
        return sendChunk(id, index, base64(content));
    }

    private JsonObject sendChunk(String id, int index, String data) {
        return send(chunkFrame(id, index, data));
    }

    private static JsonObject chunkFrame(String id, int index, String data) {
        JsonObject frame = named("files.upload.chunk", "last-chunk", id);
        frame.getAsJsonObject("payload").addProperty("index", index);
        frame.getAsJsonObject("payload").addProperty("data", data);
        return frame;
    }

    private JsonObject commit(String id) {
        return send(named("files.upload.commit", "basic", id));
    }

    private JsonObject abort(String id) {
        return send(named("files.transfer.abort", "basic", id));
    }

    private static JsonObject named(String type, String fixture, String id) {
        JsonObject frame = frame(type, fixture);
        frame.getAsJsonObject("payload").addProperty("transferId", id);
        return frame;
    }

    private static JsonObject frame(String type, String fixture) {
        return ContractFixtures.object("fixtures/agent/" + type + "/valid/" + fixture + ".json");
    }

    /** @return the payload of the one reply, of the request's own result type */
    private JsonObject send(JsonObject frame) {
        RecordingChannel answers = channel;
        answers.clear();
        router.dispatch(frame.toString(), answers);
        assertThat(answers.frames()).hasSize(1);
        JsonObject reply = answers.frames().get(0);
        assertThat(reply.get("type").getAsString()).as(reply.toString())
                .isEqualTo(frame.get("type").getAsString() + ".result");
        return reply.getAsJsonObject("payload");
    }

    private static int chunks(int size) {
        return (size + CHUNK - 1) / CHUNK;
    }

    private static byte[] chunk(byte[] content, int index) {
        return Arrays.copyOfRange(content, index * CHUNK, Math.min(content.length, (index + 1) * CHUNK));
    }

    private static byte[] random(int size) {
        byte[] bytes = new byte[size];
        Random random = new Random(size);
        random.nextBytes(bytes);
        return bytes;
    }

    private static byte[] bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    private static String base64(byte[] bytes) {
        return Base64.getEncoder().encodeToString(bytes);
    }

    private void write(String relative, String content) throws IOException {
        Path target = tmp.resolve(relative);
        Files.createDirectories(target.getParent());
        Files.write(target, bytes(content));
    }

    private List<String> tree() {
        return RemoteFileChangesTest.tree(tmp);
    }

    private static void await(CountDownLatch latch) {
        try {
            assertThat(latch.await(30, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException interrupted) {
            throw new IllegalStateException(interrupted);
        }
    }
}
