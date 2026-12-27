package com.ultikits.ultitools.abstracts;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.lenient;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.ultikits.ultitools.annotations.ConfigEntity;
import com.ultikits.ultitools.annotations.ConfigEntry;
import com.ultikits.ultitools.annotations.config.NotEmpty;
import com.ultikits.ultitools.annotations.config.Range;
import com.ultikits.ultitools.config.ConfigWriteRefusedException;
import com.ultikits.ultitools.exceptions.ConfigurationException;
import com.ultikits.ultitools.utils.MockBukkitHelper;
import com.ultikits.ultitools.utils.TestHelper;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.logging.Logger;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.bukkit.Location;
import org.bukkit.Material;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockito.Mockito;

/** An operator's command must not delete an entry of the file that the last load could not read (#2094). */
@ExtendWith(TestHelper.UltiToolsStateExtension.class)
@DisplayName("Entries the last load could not read stay in the file")
class ConfigUnreadEntriesTest {

    private static final String FILE = "s.yml";

    @TempDir
    Path directory;
    private UltiToolsPlugin plugin;

    @ConfigEntity(FILE)
    public static class Settings extends AbstractConfigEntity {
        @ConfigEntry(path = "levels") public List<Integer> levels = new ArrayList<>();
        @ConfigEntry(path = "items") public Set<Material> items = new LinkedHashSet<>();
        @ConfigEntry(path = "limits") public Map<String, Integer> limits = new LinkedHashMap<>();
        @ConfigEntry(path = "warps") public List<Location> warps = new ArrayList<>();
        @ConfigEntry(path = "groups") public Map<String, List<Location>> groups = new LinkedHashMap<>();

        public Settings() { super(FILE); }
    }

    @ConfigEntity(FILE)
    public static class Required extends AbstractConfigEntity {
        @NotEmpty @ConfigEntry(path = "levels") public List<Integer> levels = new ArrayList<>(List.of(9));

        public Required() { super(FILE); }
    }

    @ConfigEntity(FILE)
    public static class Ranged extends AbstractConfigEntity {
        @ConfigEntry(path = "levels") public List<Integer> levels = new ArrayList<>();
        @Range(min = 0, max = 10) @ConfigEntry(path = "limit") public int limit = 1;

        public Ranged() { super(FILE); }
    }

    @ConfigEntity(FILE)
    public static class Secrets extends AbstractConfigEntity {
        @ConfigEntry(path = "mysql.password") public Map<String, Integer> pass = new LinkedHashMap<>();

        public Secrets() { super(FILE); }
    }

    @BeforeEach
    void setUp() {
        MockBukkitHelper.ensureCleanState();
        MockBukkit.mock().addSimpleWorld("world");
        TestHelper.mockUltiToolsInstance(u -> Mockito.when(u.getLogger()).thenReturn(Logger.getAnonymousLogger()));
        plugin = Mockito.mock(UltiToolsPlugin.class);
        lenient().when(plugin.getPluginName()).thenReturn("Probe");
        lenient().when(plugin.getResourceFolderPath()).thenReturn(directory.toString());
        ConfigFileStubs.stubConfigFolder(plugin, directory.toFile());
    }

    @AfterEach
    void tearDown() { MockBukkitHelper.safeUnmock(); }

    private <T extends AbstractConfigEntity> T load(T entity, String text) throws IOException {
        put(text);
        entity.init(plugin);
        return entity;
    }

    private void put(String text) throws IOException { Files.writeString(directory.resolve(FILE), text); }

    private String text() throws IOException { return Files.readString(directory.resolve(FILE)); }

    /** The five settings, each valid and empty unless {@code setting} replaces it. */
    private static String file(String key, String setting) {
        StringBuilder text = new StringBuilder();
        for (String name : List.of("levels", "items", "limits", "warps", "groups")) {
            boolean map = "limits".equals(name) || "groups".equals(name);
            text.append(name.equals(key) ? setting : name + (map ? ": {}\n" : ": []\n"));
        }
        return text.toString();
    }

    private static String location(String world, int x) {
        return "- ==: org.bukkit.Location\n  world: " + world + "\n  x: " + x + ".0\n  y: 64.0\n  z: 0.0\n  pitch: 0.0\n  yaw: 0.0\n";
    }

    private static Location at(int x) { return new Location(MockBukkit.getMock().getWorld("world"), x, 64, 0); }

    private static JsonObject json(String text) { return JsonParser.parseString(text).getAsJsonObject(); }

    private void assertRefused(String entry, String written, ThrowingCallable write) throws IOException {
        String before = text();
        assertThatThrownBy(write).isInstanceOf(ConfigWriteRefusedException.class).hasMessageContainingAll(
                "'" + entry + "' in the file could not be read", "writing " + written + " would delete it", "/ul reload");
        assertThat(text()).isEqualTo(before);
    }

    @Test
    @DisplayName("a whole setting is not written while the file holds an entry that was not read")
    void aWholeSettingKeepsItsUnreadEntry() throws IOException {
        Settings levels = load(new Settings(), file("levels", "levels:\n- 1\n- abc # typo\n- 3\n"));
        assertThat(levels.levels).containsExactly(1, 3);
        assertRefused("levels.1", "setting 'levels'", () -> levels.changeAndSave("levels", List.of(1, 3, 4)));
        assertThat(levels.levels).containsExactly(1, 3);
        levels.levels.add(4);
        assertRefused("levels.1", "setting 'levels'", () -> levels.saveOperatorChange("levels"));
        String before = text();
        levels.save();
        assertThat(text()).isEqualTo(before);

        Settings items = load(new Settings(), file("items", "items: [STONE, DIAMNOD]\n"));
        assertRefused("items.1", "setting 'items'", () -> items.changeAndSave("items", Set.of(Material.DIRT)));

        Settings limits = load(new Settings(), file("limits", "limits:\n  a: 1\n  b: many\n"));
        limits.limits.put("a", 2);
        assertRefused("limits.b", "setting 'limits'", () -> limits.saveOperatorChange("limits"));
        assertRefused("limits.b", "setting 'limits'", () -> limits.saveOperatorChange("levels", "limits"));
    }

    @Test
    @DisplayName("one map entry is not written, replaced or removed while something inside it was not read")
    void aMapEntryKeepsWhatWasNotReadInsideIt() throws IOException {
        Settings settings = load(new Settings(),
                file("groups", "groups:\n  hub:\n" + (location("world", 1) + location("resource", 777)).indent(2) + "  far: []\n"));
        assertThat(settings.groups.get("hub")).hasSize(1);
        assertRefused("groups.hub.1", "entry 'groups.hub'", () -> settings.putOperatorEntry("groups", "hub", List.of(at(1), at(4))));
        assertRefused("groups.hub.1", "entry 'groups.hub'", () -> settings.saveOperatorMapEntry("groups", "hub"));
        assertRefused("groups.hub.1", "entry 'groups.hub'", () -> settings.removeOperatorEntry("groups", "hub"));

        settings.putOperatorEntry("groups", "far", List.of(at(5)));
        assertThat(text()).contains("resource", "x: 777.0", "x: 5.0");
    }

    @Test
    @DisplayName("a world that loads after the configuration does not make the write delete its entry")
    void aWorldLoadedLaterChangesNothingUntilAReload() throws IOException {
        Settings settings = load(new Settings(), file("warps", "warps:\n" + location("world", 1) + location("resource", 777)));
        assertThat(settings.warps).hasSize(1);
        MockBukkit.getMock().addSimpleWorld("resource");

        assertRefused("warps.1", "setting 'warps'", () -> settings.changeAndSave("warps", List.of(at(1), at(4))));
        settings.warps.add(at(4));
        assertRefused("warps.1", "setting 'warps'", () -> settings.saveOperatorChange("warps"));
        String before = text();
        settings.save();
        assertThat(text()).as("a save").isEqualTo(before);

        settings.reload();
        assertThat(settings.warps).extracting(Location::getX).containsExactly(1.0, 777.0);
        settings.warps.add(at(4));
        settings.saveOperatorChange("warps");
        assertThat(text()).contains("x: 1.0", "x: 777.0", "x: 4.0");
    }

    @Test
    @DisplayName("a world that loads later does not let a save or a write of one map entry delete anything either")
    void aWorldLoadedLaterInsideAMapEntry() throws IOException {
        Settings settings = load(new Settings(),
                file("groups", "groups:\n  hub:\n" + (location("world", 1) + location("resource", 777)).indent(2)));
        MockBukkit.getMock().addSimpleWorld("resource");

        assertRefused("groups.hub.1", "entry 'groups.hub'", () -> settings.putOperatorEntry("groups", "hub", List.of(at(4))));
        String before = text();
        settings.groups.get("hub").add(at(4));
        settings.save();
        assertThat(text()).isEqualTo(before);
        settings.groups.clear();
        settings.save();
        assertThat(text()).isEqualTo(before);
    }

    @Test
    @DisplayName("a refused reload keeps the refusal, although that reload could read every entry")
    void theRefusalSurvivesARefusedReload() throws IOException {
        Ranged settings = load(new Ranged(), "levels: [1, abc]\nlimit: 3\n");
        put("levels: [1, 2]\nlimit: 99\n");
        assertThatThrownBy(settings::reload).isInstanceOf(ConfigurationException.class).hasMessageContaining("limit");
        assertThat(settings.levels).containsExactly(1);
        assertRefused("levels.1", "setting 'levels'", () -> settings.saveOperatorChange("levels"));
    }

    @Test
    @DisplayName("a panel edit that is rolled back keeps the refusal")
    void theRefusalSurvivesARolledBackPanelEdit() throws IOException {
        String original = file("levels", "levels: [1, abc]\n");
        Settings settings = load(new Settings(), original);
        AbstractConfigEntity.PanelWrite edit = settings.preparePanelWrite(json("{\"levels\":[1,2]}"));
        edit.commit();
        edit.acknowledge();
        edit.rollback();
        assertThat(text()).isEqualTo(original);
        assertRefused("levels.1", "setting 'levels'", () -> settings.saveOperatorChange("levels"));
    }

    @Test
    @DisplayName("an unread entry named itself is replaced, and then the whole setting can be written")
    void anUnreadEntryNamedItselfIsReplaced() throws IOException {
        Settings settings = load(new Settings(), file("limits", "limits:\n  a: 1\n  b: many\n"));
        settings.putOperatorEntry("limits", "b", 7);
        assertThat(text()).contains("  a: 1\n  b: 7\n");
        settings.limits.put("a", 2);
        settings.saveOperatorChange("limits");
        assertThat(text()).contains("  a: 2\n  b: 7\n");
    }

    @Test
    @DisplayName("the panel shows the unread entry, so its edit deletes only what the operator took out")
    void thePanelEditsTheFilesOwnValue() throws IOException {
        Settings settings = load(new Settings(), file("levels", "levels: [1, abc]\n"));
        assertThat(settings.toJsonObject().get("levels").toString()).contains("abc");
        String before = text();
        assertThatThrownBy(() -> settings.updateProperties(json("{\"levels\":[1,\"abc\",4]}")))
                .isInstanceOf(ConfigurationException.class);
        assertThat(text()).isEqualTo(before);

        settings.updateProperties(json("{\"levels\":[1,4]}"));
        settings.levels.add(5);
        settings.saveOperatorChange("levels");
        assertThat(settings.toJsonObject().get("levels")).hasToString("[1,4,5]");
    }

    @Test
    @DisplayName("the default that stands in for a list whose every entry was not read is not written over it")
    void theDefaultIsNotWrittenOverUnreadEntries() throws IOException {
        Required unread = load(new Required(), "levels: [abc]\n");
        assertThat(unread.levels).containsExactly(9);
        assertRefused("levels.0", "setting 'levels'", () -> unread.changeAndSave("levels", List.of(9, 4)));

        Required empty = load(new Required(), "levels: []\n");
        empty.changeAndSave("levels", List.of(9, 4));
        assertThat(empty.toJsonObject().get("levels")).hasToString("[9,4]");
    }

    @Test
    @DisplayName("the refusal names no key below a setting that looks like a password, and never a value")
    void theRefusalNamesNoSecret() throws IOException {
        Secrets secrets = load(new Secrets(), "mysql:\n  password:\n    hunter-key: hunter-value\n");
        assertThatThrownBy(() -> secrets.changeAndSave("mysql.password", Map.of("a", 1))).isInstanceOf(ConfigWriteRefusedException.class)
                .hasMessageContainingAll("mysql.password", "<redacted>", "would delete it").hasMessageNotContaining("hunter");
    }
}
