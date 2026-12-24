package com.ultikits.ultitools.abstracts;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import com.ultikits.testfixtures.externalconfig.ProbeRegistrySettings;
import com.ultikits.ultitools.annotations.ConfigEntry;
import com.ultikits.ultitools.utils.MockBukkitHelper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.BlockFace;
import org.bukkit.potion.PotionEffectType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockito.Mockito;

/** Registry values and enum names an operator writes, bound through a module's configuration (#1858). */
class RegistryValueConfigTest {
    @TempDir Path directory;
    private UltiToolsPlugin module;
    private Path file;

    public static class MappedEffects extends AbstractConfigEntity {
        @ConfigEntry(path = "effects") public Map<String, PotionEffectType> effects = new LinkedHashMap<>(Map.of("one", PotionEffectType.SPEED));

        @ConfigEntry(path = "world") public World world;

        public MappedEffects() { super("effects.yml"); }
    }

    @BeforeEach
    void setUp() {
        MockBukkitHelper.ensureCleanState();
        MockBukkit.mock();
        module = Mockito.mock(UltiToolsPlugin.class);
        when(module.getPluginName()).thenReturn("RegistryModule");
        when(module.getResourceFolderPath()).thenReturn(directory.toString());
        ConfigFileStubs.stubConfigFolder(module, directory.toFile());
        file = directory.resolve("registry.yml");
    }

    @AfterEach
    void tearDown() { MockBukkitHelper.safeUnmock(); }

    @Test
    void defaultsAreWrittenAsNamespacedKeys() throws Exception {
        new ProbeRegistrySettings().init(module);
        assertThat(Files.readString(file)).contains("open: minecraft:block.chest.open", "- minecraft:speed", "face: NORTH");
    }

    @ParameterizedTest
    @ValueSource(strings = {"minecraft:block.anvil.land", "block.anvil.land", "' Minecraft:Block.Anvil.Land '", "BLOCK_ANVIL_LAND",
            "block_anvil_land"})
    void everyAcceptedSpellingBindsAndStaysAsWritten(String spelling) throws Exception {
        String text = "sound:\n  open: " + spelling + "\neffects:\n  - SLOWNESS\nface: ' south '\ncount: 1\n";
        Files.writeString(file, text);
        ProbeRegistrySettings settings = new ProbeRegistrySettings();
        try (ConfigWarningCapture capture = ConfigWarningCapture.install()) {
            settings.init(module);
            assertThat(capture.messages()).isEmpty();
        }
        assertThat(settings.open).isSameAs(Sound.BLOCK_ANVIL_LAND);
        assertThat(settings.effects).containsExactly(PotionEffectType.SLOWNESS);
        assertThat(settings.face).isEqualTo(BlockFace.SOUTH);

        settings.count = 2;
        settings.save();
        settings.reload();
        assertThat(Files.readString(file)).isEqualTo(text.replace("count: 1", "count: 2"));

        settings.open = Sound.BLOCK_CHEST_CLOSE;
        settings.face = BlockFace.EAST;
        settings.save();
        assertThat(Files.readString(file)).contains("minecraft:block.chest.close", "EAST").doesNotContain("south");
    }

    @Test
    void anUnsavedRegistryValueCanBeSavedWithChangeAndSave() throws Exception {
        ProbeRegistrySettings settings = new ProbeRegistrySettings();
        settings.init(module);

        settings.face = BlockFace.EAST;
        settings.changeAndSave("face", BlockFace.EAST);
        settings.open = Sound.BLOCK_CHEST_CLOSE;
        settings.changeAndSave("sound.open", Sound.BLOCK_CHEST_CLOSE);

        assertThat(Files.readString(file)).contains("face: EAST", "open: minecraft:block.chest.close");
        assertThat(settings.unsavedEntryPaths()).isEmpty();
    }

    @Test
    void anUnsavedMapEntryOrWorldAcceptsTheValueItAlreadyHolds() throws Exception {
        MappedEffects settings = new MappedEffects();
        settings.init(module);

        settings.effects.put("one", PotionEffectType.SLOWNESS);
        settings.putOperatorEntry("effects", "one", PotionEffectType.SLOWNESS);

        settings.world = MockBukkit.getMock().addSimpleWorld("arena");
        settings.changeAndSave("world", settings.world);

        assertThat(Files.readString(directory.resolve("effects.yml"))).contains("one: minecraft:slowness", "world: arena");
    }

    @Test
    void unknownNamesFallBackToTheDefaultWithAWarningThatNamesTheKey() throws Exception {
        String text = "sound:\n  open: block.anvil.lnad\neffects: [speed, sped]\nface: sout\ncount: 1\n";
        Files.writeString(file, text);
        ProbeRegistrySettings settings = new ProbeRegistrySettings();
        try (ConfigWarningCapture capture = ConfigWarningCapture.install()) {
            settings.init(module);
            assertThat(capture.messages()).satisfiesExactlyInAnyOrder(
                    line -> assertThat(line).contains("key 'sound.open'",
                            "No value 'block.anvil.lnad' in the server registry minecraft:sound_event; expected a namespaced key"),
                    line -> assertThat(line).contains("key 'effects[1]'", "No value 'sped' in the server registry minecraft:mob_effect"),
                    line -> assertThat(line).contains("key 'face'", "Unknown enum name sout; accepted values: NORTH, EAST, SOUTH"));
        }
        assertThat(settings.open).isSameAs(Sound.BLOCK_CHEST_OPEN);
        assertThat(settings.effects).containsExactly(PotionEffectType.SPEED);
        assertThat(settings.face).isEqualTo(BlockFace.NORTH);
        assertThat(Files.readString(file)).isEqualTo(text);
    }
}
