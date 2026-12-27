package com.ultikits.ultitools.manager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockbukkit.mockbukkit.MockBukkit;

import com.google.gson.JsonObject;
import com.ultikits.ultitools.contract.ContractFixtures;
import com.ultikits.ultitools.contract.RecordingChannel;
import com.ultikits.ultitools.entities.Capability;
import com.ultikits.ultitools.utils.AgentMessageRouter;
import com.ultikits.ultitools.utils.MockBukkitHelper;
import com.ultikits.ultitools.utils.TestHelper;
import com.ultikits.ultitools.websocket.CloudLimits;

/**
 * {@code files.create}, {@code files.move} and {@code files.copy} (contract 2.4.0) through
 * {@link AgentMessageRouter}: what each request does on disk and what the panel is told. Every reply is
 * schema-checked by {@link RecordingChannel}.
 */
@DisplayName("UltiCloud v2 files.create / files.move / files.copy")
@Timeout(value = 60, unit = TimeUnit.SECONDS)
@SuppressWarnings("PMD.AvoidAccessibilityAlteration") // the fixture points the manager at a temp tree
@ExtendWith(TestHelper.UltiToolsStateExtension.class)
class RemoteFileChangesTest {

    static final String SWITCH = Capability.FILE_WRITE.getConfigPath();
    private static final String EMPTY_SHA256 = RemoteFilesEndToEndTest.sha256(new byte[0]);

    @TempDir
    Path tmp;

    private final YamlConfiguration config = new YamlConfiguration();
    private final List<RemoteActionLog.Entry> audit = Collections.synchronizedList(new ArrayList<>());
    private FileOperationManager files;
    private RemoteFileOperations handler;
    private AgentMessageRouter router;
    private volatile boolean running = true;
    private RecordingChannel channel;

    @BeforeEach
    void setUp() throws Exception {
        MockBukkitHelper.ensureCleanState();
        MockBukkit.mock();
        MockBukkit.createMockPlugin();
        config.set(SWITCH, true);
        Logger logger = mock(Logger.class);
        TestHelper.mockUltiToolsInstance(ultiTools -> {
            lenient().when(ultiTools.getLogger()).thenReturn(logger);
            lenient().when(ultiTools.getConfig()).thenReturn(config);
        });
        Files.createDirectories(tmp.resolve("plugins/sub"));
        Files.createDirectories(tmp.resolve("logs"));
        files = new FileOperationManager();
        pointManagerAt(files, tmp, tmp.resolve("plugins"), tmp.resolve("logs"));
        handler = new RemoteFileOperations(files, tmp.toFile(), audit::add, () -> running);
        router = new AgentMessageRouter(capability -> true, capability -> "disabled");
        for (String type : new String[] {"files.create", "files.move", "files.copy", "files.read", "files.write", "files.delete"}) {
            router.register(type, handler);
        }
        channel = new RecordingChannel();
    }

    @AfterEach
    void tearDown() {
        MockBukkitHelper.safeUnmock();
    }

    @Test
    @DisplayName("a new file is empty, has the version of an empty file, and can be written with it at once")
    void createsAnEmptyFileThePanelCanWrite() throws IOException {
        JsonObject data = ok(create("plugins/sub/new.yml", "file"));
        assertThat(data.get("path").getAsString()).isEqualTo("plugins/sub/new.yml");
        assertThat(data.get("sizeBytes").getAsLong()).isZero();
        assertThat(data.get("version").getAsString()).isEqualTo(EMPTY_SHA256);
        assertThat(tmp.resolve("plugins/sub/new.yml")).isRegularFile().isEmptyFile();

        JsonObject write = ContractFixtures.object("fixtures/agent/files.write/valid/with-base-version.json");
        write.getAsJsonObject("payload").addProperty("path", "plugins/sub/new.yml");
        write.getAsJsonObject("payload").addProperty("content", "a: 1\n");
        write.getAsJsonObject("payload").addProperty("baseVersion", data.get("version").getAsString());
        ok(send(write));
        assertThat(tmp.resolve("plugins/sub/new.yml")).hasContent("a: 1\n");
    }

    @Test
    @DisplayName("a new directory has neither size nor version")
    void createsADirectory() {
        JsonObject data = ok(create("plugins/sub/lang", "dir"));
        assertThat(data.get("sizeBytes").isJsonNull()).isTrue();
        assertThat(data.get("version").isJsonNull()).isTrue();
        assertThat(tmp.resolve("plugins/sub/lang")).isDirectory();
    }

    @Test
    @DisplayName("a move keeps the bytes under the new name and leaves nothing behind")
    void movesAFile() throws IOException {
        byte[] bytes = write("plugins/a.txt", "one\n");
        JsonObject data = ok(move("plugins/a.txt", "plugins/sub/b.txt"));
        assertThat(data.get("path").getAsString()).isEqualTo("plugins/sub/b.txt");
        assertThat(data.get("sizeBytes").getAsLong()).isEqualTo(bytes.length);
        assertThat(data.get("version").getAsString()).isEqualTo(RemoteFilesEndToEndTest.sha256(bytes));
        assertThat(tree()).containsExactly("plugins/sub/b.txt");
        assertThat(tmp.resolve("plugins/sub/b.txt")).hasBinaryContent(bytes);
    }

    @Test
    @DisplayName("a copy has the same bytes and permissions, keeps its source and leaves no temporary file")
    void copiesAFile() throws IOException {
        byte[] bytes = write("plugins/a.txt", "one\n");
        Path source = tmp.resolve("plugins/a.txt");
        Files.setPosixFilePermissions(source, java.nio.file.attribute.PosixFilePermissions.fromString("rw-r-----"));
        JsonObject data = ok(copy("plugins/a.txt", "logs/b.txt"));
        assertThat(data.get("sizeBytes").getAsLong()).isEqualTo(bytes.length);
        assertThat(data.get("version").getAsString()).isEqualTo(RemoteFilesEndToEndTest.sha256(bytes));
        assertThat(tree()).containsExactly("logs/b.txt", "plugins/a.txt");
        assertThat(tmp.resolve("logs/b.txt")).hasBinaryContent(bytes);
        assertThat(Files.getPosixFilePermissions(tmp.resolve("logs/b.txt")))
                .isEqualTo(Files.getPosixFilePermissions(source));
    }

    @Test
    @DisplayName("a file at fileMaxBytes has a version, one byte more has none; both report their size")
    void versionStopsAtTheFileLimit() throws IOException {
        channel.setLimits(CloudLimits.fromWelcome(RemoteFilesEndToEndTest.welcome(1024)));
        for (int size : new int[] {1024, 1025, 200_000}) {
            byte[] bytes = new byte[size];
            Arrays.fill(bytes, (byte) 'x');
            Files.write(tmp.resolve("plugins/big.txt"), bytes);
            JsonObject copied = ok(copy("plugins/big.txt", "plugins/copy" + size));
            JsonObject moved = ok(move("plugins/big.txt", "plugins/moved" + size));
            for (JsonObject data : List.of(copied, moved)) {
                assertThat(data.get("sizeBytes").getAsLong()).isEqualTo(size);
                assertThat(data.get("version").isJsonNull()).as("version at %s", size).isEqualTo(size > 1024);
            }
            assertThat(tmp.resolve("plugins/copy" + size)).hasBinaryContent(bytes);
        }
    }

    @Test
    @DisplayName("an existing target - file, directory or dangling link - is already_exists and keeps what it is")
    void existingTargetIsNeverTouched() throws IOException {
        write("plugins/a.txt", "source\n");
        write("plugins/taken.txt", "keep me\n");
        Files.createSymbolicLink(tmp.resolve("plugins/dangling"), tmp.resolve("plugins/nowhere"));
        List<String> before = tree();
        for (String taken : new String[] {"plugins/taken.txt", "plugins/sub", "plugins/dangling", "plugins/a.txt"}) {
            for (JsonObject reply : List.of(create(taken, "file"), create(taken, "dir"),
                    move("plugins/a.txt", taken), copy("plugins/a.txt", taken))) {
                assertError(reply, "already_exists");
            }
        }
        assertThat(tree()).isEqualTo(before);
        assertThat(tmp.resolve("plugins/taken.txt")).hasContent("keep me\n");
        assertThat(tmp.resolve("plugins/a.txt")).hasContent("source\n");
    }

    @ParameterizedTest
    @ValueSource(strings = {"plugins/a.jar", "plugins/a.JAR", "plugins/a.sh", "plugins/ops.json", "plugins/.env.local",
            "plugins/store.jks", "plugins/UltiTools/security/x.txt", "plugins/UltiTools/snapshots/x.txt", "world/x.txt",
            ".ultikits/x.txt"})
    @DisplayName("a protected or outside target is refused with the rule, for all three requests")
    void refusedTargetsNameTheRule(String target) throws IOException {
        write("plugins/a.txt", "source\n");
        Files.createDirectories(tmp.resolve("plugins/UltiTools/security"));
        Files.createDirectories(tmp.resolve("plugins/UltiTools/snapshots"));
        Files.createDirectories(tmp.resolve("world"));
        List<String> before = tree();
        String rule = files.isPathAllowed(target).getMessage();
        for (JsonObject reply : List.of(create(target, "file"), create(target, "dir"),
                move("plugins/a.txt", target), copy("plugins/a.txt", target))) {
            assertError(reply, "path_not_allowed");
            assertThat(reply.get("message").getAsString()).isEqualTo(rule);
        }
        assertThat(tree()).isEqualTo(before);
    }

    @Test
    @DisplayName("a protected source is refused: it is neither renamed nor copied to a readable name")
    void refusedSourcesStay() throws IOException {
        write("plugins/store.p12", "secret");
        write("plugins/data.json", "secret");
        write("plugins/UltiTools/snapshots/day/X.json.zip", "copy");
        Files.createSymbolicLink(tmp.resolve("plugins/innocent.txt"), tmp.resolve("plugins/data.json"));
        List<String> before = tree();
        for (String source : new String[] {"plugins/store.p12", "plugins/data.json", "plugins/innocent.txt",
                "plugins/UltiTools/snapshots/day/X.json.zip"}) {
            assertError(move(source, "plugins/out.txt"), "path_not_allowed");
            assertError(copy(source, "plugins/out.txt"), "path_not_allowed");
        }
        assertThat(tree()).isEqualTo(before);
    }

    @Test
    @DisplayName("a link that leads outside the roots neither gives files away nor lets them in")
    void linksOutsideAreRefusedBothWays() throws IOException {
        write("outside/secret.txt", "secret");
        write("plugins/a.txt", "source\n");
        Files.createSymbolicLink(tmp.resolve("plugins/file-link"), tmp.resolve("outside/secret.txt"));
        Files.createSymbolicLink(tmp.resolve("plugins/dir-link"), tmp.resolve("outside"));
        List<String> before = tree();
        for (String source : new String[] {"plugins/file-link", "plugins/dir-link/secret.txt", "plugins/dir-link"}) {
            assertError(move(source, "plugins/out.txt"), "path_not_allowed");
            assertError(copy(source, "plugins/out.txt"), "path_not_allowed");
        }
        assertError(create("plugins/dir-link/new.txt", "file"), "path_not_allowed");
        assertError(create("plugins/dir-link/new", "dir"), "path_not_allowed");
        assertError(move("plugins/a.txt", "plugins/dir-link/a.txt"), "path_not_allowed");
        assertError(copy("plugins/a.txt", "plugins/dir-link/a.txt"), "path_not_allowed");
        assertThat(tree()).isEqualTo(before);
    }

    @Test
    @DisplayName("a link inside the roots is copied as the file it reaches and is not renamed")
    void linksInsideTheRoots() throws IOException {
        write("plugins/sub/real.txt", "real\n");
        Files.createSymbolicLink(tmp.resolve("plugins/link.txt"), Path.of("sub/real.txt"));
        ok(copy("plugins/link.txt", "plugins/copy.txt"));
        assertThat(tmp.resolve("plugins/copy.txt")).hasContent("real\n");
        assertThat(Files.isSymbolicLink(tmp.resolve("plugins/copy.txt"))).isFalse();

        assertThat(assertError(move("plugins/link.txt", "plugins/moved.txt"), "write_denied"))
                .isEqualTo("The path is a symbolic link.");
        assertThat(Files.isSymbolicLink(tmp.resolve("plugins/link.txt"))).isTrue();
        assertThat(tmp.resolve("plugins/sub/real.txt")).hasContent("real\n");
    }

    @Test
    @DisplayName("a directory source, a missing source, a missing parent and a file as parent have their own codes")
    void shapesHaveTheirOwnCodes() throws IOException {
        write("plugins/a.txt", "source\n");
        for (String source : new String[] {"plugins/sub", "plugins"}) {
            assertError(move(source, "plugins/x"), "is_directory");
            assertError(copy(source, "plugins/x"), "is_directory");
        }
        assertError(move("plugins/none.txt", "plugins/x"), "not_found");
        assertError(copy("plugins/none.txt", "plugins/x"), "not_found");
        for (JsonObject reply : List.of(create("plugins/none/x", "file"), create("plugins/none/x", "dir"),
                move("plugins/a.txt", "plugins/none/x"), copy("plugins/a.txt", "plugins/none/x"))) {
            assertError(reply, "not_found");
        }
        for (JsonObject reply : List.of(create("plugins/a.txt/x", "file"), create("plugins/a.txt/x", "dir"),
                move("plugins/a.txt", "plugins/a.txt/x"), copy("plugins/a.txt", "plugins/a.txt/x"))) {
            assertError(reply, "not_a_directory");
        }
        assertThat(tree()).containsExactly("plugins/a.txt");
    }

    @Test
    @DisplayName("a socket file is neither copied nor moved")
    void onlyRegularFilesAreMovedAndCopied() throws IOException {
        try (java.nio.channels.ServerSocketChannel socket =
                     java.nio.channels.ServerSocketChannel.open(java.net.StandardProtocolFamily.UNIX)) {
            socket.bind(java.net.UnixDomainSocketAddress.of(tmp.resolve("plugins/socket")));
            assertThat(assertError(copy("plugins/socket", "plugins/b.txt"), "write_denied")).contains("not a regular file");
            assertThat(assertError(move("plugins/socket", "plugins/b.txt"), "write_denied")).contains("not a regular file");
            assertThat(tree()).containsExactly("plugins/socket");
        } catch (UnsupportedOperationException unsupported) {
            org.junit.jupiter.api.Assumptions.abort("needs Unix domain sockets");
        }
    }

    @Test
    @DisplayName("the new name is taken under the configuration write lock; the bytes of a copy are not written under it")
    void theNewNameIsTakenUnderTheWriteLock() throws Exception {
        write("plugins/a.txt", "source\n");
        Field field = com.ultikits.ultitools.config.document.AtomicConfigWriter.class.getDeclaredField("WRITE_LOAD_LOCK");
        field.setAccessible(true);
        Object lock = field.get(null);
        List<String> steps = new ArrayList<>();
        useDisk(new RemoteFileChanges.Disk() {
            @Override
            void link(Path link, Path existing) throws IOException {
                steps.add("link " + Thread.holdsLock(lock));
                super.link(link, existing);
            }

            @Override
            java.io.OutputStream open(Path temporary) throws IOException {
                steps.add("write " + Thread.holdsLock(lock));
                return super.open(temporary);
            }
        });
        ok(copy("plugins/a.txt", "plugins/b.txt"));
        ok(move("plugins/a.txt", "plugins/c.txt"));
        assertThat(steps).containsExactly("write false", "link true", "link true");
    }

    @Test
    @DisplayName("with file-write off nothing changes and the reply names the setting")
    void switchedOffNamesTheSetting() throws IOException {
        write("plugins/a.txt", "source\n");
        config.set(SWITCH, false);
        for (JsonObject reply : List.of(create("plugins/x", "file"), move("plugins/a.txt", "plugins/x"),
                copy("plugins/a.txt", "plugins/x"))) {
            assertError(reply, "disabled_by_config");
            assertThat(reply.getAsJsonObject("details").get("setting").getAsString())
                    .isEqualTo("ultipanel.capabilities.file-write");
        }
        assertThat(tree()).containsExactly("plugins/a.txt");
        assertThat(audit).hasSize(3).allSatisfy(entry ->
                assertThat(entry.getVerdict()).isEqualTo(RemoteActionLog.Verdict.DENIED));
    }

    @Test
    @DisplayName("every decided request is one action-log entry with both paths, and a refusal carries its reason")
    void everyDecisionIsRecordedOnce() throws IOException {
        write("plugins/a.txt", "source\n");
        ok(create("plugins/n.txt", "file"));
        ok(copy("plugins/a.txt", "plugins/b.txt"));
        ok(move("plugins/a.txt", "plugins/c.txt"));
        JsonObject refused = move("plugins/c.txt", "plugins/c.jar");
        assertThat(audit).extracting(entry -> entry.getAction() + "|" + entry.getTarget() + "|" + entry.getVerdict())
                .containsExactly("files.create|plugins/n.txt|ALLOWED",
                        "files.copy|plugins/a.txt -> plugins/b.txt|ALLOWED",
                        "files.move|plugins/a.txt -> plugins/c.txt|ALLOWED",
                        "files.move|plugins/c.txt -> plugins/c.jar|DENIED");
        assertThat(audit).allSatisfy(entry -> {
            assertThat(entry.getCapability()).isEqualTo("FILE_WRITE");
            assertThat(entry.getActor()).isEqualTo("panel");
        });
        assertThat(audit.get(3).getReason()).isEqualTo(refused.get("message").getAsString());
    }

    @Test
    @DisplayName("every invalid fixture is invalid_message; nothing is changed or recorded")
    void invalidFixturesChangeNothing() {
        List<String> before = tree();
        for (String type : new String[] {"files.create", "files.move", "files.copy"}) {
            List<ContractFixtures.Fixture> invalid = ContractFixtures.invalidFrames(type);
            assertThat(invalid).isNotEmpty();
            for (ContractFixtures.Fixture fixture : invalid) {
                channel.clear();
                router.dispatch(fixture.frame().toString(), channel);
                assertThat(channel.frames()).hasSize(1);
                assertThat(channel.frames().get(0).getAsJsonObject("payload").get("code").getAsString())
                        .as(fixture.path()).isEqualTo("invalid_message");
            }
        }
        assertThat(tree()).isEqualTo(before);
        assertThat(audit).isEmpty();
    }

    // --------------------------------------------------------------------------------------- the name on disk

    @Test
    @DisplayName("every request judges an existing entry by its name on disk as well")
    void existingEntriesAreJudgedByTheirNameOnDisk() throws IOException {
        write("plugins/a.txt", "source\n");
        write("plugins/named.txt", "keep me\n");
        files.useEntryNamesForTesting(entry -> entry.endsWith("named.txt") ? entry.resolveSibling("named.key") : entry);

        JsonObject delete = ContractFixtures.object("fixtures/agent/files.delete/valid/file.json");
        delete.getAsJsonObject("payload").addProperty("path", "plugins/named.txt");
        JsonObject read = ContractFixtures.object("fixtures/agent/files.read/valid/config.json");
        read.getAsJsonObject("payload").addProperty("path", "plugins/named.txt");
        JsonObject write = ContractFixtures.object("fixtures/agent/files.write/valid/with-base-version.json");
        write.getAsJsonObject("payload").addProperty("path", "plugins/named.txt");
        write.getAsJsonObject("payload").addProperty("baseVersion",
                RemoteFilesEndToEndTest.sha256("keep me\n".getBytes(StandardCharsets.UTF_8)));
        for (JsonObject reply : List.of(send(delete), send(read), send(write),
                move("plugins/named.txt", "plugins/out.txt"), copy("plugins/named.txt", "plugins/out.txt"),
                move("plugins/a.txt", "plugins/named.txt"), copy("plugins/a.txt", "plugins/named.txt"),
                create("plugins/named.txt", "file"))) {
            assertThat(assertError(reply, "path_not_allowed")).contains("'named.key' matches a protected");
        }
        assertThat(tree()).containsExactly("plugins/a.txt", "plugins/named.txt");
        assertThat(tmp.resolve("plugins/named.txt")).hasContent("keep me\n");

        delete.getAsJsonObject("payload").addProperty("path", "plugins/a.txt");
        assertThat(send(delete).get("status").getAsString()).as("an ordinary name is still deleted").isEqualTo("ok");
    }

    @Test
    @DisplayName("an existing entry whose name on disk cannot be determined is refused and stays")
    void unknownNameOnDiskIsRefused() throws IOException {
        write("plugins/a.txt", "source\n");
        files.useEntryNamesForTesting(entry -> {
            throw new IOException("unreadable directory");
        });
        assertError(move("plugins/a.txt", "plugins/b.txt"), "path_not_allowed");
        assertThat(tree()).containsExactly("plugins/a.txt");
    }

    @Test
    @DisplayName("a file in a directory the server may not list is refused and stays")
    void aDirectoryThatCannotBeListedIsRefused() throws IOException {
        write("plugins/sub/a.txt", "source\n");
        Path directory = tmp.resolve("plugins/sub");
        org.junit.jupiter.api.Assumptions.assumeTrue(Files.getFileStore(directory).supportsFileAttributeView("posix"));
        Files.setPosixFilePermissions(directory, java.nio.file.attribute.PosixFilePermissions.fromString("-wx------"));
        try {
            org.junit.jupiter.api.Assumptions.assumeFalse(Files.isReadable(directory), "needs a user who is not root");
            JsonObject delete = ContractFixtures.object("fixtures/agent/files.delete/valid/file.json");
            delete.getAsJsonObject("payload").addProperty("path", "plugins/sub/a.txt");
            for (JsonObject reply : List.of(send(delete), move("plugins/sub/a.txt", "plugins/b.txt"),
                    copy("plugins/sub/a.txt", "plugins/b.txt"))) {
                assertThat(assertError(reply, "path_not_allowed")).contains("could not be determined");
            }
        } finally {
            Files.setPosixFilePermissions(directory, java.nio.file.attribute.PosixFilePermissions.fromString("rwx------"));
        }
        assertThat(tree()).containsExactly("plugins/sub/a.txt");
    }

    @Test
    @DisplayName("protected names are compared without regard to case")
    void protectedNamesAreComparedWithoutRegardToCase() throws IOException {
        write("plugins/a.txt", "source\n");
        int[] letters = {0x17F, 0xDF, 0x1E9E, 0x212A, 0xFB00, 0xFB01, 0xFB02, 0xFB03, 0xFB04, 0xFB05, 0xFB06};
        String[] plain = {"s", "ss", "ss", "k", "ff", "fi", "fl", "ffi", "ffl", "st", "st"};
        for (int i = 0; i < letters.length; i++) {
            assertThat(FileOperationManager.comparable(Character.toString(letters[i]))).isEqualTo(plain[i]);
        }
        for (String name : new String[] {"run.\u017Fh", "A.cla\u00DF", "A.cla\u1E9E", "a.\u212Aey", "whiteli\uFB05.json",
                "whiteli\uFB06.json", "RUN.SH", "Server.Properties"}) {
            for (JsonObject reply : List.of(create("plugins/" + name, "file"), move("plugins/a.txt", "plugins/" + name),
                    copy("plugins/a.txt", "plugins/" + name))) {
                assertThat(assertError(reply, "path_not_allowed")).contains("protected");
            }
        }
        assertThat(tree()).containsExactly("plugins/a.txt");
    }

    @Test
    @DisplayName("a name the file system cannot hold is refused as a path and recorded")
    void invalidNamesAreRefusedAndRecorded() throws IOException {
        write("plugins/a.txt", "source\n");
        String name = "plugins/\uD800.txt";
        JsonObject delete = ContractFixtures.object("fixtures/agent/files.delete/valid/file.json");
        JsonObject read = ContractFixtures.object("fixtures/agent/files.read/valid/config.json");
        JsonObject write = ContractFixtures.object("fixtures/agent/files.write/valid/with-base-version.json");
        for (JsonObject frame : List.of(delete, read, write)) {
            frame.getAsJsonObject("payload").addProperty("path", name);
        }
        for (JsonObject reply : List.of(create(name, "file"), create(name, "dir"), move("plugins/a.txt", name),
                copy("plugins/a.txt", name), move(name, "plugins/b.txt"), copy(name, "plugins/b.txt"),
                send(delete), send(read), send(write))) {
            assertThat(assertError(reply, "path_not_allowed")).contains("not a valid file name");
        }
        assertThat(audit).hasSize(9).allSatisfy(entry ->
                assertThat(entry.getVerdict()).isEqualTo(RemoteActionLog.Verdict.DENIED));
        assertThat(tree()).containsExactly("plugins/a.txt");
    }

    @Test
    @DisplayName("a name longer than the file system allows is refused for its length, not as the framework's config.yml")
    void tooLongNamesAreRefusedForTheirLength() throws IOException {
        write("plugins/a.txt", "source\n");
        write("plugins/UltiTools/config.yml", "language: en\n");
        List<String> before = tree();
        JsonObject write = ContractFixtures.object("fixtures/agent/files.write/valid/with-base-version.json");
        for (String name : List.of("plugins/" + "a".repeat(252) + ".yml", "plugins/" + "a".repeat(256) + "/new.yml",
                "plugins/UltiTools/config.yml." + "a".repeat(250))) {
            write.getAsJsonObject("payload").addProperty("path", name);
            for (JsonObject reply : List.of(create(name, "file"), create(name, "dir"), move("plugins/a.txt", name),
                    copy("plugins/a.txt", name), send(write))) {
                assertThat(assertError(reply, "path_not_allowed")).as(name).contains("longer than 255 bytes")
                        .doesNotContain("config.yml");
            }
        }
        assertThat(tree()).isEqualTo(before);
        ok(create("plugins/" + "a".repeat(251) + ".yml", "file"));
    }

    @Test
    @EnabledOnOs(OS.LINUX)
    @DisplayName("the length of a name counts in UTF-8 bytes")
    void nameLengthCountsInBytes() throws IOException {
        write("plugins/UltiTools/config.yml", "language: en\n");
        assertThat(assertError(create("plugins/" + "\u4E2D".repeat(84) + ".yml", "file"), "path_not_allowed"))
                .contains("longer than 255 bytes");
        ok(create("plugins/" + "\u4E2D".repeat(83) + ".yml", "file"));
    }

    @Test
    @DisplayName("the listed name is the entry's own when listed, else the entry with its file key, else none")
    void listedEntryPrefersTheOwnName() throws IOException {
        write("plugins/one.txt", "1");
        Files.createLink(tmp.resolve("plugins/two.txt"), tmp.resolve("plugins/one.txt"));
        write("plugins/sub/other.txt", "2");
        Path two = tmp.resolve("plugins/two.txt");
        Object key = Files.readAttributes(two, java.nio.file.attribute.BasicFileAttributes.class).fileKey();
        assertThat(FileOperationManager.listedEntry(two, key)).as("a second link is not the first").isEqualTo(two);

        Files.delete(tmp.resolve("plugins/one.txt"));
        assertThat(FileOperationManager.listedEntry(tmp.resolve("plugins/unlisted.txt"), key)).isEqualTo(two);
        org.assertj.core.api.Assertions.assertThatThrownBy(
                () -> FileOperationManager.listedEntry(tmp.resolve("plugins/sub/unlisted.txt"), key))
                .isInstanceOf(java.nio.file.NoSuchFileException.class);
    }

    // --------------------------------------------------------------------------------------- failures of one step

    /** Steps on the real file system, except those a test replaces. */
    private void useDisk(RemoteFileChanges.Disk disk) {
        handler.changes().useForTesting(disk, RemoteFileChanges.COPY_DEADLINE_MS);
    }

    @Test
    @DisplayName("a name taken between the check and the step keeps its content, with and without hard links")
    void aNameTakenAtTheLastMomentIsKept() throws IOException {
        write("plugins/a.txt", "source\n");
        for (boolean hardLinks : new boolean[] {true, false}) {
            useDisk(new RemoteFileChanges.Disk() {
                @Override
                void link(Path link, Path existing) throws IOException {
                    Files.write(link, "someone else\n".getBytes(StandardCharsets.UTF_8));
                    if (!hardLinks) {
                        throw new UnsupportedOperationException();
                    }
                    super.link(link, existing);
                }
            });
            assertError(move("plugins/a.txt", "plugins/b.txt"), "already_exists");
            assertThat(tmp.resolve("plugins/b.txt")).hasContent("someone else\n");
            Files.delete(tmp.resolve("plugins/b.txt"));
            assertError(copy("plugins/a.txt", "plugins/b.txt"), "already_exists");
            assertThat(tmp.resolve("plugins/b.txt")).hasContent("someone else\n");
            Files.delete(tmp.resolve("plugins/b.txt"));
            assertThat(tree()).as("the source stays and nothing is left over").containsExactly("plugins/a.txt");
        }
    }

    @Test
    @DisplayName("without hard links, refused as unsupported or as not permitted, a move and a copy still work")
    void worksWithoutHardLinks() throws IOException {
        for (Exception refused : new Exception[] {new UnsupportedOperationException(),
                new java.nio.file.FileSystemException("b", "a", "Operation not permitted")}) {
            write("plugins/a.txt", "source\n");
            write("plugins/taken.txt", "keep me\n");
            useDisk(new RemoteFileChanges.Disk() {
                @Override
                void link(Path link, Path existing) throws IOException {
                    if (refused instanceof IOException) {
                        throw (IOException) refused;
                    }
                    throw (RuntimeException) refused;
                }
            });
            ok(copy("plugins/a.txt", "plugins/copy.txt"));
            ok(move("plugins/a.txt", "plugins/moved.txt"));
            assertError(move("plugins/moved.txt", "plugins/taken.txt"), "already_exists");
            assertThat(tree()).containsExactly("plugins/copy.txt", "plugins/moved.txt", "plugins/taken.txt");
            assertThat(tmp.resolve("plugins/copy.txt")).hasContent("source\n");
            assertThat(tmp.resolve("plugins/moved.txt")).hasContent("source\n");
            assertThat(tmp.resolve("plugins/taken.txt")).hasContent("keep me\n");
            Files.delete(tmp.resolve("plugins/copy.txt"));
            Files.delete(tmp.resolve("plugins/moved.txt"));
        }
    }

    @Test
    @DisplayName("without hard links a failed rename removes the reserved name, unless someone wrote into it")
    void failedRenameRemovesOnlyItsOwnReservation() throws IOException {
        write("plugins/a.txt", "source\n");
        for (boolean written : new boolean[] {false, true}) {
            useDisk(new RemoteFileChanges.Disk() {
                @Override
                void link(Path link, Path existing) {
                    throw new UnsupportedOperationException();
                }

                @Override
                void rename(Path from, Path to) throws IOException {
                    if (written) {
                        Files.write(to, "someone else\n".getBytes(StandardCharsets.UTF_8));
                    }
                    throw new IOException("I/O error");
                }
            });
            assertError(move("plugins/a.txt", "plugins/b.txt"), "write_denied");
            assertThat(tmp.resolve("plugins/a.txt")).hasContent("source\n");
            assertThat(Files.exists(tmp.resolve("plugins/b.txt"))).isEqualTo(written);
        }
    }

    @Test
    @DisplayName("a source that cannot be removed keeps its name and the new name is taken back")
    void failedRemovalTakesTheNewNameBack() throws IOException {
        write("plugins/a.txt", "source\n");
        useDisk(new RemoteFileChanges.Disk() {
            @Override
            void delete(Path path) throws IOException {
                if (path.endsWith("a.txt")) {
                    throw new java.nio.file.AccessDeniedException(path.toString());
                }
                super.delete(path);
            }
        });
        assertThat(assertError(move("plugins/a.txt", "plugins/b.txt"), "write_denied"))
                .isEqualTo("The server could not make this change; nothing was changed.");
        assertThat(tree()).containsExactly("plugins/a.txt");
        assertThat(tmp.resolve("plugins/a.txt")).hasContent("source\n");
    }

    @Test
    @DisplayName("when neither name can be removed both stay, with the content, and the reply says so")
    void bothNamesStayWhenNothingCanBeRemoved() throws IOException {
        write("plugins/a.txt", "source\n");
        useDisk(new RemoteFileChanges.Disk() {
            @Override
            void delete(Path path) throws IOException {
                throw new java.nio.file.AccessDeniedException(path.toString());
            }
        });
        assertThat(assertError(move("plugins/a.txt", "plugins/b.txt"), "write_denied")).contains("both names");
        assertThat(tmp.resolve("plugins/a.txt")).hasContent("source\n");
        assertThat(tmp.resolve("plugins/b.txt")).hasContent("source\n");
    }

    @Test
    @DisplayName("a source replaced between the two steps of a move keeps its new content")
    void aSourceReplacedDuringTheMoveIsKept() throws IOException {
        write("plugins/a.txt", "old\n");
        useDisk(new RemoteFileChanges.Disk() {
            @Override
            void link(Path link, Path existing) throws IOException {
                super.link(link, existing);
                Path saved = Files.write(existing.resolveSibling("saved"), "new\n".getBytes(StandardCharsets.UTF_8));
                Files.move(saved, existing, java.nio.file.StandardCopyOption.ATOMIC_MOVE);
            }
        });
        assertThat(assertError(move("plugins/a.txt", "plugins/b.txt"), "internal_error")).contains("replaced while");
        assertThat(tree()).containsExactly("plugins/a.txt");
        assertThat(tmp.resolve("plugins/a.txt")).hasContent("new\n");
    }

    @Test
    @DisplayName("a write error in the middle of a copy leaves neither target nor temporary file")
    void failedCopyLeavesNothing() throws IOException {
        Files.write(tmp.resolve("plugins/big"), new byte[300_000]);
        useDisk(copying(written -> {
            if (written > 100_000) {
                throw new IOException("No space left on device");
            }
        }));
        assertError(copy("plugins/big", "plugins/out"), "write_denied");
        assertThat(tree()).containsExactly("plugins/big");
        assertThat(tmp.resolve("plugins/big")).hasSize(300_000);
    }

    @Test
    @DisplayName("a copy larger than the free space is refused before anything is written")
    void aCopyThatDoesNotFitIsRefused() throws IOException {
        try (java.io.RandomAccessFile sparse = new java.io.RandomAccessFile(tmp.resolve("plugins/huge").toFile(), "rw")) {
            sparse.setLength(tmp.toFile().getUsableSpace() + (64L << 30));
        }
        useDisk(copying(written -> {
            throw new AssertionError("nothing may be written");
        }));
        assertThat(assertError(copy("plugins/huge", "plugins/out"), "write_denied")).contains("not enough free space");
        assertThat(tree()).containsExactly("plugins/huge");
    }

    @Test
    @DisplayName("a source changed while it is read is refused; a large file that only grew is copied as it was")
    void aSourceChangedWhileReadIsRefused() throws IOException {
        channel.setLimits(CloudLimits.fromWelcome(RemoteFilesEndToEndTest.welcome(1024)));
        Path source = tmp.resolve("plugins/source");
        Object[][] cases = {
                {1000, (Step) written -> Files.write(source, new byte[10], java.nio.file.StandardOpenOption.APPEND), false},
                {1000, (Step) written -> rewrite(source, 1000), false},
                {200_000, (Step) written -> rewrite(source, 200_000), false},
                {200_000, (Step) written -> rewrite(source, 10), false},
                {200_000, (Step) written -> Files.write(source, new byte[10],
                        java.nio.file.StandardOpenOption.APPEND), true},
        };
        for (Object[] change : cases) {
            int size = (Integer) change[0];
            rewrite(source, size);
            Files.setLastModifiedTime(source, java.nio.file.attribute.FileTime.fromMillis(1_000_000L));
            useDisk(copying((Step) change[1]));
            JsonObject reply = copy("plugins/source", "plugins/out");
            if ((Boolean) change[2]) {
                assertThat(ok(reply).get("sizeBytes").getAsLong()).isEqualTo(size);
                assertThat(tmp.resolve("plugins/out")).hasSize(size);
            } else {
                assertThat(assertError(reply, "internal_error")).contains("changed while it was being copied");
                assertThat(tree()).containsExactly("plugins/source");
            }
        }
    }

    @Test
    @DisplayName("a copy stops when the server shuts down or its time is over, and leaves nothing behind")
    void aCopyCanBeStopped() throws IOException {
        Files.write(tmp.resolve("plugins/big"), new byte[300_000]);
        useDisk(copying(written -> running = false));
        assertThat(assertError(copy("plugins/big", "plugins/out"), "internal_error")).contains("shutting down");
        assertThat(tree()).containsExactly("plugins/big");

        running = true;
        handler.changes().useForTesting(copying(written -> pause(20)), 10L);
        assertThat(assertError(copy("plugins/big", "plugins/out"), "internal_error")).contains("in time");
        assertThat(tree()).containsExactly("plugins/big");
    }

    @Test
    @DisplayName("a target directory swapped for a link while copying gets nothing, inside or outside the roots")
    void aSwappedDirectoryIsNoticed() throws IOException {
        write("plugins/a.txt", "source\n");
        Files.createDirectories(tmp.resolve("outside"));
        Files.createDirectories(tmp.resolve("plugins/other"));
        String[][] cases = {{"outside", "path_not_allowed"}, {"plugins/other", "write_denied"}};
        for (String[] swapped : cases) {
            Path directory = Files.createDirectories(tmp.resolve("plugins/dir"));
            useDisk(copying(written -> {
                Files.move(directory, tmp.resolve("plugins/dir-old"));
                Files.createSymbolicLink(directory, tmp.resolve(swapped[0]));
            }));
            assertError(copy("plugins/a.txt", "plugins/dir/out.txt"), swapped[1]);
            assertThat(tmp.resolve(swapped[0])).isEmptyDirectory();
            Files.delete(directory);
            try (Stream<Path> left = Files.list(tmp.resolve("plugins/dir-old"))) {
                for (Path leftover : left.collect(Collectors.toList())) {
                    assertThat(leftover.getFileName().toString()).startsWith(RemoteFileChanges.TEMPORARY_PREFIX);
                    Files.delete(leftover);
                }
            }
            Files.delete(tmp.resolve("plugins/dir-old"));
        }
    }

    @Test
    @DisplayName("a copy deletes no file but its own, whatever the name and age of the others")
    void aCopyDeletesOnlyItsOwnFile() throws IOException {
        write("plugins/a.txt", "source\n");
        write("plugins/kept.txt", "keep me\n");
        String[] names = {"plugins/sub/.ultitools-copy-123.tmp", "plugins/sub/.ultitools-copy-1.tmp"};
        write(names[0], "x");
        send(request("files.move", "plugins/kept.txt", names[1]));
        for (String name : tree()) {
            Files.setLastModifiedTime(tmp.resolve(name), java.nio.file.attribute.FileTime.fromMillis(
                    System.currentTimeMillis() - TimeUnit.DAYS.toMillis(2)));
        }
        List<String> before = tree();
        ok(copy("plugins/a.txt", "plugins/sub/b.txt"));
        assertThat(tree()).containsAll(before).hasSize(before.size() + 1);
    }

    @Test
    @DisplayName("a file moved beside a configuration file is still there after that file was loaded")
    void aMovedFileSurvivesTheNextConfigurationLoad() throws IOException {
        write("plugins/kept.txt", "keep me\n");
        Path config = tmp.resolve("plugins/sub/config.yml");
        write("plugins/sub/config.yml", "a: 1\n");
        for (String suffix : new String[] {".tmp-0123456789abcdef", ".tmp-0123456789ABCDEF", ".tmp-0123456789abcdef."}) {
            assertError(move("plugins/kept.txt", "plugins/sub/config.yml" + suffix), "path_not_allowed");
        }
        com.ultikits.ultitools.config.document.AtomicConfigWriter.finishStartupMaintenance(config, null);
        assertThat(tree()).containsExactly("plugins/kept.txt", "plugins/sub/config.yml");
    }

    @ParameterizedTest
    @ValueSource(strings = {"plugins/sub/config.yml.tmp-0123456789abcdef", "plugins/UltiTools/plugins/Mod-1.0.jar.part",
            "plugins/UltiTools/bootstrap/.contributions-1.tmp", "plugins/UltiTools/bootstrap/datapacks/m.a.zip",
            "plugins/UltiTools/messages/reference/xx.yml", "plugins/sub/data/.ultitools-journal/5.tmp",
            "plugins/sub/data/table.ultitools-journal/tmp/x.part",
            "plugins/sub/UltiTools/snapshots/2026-12-28_040512-daily/notes.txt"})
    @DisplayName("nothing new gets a name, or a place, whose files the framework deletes by itself")
    void namesTheFrameworkCleansUpAreRefused(String target) throws IOException {
        write("plugins/a.txt", "source\n");
        Files.createDirectories(tmp.resolve(target).getParent());
        for (JsonObject reply : List.of(create(target, "file"), create(target, "dir"), move("plugins/a.txt", target),
                copy("plugins/a.txt", target))) {
            assertThat(assertError(reply, "path_not_allowed")).contains("the framework deletes");
        }
        assertThat(tmp.resolve(target)).doesNotExist();
        assertThat(tree()).containsExactly("plugins/a.txt");
        assertThat(audit).hasSize(4).allSatisfy(entry ->
                assertThat(entry.getVerdict()).isEqualTo(RemoteActionLog.Verdict.DENIED));
    }

    @Test
    @DisplayName("ordinary names that only look similar are allowed")
    void similarNamesAreAllowed() throws IOException {
        for (String name : new String[] {"plugins/sub/a.tmp", "plugins/sub/a.tmp-0123", "plugins/sub/a.part",
                "plugins/sub/reference/en.yml", "plugins/sub/bootstrap/a.yml", "plugins/sub/messages/en.yml"}) {
            Files.createDirectories(tmp.resolve(name).getParent());
            ok(create(name, "file"));
            assertThat(tmp.resolve(name)).isEmptyFile();
        }
    }

    @Test
    @DisplayName("a move to another file system is refused and changes nothing")
    void anotherFileSystemIsRefused() throws Exception {
        Path shm = Path.of("/dev/shm");
        org.junit.jupiter.api.Assumptions.assumeTrue(Files.isWritable(shm)
                && !Files.getFileStore(shm).equals(Files.getFileStore(tmp)), "needs a second file system");
        Path other = Files.createTempDirectory(shm, "ulti-move");
        try {
            pointManagerAt(files, tmp, tmp.resolve("plugins"), Files.createSymbolicLink(tmp.resolve("other"), other));
            write("plugins/a.txt", "source\n");
            assertThat(assertError(move("plugins/a.txt", "other/b.txt"), "write_denied"))
                    .contains("different file systems");
            assertThat(other).isEmptyDirectory();
            assertThat(tmp.resolve("plugins/a.txt")).hasContent("source\n");
            ok(copy("plugins/a.txt", "other/b.txt"));
            assertThat(other.resolve("b.txt")).hasContent("source\n");
        } finally {
            Files.deleteIfExists(other.resolve("b.txt"));
            Files.delete(other);
        }
    }

    // --------------------------------------------------------------------------------------- two at once

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("two requests for one new name: exactly one succeeds, the other is already_exists, no content is lost")
    void exactlyOneRequestGetsTheName(boolean hardLinks) throws Exception {
        RemoteFileChanges.Disk disk = hardLinks ? new RemoteFileChanges.Disk() : new RemoteFileChanges.Disk() {
            @Override
            void link(Path link, Path existing) {
                throw new UnsupportedOperationException();
            }
        };
        RemoteFileOperations second = new RemoteFileOperations(files, tmp.toFile(), audit::add, () -> true);
        handler.changes().useForTesting(disk, RemoteFileChanges.COPY_DEADLINE_MS);
        second.changes().useForTesting(disk, RemoteFileChanges.COPY_DEADLINE_MS);
        String[][] pairs = {{"files.move", "files.move"}, {"files.copy", "files.copy"}, {"files.move", "files.copy"},
                {"files.create", "files.move"}, {"files.create", "files.create"}};
        for (int round = 0; round < 60; round++) {
            String[] pair = pairs[round % pairs.length];
            write("plugins/one", "one");
            write("plugins/two", "two");
            java.util.concurrent.CyclicBarrier start = new java.util.concurrent.CyclicBarrier(2);
            java.util.concurrent.CompletableFuture<JsonObject> left = java.util.concurrent.CompletableFuture.supplyAsync(
                    () -> race(start, handler, pair[0], "plugins/one"));
            java.util.concurrent.CompletableFuture<JsonObject> right = java.util.concurrent.CompletableFuture.supplyAsync(
                    () -> race(start, second, pair[1], "plugins/two"));
            JsonObject[] replies = {left.get(30, TimeUnit.SECONDS), right.get(30, TimeUnit.SECONDS)};
            int winner = "ok".equals(replies[0].get("status").getAsString()) ? 0 : 1;
            ok(replies[winner]);
            assertError(replies[1 - winner], "already_exists");

            String[] names = {"one", "two"};
            String won = "files.create".equals(pair[winner]) ? "" : names[winner];
            assertThat(tmp.resolve("plugins/target")).hasContent(won);
            assertThat(tmp.resolve("plugins/" + names[1 - winner])).as("the loser's source").hasContent(names[1 - winner]);
            assertThat(Files.exists(tmp.resolve("plugins/" + names[winner])))
                    .isEqualTo(!"files.move".equals(pair[winner]));
            assertThat(tree()).allMatch(name -> List.of("plugins/one", "plugins/two", "plugins/target").contains(name));
            Files.delete(tmp.resolve("plugins/target"));
        }
    }

    private static JsonObject race(java.util.concurrent.CyclicBarrier start, RemoteFileOperations handler, String type,
                                   String source) {
        JsonObject frame;
        if ("files.create".equals(type)) {
            frame = ContractFixtures.object("fixtures/agent/files.create/valid/file.json");
            frame.getAsJsonObject("payload").addProperty("path", "plugins/target");
        } else {
            frame = request(type, source, "plugins/target");
        }
        AgentMessageRouter own = new AgentMessageRouter(capability -> true, capability -> "disabled");
        own.register(type, handler);
        RecordingChannel answers = new RecordingChannel();
        try {
            start.await(30, TimeUnit.SECONDS);
        } catch (Exception interrupted) {
            throw new IllegalStateException(interrupted);
        }
        own.dispatch(frame.toString(), answers);
        assertThat(answers.frames()).hasSize(1);
        return answers.frames().get(0).getAsJsonObject("payload");
    }

    // ---------------------------------------------------------------------------------------

    /** What happens after a part of a copy was written; {@code written} counts the bytes so far. */
    private interface Step {
        void after(long written) throws IOException;
    }

    /** The real file system, with {@code step} run once per written part. */
    private static RemoteFileChanges.Disk copying(Step step) {
        return new RemoteFileChanges.Disk() {
            @Override
            java.io.OutputStream open(Path temporary) throws IOException {
                return new java.io.FilterOutputStream(super.open(temporary)) {
                    private long written;

                    @Override
                    public void write(byte[] bytes, int offset, int length) throws IOException {
                        out.write(bytes, offset, length);
                        written += length;
                        step.after(written);
                    }
                };
            }
        };
    }

    private static void rewrite(Path file, int size) throws IOException {
        Files.write(file, new byte[size]);
    }

    private static void pause(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private JsonObject create(String path, String type) {
        JsonObject frame = ContractFixtures.object("fixtures/agent/files.create/valid/file.json");
        frame.getAsJsonObject("payload").addProperty("path", path);
        frame.getAsJsonObject("payload").addProperty("type", type);
        return send(frame);
    }

    private JsonObject move(String from, String to) {
        return send(request("files.move", from, to));
    }

    private JsonObject copy(String from, String to) {
        return send(request("files.copy", from, to));
    }

    static JsonObject request(String type, String from, String to) {
        JsonObject frame = ContractFixtures.object("fixtures/agent/" + type + "/valid/basic.json");
        frame.getAsJsonObject("payload").addProperty("from", from);
        frame.getAsJsonObject("payload").addProperty("to", to);
        return frame;
    }

    /** @return the payload of the one reply, of the request's own result type */
    private JsonObject send(JsonObject frame) {
        channel.clear();
        router.dispatch(frame.toString(), channel);
        assertThat(channel.frames()).hasSize(1);
        JsonObject reply = channel.frames().get(0);
        assertThat(reply.get("type").getAsString()).as(reply.toString())
                .isEqualTo(frame.get("type").getAsString() + ".result");
        assertThat(reply.get("replyTo").getAsString()).isEqualTo(frame.get("id").getAsString());
        return reply.getAsJsonObject("payload");
    }

    static JsonObject ok(JsonObject payload) {
        assertThat(payload.get("status").getAsString()).as(payload.toString()).isEqualTo("ok");
        return payload.getAsJsonObject("data");
    }

    static String assertError(JsonObject payload, String code) {
        assertThat(payload.get("status").getAsString()).as(payload.toString()).isEqualTo("error");
        assertThat(payload.get("code").getAsString()).as(payload.toString()).isEqualTo(code);
        return payload.get("message").getAsString();
    }

    private byte[] write(String relative, String content) throws IOException {
        Path target = tmp.resolve(relative);
        Files.createDirectories(target.getParent());
        return Files.readAllBytes(Files.write(target, content.getBytes(StandardCharsets.UTF_8)));
    }

    private List<String> tree() {
        return tree(tmp);
    }

    /** Every entry that is not a directory, sorted: a leftover temporary file or empty target shows up here. */
    static List<String> tree(Path root) {
        try (Stream<Path> walk = Files.walk(root)) {
            return walk.filter(path -> !Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS))
                    .map(path -> root.relativize(path).toString()).sorted().collect(Collectors.toList());
        } catch (IOException failure) {
            throw new java.io.UncheckedIOException(failure);
        }
    }

    static void pointManagerAt(FileOperationManager manager, Path serverRoot, Path... roots) throws Exception {
        Field serverRootField = FileOperationManager.class.getDeclaredField("serverRoot");
        serverRootField.setAccessible(true);
        serverRootField.set(manager, serverRoot.toFile());
        Field editableRoots = FileOperationManager.class.getDeclaredField("editableRoots");
        editableRoots.setAccessible(true);
        editableRoots.set(manager, Stream.of(roots).map(Path::toFile).collect(Collectors.toList()));
    }
}
