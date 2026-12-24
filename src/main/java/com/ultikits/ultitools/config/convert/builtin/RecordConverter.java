package com.ultikits.ultitools.config.convert.builtin;

import com.google.common.reflect.TypeToken;
import com.ultikits.ultitools.annotations.ConfigEntry;
import com.ultikits.ultitools.config.convert.ConfigConverter;
import com.ultikits.ultitools.config.convert.ConversionContext;
import com.ultikits.ultitools.config.convert.ConversionException;
import com.ultikits.ultitools.config.convert.ConverterRegistry.Context;
import com.ultikits.ultitools.config.document.PlainData;
import java.lang.annotation.Annotation;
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
import net.bytebuddy.description.annotation.AnnotationDescription;
import net.bytebuddy.description.field.FieldDescription;
import net.bytebuddy.pool.TypePool;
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

    private RecordConverter() { }

    /**
     * One component of a record.
     * @param key the key it is stored under
     * @param field its backing field, which carries the annotations written on the component
     * @param type its declared type, with the record's type arguments applied
     */
    public record Component(String key, Field field, Type type) { }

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
        Set<String> keys = new HashSet<>();
        for (Component component : components(type)) {
            String name = "component '" + component.field().getName() + "' of record " + ConversionTypes.raw(type).getSimpleName();
            if (!keys.add(component.key())) {
                problems.add(name + " uses the key '" + component.key() + "' of another component");
            }
            if (component.key().contains(".") || "==".equals(component.key())) {
                problems.add(name + ": the path of a component is one key, without a dot, and not '=='");
            }
            ConfigEntry entry = component.field().getAnnotation(ConfigEntry.class);
            if (entry != null && (!entry.comment().isEmpty() || entry.previousComments().length > 0)) {
                problems.add(name + ": a comment on a component is not supported; describe the keys in the setting's comment");
            }
            if (component.field().getType().isPrimitive() && nullable.contains(component.field().getName())) {
                problems.add(name + " is @Nullable but a " + component.field().getType() + " cannot be null");
            }
        }
        return problems;
    }

    /**
     * The fields annotated {@code @Nullable}, from any package. The class file is read as well as the reflective view,
     * because {@code org.jetbrains.annotations.Nullable} is not visible to reflection.
     *
     * @param record a record class
     * @return the names of its nullable fields
     */
    public static Set<String> nullableFields(Class<?> record) {
        Set<String> names = new HashSet<>();
        for (Field field : record.getDeclaredFields()) {
            if (Stream.of(field.getAnnotations(), field.getAnnotatedType().getAnnotations()).flatMap(Stream::of)
                    .map(Annotation::annotationType).anyMatch(type -> "Nullable".equals(type.getSimpleName()))) {
                names.add(field.getName());
            }
        }
        TypePool.Resolution file = TypePool.Default.of(record.getClassLoader()).describe(record.getName());
        if (!file.isResolved()) { return names; }
        for (FieldDescription.InDefinedShape field : file.resolve().getDeclaredFields()) {
            for (AnnotationDescription annotation : field.getDeclaredAnnotations()) {
                if (annotation.getAnnotationType().getName().endsWith(".Nullable")) { names.add(field.getName()); }
            }
        }
        return names;
    }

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
            unknown.remove(component.key());
            Context child = ctx.child(component.key(), component.type());
            Object value = given.get(component.key());
            if (value != null) { values[index] = child.readWhole(value); }
            else if (!ctx.nullableFields(raw).contains(component.field().getName())) {
                throw child.failure(given.containsKey(component.key()) ? "a value is required here" : "this key is required", null);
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
            else if (!ctx.nullableFields(raw).contains(component.field().getName())) {
                throw child.failure("the component is null but not @Nullable", null);
            } else if (written.get(component.key()) != null) { written.remove(component.key()); }
        }
        return written;
    }
}
