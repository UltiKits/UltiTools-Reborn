package com.ultikits.ultitools.config.convert;

import com.google.common.collect.MapMaker;
import com.google.common.reflect.TypeToken;
import java.lang.reflect.Field;
import java.lang.reflect.GenericArrayType;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.lang.reflect.TypeVariable;
import java.lang.reflect.WildcardType;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.bukkit.configuration.serialization.ConfigurationSerializable;
import org.bukkit.configuration.serialization.ConfigurationSerialization;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.World;
import com.ultikits.ultitools.config.convert.builtin.BukkitConverters;
import com.ultikits.ultitools.config.convert.builtin.PlainNormalizer;
import com.ultikits.ultitools.config.convert.builtin.RegistryConverter;
import org.jetbrains.annotations.ApiStatus;

import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.annotations.ConfigEntity;
import com.ultikits.ultitools.annotations.ConfigEntry;
import com.ultikits.ultitools.config.ConfigOwner;
import com.ultikits.ultitools.config.document.PlainData;
import com.ultikits.ultitools.config.convert.builtin.ConversionTypes;
import com.ultikits.ultitools.config.convert.builtin.GenericConverters;
import com.ultikits.ultitools.config.convert.builtin.ScalarConverter;
import com.ultikits.ultitools.context.PluginCodeSource;
import com.ultikits.ultitools.exceptions.ConfigurationException;
import com.ultikits.ultitools.exceptions.Diagnostic;
import com.ultikits.ultitools.exceptions.ErrorCode;
import com.ultikits.ultitools.utils.ModuleScanDiagnostics;

/**
 * Owner-local converter lookup and pre-file type validation.
 * Prepared registries are published after converter discovery; selected entities are checked separately.
 * No cached value retains the host token used as its weak identity key.
 *
 * @since 6.3.0
 */
@ApiStatus.Internal
public final class ConverterRegistry {
    private static final Map<Object, Prepared> OWNERS = new MapMaker().weakKeys().makeMap();
    private static final ConverterRegistry FRAMEWORK = createFramework();
    private final ConverterRegistry parent;
    private final Map<Class<?>, Registration> registrations = new LinkedHashMap<>();
    private boolean sealed;

    /** @param parent the parent registry, or null for an independent root */
    public ConverterRegistry(ConverterRegistry parent) { this.parent = parent; }

    /** @return the shared framework registry */
    public static ConverterRegistry framework() { return FRAMEWORK; }

    /** @return actual scalar registrations and implementation-owned generic factory categories */
    public Set<Class<?>> registeredTypes() {
        Set<Class<?>> types = new LinkedHashSet<>(registrations.keySet());
        types.addAll(GenericConverters.registeredTypes());
        types.add(ConfigurationSerializable.class);
        types.add(ConfigurationSection.class);
        return Collections.unmodifiableSet(types);
    }

    private static ConverterRegistry createFramework() {
        ConverterRegistry registry = new ConverterRegistry(null);
        for (Class<?> type : Arrays.asList(String.class, boolean.class, Boolean.class, byte.class, Byte.class,
                short.class, Short.class, int.class, Integer.class, long.class, Long.class, float.class, Float.class,
                double.class, Double.class, char.class, Character.class, BigInteger.class, BigDecimal.class, UUID.class)) {
            registry.register(type, new ScalarConverter(type), true);
        }
        registry.register(World.class, BukkitConverters.WORLD, false);
        RegistryConverter.all().forEach((type, converter) -> registry.register(type, converter, false));
        registry.sealed = true;
        return registry;
    }

    /**
     * Registers a converter without replacing an existing exact target registration.
     * @param type the target class
     * @param converter the converter
     * @param exact whether subclass lookup is forbidden
     */
    public void register(Class<?> type, ConfigConverter<?> converter, boolean exact) {
        if (sealed) { throw new IllegalStateException("Prepared converter registries are immutable"); }
        Registration previous = registrations.get(type);
        if (previous != null) {
            ErrorCode code = ErrorCode.CONFIG_CONVERTER_DUPLICATE;
            throw new ConfigurationException(code, new Diagnostic(code, "Duplicate config converters for " + type.getName()
                    + ": " + previous.converter.getClass().getName() + " and " + converter.getClass().getName()).render());
        }
        registrations.put(type, new Registration(converter, exact));
    }

    /**
     * Resolves local hierarchy first, then parent hierarchy, then generic and serializable hooks.
     * @param type the full declared type
     * @return the converter, or null if no supported conversion exists
     */
    public ConfigConverter<?> resolve(Type type) {
        Class<?> raw = rawClass(type);
        ConfigConverter<?> found = registered(raw);
        if (found != null) { return found; }
        ConfigConverter<?> generic = GenericConverters.resolve(type);
        if (generic != null) { return generic; }
        return ConfigurationSerializable.class.isAssignableFrom(raw) ? BukkitConverters.SERIALIZABLE : null;
    }

    @SuppressWarnings("PMD.NPathComplexity") // Exact, superclass, interface and parent lookup precedence is deliberately explicit.
    private ConfigConverter<?> registered(Class<?> raw) {
        Registration own = registrations.get(raw);
        if (own != null) { return own.converter; }
        for (Class<?> superclass = raw.getSuperclass(); superclass != null; superclass = superclass.getSuperclass()) {
            Registration inherited = registrations.get(superclass);
            if (inherited != null && !inherited.exact) { return inherited.converter; }
        }
        Deque<Class<?>> queue = new ArrayDeque<>();
        for (Class<?> level = raw; level != null; level = level.getSuperclass()) {
            Collections.addAll(queue, level.getInterfaces());
        }
        Set<Class<?>> visited = new HashSet<>();
        while (!queue.isEmpty()) {
            Class<?> face = queue.removeFirst();
            if (!visited.add(face)) { continue; }
            Registration inherited = registrations.get(face);
            if (inherited != null && !inherited.exact) { return inherited.converter; }
            Collections.addAll(queue, face.getInterfaces());
        }
        return parent == null ? null : parent.registered(raw);
    }

    /**
     * Discovers converters from the module's own code source before publishing the registry.
     * Repeating the same package set is idempotent; extending it discovers the union atomically.
     * @param plugin the module used only as a weak cache key
     * @param packages the complete package set for this preparation
     * @param loader the class loader used to resolve candidates from the module's source
     * @return the prepared immutable registry
     */
    public static ConverterRegistry prepareModule(UltiToolsPlugin plugin, String[] packages, ClassLoader loader) {
        return prepareForOwner(UltiToolsPlugin.configOwner(plugin), packages, loader);
    }

    private static ConverterRegistry prepareForOwner(ConfigOwner owner, String[] packages, ClassLoader loader) {
        Object key = owner.key();
        synchronized (OWNERS) {
            Prepared previous = OWNERS.get(key);
            Set<String> union = new LinkedHashSet<>();
            if (previous != null) { union.addAll(previous.packages); }
            Collections.addAll(union, packages);
            if (previous != null && previous.packages.containsAll(union)) { return previous.registry; }
            ConverterRegistry candidate = new ConverterRegistry(FRAMEWORK);
            Set<Class<?>> converterClasses = new LinkedHashSet<>();
            PluginCodeSource source = owner.codeSource();
            for (String scanPackage : union) {
                converterClasses.addAll(ConfigSourceScan.scanAnnotatedClasses(ConfigConverterFor.class, scanPackage,
                        loader, source, owner.diagnosticLabel()));
            }
            List<Class<?>> ordered = new ArrayList<>(converterClasses);
            ordered.sort(java.util.Comparator.comparing(Class::getName));
            try {
                for (Class<?> converterClass : ordered) { candidate.discover(owner, converterClass); }
            } finally {
                ModuleScanDiagnostics.emitSummary(owner.diagnosticLabel());
            }
            candidate.sealed = true;
            OWNERS.put(key, new Prepared(candidate, union,
                    previous == null ? new IdentityHashMap<>() : previous.configClasses));
            return candidate;
        }
    }

    /**
     * Checks the requested auto-registration batch from the module's own code source before constructing any entity.
     * Successful discovery is cached per module, class-loader identity and exact package, including empty scans.
     * Each call selects a fresh set for only its requested packages and validates it against the current registry;
     * cached discovery never skips validation. Empty config paths remain ignored.
     * @param plugin the module selecting the batch
     * @param packages exactly the packages selected for this registration
     * @param loader the class loader used to resolve candidates from the module's source
     * @return the selected config classes, all checked before the caller constructs any
     */
    public static Set<Class<?>> prepareSelectedConfigs(UltiToolsPlugin plugin, String[] packages, ClassLoader loader) {
        return prepareSelectedConfigsForOwner(UltiToolsPlugin.configOwner(plugin), packages, loader);
    }

    /** Prepares converters and validates the config declarations from the same host's own code source. */
    public static Set<Class<?>> prepareSelectedConfigsForOwner(ConfigOwner owner, String[] packages, ClassLoader loader) {
        ConverterRegistry registry;
        Set<Class<?>> selected = new LinkedHashSet<>();
        synchronized (OWNERS) {
            registry = prepareForOwner(owner, packages, loader);
            Map<String, Set<Class<?>>> discovered = OWNERS.get(owner.key()).configClasses
                    .computeIfAbsent(loader, ignored -> new LinkedHashMap<>());
            for (String scanPackage : packages) {
                selected.addAll(discovered.computeIfAbsent(scanPackage, name -> Collections.unmodifiableSet(
                        ConfigSourceScan.scanAnnotatedClasses(ConfigEntity.class, name, loader, owner.codeSource(), owner.diagnosticLabel()))));
            }
        }
        selected.removeIf(entity -> entity.getAnnotation(ConfigEntity.class).value().isEmpty());
        for (Class<?> entity : selected) {
            registry.checkEntityFieldsForOwner(entity, owner, entity.getAnnotation(ConfigEntity.class).value());
        }
        return selected;
    }

    private void discover(ConfigOwner owner, Class<?> converterClass) {
        ConfigConverterFor annotation = converterClass.getAnnotation(ConfigConverterFor.class);
        ErrorCode code = ErrorCode.CONFIG_CONVERTER_DECLARATION_INVALID;
        if (!ConfigConverter.class.isAssignableFrom(converterClass)) {
            throw new ConfigurationException(code, new Diagnostic(code,
                    "Config converter " + converterClass.getName() + " must implement ConfigConverter").render());
        }
        ConfigConverter<?> converter;
        try {
            converter = (ConfigConverter<?>) converterClass.getConstructor().newInstance();
        } catch (InvocationTargetException failure) {
            Diagnostic diagnostic = Diagnostic.fromFailure(code,
                    "Config converter " + converterClass.getName() + " constructor threw", failure);
            if (diagnostic.code().getCode() % 1000 == 0) {
                diagnostic = new Diagnostic(code, diagnostic.whatHappened());
            }
            throw new ConfigurationException(diagnostic.code(), diagnostic.render(), failure);
        } catch (NoSuchMethodException failure) {
            throw new ConfigurationException(code, new Diagnostic(code, "Config converter " + converterClass.getName()
                    + " does not declare a public no-argument constructor").render(), failure);
        } catch (InstantiationException failure) {
            throw new ConfigurationException(code, new Diagnostic(code, "Could not construct config converter "
                    + converterClass.getName() + ": the converter class cannot be instantiated").render(), failure);
        } catch (IllegalAccessException failure) {
            throw new ConfigurationException(code, new Diagnostic(code, "Could not construct config converter "
                    + converterClass.getName() + ": the converter constructor is not accessible").render(), failure);
        } catch (LinkageError failure) {
            ModuleScanDiagnostics.recordSkippedClass(owner.diagnosticLabel(), converterClass.getName(), failure);
            return;
        }
        register(annotation.value(), converter, annotation.exact());
    }

    /**

     * @param plugin the module

     * @return whether preparation has succeeded for it

     */
    public static boolean hasModule(UltiToolsPlugin plugin) {
        return OWNERS.containsKey(plugin);
    }

    /**

     * @param plugin the module

     * @return its prepared registry, or the framework registry

     */
    public static ConverterRegistry forModule(UltiToolsPlugin plugin) {
        return lookup(plugin);
    }

    /** Returns the prepared registry for this host token, or the framework defaults. */
    public static ConverterRegistry forOwner(ConfigOwner owner) {
        Object key = owner == null ? null : owner.key();
        return key instanceof UltiToolsPlugin module ? forModule(module) : lookup(key);
    }

    /** Drops both converter and configuration discovery caches for a detached host. */
    public static void releaseForOwner(ConfigOwner owner) {
        synchronized (OWNERS) {
            OWNERS.remove(owner.key());
        }
    }

    private static ConverterRegistry lookup(Object key) {
        Prepared prepared = OWNERS.get(key);
        return prepared == null ? FRAMEWORK : prepared.registry;
    }

    /**
     * Checks every annotated field and every generic argument without reading or writing a file.
     * @param entity the config class, including inherited fields
     * @param module the module name
     * @param file the module-relative config file
     */
    public void checkEntityFields(Class<?> entity, String module, String file) {
        checkFields(entity, "Module '" + module + "'", file);
    }

    /** Checks the entity's declared types before opening the configuration file. */
    public void checkEntityFieldsForOwner(Class<?> entity, ConfigOwner owner, String file) {
        checkFields(entity, owner.diagnosticLabel(), file);
    }

    private void checkFields(Class<?> entity, String ownerLabel, String file) {
        for (Class<?> level = entity; level != null && level != Object.class; level = level.getSuperclass()) {
            for (Field field : level.getDeclaredFields()) {
                ConfigEntry entry = field.getAnnotation(ConfigEntry.class);
                if (entry == null) { continue; }
                Type declared = TypeToken.of(entity).resolveType(field.getGenericType()).getType();
                Type missing = missingType(declared, new HashSet<>());
                if (missing == null) { continue; }
                Class<?> missingClass = rawClass(missing);
                String key = entry.path().isEmpty() ? field.getName() : entry.path();
                ErrorCode code = ErrorCode.CONFIG_CONVERTER_MISSING;
                throw new ConfigurationException(code, new Diagnostic(code, ownerLabel + ", file '" + file
                        + "', key '" + key + "' (" + field.getDeclaringClass().getName() + "#" + field.getName()
                        + "): no config converter for " + missingClass.getName() + " (declared as "
                        + describe(declared) + ")").render());
            }
        }
    }

    @SuppressWarnings("PMD.NPathComplexity") // Recursive preflight checks generic bounds and container arguments without constructing a value.
    private Type missingType(Type type, Set<Type> visiting) {
        if (!visiting.add(type)) { return null; }
        try {
            if (type instanceof TypeVariable<?>) {
                for (Type bound : ((TypeVariable<?>) type).getBounds()) {
                    Type missing = missingType(bound, visiting);
                    if (missing != null) { return missing; }
                }
            } else if (type instanceof WildcardType) {
                for (Type bound : ((WildcardType) type).getUpperBounds()) {
                    Type missing = missingType(bound, visiting);
                    if (missing != null) { return missing; }
                }
                for (Type bound : ((WildcardType) type).getLowerBounds()) {
                    Type missing = missingType(bound, visiting);
                    if (missing != null) { return missing; }
                }
            } else {
                ConfigConverter<?> selected = resolve(type);
                if (selected == null) { return type; }
                Class<?> raw = rawClass(type);
                if (selected == BukkitConverters.SERIALIZABLE && !hasRegisteredAlias(raw)) { return type; }
                if (registered(raw) == null) {
                    if (Collection.class.isAssignableFrom(raw)) {
                        Type missing = missingType(ConversionTypes.argument(type, Collection.class, 0), visiting);
                        if (missing != null) { return missing; }
                    } else if (Map.class.isAssignableFrom(raw)) {
                        for (int index = 0; index < 2; index++) {
                            Type missing = missingType(ConversionTypes.argument(type, Map.class, index), visiting);
                            if (missing != null) { return missing; }
                        }
                    }
                }
                if (type instanceof ParameterizedType) {
                    for (Type argument : ((ParameterizedType) type).getActualTypeArguments()) {
                        Type missing = missingType(argument, visiting);
                        if (missing != null) { return missing; }
                    }
                } else if (type instanceof GenericArrayType) {
                    return missingType(((GenericArrayType) type).getGenericComponentType(), visiting);
                } else if (type instanceof Class<?> && ((Class<?>) type).isArray()) {
                    return missingType(((Class<?>) type).getComponentType(), visiting);
                }
            }
            return null;
        } finally { visiting.remove(type); }
    }

    @SuppressWarnings("unchecked")
    private static boolean hasRegisteredAlias(Class<?> raw) {
        // Delegated aliases may name a parent/factory, not the declared implementation class.
        String alias = ConfigurationSerialization.getAlias((Class<? extends ConfigurationSerializable>) raw);
        return ConfigurationSerialization.getClassByAlias(alias) != null;
    }

    private static String describe(Type type) {
        if (type instanceof Class<?>) { return ((Class<?>) type).getSimpleName(); }
        if (type instanceof ParameterizedType) {
            ParameterizedType generic = (ParameterizedType) type;
            List<String> arguments = new ArrayList<>();
            for (Type argument : generic.getActualTypeArguments()) { arguments.add(describe(argument)); }
            return describe(generic.getRawType()) + "<" + String.join(", ", arguments) + ">";
        }
        return type.getTypeName();
    }

    static Class<?> rawClass(Type type) { return ConversionTypes.raw(type); }

    /**
     * Converts a Java value and enforces the storage plain-data boundary even for custom output.
     * @param value the Java value
     * @param type its declared type
     * @param file the module-relative file
     * @param path the whole keys
     * @return plain data
     * @throws ConversionException when conversion or plain-data validation fails
     */
    public Object toPlain(Object value, Type type, String file, List<String> path) throws ConversionException {
        return toPlain(value, type, file, path, null);
    }

    /**
     * Converts a document value through this registry.
     * @param plain the document value
     * @param type the declared Java type
     * @param file the module-relative file
     * @param path the whole keys
     * @param <T> the result type
     * @return the converted value
     * @throws ConversionException on a root conversion failure
     */
    public <T> T fromPlain(Object plain, Type type, String file, List<String> path) throws ConversionException {
        return this.<T>fromPlainResult(plain, type, file, path).value();
    }

    /**
     * Converts with an internal diagnostic collector shared by every nested context.
     * @param plain the document value
     * @param type the declared type
     * @param file the module-relative file
     * @param path the whole keys
     * @param <T> the result type
     * @return the value and all collected nested failures
     * @throws ConversionException on a scalar-root failure
     */
    public <T> ConversionResult<T> fromPlainResult(Object plain, Type type, String file, List<String> path)
            throws ConversionException {
        return fromPlainResult(plain, type, file, path, null);
    }

    /**
     * Converts a Java value to plain data through the converter registry.
     * @param value Java value
     * @param type declared type
     * @param file configuration file
     * @param path whole keys
     * @param entry annotation, or null; registry conversion either way
     * @return plain data
     * @throws ConversionException on conversion failure
     */
    public Object toPlain(Object value, Type type, String file, List<String> path, ConfigEntry entry)
            throws ConversionException {
        return toPlainResult(value, type, file, path, entry).value();
    }

    /**
     * Internal write-planning bridge; inspection callers may discard the located omissions.
     * @param value Java value
     * @param type declared type
     * @param file configuration file
     * @param path whole keys
     * @param entry annotation, or null; registry conversion either way
     * @return plain value and collected nested omissions
     * @throws ConversionException on conversion failure
     */
    @ApiStatus.Internal
    public ConversionResult<Object> toPlainResult(Object value, Type type, String file, List<String> path, ConfigEntry entry)
            throws ConversionException {
        return toPlainResult(value, type, file, path, entry, null);
    }

    /**
     * Internal write-planning bridge that also takes the plain value the file holds at {@code path}.
     * @param value Java value
     * @param type declared type
     * @param file configuration file
     * @param path whole keys
     * @param entry annotation, or null; registry conversion either way
     * @param fileValue the plain value the file holds at {@code path}, or {@code null} when unknown
     * @return plain value and collected nested omissions
     * @throws ConversionException on conversion failure
     */
    @ApiStatus.Internal
    public ConversionResult<Object> toPlainResult(Object value, Type type, String file, List<String> path, ConfigEntry entry,
                                                  Object fileValue) throws ConversionException {
        List<ConversionFailure> failures = new ArrayList<>();
        Context ctx = new Context(this, file, path, type, failures, fileValue);
        Object plain = write(value, ctx);
        return new ConversionResult<>(plain, failures);
    }

    /**
     * File-key ambiguity scan: finds every typed map key that two or more of the file's own keys at one map level read
     * back to ({@code 1:} and {@code '01':} in a {@code Map<Integer, String>}), decided from the file's keys alone -
     * no Java value is involved, so a key the module removed or never held still counts. It follows the same descent
     * the writer uses (map entries by key text, list elements by index, only through declared map, collection and
     * array types that the generic converter writes) and indexes each map level with the same helper the writer's
     * binding uses, so the two never disagree. Only maps whose declared key type is neither {@code String} nor
     * {@code Object} are indexed; file keys that do not read as the key type are ignored. Reading a key is a probe and
     * adds no failure anywhere.
     *
     * @param type declared type of the setting
     * @param fileValue the plain value the file holds at {@code path}
     * @param file configuration file, for location
     * @param path whole keys of the setting, for location
     * @return the located path of every ambiguous typed key, ending in its first spelling in file order; key paths
     *         only, never a value; empty when there is none
     */
    @ApiStatus.Internal
    public List<List<String>> ambiguousFileKeys(Type type, Object fileValue, String file, List<String> path) {
        List<List<String>> found = new ArrayList<>();
        scanFileKeys(new Context(this, file, path, type, new ArrayList<>(), fileValue), found);
        return Collections.unmodifiableList(found);
    }

    /** Descends where the writer descends: only through declared types the generic converter writes. */
    private void scanFileKeys(Context ctx, List<List<String>> found) {
        Class<?> raw = rawClass(ctx.declaredType());
        if (registered(raw) != null || GenericConverters.resolveWrite(ctx.declaredType()) == null) { return; }
        if (ctx.fileValue instanceof Map<?, ?> && Map.class.isAssignableFrom(raw)) { scanFileMap(ctx, found); }
        else if (ctx.fileValue instanceof List<?>) { scanFileList(ctx, raw, found); }
    }

    /** Scans each list element by its index, where the declared type is an array or a collection. */
    private void scanFileList(Context ctx, Class<?> raw, List<List<String>> found) {
        Type element;
        if (raw.isArray()) { element = ConversionTypes.component(ctx.declaredType()); }
        else if (Collection.class.isAssignableFrom(raw)) { element = ConversionTypes.argument(ctx.declaredType(), Collection.class, 0); }
        else { return; }
        for (int index = 0; index < ((List<?>) ctx.fileValue).size(); index++) {
            scanFileKeys(ctx.child(Integer.toString(index), element), found);
        }
    }

    /** Reports this map level's ambiguous typed keys, then scans every entry's value by its file key text. */
    private void scanFileMap(Context ctx, List<List<String>> found) {
        Type keyType = ConversionTypes.argument(ctx.declaredType(), Map.class, 0);
        Type valueType = ConversionTypes.argument(ctx.declaredType(), Map.class, 1);
        for (List<String> spellings : GenericConverters.fileKeyIndex(ctx, keyType).values()) {
            if (heldInSeveralSpellings(spellings)) { found.add(ctx.child(spellings.get(0), keyType).path()); }
        }
        for (Object fileKey : ((Map<?, ?>) ctx.fileValue).keySet()) {
            scanFileKeys(ctx.child(String.valueOf(fileKey), valueType), found);
        }
    }

    private static boolean heldInSeveralSpellings(List<String> spellings) { return spellings.size() > 1; }

    /**
     * Converts a document value through the converter registry.
     * @param plain document value
     * @param type declared type
     * @param file configuration file
     * @param path whole keys
     * @param entry annotation, or null; registry conversion either way
     * @param <T> result type
     * @return converted value and failures
     * @throws ConversionException on conversion failure
     */
    public <T> ConversionResult<T> fromPlainResult(Object plain, Type type, String file, List<String> path, ConfigEntry entry)
            throws ConversionException {
        List<ConversionFailure> failures = new ArrayList<>();
        Context ctx = new Context(this, file, path, type, failures, null);
        T value = read(plain, ctx);
        return new ConversionResult<>(value, failures);
    }

    @SuppressWarnings({"unchecked", "PMD.NPathComplexity"})
    // Registered, section, generic and serializable write precedence must stay explicit.
    private Object write(Object value, Context ctx) throws ConversionException {
        if (value == null) { return null; }
        ConfigConverter<Object> converter = (ConfigConverter<Object>) registered(rawClass(ctx.declaredType()));
        if (converter == null && value instanceof ConfigurationSection && rawClass(ctx.declaredType()) == Object.class) {
            return ctx.writeTyped(value, value.getClass());
        }
        if (converter == null && value instanceof ConfigurationSection) {
            try {
                Object result = PlainNormalizer.normalize(value, ctx);
                PlainData.requirePlain(ctx.path(), result);
                return result;
            } catch (RuntimeException failure) { throw ctx.failure(failure.getMessage(), failure); }
        }
        if (converter == null) { converter = (ConfigConverter<Object>) GenericConverters.resolveWrite(ctx.declaredType()); }
        if (converter == null) { converter = (ConfigConverter<Object>) resolve(ctx.declaredType()); }
        if (converter == null) { throw ctx.failure("No config converter for " + ctx.declaredType().getTypeName(), null); }
        return invokeWrite(converter, value, ctx);
    }

    private Object invokeWrite(ConfigConverter<Object> converter, Object value, Context ctx) throws ConversionException {
        try {
            Object result = converter.toPlain(value, ctx);
            PlainData.requirePlain(ctx.path(), result);
            return result;
        } catch (RuntimeException e) { throw ctx.failure(e.getMessage(), e); }
    }

    @SuppressWarnings("unchecked")
    private <T> T read(Object plain, Context ctx) throws ConversionException {
        if (plain == null) {
            if (rawClass(ctx.declaredType()).isPrimitive()) { throw ctx.failure("Null cannot be assigned to a primitive", null); }
            return null;
        }
        ConfigConverter<Object> converter = (ConfigConverter<Object>) resolve(ctx.declaredType());
        if (converter == null) { throw ctx.failure("No config converter for " + ctx.declaredType().getTypeName(), null); }
        return invokeRead(converter, plain, ctx);
    }

    @SuppressWarnings("unchecked")
    private <T> T invokeRead(ConfigConverter<?> converter, Object plain, Context ctx) throws ConversionException {
        try { return (T) converter.fromPlain(plain, ctx); }
        catch (RuntimeException e) { throw ctx.failure(e.getMessage(), e); }
    }

    private Object readSerializable(Object plain, Class<? extends ConfigurationSerializable> factory, Context ctx)
            throws ConversionException {
        ConfigConverter<?> custom = registered(factory);
        Type declared = custom == null ? ConfigurationSerializable.class : factory;
        Context located = new Context(this, ctx.file, ctx.path, declared, ctx.failures, null);
        return invokeRead(custom == null ? BukkitConverters.SERIALIZABLE : custom, plain, located);
    }

    private static final class Registration {
        private final ConfigConverter<?> converter;
        private final boolean exact;
        private Registration(ConfigConverter<?> converter, boolean exact) {
            this.converter = converter;
            this.exact = exact;
        }
    }

    private static final class Prepared {
        private final ConverterRegistry registry;
        private final Set<String> packages;
        // Guarded by MODULES; no cached selection retains its weak module key.
        private final Map<ClassLoader, Map<String, Set<Class<?>>>> configClasses;
        private Prepared(ConverterRegistry registry, Set<String> packages,
                Map<ClassLoader, Map<String, Set<Class<?>>>> configClasses) {
            this.registry = registry;
            this.packages = Collections.unmodifiableSet(new LinkedHashSet<>(packages));
            this.configClasses = configClasses;
        }
    }

    /**
     * Outcome of {@link Context#probe}: whether the read succeeded without any failure, and the value it read. A probe
     * never records a failure in the conversion that ran it.
     */
    @ApiStatus.Internal
    public static final class Probe {
        private static final Probe FAILED = new Probe(false, null);
        private final boolean succeeded;
        private final Object value;
        private Probe(boolean succeeded, Object value) {
            this.succeeded = succeeded;
            this.value = value;
        }
        private static Probe read(Object value) { return new Probe(true, value); }
        /** @return whether the plain value read as the declared type without any failure */
        public boolean succeeded() { return succeeded; }
        /** @return the value read; {@code null} when the probe failed */
        public Object value() { return value; }
    }

    @ApiStatus.Internal
    public static final class Context implements ConversionContext {
        private final ConverterRegistry registry;
        private final String file;
        private final List<String> path;
        private final Type type;
        private final List<ConversionFailure> failures;
        /**
         * The plain value the file holds at {@link #path}, or {@code null} when unknown. Writes carry it so a typed
         * map key can be written under the file's own key text; reads never use it.
         */
        private final Object fileValue;
        /**
         * The entries of the file map at this location by their key text, first in map order; built once, on the first
         * lookup that misses an exact key, so binding every key of a map visits its file entries once, not once per key
         * (PR #687 local Codex run 2).
         */
        private Map<String, Object> fileEntriesByText;
        private Context(ConverterRegistry registry, String file, List<String> path, Type type,
                        List<ConversionFailure> failures, Object fileValue) {
            this.registry = registry;
            this.file = file;
            this.path = Collections.unmodifiableList(new ArrayList<>(path));
            this.type = type;
            this.failures = failures;
            this.fileValue = fileValue;
        }
        /**
         * Applies the ordinary registered hierarchy before delegate-aware Bukkit fallback.
         * @param plain nested tagged map
         * @param factory registered alias factory
         * @return hydrated value
         * @throws ConversionException on alias conversion failure
         */
        public Object readSerializable(Object plain, Class<? extends ConfigurationSerializable> factory)
                throws ConversionException {
            return registry.readSerializable(plain, factory, this);
        }

        @Override public String file() { return file; }
        @Override public List<String> path() { return path; }
        @Override public Type declaredType() { return type; }
        @Override public Object toPlain(Object nested) throws ConversionException {
            return registry.write(nested, new Context(registry, file, path,
                    nested == null ? Object.class : nested.getClass(), failures, fileValue));
        }
        @Override public <V> V fromPlain(Object nested, Type declared) throws ConversionException {
            return registry.read(nested, new Context(registry, file, path, declared, failures, null));
        }
        /**
         * @param value nested Java value
         * @param declared nested type
         * @return plain data
         * @throws ConversionException on failure
         */
        public Object writeTyped(Object value, Type declared) throws ConversionException {
            return registry.write(value, new Context(registry, file, path, declared, failures, fileValue));
        }
        /**
         * @param value nested plain value
         * @param declared nested type
         * @param <V> result type
         * @return converted value
         * @throws ConversionException on failure
         */
        public <V> V readTyped(Object value, Type declared) throws ConversionException {
            return registry.read(value, new Context(registry, file, path, declared, failures, null));
        }
        /**
         * The nested context carries the file's value at the nested location: the entry under {@code segment} when
         * the file value is a map, the element at that index when it is a list and {@code segment} is an index, else
         * none.
         * @param segment whole key or index
         * @param declared nested type
         * @return nested context
         */
        public Context child(String segment, Type declared) {
            List<String> childPath = new ArrayList<>(path);
            childPath.add(segment);
            return new Context(registry, file, childPath, declared, failures, fileEntry(segment));
        }
        /**
         * @return the plain value the file holds at this context's location, or {@code null} when unknown; a probe and
         *         every read carry none
         */
        @ApiStatus.Internal
        public Object fileValue() { return fileValue; }
        /**
         * Reads {@code plain} as {@code declared} through the same registry path the loader uses, at this context's
         * location, without recording anything in this conversion's failure list: a refusal, or any nested omission,
         * goes to a throw-away list and makes the probe fail. Used to check that a map key's text reads back to the
         * key it was written from, and to index the keys a file holds.
         *
         * @param plain document value to read
         * @param declared type to read it as
         * @return the read value, or a failed probe; never throws a conversion failure
         */
        @ApiStatus.Internal
        public Probe probe(Object plain, Type declared) {
            List<ConversionFailure> discarded = new ArrayList<>();
            try {
                Object value = registry.read(plain, new Context(registry, file, path, declared, discarded, null));
                return discarded.isEmpty() ? Probe.read(value) : Probe.FAILED;
            } catch (ConversionException | RuntimeException refused) {
                return Probe.FAILED;
            }
        }
        /**
         * @param raw refused input
         * @param cause failure at its original nested location
         */
        public void record(Object raw, ConversionException cause) { failures.add(new ConversionFailure(raw, cause)); }
        /**
         * @param reason failure description
         * @param cause underlying failure
         * @return checked located failure
         */
        public ConversionException failure(String reason, Throwable cause) {
            return new ConversionException(reason, file, path, type, cause);
        }

        /**
         * The file's value under {@code segment}: the entry whose key is exactly that text, else the first entry in map
         * order whose key reads as that text, through the index built once per map.
         */
        private Object fileEntry(String segment) {
            if (fileValue instanceof Map<?, ?>) {
                Map<?, ?> entries = (Map<?, ?>) fileValue;
                if (entries instanceof HashMap<?, ?> && entries.containsKey(segment)) { return entries.get(segment); }
                if (fileEntriesByText == null) { fileEntriesByText = entriesByText(entries); }
                return fileEntriesByText.get(segment);
            }
            if (fileValue instanceof List<?> && segment.matches("\\d{1,9}")) {
                List<?> elements = (List<?>) fileValue;
                int index = Integer.parseInt(segment);
                return index < elements.size() ? elements.get(index) : null;
            }
            return null;
        }

        /** {@code entries} by key text ({@code String.valueOf}), keeping the first entry in map order for each text. */
        private static Map<String, Object> entriesByText(Map<?, ?> entries) {
            Map<String, Object> byText = new HashMap<>();
            for (Map.Entry<?, ?> entry : entries.entrySet()) {
                String text = String.valueOf(entry.getKey());
                if (!byText.containsKey(text)) { byText.put(text, entry.getValue()); }
            }
            return byText;
        }
    }
}
