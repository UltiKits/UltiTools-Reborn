package com.ultikits.ultitools.config;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import com.ultikits.ultitools.config.document.OperatorFileWriter;
import com.ultikits.ultitools.config.document.OwnedPaths;
import com.ultikits.ultitools.config.document.PlainData;

/**
 * Writes named keys of an operator-editable YAML file that a module manages on an operator's behalf - a kit file, a
 * menu file - and nothing else.
 * <p>
 * Such files are created by the operator (or by the module on the operator's explicit create action) and edited by
 * hand. The maintainer's rule for them (2026-10-04, "what code may write, by file type") is that an explicit edit -
 * a kit editor saving a kit's items - writes only the edited part: comments, other keys, unknown keys and values the
 * module itself cannot use stay exactly as the operator wrote them. A module therefore {@link #read(File) reads} the
 * file, decides what to change, and {@link #write(Snapshot, Map) writes} only those whole keys:
 * <pre>{@code
 * OperatorFiles.Snapshot snapshot = OperatorFiles.read(kitFile);
 * // ... parse snapshot.getText() with any YAML reader ...
 * OperatorFiles.WriteResult result = OperatorFiles.write(snapshot,
 *         Collections.singletonMap(Collections.singletonList("items"), serializedItems));
 * }</pre>
 * <p>
 * <b>Why it cannot change anything else.</b> The write goes through the framework's configuration write gate: it
 * owns only the named keys, renders the file, and publishes it only when every line outside those keys - comments,
 * other keys, layout, quoting, a value the module cannot use - is byte-identical to the file as read, and only while
 * the file still holds exactly the bytes of the snapshot (an edit saved after {@code read} is never overwritten).
 * Otherwise nothing is written and the result says why ({@link WriteResult#FILE_CHANGED} or
 * {@link WriteResult#REFUSED}, the latter with one WARNING in the server log naming the file, the keys and the reason,
 * never a value; {@link #writeAndReport(Snapshot, Map)} also returns its kind). Publication is atomic. A key path is a list of whole keys, so a key containing {@code .} is one key.
 * <p>
 * <b>What it does not do.</b> It never creates, deletes or renames a file: {@code read} requires an existing file,
 * and {@code write} touches only the file of its snapshot and refuses when that file is gone. Values must be plain
 * data (strings, numbers, booleans, {@code null}, and lists and string-keyed maps of those); a Bukkit object such as
 * an {@code ItemStack}, a {@code UUID} or any other type is refused before anything is read or written - serialize it
 * first. This is not a general file API: it writes YAML keys of a file that already exists, and it is not for a
 * module's {@code @ConfigEntity} files, which have their own save rules. For strict complete publication, including
 * exclusive creation of a new YAML map, explicitly opt in to {@link CrashSafeYamlFiles} (6.4.0). That helper has a
 * narrower POSIX/metadata contract and no in-place fallback; it does not change this API's defaults or link behavior.
 *
 * @since 6.3.0
 */
public final class OperatorFiles {

    private OperatorFiles() {
    }

    /** What {@link #write(Snapshot, Map)} did. */
    public enum WriteResult {
        /** The named keys were written; nothing else in the file changed. */
        WRITTEN,
        /** The file already holds those values; nothing was written. */
        UNCHANGED,
        /** The file no longer holds the snapshot's bytes (edited, replaced or deleted since it was read); nothing was written. */
        FILE_CHANGED,
        /**
         * Writing the keys would have changed something else in the file - a layout the renderer cannot keep byte for
         * byte, YAML anchors, aliases or merge keys - or the file cannot be parsed; nothing was written, and one WARNING
         * in the server log names the file, the keys and the reason.
         */
        REFUSED
    }

    /**
     * What stands in the way of a {@link WriteResult#REFUSED} write, grouped by what the caller can do about it. The
     * exact condition is only in the server log's WARNING. A later version may add a constant: handle an unknown one as
     * "do not write".
     *
     * @since 7.10.0
     */
    public enum Refusal {
        /**
         * {@link CrashSafeYamlFiles} does not support the file system: it is not the default one, has no working POSIX
         * attributes, or exposes ACLs. The content was not the obstacle, so a caller that accepts weaker publication may
         * try {@link OperatorFiles#write} with the same snapshot.
         */
        UNSUPPORTED_FILE_SYSTEM,
        /**
         * {@link CrashSafeYamlFiles} does not replace this file: it is read-only, a symbolic link or not a regular file,
         * or the path names no file. This can be the operator's intention, so do not fall back to another way of writing;
         * tell the operator.
         */
        UNSUPPORTED_TARGET,
        /**
         * The file cannot be read or parsed, or the keys cannot be written without changing something else in it. The
         * other write method refuses it too; the operator has to edit the file.
         */
        UNEDITABLE_CONTENT
    }

    /** A file's text exactly as {@link #read(File)} found it, and the fingerprint of its bytes. Only {@code read} and a write report create one. */
    public static final class Snapshot {

        private final File file;
        private final String text;
        private final String fingerprint;

        private Snapshot(File file, String text, String fingerprint) {
            this.file = file;
            this.text = text;
            this.fingerprint = fingerprint;
        }

        /**
         * The file that was read, as an absolute path; {@link #write(Snapshot, Map)} writes only this file.
         *
         * @return the file
         */
        public File getFile() {
            return file;
        }

        /**
         * The file's text, decoded as strict UTF-8.
         *
         * @return the text
         */
        public String getText() {
            return text;
        }

        /**
         * The SHA-256 of the file's bytes, as 64 lower-case hexadecimal digits.
         *
         * @return the fingerprint
         */
        public String getFingerprint() {
            return fingerprint;
        }
    }

    /**
     * What a write did, the file as that write left it, and what stood in the way of a refused one.
     *
     * @since 7.10.0
     */
    public static final class WriteReport {

        private final WriteResult result;
        private final Snapshot snapshot;
        private final Refusal refusal;

        private WriteReport(WriteResult result, Snapshot snapshot, Refusal refusal) {
            this.result = result;
            this.snapshot = snapshot;
            this.refusal = refusal;
        }

        /**
         * What the write did.
         *
         * @return the result
         */
        public WriteResult getResult() {
            return result;
        }

        /**
         * The snapshot to base the next write on. After {@link WriteResult#WRITTEN} it holds exactly the text this write
         * published, not a new read of the file, so an edit somebody saves afterwards makes the next write
         * {@link WriteResult#FILE_CHANGED} instead of passing for the caller's own. After {@link WriteResult#UNCHANGED}
         * it is the snapshot the write was given.
         *
         * @return the snapshot; empty after {@link WriteResult#FILE_CHANGED} and {@link WriteResult#REFUSED}
         */
        public Optional<Snapshot> getSnapshot() {
            return Optional.ofNullable(snapshot);
        }

        /**
         * What stood in the way.
         *
         * @return the refusal; present exactly after {@link WriteResult#REFUSED}
         */
        public Optional<Refusal> getRefusal() {
            return Optional.ofNullable(refusal);
        }
    }

    /**
     * Reads an existing file. Nothing is written.
     *
     * @param file the file to read
     * @return its text and fingerprint
     * @throws IOException if the file does not exist, cannot be read, or is not valid UTF-8
     */
    public static Snapshot read(File file) throws IOException {
        if (file == null) {
            throw new IllegalArgumentException("No file to read");
        }
        File absolute = file.getAbsoluteFile();
        byte[] bytes = Files.readAllBytes(absolute.toPath());
        String text = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes)).toString();
        return new Snapshot(absolute, text, sha256(bytes));
    }

    /**
     * Writes {@code values} - each a whole key path and its new value - into the snapshot's file and changes nothing
     * else, only while the file still holds the snapshot's bytes (see the class description for why nothing else can
     * change). A key the file lacks is inserted. Must not be called for a file a {@code @ConfigEntity} manages.
     *
     * @param readAt the snapshot the change was decided on
     * @param values key path (a list of whole keys, at least one) to plain-data value
     * @return what happened; {@link WriteResult#UNCHANGED} when {@code values} is empty
     * @throws IllegalArgumentException for invalid paths, non-plain values or conflicting assignments -
     *                                  checked before the file is read again, so nothing is written
     * @throws IOException              if publishing fails; the file then holds its old bytes (a failed in-place
     *                                  fallback is put back from its framework backup first) - only when even that
     *                                  fails does it hold part of the new content, with one SEVERE naming the file and
     *                                  the framework backup kept beside it
     */
    public static WriteResult write(Snapshot readAt, Map<List<String>, Object> values) throws IOException {
        return writeAndReport(readAt, values).getResult();
    }

    /**
     * Writes exactly as {@link #write(Snapshot, Map)} does, and also returns the snapshot to base the next write on and
     * what stood in the way of a refused write. A caller that keeps a file open for editing needs no second read:
     * <pre>{@code
     * OperatorFiles.WriteReport report = OperatorFiles.writeAndReport(snapshot, values);
     * snapshot = report.getSnapshot().orElse(snapshot);
     * }</pre>
     *
     * @param readAt the snapshot the change was decided on
     * @param values as for {@link #write(Snapshot, Map)}
     * @return the report; {@link WriteResult#UNCHANGED} with {@code readAt} when {@code values} is empty, without looking
     *         at the file
     * @throws IllegalArgumentException as for {@link #write(Snapshot, Map)}
     * @throws IOException              as for {@link #write(Snapshot, Map)}
     * @since 7.10.0
     */
    public static WriteReport writeAndReport(Snapshot readAt, Map<List<String>, Object> values) throws IOException {
        if (readAt == null || values == null) {
            throw new IllegalArgumentException("A write needs the snapshot it was decided on and the values to write");
        }
        OwnedPaths.Builder owned = OwnedPaths.builder();
        Map<List<String>, Object> checked = checkedValues(values, owned);
        if (checked.isEmpty()) {
            return unchanged(readAt);
        }
        Path target = readAt.getFile().toPath();
        OperatorFileWriter.Result result = OperatorFileWriter.write(target, owned.build(), readAt.getFingerprint(),
                candidate -> {
                    for (Map.Entry<List<String>, Object> entry : checked.entrySet()) {
                        candidate.set(entry.getKey(), entry.getValue());
                    }
                });
        return report(result, readAt.getFile(), readAt);
    }

    static WriteReport unchanged(Snapshot readAt) {
        return new WriteReport(WriteResult.UNCHANGED, readAt, null);
    }

    /** The gate's result for a caller; {@code readAt} is {@code null} for a creation, which is never unchanged. */
    static WriteReport report(OperatorFileWriter.Result result, File file, Snapshot readAt) {
        return switch (result.outcome()) {
            case WRITTEN -> new WriteReport(WriteResult.WRITTEN,
                    new Snapshot(file, result.writtenText(), result.fingerprint()), null);
            case UNCHANGED -> unchanged(readAt);
            case FILE_CHANGED -> new WriteReport(WriteResult.FILE_CHANGED, null, null);
            case REFUSED -> new WriteReport(WriteResult.REFUSED, null, result.refusal());
        };
    }

    static Map<List<String>, Object> checkedValues(Map<List<String>, Object> values, OwnedPaths.Builder owned) {
        Map<List<String>, Object> checked = new LinkedHashMap<>();
        for (Map.Entry<List<String>, Object> entry : values.entrySet()) {
            List<String> path = entry.getKey();
            if (path == null || path.isEmpty() || path.stream().anyMatch(Objects::isNull)) {
                throw new IllegalArgumentException("A key path needs at least one key and no null key");
            }
            List<String> copy = Collections.unmodifiableList(new ArrayList<>(path));
            Object value = PlainData.copy(entry.getValue());
            PlainData.requirePlain(copy, value);
            checked.put(copy, value);
            owned.value(copy);
        }
        checked.forEach((path, value) -> {
            for (int end = 1; end < path.size(); end++) {
                List<String> parent = path.subList(0, end);
                if (checked.containsKey(parent)) {
                    requireMatchingChild(checked.get(parent), path.subList(end, path.size()), value);
                    break; // The outermost complete assignment determines every descendant.
                }
            }
        });
        return checked;
    }

    private static void requireMatchingChild(Object parent, List<String> suffix, Object value) {
        Object current = parent;
        for (String key : suffix) {
            if (!(current instanceof Map<?, ?> map) || !map.containsKey(key)) {
                throw new IllegalArgumentException("Parent assignment does not contain the requested child");
            }
            current = map.get(key);
        }
        if (!PlainData.plainEquals(current, value)) {
            throw new IllegalArgumentException("Parent and child assignments disagree");
        }
    }

    private static String sha256(byte[] bytes) {
        try {
            StringBuilder hex = new StringBuilder(64);
            for (byte b : MessageDigest.getInstance("SHA-256").digest(bytes)) {
                hex.append(Character.forDigit((b >> 4) & 0xF, 16)).append(Character.forDigit(b & 0xF, 16));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is required of every Java platform", e);
        }
    }
}
