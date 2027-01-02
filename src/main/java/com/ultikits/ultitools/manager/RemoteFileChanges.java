package com.ultikits.ultitools.manager;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.channels.FileChannel;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileAttribute;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.logging.Logger;

import com.google.gson.JsonObject;
import com.ultikits.ultitools.compat.FileChecks;
import com.ultikits.ultitools.config.document.AtomicConfigWriter;
import com.ultikits.ultitools.entities.AccessDecision;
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
 * for what it reaches, and for a move also as the entry itself. A new entry is also refused where the framework deletes
 * files by their name ({@link FileOperationManager#deniedAsCleanedUp}). The paths are resolved again under the lock,
 * immediately before the step that takes effect.</p>
 *
 * <p><b>Never overwrites.</b> The file system decides in one step who gets the new name: an exclusive create, or a hard
 * link, which fails when the name exists ({@link #rename}). A copy is written to a temporary file in the target's
 * directory first, so a name never shows half a file. Only that last step holds the lock shared with configuration
 * writes; the copying itself does not. {@link RemoteFileTransfers} puts an uploaded file in its place the same way
 * ({@link #write}).</p>
 */
@ApiStatus.Internal
final class RemoteFileChanges implements CloudRequestHandler {

    static final String CREATE = "files.create";
    static final String MOVE = "files.move";
    static final String COPY = "files.copy";
    static final List<String> TYPES = List.of(CREATE, MOVE, COPY);

    /** A copy still running after this long is given up, so the panel is told the truth within its 30 seconds. */
    static final long COPY_DEADLINE_MS = 25_000L;
    /** How the name of an unfinished copy begins. A crash leaves the file: nothing is ever deleted by this name. */
    static final String TEMPORARY_PREFIX = ".ultitools-copy-";

    private static final Logger LOGGER = Logger.getLogger(RemoteFileChanges.class.getName());
    private static final String DISABLED = "disabled_by_config";
    private static final String PATH_NOT_ALLOWED = "path_not_allowed";
    private static final String NOT_FOUND = "not_found";
    private static final String WRITE_DENIED = "write_denied";
    private static final String INTERNAL_ERROR = "internal_error";
    private static final int MAX_PATH_LENGTH = 512;
    /** What the server gives any new file: its own mask applies; a temporary file is private unless told otherwise. */
    private static final FileAttribute<?>[] AS_ANY_NEW_FILE =
            FileSystems.getDefault().supportedFileAttributeViews().contains("posix")
                    ? new FileAttribute<?>[] {PosixFilePermissions.asFileAttribute(
                            PosixFilePermissions.fromString("rw-rw-rw-"))}
                    : new FileAttribute<?>[0];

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
            requireEnabled(Capability.FILE_WRITE);
            Result result = switch (type) {
                case CREATE -> locked(() -> create(to, directory));
                case MOVE -> locked(() -> move(from, to, maxBytes));
                default -> copy(from, to, maxBytes);
            };
            JsonObject data = new JsonObject();
            data.addProperty("path", to);
            data.addProperty("sizeBytes", result.size);
            data.addProperty("version", result.version);
            record(type, target, null);
            channel.replyOk(request.id(), type + ".result", data);
        } catch (IOException failure) {
            Refusal refusal = refusalOf(failure);
            record(type, target, refusal.getMessage());
            channel.replyError(request.id(), type + ".result", refusal.code, refusal.getMessage(), refusal.details);
        }
    }

    /** Refuses while the operator's switch is off, naming its setting. */
    static void requireEnabled(Capability capability) throws Refusal {
        if (!capability.isEnabled()) {
            JsonObject details = new JsonObject();
            details.addProperty("setting", capability.getConfigPath());
            throw new Refusal(DISABLED, capability.refusalMessage(), details);
        }
    }

    /** Writes the one action-log entry of a decided change; {@code refusal} is what the panel is told, or null. */
    void record(String action, String target, String refusal) {
        audit.accept(refusal == null ? RemoteActionLog.Entry.allowed(Capability.FILE_WRITE, action, target, "panel")
                : RemoteActionLog.Entry.denied(Capability.FILE_WRITE, action, target, "panel", refusal));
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
        source(from, "moved or copied", WRITE_DENIED);
        Path entry = resolveEntry(from);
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
        Path source = source(from, "moved or copied", WRITE_DENIED);
        return place(to, temporary -> {
            Result result = copyBytes(source, temporary, maxBytes);
            // The new file is this process's own, so an owner or group it may not give away is not an error.
            PosixAttributePreserver.copyIfSupported(source.toFile(), temporary.toFile(), () -> { }, () -> { },
                    (owner, group) -> { });
            return result;
        });
    }

    /** Lets a file with this content appear at {@code to} as {@link #rename} does: never over another. */
    void write(String to, byte[] content) throws IOException {
        place(to, temporary -> {
            try (OutputStream out = disk.open(temporary)) {
                out.write(content);
            }
            // Before the name, or a power loss could leave it naming bytes that never reached the disk. A copy is not
            // forced: it has no size limit, and forcing cannot be stopped by its deadline or by the shutdown.
            disk.force(temporary);
            return null;
        }, AS_ANY_NEW_FILE);
    }

    /** Lets {@code content} fill a temporary file beside {@code to}, then gives that file its name. */
    private Result place(String to, Content content, FileAttribute<?>... attributes) throws IOException {
        Path target = destination(to);
        Path temporary = Files.createTempFile(target.getParent(), TEMPORARY_PREFIX, ".tmp", attributes);
        try {
            Result result = content.fill(temporary);
            return locked(() -> {
                if (!destination(to).equals(target)) {
                    throw new Refusal(WRITE_DENIED, "The target directory changed while the file was being written.");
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
        requireSpace(temporary, size);
        MessageDigest digest = RemoteFileOperations.sha256();
        long start = System.nanoTime();
        try (InputStream in = Files.newInputStream(source, LinkOption.NOFOLLOW_LINKS);
             OutputStream out = disk.open(temporary)) {
            byte[] buffer = new byte[65536];
            int read;
            for (long left = size; left > 0; left -= read) {
                requireTimeLeft(start);
                read = in.read(buffer, 0, (int) Math.min(buffer.length, left));
                if (read < 0) {
                    break;
                }
                out.write(buffer, 0, read);
                digest.update(buffer, 0, read);
            }
        }
        requireUnchanged(before, attributes(source), maxBytes);
        return new Result(size, size <= maxBytes ? HexFormat.of().formatHex(digest.digest()) : null);
    }

    private static void requireSpace(Path temporary, long size) throws Refusal {
        long free = temporary.toFile().getUsableSpace(); // 0 when unknown
        if (free > 0 && free < size) {
            throw new Refusal(WRITE_DENIED, "There is not enough free space for the copy.");
        }
    }

    private void requireTimeLeft(long start) throws Refusal {
        if (!running.getAsBoolean()) {
            throw new Refusal(INTERNAL_ERROR, "The server is shutting down; the file was not copied.");
        }
        if (System.nanoTime() - start > TimeUnit.MILLISECONDS.toNanos(copyDeadlineMs)) {
            throw new Refusal(INTERNAL_ERROR, "The file is too large to be copied in time; it was not copied.");
        }
    }

    private static void requireUnchanged(BasicFileAttributes before, BasicFileAttributes after, int maxBytes)
            throws Refusal {
        boolean grew = before.size() > maxBytes && after.size() > before.size();
        boolean same = after.size() == before.size() && after.lastModifiedTime().equals(before.lastModifiedTime());
        if (!grew && !same) {
            throw new Refusal(INTERNAL_ERROR, "The file changed while it was being copied; try again.");
        }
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

    /**
     * The regular file a source path reaches.
     *
     * @param use       what the request does with files, for the refusal of a directory
     * @param otherKind the code for what is neither a file nor a directory
     */
    Path source(String path, String use, String otherKind) throws IOException {
        Path file = allowed(files.resolveFile(path, ResolveMode.FOLLOW));
        if (!Files.exists(file)) {
            throw new Refusal(NOT_FOUND, "The requested file does not exist.");
        }
        if (Files.isDirectory(file)) {
            throw new Refusal("is_directory", "The requested path is a directory; only files can be " + use + ".");
        }
        if (!Files.isRegularFile(file)) {
            throw new Refusal(otherKind, "The requested path is not a regular file.");
        }
        return file;
    }

    /** The place of a new entry in an existing directory. That the name is free here is not what protects it. */
    Path destination(String path) throws IOException {
        Path entry = resolveEntry(path);
        AccessDecision cleanedUp = files.deniedAsCleanedUp(entry);
        if (cleanedUp != null) {
            throw new Refusal(PATH_NOT_ALLOWED, cleanedUp.getMessage());
        }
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

    private Path resolveEntry(String path) throws IOException {
        return allowed(files.resolveTarget(path, ResolveMode.ENTRY));
    }

    private static Path allowed(FileOperationManager.ResolvedTarget target) throws IOException {
        if (!target.getDecision().isAllowed()) {
            throw new Refusal(PATH_NOT_ALLOWED, target.getDecision().getMessage());
        }
        return target.getOperand().toPath();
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
        return FileChecks.attributes(path, LinkOption.NOFOLLOW_LINKS);
    }

    /** What the panel is told: a refusal as it is, any other failure by its kind. */
    static Refusal refusalOf(IOException failure) {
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

    private interface Content {
        Result fill(Path temporary) throws IOException;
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

        void force(Path written) throws IOException {
            try (FileChannel channel = FileChannel.open(written, StandardOpenOption.WRITE)) {
                channel.force(true);
            }
        }
    }

    /** A contract error code, the message the panel receives and the details that code needs, or {@code null}. */
    static final class Refusal extends IOException {
        private static final long serialVersionUID = 1L;
        final String code;
        final transient JsonObject details;

        Refusal(String code, String message) {
            this(code, message, null);
        }

        Refusal(String code, String message, JsonObject details) {
            super(RemoteFileOperations.capped(message));
            this.code = code;
            this.details = details;
        }
    }
}
