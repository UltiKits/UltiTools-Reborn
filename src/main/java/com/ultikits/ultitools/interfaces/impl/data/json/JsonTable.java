package com.ultikits.ultitools.interfaces.impl.data.json;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import com.google.common.collect.MapMaker;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.ultikits.ultitools.abstracts.data.BaseDataEntity;

/**
 * The committed rows of one JSON table, shared by every entity class that maps it. Two classes map one table when a
 * module replaces a running copy of itself, because each copy has its own class loader, or when a module declares two
 * entity classes for it. Each class has its own {@link SimpleJsonDataOperator}, which reads the rows as that class.
 * <p>
 * <b>Rows.</b> A row is an instance of the class that wrote it last, and is never changed in place. Once a second class
 * opens the table ({@link #shared}), {@link #text} also holds the members of the row that its own class does not know:
 * a save replaces the members that the saving class writes and keeps the others. The saved members go last, so a class
 * that reads one field under two names finds the value that was stored last. While only one class uses the table there
 * are no texts. In either case, unknown enum names survive until explicitly replaced.
 * <p>
 * <b>Locks.</b> A thread takes the table lock ({@link JsonLockTable}) and then the checkpoint mutex, or the table lock,
 * then the commit gate, then the visibility lock. It loads no table and waits for no lock inside the store's operator
 * cache.
 */
final class JsonTable {
    /** The table's name in journal records: its directory's path relative to the identity root. */
    final String name;

    final Map<Object, BaseDataEntity<String>> rows = new ConcurrentHashMap<>();

    /**
     * Keys whose committed value (or absence) has changed since the last checkpoint that captured
     * them, each with the generation of its latest change. Written under the commit gate's read
     * side and the visibility write side; a checkpoint captures it under the gate's write side.
     */
    final Map<Object, Long> dirty = new ConcurrentHashMap<>();

    /** Files that no class has read. */
    final Set<File> unreadableFiles = ConcurrentHashMap.newKeySet();

    // Binding can supply defaults or convert an old representation. Until an explicit write
    // publishes the key, the cached entity cannot stand in for the file we read at open.
    final Set<Object> loadedFromDisk = ConcurrentHashMap.newKeySet();

    /** Whether a class has loaded the table. Changes under the table lock. */
    volatile boolean opened;

    /** Whether a second class has opened the table. Changes once, under the table lock. */
    volatile boolean shared;

    /** Last publication to this table, guarded by the visibility lock. */
    long revision;

    private final Map<Object, String> texts = new MapMaker().weakKeys().makeMap();

    final Map<Object, Map<String, JsonElement>> unknownNames = new MapMaker().weakKeys().makeMap();
    final Set<String> reportedNames = new HashSet<>();

    JsonTable(String name) {
        this.name = name;
    }

    /** Whether memory, and not the file, holds the current state of {@code key}. */
    boolean holds(Object key) {
        return rows.containsKey(key) || dirty.containsKey(key);
    }

    /** The JSON text that a journal record and the row's file hold for {@code row}. */
    String text(Object row) {
        String text = shared ? texts.get(row) : null;
        if (text != null) {
            return text;
        }
        var names = unknownNames.get(row);
        if (names == null) {
            return SimpleJsonDataOperator.GSON.toJson(row);
        }
        JsonObject tree = SimpleJsonDataOperator.TREES.toJsonTree(row).getAsJsonObject();
        names.forEach(tree::add);
        return SimpleJsonDataOperator.GSON.toJson(tree);
    }

    void keepNames(Object row, Object before, String column) {
        var names = unknownNames.get(before);
        if (names != null) {
            JsonObject own = SimpleJsonDataOperator.TREES.toJsonTree(row).getAsJsonObject();
            var kept = new LinkedHashMap<>(names);
            kept.keySet().removeIf(key -> key.equals(column) || (own.has(key) && !own.get(key).isJsonNull()));
            if (!kept.isEmpty()) {
                unknownNames.put(row, kept);
            }
        }
    }

    /**
     * Keeps the text of each of {@code some} rows that has none, while the class that wrote it is still loaded. The
     * file of an unchanged row can hold members that this class dropped.
     */
    void keepTexts(Map<Object, ? extends BaseDataEntity<String>> some, File directory) {
        some.forEach((key, row) -> {
            if (!texts.containsKey(row)) {
                texts.put(row, dirty.containsKey(key) ? text(row)
                        : fileText(new File(directory, key + JsonFileNames.EXTENSION), row));
            }
        });
    }

    private String fileText(File file, Object row) {
        try {
            String text = Files.readString(file.toPath());
            Objects.requireNonNull(SimpleJsonDataOperator.GSON.fromJson(text, JsonObject.class));
            return text;
        } catch (IOException | RuntimeException changedOutside) {
            return text(row);
        }
    }

    /** Keeps the text of an inserted row, which holds nothing of an earlier row with its id. */
    void keepText(Object row) {
        if (shared) {
            texts.put(row, text(row));
        }
    }

    /**
     * Keeps the text of {@code row}, which replaces {@code previous}: the members that the saving class does not write
     * stay as they are.
     *
     * @param before {@code previous} as the saving class reads it; a member that only this one has was cleared
     * @param column the updated member, or {@code null} to replace every member that the class writes. The class can
     *               write the field under another name, so the members whose value changed are replaced too.
     */
    void keepText(Object row, Object previous, Object before, String column) {
        keepNames(row, before, column);
        if (!shared) {
            return;
        }
        JsonObject text = SimpleJsonDataOperator.GSON.fromJson(text(previous), JsonObject.class);
        JsonObject own = SimpleJsonDataOperator.TREES.toJsonTree(row).getAsJsonObject();
        Set<String> replaced = new LinkedHashSet<>(own.keySet());
        JsonObject old = SimpleJsonDataOperator.TREES.toJsonTree(before).getAsJsonObject();
        replaced.addAll(old.keySet());
        if (column != null) {
            // As text: JSON trees compare some different numbers as equal.
            replaced.removeIf(member -> !member.equals(column)
                    && Objects.toString(own.get(member)).equals(Objects.toString(old.get(member))));
        }
        for (String member : replaced) {
            text.remove(member);
            if (own.has(member)) {
                text.add(member, own.get(member));
            }
        }
        unknownNames.getOrDefault(row, Map.of()).forEach(text::add);
        texts.put(row, SimpleJsonDataOperator.GSON.toJson(text));
    }
}
