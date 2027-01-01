package com.ultikits.ultitools.abstracts;

import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Type;
import java.lang.reflect.ParameterizedType;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.logging.Level;
import java.util.logging.Logger;

import com.ultikits.ultitools.config.ConfigProblems;
import com.ultikits.ultitools.config.convert.ConversionException;
import com.ultikits.ultitools.config.convert.ConverterRegistry;
import com.ultikits.ultitools.config.convert.builtin.ConversionTypes;
import com.ultikits.ultitools.config.convert.builtin.RecordConverter;
import com.ultikits.ultitools.annotations.ConfigEntry;
import com.ultikits.ultitools.annotations.config.NotEmpty;
import com.ultikits.ultitools.annotations.config.OnViolation;
import com.ultikits.ultitools.annotations.config.Pattern;
import com.ultikits.ultitools.annotations.config.Range;
import com.ultikits.ultitools.annotations.config.Size;
import com.ultikits.ultitools.exceptions.ConfigurationException;
import com.ultikits.ultitools.exceptions.Diagnostic;
import com.ultikits.ultitools.exceptions.ErrorCode;
import com.ultikits.ultitools.utils.ReflectionUtil;
import com.ultikits.ultitools.utils.SecretNames;


@SuppressWarnings("PMD.AvoidAccessibilityAlteration")
final class ConfigEntityValidation {
    /** Representative classes of each kind a constraint checks, for "can a value of the declared type be one of them". */
    private static final List<Class<?>> NUMBER_KINDS = Arrays.asList(Integer.class, Long.class, Double.class, Float.class,
            Short.class, Byte.class, java.math.BigInteger.class, java.math.BigDecimal.class);

    private static final List<Class<?>> TEXT_KINDS = Arrays.asList(String.class, Character.class);

    private static final List<Class<?>> CONTAINER_KINDS = Arrays.asList(ArrayList.class, LinkedHashSet.class,
            LinkedHashMap.class, Object[].class);

    private final AbstractConfigEntity entity;
    private final Logger logger;

    ConfigEntityValidation(AbstractConfigEntity entity, Logger logger) {
        this.entity = entity;
        this.logger = logger;
    }

    /** The key a warning names for a change: the setting's path, then the map keys, any key below a secret-shaped one redacted. */
    String describeKey(Field field, List<String> leaf) {
        StringBuilder text = new StringBuilder(entity.configSettings().diagnosticPath(field));
        for (String key : displayKeys(field, leaf)) { text.append('.').append(key); }
        return "'" + text + "'";
    }

    /**
     * The one display rule for map keys in every configuration diagnostic bound for the server log or the panel (#673,
     * case 54): once the setting or a key above is secret-shaped, every deeper key shows as {@code <redacted>}; the
     * secret-shaped key itself is shown, so the operator still sees which setting to fix. Only the displayed text is
     * redacted - whether a value is secret is decided from the real keys ({@link #secretPath}), never from this text.
     *
     * @param field the setting that holds {@code keys}, or {@code null} when no setting declares them
     * @param keys  the real keys, outermost first
     * @return the keys to display, in the same order
     */
    List<String> displayKeys(Field field, List<String> keys) {
        List<String> shown = new ArrayList<>(keys.size());
        Predicate<String> secretKey = secretKeys(field);
        boolean secret = field != null && secretSetting(field);
        for (String key : keys) {
            shown.add(secret ? "<redacted>" : key);
            secret |= secretKey.test(key);
        }
        return shown;
    }

    /** Whether a setting is secret-shaped: its field name or a segment of its declared path. */
    boolean secretSetting(Field field) {
        return secretName(field) || !ConfigRenames.previous(field).isEmpty()
                && entity.loadingDocument != null && !entity.configSettings().diagnosticPath(field).equals(entity.configSettings().fieldPath(field));
    }

    boolean secretName(Field field) {
        boolean secret = isSecretShapedFieldName(field.getName());
        for (String name : ConfigRenames.previous(field)) {
            secret |= Arrays.stream(name.split("\\.")).anyMatch(this::isSecretShapedFieldName);
        }
        for (String key : entity.configSettings().keys(field)) { secret |= isSecretShapedFieldName(key); }
        return secret;
    }

    /**
     * Which keys inside {@code field} are secret-shaped: by their own text, or by the name of the record component
     * stored under them (#1852), as {@link #secretSetting} looks at both the key and the Java name of a setting.
     *
     * @param field the setting, or {@code null} when no setting declares the keys
     */
    Predicate<String> secretKeys(Field field) {
        Set<String> components = new HashSet<>();
        if (field != null) {
            recordTypes(field).stream().map(RecordConverter::components).flatMap(List::stream)
                    .forEach(component -> {
                        if (secretComponent(component)) { components.addAll(component.names()); }
                        else { component.names().stream().skip(1).forEach(components::add); }
                    });
        }
        return key -> isSecretShapedFieldName(key) || components.contains(key);
    }

    private boolean secretComponent(RecordConverter.Component component) {
        return component.names().stream().anyMatch(this::isSecretShapedFieldName) || isSecretShapedFieldName(component.field().getName());
    }

    /** Whether a value of {@code field} at {@code leaf} is secret: the setting or a real key down to it is secret-shaped. */
    boolean secretPath(Field field, List<String> leaf) {
        return secretSetting(field) || leaf.stream().anyMatch(secretKeys(field));
    }

    /** Whether the reason of {@code failure} may show a secret: one at its path, or one a record built there holds. */
    boolean secretFailure(Field field, ConversionException failure) {
        return secretPath(field, failure.path()) || entity.configSettings().registry().recordTypes(failure.declaredType()).stream()
                .map(RecordConverter::components).flatMap(List::stream).anyMatch(this::secretComponent);
    }

    IllegalStateException uninitialized(String operation) {
        return new IllegalStateException(configDiagnostic(ErrorCode.CONFIG_ENTITY_NOT_INITIALIZED,
                "Cannot " + operation + " file '" + entity.configFilePath + "': configuration entity "
                        + entity.getClass().getName() + " is not initialized"));
    }

    ConfigurationException conversionDiagnostic(ErrorCode code, String operation, Field field,
                                                          ConversionException failure) {
        String reason = ConfigEntityLoading.conversionReason(failure);
        boolean secret = secretFailure(field, failure);
        return new ConfigurationException(code, configDiagnostic(code,
                operation + " key " + entity.configPanel().describeFailure(field, failure.path()) + " in file '" + entity.configFilePath
                        + "' (declared as " + typeName(failure.declaredType()) + ")"
                        + (reason == null ? "" : ": " + (secret ? "<redacted>" : reason))), failure);
    }

    static String configDiagnostic(ErrorCode code, String whatHappened) {
        return new Diagnostic(code, ConfigEntityLoading.singleLineDiagnostic(whatHappened)).render();
    }

    /** Keeps identifiers on one physical log line, without including any configuration value. */
    static String diagnosticLine(String text) {
        return String.valueOf(text).replaceAll("[\\p{Cntrl}\\u2028\\u2029\\u0085]+", " ");
    }

    /** Whether a plain value inside {@code field} has a secret-shaped key at any depth. */
    boolean containsSecret(Field field, Object value) { return containsSecret(secretKeys(field), value); }

    private static boolean containsSecret(Predicate<String> secretKey, Object value) {
        if (value instanceof Map) {
            for (Map.Entry<?, ?> entry : ((Map<?, ?>) value).entrySet()) {
                if (secretKey.test(String.valueOf(entry.getKey())) || containsSecret(secretKey, entry.getValue())) { return true; }
            }
        } else if (value instanceof List) {
            for (Object child : (List<?>) value) { if (containsSecret(secretKey, child)) { return true; } }
        }
        return false;
    }

    static String typeName(Type type) {
        if (type instanceof Class) { return ((Class<?>) type).getSimpleName(); }
        if (type instanceof ParameterizedType) {
            ParameterizedType parameterized = (ParameterizedType) type;
            List<String> arguments = new ArrayList<>();
            for (Type argument : parameterized.getActualTypeArguments()) { arguments.add(typeName(argument)); }
            return typeName(parameterized.getRawType()) + "<" + String.join(", ", arguments) + ">";
        }
        return type.getTypeName();
    }

    void validate() {
        List<Field> configFields = entity.configSettings().configEntryFields();
        if (configFields.isEmpty()) {
            return;
        }

        // Proves this class still supports one of the two framework idioms (D-02/D-03) - the
        // constructed instance itself is discarded, only its existence matters here.
        ensureConstructable();

        List<String> violations = new ArrayList<>();
        for (Field field : configFields) {
            field.setAccessible(true);
            try {
                violations.addAll(validateSingleField(field));
            } catch (IllegalAccessException e) {
                logger.log(Level.WARNING, configDiagnostic(ErrorCode.CONFIG_VALIDATION_FAILED,
                        ownerLabel() + ": Could not validate field '" + field.getDeclaringClass().getName() + "#" + field.getName()
                                + "' (key '" + entity.configSettings().diagnosticPath(field) + "') in file '" + entity.configFilePath + "': field was not accessible"), e);
            }
        }

        if (!violations.isEmpty()) { throw refusal(violations); }
    }

    /**
     * Runs the configuration class's own {@link AbstractConfigEntity#check} once every annotated constraint holds. A
     * refusal ends the load, reload or edit exactly as a violated constraint does.
     *
     * @return the warnings, each naming the file, for the caller to report
     */
    List<String> check() {
        ConfigProblems problems = new ConfigProblems();
        entity.check(problems);
        if (!problems.getRefusals().isEmpty()) {
            throw refusal(problems.getRefusals().stream().map(ConfigEntityLoading::singleLineDiagnostic).toList());
        }
        return problems.getWarnings().stream().map(warning -> "File '" + entity.configFilePath + "': " + warning).toList();
    }

    /** Logs a problem the configuration runs with. */
    void warn(ErrorCode code, String whatHappened) { logger.warning(configDiagnostic(code, ownerLabel() + ": " + whatHappened)); }

    /** Logs a problem this load runs with and keeps it for the reload report ({@link AbstractConfigEntity#loadWarnings()}). */
    void warnLoaded(ErrorCode code, String whatHappened) {
        warn(code, whatHappened);
        entity.loadWarnings.add(ConfigEntityLoading.singleLineDiagnostic(whatHappened));
    }

    private ConfigurationException refusal(List<String> violations) {
        return entity.validatingEdit ? editValidationFailed(violations) : validationFailed(violations);
    }

    private ConfigurationException validationFailed(List<String> violations) {
        String prefix = entity.validatingReload ? " did not reload configuration file '" : " refused to load: configuration file '";
        String fileSuffix = entity.validatingReload ? "': it" : "'";
        String advice = entity.validatingReload
                ? ". The file was not modified and the running values are kept - fix the value(s) and reload again."
                : ". The file was not modified - fix the value(s) and restart.";
        return new ConfigurationException(ErrorCode.CONFIG_VALIDATION_FAILED, ownerLabel() + prefix + entity.configFilePath
                + fileSuffix + " violates its validation constraints (" + violations.size() + "): "
                + String.join("; ", violations) + advice);
    }

    /** Edit refusal, shared by annotation and binding-range checks; memory and file are restored by the caller. */
    ConfigurationException editValidationFailed(List<String> violations) {
        return new ConfigurationException(ErrorCode.CONFIG_VALIDATION_FAILED,
                ownerLabel() + ": configuration edit was not applied to file '" + entity.configFilePath
                        + "': " + String.join("; ", violations)
                        + ". The file and running values are unchanged - correct the proposed value(s) and try again.");
    }

    String ownerLabel() {
        return entity.configOwner == null ? "Module '" + entity.getClass().getSimpleName() + "'" : entity.configOwner.diagnosticLabel();
    }

    /** The declared key for an edit, retaining the established Java-field diagnostics at load and reload. */
    private String validationLocation(Field field) {
        String key = "key " + describeKey(field, List.of());
        if (entity.validatingEdit) { return key; }
        return "field '" + field.getName() + "'" + (field.getName().equals(entity.configSettings().diagnosticPath(field)) ? "" : " (" + key + ")");
    }

    /**
     * Constructs and discards an instance of this config class through the same two-step
     * fallback {@code ConfigManager.registerAll} uses at registration time - a {@code (String)}
     * constructor first, then an accessible no-arg constructor. Existence, not the constructed
     * value, is what this proves: the framework needs every registered config class to still be
     * buildable through one of its two documented idioms (D-02). Neither resolving is a genuine
     * config-class error (D-03).
     *
     * @throws ConfigurationException if neither constructor resolves
     */
    private void ensureConstructable() {
        constructSibling();
    }

    /**
     * Constructs a fresh instance of this config class through the {@code (String)} constructor, or
     * failing that the no-arg constructor - the two idioms {@link #ensureConstructable()} proves -
     * for the existing validation constructability precondition only.
     *
     * @return a new, uninitialized instance of this entity's class
     * @throws ConfigurationException if neither constructor resolves
     */
    private AbstractConfigEntity constructSibling() {
        try {
            try {
                return entity.getClass().getDeclaredConstructor(String.class).newInstance(entity.configFilePath);
            } catch (NoSuchMethodException e) {
                // Try no-arg constructor (class may hardcode path via super() call)
                return entity.getClass().getDeclaredConstructor().newInstance();
            }
        } catch (InstantiationException | InvocationTargetException | IllegalAccessException | NoSuchMethodException e) {
            throw ConfigurationException.unconstructable(entity.getClass().getName(), e);
        }
    }

    /** One broken constraint: what its annotation asks for, and the problem without the setting's location. */
    private record Violation(OnViolation outcome, String problem) { }

    /**
     * Describes the first validation constraint {@code field} violates, if any, and those the components of records in
     * its value violate.
     *
     * @param field the field to check, already made accessible
     * @return violation descriptions naming the field, its actual value (redacted when the setting is
     *         secret-shaped, {@link #secretSetting}) and the broken constraint, empty if the field's value
     *         satisfies its annotations
     */
    private List<String> validateSingleField(Field field) throws IllegalAccessException {
        List<Violation> violations = violations(field, field.get(entity), secretSetting(field));
        List<String> described = new ArrayList<>(recordViolations(field, field.get(entity)).stream().map(Violation::problem).toList());
        if (!violations.isEmpty()) { described.addFirst(validationLocation(field) + " " + violations.getFirst().problem()); }
        return described;
    }

    /** Whether the declared type of {@code field} holds records the framework converts itself. */
    boolean holdsRecords(Field field) { return !recordTypes(field).isEmpty(); }

    private Set<Type> recordTypes(Field field) {
        return entity.configSettings().registry().recordTypes(entity.configSettings().declaredType(field));
    }

    /** Every constraint the components of the records in {@code value} violate, each problem naming its key (#1852). */
    private List<Violation> recordViolations(Field field, Object value) {
        List<Violation> violations = new ArrayList<>();
        if (holdsRecords(field)) {
            boolean renamed = entity.loadingDocument != null && recordTypes(field).stream().map(RecordConverter::components)
                    .flatMap(List::stream).anyMatch(component -> component.names().size() > 1);
            Object raw = renamed ? entity.loadingDocument.get(entity.configSettings().readKeys(entity.loadingDocument, field)) : null;
            collectRecordViolations(field, entity.configSettings().declaredType(field), value, List.of(), violations, raw);
        }
        return violations;
    }

    private static Map<?, ?> recordAt(Object value, List<String> path) {
        Object current = value;
        for (String part : path) {
            if (current instanceof Map<?, ?> map) { current = map.get(part); }
            else if (current instanceof List<?> list) {
                try { current = list.get(Integer.parseInt(part)); }
                catch (NumberFormatException | IndexOutOfBoundsException invalid) { return Map.of(); }
            }
            else { return Map.of(); }
        }
        return current instanceof Map<?, ?> record ? record : Map.of();
    }

    private void collectRecordViolations(Field field, Type type, Object value, List<String> leaf, List<Violation> found, Object raw) {
        ConverterRegistry registry = entity.configSettings().registry();
        if (value == null || registry.hasRegisteredConverter(type)) { return; }
        if (registry.isRecord(type)) {
            // The place in the file, not in memory: an element that could not be read shifts the ones after it.
            List<String> read = entity.recordLocations.get(value);
            List<String> at = read == null ? leaf : read.subList(entity.configSettings().keys(field).size(), read.size());
            Map<?, ?> record = read == null ? Map.of() : recordAt(raw, at);
            for (RecordConverter.Component component : RecordConverter.components(type)) {
                component.field().setAccessible(true);
                Object held = ReflectionUtil.getFieldValue(value, component.field());
                if (held == null) { continue; }
                List<String> key = below(at, component.source(record));
                if (!violations(component.field(), held, true).isEmpty()) {
                    boolean secret = secretPath(field, key);
                    violations(component.field(), held, secret).forEach(violation -> found.add(new Violation(violation.outcome(),
                            "key " + describeKey(field, key) + ": " + violation.problem())));
                }
                collectRecordViolations(field, component.type(), held, key, found, raw);
            }
        } else if (value instanceof Map<?, ?> map) {
            Type valueType = ConversionTypes.argument(type, Map.class, 1);
            map.forEach((key, held) -> collectRecordViolations(field, valueType, held, below(leaf, String.valueOf(key)), found, raw));
        } else if (value instanceof java.util.Collection<?> || value instanceof Object[]) {
            Type element = value instanceof Object[] ? ConversionTypes.component(type)
                    : ConversionTypes.argument(type, java.util.Collection.class, 0);
            int index = 0;
            for (Object held : value instanceof Object[] array ? Arrays.asList(array) : (java.util.Collection<?>) value) {
                collectRecordViolations(field, element, held, below(leaf, Integer.toString(index++)), found, raw);
            }
        }
    }

    private static List<String> below(List<String> leaf, String key) {
        List<String> path = new ArrayList<>(leaf);
        path.add(key);
        return path;
    }

    /**
     * Every constraint of {@code field} that {@code value} violates; a kind an annotation cannot read comes first.
     *
     * @param secret whether the problems show {@code <redacted>} instead of the value, text or number
     */
    private List<Violation> violations(Field field, Object value, boolean secret) {
        List<Violation> violations = new ArrayList<>(unreadableKinds(field, value));
        if (isRangeViolation(field, value)) {
            Range range = field.getAnnotation(Range.class);
            violations.add(new Violation(range.onViolation(), String.format("value %s is out of range [%s, %s]",
                    secret ? "<redacted>" : value, range.min(), range.max())));
        }
        if (isNotEmptyViolation(field, value)) {
            violations.add(new Violation(OnViolation.REFUSE, "must not be empty"));
        }
        if (isSizeViolation(field, value)) {
            Size size = field.getAnnotation(Size.class);
            violations.add(new Violation(size.onViolation(), String.format("size %d is out of bounds [%d, %d]",
                    getValueLength(value), size.min(), size.max())));
        }
        if (isPatternViolation(field, value)) {
            Pattern pattern = field.getAnnotation(Pattern.class);
            violations.add(new Violation(pattern.onViolation(), String.format("value %s does not match pattern '%s'",
                    secret ? "<redacted>" : "'" + value + "'", pattern.regex())));
        }
        return violations;
    }

    /**
     * Whether a field name or key looks like it stores a secret. {@code @Pattern} and {@code @Range}
     * violations echo the value, so they redact it; {@code @Size} violations echo a length only, and
     * {@code @NotEmpty} violations are empty by definition (T-04-04).
     * <p>
     * Widened in 6.3.0 to also cover {@code key}/{@code auth}/
     * {@code private}/{@code cert}, accepting the resulting false positives (a field merely
     * named e.g. {@code publicKey} is redacted too) as the safer default, per Phase 2 D-15's
     * fail-closed preference. The reason for the widening is new, not cosmetic: before the
     * write-path refusal added by this same 6.3.0 change, a {@code @Pattern} refusal message
     * went only to the local console; now both remote config-write handlers forward it
     * verbatim to UltiPanel over the WebSocket (T-04-56), so a name-heuristic miss here leaks
     * the server, not just the console.
     */
    boolean isSecretShapedFieldName(String fieldName) {
        return SecretNames.matches(fieldName);
    }

    /**
     * A violation for a bound value of a kind the field's annotation cannot read - possible only when the setting is
     * declared as a supertype such as {@code Object} (final review of plan 17-76: a declared constraint works or is
     * refused, never passes silently). {@code @Range} reads numbers, {@code @Pattern} text, {@code @Size} text,
     * collections, maps and arrays, {@code @NotEmpty} the same kinds; {@code null} is left to {@code @NotEmpty} as before.
     * It is a violation like any other, with that annotation's outcome. The message names the value's kind, never the value.
     *
     * @return one violation per annotation that cannot read the value
     */
    private List<Violation> unreadableKinds(Field field, Object value) {
        if (value == null) { return List.of(); }
        boolean text = value instanceof String || value instanceof Character;
        boolean sized = text || getValueLength(value) >= 0;
        List<Violation> violations = new ArrayList<>();
        if (field.getAnnotation(Range.class) instanceof Range range && !(value instanceof Number)) {
            violations.add(unreadable(range.onViolation(), value, "@Range", "it checks numbers only"));
        }
        if (field.getAnnotation(Pattern.class) instanceof Pattern pattern && !text) {
            violations.add(unreadable(pattern.onViolation(), value, "@Pattern", "it checks text only"));
        }
        if (field.getAnnotation(Size.class) instanceof Size size && !sized) {
            violations.add(unreadable(size.onViolation(), value, "@Size", "it counts text, lists, sets, maps and arrays only"));
        }
        if (field.getAnnotation(NotEmpty.class) != null && !sized) {
            violations.add(unreadable(OnViolation.REFUSE, value, "@NotEmpty",
                    "it applies to text, lists, sets, maps and arrays only"));
        }
        return violations;
    }

    private static Violation unreadable(OnViolation outcome, Object value, String annotation, String reason) {
        return new Violation(outcome, String.format("holds a %s, which %s cannot read (%s)",
                value.getClass().getSimpleName(), annotation, reason));
    }

    private boolean isRangeViolation(Field field, Object value) {
        Range range = field.getAnnotation(Range.class);
        if (range == null || !(value instanceof Number)) return false;
        double num = ((Number) value).doubleValue();
        // Written as "not inside" so NaN, for which every comparison is false, is out of every range (#625); an
        // infinity is inside only a range whose bound is that infinity.
        return !(num >= range.min() && num <= range.max());
    }

    private boolean isNotEmptyViolation(Field field, Object value) {
        // An empty list, set, map or array is a violation wherever nothing replaces it - a panel write (#630). A load or
        // reload has already replaced the file's empty value with the declared default (useDeclaredDefaultIfEmpty).
        return field.getAnnotation(NotEmpty.class) != null
                && (value == null || isEmptyContainer(value) || value.toString().trim().isEmpty());
    }

    private boolean isSizeViolation(Field field, Object value) {
        Size size = field.getAnnotation(Size.class);
        if (size == null || value == null) return false;
        int len = getValueLength(value);
        return len >= 0 && (len < size.min() || len > size.max());
    }

    private boolean isPatternViolation(Field field, Object value) {
        Pattern pattern = field.getAnnotation(Pattern.class);
        // A char is text too (#631): its one character is matched as a string.
        return pattern != null && (value instanceof String || value instanceof Character)
                && !String.valueOf(value).matches(pattern.regex());
    }

    /**
     * What {@code @Size} counts: a text's length (a {@code char} is one character), a collection's size, a map's
     * entries and an array's length (maps and arrays since 6.3.0, #631); {@code -1} for anything else.
     */
    int getValueLength(Object value) {
        if (value instanceof java.util.Collection) return ((java.util.Collection<?>) value).size();
        if (value instanceof Map) return ((Map<?, ?>) value).size();
        if (value instanceof String) return ((String) value).length();
        if (value instanceof Character) return 1;
        if (value != null && value.getClass().isArray()) return java.lang.reflect.Array.getLength(value);
        return -1;
    }

    /**
     * The value kind {@code @NotEmpty} treats as a container on {@code field}: {@code "list"} (a list or an array),
     * {@code "set"}, {@code "map"} or {@code "collection"} by the field's declared type, or {@code null} for any other
     * type (text keeps its refusal).
     */
    private String containerKind(Field field) {
        Class<?> raw = ConversionTypes.raw(entity.configSettings().declaredType(field));
        if (Map.class.isAssignableFrom(raw)) { return "map"; }
        if (Set.class.isAssignableFrom(raw)) { return "set"; }
        // An array is written as a list in the file (#631).
        if (List.class.isAssignableFrom(raw) || raw.isArray()) { return "list"; }
        return java.util.Collection.class.isAssignableFrom(raw) ? "collection" : null;
    }

    /** Whether a container value holds nothing: {@code null}, an empty collection, map or array. */
    static boolean isEmptyContainer(Object value) {
        return value == null || value instanceof java.util.Collection && ((java.util.Collection<?>) value).isEmpty()
                || value instanceof Map && ((Map<?, ?>) value).isEmpty()
                || value.getClass().isArray() && java.lang.reflect.Array.getLength(value) == 0;
    }

    /**
     * A {@code @NotEmpty} list, set or map that a load or reload bound empty - the file holds it empty or {@code null},
     * or every entry failed to bind - runs on the field's declared default in memory (#630, maintainer decision of
     * 2026-10-06). One WARNING names the file, the key, the value kind, the value as written and the default; both are
     * redacted when the field name, a key segment, or a map key inside the value or the default is secret-shaped, as a
     * conversion warning is. It is not a violation, so the module loads.
     * <p>
     * Why it cannot overwrite operator content: nothing here writes. The setting's baseline becomes the default the
     * field now holds (the load records the bound value after this call) and the file's value stays the one last read,
     * so {@link AbstractConfigEntity#save()} finds no module change to write and never puts the default over the operator's empty value.
     *
     * @param field     the setting just bound, already made accessible
     * @param raw       the value as the file holds it
     * @param fallbacks receives the problem, for the load to report
     */
    void useDeclaredDefaultIfEmpty(Field field, Object raw, List<ConfigEntityLoading.Fallback> fallbacks) {
        if (field.getAnnotation(NotEmpty.class) == null) { return; }
        String kind = containerKind(field);
        if (kind == null || !isEmptyContainer(ReflectionUtil.getFieldValue(entity, field))) { return; }
        Object declared = entity.declaredDefaults.get(field);
        ReflectionUtil.setFieldValue(entity, field, declaredDefault(field));
        boolean secret = secretSetting(field) || containsSecret(field, raw) || containsSecret(field, declared);
        fallbacks.add(new ConfigEntityLoading.Fallback(ErrorCode.CONFIG_VALIDATION_FAILED,
                "File '" + entity.configFilePath + "', key '" + entity.configSettings().diagnosticPath(field) + "': the " + kind + " is empty (found "
                        + oneLine(secret, raw) + ") but the setting is declared @NotEmpty", usingDefault(secret, declared)));
    }

    /**
     * A value just read from the file that violates only constraints declared {@link OnViolation#USE_DEFAULT} is replaced
     * by the declared default in memory, with one WARNING (#1855). A value that also violates a refusing constraint is
     * left for {@link #validate()} to refuse. As with {@link #useDeclaredDefaultIfEmpty}, nothing here writes, and the
     * setting's baseline becomes the default, so a save never puts it over the operator's value. Unlike an empty value,
     * this one holds something to lose, so an operator write of the setting is refused too ({@link #invalidInFileReason}).
     *
     * @param field     the setting just bound, already made accessible
     * @param fallbacks receives the problem, for the load to report
     */
    void useDeclaredDefaultIfInvalid(Field field, List<ConfigEntityLoading.Fallback> fallbacks) {
        if (!usesDefaultOnViolation(field)) { return; }
        Object declared = entity.declaredDefaults.get(field);
        boolean secret = secretSetting(field) || containsSecret(field, declared);
        List<Violation> violations = violations(field, ReflectionUtil.getFieldValue(entity, field), secret);
        violations.addAll(recordViolations(field, ReflectionUtil.getFieldValue(entity, field)));
        if (violations.isEmpty() || violations.stream().anyMatch(violation -> violation.outcome() == OnViolation.REFUSE)) {
            return;
        }
        ReflectionUtil.setFieldValue(entity, field, declaredDefault(field));
        entity.invalidInFile.add(field);
        fallbacks.add(new ConfigEntityLoading.Fallback(ErrorCode.CONFIG_VALIDATION_FAILED,
                "File '" + entity.configFilePath + "', key '" + entity.configSettings().diagnosticPath(field) + "': "
                        + String.join("; ", violations.stream().map(Violation::problem).toList()), usingDefault(secret, declared)));
    }

    private static String usingDefault(boolean secret, Object declared) {
        return "using the declared default " + oneLine(secret, declared) + " in memory (the file is not changed)";
    }

    /** Why the running value of a setting in {@link AbstractConfigEntity#invalidInFile} is not written; never a value. */
    String invalidInFileReason(Field field) {
        return "the value of " + describeKey(field, List.of()) + " in the file is invalid and the declared default is in use;"
                + " correct the file and reload it first";
    }

    /** Whether the configuration class compares its settings itself, so that a stale one can make an edit invalid. */
    boolean overridesCheck() {
        for (Class<?> type = entity.getClass(); type != AbstractConfigEntity.class; type = type.getSuperclass()) {
            for (java.lang.reflect.Method method : type.getDeclaredMethods()) {
                if ("check".equals(method.getName()) && Arrays.equals(method.getParameterTypes(), new Class<?>[] {ConfigProblems.class})) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Whether a constraint on {@code field}, or on a component of a record it holds, falls back to the declared default. */
    boolean usesDefaultOnViolation(Field field) {
        return declaresDefaultOnViolation(field) || recordTypes(field).stream().map(RecordConverter::components)
                .flatMap(List::stream).anyMatch(component -> declaresDefaultOnViolation(component.field()));
    }

    private static boolean declaresDefaultOnViolation(Field field) {
        return field.getAnnotation(Range.class) instanceof Range range && range.onViolation() == OnViolation.USE_DEFAULT
                || field.getAnnotation(Size.class) instanceof Size size && size.onViolation() == OnViolation.USE_DEFAULT
                || field.getAnnotation(Pattern.class) instanceof Pattern pattern && pattern.onViolation() == OnViolation.USE_DEFAULT;
    }

    /** The declared default of {@code field}, converted anew so the field never shares it. */
    Object declaredDefault(Field field) {
        try {
            return entity.configSettings().registry().fromPlainResult(entity.declaredDefaults.get(field),
                    entity.configSettings().declaredType(field), entity.configFilePath, entity.configSettings().keys(field),
                    field.getAnnotation(ConfigEntry.class)).value();
        } catch (ConversionException invalidDefault) {
            throw conversionDiagnostic(ErrorCode.CONFIG_DEFAULT_CONVERSION_FAILED,
                    "Could not bind the declared default of", field, invalidDefault);
        }
    }

    /** A value for a warning on one log line, or {@code <redacted>}. */
    private static String oneLine(boolean redacted, Object value) {
        return redacted ? "<redacted>" : String.valueOf(value).replaceAll("[\\p{Cntrl}\\u2028\\u2029\\u0085]+", " ");
    }

    /**
     * Refuses, at load and before the file is read, a constraint declaration the framework cannot hold (maintainer
     * decision of 2026-10-06, option A; #630, #631). One refusal names every such field; no file is read or written:
     * <ul>
     *   <li>a constraint on a value type it can never check: {@code @Range} off numbers, {@code @Pattern} off text,
     *       {@code @Size} and {@code @NotEmpty} off text, collections, maps and arrays (text is a {@code String} or a
     *       {@code char});</li>
     *   <li>a constraint on a field of this class that is not a {@code @ConfigEntry} setting;</li>
     *   <li>a {@code @NotEmpty} list, set, map or array whose declared default is empty, or outside the field's own
     *       {@code @Size}, which leaves nothing valid to run in place of an empty value;</li>
     *   <li>an {@link OnViolation#USE_DEFAULT} constraint on a field whose declared default is missing or breaks the
     *       field's own constraints (#1855).</li>
     * </ul>
     * Only this class's own fields are read, each by its declared type through {@link ConversionTypes#raw}, and the
     * components of records the framework converts itself (#1852). A constraint annotation on a field of any other value
     * type, a nested class or anything a converter produces is never checked and not reported - the documented limit
     * (compatibility/behavior.md); a module validates such fields in its converter.
     */
    void checkConstraintDeclarations() {
        List<String> errors = new ArrayList<>();
        List<Field> entries = entity.configSettings().configEntryFields();
        for (Field field : ReflectionUtil.getFields(entity.getClass())) {
            errors.addAll(entries.contains(field) ? declarationErrors(field) : strayConstraints(field));
        }
        if (!errors.isEmpty()) {
            throw new ConfigurationException(ErrorCode.CONFIG_VALIDATION_FAILED, ownerLabel()
                    + " refused to load: configuration class " + entity.getClass().getName() + " (file '" + entity.configFilePath
                    + "') declares " + (errors.size() == 1 ? "a constraint" : errors.size() + " constraints")
                    + " the framework cannot hold: " + String.join("; ", errors)
                    + ". The file was not read or modified - this is a defect in the "
                    + (entity.configOwner == null ? "module" : entity.configOwner.kindLabel()) + "'s declaration, not in the file.");
        }
    }

    private static List<String> strayConstraints(Field field) {
        List<String> errors = new ArrayList<>();
        for (java.lang.annotation.Annotation constraint : constraintsOn(field)) {
            errors.add("field '" + field.getName() + "' carries @" + constraint.annotationType().getSimpleName()
                    + " but is not a @ConfigEntry setting, so the framework cannot check it");
        }
        return errors;
    }

    private List<String> declarationErrors(Field field) {
        String setting = "field '" + field.getName() + "' (key '" + entity.configSettings().diagnosticPath(field) + "')";
        List<String> errors = uncheckableConstraints(field, setting);
        String kind = containerKind(field);
        String defaultError = field.getAnnotation(NotEmpty.class) != null && kind != null ? defaultCannotStandIn(field, kind) : null;
        if (defaultError == null && errors.isEmpty() && usesDefaultOnViolation(field)) { defaultError = defaultCannotReplace(field); }
        if (defaultError != null) { errors.add(setting + ": " + defaultError); }
        return errors;
    }

    /** The constraints on the setting, and on the components of its records, whose value type they cannot check. */
    private List<String> uncheckableConstraints(Field field, String setting) {
        List<String> errors = new ArrayList<>();
        addUncheckable(errors, field, ConversionTypes.raw(entity.configSettings().declaredType(field)), setting);
        for (Type record : recordTypes(field)) {
            for (RecordConverter.Component component : RecordConverter.components(record)) {
                addUncheckable(errors, component.field(), ConversionTypes.raw(component.type()), setting + ", component '"
                        + component.field().getName() + "' of " + ConversionTypes.raw(record).getSimpleName());
            }
        }
        return errors;
    }

    private static void addUncheckable(List<String> errors, Field constrained, Class<?> raw, String location) {
        for (java.lang.annotation.Annotation constraint : constraintsOn(constrained)) {
            String unsupported = unsupportedBy(constraint, raw);
            if (unsupported != null) {
                errors.add(location + ": @" + constraint.annotationType().getSimpleName() + " on " + raw.getSimpleName()
                        + " - " + unsupported + ", so the framework cannot check it there");
            }
        }
    }

    /**
     * Why the declared default of a {@code @NotEmpty} list, set, map or array cannot stand in for an empty value, or
     * {@code null} when it can (#630, maintainer decision of 2026-10-06): it is empty itself, or it violates the field's
     * other constraint - {@code @Size}, the only other one such a field can carry (the declaration check refuses
     * {@code @Range} and {@code @Pattern} on it).
     */
    private String defaultCannotStandIn(Field field, String kind) {
        // Measured on the Java default, not its plain form, which a converter may shape differently.
        Integer measured = entity.declaredDefaultLengths.get(field);
        int length = measured == null ? 0 : measured;
        if (length == 0) {
            return "@NotEmpty " + kind + " whose declared default is empty, so there is no value to use when the file"
                    + " holds an empty one";
        }
        Size size = field.getAnnotation(Size.class);
        if (size != null && length >= 0 && (length < size.min() || length > size.max())) {
            return "the declared default of this @NotEmpty " + kind + " holds " + length + " entries, outside its own @Size ["
                    + size.min() + ", " + size.max() + "], so it cannot stand in for an empty value";
        }
        return null;
    }

    /** Why the declared default cannot replace a value that violates an {@link OnViolation#USE_DEFAULT} constraint, or null. */
    private String defaultCannotReplace(Field field) {
        Object value = declaredDefault(field);
        if (value == null) {
            return "onViolation = USE_DEFAULT without a declared default, so there is no value to use instead of an invalid one";
        }
        boolean secret = secretSetting(field);
        List<Violation> violations = violations(field, value, secret);
        violations.addAll(recordViolations(field, value));
        return violations.isEmpty() ? null : "the declared default breaks the field's own constraint ("
                + violations.getFirst().problem() + "), so it cannot replace an invalid value (onViolation = USE_DEFAULT)";
    }

    /** The four constraint annotations {@code element} carries, in a fixed order. */
    private static List<java.lang.annotation.Annotation> constraintsOn(java.lang.reflect.AnnotatedElement element) {
        List<java.lang.annotation.Annotation> constraints = new ArrayList<>();
        for (Class<? extends java.lang.annotation.Annotation> type : Arrays.asList(NotEmpty.class, Size.class,
                Pattern.class, Range.class)) {
            java.lang.annotation.Annotation constraint = element.getAnnotation(type);
            if (constraint != null) { constraints.add(constraint); }
        }
        return constraints;
    }

    /**
     * Why {@code constraint} cannot be checked on a setting declared as {@code raw}, or {@code null} when it can: the
     * value kinds the validation step reads ({@link #isRangeViolation}, {@link #isPatternViolation},
     * {@link #getValueLength}, {@link #isNotEmptyViolation}).
     */
    private static String unsupportedBy(java.lang.annotation.Annotation constraint, Class<?> raw) {
        Class<? extends java.lang.annotation.Annotation> type = constraint.annotationType();
        if (type == Range.class) { return isNumberType(raw) ? null : "@Range checks numbers only"; }
        if (type == Pattern.class) { return isTextType(raw) ? null : "@Pattern checks text only"; }
        if (isTextType(raw) || isContainerType(raw)) { return null; }
        return type == Size.class ? "@Size counts text, lists, sets, maps and arrays only"
                : "@NotEmpty applies to text, lists, sets, maps and arrays only";
    }

    /**
     * Whether a field declared as {@code raw} can hold a value of one of {@code kinds}: {@code raw} is one of them, a
     * subtype, or a supertype such as {@code Object}, {@code Serializable}, {@code Comparable}, {@code CharSequence} or
     * {@code Number} (final review F1 of plan 17-76). The runtime validator checks the value bound at load, so only a
     * declared type that can never hold a checkable value is a declaration error.
     */
    private static boolean canHold(Class<?> raw, List<Class<?>> kinds) {
        Class<?> declared = ConversionTypes.boxed(raw);
        for (Class<?> kind : kinds) {
            if (declared.isAssignableFrom(kind) || kind.isAssignableFrom(declared)) { return true; }
        }
        return false;
    }

    private static boolean isNumberType(Class<?> raw) {
        return raw != boolean.class && raw != char.class && raw != void.class
                && (Number.class.isAssignableFrom(ConversionTypes.boxed(raw)) || canHold(raw, NUMBER_KINDS));
    }

    private static boolean isTextType(Class<?> raw) {
        return canHold(raw, TEXT_KINDS);
    }

    private static boolean isContainerType(Class<?> raw) {
        return java.util.Collection.class.isAssignableFrom(raw) || Map.class.isAssignableFrom(raw) || raw.isArray()
                || canHold(raw, CONTAINER_KINDS);
    }
}
