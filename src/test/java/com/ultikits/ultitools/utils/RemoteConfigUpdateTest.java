package com.ultikits.ultitools.utils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.ultikits.testfixtures.durationconfig.HomeSettings;
import com.ultikits.ultitools.text.ConfigText;
import com.ultikits.ultitools.abstracts.AbstractConfigEntity;
import com.ultikits.ultitools.abstracts.ConfigFileStubs;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.annotations.ConfigEntity;
import com.ultikits.ultitools.annotations.ConfigEntry;
import com.ultikits.ultitools.annotations.OnConfigChange;
import com.ultikits.ultitools.annotations.OnReload;
import com.ultikits.ultitools.annotations.config.Pattern;
import com.ultikits.ultitools.annotations.config.Range;
import com.ultikits.ultitools.config.ConfigProblems;
import com.ultikits.ultitools.context.SimpleContainer;
import com.ultikits.ultitools.contract.ContractFixtures;
import com.ultikits.ultitools.contract.ContractSchemas;
import com.ultikits.ultitools.contract.RecordingChannel;
import com.ultikits.ultitools.entities.Capability;
import com.ultikits.ultitools.manager.ConfigManager;
import com.ultikits.ultitools.manager.RemoteActionLog;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mockito;

/**
 * The optimistic concurrency rule of {@code config.update}: a write happens only while the file still
 * holds the bytes the panel read, a refused key never reaches the file, and a whole-request failure
 * answers one of the contract's error codes instead of pretending nothing happened.
 */
class RemoteConfigUpdateTest {

    private static final String PATH = "plugins/UltiTools/pluginConfig/Patch/config.yml";
    private static final String HOME = PATH.replace("config.yml", "home.yml");
    private static final String TEXTS = PATH.replace("config.yml", "texts.yml");
    private static final String FEATURES = PATH.replace("config.yml", "features.yml");
    private static final String EDIT = "[{\"key\":\"features.chat.cooldown\",\"value\":9}]";
    private static final String CONFIG = "# Operator note\n"
            + "prefix: \"[Chat]\"\n"
            + "cooldown: 3\n"
            + "enabled: true\n"
            + "mode: fast\n"
            + "code: abc\n"
            + "items: [x, y]\n";

    @TempDir
    Path root;
    private Path folder;
    private Path file;
    private PatchConfig entity;
    private UltiToolsPlugin module;
    private ConfigManager configs;
    private AgentMessageRouter router;
    private RecordingChannel channel;
    private List<RemoteActionLog.Entry> audit;

    @BeforeEach
    void setUp() throws Exception {
        folder = root.resolve("plugins").resolve("UltiTools").resolve("pluginConfig").resolve("Patch");
        Files.createDirectories(folder);
        file = folder.resolve("config.yml");
        Files.write(file, CONFIG.getBytes(StandardCharsets.UTF_8));

        module = Mockito.mock(UltiToolsPlugin.class);
        lenient().when(module.getPluginName()).thenReturn("Patch");
        lenient().when(module.getResourceFolderPath()).thenReturn(folder.toString());
        ConfigFileStubs.stubConfigFolder(module, folder.toFile());

        entity = new PatchConfig("config.yml");
        configs = new ConfigManager();
        configs.register(module, entity);

        audit = Collections.synchronizedList(new ArrayList<RemoteActionLog.Entry>());
        RemoteConfigHandler handler = new RemoteConfigHandler(
                () -> Collections.singletonList(module), configs, Runnable::run, root.toFile(), audit::add);
        router = new AgentMessageRouter(capability -> true, capability -> "denied");
        handler.register(router);
        channel = new RecordingChannel();
    }

    @ConfigEntity("features.yml")
    public static final class Features extends AbstractConfigEntity {
        @ConfigEntry(path = "features.chat.cooldown")
        public int cooldown = 3;

        public Features() {
            super("features.yml");
        }
    }

    @ConfigEntity("features.yml")
    public static final class Scalars extends AbstractConfigEntity {
        @ConfigEntry(path = "chat.cooldown")
        public int cooldown;
        @ConfigEntry(path = "chat.enabled", previousPaths = "chat")
        public boolean enabled;
        @ConfigEntry(path = "chat.ratio")
        public double ratio;
        @ConfigEntry(path = "chat.label")
        public String label = "";

        public Scalars() {
            super("features.yml");
        }
    }

    @Test
    void remoteSiblingEditPreservesThePreviousScalar() throws Exception {
        file = folder.resolve("features.yml");
        Files.writeString(file, "chat: true\n");
        Scalars settings = new Scalars();
        configs.register(module, settings);
        dispatchUpdateOn(FEATURES, version(), "[{\"key\":\"chat.cooldown\",\"value\":9}]");
        assertThat(payload("config.update.result").get("status").getAsString()).isEqualTo("ok");
        assertThat(read()).isEqualTo("chat:\n  enabled: true\n  cooldown: 9\n");
        assertThat(settings.enabled).isTrue();
        assertThat(settings.cooldown).isEqualTo(9);
    }

    @Test
    void dottedScalarsUseBindingConversionsBeforeWireChecks() throws Exception {
        file = folder.resolve("features.yml");
        String original = "chat.cooldown: '7'\nchat.enabled: 'true'\nchat.ratio: '0.5'\nchat.label: 42\n";
        Files.writeString(file, original);
        Scalars settings = new Scalars();
        configs.register(module, settings);
        assertThat(settings.cooldown).isEqualTo(7);
        assertThat(settings.enabled).isTrue();
        dispatch("config.entries", "01JB2Z8Y3K4M5N6P7Q8R9S0TX4", "{\"path\":\"" + FEATURES + "\"}");
        JsonArray entries = payload("config.entries.result").getAsJsonObject("data").getAsJsonArray("entries");
        JsonObject values = new JsonObject();
        entries.forEach(item -> values.add(item.getAsJsonObject().get("key").getAsString(),
                item.getAsJsonObject().get("value")));
        assertThat(values.get("chat.cooldown")).isEqualTo(new JsonPrimitive(7));
        assertThat(values.get("chat.enabled")).isEqualTo(new JsonPrimitive(true));
        assertThat(values.get("chat.ratio")).isEqualTo(new JsonPrimitive(0.5));
        assertThat(values.get("chat.label")).isEqualTo(new JsonPrimitive("42"));
        assertThat(read()).isEqualTo(original);

        dispatchUpdateOn(FEATURES, version(), "[{\"key\":\"chat.cooldown\",\"value\":9},"
                + "{\"key\":\"chat.enabled\",\"value\":false}]");
        assertThat(payload("config.update.result").get("status").getAsString()).isEqualTo("ok");
        assertThat(read()).isEqualTo(original.replace("'7'", "9").replace("'true'", "false"));
        Scalars fresh = new Scalars();
        new ConfigManager().register(module, fresh);
        assertThat(fresh.cooldown).isEqualTo(9);
        assertThat(fresh.enabled).isFalse();
    }

    private HomeSettings registerDurations(String text) throws Exception {
        file = folder.resolve("home.yml");
        Files.writeString(file, text);
        HomeSettings settings = new HomeSettings();
        configs.register(module, settings);
        return settings;
    }

    private JsonObject shownDurations() {
        dispatch("config.entries", "01JB2Z8Y3K4M5N6P7Q8R9S0TX4", "{\"path\":\"" + HOME + "\"}");
        JsonObject values = new JsonObject();
        payload("config.entries.result").getAsJsonObject("data").getAsJsonArray("entries").forEach(item -> {
            JsonObject entry = item.getAsJsonObject();
            assertThat(entry.get("type").getAsString()).isEqualTo("string");
            values.add(entry.get("key").getAsString(), entry.get("value"));
        });
        assertThat(ContractSchemas.isValid(framesOfType("config.entries.result").getLast())).isTrue();
        return values;
    }

    /** The first row: the panel shows what the file says, also when the module could not use it. */
    @ParameterizedTest
    @CsvSource({"5m, 5m", "90m, 90m", "5 minutes, 5 minutes", "30, 30s", "0.5, 500ms", "-1, -1"})
    void aDurationIsShownAsTheTextOfTheFile(String written, String shown) throws Exception {
        registerDurations("cooldown: " + written + "\nbackup-every: 45\ntiers: {}\n");
        JsonObject expected = new JsonObject();
        expected.addProperty("cooldown", shown);
        expected.addProperty("backup-every", "45");
        assertThat(shownDurations()).isEqualTo(expected);
    }

    @Test
    void anEmptyDurationIsShownWithoutAValueAndCanBeFilledIn() throws Exception {
        HomeSettings settings = registerDurations("cooldown:\nbackup-every: 1h\ntiers: {}\n");
        assertThat(shownDurations().get("cooldown").isJsonNull()).isTrue();

        dispatchUpdateOn(HOME, version(), "[{\"key\":\"cooldown\",\"value\":\"2m\"}]");
        assertThat(payload("config.update.result").get("status").getAsString()).isEqualTo("ok");
        assertThat(read()).isEqualTo("cooldown: 2m\nbackup-every: 1h\ntiers: {}\n");
        assertThat(settings.cooldown).isEqualTo(Duration.ofMinutes(2));

        dispatchUpdateOn(HOME, version(), "[{\"key\":\"cooldown\",\"value\":null}]");
        assertThat(framesOfType("config.update.result").getLast().getAsJsonObject("payload").get("status").getAsString()).isNotEqualTo("ok");
        JsonObject emptied = new JsonObject();
        emptied.add("cooldown", com.google.gson.JsonNull.INSTANCE);
        assertThatThrownBy(() -> settings.validateProposedProperties(emptied)).hasMessageContaining("invalid panel value for Duration");
        assertThat(read()).startsWith("cooldown: 2m\n");
    }

    @Test
    void aDurationThatIsNotOneLineOfTextIsNotShown() throws Exception {
        registerDurations("cooldown: \"5m\\n\"\nbackup-every: [5m]\ntiers: {}\n");
        assertThat(shownDurations().keySet()).isEmpty();
    }

    @Test
    void aMalformedDurationIsRefusedWithItsRuleAndTheOtherKeysAreWritten() throws Exception {
        HomeSettings settings = registerDurations("cooldown: 30\nbackup-every: 45\ntiers: {}\n");
        dispatchUpdateOn(HOME, version(), "[{\"key\":\"cooldown\",\"value\":\"5 minutes\"},"
                + "{\"key\":\"backup-every\",\"value\":\"2h30m\"}]");

        JsonArray keys = payload("config.update.result").getAsJsonObject("data").getAsJsonArray("keys");
        assertThat(keys.get(0).getAsJsonObject().get("ok").getAsBoolean()).isFalse();
        assertThat(keys.get(0).getAsJsonObject().get("message").getAsString()).isEqualTo("write a number before each unit, "
                + "largest unit first, such as 30s, 5m or 1h30m (units: w, d, h, m, s, ms)");
        assertThat(keys.get(1).getAsJsonObject().get("ok").getAsBoolean()).isTrue();
        assertThat(read()).isEqualTo("cooldown: 30\nbackup-every: 2h30m\ntiers: {}\n");
        assertThat(settings.backupEvery).isEqualTo(Duration.ofMinutes(150));
        assertThat(settings.cooldown).isEqualTo(Duration.ofSeconds(30));
    }

    @Test
    void aDurationBoundToATimingCanBeEditedWithinItsRange() throws Exception {
        HomeSettings settings = registerDurations("cooldown: 30\nbackup-every: 1h\ntiers: {}\n");
        settings.addBindingRange("cooldown", "whole seconds from 1 to 3600", seconds -> seconds != null && seconds >= 1 && seconds <= 3600);

        dispatchUpdateOn(HOME, version(), "[{\"key\":\"cooldown\",\"value\":\"5m\"}]");
        assertThat(payload("config.update.result").get("status").getAsString()).isEqualTo("ok");
        assertThat(read()).startsWith("cooldown: 5m\n");
        assertThat(settings.cooldown).isEqualTo(Duration.ofMinutes(5));

        for (String outside : List.of("0s", "2h", "1500ms")) {
            dispatchUpdateOn(HOME, version(), "[{\"key\":\"cooldown\",\"value\":\"" + outside + "\"}]");
            assertThat(framesOfType("config.update.result").getLast().getAsJsonObject("payload").get("status").getAsString())
                    .as(outside).isNotEqualTo("ok");
            assertThat(read()).startsWith("cooldown: 5m\n");
        }
    }

    @ConfigEntity("texts.yml")
    public static final class Texts extends AbstractConfigEntity {
        @ConfigEntry public ConfigText join = ConfigText.of("hi");
        @ConfigEntry public List<ConfigText> lines = new ArrayList<>();
        @ConfigEntry public List<Duration> steps = new ArrayList<>();

        public Texts() {
            super("texts.yml");
        }
    }

    private Texts registerTexts(String text) throws Exception {
        file = folder.resolve("texts.yml");
        Files.writeString(file, text);
        Texts settings = new Texts();
        configs.register(module, settings);
        return settings;
    }

    private JsonObject shownTexts() {
        dispatch("config.entries", "01JB2Z8Y3K4M5N6P7Q8R9S0TX4", "{\"path\":\"" + TEXTS + "\"}");
        JsonObject frame = framesOfType("config.entries.result").getLast();
        assertThat(ContractSchemas.isValid(frame)).isTrue();
        JsonObject values = new JsonObject();
        frame.getAsJsonObject("payload").getAsJsonObject("data").getAsJsonArray("entries").forEach(item -> {
            JsonObject entry = item.getAsJsonObject();
            values.add(entry.get("key").getAsString() + ":" + entry.get("type").getAsString(), entry.get("value"));
        });
        return values;
    }

    @Test
    void textsAndListsOfTextsAreShownAndEdited() throws Exception {
        Texts settings = registerTexts("join: '&aHi {player}'\nlines:\n- '&aone'\n- 7\n- true\n-\nsteps: [5m, 5 minutes]\n");
        assertThat(shownTexts()).isEqualTo(com.google.gson.JsonParser.parseString("{\"join:string\":\"&aHi {player}\","
                + "\"lines:string_list\":[\"&aone\",\"7\",\"true\",\"\"],\"steps:string_list\":[\"5m\",\"5 minutes\"]}"));

        dispatchUpdateOn(TEXTS, version(), "[{\"key\":\"join\",\"value\":\"<red>{player}\"},"
                + "{\"key\":\"lines\",\"value\":[\"{player}\",\"\",\"two\"]},{\"key\":\"steps\",\"value\":[\"30s\"]}]");
        assertThat(payload("config.update.result").get("status").getAsString()).isEqualTo("ok");
        assertThat(settings.join).isEqualTo(ConfigText.of("<red>{player}"));
        assertThat(settings.lines).containsExactly(ConfigText.of("{player}"), ConfigText.of(""), ConfigText.of("two"));
        assertThat(settings.steps).containsExactly(Duration.ofSeconds(30));
        assertThat(read()).isEqualTo("join: '<red>{player}'\nlines:\n- '{player}'\n- ''\n- two\nsteps: [30s]\n");
    }

    /** A list the panel could not write back whole is not offered, so an edit cannot remove what it does not show. */
    @ParameterizedTest
    @ValueSource(strings = {"\n- a\n- {player}\n", "\n- a\n- [b]\n", "\n- a\n- \"b\\nc\"\n", "\n- a\n- |\n  b\n", " a\n"})
    void aListWithAnItemThatIsNotOneLineOfTextIsNeitherShownNorEdited(String lines) throws Exception {
        String text = "join: a\nlines:" + lines + "steps: []\n";
        registerTexts(text);
        assertThat(shownTexts().keySet()).containsExactly("join:string", "steps:string_list");

        dispatchUpdateOn(TEXTS, version(), "[{\"key\":\"lines\",\"value\":[\"a\"]}]");
        JsonObject row = payload("config.update.result").getAsJsonObject("data").getAsJsonArray("keys").get(0).getAsJsonObject();
        assertThat(row.get("ok").getAsBoolean()).isFalse();
        assertThat(row.get("message").getAsString()).isEqualTo("not an editable setting of this file");
        assertThat(read()).isEqualTo(text);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', quoteCharacter = '\0', value = {
        "lines | [\"a\",\"b\\nc\"] | expected one line of text",
        "steps | [\"5m\",\"5 minutes\"] | write a number before each unit",
        "join  | \"a\\nb\" | expected one line of text"})
    void anItemThatCannotBeStoredRefusesTheListWithItsRule(String key, String value, String reason) throws Exception {
        String text = "join: a\nlines: [a]\nsteps: [5m]\n";
        registerTexts(text);
        dispatchUpdateOn(TEXTS, version(), "[{\"key\":\"" + key + "\",\"value\":" + value + "}]");
        JsonObject row = payload("config.update.result").getAsJsonObject("data").getAsJsonArray("keys").get(0).getAsJsonObject();
        assertThat(row.get("ok").getAsBoolean()).isFalse();
        assertThat(row.get("message").getAsString()).contains(reason);
        assertThat(read()).isEqualTo(text);
    }

    private Features registerFeatures() throws Exception {
        file = folder.resolve("features.yml");
        Files.writeString(file, "features.chat.cooldown: 7\n");
        Features features = new Features();
        configs.register(module, features);
        assertThat(features.cooldown).isEqualTo(7);
        return features;
    }

    @ParameterizedTest
    @ValueSource(strings = {"features.chat.cooldown: 7", "features.chat:\n  cooldown: 7",
            "features:\n  chat.cooldown: 7", "features:\n  chat:\n    cooldown: 7"})
    void dottedSettingKeepsItsLayoutAcrossReload(String layout) throws Exception {
        Features features = registerFeatures();
        String original = "# Keep this\nother: true\n" + layout + "\n";
        Files.writeString(file, original);
        dispatch("config.entries", "01JB2Z8Y3K4M5N6P7Q8R9S0TX4", "{\"path\":\"" + FEATURES + "\"}");
        JsonObject entry = payload("config.entries.result").getAsJsonObject("data")
                .getAsJsonArray("entries").get(0).getAsJsonObject();
        assertThat(entry.get("value")).isEqualTo(new JsonPrimitive(7));
        dispatchUpdateOn(FEATURES, version(), EDIT);
        assertThat(payload("config.update.result").get("status").getAsString()).isEqualTo("ok");
        assertThat(read()).isEqualTo(original.replace("7", "9"));
        assertThat(features.cooldown).isEqualTo(9);
        Features fresh = new Features();
        new ConfigManager().register(module, fresh);
        assertThat(fresh.cooldown).isEqualTo(9);
    }

    @Test
    void dottedSectionReceivesMissingChild() throws Exception {
        Features features = registerFeatures();
        Files.writeString(file, "features.chat:\n  other: true\n");
        dispatchUpdateOn(FEATURES, version(), EDIT);
        assertThat(read()).isEqualTo("features.chat:\n  other: true\n  cooldown: 9\n");
        assertThat(features.cooldown).isEqualTo(9);
    }

    @ParameterizedTest
    @ValueSource(strings = {"features.chat.cooldown: 7\nfeatures:\n  chat:\n    cooldown: 8\n",
            "features.chat:\n  x: 1\nfeatures:\n  chat:\n    y: 2\n"})
    void dottedAmbiguityNeverPublishes(String original) throws Exception {
        registerFeatures();
        Files.writeString(file, original);
        dispatchUpdateOn(FEATURES, version(), EDIT);
        assertThat(payload("config.update.result").get("status").getAsString()).isNotEqualTo("ok");
        assertThat(read()).isEqualTo(original);
    }

    @Test
    void anOperatorEditSinceTheReadIsNeverOverwritten() throws Exception {
        String readVersion = version();
        Files.write(file, CONFIG.replace("cooldown: 3", "cooldown: 7").getBytes(StandardCharsets.UTF_8));
        byte[] operator = Files.readAllBytes(file);

        dispatchUpdate("01JB2Z8Y3K4M5N6P7Q8R9S0TW1", readVersion,
                "[{\"key\":\"prefix\",\"value\":\"[C]\"}]");

        JsonObject payload = payload("config.update.result");
        assertThat(payload.get("status").getAsString()).isEqualTo("error");
        assertThat(payload.get("code").getAsString()).isEqualTo("file_changed");
        assertThat(Files.readAllBytes(file)).isEqualTo(operator);
        assertThat(entity.prefix).isEqualTo("[Chat]");
    }

    /** A registered path that leads to the framework's own config.yml is refused: that file is changed on the server. */
    @Test
    void aRegisteredPathThatLeadsToTheFrameworkConfigIsRefused() throws Exception {
        Path framework = root.resolve("plugins/UltiTools/config.yml");
        Files.move(file, framework);
        try {
            Files.createSymbolicLink(file, Path.of("../../config.yml"));
        } catch (UnsupportedOperationException | java.io.IOException cannotLink) {
            org.junit.jupiter.api.Assumptions.abort("This filesystem cannot create symbolic links: " + cannotLink);
        }

        dispatchUpdate("01JB2Z8Y3K4M5N6P7Q8R9S0TW1", version(), "[{\"key\":\"prefix\",\"value\":\"[C]\"}]");

        JsonObject payload = payload("config.update.result");
        assertThat(payload.get("status").getAsString()).isEqualTo("error");
        assertThat(payload.get("code").getAsString()).isEqualTo("path_not_allowed");
        assertThat(Files.readString(framework)).isEqualTo(CONFIG);
        assertThat(audit).hasSize(1);
        assertThat(audit.get(0).getVerdict()).isEqualTo(RemoteActionLog.Verdict.DENIED);
        assertThat(audit.get(0).getReason()).isEqualTo(payload.get("message").getAsString());
    }

    @Test
    void twoWritesRaceOnTheSameVersionAndOnlyOneLands() throws Exception {
        String readVersion = version();
        // The handler runs its file work inline on each calling thread, so both writes are inside the
        // per-file lock at once: whoever reads second sees the first write's bytes and is refused.
        RemoteConfigHandler racing = new RemoteConfigHandler(
                () -> Collections.singletonList(module), configs, Runnable::run, root.toFile());
        AgentMessageRouter racingRouter = new AgentMessageRouter(capability -> true, capability -> "denied");
        racing.register(racingRouter);
        final CountDownLatch start = new CountDownLatch(1);
        final RecordingChannel[] channels = new RecordingChannel[] {new RecordingChannel(), new RecordingChannel()};
        Thread[] writers = new Thread[2];
        for (int index = 0; index < 2; index++) {
            final int slot = index;
            final String value = index == 0 ? "[A]" : "[B]";
            writers[index] = new Thread(() -> {
                try {
                    start.await();
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    return;
                }
                racingRouter.dispatch(updateFrame("01JB2Z8Y3K4M5N6P7Q8R9S0TW" + (4 + slot), readVersion,
                        "[{\"key\":\"prefix\",\"value\":\"" + value + "\"}]"), channels[slot]);
            });
            writers[index].start();
        }
        start.countDown();
        for (Thread writer : writers) {
            writer.join(TimeUnit.SECONDS.toMillis(30));
        }
        List<String> outcomes = new ArrayList<>();
        for (RecordingChannel own : channels) {
            assertThat(own.frames()).hasSize(1);
            JsonObject payload = own.frames().get(0).getAsJsonObject("payload");
            outcomes.add("ok".equals(payload.get("status").getAsString())
                    ? "ok" : payload.get("code").getAsString());
        }
        assertThat(outcomes).containsExactlyInAnyOrder("ok", "file_changed");
        // Exactly the winner's value is on disk; the refused write left no trace.
        String written = read();
        assertThat(written.contains("prefix: \"[A]\"") ^ written.contains("prefix: \"[B]\"")).isTrue();
        assertThat(written).doesNotContain("prefix: \"[Chat]\"");
    }

    @ConfigEntity("nested.yml")
    public static final class NestedConfig extends AbstractConfigEntity {
        @ConfigEntry(path = "chat")
        public String chat = "old";
        @ConfigEntry(path = "chat.style.color")
        public String color = "blue";

        public NestedConfig() {
            super("nested.yml");
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void overlappingPathsRefuseTheSaveInEitherOrder(boolean childFirst) throws Exception {
        file = folder.resolve("nested.yml");
        String path = PATH.replace("config.yml", "nested.yml");
        String original = "chat: old\n";
        Files.writeString(file, original);
        NestedConfig nested = new NestedConfig();
        configs.register(module, nested);
        assertThat(read()).isEqualTo(original);
        String parent = "{\"key\":\"chat\",\"value\":\"new\"}";
        String child = "{\"key\":\"chat.style.color\",\"value\":\"red\"}";
        dispatchUpdateOn(path, version(), "[" + (childFirst ? child + "," + parent : parent + "," + child) + "]");

        assertThat(payload("config.update.result").get("status").getAsString()).isEqualTo("error");
        assertDenied(0, path, "write_denied");
        assertThat(read()).isEqualTo(original);
        assertThat(nested.chat).isEqualTo("old");
    }

    @Test
    void invalidChildDoesNotBlockValidParent() throws Exception {
        file = folder.resolve("nested.yml");
        Files.writeString(file, "chat: old\n");
        configs.register(module, new NestedConfig());
        dispatchUpdateOn(PATH.replace("config.yml", "nested.yml"), version(),
                "[{\"key\":\"chat\",\"value\":\"new\"},{\"key\":\"chat.style.color\",\"value\":123}]");

        JsonObject result = payload("config.update.result");
        assertThat(result.get("status").getAsString()).isEqualTo("partial");
        JsonArray keys = result.getAsJsonObject("data").getAsJsonArray("keys");
        assertThat(keys.get(0).getAsJsonObject().get("ok").getAsBoolean()).isTrue();
        assertThat(keys.get(1).getAsJsonObject().get("ok").getAsBoolean()).isFalse();
        assertThat(read()).isEqualTo("chat: new\n");
    }

    @Test
    void repeatedKeyKeepsTheLastValue() throws Exception {
        dispatchUpdateOn(PATH, version(),
                "[{\"key\":\"cooldown\",\"value\":4},{\"key\":\"cooldown\",\"value\":5}]");
        JsonObject result = payload("config.update.result");
        assertThat(result.get("status").getAsString()).isEqualTo("ok");
        assertThat(result.getAsJsonObject("data").getAsJsonArray("keys")).hasSize(2);
        assertThat(read()).contains("cooldown: 5");
        assertThat(entity.cooldown).isEqualTo(5);
    }

    @Test
    void oneRefusedKeyDoesNotStopTheAcceptedOne() throws Exception {
        String readVersion = version();
        dispatchUpdate("01JB2Z8Y3K4M5N6P7Q8R9S0TW6", readVersion,
                "[{\"key\":\"prefix\",\"value\":\"[C]\"},{\"key\":\"cooldown\",\"value\":99}]");

        JsonObject payload = payload("config.update.result");
        assertThat(payload.get("status").getAsString()).isEqualTo("partial");
        JsonObject data = payload.getAsJsonObject("data");
        assertThat(data.get("version").getAsString()).isEqualTo(version());
        assertThat(data.get("version").getAsString()).isNotEqualTo(readVersion);
        JsonObject keys = data.getAsJsonArray("keys").get(0).getAsJsonObject();
        JsonObject refused = data.getAsJsonArray("keys").get(1).getAsJsonObject();
        assertThat(keys.get("ok").getAsBoolean()).isTrue();
        assertThat(refused.get("ok").getAsBoolean()).isFalse();
        assertThat(refused.get("message").getAsString()).isNotEmpty();
        assertThat(read()).contains("prefix: \"[C]\"").contains("cooldown: 3");
    }

    @Test
    void whenEveryKeyIsRefusedTheFileAndVersionStayAsTheyWere() throws Exception {
        String readVersion = version();
        byte[] before = Files.readAllBytes(file);
        dispatchUpdate("01JB2Z8Y3K4M5N6P7Q8R9S0TW7", readVersion,
                "[{\"key\":\"cooldown\",\"value\":99},{\"key\":\"unknown\",\"value\":\"x\"}]");

        JsonObject payload = payload("config.update.result");
        assertThat(payload.get("status").getAsString()).isEqualTo("partial");
        JsonObject data = payload.getAsJsonObject("data");
        assertThat(data.get("version").getAsString()).isEqualTo(readVersion);
        assertThat(data.getAsJsonArray("keys")).hasSize(2);
        for (int index = 0; index < 2; index++) {
            assertThat(data.getAsJsonArray("keys").get(index).getAsJsonObject().get("ok").getAsBoolean()).isFalse();
        }
        assertThat(Files.readAllBytes(file)).isEqualTo(before);
    }

    @Test
    void aPathOutsideTheRegisteredFilesIsRefused() throws Exception {
        dispatchUpdateOn("server.properties", version(), "[{\"key\":\"prefix\",\"value\":\"x\"}]");

        JsonObject payload = payload("config.update.result");
        assertThat(payload.get("code").getAsString()).isEqualTo("path_not_allowed");
        assertThat(read()).isEqualTo(CONFIG);
    }

    @Test
    void aRegisteredFileDeletedFromDiskIsNotFound() throws Exception {
        String readVersion = version();
        Files.delete(file);
        dispatchUpdate("01JB2Z8Y3K4M5N6P7Q8R9S0TW8", readVersion,
                "[{\"key\":\"prefix\",\"value\":\"[C]\"}]");

        assertThat(payload("config.update.result").get("code").getAsString()).isEqualTo("not_found");
    }

    @ParameterizedTest
    @ValueSource(strings = {"config.entries", "config.update"})
    void duplicateSettingsBlockTheWholeFileAndNameOnlyTheConflicts(String request) throws Exception {
        file = folder.resolve("features.yml");
        Files.writeString(file, "chat.cooldown: 7\nchat.enabled: true\nchat.ratio: 0.5\nchat.label: original\n");
        Scalars settings = new Scalars();
        configs.register(module, settings);
        String conflict = "chat.cooldown: 731\nchat.label: private-flat\nchat.enabled: true\n"
                + "chat:\n  cooldown: 731\n  label: private-nested\n";
        Files.writeString(file, conflict);

        if ("config.entries".equals(request)) {
            dispatch(request, "01JB2Z8Y3K4M5N6P7Q8R9S0TX4", "{\"path\":\"" + FEATURES + "\"}");
            assertThat(audit).isEmpty();
        } else {
            dispatchUpdateOn(FEATURES, version(), "[{\"key\":\"chat.enabled\",\"value\":false}]");
            assertDenied(0, FEATURES, "config_invalid");
        }

        JsonObject result = payload(request + ".result");
        assertThat(result.get("status").getAsString()).isEqualTo("error");
        assertThat(result.get("code").getAsString()).isEqualTo("config_invalid");
        assertThat(result.has("data")).isFalse();
        assertThat(result.get("message").getAsString())
                .contains("'chat.cooldown:'", "'cooldown:' below 'chat:'", "'chat.label:'", "'label:' below 'chat:'")
                .doesNotContain("731", "private-flat", "private-nested", "chat.enabled", "true", "false");
        assertThat(read()).isEqualTo(conflict);
        assertThat(settings.enabled).isTrue();
    }

    @Test
    void aFileWithBrokenYamlIsConfigInvalidForBothRequests() throws Exception {
        Files.write(file, "prefix: [unclosed\n  - x\n".getBytes(StandardCharsets.UTF_8));
        dispatch("config.entries", "01JB2Z8Y3K4M5N6P7Q8R9S0TW9", "{\"path\":\"" + PATH + "\"}");
        assertThat(payload("config.entries.result").get("code").getAsString()).isEqualTo("config_invalid");

        channel.clear();
        dispatchUpdate("01JB2Z8Y3K4M5N6P7Q8R9S0TWJ", version(),
                "[{\"key\":\"prefix\",\"value\":\"[C]\"}]");
        assertThat(payload("config.update.result").get("code").getAsString()).isEqualTo("config_invalid");
    }

    @Test
    void aReadOnlyFileIsWriteDenied() throws Exception {
        String readVersion = version();
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("r--r--r--"));
        try {
            dispatchUpdate("01JB2Z8Y3K4M5N6P7Q8R9S0TWK", readVersion,
                    "[{\"key\":\"prefix\",\"value\":\"[C]\"}]");
            assertThat(payload("config.update.result").get("code").getAsString()).isEqualTo("write_denied");
            assertThat(read()).isEqualTo(CONFIG);
        } finally {
            Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-r--r--"));
        }
    }

    @Test
    void theInvalidUpdateFixturesAreAnsweredWithInvalidMessage() {
        for (ContractFixtures.Fixture fixture : ContractFixtures.invalidFrames("config.update")) {
            channel.clear();
            router.dispatch(fixture.frame().toString(), channel);
            List<JsonObject> errors = framesOfType("error");
            assertThat(errors).as(fixture.path()).hasSize(1);
            JsonObject payload = errors.get(0).getAsJsonObject("payload");
            assertThat(payload.get("code").getAsString()).as(fixture.path()).isEqualTo("invalid_message");
            assertThat(errors.get(0).get("replyTo").getAsString())
                    .isEqualTo(fixture.frame().get("id").getAsString());
        }
    }

    @Test
    void reloadLinkageFailureStillAnswersThePanel() throws Exception {
        entity.failReload = true;
        dispatchUpdate("01JB2Z8Y3K4M5N6P7Q8R9S0TWM", version(), "[{\"key\":\"prefix\",\"value\":\"[C]\"}]");
        JsonObject reply = payload("config.update.result");
        assertThat(reply.get("status").getAsString()).isEqualTo("ok");
        assertThat(reply.get("message").getAsString()).contains("config.yml", "NoSuchMethodError");
        assertThat(read()).contains("prefix: \"[C]\"");
        assertThat(entity.prefix).isEqualTo("[Chat]");
    }

    @Test
    void aWriteTheModuleCouldNotReloadIsAnsweredOkSayingSo() throws Exception {
        // The operator hand-edited another key of this file to a value its @Range refuses and did not
        // reload: the write is correct, but the module cannot take the new values until the file is fixed.
        Files.write(file, CONFIG.replace("cooldown: 3", "cooldown: 99").getBytes(StandardCharsets.UTF_8));
        String readVersion = version();

        dispatchUpdate("01JB2Z8Y3K4M5N6P7Q8R9S0TWM", readVersion,
                "[{\"key\":\"prefix\",\"value\":\"[C]\"}]");

        JsonObject payload = payload("config.update.result");
        assertThat(payload.get("status").getAsString()).isEqualTo("ok");
        assertThat(payload.get("message").getAsString())
                .as("the panel is told the module kept its previous values, naming the file and the cause")
                .contains("config.yml").contains("ConfigurationException")
                .doesNotContain("99").doesNotContain("[C]");
        assertThat(payload.getAsJsonObject("data").getAsJsonArray("keys").get(0).getAsJsonObject()
                .get("ok").getAsBoolean()).isTrue();
        assertThat(payload.getAsJsonObject("data").get("version").getAsString()).isEqualTo(version());
        assertThat(read()).contains("prefix: \"[C]\"").contains("cooldown: 99");
        assertThat(entity.prefix).as("the module keeps running its previous values").isEqualTo("[Chat]");
    }

    public static final class PanelHooks {
        private final List<String> calls = new ArrayList<>();
        private boolean failing;

        @OnConfigChange(PatchConfig.class)
        void rebuild() {
            calls.add("config");
            if (failing) {
                throw new IllegalStateException("cannot show [C]");
            }
        }

        @OnReload
        void restart() {
            calls.add("reload");
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aPanelEditRunsConfigHooksOnlyAndSaysWhenOneFailed(boolean failing) throws Exception {
        PanelHooks hooks = new PanelHooks();
        hooks.failing = failing;
        SimpleContainer context = new SimpleContainer();
        context.registerSingleton("hooks", hooks);
        when(module.getContext()).thenReturn(context);

        dispatchUpdate("01JB2Z8Y3K4M5N6P7Q8R9S0TWN", version(), "[{\"key\":\"prefix\",\"value\":\"[C]\"}]");

        assertThat(hooks.calls).containsExactly("config");
        assertThat(entity.prefix).isEqualTo("[C]");
        JsonObject payload = payload("config.update.result");
        assertThat(payload.get("status").getAsString()).isEqualTo("ok");
        if (failing) {
            assertThat(payload.get("message").getAsString()).isEqualTo("Saved and reloaded, but part of the module "
                    + "did not apply the change (config.yml); see the server log.");
        } else {
            assertThat(payload.has("message") && !payload.get("message").isJsonNull()).isFalse();
        }
    }

    @Test
    void onlyTheEditedFilesEntityIsReloaded() throws Exception {
        Path other = folder.resolve("other.yml");
        Files.write(other, "value: ok\n".getBytes(StandardCharsets.UTF_8));
        configs.register(module, new OtherConfig("other.yml"));
        // A file of the same module this write never touches is broken on disk: reloading the whole
        // module would stop at it and report a failure the edited file does not have.
        Files.write(other, "value: [unclosed\n  - x\n".getBytes(StandardCharsets.UTF_8));

        dispatchUpdate("01JB2Z8Y3K4M5N6P7Q8R9S0TWN", version(),
                "[{\"key\":\"prefix\",\"value\":\"[C]\"}]");

        JsonObject payload = payload("config.update.result");
        assertThat(payload.get("status").getAsString()).isEqualTo("ok");
        assertThat(payload.has("message")).as("an unrelated broken file is not a reload failure").isFalse();
        assertThat(entity.prefix).isEqualTo("[C]");
        assertThat(read()).contains("prefix: \"[C]\"");
    }

    @Test
    void aValueOfTheWrongTypeOrOutsideTheEnumIsRefusedAtTheHandler() throws Exception {
        byte[] before = Files.readAllBytes(file);

        dispatchUpdate("01JB2Z8Y3K4M5N6P7Q8R9S0TWP", version(),
                "[{\"key\":\"cooldown\",\"value\":\"three\"},{\"key\":\"mode\",\"value\":\"turbo\"}]");

        JsonObject payload = payload("config.update.result");
        assertThat(payload.get("status").getAsString()).isEqualTo("partial");
        JsonArray keys = payload.getAsJsonObject("data").getAsJsonArray("keys");
        assertThat(keys.get(0).getAsJsonObject().get("message").getAsString()).isEqualTo("expected a whole number");
        assertThat(keys.get(1).getAsJsonObject().get("message").getAsString()).isEqualTo("expected one of: fast, slow");
        assertThat(keys.get(0).getAsJsonObject().get("ok").getAsBoolean()).isFalse();
        assertThat(keys.get(1).getAsJsonObject().get("ok").getAsBoolean()).isFalse();
        assertThat(Files.readAllBytes(file)).isEqualTo(before);
        assertThat(entity.mode).isEqualTo(Mode.fast);
    }

    @Test
    void aValidatorOnlyRefusalIsValueFreeAndLeavesTheFileAndTheModule() throws Exception {
        byte[] before = Files.readAllBytes(file);

        dispatchUpdate("01JB2Z8Y3K4M5N6P7Q8R9S0TWR", version(),
                "[{\"key\":\"code\",\"value\":\"ABC\"}]");

        JsonObject refused = payload("config.update.result").getAsJsonObject("data")
                .getAsJsonArray("keys").get(0).getAsJsonObject();
        assertThat(refused.get("ok").getAsBoolean()).isFalse();
        assertThat(refused.get("message").getAsString())
                .as("the rule, never the value it echoed and never load-time wording")
                .isNotEmpty().doesNotContain("ABC").doesNotContain("refused to load").doesNotContain("restart");
        assertThat(Files.readAllBytes(file)).isEqualTo(before);
        assertThat(entity.code).isEqualTo("abc");
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"key\":\"low\",\"value\":6},{\"key\":\"high\",\"value\":9}",
            "{\"key\":\"low\",\"value\":4},{\"key\":\"high\",\"value\":2}"})
    void settingsThatDependOnEachOtherAreJudgedAsOneEdit(String changes) throws Exception {
        file = folder.resolve("bounds.yml");
        Files.writeString(file, "low: 1\nhigh: 5\n");
        var bounds = new Bounds();
        configs.register(module, bounds);
        boolean valid = changes.contains("9");

        List<String> logged = new ArrayList<>();
        try (var ignored = captureHandlerLog(logged)) {
            dispatchUpdateOn(PATH.replace("config.yml", "bounds.yml"), version(), "[" + changes + "]");
        }

        assertThat(logged.stream().filter(line -> line.contains("low is above high")))
                .as("the check's reason is in the server log once").hasSize(valid ? 0 : 1);
        JsonObject payload = payload("config.update.result");
        assertThat(payload.toString()).doesNotContain("low is above high");
        assertThat(payload.get("status").getAsString()).isEqualTo(valid ? "ok" : "partial");
        assertThat(payload.getAsJsonObject("data").getAsJsonArray("keys")).hasSize(2).allSatisfy(key ->
                assertThat(key.getAsJsonObject().get("ok").getAsBoolean()).isEqualTo(valid));
        assertThat(read()).isEqualTo(valid ? "low: 6\nhigh: 9\n" : "low: 1\nhigh: 5\n");
        assertThat(bounds.low).isEqualTo(valid ? 6 : 1);
    }

    private static AutoCloseable captureHandlerLog(List<String> lines) {
        Logger logger = Logger.getLogger(RemoteConfigHandler.class.getName());
        Handler handler = new Handler() {
            @Override
            public void publish(LogRecord line) {
                lines.add(line.getMessage());
            }

            @Override
            public void flush() {
                // Lines are kept as they arrive.
            }

            @Override
            public void close() {
                // The test owns the list.
            }
        };
        logger.addHandler(handler);
        return () -> logger.removeHandler(handler);
    }

    @ParameterizedTest
    @ValueSource(strings = {"high: 2|low|3", "high: 9|low|8", "high: 2|high|5"})
    void anEditOfAFileTheModuleHasNotReadIsRefusedWhenItsSettingsAreCheckedTogether(String scenario) throws Exception {
        file = folder.resolve("bounds.yml");
        Files.writeString(file, "low: 1\nhigh: 5\n");
        configs.register(module, new Bounds());
        String[] parts = scenario.split("\\|");
        Files.writeString(file, "low: 1\n" + parts[0] + "\n");

        dispatchUpdateOn(PATH.replace("config.yml", "bounds.yml"), version(),
                "[{\"key\":\"" + parts[1] + "\",\"value\":" + parts[2] + "}]");

        JsonObject key = payload("config.update.result").getAsJsonObject("data").getAsJsonArray("keys").get(0).getAsJsonObject();
        assertThat(key.get("ok").getAsBoolean()).isFalse();
        assertThat(key.get("message").getAsString()).startsWith("reload the module first");
        assertThat(read()).isEqualTo("low: 1\n" + parts[0] + "\n");
    }

    @ConfigEntity("bounds.yml")
    public static final class Bounds extends AbstractConfigEntity {
        @ConfigEntry public int low = 1;
        @ConfigEntry public int high = 5;

        public Bounds() {
            super("bounds.yml");
        }

        @Override
        protected void check(ConfigProblems problems) {
            if (low > high) {
                problems.refuse("low is above high");
            }
        }
    }

    @Test
    void panelRefusesToDropAnInlineNoteWhenWritingMultilineText() throws Exception {
        String before = CONFIG.replace("prefix: \"[Chat]\"", "prefix: # shown on join");
        Files.writeString(file, before);
        dispatchUpdate("01JB2Z8Y3K4M5N6P7Q8R9S0TWS", version(),
                "[{\"key\":\"prefix\",\"value\":\"Hello\\nWorld\"}]");
        JsonObject reply = payload("config.update.result");
        assertThat(reply.get("status").getAsString()).isEqualTo("error");
        assertThat(reply.get("code").getAsString()).isEqualTo("write_denied");
        assertThat(reply.get("message").getAsString()).contains("prefix");
        assertThat(Files.readString(file)).isEqualTo(before);
        assertThat(entity.prefix).isEqualTo("[Chat]");
    }

    @Test
    void panelWritePreservesTrailingSpacesOnAnUnrelatedKey() throws Exception {
        String before = CONFIG + "note: x   \n";
        Files.writeString(file, before);
        dispatchUpdate("01JB2Z8Y3K4M5N6P7Q8R9S0TWS", version(),
                "[{\"key\":\"prefix\",\"value\":\"[C]\"}]");

        assertThat(payload("config.update.result").get("status").getAsString()).isEqualTo("ok");
        assertThat(Files.readString(file)).isEqualTo(before.replace("[Chat]", "[C]"));
        assertThat(entity.prefix).isEqualTo("[C]");
    }

    @Test
    void aSameLengthListUpdateNamesTheBlockCommentLineAndDoesNotWrite() throws Exception {
        Files.writeString(file, CONFIG.replace("items: [x, y]\n", "items:\n- x\n# keep this comment\n- y\n"));
        byte[] before = Files.readAllBytes(file);

        dispatchUpdate("01JB2Z8Y3K4M5N6P7Q8R9S0TY0", version(),
                "[{\"key\":\"items\",\"value\":[\"x\",\"z\"]}]");

        JsonObject payload = payload("config.update.result");
        assertThat(payload.get("status").getAsString()).isEqualTo("error");
        assertThat(payload.get("code").getAsString()).isEqualTo("write_denied");
        assertThat(payload.get("message").getAsString()).isEqualTo(
                "Nothing was written: the file's layout outside the keys this write owns would change (line 9). Edit items by hand"
                        + " or put each setting on its own line and move item comments above the list.");
        assertThat(Files.readAllBytes(file)).isEqualTo(before);
    }

    @Test
    void fileWorkRunsOnlyOnTheInjectedExecutor() throws Exception {
        List<Runnable> queued = new ArrayList<>();
        RemoteConfigHandler handler = new RemoteConfigHandler(
                () -> Collections.singletonList(module), configs, queued::add, root.toFile());
        AgentMessageRouter ownRouter = new AgentMessageRouter(capability -> true, capability -> "denied");
        handler.register(ownRouter);
        RecordingChannel ownChannel = new RecordingChannel();

        ownRouter.dispatch(updateFrame("01JB2Z8Y3K4M5N6P7Q8R9S0TWT", version(),
                "[{\"key\":\"prefix\",\"value\":\"[C]\"}]"), ownChannel);
        assertThat(ownChannel.frames()).as("no reply before the server thread runs the task").isEmpty();
        assertThat(read()).as("no write before the server thread runs the task").isEqualTo(CONFIG);
        assertThat(queued).hasSize(1);

        ownRouter.dispatch("{\"v\":2,\"id\":\"01JB2Z8Y3K4M5N6P7Q8R9S0TWV\",\"type\":\"config.update\","
                + "\"ts\":1761274800000,\"payload\":{\"path\":\"" + PATH + "\","
                + "\"changes\":[{\"key\":\"prefix\",\"value\":\"[C]\"}]}}", ownChannel);
        assertThat(ownChannel.frames()).as("a malformed payload is answered on the dispatching thread")
                .hasSize(1);
        assertThat(ownChannel.frames().get(0).getAsJsonObject("payload").get("code").getAsString())
                .isEqualTo("invalid_message");
        assertThat(queued).hasSize(1);

        ownChannel.clear();
        queued.get(0).run();
        assertThat(entity.prefix).isEqualTo("[C]");
        assertThat(ownChannel.frames().get(0).getAsJsonObject("payload").get("status").getAsString())
                .isEqualTo("ok");
    }

    // ---------------------------------------------------------------- the action log

    @Test
    void anAppliedUpdateIsOneAllowedEntryNamingTheFileAndNoValue() throws Exception {
        dispatchUpdate("01JB2Z8Y3K4M5N6P7Q8R9S0TWW", version(),
                "[{\"key\":\"prefix\",\"value\":\"[Secret]\"}]");

        assertThat(payload("config.update.result").get("status").getAsString()).isEqualTo("ok");
        assertThat(audit).hasSize(1);
        RemoteActionLog.Entry entry = audit.get(0);
        assertThat(entry.getCapability()).isEqualTo(Capability.FILE_WRITE.name());
        assertThat(entry.getAction()).isEqualTo("config.update");
        assertThat(entry.getTarget()).isEqualTo(PATH);
        assertThat(entry.getActor()).isEqualTo("panel");
        assertThat(entry.getVerdict()).isEqualTo(RemoteActionLog.Verdict.ALLOWED);
        assertThat(entry.getReason()).isNull();
    }

    @Test
    void aPartialUpdateThatWroteAKeyIsAllowed() throws Exception {
        dispatchUpdate("01JB2Z8Y3K4M5N6P7Q8R9S0TWX", version(),
                "[{\"key\":\"prefix\",\"value\":\"[C]\"},{\"key\":\"cooldown\",\"value\":99}]");

        assertThat(payload("config.update.result").get("status").getAsString()).isEqualTo("partial");
        assertThat(audit).hasSize(1);
        assertThat(audit.get(0).getVerdict()).isEqualTo(RemoteActionLog.Verdict.ALLOWED);
    }

    @Test
    void anUpdateThatWroteNothingIsOneDeniedEntryNamingTheKeysNeverTheValues() throws Exception {
        dispatchUpdate("01JB2Z8Y3K4M5N6P7Q8R9S0TWY", version(),
                "[{\"key\":\"cooldown\",\"value\":99},{\"key\":\"code\",\"value\":\"SECRETVALUE\"}]");

        assertThat(payload("config.update.result").get("status").getAsString()).isEqualTo("partial");
        assertThat(audit).hasSize(1);
        RemoteActionLog.Entry entry = audit.get(0);
        assertThat(entry.getVerdict()).isEqualTo(RemoteActionLog.Verdict.DENIED);
        assertThat(entry.getTarget()).isEqualTo(PATH);
        assertThat(entry.getReason()).startsWith("No key was written:").contains("cooldown").contains("code")
                .doesNotContain("99").doesNotContain("SECRETVALUE");
    }

    @Test
    void everyWholeRequestRefusalIsOneDeniedEntryWithTheTextThePanelReceived() throws Exception {
        String readVersion = version();
        Files.write(file, CONFIG.replace("cooldown: 3", "cooldown: 7").getBytes(StandardCharsets.UTF_8));
        dispatchUpdate("01JB2Z8Y3K4M5N6P7Q8R9S0TWZ", readVersion, "[{\"key\":\"prefix\",\"value\":\"[C]\"}]");
        assertDenied(0, PATH, "file_changed");

        channel.clear();
        dispatchUpdateOn("server.properties", version(), "[{\"key\":\"prefix\",\"value\":\"x\"}]");
        assertDenied(1, "server.properties", "path_not_allowed");

        channel.clear();
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("r--r--r--"));
        try {
            dispatchUpdate("01JB2Z8Y3K4M5N6P7Q8R9S0TX0", version(), "[{\"key\":\"prefix\",\"value\":\"[C]\"}]");
        } finally {
            Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-r--r--"));
        }
        assertDenied(2, PATH, "write_denied");

        channel.clear();
        Files.write(file, "prefix: [unclosed\n  - x\n".getBytes(StandardCharsets.UTF_8));
        dispatchUpdate("01JB2Z8Y3K4M5N6P7Q8R9S0TX1", version(), "[{\"key\":\"prefix\",\"value\":\"[C]\"}]");
        assertDenied(3, PATH, "config_invalid");

        channel.clear();
        String goneVersion = version();
        Files.delete(file);
        dispatchUpdate("01JB2Z8Y3K4M5N6P7Q8R9S0TX2", goneVersion, "[{\"key\":\"prefix\",\"value\":\"[C]\"}]");
        assertDenied(4, PATH, "not_found");
        assertThat(audit).hasSize(5);
    }

    @Test
    void aMalformedUpdateAndTheReadRequestsRecordNothing() throws Exception {
        for (ContractFixtures.Fixture fixture : ContractFixtures.invalidFrames("config.update")) {
            router.dispatch(fixture.frame().toString(), channel);
        }
        dispatch("config.tree", "01JB2Z8Y3K4M5N6P7Q8R9S0TX3", "{}");
        dispatch("config.entries", "01JB2Z8Y3K4M5N6P7Q8R9S0TX4", "{\"path\":\"" + PATH + "\"}");
        dispatch("config.entries", "01JB2Z8Y3K4M5N6P7Q8R9S0TX5", "{\"path\":\"server.properties\"}");

        assertThat(audit).isEmpty();
    }

    @Test
    void aQueuedUpdateIsRecordedOnlyWhenTheServerThreadDecidesIt() throws Exception {
        List<Runnable> queued = new ArrayList<>();
        RemoteConfigHandler handler = new RemoteConfigHandler(
                () -> Collections.singletonList(module), configs, queued::add, root.toFile(), audit::add);
        AgentMessageRouter ownRouter = new AgentMessageRouter(capability -> true, capability -> "denied");
        handler.register(ownRouter);

        ownRouter.dispatch(updateFrame("01JB2Z8Y3K4M5N6P7Q8R9S0TX6", version(),
                "[{\"key\":\"prefix\",\"value\":\"[C]\"}]"), new RecordingChannel());
        assertThat(audit).as("nothing is decided before the server thread runs the task").isEmpty();

        queued.get(0).run();
        assertThat(audit).hasSize(1);
        assertThat(audit.get(0).getVerdict()).isEqualTo(RemoteActionLog.Verdict.ALLOWED);
    }

    private void assertDenied(int index, String target, String code) {
        JsonObject payload = payload("config.update.result");
        assertThat(payload.get("code").getAsString()).isEqualTo(code);
        assertThat(audit).as(code).hasSize(index + 1);
        RemoteActionLog.Entry entry = audit.get(index);
        assertThat(entry.getCapability()).isEqualTo(Capability.FILE_WRITE.name());
        assertThat(entry.getAction()).isEqualTo("config.update");
        assertThat(entry.getTarget()).isEqualTo(target);
        assertThat(entry.getVerdict()).as(code).isEqualTo(RemoteActionLog.Verdict.DENIED);
        assertThat(entry.getReason()).as(code).isEqualTo(payload.get("message").getAsString());
    }

    private JsonObject payload(String type) {
        List<JsonObject> frames = framesOfType(type);
        assertThat(frames).as(type).hasSize(1);
        return frames.get(0).getAsJsonObject("payload");
    }

    private List<JsonObject> framesOfType(String type) {
        List<JsonObject> matching = new ArrayList<>();
        for (JsonObject frame : channel.frames()) {
            if (type.equals(frame.get("type").getAsString())) {
                matching.add(frame);
            }
        }
        return matching;
    }

    private String read() {
        try {
            return new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
        } catch (Exception failure) {
            throw new IllegalStateException(failure);
        }
    }

    private String version() throws Exception {
        StringBuilder hex = new StringBuilder();
        for (byte value : MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file))) {
            hex.append(String.format("%02x", value));
        }
        return hex.toString();
    }

    private void dispatchUpdate(String id, String version, String changes) {
        dispatchUpdateOn(PATH, version, changes);
    }

    private void dispatchUpdateOn(String path, String version, String changes) {
        dispatch("config.update", "01JB2Z8Y3K4M5N6P7Q8R9S0TVW", updateBody(path, version, changes));
    }

    private static String updateBody(String path, String version, String changes) {
        return "{\"path\":\"" + path + "\",\"baseVersion\":\"" + version + "\",\"changes\":" + changes + "}";
    }

    private void dispatch(String type, String id, String payload) {
        router.dispatch(frame(type, id, payload), channel);
    }

    private static String updateFrame(String id, String version, String changes) {
        return frame("config.update", id, updateBody(PATH, version, changes));
    }

    private static String frame(String type, String id, String payload) {
        return "{\"v\":2,\"id\":\"" + id + "\",\"type\":\"" + type
                + "\",\"ts\":1761274800000,\"payload\":" + payload + "}";
    }

    /** One module configuration with text, bounded number, boolean, enum, pattern and list entries. */
    @ConfigEntity("config.yml")
    public static final class PatchConfig extends AbstractConfigEntity {
        @ConfigEntry(path = "prefix")
        public String prefix = "[Chat]";
        @ConfigEntry(path = "cooldown")
        @Range(min = 0, max = 60)
        public int cooldown = 3;
        @ConfigEntry(path = "enabled")
        public boolean enabled = true;
        @ConfigEntry(path = "mode")
        public Mode mode = Mode.fast;
        @ConfigEntry(path = "code")
        @Pattern(regex = "[a-z]+")
        public String code = "abc";
        @ConfigEntry(path = "items")
        public List<String> items = List.of("x", "y");

        private boolean failReload;

        @Override
        public void reload() throws java.io.IOException {
            if (failReload) {
                throw new NoSuchMethodError();
            }
            super.reload();
        }

        public PatchConfig(String configFilePath) {
            super(configFilePath);
        }
    }

    /** A second configuration of the same module, for the reload scope. */
    @ConfigEntity("other.yml")
    public static final class OtherConfig extends AbstractConfigEntity {
        @ConfigEntry(path = "value")
        public String value = "ok";

        public OtherConfig(String configFilePath) {
            super(configFilePath);
        }
    }

    /** The enum entry's allowed values. */
    public enum Mode {
        fast,
        slow
    }
}
