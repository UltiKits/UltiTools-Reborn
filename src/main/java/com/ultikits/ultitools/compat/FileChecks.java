package com.ultikits.ultitools.compat;

import java.io.IOException;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import org.jetbrains.annotations.ApiStatus;

/**
 * Checks that tell a missing file from one that cannot be read, as {@link Files} does on Java 25. On Java 21, a path
 * below a file instead of a directory counts there as unreadable.
 */
@ApiStatus.Internal
public final class FileChecks {

    private FileChecks() { }

    /** {@link Files#readAttributes(Path, Class, LinkOption...)}. */
    public static BasicFileAttributes attributes(Path path, LinkOption... options) throws IOException {
        try {
            return Files.readAttributes(path, BasicFileAttributes.class, options);
        } catch (NoSuchFileException missing) {
            throw missing;
        } catch (FileSystemException failure) {
            if (belowFile(path)) {
                throw (NoSuchFileException) new NoSuchFileException(path.toString()).initCause(failure);
            }
            throw failure;
        }
    }

    /** {@link Files#notExists(Path, LinkOption...)}. */
    public static boolean notExists(Path path, LinkOption... options) {
        return Files.notExists(path, options) || !Files.exists(path, options) && belowFile(path);
    }

    private static boolean belowFile(Path path) {
        Path parent = path.toAbsolutePath().getParent();
        while (parent != null && !Files.exists(parent)) {
            parent = parent.getParent();
        }
        return parent != null && !Files.isDirectory(parent);
    }
}
