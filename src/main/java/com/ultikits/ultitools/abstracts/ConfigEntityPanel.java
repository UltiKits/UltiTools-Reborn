package com.ultikits.ultitools.abstracts;

import java.lang.reflect.Field;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

import com.google.gson.JsonObject;
import com.google.gson.JsonElement;
import com.google.gson.JsonPrimitive;
import com.ultikits.ultitools.config.document.PlainData;
import com.ultikits.ultitools.config.convert.ConversionResult;
import com.ultikits.ultitools.config.convert.ConversionFailure;
import com.ultikits.ultitools.config.convert.ConversionException;
import com.ultikits.ultitools.annotations.ConfigEntry;
import com.ultikits.ultitools.annotations.config.Range;
import com.ultikits.ultitools.exceptions.ConfigurationException;
import com.ultikits.ultitools.exceptions.ErrorCode;
import com.ultikits.ultitools.utils.ReflectionUtil;


@SuppressWarnings("PMD.AvoidAccessibilityAlteration")
final class ConfigEntityPanel {
    private final AbstractConfigEntity entity;

    ConfigEntityPanel(AbstractConfigEntity entity) {
        this.entity = entity;
    }

    /**
     * Applies every {@code jsonObject} field this class declares via {@code @ConfigEntry} to
     * this instance, then validates the resulting state via {@link AbstractConfigEntity#validateFields()}. Never
     * itself persists or restores anything - callers decide what happens next. {@code
     * touchedFieldsOut}/{@code previousValuesOut} are populated even when {@link
     * AbstractConfigEntity#validateFields()} throws, so a caller can still restore exactly what this call touched.
     *
     * @param jsonObject        the JSON object containing the candidate new properties
     * @param touchedFieldsOut  populated, in application order, with every field this call applied
     * @param previousValuesOut populated in the same order with each field's pre-call value
     * @throws ConfigurationException with {@link com.ultikits.ultitools.exceptions.ErrorCode#CONFIG_VALIDATION_FAILED}
     *                                 if the post-update field state violates a constraint. A refusal of panel paths
     *                                 names each path through the display rule of {@link ConfigEntityValidation#describeKey} - never a key
     *                                 below a secret-shaped one, never a value - because the message is logged and
     *                                 returned to the panel (#673, case 54)
     */
    @SuppressWarnings("PMD.NPathComplexity") // Resolve every panel owner and validate every candidate before publishing any field.
    Map<Field, List<List<String>>> applyAndValidate(JsonObject jsonObject, List<Field> touchedFieldsOut, List<Object> previousValuesOut) {
        if (entity.lastLoadUnparseable) {
            ErrorCode code = ErrorCode.CONFIG_EDIT_REQUIRES_RELOAD;
            throw new ConfigurationException(code, ConfigEntityValidation.configDiagnostic(code, "Protected configuration file '"
                    + entity.configFilePath + (entity.initializationWriteFailed
                            ? "': it could not be written when it was last loaded"
                            : "': its last load was unreadable or unparseable")));
        }
        if (checksAgainstStaleValues()) {
            ErrorCode code = ErrorCode.CONFIG_EDIT_REQUIRES_RELOAD;
            throw new ConfigurationException(code, ConfigEntityValidation.configDiagnostic(code, "Edit refused for file '"
                    + entity.configFilePath + "': the file changed since it was last read; reload it first"));
        }
        Map<Field, Object> proposed = new LinkedHashMap<>();
        Map<Field, List<List<String>>> leaves = new LinkedHashMap<>();
        entity.compositeReads.clear();
        entity.compositeWrites.clear();
        Set<Field> whole = new LinkedHashSet<>();
        List<String> refused = new ArrayList<>();
        JsonObject displayed = entity.toJsonObject();
        for (Map.Entry<String, JsonElement> edit : jsonObject.entrySet()) {
            String path = edit.getKey();
            Object raw = jsonToPlain(edit.getValue());
            if (displayed.has(path) && PlainData.plainEquals(jsonToPlain(displayed.get(path)), raw)) { continue; }
            Field owner = panelOwner(path);
            if (owner == null) { refused.add(describeUndeclared(path) + ": no declared entry"); continue; }
            if (path.equals(entity.configSettings().fieldPath(owner))) {
                proposed.put(owner, raw); leaves.remove(owner); whole.add(owner); continue;
            }
            Object source = entity.document == null ? null : entity.document.get(entity.configSettings().keysIn(entity.document, owner));
            AbstractConfigEntity.RawEntry lastRead = entity.acknowledgedRaw.get(owner);
            List<List<String>> matches = new ArrayList<>();
            String rest = path.substring(entity.configSettings().fieldPath(owner).length() + 1);
            matchMapPaths(source, rest, new ArrayList<>(), matches);
            if (matches.size() != 1) {
                refused.add(entity.configValidation().describeKey(owner, ConfigEntitySettings.dottedKeys(rest)) + ": "
                        + (matches.isEmpty() ? "not found" : "ambiguous " + describeReadings(owner, matches)));
                continue;
            }
            List<String> match = matches.get(0);
            int depth = ConfigEntitySettings.splitDepth(entity.configSettings().declaredType(owner), match);
            if (depth < match.size()) {
                // An edit inside a value that is one value (a serializable, a list): the unit edited is that whole value, as
                // the panel shows it with this field changed, so a module's unsaved change of the same value is not mixed
                // in (17-65 review round 2 R2-01).
                List<String> unit = new ArrayList<>(match.subList(0, depth));
                List<String> inside = match.subList(depth, match.size());
                // The unit is built from the whole value as last read, and that value becomes a precondition checked on
                // the file at write time (route change, R3-01): an edit made on disk since is refused, never rebuilt over.
                boolean readHolds = lastRead != null && lastRead.present && (unit.isEmpty() || ConfigEntitySettings.mapContains(lastRead.value, unit));
                if (!readHolds) {
                    refused.add(entity.configValidation().describeKey(owner, match) + ": the file changed since it was read; reload first");
                    continue;
                }
                Object readUnit = unit.isEmpty() ? lastRead.value : ConfigEntitySettings.mapLeaf(lastRead.value, unit);
                entity.compositeReads.computeIfAbsent(owner, ignored -> new LinkedHashMap<>())
                        .putIfAbsent(unit, new AbstractConfigEntity.RawEntry(true, readUnit));
                // The edited field takes the number type the module's own value holds there (a whole number sent for a
                // Vector coordinate becomes 7.0), so the value written is one the module reads back (#609).
                Object edited = ConfigEntitySettings.isSerializedMap(readUnit) ? ConfigEntitySettings.widenLike(raw, ConfigEntitySettings.mapLeaf(ConfigEntitySettings.mapLeaf(entity.configSettings().plainValue(owner), unit), inside))
                        : raw;
                if (unit.isEmpty()) {
                    Object shown = whole.contains(owner) && proposed.containsKey(owner) ? proposed.get(owner) : readUnit;
                    proposed.put(owner, ConfigEntitySettings.patchedMap(shown, inside, edited)); leaves.remove(owner); whole.add(owner);
                    continue;
                }
                Object tree = proposed.containsKey(owner) ? proposed.get(owner) : entity.configSettings().plainValue(owner);
                if (!(tree instanceof Map)) { refused.add(entity.configValidation().describeKey(owner, match) + ": not a map entry"); continue; }
                if (!ConfigEntitySettings.parentInMemory(tree, unit)) { refused.add(entity.configValidation().describeKey(owner, match) + ": not found in memory"); continue; }
                List<List<String>> touched = leaves.get(owner);
                Object shown = whole.contains(owner) || touched != null && touched.contains(unit) ? ConfigEntitySettings.mapLeaf(tree, unit)
                        : readUnit;
                replaceMapLeaf(tree, unit, ConfigEntitySettings.patchedMap(shown, inside, edited));
                proposed.put(owner, tree);
                if (!whole.contains(owner) && (touched == null || !touched.contains(unit))) {
                    leaves.computeIfAbsent(owner, ignored -> new ArrayList<>()).add(unit);
                }
                continue;
            }
            Object tree = proposed.containsKey(owner) ? proposed.get(owner) : entity.configSettings().plainValue(owner);
            if (!(tree instanceof Map)) { refused.add(entity.configValidation().describeKey(owner, match) + ": not a map entry"); continue; }
            // A group the module removed in memory (unsaved) is not there to edit: refused, never a runtime error (R4-I3).
            if (!ConfigEntitySettings.parentInMemory(tree, match)) { refused.add(entity.configValidation().describeKey(owner, match) + ": not found in memory"); continue; }
            replaceMapLeaf(tree, match, raw);
            proposed.put(owner, tree);
            if (!whole.contains(owner)) { leaves.computeIfAbsent(owner, ignored -> new ArrayList<>()).add(match); }
        }
        for (Field owner : leaves.keySet()) {
            // The other entries of the file's invalid map stay, so an edit of one entry cannot make the setting valid.
            if (entity.invalidInFile.contains(owner)) { refused.add(entity.configValidation().invalidInFileReason(owner)); }
        }
        captureCompositeWrites(proposed);
        Map<Field, Object> converted = convertPanelCandidates(proposed, refused);
        if (!refused.isEmpty()) {
            ErrorCode code = ErrorCode.CONFIG_UPDATE_VALUES_REFUSED;
            throw new ConfigurationException(code, ConfigEntityValidation.configDiagnostic(code, "Edit refused for file '"
                    + entity.configFilePath + "': " + String.join("; ", refused)));
        }
        for (Map.Entry<Field, Object> entry : converted.entrySet()) {
            Field field = entry.getKey(); field.setAccessible(true);
            touchedFieldsOut.add(field); previousValuesOut.add(ReflectionUtil.getFieldValue(entity, field));
            ReflectionUtil.setFieldValue(entity, field, entry.getValue());
        }
        validateEdit(touchedFieldsOut);
        return leaves;
    }

    /** Whether the class's own check would compare an edit with values the file no longer holds. */
    boolean checksAgainstStaleValues() {
        return entity.configValidation().overridesCheck() && entity.isFileModifiedSinceSnapshot();
    }

    /** Validates the entity as an edit left it, wording a refusal for the one who proposed the values of {@code touched}. */
    void validateEdit(List<Field> touched) {
        boolean previousEdit = entity.validatingEdit;
        entity.validatingEdit = true;
        try {
            entity.validateFields();
            validateBindingRanges(touched);
            entity.editWarnings = entity.configValidation().check();
        } finally {
            entity.validatingEdit = previousEdit;
        }
    }

    /** Finds the longest declared setting prefix for a panel path, with an exact setting taking precedence. */
    private Field panelOwner(String path) {
        Field owner = null;
        for (Field field : entity.configSettings().configEntryFields()) {
            String entry = entity.configSettings().fieldPath(field);
            if (path.equals(entry)) { owner = field; break; }
            if (path.startsWith(entry + ".") && (owner == null || entry.length() > entity.configSettings().fieldPath(owner).length())) {
                owner = field;
            }
        }
        return owner;
    }

    /** Captures edited whole composites before conversion; the caller owns the monitor and publication order. */
    private void captureCompositeWrites(Map<Field, Object> proposed) {
        for (Map.Entry<Field, Map<List<String>, AbstractConfigEntity.RawEntry>> reads : entity.compositeReads.entrySet()) {
            Object proposal = proposed.get(reads.getKey());
            Map<List<String>, Object> wholes = new LinkedHashMap<>();
            for (List<String> unit : reads.getValue().keySet()) {
                // The whole value as last read with only the edited fields changed: what the file gets (R4-I2).
                wholes.put(unit, PlainData.copy(ConfigEntitySettings.mapLeaf(proposal, unit)));
            }
            entity.compositeWrites.put(reads.getKey(), wholes);
        }
    }

    /** Converts all proposals before any field is published; failures accumulate as redacted panel reasons. */
    private Map<Field, Object> convertPanelCandidates(Map<Field, Object> proposed, List<String> refused) {
        Map<Field, Object> converted = new LinkedHashMap<>();
        for (Map.Entry<Field, Object> proposal : proposed.entrySet()) {
            Field field = proposal.getKey();
            try {
                // Whole numbers inside a serialized composite are widened where the module's own value holds a
                // floating-point number there, for the conversion only (#609, R4-I1): Bukkit's Vector reads its
                // coordinates as Double without widening; the bytes the operator wrote are not changed by this.
                Object candidate = ConfigEntitySettings.widenLike(proposal.getValue(), entity.configSettings().plainValue(field), false);
                ConversionResult<Object> result = entity.configSettings().registry().fromPlainResult(candidate, entity.configSettings().declaredType(field),
                        entity.configFilePath, entity.configSettings().keys(field), field.getAnnotation(ConfigEntry.class));
                if (!result.failures().isEmpty()) {
                    for (ConversionFailure failure : result.failures()) {
                        refused.add(describeFailure(field, failure.path()) + ": invalid panel value for "
                                + ConfigEntityValidation.typeName(failure.declaredType()));
                    }
                } else {
                    converted.put(field, result.value());
                }
            } catch (ConversionException failure) {
                refused.add(describeFailure(field, failure.path()) + ": invalid panel value for "
                        + ConfigEntityValidation.typeName(failure.declaredType()));
            }
        }
        return converted;
    }

    /**
     * How a refusal names a panel path no declared setting owns: the rule of {@link ConfigEntityValidation#displayKeys} over its dotted
     * segments, so everything below the first secret-shaped segment is redacted (#673).
     */
    String describeUndeclared(String path) {
        return "'" + String.join(".", entity.configValidation().displayKeys(false, ConfigEntitySettings.dottedKeys(path))) + "'";
    }

    /** Every reading of an ambiguous panel path, as the real keys of {@code owner}'s map displayed by {@link ConfigEntityValidation#displayKeys}. */
    private List<List<String>> describeReadings(Field owner, List<List<String>> readings) {
        List<List<String>> shown = new ArrayList<>(readings.size());
        for (List<String> reading : readings) { shown.add(entity.configValidation().displayKeys(entity.configValidation().secretSetting(owner), reading)); }
        return shown;
    }

    /**
     * How a refusal names the path of a conversion failure of {@code field}: through {@link ConfigEntityValidation#describeKey} with the keys
     * below the setting's declared keys; a path that does not start with them is displayed whole by the same rule.
     */
    String describeFailure(Field field, List<String> path) {
        List<String> declared = entity.configSettings().keys(field);
        if (path.size() >= declared.size() && path.subList(0, declared.size()).equals(declared)) {
            return entity.configValidation().describeKey(field, path.subList(declared.size(), path.size()));
        }
        return "'" + String.join(".", entity.configValidation().displayKeys(entity.configValidation().secretSetting(field), path)) + "'";
    }

    private static void matchMapPaths(Object node, String remaining, List<String> prefix, List<List<String>> matches) {
        if (!(node instanceof Map)) { return; }
        for (Map.Entry<?, ?> entry : ((Map<?, ?>) node).entrySet()) {
            String key = String.valueOf(entry.getKey());
            List<String> path = new ArrayList<>(prefix); path.add(key);
            if (remaining.equals(key)) { matches.add(path); }
            else if (remaining.startsWith(key + ".")) {
                matchMapPaths(entry.getValue(), remaining.substring(key.length() + 1), path, matches);
            }
        }
    }

    @SuppressWarnings("unchecked") // Plain-data maps have String keys, enforced by the converter boundary.
    private static void replaceMapLeaf(Object tree, List<String> path, Object value) {
        Map<String, Object> parent = (Map<String, Object>) tree;
        for (int i = 0; i < path.size() - 1; i++) { parent = (Map<String, Object>) parent.get(path.get(i)); }
        parent.put(path.get(path.size() - 1), PlainData.copy(value));
    }

    // Recursive JSON shape dispatch preserves exact integral overflow before typed conversion.
    @SuppressWarnings("PMD.NPathComplexity")
    private static Object jsonToPlain(JsonElement element) {
        if (element.isJsonNull()) { return null; }
        if (element.isJsonObject()) {
            Map<String, Object> result = new LinkedHashMap<>();
            for (Map.Entry<String, JsonElement> entry : element.getAsJsonObject().entrySet()) {
                result.put(entry.getKey(), jsonToPlain(entry.getValue()));
            }
            return result;
        }
        if (element.isJsonArray()) {
            List<Object> result = new ArrayList<>();
            for (JsonElement child : element.getAsJsonArray()) { result.add(jsonToPlain(child)); }
            return result;
        }
        JsonPrimitive primitive = element.getAsJsonPrimitive();
        if (primitive.isBoolean()) { return primitive.getAsBoolean(); }
        if (primitive.isString()) { return primitive.getAsString(); }
        try {
            java.math.BigInteger integer = primitive.getAsBigDecimal().toBigIntegerExact();
            try { return integer.longValueExact(); }
            catch (ArithmeticException overflow) { return integer; }
        } catch (ArithmeticException fractional) { return primitive.getAsDouble(); }
    }

    /**
     * Refuses a panel write that sets a key bound by a config binding (#531) outside that binding's
     * range, in the same shape as a {@code @Range} violation. Only the fields this write touched are
     * checked: a bound field left as it was may hold a value a refused reload kept out of use, and
     * editing another key must not fail because of it.
     *
     * @param touchedFields the fields this write applied
     * @throws ConfigurationException with {@link com.ultikits.ultitools.exceptions.ErrorCode#CONFIG_VALIDATION_FAILED}
     *                                 naming each bound key, its value and its range
     */
    private void validateBindingRanges(List<Field> touchedFields) {
        if (entity.bindingRanges.isEmpty()) {
            return;
        }
        List<String> violations = new ArrayList<>();
        for (Field field : touchedFields) {
            ConfigEntry annotation = field.getAnnotation(ConfigEntry.class);
            String path = annotation.path().isEmpty() ? field.getName() : annotation.path();
            Map<String, Predicate<Long>> ranges = entity.bindingRanges.get(path);
            if (ranges == null) {
                continue;
            }
            Object value = ReflectionUtil.getFieldValue(entity, field);
            Long seconds = value instanceof Number ? ((Number) value).longValue() : null;
            for (Map.Entry<String, Predicate<Long>> range : ranges.entrySet()) {
                if (!range.getValue().test(seconds)) {
                    violations.add(String.format("key '%s' value %s is out of its binding's range: %s",
                            path, entity.configValidation().secretSetting(field) ? "<redacted>" : value, range.getKey()));
                }
            }
        }
        if (!violations.isEmpty()) {
            throw entity.configValidation().editValidationFailed(violations);
        }
    }
}
