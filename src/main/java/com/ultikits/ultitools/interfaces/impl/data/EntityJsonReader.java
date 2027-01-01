package com.ultikits.ultitools.interfaces.impl.data;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

import org.jetbrains.annotations.ApiStatus;

import com.google.common.reflect.TypeToken;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonDeserializer;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonPrimitive;
import com.google.gson.annotations.JsonAdapter;
import com.google.gson.annotations.SerializedName;
import com.ultikits.ultitools.utils.ReflectionUtil;

/** Binds a fresh JSON object to an entity, consuming explicit nulls in Gson tree fields. */
@ApiStatus.Internal
public final class EntityJsonReader<T> {
    private static final Gson PLAIN = new Gson();
    private final Map<Field, Set<String>> enumFields = new LinkedHashMap<>();
    private final Class<T> type;
    private final Map<String, Field> treeFields = new LinkedHashMap<>();

    public EntityJsonReader(Class<T> type) {
        this.type = type;
        var entity = TypeToken.of(type);
        for (Field field : ReflectionUtil.getFields(type)) {
            if (excludedByDefault(field)) {
                continue;
            }
            if (JsonElement.class.isAssignableFrom(field.getType())) {
                treeFields.put(jsonName(field), field);
            }
            Class<?> raw = entity.resolveType(field.getGenericType()).getRawType();
            if (raw.isEnum() && !type.isAnnotationPresent(JsonAdapter.class)
                    && !raw.isAnnotationPresent(JsonAdapter.class) && !field.isAnnotationPresent(JsonAdapter.class)) {
                enumFields.put(field, jsonNames(field));
            }
        }
    }

    static boolean excludedByDefault(Field field) {
        return (field.getModifiers() & (Modifier.STATIC | Modifier.TRANSIENT)) != 0;
    }

    public static String jsonName(Field field) {
        SerializedName name = field.getAnnotation(SerializedName.class);
        return name == null ? field.getName() : name.value();
    }

    /** Every member name that is read into the field. */
    public static Set<String> jsonNames(Field field) {
        SerializedName name = field.getAnnotation(SerializedName.class);
        Set<String> names = new HashSet<>(name == null ? List.of() : List.of(name.alternate()));
        names.add(jsonName(field));
        return names;
    }

    /** The last matching member wins, even when it is an alternate or an explicit null. */
    public Map<Field, JsonElement> unknownNames(JsonObject row, T entity) {
        Map<Field, JsonElement> found = Map.of();
        for (var entry : enumFields.entrySet()) {
            if (ReflectionUtil.getFieldValue(entity, entry.getKey()) != null) {
                continue;
            }
            JsonElement last = row.entrySet().stream().filter(member -> entry.getValue().contains(member.getKey()))
                    .map(Map.Entry::getValue).reduce((first, next) -> next).orElse(null);
            if (last instanceof JsonPrimitive && !last.getAsString().isEmpty()) {
                if (found.isEmpty()) {
                    found = new LinkedHashMap<>();
                }
                found.put(entry.getKey(), last);
            }
        }
        return found;
    }

    /** Only diagnose a member if the entity binds without it and fails with that member alone. */
    @SuppressWarnings("PMD.AvoidCatchingGenericException") // A constructor or adapter may throw any runtime exception.
    public String failingMember(JsonObject row, Function<JsonObject, T> bind) {
        String member = null;
        try {
            bind.apply(new JsonObject());
            for (var entry : row.entrySet()) {
                member = entry.getKey();
                JsonObject single = new JsonObject();
                single.add(member, entry.getValue());
                bind.apply(single);
            }
        } catch (RuntimeException failure) {
            return member;
        }
        return null;
    }

    @ApiStatus.Internal
    public static final class OutOfRange extends JsonParseException {
        private static final long serialVersionUID = 1L;

        private OutOfRange() {
            super("Whole number outside the range of its field");
        }
    }

    /** Check numeric tokens before Gson's tree reader narrows them, preserving its other conversions. */
    public static GsonBuilder strictIntegers(GsonBuilder builder) {
        Map.of(long.class, 63, Long.class, 63, int.class, 31, Integer.class, 31,
                short.class, 15, Short.class, 15, byte.class, 7, Byte.class, 7).forEach((target, bits) -> {
            double limit = Math.scalb(1.0, bits);
            builder.registerTypeAdapter(target, (JsonDeserializer<Number>) (json, type, context) -> {
                if (json instanceof JsonPrimitive number && number.isNumber()) {
                    double size = Math.floor(Math.abs(number.getAsDouble()));
                    // Only at the boundary can double rounding hide which side a long is on.
                    if (size > limit || (size == limit && new BigDecimal(number.getAsString()).toBigInteger().bitLength() > bits)) {
                        throw new OutOfRange();
                    }
                }
                return PLAIN.fromJson(json, type);
            });
        });
        return builder;
    }

    public T read(Gson gson, JsonObject row) {
        return read(row, data -> gson.fromJson(data, type));
    }

    public T read(JsonObject row, Function<JsonObject, T> bind) {
        if (treeFields.isEmpty()) {
            return bind.apply(row);
        }
        // Gson reads JSON null as JsonNull, which cannot be assigned to JsonObject or JsonArray.
        // Omit those entries during binding, then clear only the explicitly null fields.
        List<Field> cleared = new ArrayList<>();
        treeFields.forEach((name, field) -> {
            if (row.get(name) instanceof JsonNull) {
                row.remove(name);
                cleared.add(field);
            }
        });
        T entity = bind.apply(row);
        for (Field field : cleared) {
            ReflectionUtil.setFieldValue(entity, field, null);
        }
        return entity;
    }
}
