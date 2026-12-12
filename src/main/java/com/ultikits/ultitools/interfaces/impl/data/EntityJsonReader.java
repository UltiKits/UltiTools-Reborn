package com.ultikits.ultitools.interfaces.impl.data;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.jetbrains.annotations.ApiStatus;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.annotations.SerializedName;
import com.ultikits.ultitools.utils.ReflectionUtil;

/** Binds a fresh JSON object to an entity, consuming explicit nulls in Gson tree fields. */
@ApiStatus.Internal
public final class EntityJsonReader<T> {
    private final Class<T> type;
    private final Map<String, Field> treeFields = new LinkedHashMap<>();

    public EntityJsonReader(Class<T> type) {
        this.type = type;
        for (Field field : ReflectionUtil.getFields(type)) {
            if (JsonElement.class.isAssignableFrom(field.getType())
                    && (field.getModifiers() & (Modifier.STATIC | Modifier.TRANSIENT)) == 0) {
                SerializedName name = field.getAnnotation(SerializedName.class);
                treeFields.put(name == null ? field.getName() : name.value(), field);
            }
        }
    }

    public T read(Gson gson, JsonObject row) {
        if (treeFields.isEmpty()) {
            return gson.fromJson(row, type);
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
        T entity = gson.fromJson(row, type);
        for (Field field : cleared) {
            ReflectionUtil.setFieldValue(entity, field, null);
        }
        return entity;
    }
}
