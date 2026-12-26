package com.ultikits.ultitools.manager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.logging.Logger;
import java.util.stream.Stream;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import com.google.gson.JsonObject;
import com.ultikits.ultitools.contract.ContractFixtures;
import com.ultikits.ultitools.contract.RecordingChannel;
import com.ultikits.ultitools.entities.Capability;
import com.ultikits.ultitools.utils.AgentMessageRouter;
import com.ultikits.ultitools.utils.ServerRoot;
import com.ultikits.ultitools.utils.TestHelper;

/**
 * The framework's own {@code config.yml} is changed on the server only: {@code files.write},
 * {@code files.delete}, {@code files.create}, {@code files.move}, {@code files.copy} and an upload refuse it wherever the
 * data folder is and however the request reaches it, while reading it, downloading it, copying it elsewhere and changing
 * any other plugin's configuration work.
 */
@DisplayName("the framework's own config.yml is changed on the server only")
@ExtendWith(TestHelper.UltiToolsStateExtension.class)
class ServerOnlyConfigFileOperationsTest {

    private static final String CONFIG = "plugins/UltiTools/config.yml";
    private static final String ORIGINAL = "enabled: true\n";
    private static final String REFUSAL = "Blocked — the framework's own config.yml, and any file beside it whose name"
            + " starts with 'config.yml.', can only be changed on the server. This restriction cannot be changed"
            + " through configuration.";

    @TempDir
    Path tmp;

    private ServerRoot.TestScope scope;
    private FileOperationManager files;
    private AgentMessageRouter router;
    private final RecordingChannel channel = new RecordingChannel();
    private final List<RemoteActionLog.Entry> audit = new ArrayList<>();

    @BeforeEach
    void setUp() throws Exception {
        Files.createDirectories(tmp.resolve("plugins"));
        Files.createDirectories(tmp.resolve("logs"));
        scope = ServerRoot.overrideForTestBoot(tmp.toFile());
        startWithDataFolder(tmp.resolve("plugins/UltiTools"));
    }

    @AfterEach
    void tearDown() {
        scope.close();
    }

    private void startWithDataFolder(Path dataFolder) throws Exception {
        YamlConfiguration config = new YamlConfiguration();
        config.set(Capability.FILE_WRITE.getConfigPath(), true);
        TestHelper.mockUltiToolsInstance(ultiTools -> {
            lenient().when(ultiTools.getLogger()).thenReturn(mock(Logger.class));
            lenient().when(ultiTools.getConfig()).thenReturn(config);
            lenient().when(ultiTools.getDataFolder()).thenReturn(dataFolder.toFile());
        });
        files = new FileOperationManager();
        RemoteFileOperations handler = new RemoteFileOperations(files, tmp.toFile(), audit::add, () -> true);
        router = new AgentMessageRouter(capability -> true, capability -> "disabled");
        router.register("files.list", handler);
        router.register("files.read", handler);
        router.register("files.write", handler);
        router.register("files.delete", handler);
        router.register("files.create", handler);
        router.register("files.move", handler);
        router.register("files.copy", handler);
        RemoteFileTransfers transfers = new RemoteFileTransfers(handler.changes(), () -> 0L);
        RemoteFileTransfers.TYPES.forEach(type -> router.register(type, transfers));
    }

    @Test
    @DisplayName("a write and a delete are refused, recorded as denied, and leave every byte")
    void writeAndDeleteAreRefused() throws IOException {
        Path config = write(CONFIG);

        assertServerOnly(CONFIG, config);

        assertThat(audit).extracting(RemoteActionLog.Entry::getAction).containsExactly("files.write", "files.delete");
        assertThat(audit).extracting(RemoteActionLog.Entry::getVerdict)
                .containsOnly(RemoteActionLog.Verdict.DENIED);
        assertThat(audit).extracting(RemoteActionLog.Entry::getReason).containsOnly(REFUSAL);
    }

    @Test
    @DisplayName("reading and listing it work as before")
    void readAndListStillWork() throws IOException {
        write(CONFIG);

        JsonObject read = dispatch(request("files.read/valid/config.json", CONFIG));
        assertThat(read.get("status").getAsString()).isEqualTo("ok");
        assertThat(read.getAsJsonObject("data").get("content").getAsString()).isEqualTo(ORIGINAL);

        JsonObject listed = dispatch(request("files.list/valid/plugins-dir.json", "plugins/UltiTools"));
        assertThat(listed.getAsJsonObject("data").getAsJsonArray("entries").toString()).contains("\"config.yml\"");
    }

    @Test
    @DisplayName("the rule follows the data folder the framework really uses")
    void ruleFollowsTheDataFolder() throws Exception {
        Path config = write("plugins/relocated/config.yml");
        write(CONFIG);
        startWithDataFolder(tmp.resolve("plugins/relocated"));

        assertServerOnly("plugins/relocated/config.yml", config);
        assertChangeable(CONFIG);
    }

    @ParameterizedTest
    @ValueSource(strings = {"CONFIG.YML", "Config.yml", "config.yml.ultitools-backup-0123456789abcdef",
        "config.yml.tmp-0123456789abcdef", "config.yml.bak", "CONFIG.yml.BAK"})
    @DisplayName("a case variant, a backup and a staged copy beside it are refused too")
    void variantsAndCopiesBesideItAreRefused(String name) throws IOException {
        write(CONFIG);
        assertServerOnly("plugins/UltiTools/" + name, write("plugins/UltiTools/" + name));
    }

    @ParameterizedTest
    @ValueSource(strings = {"plugins/./UltiTools/config.yml", "plugins/UltiTools/../UltiTools/config.yml",
        "/plugins/UltiTools/config.yml", "plugins//UltiTools/./config.yml", "logs/../plugins/UltiTools/config.yml"})
    @DisplayName("a '.', '..' or doubled separator in the path does not change the answer")
    void pathSpellingsAreRefused(String path) throws IOException {
        write(CONFIG);
        for (FileOperationManager.ResolveMode mode : FileOperationManager.ResolveMode.values()) {
            assertThat(files.resolveTarget(path, mode).getDecision().isAllowed()).as("%s", mode)
                    .isEqualTo(mode == FileOperationManager.ResolveMode.FOLLOW);
        }
    }

    @Test
    @DisplayName("a linked parent directory reaches the same file and is refused")
    void linkedParentDirectoryIsRefused() throws IOException {
        Path config = write(CONFIG);
        symlink(tmp.resolve("plugins/alias"), config.getParent());
        assertServerOnly("plugins/alias/config.yml", config);
    }

    @Test
    @DisplayName("when the data folder is reached through links, the links and the real file are refused")
    void linkedDataFolderIsRefused() throws IOException {
        Path config = write("plugins/storage/config.yml");
        symlink(tmp.resolve("plugins/second"), Path.of("storage"));
        symlink(tmp.resolve("plugins/UltiTools"), Path.of("second"));

        assertServerOnly(CONFIG, config);
        assertServerOnly("plugins/storage/config.yml", config);
        assertRefused(deleteRequest("plugins/UltiTools"));
        assertRefused(deleteRequest("plugins/second"));
        assertThat(tmp.resolve(CONFIG)).hasContent(ORIGINAL);
    }

    @Test
    @DisplayName("when config.yml is itself a link, every link of the chain and the real file are refused")
    void linkedConfigIsRefused() throws IOException {
        Path real = write("plugins/shared/settings.yml");
        Path copy = write("plugins/shared/settings.yml.ultitools-backup-0123456789abcdef");
        Files.createDirectories(tmp.resolve("plugins/UltiTools"));
        symlink(tmp.resolve("plugins/shared/middle.yml"), real);
        symlink(tmp.resolve(CONFIG), Path.of("../shared/middle.yml"));

        assertServerOnly(CONFIG, real);
        assertServerOnly("plugins/shared/middle.yml", real);
        assertServerOnly("plugins/shared/settings.yml", real);
        assertServerOnly("plugins/shared/" + copy.getFileName(), copy);
        assertThat(Files.isSymbolicLink(tmp.resolve(CONFIG))).isTrue();
        assertThat(Files.isSymbolicLink(tmp.resolve("plugins/shared/middle.yml"))).isTrue();
        write("plugins/shared/other.yml");
        assertChangeable("plugins/shared/other.yml");
    }

    @Test
    @DisplayName("a hard link to it under another name is refused")
    void hardLinkIsRefused() throws IOException {
        Path config = write(CONFIG);
        Path other = Files.createDirectories(tmp.resolve("plugins/Example")).resolve("notes.yml");
        try {
            Files.createLink(other, config);
        } catch (UnsupportedOperationException | IOException cannotLink) {
            Assumptions.abort("This filesystem cannot create hard links: " + cannotLink);
        }
        assertServerOnly("plugins/Example/notes.yml", config);
        assertThat(other).hasContent(ORIGINAL);
    }

    @Test
    @DisplayName("an unrelated link that points at it can still be removed as a link")
    void unrelatedLinkCanBeRemoved() throws IOException {
        Path config = write(CONFIG);
        Path alias = tmp.resolve("plugins/alias.yml");
        symlink(alias, config);

        assertRefused(writeRequest("plugins/alias.yml", config));
        assertThat(dispatch(deleteRequest("plugins/alias.yml")).get("status").getAsString()).isEqualTo("ok");
        assertThat(Files.exists(alias, LinkOption.NOFOLLOW_LINKS)).isFalse();
        assertThat(config).hasContent(ORIGINAL);
    }

    @ParameterizedTest
    @ValueSource(strings = {"plugins/Example/config.yml", "plugins/UltiTools/pluginConfig/Example/config.yml",
        "plugins/UltiTools/other.yml", "plugins/config.yml"})
    @DisplayName("any other configuration file is still written and deleted, with or without a framework config")
    void otherConfigurationsStayChangeable(String path) throws IOException {
        write(path);
        assertChangeable(path);
        write(CONFIG);
        write(path);
        assertChangeable(path);
    }

    @ParameterizedTest(name = "{0}, config.yml exists: {1}")
    @CsvSource({"config.yml, true", "config.yml, false", "CONFIG.YML, true", "CONFIG.YML, false",
        "config.yml.bak, true", "config.yml.bak, false",
        "config.yml.ultitools-backup-0123456789abcdef, true", "config.yml.ultitools-backup-0123456789abcdef, false"})
    @DisplayName("nothing can be created, moved or copied to its name or beside it as a copy")
    void nothingNewTakesItsName(String name, boolean exists) throws IOException {
        Files.createDirectories(tmp.resolve("plugins/UltiTools"));
        if (exists) {
            write(CONFIG);
        }
        Files.writeString(tmp.resolve("plugins/own.txt"), "enabled: panel\n");
        assertNothingLandsOn("plugins/UltiTools/" + name);
    }

    @Test
    @DisplayName("a target reached through a linked directory is refused too")
    void aTargetThroughALinkedDirectoryIsRefused() throws IOException {
        Path config = write(CONFIG);
        symlink(tmp.resolve("plugins/alias"), config.getParent());
        Files.writeString(tmp.resolve("plugins/own.txt"), "enabled: panel\n");
        assertNothingLandsOn("plugins/alias/config.yml.bak");
        assertNothingLandsOn("plugins/alias/config.yml");
    }

    @Test
    @DisplayName("neither it, a copy beside it, a linked path to it nor a hard link to it can be moved away")
    void itCannotBeMovedAway() throws IOException {
        Path config = write(CONFIG);
        write("plugins/UltiTools/config.yml.ultitools-backup-0123456789abcdef");
        symlink(tmp.resolve("plugins/alias"), config.getParent());
        try {
            Files.createLink(tmp.resolve("plugins/notes.yml"), config);
        } catch (UnsupportedOperationException | IOException cannotLink) {
            Assumptions.abort("This filesystem cannot create hard links: " + cannotLink);
        }
        for (String source : List.of(CONFIG, "plugins/UltiTools/config.yml.ultitools-backup-0123456789abcdef",
                "plugins/alias/config.yml", "plugins/notes.yml")) {
            assertChangesNothing(RemoteFileChangesTest.request("files.move", source, "plugins/x.yml"));
        }
    }

    @Test
    @DisplayName("an entry is judged by its name on disk as well; reading it and copying it elsewhere still work")
    void theNameOnDiskCounts() throws IOException {
        write(CONFIG);
        Path named = write("plugins/UltiTools/named.txt");
        files.useEntryNamesForTesting(entry -> entry.endsWith("named.txt")
                ? entry.resolveSibling("config.yml.bak") : entry);

        assertServerOnly("plugins/UltiTools/named.txt", named);
        assertChangesNothing(RemoteFileChangesTest.request("files.move", "plugins/UltiTools/named.txt", "plugins/x.yml"));
        assertReadableAndCopyable("plugins/UltiTools/named.txt");
    }

    @Test
    @DisplayName("it can still be copied to another place")
    void itCanBeCopiedElsewhere() throws IOException {
        write(CONFIG);
        assertReadableAndCopyable(CONFIG);
        assertThat(tmp.resolve(CONFIG)).hasContent(ORIGINAL);
    }

    @ParameterizedTest
    @ValueSource(strings = {"config.yml", "config.yml.bak"})
    @DisplayName("an upload whose directory became a link to the data folder before its commit is refused and recorded")
    void anUploadIsJudgedAgainAtItsCommit(String name) throws IOException {
        Files.createDirectories(tmp.resolve("plugins/UltiTools"));
        Path directory = Files.createDirectories(tmp.resolve("plugins/dir"));
        String id = openTransfer(uploadRequest("plugins/dir/" + name));
        assertThat(dispatch(transferRequest("files.upload.chunk/valid/last-chunk.json", id, 0)).get("status").getAsString())
                .isEqualTo("ok");
        Files.delete(directory);
        symlink(directory, tmp.resolve("plugins/UltiTools"));

        assertChangesNothing(transferRequest("files.upload.commit/valid/basic.json", id, null));
    }

    @Test
    @DisplayName("it can still be downloaded, byte for byte")
    void itCanBeDownloaded() throws IOException {
        write(CONFIG);
        String id = openTransfer(request("files.download.open/valid/basic.json", CONFIG));
        JsonObject chunk = dispatch(transferRequest("files.download.chunk/valid/first.json", id, 0));
        assertThat(Base64.getDecoder().decode(chunk.getAsJsonObject("data").get("data").getAsString()))
                .isEqualTo(ORIGINAL.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    @DisplayName("another plugin's config.yml can be uploaded")
    void otherConfigurationsCanBeUploaded() throws IOException {
        Files.createDirectories(tmp.resolve("plugins/Example"));
        String id = openTransfer(uploadRequest("plugins/Example/config.yml"));
        dispatch(transferRequest("files.upload.chunk/valid/last-chunk.json", id, 0));
        assertThat(dispatch(transferRequest("files.upload.commit/valid/basic.json", id, null)).get("status").getAsString())
                .isEqualTo("ok");
        assertThat(tmp.resolve("plugins/Example/config.yml")).hasContent(ORIGINAL);
    }

    @Test
    @DisplayName("another plugin's config.yml can be created, moved and copied")
    void otherConfigurationsCanBeCreatedMovedAndCopied() throws IOException {
        write(CONFIG);
        Files.createDirectories(tmp.resolve("plugins/Example"));
        assertThat(dispatch(createRequest("plugins/Example/config.yml", "file")).get("status").getAsString())
                .isEqualTo("ok");
        assertThat(dispatch(RemoteFileChangesTest.request("files.move", "plugins/Example/config.yml",
                "plugins/Example/config.yml.bak")).get("status").getAsString()).isEqualTo("ok");
        assertThat(dispatch(RemoteFileChangesTest.request("files.copy", "plugins/Example/config.yml.bak",
                "plugins/Example/config.yml")).get("status").getAsString()).isEqualTo("ok");
        assertThat(tmp.resolve("plugins/Example/config.yml")).isEmptyFile();
    }

    private void assertNothingLandsOn(String target) throws IOException {
        assertChangesNothing(createRequest(target, "file"));
        assertChangesNothing(createRequest(target, "dir"));
        assertChangesNothing(RemoteFileChangesTest.request("files.move", "plugins/own.txt", target));
        assertChangesNothing(RemoteFileChangesTest.request("files.copy", "plugins/own.txt", target));
        Map<String, String> before = contents();
        audit.clear();
        assertRefused(uploadRequest(target));
        assertThat(contents()).isEqualTo(before);
        assertThat(audit).as("an upload that never opened is not recorded").isEmpty();
    }

    /** The request is refused with the rule, recorded once as denied, and every file keeps its name and bytes. */
    private void assertChangesNothing(JsonObject request) throws IOException {
        Map<String, String> before = contents();
        audit.clear();
        assertRefused(request);
        assertThat(contents()).as(request.toString()).isEqualTo(before);
        assertThat(audit).extracting(RemoteActionLog.Entry::getVerdict)
                .containsExactly(RemoteActionLog.Verdict.DENIED);
        assertThat(audit.get(0).getReason()).isEqualTo(REFUSAL);
    }

    private void assertReadableAndCopyable(String path) throws IOException {
        JsonObject read = dispatch(request("files.read/valid/config.json", path));
        assertThat(read.get("status").getAsString()).isEqualTo("ok");
        assertThat(read.getAsJsonObject("data").get("content").getAsString()).isEqualTo(ORIGINAL);
        assertThat(dispatch(RemoteFileChangesTest.request("files.copy", path, "plugins/x.yml"))
                .get("status").getAsString()).isEqualTo("ok");
        assertThat(tmp.resolve("plugins/x.yml")).hasContent(ORIGINAL);
    }

    /** Every entry under the server root with a file's content; a directory and a link have none. */
    private Map<String, String> contents() throws IOException {
        Map<String, String> found = new TreeMap<>();
        try (Stream<Path> walk = Files.walk(tmp)) {
            for (Path entry : walk.toList()) {
                found.put(tmp.relativize(entry).toString(),
                        Files.isRegularFile(entry, LinkOption.NOFOLLOW_LINKS) ? Files.readString(entry) : "");
            }
        }
        return found;
    }

    /** Announces an upload of {@link #ORIGINAL}. */
    private static JsonObject uploadRequest(String path) {
        JsonObject frame = request("files.upload.open/valid/basic.json", path);
        byte[] content = ORIGINAL.getBytes(StandardCharsets.UTF_8);
        frame.getAsJsonObject("payload").addProperty("sizeBytes", content.length);
        frame.getAsJsonObject("payload").addProperty("sha256", RemoteFileOperations.sha256Hex(content));
        return frame;
    }

    private String openTransfer(JsonObject request) {
        JsonObject payload = dispatch(request);
        assertThat(payload.get("status").getAsString()).as(payload.toString()).isEqualTo("ok");
        return payload.getAsJsonObject("data").get("transferId").getAsString();
    }

    /** A request within a transfer; an uploaded chunk is all of {@link #ORIGINAL}. */
    private static JsonObject transferRequest(String fixture, String id, Integer index) {
        JsonObject frame = ContractFixtures.object("fixtures/agent/" + fixture);
        JsonObject payload = frame.getAsJsonObject("payload");
        payload.addProperty("transferId", id);
        if (index != null) {
            payload.addProperty("index", index);
        }
        if (payload.has("data")) {
            payload.addProperty("data", Base64.getEncoder().encodeToString(ORIGINAL.getBytes(StandardCharsets.UTF_8)));
        }
        return frame;
    }

    private static JsonObject createRequest(String path, String type) {
        JsonObject frame = request("files.create/valid/file.json", path);
        frame.getAsJsonObject("payload").addProperty("type", type);
        return frame;
    }

    private void assertServerOnly(String path, Path file) throws IOException {
        assertRefused(writeRequest(path, file));
        assertThat(file).hasContent(ORIGINAL);
        assertRefused(deleteRequest(path));
        assertThat(file).hasContent(ORIGINAL);
    }

    private void assertRefused(JsonObject request) {
        JsonObject payload = dispatch(request);
        assertThat(payload.get("status").getAsString()).isEqualTo("error");
        assertThat(payload.get("code").getAsString()).isEqualTo("path_not_allowed");
        assertThat(payload.get("message").getAsString()).isEqualTo(REFUSAL);
    }

    private void assertChangeable(String path) throws IOException {
        Path file = tmp.resolve(path);
        assertThat(dispatch(writeRequest(path, file)).get("status").getAsString()).isEqualTo("ok");
        assertThat(file).hasContent("enabled: false\n");
        assertThat(dispatch(deleteRequest(path)).get("status").getAsString()).isEqualTo("ok");
        assertThat(file).doesNotExist();
    }

    private JsonObject dispatch(JsonObject request) {
        channel.clear();
        router.dispatch(request.toString(), channel);
        assertThat(channel.frames()).hasSize(1);
        return channel.frames().get(0).getAsJsonObject("payload");
    }

    private static JsonObject request(String fixture, String path) {
        JsonObject frame = ContractFixtures.object("fixtures/agent/" + fixture);
        frame.getAsJsonObject("payload").addProperty("path", path);
        return frame;
    }

    private static JsonObject writeRequest(String path, Path current) throws IOException {
        JsonObject frame = request("files.write/valid/with-base-version.json", path);
        frame.getAsJsonObject("payload").addProperty("content", "enabled: false\n");
        frame.getAsJsonObject("payload").addProperty("baseVersion",
                RemoteFileOperations.sha256Hex(Files.readAllBytes(current)));
        return frame;
    }

    private static JsonObject deleteRequest(String path) {
        return request("files.delete/valid/file.json", path);
    }

    private Path write(String relative) throws IOException {
        Path file = tmp.resolve(relative);
        Files.createDirectories(file.getParent());
        return Files.writeString(file, ORIGINAL);
    }

    private static void symlink(Path link, Path target) {
        try {
            Files.createSymbolicLink(link, target);
        } catch (UnsupportedOperationException | IOException cannotLink) {
            Assumptions.abort("This filesystem cannot create symbolic links: " + cannotLink);
        }
    }
}
