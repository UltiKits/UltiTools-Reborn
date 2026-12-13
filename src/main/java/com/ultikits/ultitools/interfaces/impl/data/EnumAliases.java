package com.ultikits.ultitools.interfaces.impl.data;

import java.lang.reflect.Field;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonDeserializer;
import com.google.gson.annotations.JsonAdapter;
import com.google.gson.annotations.SerializedName;

/** SQL spellings of renamed enum constants, shared by row reads and equality conditions. */
final class EnumAliases {
    private EnumAliases() {
        // Only static helpers are needed.
    }

    static Map<String, Object> spellings(Class<?> type, Gson gson, GsonBuilder reader) {
        Map<String, Object> aliases = new LinkedHashMap<>();
        if (type.isAnnotationPresent(JsonAdapter.class)) {
            return aliases;
        }
        Map<String, String[]> alternates = declaredAlternates(type);
        if (alternates.isEmpty()) {
            return aliases;
        }

        addLiteralNames(type.getEnumConstants(), gson, alternates, aliases);
        new LinkedHashMap<>(aliases).forEach((plain, constant) -> {
            String json = gson.toJson(plain);
            // Single-column updates stored the complete JSON string, including quotes.
            aliases.putIfAbsent(json, constant);
            aliases.putIfAbsent(json.substring(1, json.length() - 1), constant);
        });

        // Passing a current name back through Gson's default adapter can resolve it to a
        // later constant's alternate. Use the same constant for reads and predicates.
        reader.registerTypeAdapter(type, (JsonDeserializer<Object>) (json, ignored, context) -> {
            Object constant = aliases.get(json.getAsString());
            return constant != null ? constant : gson.fromJson(json, type);
        });
        return aliases;
    }

    private static Map<String, String[]> declaredAlternates(Class<?> type) {
        Map<String, String[]> alternates = new LinkedHashMap<>();
        for (Field field : type.getDeclaredFields()) {
            SerializedName name = field.getAnnotation(SerializedName.class);
            if (field.isEnumConstant() && name != null && name.alternate().length > 0) {
                alternates.put(field.getName(), name.alternate());
            }
        }
        return alternates;
    }

    private static void addLiteralNames(Object[] constants, Gson gson, Map<String, String[]> alternates,
                                        Map<String, Object> aliases) {
        // Reserve every current name before considering alternates, regardless of declaration order.
        for (Object constant : constants) {
            aliases.put(gson.toJsonTree(constant).getAsString(), constant);
        }
        for (Object constant : constants) {
            String[] names = alternates.get(((Enum<?>) constant).name());
            if (names != null) {
                for (String plain : names) {
                    aliases.putIfAbsent(plain, constant);
                }
            }
        }
    }

    static boolean appendMatch(StringBuilder sql, List<Object> params, String column,
                               Map<String, Object> aliases, Object value, String binaryType) {
        Object canonical = value instanceof String ? aliases.get(value) : value;
        if (canonical == null || !aliases.containsValue(canonical)) {
            return false;
        }
        List<String> matches = aliases.entrySet().stream()
                .filter(entry -> canonical == entry.getValue()).map(Map.Entry::getKey).toList();
        // Compare the full bytes on both sides so the column collation cannot fold distinct names.
        String parameter = "CAST(? AS " + binaryType + ")";
        sql.append("CAST(").append(column).append(" AS ").append(binaryType).append(") IN (")
                .append(String.join(", ", Collections.nCopies(matches.size(), parameter))).append(')');
        params.addAll(matches);
        return true;
    }
}
