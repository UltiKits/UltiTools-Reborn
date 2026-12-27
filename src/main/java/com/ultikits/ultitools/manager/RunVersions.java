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
import java.util.Objects;
import java.util.TreeMap;
import org.jetbrains.annotations.Nullable;

/**
 * Remembers with which versions the data of each module, of each external plugin and of the framework was last used by a
 * start that ran well. The file is rebuilt when it is missing or unreadable; its format is not promised.
 */
final class RunVersions {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    private final Path file;
    /** By owner, as in {@code snapshot.json}. An owner that is no longer installed stays. */
    private final Map<String, Versions> ranWell = new TreeMap<>();
    /** The versions for which a snapshot exists although they have not run well yet. */
    private final Map<String, Versions> saved = new TreeMap<>();

    /** The version of a module or plugin, and that of the framework it ran on. */
    record Versions(@Nullable String own, String framework) { }

    private record Contents(Map<String, Versions> ranWell, Map<String, Versions> saved) { }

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

    /** What differs from the last start that ran well; the old version is {@code null} if there is no record. */
    synchronized List<Upgrade> changes(String owner, Versions now) {
        Versions before = ranWell.get(owner);
        List<Upgrade> changes = new ArrayList<>();
        if (before == null || !Objects.equals(before.own(), now.own())) {
            changes.add(new Upgrade(owner, before == null ? null : before.own(), now.own()));
        }
        if (before != null && !SnapshotFolder.FRAMEWORK.equals(owner) && !Objects.equals(before.framework(), now.framework())) {
            changes.add(new Upgrade(SnapshotFolder.FRAMEWORK, before.framework(), now.framework()));
        }
        return changes;
    }

    /**
     * Whether an earlier start already saved the data for the change to these versions. A change that was undone is
     * forgotten, so trying it again later counts as new.
     */
    synchronized boolean isSaved(String owner, Versions now) throws IOException {
        if (now.equals(ranWell.get(owner)) && saved.remove(owner) != null) {
            write();
        }
        return now.equals(saved.get(owner));
    }

    /** Whether what is marked now will be known at the next start. */
    synchronized boolean isWritable() {
        try {
            write();
            return true;
        } catch (IOException blocked) {
            return false;
        }
    }

    synchronized void markSaved(String owner, Versions now) throws IOException {
        saved.put(owner, now);
        write();
    }

    synchronized void markRanWell(Map<String, Versions> running) throws IOException {
        Map<String, Versions> before = new TreeMap<>(ranWell);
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
