package com.ultikits.ultitools.config.convert.builtin;

import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.bukkit.Art;
import org.bukkit.Fluid;
import org.bukkit.GameEvent;
import org.bukkit.JukeboxSong;
import org.bukkit.Keyed;
import org.bukkit.MusicInstrument;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.Sound;
import org.bukkit.attribute.Attribute;
import org.bukkit.block.Biome;
import org.bukkit.block.banner.PatternType;
import org.bukkit.damage.DamageType;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Cat;
import org.bukkit.entity.Chicken;
import org.bukkit.entity.Cow;
import org.bukkit.entity.Frog;
import org.bukkit.entity.Pig;
import org.bukkit.entity.Villager;
import org.bukkit.entity.Wolf;
import org.bukkit.generator.structure.Structure;
import org.bukkit.generator.structure.StructureType;
import org.bukkit.inventory.meta.trim.TrimMaterial;
import org.bukkit.inventory.meta.trim.TrimPattern;
import org.bukkit.potion.PotionEffectType;
import org.jetbrains.annotations.ApiStatus;
import com.ultikits.ultitools.config.convert.ConfigConverter;
import com.ultikits.ultitools.config.convert.ConversionContext;
import com.ultikits.ultitools.config.convert.ConversionException;
import com.ultikits.ultitools.config.convert.ConverterRegistry.Context;

/**
 * Converts a value of one server registry to its namespaced key and back. The registry is looked up at each
 * conversion, never when this class loads, so no registry value outlives a conversion here.
 *
 * @param <T> the registry's value type
 */
@ApiStatus.Internal
public final class RegistryConverter<T extends Keyed> implements ConfigConverter<T> {
    private static final Map<Class<?>, ConfigConverter<?>> CONVERTERS = new LinkedHashMap<>();

    static {
        add(Sound.class, RegistryKey.SOUND_EVENT);
        add(PotionEffectType.class, RegistryKey.MOB_EFFECT);
        add(Enchantment.class, RegistryKey.ENCHANTMENT);
        add(Attribute.class, RegistryKey.ATTRIBUTE);
        add(Biome.class, RegistryKey.BIOME);
        add(DamageType.class, RegistryKey.DAMAGE_TYPE);
        add(Structure.class, RegistryKey.STRUCTURE);
        add(StructureType.class, RegistryKey.STRUCTURE_TYPE);
        add(GameEvent.class, RegistryKey.GAME_EVENT);
        add(Fluid.class, RegistryKey.FLUID);
        add(Art.class, RegistryKey.PAINTING_VARIANT);
        add(MusicInstrument.class, RegistryKey.INSTRUMENT);
        add(JukeboxSong.class, RegistryKey.JUKEBOX_SONG);
        add(PatternType.class, RegistryKey.BANNER_PATTERN);
        add(TrimMaterial.class, RegistryKey.TRIM_MATERIAL);
        add(TrimPattern.class, RegistryKey.TRIM_PATTERN);
        add(Villager.Profession.class, RegistryKey.VILLAGER_PROFESSION);
        add(Villager.Type.class, RegistryKey.VILLAGER_TYPE);
        add(Cat.Type.class, RegistryKey.CAT_VARIANT);
        add(Chicken.Variant.class, RegistryKey.CHICKEN_VARIANT);
        add(Cow.Variant.class, RegistryKey.COW_VARIANT);
        add(Frog.Variant.class, RegistryKey.FROG_VARIANT);
        add(Pig.Variant.class, RegistryKey.PIG_VARIANT);
        add(Wolf.Variant.class, RegistryKey.WOLF_VARIANT);
    }

    private final RegistryKey<T> registryKey;

    private RegistryConverter(RegistryKey<T> registryKey) { this.registryKey = registryKey; }

    private static <T extends Keyed> void add(Class<T> type, RegistryKey<T> key) {
        CONVERTERS.put(type, new RegistryConverter<>(key));
    }

    /** @return the converter of every supported registry type; Bukkit types that are enums are not listed */
    public static Map<Class<?>, ConfigConverter<?>> all() { return Map.copyOf(CONVERTERS); }

    @Override
    public Object toPlain(T value, ConversionContext context) throws ConversionException {
        NamespacedKey key = registry().getKey(value);
        if (key == null) {
            throw ((Context) context).failure("The value is not registered in " + registryKey.key().asString(), null);
        }
        return key.toString();
    }

    @Override
    public T fromPlain(Object plain, ConversionContext context) throws ConversionException {
        Context ctx = (Context) context;
        if (!(plain instanceof String text)) { throw ctx.failure("Expected a namespaced key", null); }
        String name = text.strip().toLowerCase(Locale.ROOT);
        Registry<T> registry = registry();
        NamespacedKey key = NamespacedKey.fromString(name);
        T value = key == null ? null : registry.get(key);
        if (value == null) { value = byConstantName(registry, name); }
        if (value == null) {
            throw ctx.failure("No value '" + text + "' in the server registry " + registryKey.key().asString()
                    + "; expected a namespaced key", null);
        }
        return value;
    }

    private Registry<T> registry() { return RegistryAccess.registryAccess().getRegistry(registryKey); }

    /**
     * Files written for a text setting often hold the Bukkit constant name, such as {@code BLOCK_ANVIL_LAND}. It is
     * accepted when it is the current Minecraft key with dots replaced; a renamed constant such as {@code SLOW} is
     * unknown, and a name that fits several keys is not guessed.
     */
    private static <T extends Keyed> T byConstantName(Registry<T> registry, String name) {
        List<NamespacedKey> keys = registry.keyStream()
                .filter(key -> NamespacedKey.MINECRAFT.equals(key.getNamespace()) && key.getKey().replace('.', '_').equals(name))
                .limit(2).toList();
        return keys.size() == 1 ? registry.get(keys.getFirst()) : null;
    }
}
