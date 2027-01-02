package com.ultikits.ultitools.manager;

import static com.ultikits.ultitools.utils.ResourceHashSidecar.sha256;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardCopyOption.ATOMIC_MOVE;

import com.ultikits.ultitools.compat.FileChecks;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.StandardOpenOption;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.logging.Logger;
import java.util.zip.ZipInputStream;
import org.jetbrains.annotations.ApiStatus;

/**
 * Restores only the local data identified by an update's durable backup hash, before opening stores.
 * @since 7.17.0
 */
@ApiStatus.Internal
@ApiStatus.Experimental
public final class StepRestore {
    private static final String PIN = "upm.pin";
    private static final String JOURNAL = ".ultitools-journal";

    private StepRestore() { }

    private static Path directory(Path core, String module, String hash) throws IOException {
        if (!hash.matches("[a-f0-9]{64}")) {
            throw new IOException("Invalid data backup identifier");
        }
        Path root = checked(core.resolve("step-backups"));
        Path home = checked(root.resolve(sha256(("module:" + module).getBytes(StandardCharsets.UTF_8))));
        return checked(home.resolve("saved-" + hash));
    }

    private static Path checked(Path path) throws IOException {
        if (Files.isSymbolicLink(path)) {
            throw new IOException("Replace the symbolic link at " + path + " with the actual file or directory.");
        }
        return path;
    }

    private static StepBackup verified(Path core, String module, String hash) throws IOException {
        var backup = StepBackup.read(directory(core, module, hash), "module:" + module);
        if (backup == null) {
            throw new IOException("Missing or damaged data backup for " + module);
        }
        destination(core, module, backup.manifest());
        return backup;
    }

    private static Path destination(Path core, String module, StepBackup.Manifest manifest) throws IOException {
        boolean json = "json".equals(manifest.store());
        Path parent = checked(core.toAbsolutePath().normalize().resolve(json ? "data" : "sqliteDB"));
        Path live = parent.resolve(json ? module : module + ".db");
        if (module.isBlank() || module.contains("/") || module.contains("\\") || !live.equals(live.normalize())
                || !parent.equals(live.getParent()) || !live.toString().equals(manifest.source())) {
            throw new IOException("Unexpected data path for " + module);
        }
        return checked(live);
    }

    /**
     * Keeps the verified copy outside ordinary retention until a durable decision.
     * @since 7.17.0
     */
    @ApiStatus.Experimental
    public static void pin(Path core, String module, String hash) throws IOException {
        Path dir = verified(core, module, hash).directory();
        Files.createFile(dir.resolve(PIN));
        SnapshotFolder.forceDirectory(dir);
    }

    /**
     * Releases retention after commit or completed restoration. Cleanup cannot reverse the decision.
     * @since 7.17.0
     */
    @ApiStatus.Experimental
    public static void release(Path core, String module, String hash) {
        try {
            Files.deleteIfExists(checked(directory(core, module, hash).resolve(PIN)));
        } catch (IOException e) {
            Logger.getLogger(StepRestore.class.getName()).warning("Could not unpin data for " + module + ": " + e);
        }
    }

    /**
     * Rebuilds from the verified copy on each interruption. The old JAR is still outside the loader.
     * @since 7.17.0
     */
    @ApiStatus.Experimental
    public static void restore(Path core, String module, String hash, Runnable afterIsolation) throws IOException {
        var backup = verified(core, module, hash);
        Path live = destination(core, module, backup.manifest());
        Path quarantine = checked(live.resolveSibling(".step-rollback-" + hash));
        Files.createDirectories(quarantine);
        try (var channel = FileChannel.open(quarantine.resolve(".restore.lock"), StandardOpenOption.WRITE,
                StandardOpenOption.CREATE, NOFOLLOW_LINKS); var lock = channel.tryLock()) {
            if (lock == null) {
                throw new IOException("Restore in progress at " + quarantine);
            }
            Logger.getLogger(StepRestore.class.getName()).warning("Restoring pre-update data for " + module
                    + ". Large datasets may take tens of seconds. Do not stop the server.");
            restoreLocked(backup, live, quarantine, afterIsolation);
        }
        Logger.getLogger(StepRestore.class.getName()).warning("Restored pre-update data for " + module
                + ". Converted files retained in " + quarantine);
    }

    private static Path prepareScratch(Path quarantine) throws IOException {
        // Only this unpublished scratch copy is disposable. Never sweep a previously live file or sidecar.
        Path next = checked(quarantine.resolve("next"));
        Path scratch = checked(quarantine.resolve(".scratch"));
        if (FileChecks.notExists(scratch, NOFOLLOW_LINKS) && FileChecks.notExists(next, NOFOLLOW_LINKS)) {
            Files.createFile(scratch);
        }
        if (!Files.isRegularFile(scratch, NOFOLLOW_LINKS)) {
            throw new IOException("Unrecognized restore files at " + quarantine);
        }
        SnapshotFolder.deleteTree(next);
        return next;
    }

    private static void restoreLocked(StepBackup backup, Path live, Path quarantine, Runnable afterIsolation)
            throws IOException {
        Path original = checked(quarantine.resolve("converted"));
        Path next = prepareScratch(quarantine);
        boolean json = "json".equals(backup.manifest().store());
        if (json) {
            rebuildJson(backup, FileChecks.notExists(original, NOFOLLOW_LINKS) ? live : original, next);
        } else {
            prepareDatabase(backup, next);
            for (String suffix : List.of("-wal", "-shm", "-journal")) {
                isolate(live.resolveSibling(live.getFileName() + suffix), quarantine.resolve("converted" + suffix), false);
            }
        }
        if (!FileChecks.notExists(next, NOFOLLOW_LINKS)) {
            forceRestoredFiles(next);
        }
        // Preserve the first tree across retries, including non-row files that are absent from the ZIP.
        if (!FileChecks.notExists(live, NOFOLLOW_LINKS)) {
            // A crash after publication but before recording it leaves the restored files in place.
            if (Files.exists(original, NOFOLLOW_LINKS) && sameContents(live, next)) {
                SnapshotFolder.deleteTree(next);
                return;
            }
            Path target = FileChecks.notExists(original, NOFOLLOW_LINKS) ? original
                    : Files.createTempDirectory(quarantine, "previous-").resolve("data");
            isolate(live, target, json);
        }
        SnapshotFolder.forceDirectory(live.getParent());
        SnapshotFolder.forceDirectory(quarantine);
        afterIsolation.run();
        if (!FileChecks.notExists(next, NOFOLLOW_LINKS)) {
            Files.move(next, live, ATOMIC_MOVE);
            SnapshotFolder.forceDirectory(live.getParent());
        }
    }

    private static boolean sameContents(Path live, Path next) throws IOException {
        if (FileChecks.notExists(next, NOFOLLOW_LINKS)) {
            return false;
        }
        try (var before = Files.walk(live); var after = Files.walk(next)) {
            var files = before.toList();
            long liveCount = files.size();
            long restoredCount = after.count();
            if (liveCount != restoredCount) {
                return false;
            }
            for (var file : files) {
                Path copy = next.resolve(live.relativize(checked(file)));
                if (Files.isDirectory(file, NOFOLLOW_LINKS) ? !Files.isDirectory(copy, NOFOLLOW_LINKS)
                        : !Files.isRegularFile(file, NOFOLLOW_LINKS) || !Files.isRegularFile(copy, NOFOLLOW_LINKS)
                        || Files.mismatch(file, copy) != -1) {
                    return false;
                }
            }
            return true;
        }
    }

    private static void forceRestoredFiles(Path next) throws IOException {
        try (var paths = Files.walk(next)) {
            for (Path path : paths.toList().reversed()) {
                if (Files.isDirectory(path, NOFOLLOW_LINKS)) {
                    SnapshotFolder.forceDirectory(path);
                } else {
                    // Windows needs a writable handle to flush. Copied companion files can be read-only.
                    var mode = Files.isWritable(checked(path)) ? StandardOpenOption.WRITE : StandardOpenOption.READ;
                    try (var channel = FileChannel.open(path, mode)) {
                        channel.force(true);
                    }
                }
            }
        }
    }

    private static void isolate(Path path, Path target, boolean directory) throws IOException {
        if (FileChecks.notExists(path, NOFOLLOW_LINKS)) {
            return;
        }
        if (directory ? !Files.isDirectory(path, NOFOLLOW_LINKS) : !Files.isRegularFile(path, NOFOLLOW_LINKS)) {
            throw new IOException("Unexpected file at " + path);
        }
        if (!FileChecks.notExists(target, NOFOLLOW_LINKS)) {
            throw new IOException("Already quarantined at " + target);
        }
        Files.move(path, target, ATOMIC_MOVE);
    }

    private static void prepareDatabase(StepBackup backup, Path next) throws IOException {
        if (backup.manifest().bytes() >= 0) {
            Files.copy(backup.directory().resolve("data.db"), next);
            if (!backup.manifest().hash().equals(sha256(next.toFile()))) {
                throw new IOException("Restored database failed verification");
            }
        }
    }

    private static void rebuildJson(StepBackup backup, Path current, Path next) throws IOException {
        if (backup.manifest().bytes() >= 0) {
            Files.createDirectory(next);
            try (var zip = new ZipInputStream(Files.newInputStream(backup.directory().resolve("data.zip")))) {
                for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                    Path path = Path.of(entry.getName());
                    if (path.isAbsolute() || !path.equals(path.normalize()) || !next.resolve(path).normalize().startsWith(next)
                            || path.startsWith(JOURNAL) || path.getNameCount() != (entry.isDirectory() ? 1 : 2)) {
                        throw new IOException("Unexpected JSON backup entry " + entry.getName());
                    }
                    if (entry.isDirectory()) {
                        Files.createDirectory(next.resolve(path));
                    } else {
                        Files.copy(zip, next.resolve(path));
                    }
                }
            }
        }
        if (!FileChecks.notExists(current, NOFOLLOW_LINKS)) {
            preserveExtras(current, next);
        }
    }

    private static void preserveExtras(Path current, Path next) throws IOException {
        try (var files = Files.walk(current)) {
            for (var path : files.toList()) {
                Path relative = current.relativize(checked(path));
                if (path.equals(current) || relative.startsWith(JOURNAL)) {
                    continue;
                }
                Path target = next.resolve(relative);
                if (Files.isDirectory(path, NOFOLLOW_LINKS)) {
                    if (relative.getNameCount() > 1) {
                        Files.createDirectories(target);
                    }
                } else if (!Files.isRegularFile(path, NOFOLLOW_LINKS)) {
                    throw new IOException("Unexpected JSON data file " + path);
                } else if (relative.getNameCount() != 2 || !path.toString().endsWith(".json")) {
                    Files.createDirectories(target.getParent());
                    Files.copy(path, target);
                }
            }
        }
    }
}
