package com.ultikits.ultitools.config.convert.builtin;

import com.google.common.reflect.TypeToken;
import com.ultikits.ultitools.annotations.ConfigEntry;
import com.ultikits.ultitools.config.BareNumber;
import com.ultikits.ultitools.config.convert.ConfigConverter;
import com.ultikits.ultitools.config.convert.ConversionContext;
import com.ultikits.ultitools.config.convert.ConversionException;
import com.ultikits.ultitools.config.convert.ConverterRegistry.Context;
import com.ultikits.ultitools.config.document.PlainData;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.lang.classfile.Attributes;
import java.lang.classfile.ClassFile;
import java.lang.classfile.FieldModel;
import java.lang.classfile.TypeAnnotation;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.RecordComponent;
import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import org.jetbrains.annotations.ApiStatus;

/**
 * Reads and writes a record as one map with a key per component (#1852). A record is read whole or not at all: a missing
 * key, a value of the wrong type anywhere below it, or a constructor that throws refuses the record, naming the component.
 * Keys no component declares are ignored on read and kept on write.
 */
@ApiStatus.Internal
@SuppressWarnings("PMD.AvoidAccessibilityAlteration") // A module's records need not be public.
public final class RecordConverter implements ConfigConverter<Object> {
    private static final RecordConverter INSTANCE = new RecordConverter();
    /** Kept in the record class itself, so it goes when the class loader of the module or plugin does. */
    private static final ClassValue<Set<String>> NULLABLE_FIELDS = new ClassValue<>() {
        @Override protected Set<String> computeValue(Class<?> record) { return Set.copyOf(readNullableFields(record)); }
    };

    private RecordConverter() { }

    /**
     * One component of a record.
     * @param key the key it is stored under
     * @param field its backing field, which carries the annotations written on the component
     * @param type its declared type, with the record's type arguments applied
     */
    public record Component(String key, Field field, Type type) {
        /** Names in read order, including this component's current key. */
        public List<String> names() {
            ConfigEntry entry = field.getAnnotation(ConfigEntry.class);
            if (entry == null || entry.previousPaths().length == 0) { return List.of(key); }
            List<String> names = new ArrayList<>();
            names.add(key);
            names.addAll(List.of(entry.previousPaths()));
            return names;
        }

        /** The file spelling of this component, or its current key when absent. */
        public String source(Map<?, ?> given) {
            return names().stream().filter(given::containsKey).findFirst().orElse(key);
        }
    }

    /**
     * @param type a declared type
     * @return this converter for a record that is not itself a collection or map, else {@code null}
     */
    public static ConfigConverter<?> resolve(Type type) {
        Class<?> raw = ConversionTypes.raw(type);
        return raw.isRecord() && !Collection.class.isAssignableFrom(raw) && !Map.class.isAssignableFrom(raw) ? INSTANCE : null;
    }

    /**
     * @param type a declared record type
     * @return its components in declaration order
     */
    public static List<Component> components(Type type) {
        Class<?> raw = ConversionTypes.raw(type);
        TypeToken<?> declared = TypeToken.of(ConversionTypes.bound(type));
        List<Component> components = new ArrayList<>();
        for (RecordComponent component : raw.getRecordComponents()) {
            Field field;
            try {
                field = raw.getDeclaredField(component.getName());
            } catch (NoSuchFieldException impossible) {
                throw new IllegalStateException("Record " + raw.getName() + " has no field " + component.getName(), impossible);
            }
            ConfigEntry entry = field.getAnnotation(ConfigEntry.class);
            components.add(new Component(entry == null || entry.path().isEmpty() ? component.getName() : entry.path(), field,
                    declared.resolveType(component.getGenericType()).getType()));
        }
        return components;
    }

    /**
     * @param type a declared record type
     * @return what makes the record's declaration unusable as a file format, each naming the component; empty when nothing does
     */
    public static List<String> declarationProblems(Type type) {
        List<String> problems = new ArrayList<>();
        Set<String> nullable = nullableFields(ConversionTypes.raw(type));
        Map<String, String> keys = new LinkedHashMap<>();
        for (Component component : components(type)) {
            String name = "component '" + component.field().getName() + "' of record " + ConversionTypes.raw(type).getSimpleName();
            for (String key : component.names()) {
                String other = keys.putIfAbsent(key, name);
                if (other != null) { problems.add(name + " uses the key '" + key + "' of another component: " + other); }
                if (key.contains(".") || "==".equals(key) || key.isEmpty()) {
                    problems.add(name + ": the path of a component is one key, without a dot, and not '=='");
                }
            }
            ConfigEntry entry = component.field().getAnnotation(ConfigEntry.class);
            if (entry != null && (!entry.comment().isEmpty() || entry.previousComments().length > 0)) {
                problems.add(name + ": a comment on a component is not supported; describe the keys in the setting's comment");
            }
            if (entry != null && entry.bareNumber() != BareNumber.REFUSED) {
                problems.add(name + ": bareNumber on a component is not supported; write the unit in the file");
            }
            if (component.field().getType().isPrimitive() && nullable.contains(component.field().getName())) {
                problems.add(name + " is @Nullable but a " + component.field().getType() + " cannot be null");
            }
        }
        return problems;
    }

    /**
     * The fields annotated {@code @Nullable}, from any package. The class file is read as well as the reflective view:
     * the annotation may be kept in the class file only, as {@code org.jetbrains.annotations.Nullable} is, and its class
     * need not exist on the server. It is read once per class, when the configuration is first checked, so a reload
     * after the plugin's JAR was replaced still answers.
     *
     * @param record a record class
     * @return the names of its nullable fields
     */
    public static Set<String> nullableFields(Class<?> record) { return NULLABLE_FIELDS.get(record); }

    private static Set<String> readNullableFields(Class<?> record) {
        Set<String> names = new HashSet<>();
        for (Field field : record.getDeclaredFields()) {
            if (Stream.of(field.getAnnotations(), field.getAnnotatedType().getAnnotations()).flatMap(Stream::of)
                    .anyMatch(annotation -> isNullable(annotation.annotationType().descriptorString()))) {
                names.add(field.getName());
            }
        }
        try (InputStream file = record.getResourceAsStream("/" + record.getName().replace('.', '/') + ".class")) {
            if (file == null) { return names; }
            for (FieldModel field : ClassFile.of().parse(file.readAllBytes()).fields()) {
                if (annotations(field).anyMatch(annotation -> isNullable(annotation.className().stringValue()))) {
                    names.add(field.fieldName().stringValue());
                }
            }
        } catch (IOException unreadable) {
            throw new UncheckedIOException("Cannot read the class file of record " + record.getName(), unreadable);
        }
        return names;
    }

    /** The annotations on the field and on its type itself, not on an element or type argument, visible at run time or not. */
    private static Stream<java.lang.classfile.Annotation> annotations(FieldModel field) {
        Stream<java.lang.classfile.Annotation> declared = Stream.concat(
                field.findAttribute(Attributes.runtimeVisibleAnnotations()).stream().flatMap(found -> found.annotations().stream()),
                field.findAttribute(Attributes.runtimeInvisibleAnnotations()).stream().flatMap(found -> found.annotations().stream()));
        Stream<TypeAnnotation> onTypes = Stream.concat(
                field.findAttribute(Attributes.runtimeVisibleTypeAnnotations()).stream().flatMap(found -> found.annotations().stream()),
                field.findAttribute(Attributes.runtimeInvisibleTypeAnnotations()).stream().flatMap(found -> found.annotations().stream()));
        return Stream.concat(declared, onTypes.filter(found -> found.targetPath().stream()
                .allMatch(step -> step.typePathKind() == TypeAnnotation.TypePathComponent.Kind.INNER_TYPE)).map(TypeAnnotation::annotation));
    }

    private static boolean isNullable(String descriptor) { return descriptor.endsWith("/Nullable;") || descriptor.endsWith("$Nullable;"); }

    @Override
    public Object fromPlain(Object plain, ConversionContext context) throws ConversionException {
        Context ctx = (Context) context;
        Class<?> raw = ConversionTypes.raw(ctx.declaredType());
        if (!(plain instanceof Map<?, ?> given)) { throw ctx.failure("Expected the keys of a " + raw.getSimpleName(), null); }
        List<Component> components = components(ctx.declaredType());
        Object[] values = new Object[components.size()];
        Set<Object> unknown = new HashSet<>(given.keySet());
        for (int index = 0; index < values.length; index++) {
            Component component = components.get(index);
            String key = component.source(given);
            unknown.remove(key);
            Context child = ctx.child(key, component.type());
            Object value = given.get(key);
            if (value != null || given.containsKey(key) && child.takesEmpty()) { values[index] = child.readWhole(value); }
            else if (!nullableFields(raw).contains(component.field().getName())) {
                throw child.failure(given.containsKey(key) ? "a value is required here" : "this key is required", null);
            }
        }
        for (Object key : unknown) {
            if (!PlainData.isPlain(given.get(key))) {
                throw ctx.child(String.valueOf(key), Object.class)
                        .failure("no component has this key, and its value could not be kept by a save; quote or remove it", null);
            }
        }
        Object built = construct(raw, components, values, ctx);
        ctx.located(built);
        return built;
    }

    private static Object construct(Class<?> raw, List<Component> components, Object[] values, Context ctx) throws ConversionException {
        try {
            Constructor<?> canonical = raw.getDeclaredConstructor(components.stream()
                    .map(component -> component.field().getType()).toArray(Class<?>[]::new));
            canonical.setAccessible(true);
            return canonical.newInstance(values);
        } catch (InvocationTargetException refused) {
            if (refused.getCause() instanceof Error error) { throw error; }
            throw ctx.failure(refused.getCause().getMessage(), refused.getCause());
        } catch (ReflectiveOperationException failure) {
            throw ctx.failure("Cannot construct " + raw.getSimpleName(), failure);
        }
    }

    /** Keys the file already holds keep their order, including those no component has; new ones follow in component order. */
    @Override
    public Object toPlain(Object value, ConversionContext context) throws ConversionException {
        Context ctx = (Context) context;
        Class<?> raw = ConversionTypes.raw(ctx.declaredType());
        Map<?, ?> file = ctx.fileValue() instanceof Map<?, ?> map ? map : Map.of();
        Map<String, Object> written = new LinkedHashMap<>();
        // Every key of the file first, so that a component written below keeps its place.
        file.forEach((key, held) -> { if (PlainData.isPlain(held)) { written.put(String.valueOf(key), PlainData.copy(held)); } });
        for (Component component : components(ctx.declaredType())) {
            Context child = ctx.child(component.key(), component.type());
            Object held;
            try {
                component.field().setAccessible(true);
                held = component.field().get(value);
            } catch (IllegalAccessException failure) {
                throw child.failure("Cannot read the component", failure);
            }
            if (held != null) { written.put(component.key(), child.writeWhole(held)); }
            else if (!nullableFields(raw).contains(component.field().getName())) {
                throw child.failure("the component is null but not @Nullable", null);
            } else if (component.names().stream().skip(1).anyMatch(file::containsKey)) {
                written.put(component.key(), null); // Mask a retained former value on the next read.
            } else if (written.get(component.key()) != null || child.takesEmpty()) { written.remove(component.key()); }
        }
        return written;
    }
}
