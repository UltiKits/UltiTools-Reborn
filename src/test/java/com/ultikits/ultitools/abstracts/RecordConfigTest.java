package com.ultikits.ultitools.abstracts;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import com.google.gson.JsonParser;
import com.ultikits.testfixtures.recordconfig.MenuSettings;
import com.ultikits.testfixtures.recordconfig.MenuSettings.Action;
import com.ultikits.testfixtures.recordconfig.MenuSettings.Button;
import com.ultikits.testfixtures.recordconfig.MenuSettings.Kind;
import com.ultikits.testfixtures.recordconfig.MenuSettings.Layout;
import com.ultikits.testfixtures.recordconfig.MenuSettings.Reward;
import com.ultikits.ultitools.annotations.ConfigEntry;
import com.ultikits.ultitools.annotations.config.OnViolation;
import com.ultikits.ultitools.annotations.config.Pattern;
import com.ultikits.ultitools.annotations.config.Range;
import com.ultikits.ultitools.config.ConfigWriteRefusedException;
import com.ultikits.ultitools.config.convert.ConfigConverter;
import com.ultikits.ultitools.config.convert.ConversionContext;
import com.ultikits.ultitools.config.convert.ConversionException;
import com.ultikits.ultitools.config.convert.ConverterRegistry;
import com.ultikits.ultitools.exceptions.ConfigurationException;
import java.io.IOException;
import java.lang.annotation.ElementType;
import java.lang.annotation.Target;
import java.lang.ref.WeakReference;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import javax.tools.ToolProvider;
import org.bukkit.configuration.serialization.ConfigurationSerializable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mockito;

/** #1852: records as single values, map values, list elements and inside other records. */
class RecordConfigTest {
    private static final String REST = "layout: {rows: 3, title: Menu}\nrewards: []\nsounds: {volume: 0.5, open: click}\n";
    private static final String SHOP = "buttons:\n  shop:\n    item: STONE\n    position: 4\n    click-actions: []\n";

    @TempDir Path directory;
    private Path file;
    private UltiToolsPlugin plugin;
    private ConfigWarningCapture log;

    @BeforeEach
    void setUp() {
        file = directory.resolve("menu.yml");
        plugin = Mockito.mock(UltiToolsPlugin.class);
        when(plugin.getPluginName()).thenReturn("Menus");
        when(plugin.getResourceFolderPath()).thenReturn(directory.toString());
        ConfigFileStubs.stubConfigFolder(plugin, directory.toFile());
        log = ConfigWarningCapture.install();
    }

    @AfterEach
    void tearDown() {
        log.close();
    }

    private MenuSettings load(String text) throws IOException {
        Files.writeString(file, text);
        var settings = new MenuSettings();
        settings.init(plugin);
        return settings;
    }

    private String text() throws IOException {
        return Files.readString(file);
    }

    private static Map<String, Button> with(Map<String, Button> buttons, String name, Button button) {
        Map<String, Button> changed = new LinkedHashMap<>(buttons);
        changed.put(name, button);
        return changed;
    }

    // ==================== Reading ====================

    @Test
    void aRecordIsReadAsOneValueInAMapInAListAndInsideAnotherRecord() throws IOException {
        MenuSettings settings = load("""
                layout: {rows: 6, title: Shop}
                buttons:
                  shop:
                    item: STONE
                    position: 4
                    permission: menu.shop
                    click-actions:
                      - kind: COMMAND
                        argument: shop open
                rewards:
                  - {item: DIAMOND, chance: 1}
                sounds: {volume: 1, open: bell}
                """);

        assertThat(settings.layout).isEqualTo(new Layout(6, "Shop"));
        assertThat(settings.buttons).containsExactly(Map.entry("shop",
                new Button("STONE", 4, "menu.shop", List.of(new Action(Kind.COMMAND, "shop open")))));
        assertThat(settings.rewards).containsExactly(new Reward("DIAMOND", 1.0));
        assertThat(settings.loadWarnings()).isEmpty();
        assertThat(log.messages()).isEmpty();
    }

    @Test
    void theDefaultsAreWrittenInComponentOrderWithoutAbsentNullableKeysAndReadBack() throws IOException {
        MenuSettings settings = new MenuSettings();
        settings.init(plugin);

        assertThat(text()).isEqualTo("""
                # Size and title of the menu.
                layout:
                  rows: 3
                  title: Menu
                buttons:
                  close:
                    item: BARRIER
                    position: 26
                    click-actions: []
                rewards:
                - item: DIAMOND
                  chance: 1.0
                sounds:
                  volume: 0.5
                  open: click
                """);
        MenuSettings again = load(text());
        assertThat(again.buttons).isEqualTo(settings.buttons);
        assertThat(again.layout).isEqualTo(settings.layout);
        assertThat(log.messages()).isEmpty();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "{position: 4, click-actions: []} | buttons.shop.item | String: no value (reason: this key is required)",
            "{item: ~, position: 4, click-actions: []} | buttons.shop.item | String: no value (reason: a value is required here)",
            "{item: STONE, position: 2.5, click-actions: []} | buttons.shop.position | int: found Double 2.5 (reason: Number is not exactly representable as java.lang.Integer)",
            "{item: STONE, position: 99999999999, click-actions: []} | buttons.shop.position | int: found Long 99999999999 (reason: Number is not exactly",
            "{item: [STONE], position: 4, click-actions: []} | buttons.shop.item | String: found a list [STONE] (reason: Expected scalar text)",
            "{item: STONE, position: 4, click-actions: [{kind: COMMAND, argument: a}, {kind: JUMP, argument: a}]} | buttons.shop.click-actions[1].kind | Kind: found text JUMP (reason: Unknown enum name JUMP; accepted values: COMMAND, MESSAGE)",
            "{item: STONE, position: 4, click-actions: [{kind: COMMAND, argument: /spawn}]} | buttons.shop.click-actions[0] | Action: found a map {kind=COMMAND, argument=/spawn} (reason: write the command without the leading slash)",
            "{item: STONE, position: 4, click-actions: [], since: 2026-01-01} | buttons.shop.since | Object: found Date",
            "STONE | buttons.shop | Button: found text STONE (reason: Expected the keys of a Button)"})
    void anEntryThatCannotBeReadIsLeftOutWholeNamingTheComponent(String shop, String key, String problem) throws IOException {
        String text = REST + "buttons:\n  shop: " + shop + "\n  mine: {item: IRON_PICKAXE, position: 1, click-actions: []}\n";
        MenuSettings settings = load(text);

        assertThat(settings.buttons).containsOnlyKeys("mine");
        assertThat(settings.loadWarnings()).filteredOn(line -> !line.contains("'buttons.shop.since': unknown key")).singleElement().asString()
                .startsWith("File 'menu.yml', key '" + key + "', declared as " + problem)
                .endsWith("; the whole entry 'buttons.shop' is left out (the file is not changed)");
        assertThat(log.messages()).allSatisfy(line -> assertThat(line).contains("ULTI-5024"));
        settings.save();
        assertThat(text()).isEqualTo(text);
    }

    @Test
    void aSettingThatIsItselfARecordFallsBackToItsDefaultWhole() throws IOException {
        String text = "layout: {rows: 5.5, title: Shop}\nbuttons: {}\nrewards: []\nsounds: {volume: 1, open: bell}\n";
        MenuSettings settings = load(text);

        assertThat(settings.layout).as("never a mix of the file and the default").isEqualTo(new Layout(3, "Menu"));
        assertThat(settings.loadWarnings()).singleElement().asString().startsWith("File 'menu.yml', key 'layout.rows', declared as int: found Double 5.5")
                .endsWith("; using the declared default (the file is not changed)");
        assertThatThrownBy(() -> settings.saveOperatorChange("layout")).isInstanceOf(ConfigWriteRefusedException.class)
                .hasMessageContaining("the value of 'layout' in the file is invalid");
        assertThat(text()).isEqualTo(text);
    }

    // ==================== Unknown keys and write order ====================

    @Test
    void anUnknownKeyIsNamedAndKeptWithItsCommentAndPlaceWhenTheRecordIsSaved() throws IOException {
        MenuSettings settings = load(REST + """
                buttons:
                  # The shop.
                  shop:
                    position: 4 # bottom row
                    # Written by the owner.
                    permision: menu.shop
                    item: STONE
                    click-actions: []
                """);
        assertThat(settings.loadWarnings()).containsExactly(
                "File 'menu.yml', key 'buttons.shop.permision': unknown key; it is not used, and the file is not changed");

        settings.buttons = with(settings.buttons, "shop", new Button("GOLD_INGOT", 5, "menu.vip", List.of()));
        settings.save();

        assertThat(text()).isEqualTo(REST + """
                buttons:
                  # The shop.
                  shop:
                    position: 5 # bottom row
                    # Written by the owner.
                    permision: menu.shop
                    item: GOLD_INGOT
                    click-actions: []
                    permission: menu.vip
                """);
        settings.reload();
        assertThat(settings.loadWarnings()).as("a reload names it again").hasSize(1);
        assertThat(settings.buttons.get("shop").permission()).isEqualTo("menu.vip");
    }

    @Test
    void unknownKeysAreNamedTenAtMost() throws IOException {
        StringBuilder text = new StringBuilder(REST).append("buttons:\n");
        for (int index = 0; index < 13; index++) {
            text.append("  b").append(index).append(": {item: STONE, position: 1, click-actions: [], note: x}\n");
        }
        MenuSettings settings = load(text.toString());
        assertThat(log.messages()).hasSize(11).last().asString().contains("3 more unknown keys");
        assertThat(settings.buttons).hasSize(13);
    }

    @Test
    void aNullableComponentThatBecomesNullLosesItsKeyAndAnExplicitNullStays() throws IOException {
        MenuSettings settings = load(REST + "buttons:\n  a: {item: A, position: 1, permission: x, click-actions: []}\n"
                + "  b: {item: B, position: 2, permission: ~, click-actions: []}\n");
        assertThat(settings.buttons.get("b").permission()).isNull();

        settings.buttons = with(with(settings.buttons, "a", new Button("A", 1, null, List.of())), "b", new Button("B", 3, null, List.of()));
        settings.save();
        assertThat(text()).isEqualTo(REST + "buttons:\n  a: {item: A, position: 1, click-actions: []}\n"
                + "  b: {item: B, position: 3, permission: ~, click-actions: []}\n");
    }

    @Test
    void aNullInARequiredComponentIsNeverWritten() throws IOException {
        MenuSettings settings = load(REST + SHOP);
        settings.buttons = with(settings.buttons, "shop", new Button(null, 4, null, List.of()));
        assertThatThrownBy(settings::save).isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("'buttons.shop.item'").hasMessageContaining("the component is null but not @Nullable");

        settings.buttons = with(settings.buttons, "shop", new Button("STONE", 4, null, java.util.Arrays.asList((Action) null)));
        assertThatThrownBy(settings::save).isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("'buttons.shop.click-actions.0'").hasMessageContaining("a list inside a record cannot hold null");
        assertThat(text()).isEqualTo(REST + SHOP);
    }

    @Test
    void unknownKeysOfListElementsStayWithTheirOwnElement() throws IOException {
        String head = "layout: {rows: 3, title: Menu}\nsounds: {volume: 0.5, open: click}\nbuttons: {}\n";
        MenuSettings settings = load(head + """
                rewards:
                  - {item: A, chance: 1.0, note: a}
                  - {item: B, chance: 2.0, note: b}
                  - {item: C, chance: 3.0}
                """);
        Reward a = settings.rewards.get(0);
        Reward b = settings.rewards.get(1);

        settings.rewards = List.of(a, new Reward("B", 2.5), settings.rewards.get(2));
        settings.save();
        assertThat(text()).as("changed in place").contains("{item: B, chance: 2.5, note: b}", "{item: A, chance: 1.0, note: a}");

        settings.rewards = List.of(new Reward("NEW", 9), new Reward("B", 2.5), a, new Reward("C", 3));
        settings.save();
        settings.reload();
        assertThat(settings.rewards).extracting(Reward::item).containsExactly("NEW", "B", "A", "C");
        assertThat(text()).containsSubsequence("item: NEW", "item: B", "note: b", "item: A", "note: a", "item: C")
                .containsOnlyOnce("note: a").containsOnlyOnce("note: b");
        assertThat(b.item()).isEqualTo("B");
    }

    // ==================== Constraints ====================

    @Test
    void aBrokenComponentConstraintRefusesTheLoadAndTheReloadNamingEveryEntry() throws IOException {
        String broken = REST + "buttons:\n  shop: {item: STONE, position: 54, click-actions: []}\n"
                + "  mine: {item: STONE, position: -1, click-actions: []}\n";
        assertThatThrownBy(() -> load(broken)).isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("refused to load: configuration file 'menu.yml'")
                .hasMessageContaining("key 'buttons.shop.position': value 54 is out of range [0.0, 53.0]; "
                        + "key 'buttons.mine.position': value -1 is out of range [0.0, 53.0]");
        assertThat(text()).isEqualTo(broken);

        MenuSettings settings = load(REST + SHOP);
        Files.writeString(file, broken);
        assertThatThrownBy(settings::reload).isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("did not reload").hasMessageContaining("'buttons.shop.position'");
        assertThat(settings.buttons.get("shop").position()).isEqualTo(4);

        assertThatThrownBy(() -> load("layout: {rows: 3, title: ''}\n")).isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("key 'layout.title': must not be empty");
    }

    @Test
    void useDefaultOnAComponentRunsTheWholeSettingOnItsDefault() throws IOException {
        String text = "layout: {rows: 3, title: Menu}\nbuttons: {}\nrewards: []\nsounds: {volume: 80, open: bell}\n";
        MenuSettings settings = load(text);

        assertThat(settings.sounds).isEqualTo(new MenuSettings.Sounds(0.5, "click"));
        assertThat(settings.loadWarnings()).singleElement().asString()
                .startsWith("File 'menu.yml', key 'sounds': key 'sounds.volume': value 80.0 is out of range [0.0, 1.0]; using the declared default")
                .endsWith("in memory (the file is not changed)");
        assertThatThrownBy(() -> settings.saveOperatorChange("sounds")).isInstanceOf(ConfigWriteRefusedException.class);
        settings.sounds = new MenuSettings.Sounds(0.1, "x");
        settings.save();
        assertThat(text()).isEqualTo(text);

        settings.updateProperties(JsonParser.parseString("{\"sounds.volume\":0.8}").getAsJsonObject());
        assertThat(settings.sounds).as("the panel corrected the file's own value").isEqualTo(new MenuSettings.Sounds(0.8, "bell"));
        settings.saveOperatorChange("sounds");
    }

    @Test
    void aConstraintIsReportedAtTheElementsPlaceInTheFile() throws IOException {
        Files.writeString(directory.resolve("limits.yml"), "limits: [{max: 2.5}, {max: 3}, {max: 70}]\nunique: [{max: x}, {max: 80}]\n");
        assertThatThrownBy(() -> new Limits().init(plugin)).isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("key 'limits.2.max': value 70 is out of range")
                .hasMessageContaining("key 'unique.1.max': value 80 is out of range");
        assertThat(log.messages()).extracting(Object::toString).anyMatch(line -> line.contains("key 'limits[0].max'"))
                .anyMatch(line -> line.contains("the whole entry 'limits[0]' is left out"));
    }

    @Test
    void theDeclaredDefaultIsCheckedLikeAValueOfTheFile() {
        MenuSettings settings = new MenuSettings();
        settings.layout = new Layout(9, "Menu");
        assertThatThrownBy(() -> settings.init(plugin)).isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("key 'layout.rows': value 9 is out of range");
        assertThat(file).doesNotExist();
    }

    @Test
    void aSecretComponentIsNeverShown() throws IOException {
        Files.writeString(directory.resolve("limits.yml"), "servers: {a: {token: HUNTER2, port: 1}, b: {token: [HUNTER3], port: 1}}\n");
        assertThatThrownBy(() -> new Limits().init(plugin)).isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("key 'servers.a.token': value <redacted> does not match")
                .hasMessageNotContaining("HUNTER");
        assertThat(log.messages()).extracting(Object::toString).noneMatch(line -> line.contains("HUNTER"))
                .anyMatch(line -> line.contains("key 'servers.b.token'"));
    }

    /** The component's Java name counts as well as its key, as for a setting. */
    @Test
    void aComponentWithASecretNameUnderAnotherKeyIsNeverShown() throws IOException {
        Path secrets = directory.resolve("secrets.yml");
        String valid = "logins: {a: {pw: ok, extra: {}}}\nfallback: {pw: ok}\n";
        Files.writeString(secrets, valid);
        Secrets settings = new Secrets();
        settings.init(plugin);
        List<String> shown = new java.util.ArrayList<>();

        for (String broken : List.of("logins: {a: {pw: HUNTER1, extra: {}}}\n", "logins: {a: {pw: [HUNTER2], extra: {}}}\n",
                "logins: {a: {pw: hunter, extra: {}}}\n", "logins: {a: HUNTER3}\n", "logins: {a: {pw: ok, extra: {HUNTER4: [x]}}}\n",
                "fallback: {pw: HUNTER5}\n", "fallback: {pw: [HUNTER6]}\n")) {
            Files.writeString(secrets, broken);
            try {
                settings.reload();
                assertThat(settings.loadWarnings()).as(broken).isNotEmpty();
                shown.addAll(settings.loadWarnings());
            } catch (ConfigurationException refused) { shown.add(refused.getMessage()); }
        }
        Files.writeString(secrets, valid);
        settings.reload();
        for (String edit : List.of("{\"logins.a.pw\":\"HUNTER7\"}", "{\"logins.a.pw\":\"hunter\"}", "{\"logins.a.pw\":[\"HUNTER8\"]}")) {
            assertThatThrownBy(() -> settings.updateProperties(JsonParser.parseString(edit).getAsJsonObject())).as(edit)
                    .isInstanceOf(ConfigurationException.class).satisfies(refused -> shown.add(refused.getMessage()));
        }
        log.messages().forEach(line -> shown.add(line.toString()));

        assertThat(shown).noneMatch(line -> line.toLowerCase(java.util.Locale.ROOT).contains("hunter"))
                .anyMatch(line -> line.contains("key 'logins.a.pw': value <redacted> does not match"))
                .anyMatch(line -> line.contains("key 'logins.a.extra.<redacted>'"))
                .anyMatch(line -> line.contains("using the declared default <redacted>"));
    }

    // ==================== Reload merge, operator commands and the panel ====================

    @Test
    void aReloadNamesTheSamePlaceInAListAsTheStart() throws IOException {
        Path limits = directory.resolve("limits.yml");
        Files.writeString(limits, "limits: [{max: 1}]\n");
        Limits settings = new Limits();
        settings.init(plugin);
        Files.writeString(limits, "limits: [{max: 2.5}, {max: 3}, {max: 70}]\n");
        assertThatThrownBy(settings::reload).isInstanceOf(ConfigurationException.class).hasMessageContaining("key 'limits.2.max': value 70");
        assertThatThrownBy(() -> new Limits().init(plugin)).isInstanceOf(ConfigurationException.class).hasMessageContaining("key 'limits.2.max': value 70");
    }

    /** Every way to write a setting: a save, the whole setting, one map entry, a change that applies after the write and the panel. */
    @Test
    void noWriteDeletesARecordInsideAMapEntryThatCouldNotBeRead() throws IOException {
        Path pools = directory.resolve("pools.yml");
        String text = "pools:\n  daily:\n    - {item: A, chance: high}\n    - {item: B, chance: 1.0}\n  weekly: []\n"
                + "groups:\n  g:\n    bad: {item: A, chance: high}\n    ok: {item: B, chance: 1.0}\n";
        Files.writeString(pools, text);
        Pools settings = new Pools();
        settings.init(plugin);
        settings.pools = Map.of("daily", List.of(new Reward("C", 2)), "weekly", List.of(new Reward("W", 1)));
        settings.groups = Map.of("g", Map.of("ok", new Reward("B", 3)));

        for (org.assertj.core.api.ThrowableAssert.ThrowingCallable write : List.<org.assertj.core.api.ThrowableAssert.ThrowingCallable>of(
                () -> settings.saveOperatorChange("pools"), () -> settings.saveOperatorMapEntry("pools", "daily"),
                () -> settings.changeAndSave("pools", Map.of("daily", List.of(new Reward("D", 1)))),
                () -> settings.putOperatorEntry("pools", "daily", List.of(new Reward("D", 1))),
                () -> settings.removeOperatorEntry("pools", "daily"))) {
            assertThatThrownBy(write).isInstanceOf(ConfigWriteRefusedException.class)
                    .hasMessageContaining("'pools.daily.0' in the file could not be read when it was last loaded, and writing ");
        }
        assertThatThrownBy(() -> settings.saveOperatorMapEntry("groups", "g")).isInstanceOf(ConfigWriteRefusedException.class)
                .hasMessageContaining("'groups.g.bad' in the file could not be read when it was last loaded, and writing entry 'groups.g' would delete it");
        assertThat(Files.readString(pools)).isEqualTo(text);

        settings.saveOperatorMapEntry("pools", "weekly");
        settings.saveOperatorMapEntry("groups", "g", "ok");
        assertThat(Files.readString(pools)).contains("{item: A, chance: high}\n    - {item: B, chance: 1.0}", "item: W",
                "bad: {item: A, chance: high}\n    ok: {item: B, chance: 3.0}");
        settings.updateProperties(JsonParser.parseString("{\"groups.g.ok.chance\":4}").getAsJsonObject());
        settings.save();
        assertThat(Files.readString(pools)).contains("- {item: A, chance: high}", "bad: {item: A, chance: high}");

        settings.groups = Map.of("g", Map.of("bad", new Reward("A", 5), "ok", new Reward("B", 4)));
        settings.saveOperatorMapEntry("groups", "g", "bad");
        assertThat(Files.readString(pools)).as("an entry named itself is replaced").contains("bad: {item: A, chance: 5.0}");
    }

    @Test
    void aReloadMergesRecordsWholeByMapKeyAndNeverMixesTwoVersions() throws IOException {
        String text = REST + "buttons:\n  a: {item: A, position: 1, click-actions: []}\n  b: {item: B, position: 2, click-actions: []}\n";
        MenuSettings settings = load(text);
        settings.buttons = with(with(settings.buttons, "a", new Button("MINE", 1, null, List.of())), "b", new Button("MINE", 2, null, List.of()));
        Files.writeString(file, text.replace("position: 2", "position: 20"));
        settings.reload();

        assertThat(settings.buttons).containsEntry("a", new Button("MINE", 1, null, List.of()))
                .containsEntry("b", new Button("B", 20, null, List.of()));
        assertThat(log.messages()).singleElement().asString().contains("reload conflict at 'buttons.b'");
    }

    @Test
    void anOperatorWriteNeverDeletesAnEntryThatCouldNotBeRead() throws IOException {
        String text = REST + "buttons:\n  bad: {item: STONE}\n  shop: {item: STONE, position: 4, click-actions: []}\n";
        MenuSettings settings = load(text);
        settings.buttons = with(settings.buttons, "shop", new Button("STONE", 5, null, List.of()));

        assertThatThrownBy(() -> settings.saveOperatorChange("buttons")).isInstanceOf(ConfigWriteRefusedException.class)
                .hasMessageContaining("'buttons.bad' in the file could not be read when it was last loaded, and writing setting 'buttons' would delete it");
        assertThat(text()).isEqualTo(text);
        settings.saveOperatorMapEntry("buttons", "shop");
        assertThat(text()).isEqualTo(text.replace("position: 4", "position: 5"));
        settings.putOperatorEntry("buttons", "shop", new Button("STONE", 6, null, List.of()));
        assertThat(text()).isEqualTo(text.replace("position: 4", "position: 6"));
        assertThatThrownBy(() -> settings.putOperatorEntry("buttons", "shop", new Button("STONE", 54, null, List.of())))
                .hasMessageContaining("'buttons.shop.position': value 54 is out of range");
        assertThat(settings.buttons.get("shop").position()).isEqualTo(6);
        settings.removeOperatorEntry("buttons", "bad");
        assertThat(text()).doesNotContain("bad").contains("position: 6");

        Files.writeString(file, REST + SHOP);
        settings.reload();
        settings.buttons = with(settings.buttons, "shop", new Button("STONE", 7, null, List.of()));
        settings.saveOperatorChange("buttons");
        assertThat(text()).contains("position: 7");
    }

    @Test
    void aSaveNeverDeletesAnEntryThatCouldNotBeRead() throws IOException {
        String text = "layout: {rows: 3, title: Menu}\nsounds: {volume: 0.5, open: click}\n"
                + "buttons:\n  bad: {item: STONE}\n  shop: {item: STONE, position: 4, click-actions: []}\n"
                + "rewards:\n  - {item: A, chance: high}\n  - {item: B, chance: 1.0}\n";
        MenuSettings settings = load(text);
        settings.buttons = with(settings.buttons, "shop", new Button("STONE", 5, null, List.of()));
        settings.save();
        assertThat(text()).as("a map").isEqualTo(text.replace("position: 4", "position: 5"));

        settings.rewards = List.of(new Reward("B", 2.0));
        settings.save();
        assertThat(text()).as("a list").contains("{item: A, chance: high}");
    }

    @Test
    void aPanelEditOfOneComponentUsesTheSameRules() throws IOException {
        String text = REST + "buttons:\n  shop: {item: STONE, position: 4, note: mine, click-actions: []}\n";
        MenuSettings settings = load(text);

        settings.updateProperties(JsonParser.parseString("{\"buttons.shop.position\":7}").getAsJsonObject());
        assertThat(settings.buttons.get("shop").position()).isEqualTo(7);
        String edited = text.replace("position: 4", "position: 7");
        assertThat(text()).isEqualTo(edited);

        for (String refused : List.of("{\"buttons.shop.position\":2.5}", "{\"buttons.shop.position\":54}",
                "{\"buttons.shop.item\":null}", "{\"layout\":{\"rows\":2}}", "{\"rewards\":[{\"item\":\"A\"}]}")) {
            assertThatThrownBy(() -> settings.updateProperties(JsonParser.parseString(refused).getAsJsonObject())).as(refused)
                    .isInstanceOf(ConfigurationException.class);
            assertThat(text()).as(refused).isEqualTo(edited);
        }
        assertThat(settings.buttons.get("shop").position()).isEqualTo(7);
        assertThat(settings.layout).isEqualTo(new Layout(3, "Menu"));
    }

    // ==================== Declarations ====================

    @Test
    void aDeclarationTheFileFormatCannotHoldIsRefusedBeforeTheFileIsRead() {
        for (Map.Entry<AbstractConfigEntity, String> refused : Map.<AbstractConfigEntity, String>of(
                new TwoKeys(), "component 'b' of record Twice uses the key 'a' of another component",
                new DottedKey(), "component 'a' of record Dotted: the path of a component is one key, without a dot",
                new CommentedKey(), "component 'a' of record Commented: a comment on a component is not supported",
                new NullablePrimitive(), "component 'a' of record Primitive is @Nullable but a int cannot be null",
                new RecordKey(), "no config converter for " + Limit.class.getName(),
                new MissingType(), "no config converter for java.lang.Thread",
                new UselessConstraint(), "component 'a' of Useless: @Range on String - @Range checks numbers only").entrySet()) {
            assertThatThrownBy(() -> refused.getKey().init(plugin)).as(refused.getValue())
                    .isInstanceOf(ConfigurationException.class).hasMessageContaining(refused.getValue());
        }
        assertThat(directory).isEmptyDirectory();
    }

    @Test
    void aRecordThatHoldsItselfAndATypeArgumentIsRead() throws IOException {
        Files.writeString(directory.resolve("tree.yml"), "tree: {value: 1, children: [{value: 2, children: []}]}\n");
        Tree settings = new Tree();
        settings.init(plugin);
        assertThat(settings.tree).isEqualTo(new Node<>(1, List.of(new Node<>(2, List.of()))));

        Files.writeString(directory.resolve("tree.yml"), "tree: {value: 1, children: [{value: 2.5, children: []}]}\n");
        settings.reload();
        assertThat(settings.loadWarnings()).singleElement().asString().contains("key 'tree.children[0].value', declared as Integer: found Double 2.5");
    }

    /** A record with a converter keeps its own format, and its component constraints stay unchecked, as before 7.10.0. */
    @Test
    void anExistingConverterOrBukkitSerializationComesFirst() throws ConversionException {
        ConverterRegistry registry = new ConverterRegistry(ConverterRegistry.framework());
        registry.register(Limit.class, new ConfigConverter<Limit>() {
            @Override public Object toPlain(Limit value, ConversionContext ctx) { return value.max(); }
            @Override public Limit fromPlain(Object plain, ConversionContext ctx) { return new Limit((Integer) plain); }
        }, true);
        assertThat(registry.<Limit>fromPlain(99, Limit.class, "f.yml", List.of("a"))).isEqualTo(new Limit(99));
        assertThat(registry.toPlain(new Limit(99), Limit.class, "f.yml", List.of("a"))).isEqualTo(99);
        assertThat(registry.recordTypes(Limit.class)).isEmpty();
        assertThat(registry.recordTypes(Server.class)).containsExactly(Server.class);
        assertThat(registry.isRecord(Place.class)).as("Bukkit serialization").isFalse();
    }

    @Test
    void aNullableOfAnyPackageIsSeen() {
        assertThat(com.ultikits.ultitools.config.convert.builtin.RecordConverter.nullableFields(Nullables.class))
                .containsExactlyInAnyOrder("jetbrains", "jsr", "typeOnly", "array");
        assertThatCode(() -> new Limits().init(plugin)).doesNotThrowAnyException();
    }

    /** Compiled here, because the build refuses a direct use of JSpecify, which only Paper's API brings along. */
    @ParameterizedTest(name = "JSpecify on the class path: {0}")
    @ValueSource(booleans = {true, false})
    void aNullableOfJSpecifyIsSeen(boolean present) throws Exception {
        Path source = Files.writeString(directory.resolve("Marked.java"), """
                import org.jspecify.annotations.Nullable;
                record Marked(@Nullable String text, String @Nullable [] array, @Nullable String[] elements,
                              java.util.List<@Nullable String> inside, String required) { }
                """);
        assertThat(ToolProvider.getSystemJavaCompiler().run(null, null, null, "-proc:none", "-cp",
                System.getProperty("java.class.path"), "-d", directory.toString(), source.toString())).isZero();
        ClassLoader parent = present ? getClass().getClassLoader() : ClassLoader.getPlatformClassLoader();
        try (var loader = new URLClassLoader(new URL[] {directory.toUri().toURL()}, parent)) {
            Class<?> marked = loader.loadClass("Marked");
            assertThat(marked.getDeclaredField("text").getAnnotatedType().getAnnotations()).hasSize(present ? 1 : 0);
            assertThat(com.ultikits.ultitools.config.convert.builtin.RecordConverter.nullableFields(marked))
                    .containsExactlyInAnyOrder("text", "array");
        }
    }

    /** The administrator may replace a module's JAR before the restart, and the class must still unload with its loader. */
    @Test
    void whatIsNullableIsReadOnceAndGoesWithTheClassLoader() throws Exception {
        Path jar = directory.resolve("module.jar");
        String entry = Nullables.class.getName().replace('.', '/') + ".class";
        try (var output = new JarOutputStream(Files.newOutputStream(jar)); var bytes = getClass().getResourceAsStream("/" + entry)) {
            output.putNextEntry(new JarEntry(entry));
            output.write(bytes.readAllBytes());
        }
        WeakReference<Class<?>> unloaded = readTwiceAroundAReplacedJar(jar);
        for (int attempt = 0; attempt < 50 && unloaded.get() != null; attempt++) { System.gc(); Thread.sleep(20); }
        assertThat(unloaded.get()).isNull();
    }

    private WeakReference<Class<?>> readTwiceAroundAReplacedJar(Path jar) throws Exception {
        ClassLoader tests = getClass().getClassLoader();
        try (var loader = new URLClassLoader(new URL[] {jar.toUri().toURL()}, null) {
            @Override protected Class<?> findClass(String name) throws ClassNotFoundException {
                return name.equals(Nullables.class.getName()) ? super.findClass(name) : tests.loadClass(name);
            }
        }) {
            Class<?> record = loader.loadClass(Nullables.class.getName());
            assertThat(record).isNotEqualTo(Nullables.class);
            Set<String> read = com.ultikits.ultitools.config.convert.builtin.RecordConverter.nullableFields(record);
            Files.write(jar, new byte[5000]);
            assertThat(com.ultikits.ultitools.config.convert.builtin.RecordConverter.nullableFields(record)).isEqualTo(read).contains("jetbrains");
            return new WeakReference<>(record);
        }
    }

    /** Kept in the class file only and written on types only, as Eclipse's is. */
    static final class TypeOnly {
        @Target(ElementType.TYPE_USE) @interface Nullable { }
    }

    record Nullables(@TypeOnly.Nullable String typeOnly, String @TypeOnly.Nullable [] array, @TypeOnly.Nullable String[] elements,
                     @org.jetbrains.annotations.Nullable String jetbrains,
                     @javax.annotation.Nullable String jsr, String required, List<@TypeOnly.Nullable UUID> inside) { }

    record Limit(@Range(min = 0, max = 53) int max) { }

    record Place(String world) implements ConfigurationSerializable {
        @Override public Map<String, Object> serialize() { return Map.of("world", world); }
    }

    record Server(@Pattern(regex = "[a-z]+") String token, int port) { }

    static final class Limits extends AbstractConfigEntity {
        @ConfigEntry List<Limit> limits = List.of();
        @ConfigEntry Set<Limit> unique = Set.of();
        @ConfigEntry Map<String, Server> servers = Map.of();
        Limits() { super("limits.yml"); }
    }

    record Login(@ConfigEntry(path = "pw") @Pattern(regex = "[a-z]+") String password,
                 @ConfigEntry(path = "extra") Map<String, String> credentials) {
        Login {
            if ("hunter".equals(password)) { throw new IllegalArgumentException("weak password " + password); }
        }
    }

    record Fallback(@ConfigEntry(path = "pw") @Pattern(regex = "[a-z]+", onViolation = OnViolation.USE_DEFAULT) String password) { }

    static final class Secrets extends AbstractConfigEntity {
        @ConfigEntry Map<String, Login> logins = Map.of();
        @ConfigEntry Fallback fallback = new Fallback("hunterdefault");
        Secrets() { super("secrets.yml"); }
    }

    static final class Pools extends AbstractConfigEntity {
        @ConfigEntry Map<String, List<Reward>> pools = Map.of();
        @ConfigEntry Map<String, Map<String, Reward>> groups = Map.of();
        Pools() { super("pools.yml"); }
    }

    record Node<T>(T value, List<Node<T>> children) { }

    static final class Tree extends AbstractConfigEntity {
        @ConfigEntry Node<Integer> tree = new Node<>(0, List.of());
        Tree() { super("tree.yml"); }
    }

    record Twice(String a, @ConfigEntry(path = "a") String b) { }

    static final class TwoKeys extends AbstractConfigEntity {
        @ConfigEntry Map<String, Twice> value = Map.of();
        TwoKeys() { super("bad.yml"); }
    }

    record Dotted(@ConfigEntry(path = "x.y") String a) { }

    static final class DottedKey extends AbstractConfigEntity {
        @ConfigEntry Map<String, Dotted> value = Map.of();
        DottedKey() { super("bad.yml"); }
    }

    record Commented(@ConfigEntry(comment = "x") String a) { }

    static final class CommentedKey extends AbstractConfigEntity {
        @ConfigEntry Map<String, Commented> value = Map.of();
        CommentedKey() { super("bad.yml"); }
    }

    record Primitive(@org.jetbrains.annotations.Nullable int a) { }

    static final class NullablePrimitive extends AbstractConfigEntity {
        @ConfigEntry Map<String, Primitive> value = Map.of();
        NullablePrimitive() { super("bad.yml"); }
    }

    static final class RecordKey extends AbstractConfigEntity {
        @ConfigEntry Map<Limit, String> value = Map.of();
        RecordKey() { super("bad.yml"); }
    }

    record Threaded(Thread a) { }

    static final class MissingType extends AbstractConfigEntity {
        @ConfigEntry Map<String, Threaded> value = Map.of();
        MissingType() { super("bad.yml"); }
    }

    record Useless(@Range(min = 0, onViolation = OnViolation.USE_DEFAULT) String a) { }

    static final class UselessConstraint extends AbstractConfigEntity {
        @ConfigEntry Map<String, Useless> value = Map.of();
        UselessConstraint() { super("bad.yml"); }
    }
}
