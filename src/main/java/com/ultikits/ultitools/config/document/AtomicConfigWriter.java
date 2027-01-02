package com.ultikits.ultitools.config.document;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.AccessDeniedException;
import java.nio.file.FileSystemException;
import java.nio.file.CopyOption;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.NoSuchFileException;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.FileAttribute;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import java.security.SecureRandom;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.regex.Pattern;

import com.ultikits.ultitools.compat.FileChecks;
import com.ultikits.ultitools.compat.ScopedValue;
import com.ultikits.ultitools.utils.WindowsMoveRetry;
import org.jetbrains.annotations.ApiStatus;

/**
 * The legacy internal configuration publisher, retaining its atomic/backed in-place policy.
 * <p>
 * Normally the new UTF-8 text is written to a same-directory temporary file with the target's POSIX
 * permissions, forced to disk, and atomically moved over the target. Eligible atomic-replace failures
 * (unsupported atomic moves, EBUSY or EXDEV) and temporary-creation permission/read-only refusals use a
 * narrow fallback: exclusively create a backup named {@code <file name>.ultitools-backup-<16 lower-case hex>},
 * copy and force the old content, then overwrite and force the existing target in place. A backup this server
 * run already recorded for the same target, whose bytes still match the record, is refreshed through a forced
 * same-directory temporary and atomic replacement before the target is opened. A complete forced backup
 * remains until the next successful strict UTF-8 load, which deletes it only while its bytes still match what
 * the writer recorded; any other file of that pattern is kept and named once at INFO. Each fallback attempt
 * logs its path, cause and outcome.
 * <p>
 * <b>Why it cannot overwrite operator content.</b> The writer reads, writes or deletes only the target it was
 * given and names of its own two patterns, {@code <file name>.tmp-<16 lower-case hex>} and the backup pattern
 * above; an operator's {@code <file>.bak}, or any other name, is never touched (UltiKits/UltiTools-Reborn#601).
 * <p>
 * Before the in-place target is opened, failures leave its bytes unchanged. Once it is open, a failure (a write
 * that stops part-way, a failed force or close) puts the target back before the failure is reported: the bytes the
 * target held immediately before - exactly what the forced backup holds - are written back in place, the same way,
 * because the atomic move this fallback stands in for was refused; the backup is then removed, so the target holds
 * its previous bytes when the {@code IOException} reaches the caller (UltiKits/UltiTools-Reborn#622). If putting it
 * back fails too, one SEVERE names the target and the backup (never content), the backup is kept and no later load
 * deletes it, and the failure is a {@link RestoreFailedException}: the target may hold part of the new content. A
 * symbolic link stays a link: writes and backup cleanup use its resolved target.
 * Stale temporary files are cleaned on load; live staged writes are protected. The atomic path copies only
 * POSIX permission bits, not ownership, ACLs or extended attributes. Directory syncing is best effort.
 * This remains a framework-internal writer for config files. A module explicitly choosing strict complete YAML
 * publication instead uses {@link com.ultikits.ultitools.config.CrashSafeYamlFiles} (6.4.0, #545), with its narrower
 * POSIX/metadata support contract and no in-place fallback. That opt-in path does not change this writer's behavior.
 *
 * @since 6.3.0
 */
@ApiStatus.Internal
public final class AtomicConfigWriter {

    private static final Logger LOGGER = Logger.getLogger(AtomicConfigWriter.class.getName());
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String TEMPORARY_INFIX = ".tmp-";
    private static final String BACKUP_INFIX = ".ultitools-backup-";
    private static final Pattern TEMPORARY_SUFFIX = Pattern.compile("[0-9a-f]{16}");
    private static final Set<Path> LIVE_TEMPORARIES = new HashSet<>();
    /** Serializes replacement and successful-load backup cleanup within this JVM. */
    static final Object WRITE_LOAD_LOCK = new Object();
    /** The backup this server run created for each target (resolved path), with its SHA-256; guarded by WRITE_LOAD_LOCK. */
    private static final Map<Path, RecordedBackup> BACKUPS = new HashMap<>();
    /** Backups of the framework's pattern already named at INFO this server run; guarded by WRITE_LOAD_LOCK. */
    private static final Set<Path> NAMED_LEFTOVERS = new HashSet<>();
    private static final FileOperations FILES = new FileOperations() {
    };
    /** The real file operations, for {@link ConfigDocument#load(Path)}. */
    static final FileOperations FILES_FOR_LOAD = FILES;

    // The directory index is discarded when this registration, commit or reload returns, including on failure.
    private static final ScopedValue<Map<Path, Map<String, List<Path>>>> MAINTENANCE = ScopedValue.newInstance();

    /** Shares one directory listing across the loads in a manager operation. File contents are never cached. */
    @ApiStatus.Internal
    public static void withDirectoryMaintenance(Runnable operation) {
        if (MAINTENANCE.isBound()) { operation.run(); }
        else { ScopedValue.where(MAINTENANCE, new HashMap<>()).run(operation); }
    }

    private static List<Path> candidates(Path destination, String infix) throws IOException {
        Path directory = destination.getParent();
        if (directory == null) { return List.of(); }
        String name = destination.getFileName().toString();
        if (!MAINTENANCE.isBound()) {
            List<Path> matches = new ArrayList<>();
            try (var entries = Files.newDirectoryStream(directory, entry ->
                    infix.equals(TEMPORARY_INFIX) ? isTemporaryOf(name, entry.getFileName().toString())
                            : isBackupOf(name, entry.getFileName().toString()))) {
                entries.forEach(matches::add);
            }
            return matches;
        }
        var directories = MAINTENANCE.get();
        var index = directories.get(directory);
        if (index == null) {
            index = new HashMap<>();
            try (var entries = Files.newDirectoryStream(directory)) {
                for (Path path : entries) {
                    String text = path.getFileName().toString();
                    int end = text.length() - 16;
                    if (end <= 0) { continue; }
                    String prefix = text.substring(0, end);
                    if ((prefix.endsWith(TEMPORARY_INFIX) || prefix.endsWith(BACKUP_INFIX))
                            && TEMPORARY_SUFFIX.matcher(text.substring(end)).matches()) {
                        index.computeIfAbsent(prefix, unused -> new ArrayList<>()).add(path);
                    }
                }
            }
            directories.put(directory, index);
        }
        return index.getOrDefault(name + infix, List.of());
    }

    private AtomicConfigWriter() {
    }

    /**
     * Runs {@code section} while holding the lock every configuration load, last-moment check and replacement in
     * this JVM holds. A writer outside this package that compares a file's bytes and then replaces them (the panel's
     * {@code files.write}) runs both steps here, so a configuration commit can never land between its comparison and
     * its replacement, and its replacement can never land between a configuration commit's re-read and its rename:
     * one of the two sees the other's bytes and refuses. The section must not block on anything but the file system.
     *
     * @param section the compare-and-replace to run
     * @param <T>     the section's result type
     * @return what {@code section} returned
     * @since 6.3.1
     */
    public static <T> T underWriteLock(Supplier<T> section) {
        synchronized (WRITE_LOAD_LOCK) {
            return section.get();
        }
    }

    /**
     * Replaces {@code target} with {@code text}, encoded as UTF-8.
     *
     * @param target the file to replace; its parent directory must exist
     * @param text   the complete new content
     * @throws IOException if a step fails; the target then holds its previous bytes, except after a
     *                     {@link RestoreFailedException}, when its complete backup remains beside it
     */
    public static void write(Path target, String text) throws IOException {
        write(target, text, FILES);
    }

    static void write(Path target, String text, FileOperations files) throws IOException {
        stage(target, text, files).commit();
    }

    /**
     * Writes {@code text} to a temporary file beside {@code target} without touching the target, so several
     * files can be prepared before any of them is replaced. The caller must {@link StagedWrite#commit() commit}
     * or {@link StagedWrite#discard() discard} it, and may load the target in between; in-process staged files are protected from stale cleanup.
     *
     * If temporary creation is refused for permissions or a read-only file system, staging keeps the UTF-8
     * bytes in memory without touching the target or backup. Commit attempts the backed in-place path.
     *
     * @param target the file to replace later; its parent directory must exist
     * @param text   the complete new content
     * @return the staged write
     * @throws IOException if the temporary file cannot be written; nothing is then left behind
     */
    public static StagedWrite stage(Path target, String text) throws IOException {
        return stage(target, text, FILES);
    }

    static StagedWrite stage(Path target, String text, FileOperations files) throws IOException {
        return stage(target, text.getBytes(StandardCharsets.UTF_8), files);
    }

    /**
     * As {@link #stage(Path, String)}, for content that is not UTF-8 text: the bytes are written exactly as given. Used
     * for a file whose reader is not UTF-8 only ({@code server.properties}, which the server reads as ISO-8859-1 when
     * it is not valid UTF-8), so its other lines can keep their bytes.
     *
     * @param target the file to replace later; its parent directory must exist
     * @param data   the complete new content
     * @return the staged write
     * @throws IOException if the temporary file cannot be written; nothing is then left behind
     */
    public static StagedWrite stage(Path target, byte[] data) throws IOException {
        return stage(target, data, FILES);
    }

    static StagedWrite stage(Path target, byte[] content, FileOperations files) throws IOException {
        byte[] data = content.clone();
        Path destination = resolve(target);
        Path temporary = destination.resolveSibling(temporaryName(destination.getFileName().toString()));
        Path identity = temporaryIdentity(temporary);
        boolean staged = false;
        synchronized (LIVE_TEMPORARIES) {
            LIVE_TEMPORARIES.add(identity);
        }
        try {
            FileAttribute<?>[] attributes = files.temporaryAttributes(destination);
            FileChannel opened;
            try {
                opened = files.open(temporary, attributes);
            } catch (IOException failure) {
                if (!temporaryCreationRefused(failure)) {
                    throw failure;
                }
                // An open implementation may have created a partial file before reporting refusal.
                files.delete(temporary);
                staged = true;
                return new StagedWrite(destination, temporary, identity, files, data, failure);
            }
            try (FileChannel channel = opened) {
                writeAll(files, channel, data);
                files.force(channel);
            }
            if (Files.exists(destination)) {
                files.copyAttributes(destination, temporary);
            }
            staged = true;
            return new StagedWrite(destination, temporary, identity, files, null, null);
        } finally {
            if (!staged) {
                deleteQuietly(temporary);
                release(identity);
            }
        }
    }

    /**
     * Deletes the temporary files an interrupted write left beside {@code target}: only names of the exact form
     * {@code <target file name>.tmp-<16 lower-case hex digits>}. Each deletion is logged at FINE. Failures are
     * ignored; the next load tries again.
     *
     * @param target the config file about to be loaded
     */
    static void deleteStaleTemporaries(Path target) {
        try {
            Path destination = resolve(target);
            for (Path stale : candidates(destination, TEMPORARY_INFIX)) {
                synchronized (LIVE_TEMPORARIES) {
                    if (!LIVE_TEMPORARIES.contains(temporaryIdentity(stale)) && Files.deleteIfExists(stale)) {
                        LOGGER.fine("Removed " + stale + ", a temporary file an interrupted config write left behind");
                    }
                }
            }
        } catch (IOException | RuntimeException e) {
            LOGGER.log(Level.FINE, "Could not look for stale temporary files beside " + target, e);
        }
    }

    private static void release(Path identity) {
        synchronized (LIVE_TEMPORARIES) {
            LIVE_TEMPORARIES.remove(identity);
        }
    }

    /** Identifies a reserved file through its real parent, even before the file exists. */
    private static Path temporaryIdentity(Path path) throws IOException {
        Path absolute = path.toAbsolutePath().normalize();
        Path parent = absolute.getParent();
        Path ancestor = parent;
        while (ancestor != null) {
            try {
                Path real = ancestor.toRealPath();
                return real.resolve(ancestor.relativize(parent)).resolve(absolute.getFileName());
            } catch (NoSuchFileException missing) {
                ancestor = ancestor.getParent();
            }
        }
        throw new NoSuchFileException(absolute.toString());
    }

    static boolean isTemporaryOf(String fileName, String candidate) {
        return candidate.length() == fileName.length() + TEMPORARY_INFIX.length() + 16
                && candidate.startsWith(fileName + TEMPORARY_INFIX)
                && TEMPORARY_SUFFIX.matcher(candidate.substring(fileName.length() + TEMPORARY_INFIX.length())).matches();
    }

    static String temporaryName(String fileName) {
        return randomName(fileName, TEMPORARY_INFIX);
    }

    /** Whether {@code candidate} has the exact form {@code <fileName>.ultitools-backup-<16 lower-case hex>}. */
    static boolean isBackupOf(String fileName, String candidate) {
        return candidate.length() == fileName.length() + BACKUP_INFIX.length() + 16
                && candidate.startsWith(fileName + BACKUP_INFIX)
                && TEMPORARY_SUFFIX.matcher(candidate.substring(fileName.length() + BACKUP_INFIX.length())).matches();
    }

    private static String randomName(String fileName, String infix) {
        StringBuilder name = new StringBuilder(fileName).append(infix);
        String hex = Long.toHexString(RANDOM.nextLong());
        for (int i = hex.length(); i < 16; i++) {
            name.append('0');
        }
        return name.append(hex).toString();
    }

    private static boolean temporaryCreationRefused(IOException failure) {
        return failure instanceof AccessDeniedException || failure instanceof FileSystemException
                && "Read-only file system".equals(((FileSystemException) failure).getReason());
    }

    private static boolean atomicReplacementRefused(IOException failure) {
        if (failure instanceof AtomicMoveNotSupportedException) {
            return true;
        }
        if (!(failure instanceof FileSystemException)) {
            return false;
        }
        String reason = ((FileSystemException) failure).getReason();
        return "EBUSY".equals(reason) || "EXDEV".equals(reason) || "Device or resource busy".equals(reason)
                || "Invalid cross-device link".equals(reason);
    }

    private static void writeAll(FileOperations files, FileChannel channel, byte[] data) throws IOException {
        ByteBuffer buffer = ByteBuffer.wrap(data);
        while (buffer.hasRemaining()) {
            files.write(channel, buffer);
        }
    }

    /**
     * After a successful strict load: deletes the backup this server run recorded for {@code destination} while
     * its bytes still match the record, and names once at INFO every other file of the backup pattern beside it
     * (left by an earlier run, or changed since it was written), which is kept. Nothing else is read or deleted.
     * Failures are logged at FINE; the next load tries again. Called under {@link #WRITE_LOAD_LOCK}.
     *
     * @param destination the loaded file (a symbolic link already resolved)
     * @param files       the file operations
     */
    static void deleteBackupAfterLoad(Path destination, FileOperations files) {
        deleteBackupAfterLoad(destination, files, null);
    }

    private static void deleteBackupAfterLoad(Path destination, FileOperations files, String startupFingerprint) {
        try {
            List<Path> candidates = candidates(destination, BACKUP_INFIX);
            // Only a successful read of these exact bytes permits deferred backup cleanup.
            if (startupFingerprint != null && !candidates.isEmpty()
                    && !startupFingerprint.equals(ConfigDocument.sha256(files.read(destination)))) { return; }
            RecordedBackup recorded = BACKUPS.get(destination);
            for (Path candidate : candidates) {
                if (recorded != null && candidate.equals(recorded.path) && recorded.matches(files)) {
                    deleteRecorded(destination, candidate, files);
                } else if (Files.exists(candidate, LinkOption.NOFOLLOW_LINKS) && NAMED_LEFTOVERS.add(candidate)) {
                    LOGGER.info("Kept " + candidate + ": a config backup this server run did not create, or whose bytes"
                            + " changed after it was written; delete it once it is no longer needed");
                }
            }
            if (recorded != null && !candidates.contains(recorded.path)
                    && (!MAINTENANCE.isBound() || FileChecks.notExists(recorded.path, LinkOption.NOFOLLOW_LINKS))) {
                BACKUPS.remove(destination);
            }
        } catch (IOException | RuntimeException failure) {
            LOGGER.log(Level.FINE, "Could not look for config backups beside " + destination, failure);
        }
    }

    /** Performs the deferred cleanup of a startup read without parsing the target again. */
    @ApiStatus.Internal
    public static void finishStartupMaintenance(Path file, String fingerprint) {
        synchronized (WRITE_LOAD_LOCK) {
            deleteStaleTemporaries(file);
            if (fingerprint == null) { return; }
            try {
                deleteBackupAfterLoad(resolve(file), FILES_FOR_LOAD, fingerprint);
            } catch (IOException failure) {
                LOGGER.log(Level.FINE, "Could not resolve " + file, failure);
            }
        }
    }

    private static void deleteRecorded(Path destination, Path backup, FileOperations files) {
        try {
            files.delete(backup);
            BACKUPS.remove(destination);
        } catch (IOException | RuntimeException failure) {
            LOGGER.log(Level.FINE, "Could not delete loaded config backup " + backup, failure);
        }
    }

    /** The file actually replaced: the target itself, or the file an existing symbolic link points to. */
    static Path resolve(Path target) throws IOException {
        Path absolute = target.toAbsolutePath();
        return Files.isSymbolicLink(absolute) ? absolute.toRealPath() : absolute;
    }

    private static void deleteQuietly(Path temporary) {
        try {
            Files.deleteIfExists(temporary);
        } catch (IOException e) {
            LOGGER.log(Level.FINE, "Could not delete " + temporary + "; the next load of its target removes it", e);
        }
    }

    private static void syncDirectory(Path directory) {
        if (directory == null) {
            return;
        }
        try (FileChannel channel = FileChannel.open(directory, StandardOpenOption.READ)) {
            channel.force(true);
        } catch (IOException | RuntimeException e) {
            // Not every platform can open or force a directory (Windows cannot); the file itself is on disk.
            LOGGER.log(Level.FINEST, "Directory " + directory + " not forced to disk", e);
        }
    }

    /** A temporary file written beside its target and not yet moved over it. */
    public static final class StagedWrite {

        private final Path target;
        private final Path temporary;
        private final Path identity;
        private final FileOperations files;
        private final byte[] data;
        private final IOException deferredCause;

        private StagedWrite(Path target, Path temporary, Path identity, FileOperations files, byte[] data, IOException deferredCause) {
            this.target = target;
            this.temporary = temporary;
            this.identity = identity;
            this.files = files;
            this.data = data;
            this.deferredCause = deferredCause;
        }

        /**
         * The file this write replaces (a symbolic link already resolved).
         *
         * @return the target
         */
        public Path target() {
            return target;
        }

        /**
         * The temporary file holding the new content on the normal path. After an eligible temporary-create
         * refusal, this is a reserved same-directory path that may not exist; the bytes remain in memory.
         *
         * @return the temporary file
         */
        public Path temporary() {
            return temporary;
        }

        /**
         * Atomically replaces the target, or uses the backed in-place path on an eligible refusal.
         *
         * @throws IOException if replacement fails; a failed in-place attempt puts the target back from its backup first
         *                     (a {@link RestoreFailedException} when that fails too, the backup then kept)
         */
        public void commit() throws IOException {
            if (!commitChecked(null, false)) {
                throw new IOException("Configuration changed during replacement of " + target);
            }
        }

        private byte[] currentBytes() throws IOException {
            try {
                return files.read(target);
            } catch (NoSuchFileException absent) {
                return null;
            }
        }

        private boolean commitChecked(byte[] expected, boolean check) throws IOException {
            synchronized (WRITE_LOAD_LOCK) {
                try {
                    boolean retry = files.retryMoves() && data == null;
                    byte[] before = check || retry ? currentBytes() : null;
                    if (check && (before == null || !Arrays.equals(before, expected))) { return false; }
                    if (data != null) {
                        replaceInPlace(data, deferredCause);
                    } else if (!replace(before, retry)) {
                        return false;
                    }
                } finally {
                    deleteQuietly(temporary);
                    release(identity);
                }
                syncDirectory(target.getParent());
                return true;
            }
        }

        private boolean replace(byte[] before, boolean retry) throws IOException {
            WindowsMoveRetry budget = new WindowsMoveRetry();
            while (true) {
                try {
                    files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                    return true;
                } catch (IOException failure) {
                    if (atomicReplacementRefused(failure)) {
                        replaceInPlace(null, failure);
                        return true;
                    }
                    if (!retry) { throw failure; }
                    budget.pauseOrThrow(failure, () -> LOGGER.log(Level.FINE, "Retrying config move to {0}", target));
                }
                // A read failure must never be treated as a move failure eligible for in-place fallback.
                if (!Arrays.equals(before, currentBytes())) { return false; }
            }
        }

        /**
         * Commits only while the target still holds exactly {@code expected}, re-read under the lock every config load
         * and write holds, immediately before the replacement; otherwise the staged file is released and nothing is
         * replaced. This is the last-moment check for a caller that verified its edit against bytes it read earlier:
         * an edit saved meanwhile is kept, never overwritten.
         *
         * @param expected the bytes the caller read and verified its edit against
         * @return whether the target was replaced
         * @throws IOException if reading the target or the replacement fails (see {@link #commit()})
         */
        public boolean commitIfUnchanged(byte[] expected) throws IOException {
            return commitChecked(expected, true);
        }

        @SuppressWarnings("PMD.NPathComplexity") // Backup, in-place write and the restore of a failed write, in order.
        private void replaceInPlace(byte[] replacement, IOException cause) throws IOException {
            RecordedBackup recorded = BACKUPS.get(target);
            boolean refresh = recorded != null && recorded.matches(files);
            Path backup = refresh ? recorded.path
                    : target.resolveSibling(randomName(target.getFileName().toString(), BACKUP_INFIX));
            boolean created = false;
            boolean forced = false;
            boolean success = false;
            boolean opened = false;
            boolean restored = false;
            byte[] original = null;
            try {
                byte[] content = replacement == null ? files.read(temporary) : replacement;
                original = files.read(target);
                FileAttribute<?>[] attributes = files.temporaryAttributes(target);
                if (refresh) {
                    refreshBackup(backup, original, attributes);
                    forced = true;
                } else {
                    // A fresh framework-only name, created exclusively: never an existing file.
                    try (FileChannel channel = files.openBackup(backup, attributes)) {
                        created = true;
                        writeAll(files, channel, original);
                        files.force(channel);
                        forced = true;
                    }
                }
                BACKUPS.put(target, new RecordedBackup(backup, ConfigDocument.sha256(original)));
                syncDirectory(target.getParent());
                try (FileChannel channel = files.openTarget(target)) {
                    opened = true;
                    writeAll(files, channel, content);
                    files.force(channel);
                }
                success = true;
            } catch (IOException | RuntimeException failure) {
                if (opened) {
                    // #622: the target may hold part of the new content; put back what it held before reporting.
                    putBack(original, backup, failure);
                    restored = true;
                }
                throw failure;
            } finally {
                if (created && !forced) {
                    deleteQuietly(backup);
                }
                LOGGER.warning("Config " + target + " in-place replacement with backup " + backup
                        + (success ? " succeeded" : restored ? " failed; the file was put back from the backup" : " failed")
                        + "; cause: " + cause.getMessage());
            }
        }

        /**
         * Puts the target back after its in-place write failed once it was open (#622): writes {@code original} - the
         * bytes it held immediately before, which the forced {@code backup} holds - back in place, then removes the
         * backup as no longer needed. When that fails, the backup is kept (no load deletes it any more), one SEVERE
         * names the target and the backup and no content, and a {@link RestoreFailedException} replaces the failure.
         */
        private void putBack(byte[] original, Path backup, Exception failure) throws RestoreFailedException {
            try {
                try (FileChannel channel = files.openTarget(target)) {
                    writeAll(files, channel, original);
                    files.force(channel);
                }
            } catch (IOException | RuntimeException restoreFailure) {
                BACKUPS.remove(target);
                LOGGER.severe("Config " + target + " could not be put back after its in-place write failed, so it may hold"
                        + " part of the new content; its previous content is kept in " + backup + ". Compare the two,"
                        + " copy the backup over the file if needed, then reload; nothing writes the file until then.");
                RestoreFailedException signal = new RestoreFailedException(target, backup, failure);
                signal.addSuppressed(restoreFailure);
                throw signal;
            }
            deleteRecorded(target, backup, files);
        }

        /** Refreshes a retained backup without exposing a partial replacement. */
        private void refreshBackup(Path backup, byte[] original, FileAttribute<?>[] attributes) throws IOException {
            Path copy = backup.resolveSibling(temporaryName(backup.getFileName().toString()));
            try {
                try (FileChannel channel = files.open(copy, attributes)) {
                    writeAll(files, channel, original);
                    files.force(channel);
                }
                files.move(copy, backup, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } finally {
                deleteQuietly(copy);
            }
        }

        /**
         * Publishes the staged text as a new file, for a target that did not exist when it was read: never
         * replaces a file that exists by then. The temporary file is hard-linked onto the target, which fails if
         * the target exists; where the file system refuses links, the target is checked again immediately before
         * a move that does not replace. The temporary name is removed either way.
         *
         * @throws FileAlreadyExistsException if a file appeared at the target; it is left as it is
         * @throws IOException                if publishing fails otherwise; no file was replaced
         */
        void commitAsNewFile() throws IOException {
            synchronized (WRITE_LOAD_LOCK) {
                try {
                    if (data != null) {
                        throw deferredCause;
                    }
                    try {
                        files.link(target, temporary);
                    } catch (FileAlreadyExistsException appeared) {
                        throw appeared;
                    } catch (UnsupportedOperationException | FileSystemException noLinks) {
                        moveAsNewFile();
                    }
                } finally {
                    deleteQuietly(temporary);
                    release(identity);
                }
                syncDirectory(target.getParent());
            }
        }

        private void moveAsNewFile() throws IOException {
            WindowsMoveRetry budget = new WindowsMoveRetry();
            while (true) {
                if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
                    throw new FileAlreadyExistsException(target.toString());
                }
                try {
                    files.move(temporary, target);
                    return;
                } catch (IOException failure) {
                    if (!files.retryMoves()) { throw failure; }
                    budget.pauseOrThrow(failure, () -> LOGGER.log(Level.FINE, "Retrying config creation at {0}", target));
                }
            }
        }

        /**
         * Removes the temporary file without touching the target.
         *
         * @return whether the temporary file is gone
         */
        public boolean discard() {
            deleteQuietly(temporary);
            release(identity);
            return !Files.exists(temporary);
        }
    }

    /**
     * Thrown when an in-place write failed after the target was opened and putting the target back from its framework
     * backup failed too (#622): the target may hold part of the new content, and the backup holding its previous content
     * is kept. The message names the target and the backup, never content; the in-place write's own failure is the cause.
     */
    public static final class RestoreFailedException extends IOException {

        private static final long serialVersionUID = 1L;

        private final transient Path target;
        private final transient Path backup;

        RestoreFailedException(Path target, Path backup, Throwable cause) {
            super("Config " + target + " could not be put back after a failed in-place write; its previous content is"
                    + " kept in " + backup, cause);
            this.target = target;
            this.backup = backup;
        }

        /**
         * The file that may hold part of the new content.
         *
         * @return the target (a symbolic link resolved)
         */
        public Path target() {
            return target;
        }

        /**
         * The framework backup holding the target's previous content, kept beside it.
         *
         * @return the backup
         */
        public Path backup() {
            return backup;
        }
    }

    /** A backup this server run wrote, and the SHA-256 of the bytes it wrote there. */
    private static final class RecordedBackup {

        private final Path path;
        private final String sha256;

        RecordedBackup(Path path, String sha256) {
            this.path = path;
            this.sha256 = sha256;
        }

        /** Whether the backup is still a regular file holding exactly the recorded bytes. */
        boolean matches(FileOperations files) {
            try {
                return Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)
                        && sha256.equals(ConfigDocument.sha256(files.read(path)));
            } catch (IOException | RuntimeException unreadable) {
                return false;
            }
        }
    }

    /**
     * The file-system steps of a write and a load, as a seam for fault-injection tests. The default methods are
     * the real operations.
     */
    interface FileOperations {
        default boolean retryMoves() {
            return WindowsMoveRetry.enabled(System.getProperty("os.name"));
        }


        default FileAttribute<?>[] temporaryAttributes(Path target) throws IOException {
            PosixFileAttributeView view = Files.getFileAttributeView(target, PosixFileAttributeView.class);
            return view != null && Files.exists(target)
                    ? new FileAttribute<?>[]{PosixFilePermissions.asFileAttribute(view.readAttributes().permissions())}
                    : new FileAttribute<?>[0];
        }

        default FileChannel open(Path temporary, FileAttribute<?>... attributes) throws IOException {
            Set<StandardOpenOption> options = new HashSet<>();
            Collections.addAll(options, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
            return FileChannel.open(temporary, options, attributes);
        }

        default FileChannel openBackup(Path backup, FileAttribute<?>... attributes) throws IOException {
            Set<StandardOpenOption> options = new HashSet<>();
            Collections.addAll(options, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
            return FileChannel.open(backup, options, attributes);
        }

        default FileChannel openTarget(Path target) throws IOException {
            return FileChannel.open(target, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING);
        }

        default void delete(Path file) throws IOException {
            Files.deleteIfExists(file);
        }

        default void write(FileChannel channel, ByteBuffer data) throws IOException {
            channel.write(data);
        }

        default void force(FileChannel channel) throws IOException {
            channel.force(true);
        }

        default void copyAttributes(Path from, Path to) throws IOException {
            PosixFileAttributeView source = Files.getFileAttributeView(from, PosixFileAttributeView.class);
            PosixFileAttributeView destination = Files.getFileAttributeView(to, PosixFileAttributeView.class);
            if (source != null && destination != null) {
                destination.setPermissions(source.readAttributes().permissions());
            }
        }

        default void move(Path source, Path destination, CopyOption... options) throws IOException {
            Files.move(source, destination, options);
        }

        default void link(Path link, Path existing) throws IOException {
            Files.createLink(link, existing);
        }

        default byte[] read(Path file) throws IOException {
            return Files.readAllBytes(file);
        }
    }
}
