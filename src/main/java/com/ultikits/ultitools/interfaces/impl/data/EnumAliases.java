package com.ultikits.ultitools.interfaces.impl.data;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.google.gson.Gson;
import com.google.gson.JsonPrimitive;
import com.google.gson.annotations.JsonAdapter;
import com.google.gson.annotations.SerializedName;

/** SQL spellings of renamed enum constants, shared by row reads and equality conditions. */
final class EnumAliases {
    private EnumAliases() {
    }

    static Map<String, String> spellings(Class<?> type, Gson gson) {
        Map<String, String> aliases = new LinkedHashMap<>();
        if (type.isAnnotationPresent(JsonAdapter.class)) {
            return aliases;
        }
        for (Field field : type.getDeclaredFields()) {
            SerializedName name = field.getAnnotation(SerializedName.class);
            if (!field.isEnumConstant() || name == null || name.alternate().length == 0) {
                continue;
            }
            List<String> names = new ArrayList<>(List.of(name.alternate()));
            names.add(name.value());
            for (String plain : names) {
                aliases.put(plain, name.value());
                String json = gson.toJson(plain);
                String escaped = json.substring(1, json.length() - 1);
                // Gson knows all literal names, including alternates declared on other constants.
                if (!escaped.equals(plain) && gson.fromJson(new JsonPrimitive(escaped), type) == null) {
                    aliases.put(escaped, name.value());
                }
            }
        }
        return aliases;
    }

    static boolean appendMatch(StringBuilder sql, List<Object> params, String column,
                               Map<String, String> aliases, Class<?> type, Object value, Gson gson) {
        String key = type.isInstance(value) ? gson.toJsonTree(value).getAsString()
                : value instanceof String text ? text : null;
        String canonical = aliases.get(key);
        if (canonical == null) {
            return false;
        }
        List<String> matches = aliases.entrySet().stream()
                .filter(entry -> canonical.equals(entry.getValue())).map(Map.Entry::getKey).toList();
        sql.append(column).append(" IN (").append(String.join(", ", Collections.nCopies(matches.size(), "?")))
                .append(')');
        params.addAll(matches);
        return true;
    }
}
