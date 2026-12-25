package com.ultikits.ultitools.manager;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.DirectoryStream;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.regex.Pattern;

import com.google.gson.JsonObject;
import com.ultikits.ultitools.config.document.AtomicConfigWriter;
import com.ultikits.ultitools.entities.Capability;
import com.ultikits.ultitools.manager.FileOperationManager.ResolveMode;
import com.ultikits.ultitools.utils.ContractPrimitives;
import com.ultikits.ultitools.utils.PayloadReader;
import com.ultikits.ultitools.utils.PosixAttributePreserver;
import com.ultikits.ultitools.websocket.CloudChannel;
import com.ultikits.ultitools.websocket.CloudRequest;
import com.ultikits.ultitools.websocket.CloudRequestHandler;
import org.jetbrains.annotations.ApiStatus;

/**
 * Answers {@code files.create}, {@code files.move} and {@code files.copy} (contract 2.4.0); internal, not for module
 * use. Runs on the file worker thread, never on the server thread.
 *
 * <p><b>Paths.</b> Every path goes through {@link FileOperationManager#resolveTarget}, as for the other file requests.
 * A new entry is judged in entry mode (its directory is followed, its name is taken as sent); a source must be allowed
 * for what it reaches, and for a move also as the entry itself. The paths are resolved again under the lock,
 * immediately before the step that takes effect.</p>
 *
 * <p><b>Never overwrites.</b> The file system decides in one step who gets the new name: an exclusive create, or a hard
 * link, which fails when the name exists ({@link #rename}). A copy is written to a temporary file in the target's
 * directory first, so a name never shows half a file. Only that last step holds the lock shared with configuration
 * writes; the copying itself does not.</p>
 */
@ApiStatus.Internal
final class RemoteFileChanges implements CloudRequestHandler {

    static final String CREATE = "files.create";
    static final String MOVE = "files.move";
    static final String COPY = "files.copy";
    static final List<String> TYPES = List.of(CREATE, MOVE, COPY);

    /** A copy still running after this long is given up, so the panel is told the truth within its 30 seconds. */
    static final long COPY_DEADLINE_MS = 25_000L;
    /** The name of an unfinished copy; {@link #TEMPORARY} matches exactly what {@link Files#createTempFile} makes. */
    static final String TEMPORARY_PREFIX = ".ultitools-copy-";
    private static final Pattern TEMPORARY = Pattern.compile("\\.ultitools-copy-\\d{1,20}\\.tmp");
    /** An unfinished copy this old belongs to a server that stopped: a running one ends within its deadline. */
    private static final long ABANDONED_MS = TimeUnit.HOURS.toMillis(1);

    private static final Logger LOGGER = Logger.getLogger(RemoteFileChanges.class.getName());
    private static final String DISABLED = "disabled_by_config";
    private static final String NOT_FOUND = "not_found";
    private static final String WRITE_DENIED = "write_denied";
    private static final String INTERNAL_ERROR = "internal_error";
    private static final int MAX_PATH_LENGTH = 512;

    private final FileOperationManager files;
    private final BooleanSupplier running;
    private final Consumer<RemoteActionLog.Entry> audit;
    /** The file-system steps a test makes fail. */
    private volatile Disk disk = new Disk();
    private volatile long copyDeadlineMs = COPY_DEADLINE_MS;

    /**
     * @param files   resolves and judges every path
     * @param running whether the server is not shutting down; a copy stops when this turns false
     * @param audit   receives one entry per decided request
     */
    RemoteFileChanges(FileOperationManager files, BooleanSupplier running, Consumer<RemoteActionLog.Entry> audit) {
        this.files = files;
        this.running = running;
        this.audit = audit;
    }

    /** Replaces the file-system steps and the copy deadline, for tests of their failures. */
    void useForTesting(Disk replacement, long deadlineMs) {
        this.disk = replacement;
        this.copyDeadlineMs = deadlineMs;
    }

    @Override
    public void handle(CloudRequest request, CloudChannel channel) {
        String type = request.type();
        boolean create = CREATE.equals(type);
        PayloadReader reader = new PayloadReader(request.id(), request.payload())
                .keys(create ? new String[] {"path", "type"} : new String[] {"from", "to"});
        String to = reader.string(create ? "path" : "to", 1, MAX_PATH_LENGTH, ContractPrimitives.SERVER_PATH);
        String from = create ? null : reader.string("from", 1, MAX_PATH_LENGTH, ContractPrimitives.SERVER_PATH);
        boolean directory = create && "dir".equals(reader.enumValue("type", "file", "dir"));
        String target = create ? to : from + " -> " + to;
        int maxBytes = channel.limits().fileMaxBytes();
        try {
            if (!Capability.FILE_WRITE.isEnabled()) {
                throw new Refusal(DISABLED, Capability.FILE_WRITE.refusalMessage());
            }
            Result result = switch (type) {
                case CREATE -> locked(() -> create(to, directory));
                case MOVE -> locked(() -> move(from, to, maxBytes));
                default -> copy(from, to, maxBytes);
            };
            JsonObject data = new JsonObject();
            data.addProperty("path", to);
            data.addProperty("sizeBytes", result.size);
            data.addProperty("version", result.version);
            audit.accept(RemoteActionLog.Entry.allowed(Capability.FILE_WRITE, type, target, "panel"));
            channel.replyOk(request.id(), type + ".result", data);
        } catch (IOException failure) {
            Refusal refusal = refusalOf(failure);
            String message = RemoteFileOperations.capped(refusal.getMessage());
            JsonObject details = null;
            if (DISABLED.equals(refusal.code)) {
                details = new JsonObject();
                details.addProperty("setting", Capability.FILE_WRITE.getConfigPath());
            }
            audit.accept(RemoteActionLog.Entry.denied(Capability.FILE_WRITE, type, target, "panel", message));
            channel.replyError(request.id(), type + ".result", refusal.code, message, details);
        }
    }

    private Result create(String path, boolean directory) throws IOException {
        Path entry = destination(path);
        if (directory) {
            Files.createDirectory(entry);
            return new Result(null, null);
        }
        Files.createFile(entry);
        return new Result(0L, RemoteFileOperations.sha256Hex(new byte[0]));
    }

    private Result move(String from, String to, int maxBytes) throws IOException {
        source(from);
        Path entry = resolve(from, ResolveMode.ENTRY);
        if (Files.isSymbolicLink(entry)) {
            throw new Refusal(WRITE_DENIED, "The path is a symbolic link.");
        }
        Path target = destination(to);
        byte[] content = RemoteFileOperations.readAtMost(entry.toFile(), maxBytes);
        Result result = content.length > maxBytes ? new Result(Files.size(entry), null)
                : new Result((long) content.length, RemoteFileOperations.sha256Hex(content));
        rename(entry, target);
        return result;
    }

    private Result copy(String from, String to, int maxBytes) throws IOException {
        Path source = source(from);
        Path target = destination(to);
        deleteAbandoned(target.getParent());
        Path temporary = Files.createTempFile(target.getParent(), TEMPORARY_PREFIX, ".tmp");
        try {
            Result result = copyBytes(source, temporary, maxBytes);
            // The new file is this process's own, so an owner or group it may not give away is not an error.
            PosixAttributePreserver.copyIfSupported(source.toFile(), temporary.toFile(), () -> { }, () -> { },
                    (owner, group) -> { });
            return locked(() -> {
                if (!destination(to).equals(target)) {
                    throw new Refusal(WRITE_DENIED, "The target directory changed while the file was being copied.");
                }
                rename(temporary, target);
                return result;
            });
        } finally {
            deleteQuietly(temporary);
        }
    }

    /**
     * Copies as many bytes as the source had at the start. A source that changed meanwhile is refused; only one above
     * the file limit may have grown, because a log that is being written always does.
     */
    private Result copyBytes(Path source, Path temporary, int maxBytes) throws IOException {
        BasicFileAttributes before = attributes(source);
        long size = before.size();
        long free = temporary.toFile().getUsableSpace(); // 0 when unknown
        if (free > 0 && free < size) {
            throw new Refusal(WRITE_DENIED, "There is not enough free space for the copy.");
        }
        MessageDigest digest = RemoteFileOperations.sha256();
        long start = System.nanoTime();
        try (InputStream in = Files.newInputStream(source, LinkOption.NOFOLLOW_LINKS);
             OutputStream out = disk.open(temporary)) {
            byte[] buffer = new byte[65536];
            int read;
            for (long left = size; left > 0; left -= read) {
                if (!running.getAsBoolean()) {
                    throw new Refusal(INTERNAL_ERROR, "The server is shutting down; the file was not copied.");
                }
                if (System.nanoTime() - start > TimeUnit.MILLISECONDS.toNanos(copyDeadlineMs)) {
                    throw new Refusal(INTERNAL_ERROR, "The file is too large to be copied in time; it was not copied.");
                }
                read = in.read(buffer, 0, (int) Math.min(buffer.length, left));
                if (read < 0) {
                    break;
                }
                out.write(buffer, 0, read);
                digest.update(buffer, 0, read);
            }
        }
        BasicFileAttributes after = attributes(source);
        boolean grew = size > maxBytes && after.size() > size;
        if (!grew && (after.size() != size || !after.lastModifiedTime().equals(before.lastModifiedTime()))) {
            throw new Refusal(INTERNAL_ERROR, "The file changed while it was being copied; try again.");
        }
        return new Result(size, size <= maxBytes ? HexFormat.of().formatHex(digest.digest()) : null);
    }

    /**
     * Gives {@code source}'s file the name {@code target} and never replaces a file of that name. A hard link takes the
     * name; then the old name is removed, or, if that fails, the new one again. Where the file system has no hard links
     * an exclusively created empty file takes the name and is replaced by one atomic rename. Another file system is
     * refused by that rename. The source keeps its name and content whenever this throws.
     *
     * @throws Refusal if neither name could be removed, so both remain
     */
    private void rename(Path source, Path target) throws IOException {
        try {
            disk.link(target, source);
        } catch (FileAlreadyExistsException | NoSuchFileException decided) {
            throw decided;
        } catch (IOException | UnsupportedOperationException noHardLink) {
            Files.createFile(target);
            try {
                disk.rename(source, target);
            } catch (IOException failure) {
                if (Files.size(target) == 0) {
                    Files.delete(target);
                }
                throw failure;
            }
            return;
        }
        try {
            if (!Files.isSameFile(source, target)) {
                throw new Refusal(INTERNAL_ERROR, "The file was replaced while it was being moved; try again.");
            }
            disk.delete(source);
        } catch (IOException kept) {
            try {
                disk.delete(target);
            } catch (IOException both) {
                throw new Refusal(WRITE_DENIED, "The old name could not be removed; the file now has both names.");
            }
            throw kept;
        }
    }

    /** The regular file a source path reaches. */
    private Path source(String path) throws IOException {
        Path file = resolve(path, ResolveMode.FOLLOW);
        if (!Files.exists(file)) {
            throw new Refusal(NOT_FOUND, "The requested file does not exist.");
        }
        if (Files.isDirectory(file)) {
            throw new Refusal("is_directory", "The requested path is a directory; only files can be moved or copied.");
        }
        if (!Files.isRegularFile(file)) {
            throw new Refusal(WRITE_DENIED, "The requested path is not a regular file.");
        }
        return file;
    }

    /** The place of a new entry in an existing directory. That the name is free here is not what protects it. */
    private Path destination(String path) throws IOException {
        Path entry = resolve(path, ResolveMode.ENTRY);
        if (!Files.exists(entry.getParent())) {
            throw new Refusal(NOT_FOUND, "The target directory does not exist.");
        }
        if (!Files.isDirectory(entry.getParent())) {
            throw new Refusal("not_a_directory", "The target's parent is not a directory.");
        }
        if (Files.exists(entry, LinkOption.NOFOLLOW_LINKS)) {
            throw new FileAlreadyExistsException(path);
        }
        return entry;
    }

    private Path resolve(String path, ResolveMode mode) throws IOException {
        FileOperationManager.ResolvedTarget target = files.resolveTarget(path, mode);
        if (!target.getDecision().isAllowed()) {
            throw new Refusal("path_not_allowed", target.getDecision().getMessage());
        }
        return target.getOperand().toPath();
    }

    /** Removes unfinished copies a stopped server left in {@code directory}: own names only, see {@link #TEMPORARY}. */
    private static void deleteAbandoned(Path directory) {
        try (DirectoryStream<Path> leftovers = Files.newDirectoryStream(directory, TEMPORARY_PREFIX + "*")) {
            for (Path leftover : leftovers) {
                BasicFileAttributes found = attributes(leftover);
                if (TEMPORARY.matcher(leftover.getFileName().toString()).matches() && found.isRegularFile()
                        && System.currentTimeMillis() - found.lastModifiedTime().toMillis() > ABANDONED_MS) {
                    deleteQuietly(leftover);
                }
            }
        } catch (IOException | DirectoryIteratorException unreadable) {
            LOGGER.log(Level.FINE, "UltiCloud: could not look for unfinished copies.", unreadable);
        }
    }

    private static void deleteQuietly(Path temporary) {
        try {
            Files.deleteIfExists(temporary);
        } catch (IOException kept) {
            LOGGER.warning("UltiCloud: the temporary file " + temporary.getFileName() + " could not be deleted ("
                    + kept.getClass().getSimpleName() + ").");
        }
    }

    private static BasicFileAttributes attributes(Path path) throws IOException {
        return Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
    }

    /** What the panel is told: a refusal as it is, any other failure by its kind. */
    private static Refusal refusalOf(IOException failure) {
        if (failure instanceof Refusal refusal) {
            return refusal;
        }
        if (failure instanceof FileAlreadyExistsException) {
            return new Refusal("already_exists", "A file or directory with this name already exists; nothing was changed.");
        }
        if (failure instanceof NoSuchFileException) {
            return new Refusal(NOT_FOUND, "The file or its directory no longer exists.");
        }
        if (failure instanceof AtomicMoveNotSupportedException) {
            return new Refusal(WRITE_DENIED,
                    "The two places are on different file systems; copy the file, then delete the original.");
        }
        LOGGER.warning("UltiCloud: a file change failed (" + failure.getClass().getSimpleName() + ").");
        return new Refusal(WRITE_DENIED, "The server could not make this change; nothing was changed.");
    }

    /** Runs {@code change} under the lock every configuration load and commit holds. */
    private static Result locked(Change change) throws IOException {
        Object outcome = AtomicConfigWriter.underWriteLock(() -> {
            try {
                return change.run();
            } catch (IOException failure) {
                return failure;
            }
        });
        if (outcome instanceof IOException failure) {
            throw failure;
        }
        return (Result) outcome;
    }

    private interface Change {
        Result run() throws IOException;
    }

    /** The size and content version of the new file; both {@code null} for a directory. */
    private record Result(Long size, String version) { }

    /** The steps on the file system whose failures the tests produce. */
    static class Disk {
        void link(Path link, Path existing) throws IOException {
            Files.createLink(link, existing);
        }

        void rename(Path from, Path to) throws IOException {
            Files.move(from, to, StandardCopyOption.ATOMIC_MOVE);
        }

        void delete(Path path) throws IOException {
            Files.delete(path);
        }

        OutputStream open(Path temporary) throws IOException {
            return Files.newOutputStream(temporary);
        }
    }

    /** A contract error code and the message the panel receives. */
    private static final class Refusal extends IOException {
        private static final long serialVersionUID = 1L;
        private final String code;

        Refusal(String code, String message) {
            super(message);
            this.code = code;
        }
    }
}
