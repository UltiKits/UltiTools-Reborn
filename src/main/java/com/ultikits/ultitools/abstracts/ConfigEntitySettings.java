package com.ultikits.ultitools.abstracts;

import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Type;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Iterator;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.logging.Logger;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.common.reflect.TypeToken;
import com.ultikits.ultitools.config.ConfigOwner;
import com.ultikits.ultitools.config.document.ConfigDocument;
import com.ultikits.ultitools.config.document.PlainData;
import com.ultikits.ultitools.config.convert.ConverterRegistry;
import com.ultikits.ultitools.config.convert.ConversionResult;
import com.ultikits.ultitools.config.convert.ConversionFailure;
import com.ultikits.ultitools.config.convert.ConversionException;
import com.ultikits.ultitools.config.convert.builtin.TextConverter;
import com.ultikits.ultitools.annotations.ConfigEntry;
import com.ultikits.ultitools.exceptions.ErrorCode;
import com.ultikits.ultitools.utils.ReflectionUtil;


@SuppressWarnings("PMD.AvoidAccessibilityAlteration")
final class ConfigEntitySettings {
    private final AbstractConfigEntity entity;
    private final Function<ConfigOwner, ConverterRegistry> registryLookup;
    private final Logger logger;

    ConfigEntitySettings(AbstractConfigEntity entity, Function<ConfigOwner, ConverterRegistry> registryLookup, Logger logger) {
        this.entity = entity;
        this.registryLookup = registryLookup;
        this.logger = logger;
    }

    /**
     * Collects the paths, relative to a setting, at which {@code current} differs from {@code base}. Only a value
     * declared as a {@link Map} is compared key by key (an added or removed key is one path), following the declared
     * value type into nested maps; anything else - a list, a {@code ConfigurationSerializable} such as a Bukkit
     * {@code Location} or {@code Vector}, a typed map's value of a non-map type - is one value, written whole or not at
     * all, so a save never leaves on disk a value mixed from the module's and the operator's (save rule revision 1,
     * 17-65 review round 1 R65-01).
     */
    static void changedLeaves(Object base, Object current, Type declared, List<String> prefix, List<List<String>> out) {
        if (splitsByEntry(declared, base, current)) {
            Map<?, ?> before = (Map<?, ?>) base;
            Map<?, ?> after = (Map<?, ?>) current;
            Type valueType = mapValueType(declared);
            Set<Object> names = new LinkedHashSet<>(after.keySet()); names.addAll(before.keySet());
            for (Object name : names) {
                List<String> path = new ArrayList<>(prefix); path.add(String.valueOf(name));
                if (!before.containsKey(name) || !after.containsKey(name)) { out.add(path); }
                else { changedLeaves(before.get(name), after.get(name), valueType, path, out); }
            }
            return;
        }
        if (!PlainData.plainEquals(base, current)) { out.add(prefix); }
    }

    /** The declared value type of a map type ({@code Object} when it is raw). */
    static Type mapValueType(Type declared) {
        return TypeToken.of(declared).resolveType(Map.class.getTypeParameters()[1]).getType();
    }

    /**
     * How many of {@code keys}, from the start, address entries of declared maps: the keys after them would reach inside a
     * value that is one value (17-65 review round 2 R2-01).
     */
    static int splitDepth(Type declared, List<String> keys) {
        Type type = declared;
        int depth = 0;
        for (int i = 0; i < keys.size() && Map.class.isAssignableFrom(TypeToken.of(type).getRawType()); i++) {
            depth++;
            type = mapValueType(type);
        }
        return depth;
    }

    /**
     * Whether a value is compared entry by entry: it is declared as a {@link Map} and both plain forms are maps that are
     * not a serialized object (Bukkit's {@code ==} type key).
     */
    static boolean splitsByEntry(Type declared, Object base, Object current) {
        return base instanceof Map && current instanceof Map
                && Map.class.isAssignableFrom(TypeToken.of(declared).getRawType())
                && !((Map<?, ?>) base).containsKey("==") && !((Map<?, ?>) current).containsKey("==");
    }

    ConverterRegistry registry() { return registryLookup.apply(entity.configOwner); }

    String fieldPath(Field field) {
        String path = field.getAnnotation(ConfigEntry.class).path();
        return path.isEmpty() ? field.getName() : path;
    }

    List<String> readKeys(ConfigDocument doc, Field field) {
        List<String> source = ConfigRenames.source(doc, field, fieldPath(field));
        return source == null ? keys(field) : source;
    }

    /** A partial edit must stay in the mapping we read, including its unconvertible entries. */
    List<String> writeKeys(ConfigDocument doc, Field field) {
        List<String> source = ConfigRenames.source(doc, field, fieldPath(field));
        return source == null ? insertKeysIn(doc, field) : source;
    }

    String diagnosticPath(Field field) {
        return entity.loadingDocument == null ? fieldPath(field) : String.join(".", readKeys(entity.loadingDocument, field));
    }

    List<String> keys(Field field) { return Arrays.asList(fieldPath(field).split("\\.", -1)); }

    /**
     * Where {@code doc} holds {@code field}'s setting: its one reading ({@link ConfigDocument#readings(String)}) - the
     * nested keys, a flat dotted key such as {@code features.chat}, or a mix such as {@code a.b: {c: 1}} - or, when it
     * holds none, where an insert puts it ({@link #insertKeysIn}; the nested keys when that cannot be decided, for a
     * caller that only asks whether the setting is held). One key semantics for every reader and writer of a declared
     * setting (#612): a setting the operator wrote in flat form is read, saved and edited on that line, and never gets a
     * nested copy. A setting held in several forms is refused first ({@link #heldTwice}).
     */
    List<String> keysIn(ConfigDocument doc, Field field) {
        List<List<String>> readings = doc.readings(fieldPath(field));
        if (readings.size() == 1) { return readings.get(0); }
        List<String> insert = readings.isEmpty() ? insertKeysIn(doc, field) : null;
        return insert != null ? insert : keys(field);
    }

    /**
     * Where an insert puts {@code field}'s setting, which {@code doc} does not hold (#614, maintainer decision
     * 2026-10-06): below the longest prefix of its path the file holds as a section ({@link ConfigDocument#heldSections}),
     * the rest of the path as nested keys - so a section the operator wrote in flat dotted form ({@code a.b:}) gets the
     * setting in place, never a second, nested copy of the section. When the file holds that section in several forms, the
     * insert goes below the one form that holds another declared setting of the section (insert-location rule, revision
     * 0, plan 17-75); when none or more than one does, the framework cannot tell, and this returns {@code null}: the
     * insert is refused, naming the file and the setting ({@link #unplacedReason}). The nested keys of the whole path when
     * the file holds no prefix as a section.
     * <p>
     * <b>A sibling written as one dotted key below the section</b> (insert-location rule revision 1, gate-1 F4 of plan
     * 17-75, maintainer decision 2026-10-06). When a declared setting of the same section is held with the rest of its path
     * as one dotted key ({@code a:} / {@code b.c: 3}), it shares a longer prefix with the missing setting ({@code a.b.d})
     * than any section the file holds; the missing setting is then written in that sibling's form, beside it
     * ({@code b.d: 2}), never as a nested {@code b:} / {@code d:} - a second form of {@code a.b}, which Bukkit reads as
     * shadowing the first. When siblings sharing that prefix are written in different splits, it cannot be decided.
     *
     * @return the key path to insert at, or {@code null} when it cannot be decided
     */
    List<String> insertKeysIn(ConfigDocument doc, Field field) {
        return placement(doc, field).path;
    }

    /** Where {@link #insertKeysIn} puts a setting, and the dotted section it belongs to (named in a refusal). */
    private static final class Placement {
        private final List<String> path;
        private final String section;

        private Placement(List<String> path, String section) {
            this.path = path;
            this.section = section;
        }
    }

    @SuppressWarnings("PMD.NPathComplexity") // The mirrored form is decided first; the held section's rule follows unchanged.
    private Placement placement(ConfigDocument doc, Field field) {
        List<String> parts = keys(field);
        List<List<String>> sections = doc.heldSections(fieldPath(field));
        int held = sections.isEmpty() ? 0 : String.join(".", sections.get(0)).split("\\.", -1).length;
        // A sibling written as one dotted key below the held section shares a longer prefix than that section (F4).
        int longest = held;
        List<List<String>> mirrored = new ArrayList<>();
        for (Field other : configEntryFields()) {
            List<List<String>> readings = other.equals(field) ? Collections.<List<String>>emptyList()
                    : doc.readings(fieldPath(other));
            if (readings.size() != 1) { continue; }
            List<String> otherParts = keys(other);
            int common = 0;
            while (common < parts.size() - 1 && common < otherParts.size() && parts.get(common).equals(otherParts.get(common))) {
                common++;
            }
            List<String> location = common > longest || common == longest && common > held
                    ? mirroredPath(readings.get(0), common, parts) : null;
            if (location == null) { continue; }
            if (common > longest) { longest = common; mirrored.clear(); }
            if (!mirrored.contains(location)) { mirrored.add(location); }
        }
        if (longest > held) {
            return new Placement(mirrored.size() == 1 ? mirrored.get(0) : null, String.join(".", parts.subList(0, longest)));
        }
        if (sections.isEmpty()) { return new Placement(keys(field), String.join(".", parts)); }
        List<String> section = sections.size() == 1 ? sections.get(0) : sectionHoldingASibling(doc, field, sections);
        String name = String.join(".", sections.get(0));
        if (section == null) { return new Placement(null, name); }
        List<String> path = new ArrayList<>(section);
        path.addAll(parts.subList(held, parts.size()));
        return new Placement(path, name);
    }

    /**
     * The missing setting's path in a sibling's form: the sibling's reading cut at the {@code common} dotted segments both
     * paths share, when that cut falls inside one of its keys ({@code [a, b.c]} cut after {@code a.b} gives
     * {@code [a, b.d]} for {@code a.b.d}); {@code null} when the cut falls between keys (that prefix is a held section).
     */
    private static List<String> mirroredPath(List<String> reading, int common, List<String> parts) {
        int before = 0;
        for (int i = 0; i < reading.size(); i++) {
            String[] segments = reading.get(i).split("\\.", -1);
            if (common == before + segments.length) { return null; }
            if (common < before + segments.length) {
                List<String> path = new ArrayList<>(reading.subList(0, i));
                path.add(String.join(".", Arrays.asList(segments).subList(0, common - before)) + "."
                        + String.join(".", parts.subList(common, parts.size())));
                return path;
            }
            before += segments.length;
        }
        return null;
    }

    /** Of several forms of one section, the one form holding another declared setting of it; {@code null} for none or several. */
    private List<String> sectionHoldingASibling(ConfigDocument doc, Field field, List<List<String>> sections) {
        String prefix = String.join(".", sections.get(0)) + ".";
        List<String> found = null;
        for (List<String> section : sections) {
            boolean holds = false;
            for (Field other : configEntryFields()) {
                if (other.equals(field) || !fieldPath(other).startsWith(prefix)) { continue; }
                for (List<String> reading : doc.readings(fieldPath(other))) {
                    holds |= reading.size() > section.size() && reading.subList(0, section.size()).equals(section);
                }
            }
            if (holds && found != null) { return null; }
            if (holds) { found = section; }
        }
        return found;
    }

    /** Why {@code field}'s setting cannot be inserted ({@link #insertKeysIn} returned {@code null}): names, never values. */
    String unplacedReason(ConfigDocument doc, Field field) {
        return "the section '" + placement(doc, field).section + "' is written in several"
                + " forms (as a flat dotted key and as nested keys, or in several splits of its dots), and not exactly one"
                + " of them holds another setting of the section, so the framework cannot tell where to add it";
    }

    /** Whether {@code doc} holds {@code field}'s setting in more than one form (#612). */
    boolean heldTwice(ConfigDocument doc, Field field) {
        return duplicateSetting(doc, field) != null;
    }

    /** The setting and its actual key locations, or null when it is not duplicated. */
    String duplicateSetting(ConfigDocument doc, Field field) {
        for (String key : ConfigRenames.names(field, fieldPath(field))) {
            List<List<String>> readings = doc.readings(key);
            if (readings.size() > 1) { return "'" + key + "' (" + ConfigEntityPaths.describeForms(readings) + ")"; }
        }
        return null;
    }

    Type declaredType(Field field) {
        return TypeToken.of(entity.getClass()).resolveType(field.getGenericType()).getType();
    }

    Object plainValue(Field field) { return plainValue(field, false); }

    /**
     * The plain value of {@code field} as the module holds it, spelled like the file this entity last read or wrote: the
     * raw acknowledgement is passed as the file value, so a typed map key the file spells {@code '01'}, {@code 1.0} or
     * in upper case keeps that text (#673, case 52). Every save, operator write, panel edit, unsaved-entry check and
     * reload's in-memory side therefore names the operator's own key, which is the document's key identity.
     */
    Object plainValue(Field field, boolean writing) {
        AbstractConfigEntity.RawEntry read = entity.acknowledgedRaw.get(field);
        return plainValue(field, writing, read == null || !read.present ? null : read.value);
    }

    /**
     * @param fileValue the plain value the file holds at the setting, whose typed map keys name the text each key is
     *                  written under; {@code null} for canonical key text (a setting the file does not hold)
     */
    Object plainValue(Field field, boolean writing, Object fileValue) {
        field.setAccessible(true);
        try {
            ConversionResult<Object> result = registry().toPlainResult(ReflectionUtil.getFieldValue(entity, field),
                    declaredType(field), entity.configFilePath, keys(field), field.getAnnotation(ConfigEntry.class), fileValue);
            if (writing && !result.failures().isEmpty()) {
                List<String> locations = new ArrayList<>();
                for (ConversionFailure failure : result.failures()) {
                    List<String> path = failure.path();
                    List<String> relative = path.subList(keys(field).size(), path.size());
                    locations.add(entity.configValidation().secretPath(field, path) ? "<redacted>" : relative.toString());
                }
                logger.warning(ConfigEntityValidation.configDiagnostic(ErrorCode.CONFIG_NULL_ELEMENTS_OMITTED,
                        entity.configValidation().ownerLabel() + ": File '" + entity.configFilePath + "', key '" + fieldPath(field)
                                + "': omitted null collection/array elements at " + String.join(", ", locations)));
            }
            return PlainData.copy(result.value());
        } catch (ConversionException failure) {
            throw entity.configValidation().conversionDiagnostic(ErrorCode.CONFIG_VALUE_SERIALIZATION_FAILED,
                    "Could not serialize", field, failure);
        }
    }

    /**
     * Converts what the file or an edit holds for {@code field}. A setting stored as one text has no value to give for an
     * empty key, unless its type has one, so that fails like an unusable text unless the declared default is {@code null}.
     */
    ConversionResult<Object> read(Field field, Object plain) throws ConversionException {
        Type type = declaredType(field);
        if (plain == null && entity.declaredDefaults.get(field) != null && registry().resolve(type) instanceof TextConverter<?> text
                && text.whenEmpty() == null) {
            throw new ConversionException("write one, such as " + text.example(), entity.configFilePath, keys(field), type, null);
        }
        return registry().fromPlainResult(plain, type, entity.configFilePath, keys(field), field.getAnnotation(ConfigEntry.class));
    }

    Map<Field, Object> currentPlain(List<Field> fields) { return currentPlain(fields, false); }

    Map<Field, Object> currentPlain(List<Field> fields, boolean writing) {
        Map<Field, Object> plain = new LinkedHashMap<>();
        for (Field field : fields) { plain.put(field, plainValue(field, writing)); }
        return plain;
    }

    void captureDefaults() {
        if (!entity.defaultsCaptured) {
            // A setting without a default holds from the start what a key without a value holds.
            for (Field field : configEntryFields()) {
                Object empty = ReflectionUtil.getFieldValue(entity, field) == null ? registry().whenEmpty(declaredType(field)) : null;
                if (empty != null) { ReflectionUtil.setFieldValue(entity, field, empty); }
            }
            // Canonical key text: the defaults belong to no file.
            for (Field field : configEntryFields()) { entity.declaredDefaults.put(field, plainValue(field, false, null)); }
            for (Field field : configEntryFields()) {
                Object javaDefault = ReflectionUtil.getFieldValue(entity, field);
                entity.declaredDefaultLengths.put(field, ConfigEntityValidation.isEmptyContainer(javaDefault) ? 0 : entity.configValidation().getValueLength(javaDefault));
            }
            entity.defaultsCaptured = true;
        }
    }

    void acknowledgeRaw(ConfigDocument source, List<Field> fields) {
        for (Field field : fields) { entity.acknowledgedRaw.put(field, new AbstractConfigEntity.RawEntry(source, readKeys(source, field))); }
    }

    /**
     * Every {@code @ConfigEntry} field this class declares or inherits, in {@link
     * ReflectionUtil#getFields(Class)} order.
     *
     * @return the annotated fields, possibly empty
     */
    List<Field> configEntryFields() {
        List<Field> configFields = new ArrayList<>();
        for (Field field : ReflectionUtil.getFields(entity.getClass())) {
            if (field.isAnnotationPresent(ConfigEntry.class)) {
                configFields.add(field);
            }
        }
        return configFields;
    }

    static boolean orderedEquals(Object left, Object right) {
        if (left instanceof Map && right instanceof Map) {
            Map<?, ?> a = (Map<?, ?>) left; Map<?, ?> b = (Map<?, ?>) right;
            if (a.size() != b.size()) { return false; }
            Iterator<? extends Map.Entry<?, ?>> ai = a.entrySet().iterator();
            Iterator<? extends Map.Entry<?, ?>> bi = b.entrySet().iterator();
            while (ai.hasNext()) {
                Map.Entry<?, ?> x = ai.next(); Map.Entry<?, ?> y = bi.next();
                if (!x.getKey().equals(y.getKey()) || !orderedEquals(x.getValue(), y.getValue())) { return false; }
            }
            return true;
        }
        if (left instanceof List && right instanceof List) {
            List<?> a = (List<?>) left; List<?> b = (List<?>) right;
            if (a.size() != b.size()) { return false; }
            for (int i = 0; i < a.size(); i++) {
                if (!orderedEquals(a.get(i), b.get(i))) { return false; }
            }
            return true;
        }
        return PlainData.plainEquals(left, right);
    }

    /**
     * The dotted segments of a panel path whose real keys are not known, for display only: a whole key holding a dot is
     * split, which can only redact more, never less (no secret-shaped word contains a dot).
     */
    static List<String> dottedKeys(String path) { return Arrays.asList(path.split("\\.", -1)); }

    /** Whether the map holding the last key of {@code path} exists in {@code tree} (the module's value in memory). */
    static boolean parentInMemory(Object tree, List<String> path) {
        return (path.size() == 1 ? tree : mapLeaf(tree, path.subList(0, path.size() - 1))) instanceof Map;
    }

    /** Whether {@code value} is a serialized Bukkit value: a map carrying the {@code ==} type key. */
    static boolean isSerializedMap(Object value) {
        return value instanceof Map && ((Map<?, ?>) value).containsKey("==");
    }

    /**
     * {@code value} with each whole number inside a serialized Bukkit value ({@link #isSerializedMap}) widened to a
     * {@code Double} where {@code guide} - the module's own value, as plain data - holds a floating-point number at the
     * same place; everything else as it is. A whole number given directly ({@code guide} a floating-point number) is
     * widened too. Used for a panel edit's conversion and for the edited field it writes (#609, R4-I1).
     */
    static Object widenLike(Object value, Object guide) {
        return widenLike(value, guide, true);
    }

    static Object widenLike(Object value, Object guide, boolean inSerialized) {
        if (inSerialized && (guide instanceof Double || guide instanceof Float) && (value instanceof Integer
                || value instanceof Long || value instanceof Short || value instanceof Byte)) {
            return ((Number) value).doubleValue();
        }
        if (!(value instanceof Map) || !(guide instanceof Map)) { return value; }
        boolean serialized = isSerializedMap(value);
        Map<String, Object> result = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : ((Map<?, ?>) value).entrySet()) {
            Object nested = ((Map<?, ?>) guide).get(entry.getKey());
            result.put(String.valueOf(entry.getKey()), widenLike(entry.getValue(), nested, serialized));
        }
        return result;
    }

    static Object mapLeaf(Object tree, List<String> path) {
        Object value = tree;
        for (String key : path) {
            if (!(value instanceof Map)) { return null; }
            value = ((Map<?, ?>) value).get(key);
        }
        return value;
    }

    static boolean mapContains(Object tree, List<String> path) {
        Object value = tree;
        for (String key : path) {
            if (!(value instanceof Map) || !((Map<?, ?>) value).containsKey(key)) { return false; }
            value = ((Map<?, ?>) value).get(key);
        }
        return true;
    }

    /** A copy of {@code tree} without the entry at {@code path} (a copy of {@code tree} when it has none). */
    static Object withoutLeaf(Object tree, List<String> path) {
        if (!(tree instanceof Map)) { return PlainData.copy(tree); }
        Map<String, Object> copy = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : ((Map<?, ?>) tree).entrySet()) {
            copy.put(String.valueOf(entry.getKey()), PlainData.copy(entry.getValue()));
        }
        String key = path.get(0);
        if (path.size() == 1) { copy.remove(key); }
        else if (copy.containsKey(key)) { copy.put(key, withoutLeaf(copy.get(key), path.subList(1, path.size()))); }
        return copy;
    }

    static Object patchedMap(Object tree, List<String> path, Object value) {
        Map<String, Object> copy = new LinkedHashMap<>();
        if (tree instanceof Map) {
            for (Map.Entry<?, ?> entry : ((Map<?, ?>) tree).entrySet()) {
                copy.put(String.valueOf(entry.getKey()), entry.getValue());
            }
        }
        String key = path.get(0);
        copy.put(key, path.size() == 1 ? value : patchedMap(copy.get(key), path.subList(1, path.size()), value));
        return copy;
    }

    static void addLeaves(JsonObject result, String prefix, Map<?, ?> values, Gson gson) {
        for (Map.Entry<?, ?> entry : values.entrySet()) {
            String path = prefix.isEmpty() ? String.valueOf(entry.getKey()) : prefix + "." + entry.getKey();
            if (entry.getValue() instanceof Map) { addLeaves(result, path, (Map<?, ?>) entry.getValue(), gson); }
            else { result.add(path, gson.toJsonTree(entry.getValue())); }
        }
    }
}
