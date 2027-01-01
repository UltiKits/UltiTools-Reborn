package com.ultikits.ultitools.abstracts;

import com.ultikits.ultitools.config.convert.ConversionException;
import com.ultikits.ultitools.config.convert.builtin.ConversionTypes;
import com.ultikits.ultitools.config.convert.builtin.TextConverter;
import com.ultikits.ultitools.config.document.ConfigDocument;
import java.lang.reflect.Field;
import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.List;
import org.jetbrains.annotations.ApiStatus;

/** Shares the entity's physical setting paths with the structured editor. */
@ApiStatus.Internal
public final class ConfigEntityPaths {
    private ConfigEntityPaths() {
    }

    /** Identifies the owner of a relative file path in a deferred write diagnostic. */
    public static String ownerLabel(AbstractConfigEntity entity) { return entity.configValidation().ownerLabel(); }

    /** Selects the key a conditional component should read from its host's own file. */
    public static String sourceName(AbstractConfigEntity entity, ConfigDocument document, String current) {
        var settings = entity.configSettings();
        for (Field field : settings.configEntryFields()) {
            if (current.equals(settings.fieldPath(field))) { return String.join(".", settings.readKeys(document, field)); }
        }
        return current;
    }

    /** Returns null if the setting is duplicated or its insertion point is ambiguous. */
    public static List<String> resolve(AbstractConfigEntity entity, ConfigDocument document, Field field) {
        ConfigEntitySettings settings = entity.configSettings();
        if (settings.heldTwice(document, field)) { return null; }
        return settings.writeKeys(document, field);
    }

    /** An explicit edit below a former scalar owns the scalar line and carries its value into the new section. */
    @ApiStatus.Internal
    public record Expansion(List<String> parent, List<String> child, List<String> destination) {
        public void set(ConfigDocument target, Object value) {
            Object held = target.get(parent);
            if (!child.equals(destination) && !(held instanceof java.util.Map)) {
                target.set(child, held);
            }
            target.set(destination, value);
        }
    }

    /** Resolve against the input once, so a batch of sibling edits expands a scalar only once. */
    public static Expansion expansion(AbstractConfigEntity entity, ConfigDocument read, String key, List<String> at) {
        if (!key.contains(".") || read.contains(at) && !key.startsWith(String.join(".", at) + ".")) { return null; }
        var settings = entity.configSettings();
        for (Field field : settings.configEntryFields()) {
            String current = settings.fieldPath(field);
            for (String old : ConfigRenames.previous(field)) {
                String prefix = old + ".";
                if (!key.startsWith(prefix) || !current.startsWith(prefix)) { continue; }
                var parent = ConfigRenames.source(read, field, current);
                if (parent != null && old.equals(String.join(".", parent)) && !(read.get(parent) instanceof List)) {
                    return new Expansion(parent, below(parent, current.substring(prefix.length())),
                            below(parent, key.substring(prefix.length())));
                }
            }
        }
        return null;
    }

    private static List<String> below(List<String> parent, String relative) {
        var path = new ArrayList<>(parent);
        path.addAll(List.of(relative.split("\\.")));
        return path;
    }

    /** Converts the file's scalar using the same owner and declared type as entity binding. */
    public static Object bindScalar(AbstractConfigEntity entity, Field field, Object raw) throws ConversionException {
        return entity.configSettings().read(field, raw).value();
    }

    /** Whether the converter this setting uses stores its value as one text, so that the panel can edit it as text. */
    public static boolean isText(AbstractConfigEntity entity, Field field) {
        ConfigEntitySettings settings = entity.configSettings();
        return settings.registry().resolve(settings.declaredType(field)) instanceof TextConverter;
    }

    /** The text a setting for which {@link #isText} holds is stored as once it is written, for the value the file holds. */
    public static String storedText(AbstractConfigEntity entity, Field field, Object raw) throws ConversionException {
        ConfigEntitySettings settings = entity.configSettings();
        return (String) settings.registry().toPlain(bindScalar(entity, field, raw), settings.declaredType(field),
                entity.configFilePath, settings.keys(field));
    }

    /** Whether this setting is a list whose items each fit {@link #isText}, so that the panel can edit it as a list of texts. */
    public static boolean isTextList(AbstractConfigEntity entity, Field field) {
        var registry = entity.configSettings().registry();
        return field.getType() == List.class && !registry.hasRegisteredConverter(List.class)
                && registry.resolve(itemType(entity, field)) instanceof TextConverter;
    }

    /** Converts one item of a list for which {@link #isTextList} holds. */
    public static Object bindItem(AbstractConfigEntity entity, Field field, Object raw) throws ConversionException {
        ConfigEntitySettings settings = entity.configSettings();
        return settings.registry().fromPlain(raw, itemType(entity, field), entity.configFilePath, settings.keys(field));
    }

    /** The text such an item is stored as once it is written, for the item the file holds. */
    public static String storedItem(AbstractConfigEntity entity, Field field, Object raw) throws ConversionException {
        ConfigEntitySettings settings = entity.configSettings();
        return (String) settings.registry().toPlain(bindItem(entity, field, raw), itemType(entity, field),
                entity.configFilePath, settings.keys(field));
    }

    private static Type itemType(AbstractConfigEntity entity, Field field) {
        return ConversionTypes.argument(entity.configSettings().declaredType(field), List.class, 0);
    }

    /** Whether the owner's converter writes this constant as its name, so that text naming a constant is what it reads. */
    public static boolean storesName(AbstractConfigEntity entity, Field field, Enum<?> constant) throws ConversionException {
        ConfigEntitySettings settings = entity.configSettings();
        return constant.name().equals(settings.registry().toPlain(constant, settings.declaredType(field),
                entity.configFilePath, settings.keys(field)));
    }

    /** Describes the actual YAML keys from the leaf up, without reading the values they hold. */
    public static String describeForms(List<List<String>> readings) {
        List<String> forms = new ArrayList<>();
        for (List<String> path : readings) {
            forms.add("'" + String.join(":' below '", path.reversed()) + ":'");
        }
        return String.join(" and ", forms);
    }

    /** Names duplicated settings, including non-editable ones that would prevent the whole file from loading. */
    public static List<String> duplicateSettings(AbstractConfigEntity entity, ConfigDocument document) {
        ConfigEntitySettings settings = entity.configSettings();
        List<String> duplicates = new ArrayList<>();
        for (Field field : settings.configEntryFields()) {
            String duplicate = settings.duplicateSetting(document, field);
            if (duplicate != null) {
                duplicates.add(duplicate);
            }
        }
        return duplicates;
    }
}
