package com.ultikits.ultitools.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeFalse;
import static org.mockito.Mockito.lenient;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import org.bukkit.configuration.serialization.ConfigurationSerializable;
import org.bukkit.configuration.serialization.ConfigurationSerialization;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockito.Mockito;

import com.ultikits.ultitools.abstracts.AbstractConfigEntity;
import com.ultikits.ultitools.abstracts.ConfigFileStubs;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.annotations.ConfigEntry;
import com.ultikits.ultitools.annotations.config.Range;
import com.ultikits.ultitools.exceptions.ConfigurationException;
import com.ultikits.ultitools.utils.MockBukkitHelper;
import com.ultikits.ultitools.utils.TestHelper;

/**
 * The operator changes that write the file first and change the configuration only afterwards (#1853). The configuration
 * class and the calls use only public API, as a module author or a connected external plugin would.
 */
@ExtendWith(TestHelper.UltiToolsStateExtension.class)
class ConfigChangeAndSaveTest {
    private static final String FILE = "settings.yml";
    private static final String BASE = "# by hand\nmotto: hi # note\nvolume: 5\nworlds: [a, b]\n"
            + "rules:\n  one:\n    reply: first\nlimits:\n  '01': 10\n  '2': 20\n";
    /** YAML anchors make the write gate refuse every write. */
    private static final String REFUSING = BASE + "other: &anchor x\nalias: *anchor\n";

    @TempDir
    Path directory;
    private UltiToolsPlugin module;
    private Settings config;

    public static class Settings extends AbstractConfigEntity {
        @ConfigEntry(path = "motto") public String motto = "";
        @Range(min = 0, max = 10) @ConfigEntry(path = "volume") public long volume;
        @ConfigEntry(path = "worlds") public List<String> worlds = new ArrayList<>();
        @ConfigEntry(path = "rules") public Map<String, Map<String, String>> rules = new LinkedHashMap<>();
        @ConfigEntry(path = "limits") public TreeMap<Integer, Integer> limits = new TreeMap<>();

        public Settings(String path) {
            super(path);
        }
    }

    /** Normalizes values while they are validated, which a configuration may do by overriding the check. */
    public static class Normalizing extends AbstractConfigEntity {
        @ConfigEntry(path = "volume") public int volume = 5;
        @ConfigEntry(path = "step") public int step = 1;
        @ConfigEntry(path = "names") public Map<String, String> names = new LinkedHashMap<>();

        public Normalizing(String path) {
            super(path);
        }

        @Override
        protected void validateFields() {
            super.validateFields();
            volume = Math.min(volume, 10);
            step = Math.max(step, volume / 2);
            Map<String, String> trimmed = new LinkedHashMap<>();
            names.forEach((key, name) -> trimmed.put(key, name.trim()));
            names = trimmed;
        }
    }

    /** A mutable value that can be sorted. */
    public static class Rule implements ConfigurationSerializable, Comparable<Rule> {
        public String reply;

        public Rule(String reply) {
            this.reply = reply;
        }

        public static Rule deserialize(Map<String, Object> values) {
            return new Rule((String) values.get("reply"));
        }

        @Override
        public Map<String, Object> serialize() {
            return new LinkedHashMap<>(Map.of("reply", reply));
        }

        @Override
        public int compareTo(Rule other) {
            return reply.compareTo(other.reply);
        }
    }

    public static class Sortable extends AbstractConfigEntity {
        @ConfigEntry(path = "main") public Rule main = new Rule("first");
        @ConfigEntry(path = "rules") public Map<String, Rule> rules = new LinkedHashMap<>(Map.of("one", new Rule("first")));

        public Sortable(String path) {
            super(path);
        }
    }

    @BeforeEach
    void setUp() throws IOException {
        MockBukkitHelper.ensureCleanState();
        MockBukkit.mock();
        module = Mockito.mock(UltiToolsPlugin.class);
        lenient().when(module.getPluginName()).thenReturn("Fixture");
        lenient().when(module.getResourceFolderPath()).thenReturn(directory.toString());
        ConfigFileStubs.stubConfigFolder(module, directory.toFile());
        config = load(BASE);
    }

    @AfterEach
    void tearDown() {
        MockBukkitHelper.safeUnmock();
    }

    @Test
    void severalSettingsAreWrittenTogetherAndThenTakenOver() throws Exception {
        List<String> worlds = List.of("a", "b", "c");

        config.changeAndSave(Map.of("motto", "bye", "volume", 7, "worlds", worlds));

        assertThat(text()).isEqualTo(BASE.replace("motto: hi", "motto: bye").replace("volume: 5", "volume: 7")
                .replace("[a, b]", "[a, b, c]"));
        assertThat(config.motto).isEqualTo("bye");
        assertThat(config.volume).as("an int widens to the declared long").isEqualTo(7L);
        assertThat(config.worlds).isSameAs(worlds);
        assertThat(config.isModifiedSinceSnapshot()).as("nothing is left unsaved").isFalse();
    }

    @Test
    void theWrittenChangeSurvivesAReload() throws Exception {
        config.changeAndSave("motto", "bye");
        config.putOperatorEntry("rules", "two", Map.of("reply", "second"));
        config.removeOperatorEntry("rules", "one");

        config.reload();

        assertThat(config.motto).isEqualTo("bye");
        assertThat(config.rules).isEqualTo(Map.of("two", Map.of("reply", "second")));
    }

    @Test
    void refusedWriteLeavesTheSameObjectsWithTheSameContent() throws Exception {
        Files.writeString(file(), REFUSING);
        Settings before = held();

        assertThatThrownBy(() -> config.changeAndSave(Map.of("motto", "bye", "worlds", List.of("c"))))
                .isInstanceOf(ConfigWriteRefusedException.class);
        assertThatThrownBy(() -> config.putOperatorEntry("rules", "one", Map.of("reply", "x")))
                .isInstanceOf(ConfigWriteRefusedException.class);
        assertThatThrownBy(() -> config.removeOperatorEntry("rules", "one"))
                .isInstanceOf(ConfigWriteRefusedException.class);

        assertUnchanged(before, REFUSING);
    }

    @Test
    void failedPublicationLeavesTheSameObjectsWithTheSameContent() throws Exception {
        Files.setPosixFilePermissions(file(), PosixFilePermissions.fromString("r--------"));
        Files.setPosixFilePermissions(directory, PosixFilePermissions.fromString("r-x------"));
        try {
            assumeFalse(Files.isWritable(directory), "the superuser can write everywhere");
            Settings before = held();

            assertThatThrownBy(() -> config.changeAndSave("motto", "bye"))
                    .isInstanceOf(IOException.class).isNotInstanceOf(ConfigWriteRefusedException.class);
            assertThatThrownBy(() -> config.putOperatorEntry("rules", "two", Map.of("reply", "x")))
                    .isInstanceOf(IOException.class);

            assertUnchanged(before, BASE);
        } finally {
            Files.setPosixFilePermissions(directory, PosixFilePermissions.fromString("rwx------"));
        }
    }

    @Test
    void invalidValueIsRefusedBeforeAnythingChanges() throws Exception {
        Settings before = held();

        assertThatThrownBy(() -> config.changeAndSave(Map.of("motto", "bye", "volume", 11L)))
                .isInstanceOf(ConfigurationException.class).hasMessageContaining("volume");
        assertThatThrownBy(() -> config.changeAndSave(Map.of("motto", "bye", "volume", "loud")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("'volume'").hasMessageContaining("takes a long, not a String")
                .hasMessageNotContaining("loud");
        assertThatThrownBy(() -> config.changeAndSave("volume", null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> config.changeAndSave("worlds", "a")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> config.changeAndSave("missing", "a")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> config.changeAndSave(Map.of())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> config.putOperatorEntry("limits", "2", "many")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> config.putOperatorEntry("limits", "2", null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> config.putOperatorEntry("limits", "two", 2)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> config.putOperatorEntry("limits", null, 2)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> config.putOperatorEntry("limits", "2", 2, null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> config.putOperatorEntry("motto", "2", "x")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> config.removeOperatorEntry("motto", "2")).isInstanceOf(IllegalArgumentException.class);

        assertUnchanged(before, BASE);
    }

    @Test
    void entryIsPutIntoACopySoAReaderKeepsItsMap() throws Exception {
        Map<String, Map<String, String>> readElsewhere = config.rules;

        config.putOperatorEntry("rules", "two", Map.of("reply", "second"));

        assertThat(readElsewhere).containsOnlyKeys("one");
        assertThat(config.rules).containsOnlyKeys("one", "two").isNotSameAs(readElsewhere);
        assertThat(config.rules.get("one")).isSameAs(readElsewhere.get("one"));
        assertThat(text()).isEqualTo(BASE.replace("    reply: first\n", "    reply: first\n  two:\n    reply: second\n"));
    }

    @Test
    void entriesTheOperatorAddedByHandStayInTheFile() throws Exception {
        String edited = BASE.replace("rules:\n", "rules:\n  byhand:\n    reply: mine\n");
        Files.writeString(file(), edited);

        config.putOperatorEntry("rules", "two", Map.of("reply", "second"), EntryPresence.MUST_BE_ABSENT);
        config.removeOperatorEntry("rules", "one");

        assertThat(text()).contains("  byhand:\n    reply: mine\n", "  two:\n    reply: second\n").doesNotContain("one:");
        assertThat(config.rules).containsOnlyKeys("two");
    }

    @Test
    void presenceConditionThatDoesNotHoldChangesNothing() throws Exception {
        String edited = BASE.replace("rules:\n", "rules:\n  byhand:\n    reply: mine\n");
        Files.writeString(file(), edited);
        Settings before = held();

        assertThatThrownBy(() -> config.putOperatorEntry("rules", "byhand", Map.of("reply", "x"), EntryPresence.MUST_BE_ABSENT))
                .isInstanceOfSatisfying(ConfigEntryPresenceException.class,
                        thrown -> assertThat(thrown.getRequired()).isEqualTo(EntryPresence.MUST_BE_ABSENT));
        assertThatThrownBy(() -> config.putOperatorEntry("rules", "gone", Map.of("reply", "x"), EntryPresence.MUST_BE_PRESENT))
                .isInstanceOf(ConfigEntryPresenceException.class);

        assertUnchanged(before, edited);
    }

    @Test
    void typedKeyReachesTheEntryAsTheFileSpellsItAndKeepsTheMapType() throws Exception {
        config.putOperatorEntry("limits", "1", 11);
        config.removeOperatorEntry("limits", "2");
        config.putOperatorEntry("limits", "3", 30);

        assertThat(text()).contains("  '01': 11\n").doesNotContain("'2'");
        assertThat(config.limits).isExactlyInstanceOf(TreeMap.class).isEqualTo(Map.of(1, 11, 3, 30));
    }

    @Test
    void entryIsAddedToAMapThatIsNullInMemory() throws Exception {
        config.rules = null;

        config.putOperatorEntry("rules", "two", Map.of("reply", "second"));

        assertThat(config.rules).containsOnlyKeys("two");
        assertThat(text()).contains("  one:\n    reply: first\n", "  two:\n    reply: second\n");
    }

    @Test
    void heldObjectChangedInPlaceIsRefusedBecauseItCouldNotBePutBack() throws Exception {
        config.worlds.add("c");
        assertThatThrownBy(() -> config.changeAndSave("worlds", config.worlds))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("changed in place");

        config.rules.get("one").put("reply", "changed");
        assertThatThrownBy(() -> config.putOperatorEntry("rules", "one", config.rules.get("one")))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("changed in place");

        assertThat(text()).isEqualTo(BASE);
    }

    @Test
    void mutableComparableChangedInPlaceIsRefusedToo() throws Exception {
        ConfigurationSerialization.registerClass(Rule.class);
        try {
            Sortable sortable = new Sortable("sortable.yml");
            sortable.init(module);
            String before = Files.readString(directory.resolve("sortable.yml"));

            sortable.main.reply = "changed";
            assertThatThrownBy(() -> sortable.changeAndSave("main", sortable.main))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("changed in place");
            sortable.rules.get("one").reply = "changed";
            assertThatThrownBy(() -> sortable.putOperatorEntry("rules", "one", sortable.rules.get("one")))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("changed in place");

            assertThat(Files.readString(directory.resolve("sortable.yml"))).isEqualTo(before);
        } finally {
            ConfigurationSerialization.unregisterClass(Rule.class);
        }
    }

    @Test
    void valueNormalizedByValidationIsTheSameInTheFileAndInMemory() throws Exception {
        Normalizing normalizing = new Normalizing("normalizing.yml");
        normalizing.init(module);
        int step = normalizing.step;

        normalizing.changeAndSave("volume", 50);
        normalizing.putOperatorEntry("names", "one", " first ");

        assertThat(Files.readString(directory.resolve("normalizing.yml"))).contains("volume: 10\n", "  one: first\n");
        assertThat(normalizing.volume).isEqualTo(10);
        assertThat(normalizing.names).isEqualTo(Map.of("one", "first"));
        assertThat(normalizing.step).as("a setting that was not named").isEqualTo(step);
        assertThat(normalizing.unsavedEntryPaths()).isEmpty();
    }

    @Test
    void refusedWriteAlsoPutsBackWhatValidationChangedElsewhere() throws Exception {
        Normalizing normalizing = new Normalizing("normalizing.yml");
        normalizing.init(module);
        int step = normalizing.step;
        Map<String, String> names = normalizing.names;
        Path file = directory.resolve("normalizing.yml");
        Files.writeString(file, Files.readString(file) + "other: &anchor x\nalias: *anchor\n");

        assertThatThrownBy(() -> normalizing.changeAndSave("volume", 50)).isInstanceOf(ConfigWriteRefusedException.class);

        assertThat(normalizing.volume).isEqualTo(5);
        assertThat(normalizing.step).isEqualTo(step);
        assertThat(normalizing.names).isSameAs(names);
    }

    @Test
    void unsavedChangeOfAnotherSettingStaysUnsaved() throws Exception {
        config.motto = "unsaved";

        config.changeAndSave("volume", 6L);

        assertThat(text()).isEqualTo(BASE.replace("volume: 5", "volume: 6"));
        assertThat(config.motto).isEqualTo("unsaved");
        assertThat(config.unsavedEntryPaths()).containsExactly("motto");
    }

    @Test
    void configurationThatWasNeverLoadedIsNotChanged() {
        Settings fresh = new Settings("unloaded.yml");

        assertThatThrownBy(() -> fresh.changeAndSave("motto", "bye")).isInstanceOf(IllegalStateException.class);

        assertThat(fresh.motto).isEmpty();
        assertThat(directory.resolve("unloaded.yml")).doesNotExist();
    }

    private Settings load(String text) throws IOException {
        Files.writeString(file(), text);
        Settings loaded = new Settings(FILE);
        loaded.init(module);
        assertThat(text()).as("a complete file is not rewritten at load").isEqualTo(text);
        return loaded;
    }

    /** The objects the configuration holds now, for comparing by identity later. */
    private Settings held() {
        Settings held = new Settings(FILE);
        held.motto = config.motto;
        held.volume = config.volume;
        held.worlds = config.worlds;
        held.rules = config.rules;
        held.limits = config.limits;
        return held;
    }

    private void assertUnchanged(Settings before, String expected) throws IOException {
        assertThat(config.motto).isSameAs(before.motto);
        assertThat(config.volume).isEqualTo(before.volume);
        assertThat(config.worlds).isSameAs(before.worlds).containsExactly("a", "b");
        assertThat(config.rules).isSameAs(before.rules).isEqualTo(Map.of("one", Map.of("reply", "first")));
        assertThat(config.limits).isSameAs(before.limits).isEqualTo(Map.of(1, 10, 2, 20));
        assertThat(config.isModifiedSinceSnapshot()).isFalse();
        assertThat(text()).isEqualTo(expected);
    }

    private Path file() {
        return directory.resolve(FILE);
    }

    private String text() throws IOException {
        return Files.readString(file());
    }
}
