package com.ultikits.ultitools.manager;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
import com.ultikits.ultitools.manager.SnapshotFolder.Upgrade;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Remembers which version of the framework, of each module and of each external plugin last ran well, so that a start
 * can tell what changed. The file is rebuilt when it is missing or unreadable; its format is not promised.
 */
final class RunVersions {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    private final Path file;
    /** By owner, as in {@code snapshot.json}. An owner that is no longer installed stays. */
    private final Map<String, String> ranWell = new TreeMap<>();
    /** The changes for which a snapshot exists although their versions have not run well yet. */
    private final Map<String, String> saved = new TreeMap<>();

    private record Contents(Map<String, String> ranWell, Map<String, String> saved) { }

    RunVersions(Path file) {
        this.file = file;
        try {
            Contents read = Files.exists(file) ? GSON.fromJson(Files.readString(file), Contents.class) : null;
            if (read != null && read.ranWell() != null && read.saved() != null) {
                ranWell.putAll(read.ranWell());
                saved.putAll(read.saved());
            }
        } catch (IOException | JsonParseException unreadable) {
            // Without a record, all data counts as changed, and a snapshot is saved.
            ranWell.clear();
        }
    }

    /**
     * What this start runs in another version than the last start that ran well.
     *
     * @param installed the version of each owner at this start
     * @param withData  the owners that have data; one of these without a record counts, its old version unknown
     */
    List<Upgrade> changes(Map<String, String> installed, Set<String> withData) {
        List<Upgrade> changes = new ArrayList<>();
        new TreeMap<>(installed).forEach((owner, version) -> {
            String before = ranWell.get(owner);
            if (before == null ? withData.contains(owner) : !before.equals(version)) {
                changes.add(new Upgrade(owner, before, version));
            }
        });
        return changes;
    }

    /**
     * Whether an earlier start already saved the data for all these changes. A change that was undone is forgotten, so
     * trying it again later counts as new.
     */
    boolean savedFor(List<Upgrade> changes) throws IOException {
        if (saved.entrySet().removeIf(mark -> changes.stream().noneMatch(
                change -> change.owner().equals(mark.getKey()) && change.to().equals(mark.getValue())))) {
            write();
        }
        return changes.stream().allMatch(change -> change.to().equals(saved.get(change.owner())));
    }

    void markSaved(List<Upgrade> changes) throws IOException {
        changes.forEach(change -> saved.put(change.owner(), change.to()));
        write();
    }

    void markRanWell(Map<String, String> running) throws IOException {
        Map<String, String> before = new TreeMap<>(ranWell);
        ranWell.putAll(running);
        if (!before.equals(ranWell)) {
            write();
        }
    }

    private void write() throws IOException {
        Files.createDirectories(file.getParent());
        Path written = Files.writeString(file.resolveSibling(file.getFileName() + ".new"),
                GSON.toJson(new Contents(ranWell, saved)) + '\n');
        Files.move(written, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
    }
}
