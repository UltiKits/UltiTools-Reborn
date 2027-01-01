package com.ultikits.ultitools.abstracts;

import com.ultikits.ultitools.annotations.ConfigEntry;
import com.ultikits.ultitools.config.document.ConfigDocument;
import com.ultikits.ultitools.config.document.OwnedPaths;
import com.ultikits.ultitools.manager.ConfigManager;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.logging.Level;

/** A single startup's edits. Every decision uses the input document, never a newly inserted key. */
final class ConfigRenames {
    private final Map<Field, List<String>> copies = new LinkedHashMap<>();
    private final List<List<String>> removals = new ArrayList<>();
    private final List<String> blocked = new ArrayList<>();

    static List<String> previous(Field field) {
        return List.of(field.getAnnotation(ConfigEntry.class).previousPaths());
    }

    static List<String> names(Field field, String current) {
        List<String> names = new ArrayList<>();
        names.add(current);
        names.addAll(previous(field));
        return names;
    }

    /** A former scalar that is now a section ceases to be a setting as soon as the section exists. */
    static List<List<String>> oldKeys(Field field, String current, Function<String, List<List<String>>> readings,
                                      Function<List<String>, Object> value) {
        List<List<String>> found = new ArrayList<>();
        for (String name : previous(field)) {
            for (List<String> path : readings.apply(name)) {
                if (!current.startsWith(name + ".") || !(value.apply(path) instanceof Map)) { found.add(path); }
            }
        }
        return found;
    }

    static List<String> source(ConfigDocument read, Field field, String current) {
        var keys = read.readings(current);
        if (keys.isEmpty()) { keys = oldKeys(field, current, read::readings, read::get); }
        return keys.isEmpty() ? null : keys.getFirst();
    }

    void consider(AbstractConfigEntity entity, ConfigDocument read, Field field, boolean valid, BiConsumer<Level, String> log) {
        String current = entity.configSettings().fieldPath(field);
        var old = oldKeys(field, current, read::readings, read::get);
        if (old.isEmpty()) { return; }
        var held = read.readings(current);
        var first = old.getFirst();
        String name = String.join(".", first);
        for (var path : old) {
            String prefix = String.join(".", path) + ".";
            if (current.startsWith(prefix)) { blocked.add(prefix); }
        }
        if (log == null) { return; }
        String notice = ConfigEntityLoading.singleLineDiagnostic("'" + name + "' was renamed to '" + current + "'. ");
        boolean parent = current.startsWith(name + ".");
        boolean usable = valid && read.get(first) != null;
        if (held.isEmpty()) {
            if (parent) {
                log.accept(Level.WARNING, notice + "Keep the scalar for rollback or replace it with '" + current + ": <previous value>'.");
            } else if (usable) {
                copies.put(field, first);
                log.accept(Level.INFO, notice + "Using the previous setting. Keep its old key until the next start.");
            }
        } else if (usable && !parent && canRemove(read, first, held.getFirst())) {
            if (!ConfigManager.hasPreparedWrite(entity.configOwner, entity.configFilePath)) { removals.add(first); }
        } else {
            log.accept(Level.WARNING, notice + "The previous key is unused and has been kept.");
        }
        for (var extra : old.subList(1, old.size())) {
            log.accept(Level.WARNING, notice + "Also unused: '" + String.join(".", extra) + "'.");
        }
    }

    private static boolean canRemove(ConfigDocument read, List<String> from, List<String> to) {
        return ConfigEntitySettings.orderedEquals(read.get(from), read.get(to))
                && (read.blockCommentAsWritten(from).isEmpty() || read.blockCommentAsWritten(from).equals(read.blockCommentAsWritten(to)))
                && !read.hasValueComments(from);
    }

    boolean prepare(AbstractConfigEntity entity, ConfigDocument read, Map<Field, Object> inserted) {
        copies.forEach((field, path) -> inserted.put(field, read.get(path)));
        inserted.keySet().removeIf(field -> blocked.stream().anyMatch(entity.configSettings().fieldPath(field)::startsWith));
        return !inserted.isEmpty() || !removals.isEmpty();
    }

    void own(OwnedPaths.Builder builder, ConfigDocument read) {
        for (var path : removals) {
            List<String> parent = path.subList(0, path.size() - 1);
            // A block mapping that loses its last child has to become an explicit empty mapping.
            if (!parent.isEmpty() && read.get(parent) instanceof Map<?, ?> map
                    && map.keySet().stream().allMatch(key -> removes(parent, key))) {
                builder.value(parent);
            } else { builder.value(path); }
        }
    }

    private boolean removes(List<String> parent, Object key) {
        var path = new ArrayList<>(parent);
        path.add(String.valueOf(key));
        return removals.contains(path);
    }

    void apply(ConfigDocument candidate, ConfigDocument read, Map<Field, List<String>> at) {
        removals.forEach(candidate::remove);
        copies.forEach((field, from) -> {
            if (at.containsKey(field) && !read.blockComment(from).isEmpty()) {
                candidate.setFrameworkComment(at.get(field), read.blockComment(from));
            }
        });
    }
}
