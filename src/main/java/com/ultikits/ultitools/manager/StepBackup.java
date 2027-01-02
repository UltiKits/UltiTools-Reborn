package com.ultikits.ultitools.manager;

import static com.ultikits.ultitools.utils.ResourceHashSidecar.sha256;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardCopyOption.ATOMIC_MOVE;

import com.ultikits.ultitools.compat.FileChecks;

import com.google.gson.Gson;
import com.google.gson.JsonParseException;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.OverlappingFileLockException;
import java.nio.charset.StandardCharsets;
import java.nio.file.StandardOpenOption;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.logging.Logger;

/** A verified, immutable pre-conversion copy. The directory name authenticates the manifest against accidents. */
record StepBackup(Path directory, Manifest manifest) {
    private static final Gson JSON = new Gson();
    private static final String LIST = "manifest.json";
    private static final Logger LOG = Logger.getLogger(StepBackup.class.getName());

    record Manifest(int format, String owner, String store, String source, List<String> steps, int done,
                    long created, long bytes, String hash) { }

    interface Copy {
        void write(Path target) throws IOException, SQLException;
    }

    static StepBackup save(Path root, DataSnapshots.Source source, String store, List<String> steps, int done,
                           Copy copy) throws IOException, SQLException {
        return save(root, source, store, steps, done, copy, false);
    }

    static StepBackup save(Path root, DataSnapshots.Source source, String store, List<String> steps, int done,
                           Copy copy, boolean staged) throws IOException, SQLException {
        Path home = root.resolve(sha256(source.owner().getBytes(StandardCharsets.UTF_8)));
        for (Path path : List.of(root, home, source.path())) {
            if (Files.isSymbolicLink(path)) {
                throw new IOException("Replace the symbolic link at " + path + " with the actual file or directory.");
            }
        }
        Files.createDirectories(home);
        try (var channel = FileChannel.open(home.resolve(".copy.lock"), StandardOpenOption.CREATE,
                StandardOpenOption.WRITE, NOFOLLOW_LINKS); var lock = channel.tryLock()) {
            if (lock == null) {
                throw new IOException("Backup already in progress at " + home);
            }
            return saveLocked(home, source, store, steps, done, copy, staged);
        } catch (OverlappingFileLockException busy) {
            throw new IOException("Backup already in progress at " + home, busy);
        }
    }

    private static void cleanPartial(Path dir) throws IOException {
        if (!dir.getFileName().toString().matches("[.]partial-[0-9]+") || !Files.isDirectory(dir, NOFOLLOW_LINKS)) {
            return;
        }
        try (var files = Files.list(dir)) {
            if (files.anyMatch(p -> !Files.isRegularFile(p, NOFOLLOW_LINKS)
                    || !List.of(LIST, "data.db", "data.zip", "data.db-journal", "data.db-shm", "data.db-wal")
                    .contains(p.getFileName().toString()))) {
                return;
            }
        }
        SnapshotFolder.deleteTree(dir);
    }

    private static List<StepBackup> previous(Path home, String owner) throws IOException {
        var previous = new ArrayList<StepBackup>();
        try (var entries = Files.list(home)) {
            for (Path entry : entries.toList()) {
                cleanPartial(entry);
                var backup = read(entry, owner);
                if (backup != null) {
                    previous.add(backup);
                }
            }
        }
        previous.sort(Comparator.comparingLong(b -> b.manifest.created()));
        return previous;
    }

    private static StepBackup saveLocked(Path home, DataSnapshots.Source source, String store, List<String> steps,
                                         int done, Copy copy, boolean staged) throws IOException, SQLException {
        var previous = previous(home, source.owner());
        String path = source.path().toString();
        Path temp = Files.createTempDirectory(home, ".partial-");
        try {
            Path file = temp.resolve(filename(store));
            boolean absent = FileChecks.notExists(source.path(), NOFOLLOW_LINKS);
            if (!absent) {
                copy.write(file);
            }
            long created = previous.isEmpty() ? System.currentTimeMillis()
                    : Math.max(System.currentTimeMillis(), Math.incrementExact(previous.getLast().manifest.created()));
            var manifest = new Manifest(1, source.owner(), store, path, steps, done, created,
                    absent ? -1 : Files.size(file), absent ? "" : sha256(file.toFile()));
            SnapshotFolder.write(temp.resolve(LIST), JSON.toJson(manifest));
            SnapshotFolder.forceDirectory(temp);
            // A staged rollback records this path before any conversion and needs it to remain stable.
            Path result = home.resolve((staged ? "saved-" : "pending-") + sha256(temp.resolve(LIST).toFile()));
            Files.move(temp, result, ATOMIC_MOVE);
            SnapshotFolder.forceDirectory(home);
            StepBackup saved = read(result, source.owner());
            if (saved == null) {
                throw new IOException("Cannot verify " + result);
            }
            saved.prune(previous);
            LOG.info("Saved data step backup for " + source.owner() + " in " + result);
            return saved;
        } finally {
            if (Files.isDirectory(temp, NOFOLLOW_LINKS)) {
                SnapshotFolder.deleteTree(temp);
            }
        }
    }

    private static String filename(String store) {
        return "json".equals(store) ? "data.zip" : "data.db";
    }

    static StepBackup read(Path dir, String owner) throws IOException {
        Path list = dir.resolve(LIST);
        if (!Files.isDirectory(dir, NOFOLLOW_LINKS) || !Files.isRegularFile(list, NOFOLLOW_LINKS)
                || !dir.getFileName().toString().matches("(pending|saved)-[0-9a-f]{64}")
                || !dir.getFileName().toString().endsWith(sha256(list.toFile()))) {
            return null;
        }
        try {
            var data = JSON.fromJson(Files.readString(list), Manifest.class);
            if (data == null || data.format() != 1 || !owner.equals(data.owner())
                    || !("sqlite".equals(data.store()) || "json".equals(data.store())) || data.source() == null
                    || data.steps() == null || data.done() < 0 || data.done() >= data.steps().size()) {
                return null;
            }
            return verified(dir, data);
        } catch (JsonParseException invalid) {
            return null;
        }
    }

    private static StepBackup verified(Path dir, Manifest data) throws IOException {
        Path file = dir.resolve(filename(data.store()));
        boolean valid = data.bytes() == -1 ? "".equals(data.hash()) && FileChecks.notExists(file, NOFOLLOW_LINKS)
                : Files.isRegularFile(file, NOFOLLOW_LINKS) && data.bytes() == Files.size(file)
                && sha256(file.toFile()).equals(data.hash());
        return valid ? new StepBackup(dir, data) : null;
    }

    void finish() {
        String name = directory.getFileName().toString().replace("pending-", "saved-");
        try {
            Path saved = Files.move(directory, directory.resolveSibling(name), ATOMIC_MOVE);
            SnapshotFolder.forceDirectory(directory.getParent());
            LOG.info("Final data step backup for " + manifest.owner() + " in " + saved);
        } catch (IOException e) {
            throw new IllegalStateException("Cannot mark data step backup complete for " + manifest.owner(), e);
        }
    }

    // Preserve the first pre-upgrade state through consecutive failed attempts, but always copy current rows.
    private StepBackup firstAttempt(List<StepBackup> previous) {
        StepBackup first = this;
        for (var candidate : previous.reversed()) {
            var old = candidate.manifest;
            if (!candidate.directory.getFileName().toString().startsWith("pending-")
                    || !old.source().equals(manifest.source()) || !old.store().equals(manifest.store())
                    || !continues(old.steps(), manifest.steps())) {
                break;
            }
            first = candidate;
        }
        return first;
    }

    /** A fixed release can append steps before the retry. The shared steps still identify one series of attempts. */
    private static boolean continues(List<String> before, List<String> now) {
        int shared = Math.min(before.size(), now.size());
        return before.subList(0, shared).equals(now.subList(0, shared));
    }

    private void prune(List<StepBackup> previous) throws IOException {
        var first = firstAttempt(previous);
        int remove = previous.size() - 2;
        for (var backup : previous) {
            if (remove <= 0) {
                return;
            }
            if (backup.equals(first)) {
                continue;
            }
            Path dir = backup.directory;
            // Extra files (including a pin for an unfinished update) are never ours to remove.
            try (var files = Files.list(dir)) {
                if (files.count() != (backup.manifest.bytes() == -1 ? 1 : 2)) {
                    continue;
                }
            }
            Files.deleteIfExists(dir.resolve(filename(backup.manifest.store())));
            Files.delete(dir.resolve(LIST));
            Files.delete(dir);
            remove--;
        }
    }
}
