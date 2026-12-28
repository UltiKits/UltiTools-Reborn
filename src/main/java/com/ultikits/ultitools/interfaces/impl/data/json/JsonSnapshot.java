package com.ultikits.ultitools.interfaces.impl.data.json;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.ultikits.ultitools.exceptions.DataAccessException;
import com.ultikits.ultitools.exceptions.ErrorCode;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitOption;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import java.util.stream.Stream;
import java.util.zip.Deflater;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

/**
 * Copies all tables of one identity into a zip file, as of one instant, and checks the copy. Table files change only in
 * a checkpoint, so the copy starts with one and holds the checkpoint mutex; commits go on into the journal meanwhile.
 */
@ApiStatus.Internal
public final class JsonSnapshot {
    private static final Gson GSON = new Gson();

    /**
     * What the copy holds.
     *
     * @param rows       the number of files of each table
     * @param unreadable the rows that are not a JSON object, copied as they are, as {@code <table>/<id>.json}
     */
    public record Copy(Map<String, Long> rows, List<String> unreadable) { }

    private JsonSnapshot() { }

    /**
     * @param isTable whether the files in this folder are rows, and so have to be JSON objects
     * @throws IOException if {@code target} cannot be written or read back; a source failure is a DataAccessException
     */
    static Copy copy(JsonIdentity identity, Path target, Predicate<String> isTable, BooleanSupplier stopped)
            throws IOException {
        identity.recoverOnce();
        identity.checkpointMutex().lock();
        try (var zip = new ZipOutputStream(new BufferedOutputStream(Files.newOutputStream(target)))) {
            identity.checkpoint();
            zip.setLevel(Deflater.BEST_SPEED);
            for (Path table : children(identity.journal().identityRoot(), Files::isDirectory)) {
                String name = table.getFileName().toString();
                if (JsonJournal.DIRECTORY_NAME.equals(name)) {
                    continue;
                }
                zip.putNextEntry(new ZipEntry(name + '/'));
                for (Path file : children(table, JsonSnapshot::isRow)) {
                    if (stopped.getAsBoolean()) {
                        throw new CancellationException();
                    }
                    byte[] row = read(file);
                    if (row == null) {
                        continue;
                    }
                    zip.putNextEntry(new ZipEntry(name + '/' + file.getFileName()));
                    zip.write(row);
                }
            }
        } finally {
            identity.checkpointMutex().unlock();
        }
        try (var channel = FileChannel.open(target, StandardOpenOption.WRITE)) {
            channel.force(true);
        }
        return check(target, isTable, stopped);
    }

    private static boolean isRow(Path file) {
        return file.toString().endsWith(JsonFileNames.EXTENSION) && Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS);
    }

    /**
     * The size of what a copy reads: the files in the tables and the journal. Anything else that a plugin keeps in its
     * folder does not count.
     */
    public static long sizeOf(Path root) throws IOException {
        var size = new AtomicLong();
        Files.walkFileTree(root, EnumSet.of(FileVisitOption.FOLLOW_LINKS), 2, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) {
                Path folder = file.getParent();
                if (attributes.isRegularFile() && root.equals(folder.getParent())
                        && (file.toString().endsWith(JsonFileNames.EXTENSION) || folder.endsWith(JsonJournal.DIRECTORY_NAME))) {
                    size.addAndGet(attributes.size());
                }
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFileFailed(Path file, IOException gone) {
                // Files come and go while the server runs.
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult postVisitDirectory(Path folder, IOException gone) {
                return FileVisitResult.CONTINUE;
            }
        });
        return size.get();
    }

    private static List<Path> children(Path folder, Predicate<Path> kind) {
        try (Stream<Path> children = Files.list(folder)) {
            return children.filter(kind).sorted().toList();
        } catch (NoSuchFileException gone) {
            return List.of();
        } catch (IOException failure) {
            throw unreadable(folder, failure);
        }
    }

    /** The content, or {@code null} if a plugin has deleted this file of its own since the folder was listed. */
    private static byte @Nullable [] read(Path file) {
        try {
            return Files.readAllBytes(file);
        } catch (NoSuchFileException gone) {
            return null;
        } catch (IOException failure) {
            throw unreadable(file, failure);
        }
    }

    private static DataAccessException unreadable(Path path, IOException failure) {
        return new DataAccessException(ErrorCode.DATA_PERSISTENCE_FAILED, "Cannot read " + path + ": " + failure, failure);
    }

    /** Reads the whole copy back, which also compares the checksum of each file. */
    private static Copy check(Path target, Predicate<String> isTable, BooleanSupplier stopped) throws IOException {
        Map<String, Long> rows = new TreeMap<>();
        List<String> unreadable = new ArrayList<>();
        try (var zip = new ZipInputStream(new BufferedInputStream(Files.newInputStream(target)))) {
            for (ZipEntry entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                if (stopped.getAsBoolean()) {
                    throw new CancellationException();
                }
                String table = entry.getName().substring(0, entry.getName().indexOf('/'));
                rows.merge(table, entry.isDirectory() ? 0L : 1L, Long::sum);
                if (!entry.isDirectory() && !isObject(zip.readAllBytes()) && isTable.test(table)) {
                    unreadable.add(entry.getName());
                }
            }
        }
        return new Copy(rows, unreadable);
    }

    /** As {@link SimpleJsonDataOperator} reads a file: bytes that are not UTF-8 count as unreadable too. */
    private static boolean isObject(byte[] row) {
        try (var text = new InputStreamReader(new ByteArrayInputStream(row), StandardCharsets.UTF_8.newDecoder())) {
            return GSON.fromJson(text, JsonObject.class) != null;
        } catch (IOException | JsonParseException invalid) {
            return false;
        }
    }
}
