package com.ultikits.ultitools.manager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.ultikits.ultitools.contract.ContractFixtures;
import com.ultikits.ultitools.contract.RecordingChannel;
import com.ultikits.ultitools.utils.CloudTestAccess;
import com.ultikits.ultitools.utils.MockBukkitHelper;
import com.ultikits.ultitools.websocket.CloudChannel;
import com.ultikits.ultitools.websocket.CloudLimits;
import io.papermc.paper.plugin.configuration.PluginMeta;
import java.io.InputStream;
import java.io.StringReader;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.IntStream;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginDescriptionFile;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockbukkit.mockbukkit.MockBukkit;

/** Every snapshot here goes through the production encoder and framing, and is checked against the schema. */
@DisplayName("Plugin details and unloaded files in plugins.snapshot")
@Timeout(value = 60, unit = TimeUnit.SECONDS)
class PluginInventoryTest {

    @TempDir
    Path folder;

    private final List<Plugin> loaded = new ArrayList<>();
    private final List<URLClassLoader> loaders = new ArrayList<>();
    private final BlockingQueue<Runnable> mainThread = new LinkedBlockingQueue<>();
    private final RecordingChannel socket = new RecordingChannel();
    private final CloudChannel channel = CloudTestAccess.framed(socket);
    private final ServerMonitorManager monitor = mock(ServerMonitorManager.class);
    private Supplier<Path> where = () -> folder;
    private PluginInventory inventory;
    private AgentTelemetry telemetry;

    @BeforeEach
    void setUp() {
        MockBukkitHelper.ensureCleanState();
        MockBukkit.mock();
        lenient().when(monitor.currentStateSnapshot()).thenAnswer(call -> sample());
    }

    @AfterEach
    void tearDown() throws Exception {
        if (inventory != null) {
            inventory.close();
        }
        for (URLClassLoader loader : loaders) {
            loader.close();
        }
        MockBukkitHelper.safeUnmock();
    }

    // ---- which files count as not loaded ----

    @Test
    void aLoadedPluginIsKnownByItsFileNotByTheFileName() throws Exception {
        load("Economy", "renamed-by-the-operator.jar", "name: Economy\nmain: x.Y\nversion: 1\n");
        assertThat(snapshot().getAsJsonArray("notLoaded")).isEmpty();
    }

    @Test
    void aLoadedFileBehindALinkIsNotListed(@TempDir Path elsewhere) throws Exception {
        Path target = elsewhere.resolve("Economy.jar");
        Plugin plugin = loadFrom("Economy", target, "plugin.yml", "name: Economy\nmain: x.Y\nversion: 1\n");
        assertThat(plugin.getName()).isEqualTo("Economy");
        Files.createSymbolicLink(folder.resolve("Linked.jar"), target);
        PluginJars.write(folder.resolve("Other.jar"), "plugin.yml", "name: Other\nmain: x.Y\nversion: 1\n");
        assertThat(files(snapshot())).containsExactly("Other.jar");
    }

    @Test
    void aSecondFileOfALoadedPluginSaysSo() throws Exception {
        load("Economy", "Economy-2.jar", "name: Economy\nmain: x.Y\nversion: 2\n");
        PluginJars.write(folder.resolve("Economy-1.jar"), "plugin.yml", "name: Economy\nmain: x.Y\nversion: 1\n");
        JsonObject entry = only(snapshot());
        assertThat(entry.get("reason").getAsString()).isEqualTo("unknown");
        assertThat(entry.get("version").getAsString()).isEqualTo("1");
        assertThat(entry.get("message").getAsString()).isEqualTo("a plugin with this name is loaded already");
    }

    @Test
    void aPluginLoadedFromItsConvertedCopyIsKnownByTheOriginal() throws Exception {
        loadConverted("Economy", "name: Economy\nmain: x.Y\nversion: 2\n");
        assertThat(snapshot().getAsJsonArray("notLoaded")).isEmpty();
    }

    @Test
    void aSecondFileOfAConvertedPluginSaysSo() throws Exception {
        loadConverted("Economy", "name: Economy\nmain: x.Y\nversion: 2\n");
        PluginJars.write(folder.resolve("Economy-1.jar"), "plugin.yml", "name: Economy\nmain: x.Y\nversion: 1\n");
        JsonObject entry = only(snapshot());
        assertThat(entry.get("file").getAsString()).isEqualTo("Economy-1.jar");
        assertThat(entry.get("version").getAsString()).isEqualTo("1");
        assertThat(entry.get("message").getAsString()).isEqualTo("a plugin with this name is loaded already");
    }

    @ParameterizedTest(name = "converted: {0}")
    @ValueSource(booleans = {false, true})
    void aReplacedFileOfALoadedPluginIsStillItsFile(boolean converted) throws Exception {
        String descriptor = "name: Economy\nmain: x.Y\nversion: 2\n";
        if (converted) {
            loadConverted("Economy", descriptor);
        } else {
            load("Economy", "Economy.jar", descriptor);
        }
        inventory();
        inventory.serverStarted();
        assertThat(snapshot().getAsJsonArray("notLoaded")).isEmpty();
        PluginJars.write(folder.resolve("Economy.jar"), "plugin.yml", "name: Economy\nmain: x.Y\nversion: 33\n");
        PluginJars.write(folder.resolve("Economy-new.jar"), "plugin.yml", "name: Economy\nmain: x.Y\nversion: 33\n");
        JsonObject entry = only(snapshot());
        assertThat(entry.get("file").getAsString()).isEqualTo("Economy-new.jar");
        assertThat(entry.get("message").getAsString()).isEqualTo(PluginInventory.LATE);
    }

    @Test
    void whatIsNotAPluginFileIsPassedOver() throws Exception {
        Files.createDirectory(folder.resolve("Directory.jar"));
        Files.createSymbolicLink(folder.resolve("Broken.jar"), folder.resolve("gone"));
        Files.writeString(folder.resolve("notes.txt"), "x");
        PluginJars.write(folder.resolve("Plugin.JAR"), "plugin.yml", "name: Plugin\nmain: x.Y\nversion: 1\n");
        assertThat(files(snapshot())).containsExactly("Plugin.JAR");
    }

    // ---- why ----

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', textBlock = """
            nothing wrong   | plugin.yml | name: A;main: x.Y;version: 1                             | unknown            |       |
            missing depend  | plugin.yml | name: A;main: x.Y;version: 1;depend: [Economy, Vault]    | missing_dependency | Vault |
            listed spaces   | plugin.yml | name: A;main: x.Y;version: 1;depend: [My Lib]            | missing_dependency | My_Lib |
            provided name   | plugin.yml | name: A;main: x.Y;version: 1;depend: [Money]             | unknown            |       |
            soft only       | plugin.yml | name: A;main: x.Y;version: 1;softdepend: [Vault]         | unknown            |       |
            new api         | plugin.yml | name: A;main: x.Y;version: 1;api-version: '99.1'         | api_version        |       | this server does not accept api-version 99.1
            supported api   | plugin.yml | name: A;main: x.Y;version: 1;api-version: '26.3'         | unknown            |       |
            depend and api  | plugin.yml | name: A;main: x.Y;version: 1;api-version: 9;depend: [V]  | missing_dependency | V     |
            no name         | plugin.yml | main: x.Y;version: 1                                     | invalid_descriptor |       | plugin.yml has no name
            no main         | plugin.yml | name: A;version: 1                                       | invalid_descriptor |       | plugin.yml has no main
            no version      | plugin.yml | name: A;main: x.Y                                        | invalid_descriptor |       | plugin.yml has no version
            depend text     | plugin.yml | name: A;main: x.Y;version: 1;depend: Vault               | unknown            |       |
            bad yaml        | plugin.yml | name: [A;main                                            | invalid_descriptor |       | plugin.yml is not valid YAML
            itself          | plugin.yml | name: A;a: &a [*a]                                       | unknown            |       | plugin.yml cannot be read
            empty           | plugin.yml | #                                                        | invalid_descriptor |       | plugin.yml has no name
            other entries   | other.yml  | name: A                                                  | invalid_descriptor |       | the file has no paper-plugin.yml or plugin.yml
            paper no api    | paper-plugin.yml | name: A;main: x.Y;version: 1                       | invalid_descriptor |       | paper-plugin.yml has no api-version
            paper old list  | paper-plugin.yml | name: A;main: x.Y;version: 1;api-version: '26.3';dependencies: [{name: V, required: true}, {name: W}] | missing_dependency | V |
            paper sections  | paper-plugin.yml | name: A;main: x.Y;version: 1;api-version: '26.3';dependencies: {server: {V: {join-classpath: false}, W: {required: false}}, bootstrap: {B: {load: BEFORE}}} | missing_dependency | V B |
            """)
    void reasons(String title, String entry, String text, String reason, String missing, String message)
            throws Exception {
        Plugin economy = load("Economy", "Economy.jar", "name: Economy\nmain: x.Y\nversion: 1\nprovides: [Money]\n");
        assertThat(economy.getPluginMeta().getProvidedPlugins()).containsExactly("Money");
        PluginJars.write(folder.resolve("A.jar"), entry, text.replace(';', '\n'));
        JsonObject found = only(snapshot());
        assertThat(found.get("reason").getAsString()).isEqualTo(reason);
        assertThat(texts(found.getAsJsonArray("missing")))
                .isEqualTo(missing == null ? List.of() : List.of(missing.split(" ")));
        assertThat(found.get("message").isJsonNull() ? null : found.get("message").getAsString()).isEqualTo(message);
    }

    @Test
    void anUnreadableFileKeepsTheOthers() throws Exception {
        Files.writeString(folder.resolve("a-text.jar"), "not a zip");
        Files.createFile(folder.resolve("b-empty.jar"));
        PluginJars.write(folder.resolve("c-huge.jar"), "plugin.yml",
                "name: Huge\n#" + "x".repeat(PluginInventory.MAX_DESCRIPTOR_BYTES));
        byte[] whole = Files.readAllBytes(folder.resolve("c-huge.jar"));
        Files.write(folder.resolve("d-cut.jar"), Arrays.copyOf(whole, whole.length / 2));
        PluginJars.write(folder.resolve("e-good.jar"), "plugin.yml", "name: Good\nmain: x.Y\nversion: 1\n");
        JsonObject payload = snapshot();
        assertThat(files(payload)).containsExactly("a-text.jar", "b-empty.jar", "c-huge.jar", "d-cut.jar",
                "e-good.jar");
        List<String> messages = new ArrayList<>();
        for (JsonElement entry : payload.getAsJsonArray("notLoaded")) {
            assertThat(entry.getAsJsonObject().get("reason").getAsString()).isEqualTo("unknown");
            messages.add(entry.getAsJsonObject().get("message").toString());
        }
        String unreadable = "\"the file cannot be read as a JAR\"";
        assertThat(messages).containsExactly(unreadable, unreadable, "\"plugin.yml is too large to read\"",
                unreadable, "null");
    }

    /** Each level names the one below twice, so a few hundred bytes stand for 2^26 values. */
    @ParameterizedTest
    @ValueSource(strings = {"{a: *l%d, b: *l%d}", "[*l%d, *l%d]"})
    @Timeout(value = 8, unit = TimeUnit.SECONDS, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    void aDescriptorThatMultipliesItselfHurtsNoOtherFile(String level) throws Exception {
        StringBuilder text = new StringBuilder("name: Bomb\nmain: x.Y\nl0: &l0 x\n");
        for (int i = 1; i <= 26; i++) {
            text.append("l%d: &l%d ".formatted(i, i)).append(level.formatted(i - 1, i - 1)).append('\n');
        }
        Path bomb = PluginJars.write(folder.resolve("Bomb.jar"), "plugin.yml", text.append("version: *l26\n").toString());
        PluginJars.write(folder.resolve("Shop.jar"), "plugin.yml", "name: Shop\nmain: x.Y\nversion: 1\ndepend: [Vault]\n");
        FileTime time = Files.getLastModifiedTime(bomb);
        for (int request = 0; request < 2; request++) {
            JsonArray entries = snapshot().getAsJsonArray("notLoaded");
            assertThat(entries).hasSize(2);
            assertThat(entries.get(0).toString()).isEqualTo("{\"file\":\"Bomb.jar\",\"name\":null,\"version\":null,"
                    + "\"reason\":\"unknown\",\"missing\":[],\"message\":\"plugin.yml cannot be read\"}");
            assertThat(entries.get(1).getAsJsonObject().get("reason").getAsString()).isEqualTo("missing_dependency");
            // Were the refused file opened again, it would now be no JAR at all.
            Files.write(bomb, new byte[(int) Files.size(bomb)]);
            Files.setLastModifiedTime(bomb, time);
        }
    }

    @Test
    void anOldFileOfAPluginWithASpaceInItsNameIsRecognised() throws Exception {
        load("My_Shop", "MyShop-2.jar", "name: My Shop\nmain: x.Y\nversion: 2\n");
        PluginJars.write(folder.resolve("MyShop-1.jar"), "plugin.yml",
                "name: My Shop\nmain: x.Y\nversion: 1\ndepend: [Gone]\n");
        JsonObject entry = only(snapshot());
        assertThat(entry.get("name").getAsString()).isEqualTo("My_Shop");
        assertThat(entry.get("reason").getAsString()).isEqualTo("unknown");
        assertThat(entry.get("message").getAsString()).isEqualTo("a plugin with this name is loaded already");
    }

    @Test
    void aFileAddedOrChangedAfterTheStartIsNotJudged() throws Exception {
        PluginJars.write(folder.resolve("Changed.jar"), "plugin.yml", "name: Changed\n");
        PluginJars.write(folder.resolve("Same.jar"), "plugin.yml", "name: Same\n");
        inventory();
        inventory.serverStarted();
        assertThat(snapshot().getAsJsonArray("notLoaded")).hasSize(2);
        PluginJars.write(folder.resolve("Changed.jar"), "plugin.yml", "name: Changed\nmain: x.Y\nversion: 22\n");
        PluginJars.write(folder.resolve("New.jar"), "plugin.yml", "name: New\nmain: x.Y\nversion: 1\ndepend: [V]\n");
        JsonArray entries = snapshot().getAsJsonArray("notLoaded");
        assertThat(entries).extracting(entry -> entry.getAsJsonObject().get("reason").getAsString())
                .containsExactly("unknown", "unknown", "invalid_descriptor");
        assertThat(entries).extracting(entry -> entry.getAsJsonObject().get("message").getAsString())
                .containsExactly(PluginInventory.LATE, PluginInventory.LATE, "plugin.yml has no main");
        assertThat(entries.get(0).getAsJsonObject().get("version").getAsString()).isEqualTo("22");
    }

    @Test
    void anUnchangedFileIsReadOnce() throws Exception {
        Path file = PluginJars.write(folder.resolve("A.jar"), "plugin.yml", "name: AAA\n");
        FileTime time = Files.getLastModifiedTime(file);
        assertThat(only(snapshot()).get("name").getAsString()).isEqualTo("AAA");
        Files.write(file, new byte[(int) Files.size(file)]);
        Files.setLastModifiedTime(file, time);
        assertThat(only(snapshot()).get("name").getAsString()).as("same size and time").isEqualTo("AAA");
        Files.setLastModifiedTime(file, FileTime.fromMillis(time.toMillis() + 5000L));
        assertThat(only(snapshot()).get("name").isJsonNull()).as("read again").isTrue();
    }

    // ---- when the folder does not answer ----

    @Test
    void anUnreadableFolderLeavesNotLoadedOut() throws Exception {
        load("Economy", "Economy.jar", "name: Economy\nmain: x.Y\nversion: 1\n");
        where = () -> folder.resolve("gone");
        JsonObject payload = snapshot();
        assertThat(payload.has("notLoaded")).isFalse();
        assertThat(details(payload, 0).keySet()).hasSize(5);
    }

    @Test
    void aFolderThatHangsDelaysTheListOnlyForAWhile() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        where = () -> {
            try {
                release.await();
            } catch (InterruptedException stopped) {
                Thread.currentThread().interrupt();
            }
            return folder;
        };
        inventory = new PluginInventory(() -> where.get(), this::plugins, mainThread::add, "26.3"::equals, 200L);
        assertThat(snapshot().has("notLoaded")).isFalse();
        assertThat(inventory.current()).as("not asked again every second").isTrue();
        release.countDown();
        inventory.refresh(() -> { });
        mainThread.take().run();
        assertThat(snapshot().has("notLoaded")).isTrue();
    }

    @Test
    void theWaitEndsBeforeTheGatewayStopsWaiting() throws Exception {
        Matcher contract = Pattern.compile("\\| `onDemand\\.snapshotRead\\.waitMs` \\| (\\d+) \\|")
                .matcher(ContractFixtures.text("PROTOCOL.md"));
        assertThat(contract.find()).isTrue();
        assertThat(PluginInventory.GATEWAY_WAIT_MS).isEqualTo(Long.parseLong(contract.group(1)));
        assertThat(PluginInventory.WAIT_MS).isPositive().isLessThan(PluginInventory.GATEWAY_WAIT_MS);
    }

    @Test
    void afterTheShutdownARequestIsStillAnswered() throws Exception {
        inventory();
        inventory.close();
        assertThat(snapshot().has("notLoaded")).isFalse();
    }

    // ---- details ----

    @Test
    void detailsOfAnOrdinaryPlugin() throws Exception {
        load("Vault", "Vault.jar", "name: Vault\nmain: x.Y\nversion: 1\n");
        load("Shop", "Shop.jar", """
                name: Shop
                main: x.Y
                version: 1
                author: alice
                authors: [bob]
                website: https://example.com/shop
                depend: [Vault, Economy]
                softdepend: [Papi]
                """);
        assertThat(details(snapshot(), 1).toString()).isEqualTo("{\"authors\":[\"alice\",\"bob\"],"
                + "\"website\":\"https://example.com/shop\",\"depends\":[\"Vault\",\"Economy\"],"
                + "\"softDepends\":[\"Papi\"],\"missing\":[\"Economy\"]}");
    }

    @Test
    void aPaperPluginAlsoListsWhatItsInterfaceLeavesOut() throws Exception {
        PluginMeta meta = paperMeta();
        when(meta.getPluginDependencies()).thenReturn(List.of("Vault"));
        loadPaper(meta, "Modern", """
                name: Modern
                main: x.Y
                version: 1
                api-version: '26.3'
                dependencies:
                  server:
                    Vault: {required: true}
                    Hidden: {required: true, join-classpath: false}
                    Soft: {required: false, join-classpath: false}
                """);
        JsonObject details = details(snapshot(), 0);
        assertThat(texts(details.getAsJsonArray("depends"))).containsExactly("Vault", "Hidden");
        assertThat(texts(details.getAsJsonArray("softDepends"))).containsExactly("Soft");
        assertThat(texts(details.getAsJsonArray("missing"))).containsExactly("Vault", "Hidden");
    }

    @Test
    void aReplacedPaperPluginIsNotDescribedByTheNewFile() throws Exception {
        PluginMeta meta = paperMeta();
        when(meta.getPluginDependencies()).thenReturn(List.of("FromInterface"));
        loadPaper(meta, "Modern", "name: Modern\nmain: x.Y\nversion: 1\napi-version: '26.3'\n");
        assertThat(details(snapshot(), 0).getAsJsonArray("depends")).isEmpty();
        PluginJars.write(folder.resolve("Modern.jar"), "paper-plugin.yml",
                "name: Modern\nmain: x.Y\nversion: 2\napi-version: '26.3'\ndependencies: {server: {New: {}}}\n");
        JsonObject payload = snapshot();
        assertThat(texts(details(payload, 0).getAsJsonArray("depends"))).containsExactly("FromInterface");
        assertThat(payload.getAsJsonArray("notLoaded")).isEmpty();
    }

    @ParameterizedTest
    @CsvSource(nullValues = "null", value = {
        "http://example.com, true", "https://example.com/a?b=c#d, true", "' https://example.com ', true",
        "example.com, false", "ftp://example.com, false", "javascript:alert(1), false",
        "https://example.com/a b, false", "https://, false", "null, false"})
    void onlyAWebAddressIsAWebsite(String website, boolean kept) throws Exception {
        PluginMeta meta = paperMeta();
        when(meta.getWebsite()).thenReturn(website);
        loadPaper(meta, "Modern", "name: Modern\n");
        JsonElement sent = details(snapshot(), 0).get("website");
        assertThat(sent.isJsonNull() ? null : sent.getAsString()).isEqualTo(kept ? website.trim() : null);
    }

    // ---- limits ----

    @Test
    void detailsAtAndOverTheirLimits() throws Exception {
        String site = "https://example.com/";
        PluginMeta meta = paperMeta();
        List<String> authors = new ArrayList<>(List.of("a".repeat(127) + "\uD83D\uDE00", " ", "b".repeat(128)));
        IntStream.range(0, 30).forEach(i -> authors.add("author" + i));
        when(meta.getAuthors()).thenReturn(authors);
        when(meta.getWebsite()).thenReturn(site + "x".repeat(512 - site.length()));
        List<String> names = new ArrayList<>(List.of("n".repeat(128), "n".repeat(129)));
        IntStream.range(0, 60).forEach(i -> names.add("Dep" + i));
        when(meta.getPluginDependencies()).thenReturn(names);
        when(meta.getPluginSoftDependencies()).thenReturn(names);
        loadPaper(meta, "Modern", "name: Modern\n");

        JsonObject details = details(snapshot(), 0);
        assertThat(texts(details.getAsJsonArray("authors"))).hasSize(20)
                .startsWith("a".repeat(127), "b".repeat(128), "author0");
        assertThat(details.get("website").getAsString()).hasSize(512);
        for (String list : List.of("depends", "softDepends", "missing")) {
            assertThat(texts(details.getAsJsonArray(list))).hasSize(50).startsWith("n".repeat(128), "Dep0")
                    .endsWith("Dep48");
        }
        when(meta.getWebsite()).thenReturn(site + "x".repeat(513 - site.length()));
        assertThat(details(snapshot(), 0).get("website").isJsonNull()).as("an address is never cut").isTrue();
    }

    @Test
    void unloadedFilesAtAndOverTheirLimits() throws Exception {
        String dependencies = String.join(", ", IntStream.range(0, 60).mapToObj(i -> "Dep" + i).toList());
        PluginJars.write(folder.resolve("a".repeat(251) + ".jar"), "plugin.yml", "name: " + "n".repeat(128)
                + "\nmain: x.Y\nversion: '" + "1".repeat(63) + "\uD83D\uDE00'\ndepend: [" + "d".repeat(129) + ", "
                + dependencies + "]\n");
        PluginJars.write(folder.resolve("b.jar"), "plugin.yml", "name: " + "n".repeat(129)
                + "\nmain: x.Y\nversion: ' '\napi-version: '" + "9".repeat(400) + "'\n");
        for (int i = 0; i < 199; i++) {
            PluginJars.write(folder.resolve("c%03d.jar".formatted(i)), "plugin.yml", "name: C\n");
        }
        JsonArray entries = snapshot().getAsJsonArray("notLoaded");
        assertThat(entries).hasSize(200);
        JsonObject first = entries.get(0).getAsJsonObject();
        assertThat(first.get("file").getAsString()).hasSize(255);
        assertThat(first.get("name").getAsString()).hasSize(128);
        assertThat(first.get("version").getAsString()).isEqualTo("1".repeat(63));
        assertThat(texts(first.getAsJsonArray("missing"))).hasSize(50).startsWith("Dep0");
        JsonObject second = entries.get(1).getAsJsonObject();
        assertThat(second.get("name").isJsonNull()).as("a name is never cut").isTrue();
        assertThat(second.get("version").isJsonNull()).isTrue();
        assertThat(second.get("message").getAsString()).hasSize(300);
        assertThat(entries.get(199).getAsJsonObject().get("file").getAsString()).isEqualTo("c197.jar");
    }

    @Test
    void twoHundredPluginsFitOneFrame() throws Exception {
        for (int i = 0; i < 200; i++) {
            Plugin plugin = mock(Plugin.class);
            PluginMeta meta = paperMeta();
            when(meta.getAuthors()).thenReturn(List.of("alice", "bob"));
            when(meta.getWebsite()).thenReturn("https://example.com/plugin/" + i);
            when(meta.getPluginDependencies()).thenReturn(List.of("Vault"));
            when(plugin.getName()).thenReturn("Plugin" + i);
            when(plugin.getPluginMeta()).thenReturn(meta);
            loaded.add(plugin);
        }
        JsonObject payload = snapshot();
        assertThat(lists()).as("one message").hasSize(1);
        assertThat(payload.getAsJsonArray("plugins")).hasSize(200)
                .allMatch(entry -> entry.getAsJsonObject().has("details"));
        assertThat(payload.has("notLoaded")).isTrue();
    }

    @Test
    void anOversizedListLosesTheDetailsFirst() throws Exception {
        smallestFrame();
        crowd(200, 20);
        PluginJars.write(folder.resolve("A.jar"), "plugin.yml", "name: A\n");
        JsonObject payload = snapshot();
        assertThat(payload.getAsJsonArray("plugins")).hasSize(200)
                .noneMatch(entry -> entry.getAsJsonObject().has("details"));
        assertThat(payload.getAsJsonArray("notLoaded")).hasSize(1);
    }

    @Test
    void theListIsMeasuredWithItsEnvelope() throws Exception {
        smallestFrame();
        int limit = socket.limits().maxFrameBytes();
        crowd(100, 1);
        int gap = limit - PluginInventory.ENVELOPE_BYTES - snapshot().toString().length();
        when(loaded.getLast().getPluginMeta().getDescription()).thenReturn("d".repeat(1 + gap / 100));
        PluginMeta first = paperMeta();
        when(first.getAuthors()).thenReturn(List.of("a".repeat(128), "b".repeat(128), "c".repeat(128)));
        when(loaded.getFirst().getPluginMeta()).thenReturn(first);
        int length = 1 + gap / 100 + gap % 100;
        when(first.getDescription()).thenReturn("d".repeat(length));
        JsonObject full = snapshot();
        assertThat(full.toString().length()).isEqualTo(limit - PluginInventory.ENVELOPE_BYTES);
        assertThat(details(full, 0)).as("exactly at the limit").isNotNull();
        when(first.getDescription()).thenReturn("d".repeat(length + 1));
        assertThat(details(snapshot(), 0)).as("one byte more").isNull();
        // The payload alone would fit here, the frame would not: without the reserve nothing would arrive.
        when(first.getDescription()).thenReturn("d".repeat(length + 250));
        when(loaded.getLast().getPluginMeta().getDescription()).thenReturn("d".repeat(3 + gap / 100));
        assertThat(details(snapshot(), 0)).isNull();
    }

    @Test
    void thenTheUnloadedFiles() throws Exception {
        smallestFrame();
        crowd(110, 500);
        assertThat(snapshot().getAsJsonArray("notLoaded")).as("without files it fits").isEmpty();
        for (int i = 0; i < 100; i++) {
            PluginJars.write(folder.resolve("b".repeat(200) + i + ".jar"), "plugin.yml", "name: B\n");
        }
        JsonObject payload = snapshot();
        assertThat(payload.keySet()).containsExactly("plugins");
        assertThat(payload.getAsJsonArray("plugins")).hasSize(110)
                .noneMatch(entry -> entry.getAsJsonObject().has("details"));
    }

    // ---- the cadence ----

    @Test
    void aPluginThatComesOrGoesIsReadBeforeTheNextList() throws Exception {
        load("Economy", "Economy.jar", "name: Economy\nmain: x.Y\nversion: 1\n");
        long[] clock = {0L};
        inventory();
        AgentTelemetry ticking = new AgentTelemetry(monitor, () -> true, () -> clock[0], Runnable::run, read -> { },
                    channel -> null)
                .describing(inventory, live -> true);
        ticking.onWelcome(channel);
        mainThread.take().run();
        socket.clear();
        PluginJars.write(folder.resolve("New.jar"), "plugin.yml", "name: New\n");
        clock[0] = 20_000L;
        ticking.tickSnapshots(channel);
        assertThat(mainThread).as("the same plugins: the folder is not read again").isEmpty();
        assertThat(lists()).isEmpty();

        loaded.clear();
        clock[0] = 40_000L;
        ticking.tickSnapshots(channel);
        assertThat(lists()).as("waits for the reading").isEmpty();
        mainThread.take().run();
        ticking.tickSnapshots(channel);
        assertThat(files(lists().getLast())).containsExactly("Economy.jar", "New.jar");
    }

    // ---- fixtures ----

    private void inventory() {
        if (inventory == null) {
            inventory = new PluginInventory(() -> where.get(), this::plugins, mainThread::add, "26.3"::equals,
                    PluginInventory.WAIT_MS);
        }
        if (telemetry == null) {
            telemetry = new AgentTelemetry(monitor, () -> true, () -> 0L, Runnable::run, read -> { },
                    channel -> null)
                    .describing(inventory, live -> live == channel);
        }
    }

    /** Reads the folder and sends one list as a fresh connection does. */
    private JsonObject snapshot() throws Exception {
        inventory();
        socket.clear();
        telemetry.onWelcome(channel);
        assertThat(lists()).as("sent before the folder was read").isEmpty();
        mainThread.take().run();
        JsonObject payload = lists().getLast();
        List<JsonObject> plugins = socket.frames().stream()
                .filter(frame -> "plugins.snapshot".equals(frame.get("type").getAsString())).toList();
        assertThat(plugins).hasSize(1);
        return payload;
    }

    private List<JsonObject> lists() {
        return socket.frames().stream().filter(frame -> "plugins.snapshot".equals(frame.get("type").getAsString()))
                .map(frame -> frame.getAsJsonObject("payload")).toList();
    }

    private Plugin[] plugins() {
        return loaded.toArray(new Plugin[0]);
    }

    private ServerMonitorManager.ServerStateSnapshot sample() {
        JsonArray plugins = new JsonArray();
        for (Plugin plugin : loaded) {
            JsonObject entry = new JsonObject();
            entry.addProperty("name", plugin.getName());
            entry.addProperty("version", "1");
            entry.addProperty("description", plugin.getPluginMeta().getDescription());
            entry.addProperty("enabled", true);
            plugins.add(entry);
        }
        return new ServerMonitorManager.ServerStateSnapshot(0, 20, true, "26.3", 0, plugins.size(), new JsonArray(),
                new JsonArray(), plugins);
    }

    /** Loaded plugins without a file, whose details alone fill a frame. */
    private void crowd(int count, int description) {
        PluginMeta meta = paperMeta();
        when(meta.getAuthors()).thenReturn(List.of("a".repeat(128), "b".repeat(128), "c".repeat(128)));
        when(meta.getDescription()).thenReturn("d".repeat(description));
        for (int i = 0; i < count; i++) {
            Plugin plugin = mock(Plugin.class);
            lenient().when(plugin.getName()).thenReturn("Plugin" + i);
            lenient().when(plugin.getPluginMeta()).thenReturn(meta);
            loaded.add(plugin);
        }
    }

    /** The smallest frame limit a gateway may set, 64 KiB. */
    private void smallestFrame() {
        socket.setLimits(CloudLimits.fromWelcome(JsonParser.parseString("""
                {"maxFrameBytes": 65536, "log": {"ratePerSec": 50, "burst": 200, "lineMaxBytes": 8192,
                "batchMaxLines": 100}, "outboxMax": 1000, "commandDedupeMax": 1000, "commandDedupeTtlSeconds": 86400,
                "commandOutputMaxBytes": 65536, "fileMaxBytes": 393216}
                """).getAsJsonObject()));
    }

    private static PluginMeta paperMeta() {
        return mock(PluginMeta.class);
    }

    private Plugin load(String name, String file, String descriptor) throws Exception {
        return loadFrom(name, folder.resolve(file), "plugin.yml", descriptor);
    }

    /** As Paper before 26.1 loads a plugin built for the Spigot names: from a copy with the same file name. */
    private void loadConverted(String name, String descriptor) throws Exception {
        PluginJars.write(folder.resolve(name + ".jar"), "plugin.yml", descriptor);
        Files.createDirectory(folder.resolve(".paper-remapped"));
        load(name, ".paper-remapped/" + name + ".jar", descriptor);
    }

    private Plugin loadFrom(String name, Path jar, String entry, String descriptor) throws Exception {
        return loaded(name, new PluginDescriptionFile(new StringReader(descriptor)), jar, entry, descriptor);
    }

    private void loadPaper(PluginMeta meta, String name, String descriptor) throws Exception {
        loaded(name, meta, folder.resolve(name + ".jar"), "paper-plugin.yml", descriptor);
    }

    /** Loads the plugin class from the JAR, so its code source is the file, as on a server. */
    private Plugin loaded(String name, PluginMeta meta, Path jar, String entry, String descriptor) throws Exception {
        String path = PluginInJar.class.getName().replace('.', '/') + ".class";
        try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(jar));
             InputStream code = PluginInJar.class.getClassLoader().getResourceAsStream(path)) {
            out.putNextEntry(new JarEntry(entry));
            out.write(descriptor.getBytes(StandardCharsets.UTF_8));
            out.putNextEntry(new JarEntry(path));
            code.transferTo(out);
        }
        URLClassLoader loader = new URLClassLoader(new URL[] {jar.toUri().toURL()}, PluginInJar.class.getClassLoader()) {
            @Override
            protected Class<?> loadClass(String type, boolean resolve) throws ClassNotFoundException {
                return type.equals(PluginInJar.class.getName()) && findLoadedClass(type) == null
                        ? findClass(type) : super.loadClass(type, resolve);
            }
        };
        loaders.add(loader);
        Plugin plugin = (Plugin) mock(loader.loadClass(PluginInJar.class.getName()));
        when(plugin.getName()).thenReturn(name);
        when(plugin.getPluginMeta()).thenReturn(meta);
        loaded.add(plugin);
        return plugin;
    }

    private static JsonObject only(JsonObject payload) {
        assertThat(payload.getAsJsonArray("notLoaded")).hasSize(1);
        return payload.getAsJsonArray("notLoaded").get(0).getAsJsonObject();
    }

    private static JsonObject details(JsonObject payload, int plugin) {
        return payload.getAsJsonArray("plugins").get(plugin).getAsJsonObject().getAsJsonObject("details");
    }

    private static List<String> files(JsonObject payload) {
        return payload.getAsJsonArray("notLoaded").asList().stream()
                .map(entry -> entry.getAsJsonObject().get("file").getAsString()).toList();
    }

    private static List<String> texts(JsonArray array) {
        return array.asList().stream().map(JsonElement::getAsString).toList();
    }
}
