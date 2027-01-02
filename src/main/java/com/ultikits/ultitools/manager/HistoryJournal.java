package com.ultikits.ultitools.manager;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.ultikits.ultitools.utils.OwnerOnlyAtomicFile;
import com.ultikits.ultitools.websocket.PanelConnectionLog;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.FileAttribute;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.function.LongFunction;
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import java.util.logging.Level;

/**
 * One bounded kind of {@link LocalHistory}: the entries in memory, and a JSON Lines file that holds the same entries
 * after a restart.
 *
 * <p><b>File.</b> The first line is a header with the server id the entries belong to and the last number given out;
 * every other line is one entry. New entries are appended. Entries that left memory stay in the file until it is
 * rewritten from memory: when as many left as the journal may hold, once a day, and when the file is loaded. The file
 * is therefore bounded by a small multiple of what memory holds. While the server is linked, an expired entry is gone
 * within a day; the file of a server that restarted without a link is not opened.</p>
 *
 * <p><b>Failures.</b> A line that cannot be read is skipped. After a write that failed, the file is rewritten from
 * memory on a later flush, at most once a minute, so a full disk or a deleted file loses history but nothing else.
 * One warning is logged per run of failures.</p>
 *
 * <p><b>Threads.</b> Adding and reading are safe on any thread and never touch the disk. {@link #load},
 * {@link #flush} and {@link #delete(Path)} run on the history thread only.</p>
 */
final class HistoryJournal {

    private static final int FORMAT_VERSION = 1;
    private static final String LAST_SEQ = "lastSeq";
    /** Ends the name of the file a rewrite prepares; a crash can leave one behind. */
    private static final String TEMPORARY = ".tmp";
    /** Far above one entry; a larger file cannot have been written by {@link #flush}. */
    private static final long MAX_ENTRY_BYTES = 9_000L;
    private static final long REWRITE_PERIOD_NANOS = TimeUnit.DAYS.toNanos(1);
    private static final long RETRY_NANOS = TimeUnit.MINUTES.toNanos(1);

    private final String fileName;
    private final int maxEntries;
    private final long maxAgeMs;
    private final LongSupplier clock;
    private final Function<JsonObject, Entry> reader;

    // Guarded by this.
    private final TreeMap<Long, Entry> entries = new TreeMap<>();
    private ArrayDeque<Entry> unwritten = new ArrayDeque<>();
    private long nextSeq;
    /** The highest number that can be older than the last {@link #load}; -1 before it. */
    private long loadedSeq = -1L;
    /** The highest number given to an entry, in this run or an earlier one; 0 before the first. */
    private long newest;
    private int left;

    // History thread only.
    private Path file;
    private String serverId;
    private boolean rewrite;
    private boolean failing;
    private long retryAt;
    private long rewrittenAt;

    /**
     * @param fileName   the file's name in the history directory
     * @param maxEntries the most entries kept
     * @param maxAgeMs   how long an entry is kept
     * @param clock      milliseconds since the epoch
     * @param reader     checks and rebuilds one stored entry; throws a runtime exception for an invalid one
     */
    HistoryJournal(String fileName, int maxEntries, long maxAgeMs, LongSupplier clock,
                   Function<JsonObject, Entry> reader) {
        this.fileName = fileName;
        this.maxEntries = maxEntries;
        this.maxAgeMs = maxAgeMs;
        this.clock = clock;
        this.reader = reader;
    }

    /**
     * One entry. The JSON form is what the file and the panel receive. It may be built late, so a stack trace is
     * rendered by the thread that writes the entry and not by the thread that logged it.
     */
    static final class Entry {
        private final long key;
        private final long time;
        private final String tag;
        private Supplier<String> source;
        private String json;

        /**
         * @param key    the entry's number, or its minute for the curve
         * @param time   when it happened, in milliseconds since the epoch
         * @param tag    the log level or the player event
         * @param source builds the JSON form; called once
         */
        Entry(long key, long time, String tag, Supplier<String> source) {
            this.key = key;
            this.time = time;
            this.tag = tag;
            this.source = source;
        }

        long key() {
            return key;
        }

        long time() {
            return time;
        }

        String tag() {
            return tag;
        }

        /** @return the entry as one line of JSON that can always be encoded as UTF-8 */
        synchronized String json() {
            if (json == null) {
                // Encoding replaces an unpaired surrogate, which the strict file encoder would refuse.
                json = new String(source.get().getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8);
                source = null;
            }
            return json;
        }
    }

    /** Gives the next number to a new entry. @return the number */
    synchronized long append(LongFunction<Entry> entry) {
        long seq = nextSeq++;
        newest = seq;
        put(entry.apply(seq));
        return seq;
    }

    /** Adds an entry under its own key and replaces one that has the same key. */
    synchronized void put(Entry entry) {
        if (entries.put(entry.key(), entry) != null) {
            left++;
        }
        unwritten.addLast(entry);
        if (unwritten.size() > maxEntries) {
            unwritten.removeFirst();
        }
        prune();
    }

    /**
     * The entries and the highest number given out, read at the same moment.
     *
     * @param entries oldest first
     * @param newest  0 when no entry was ever numbered
     */
    record Contents(List<Entry> entries, long newest) { }

    synchronized Contents contents() {
        return new Contents(entries(), newest);
    }

    /** @return the newest {@code max} entries with a key above {@code key}, oldest first */
    synchronized List<Entry> after(long key, int max) {
        prune();
        List<Entry> newestFirst = new ArrayList<>();
        for (Entry entry : entries.tailMap(key, false).descendingMap().values()) {
            if (newestFirst.size() == max) {
                break;
            }
            newestFirst.add(entry);
        }
        return newestFirst.reversed();
    }

    /** @return the entries, oldest first */
    synchronized List<Entry> entries() {
        prune();
        return new ArrayList<>(entries.values());
    }

    /** @return a number that every entry added later exceeds */
    synchronized long lastSeq() {
        return nextSeq - 1;
    }

    /** @return the number every entry added since the file was read exceeds, or -1 while it has not been read */
    synchronized long loadedSeq() {
        return loadedSeq;
    }

    private void prune() {
        long oldest = clock.getAsLong() - maxAgeMs;
        while (!entries.isEmpty()
                && (entries.size() > maxEntries || entries.firstEntry().getValue().time() < oldest)) {
            entries.pollFirstEntry();
            left++;
        }
    }

    /**
     * Takes over the file of {@code server}, or starts empty when there is none, it belongs to another server or it
     * cannot be read.
     *
     * @param directory the history directory, or {@code null} to keep the history in memory only
     * @param server    the linked server's id
     * @param firstSeq  the lowest number this run may start with
     */
    void load(Path directory, String server, long firstSeq) {
        file = directory == null ? null : directory.resolve(fileName);
        serverId = server;
        failing = false;
        retryAt = System.nanoTime();
        long last = file != null && Files.exists(file, LinkOption.NOFOLLOW_LINKS) ? read() : 0L;
        synchronized (this) {
            newest = Math.max(newest, last);
            nextSeq = Math.max(nextSeq, Math.max(last + 1, firstSeq));
            loadedSeq = nextSeq - 1;
            prune();
            // The header is written again when anything was dropped, so it still names the last number.
            rewrite = file != null && (left > 0 || !Files.exists(file));
        }
        rewrittenAt = System.nanoTime();
    }

    /** Reads the file into memory. @return the last number it records */
    private long read() {
        long last = 0L;
        int damaged = 0;
        try {
            if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)
                    || Files.size(file) > 3L * maxEntries * MAX_ENTRY_BYTES) {
                throw new IOException("not a history file");
            }
            // A decoder that replaces malformed bytes: only the damaged line is lost.
            try (BufferedReader lines = new BufferedReader(
                    new InputStreamReader(Files.newInputStream(file), StandardCharsets.UTF_8))) {
                JsonObject header = JsonParser.parseString(String.valueOf(lines.readLine())).getAsJsonObject();
                if (header.get("version").getAsInt() != FORMAT_VERSION) {
                    throw new IOException("unknown format");
                }
                if (!serverId.equals(header.get("serverId").getAsString())) {
                    synchronized (this) {
                        left++;
                    }
                    return 0L;
                }
                last = header.get(LAST_SEQ).getAsLong();
                for (String line = lines.readLine(); line != null; line = lines.readLine()) {
                    try {
                        last = Math.max(last, restore(line));
                    } catch (RuntimeException invalid) {
                        damaged++;
                    }
                }
            }
        } catch (IOException | RuntimeException unreadable) {
            damaged++;
        }
        if (damaged > 0) {
            synchronized (this) {
                left++;
            }
            PanelConnectionLog.log(Level.WARNING, "UltiCloud: part of the local history file " + fileName
                    + " could not be read and was dropped.");
        }
        return last;
    }

    /** Takes one stored line into memory. @return the entry's key */
    private long restore(String line) {
        Entry entry = reader.apply(JsonParser.parseString(line).getAsJsonObject());
        synchronized (this) {
            if (entries.put(entry.key(), entry) != null || entries.size() > maxEntries) {
                left++;
            }
            if (entries.size() > maxEntries) {
                entries.pollFirstEntry();
            }
        }
        return entry.key();
    }

    /**
     * Writes what is not in the file yet.
     *
     * @param last whether this is the last chance, so a recent failure does not postpone it
     */
    void flush(boolean last) {
        if (file == null || (failing && !last && System.nanoTime() - retryAt < 0)) {
            return;
        }
        List<Entry> batch;
        long lastSeq;
        synchronized (this) {
            prune();
            rewrite |= left >= maxEntries || (left > 0 && System.nanoTime() - rewrittenAt >= REWRITE_PERIOD_NANOS);
            batch = new ArrayList<>(rewrite ? entries.values() : unwritten);
            unwritten = new ArrayDeque<>();
            lastSeq = newest;
            if (rewrite) {
                left = 0;
            }
        }
        try {
            if (rewrite) {
                if (!batch.isEmpty() || Files.exists(file, LinkOption.NOFOLLOW_LINKS)) {
                    rewriteWith(batch, lastSeq);
                    rewrite = false;
                    rewrittenAt = System.nanoTime();
                }
            } else if (!batch.isEmpty()) {
                append(batch);
            }
            failing = false;
        } catch (IOException | RuntimeException failure) {
            rewrite = true;
            retryAt = System.nanoTime() + RETRY_NANOS;
            if (!failing) {
                failing = true;
                PanelConnectionLog.log(Level.WARNING, "UltiCloud: the local history file " + fileName
                        + " could not be written (" + failure.getClass().getSimpleName()
                        + "). History since the last write is lost if the server stops now.");
            }
        }
    }

    private void rewriteWith(List<Entry> all, long lastSeq) throws IOException {
        Path directory = file.getParent();
        if (!Files.exists(directory)) {
            boolean posix = directory.getFileSystem().supportedFileAttributeViews().contains("posix");
            Files.createDirectories(directory, posix ? new FileAttribute<?>[] {
                PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------"))
            } : new FileAttribute<?>[0]);
        }
        JsonObject header = new JsonObject();
        header.addProperty("version", FORMAT_VERSION);
        header.addProperty("serverId", serverId);
        header.addProperty(LAST_SEQ, lastSeq);
        OwnerOnlyAtomicFile.write(file, fileName + TEMPORARY, out -> {
            out.write(header + "\n");
            for (Entry entry : all) {
                out.write(entry.json() + "\n");
            }
        });
    }

    /** Never creates the file: one that disappeared is written again from memory, header included. */
    private void append(List<Entry> batch) throws IOException {
        try (FileChannel channel = FileChannel.open(file, StandardOpenOption.WRITE, StandardOpenOption.APPEND,
                LinkOption.NOFOLLOW_LINKS)) {
            StringBuilder text = new StringBuilder();
            for (Entry entry : batch) {
                text.append(entry.json()).append('\n');
            }
            ByteBuffer bytes = ByteBuffer.wrap(text.toString().getBytes(StandardCharsets.UTF_8));
            while (bytes.hasRemaining()) {
                channel.write(bytes);
            }
        }
    }

    /**
     * Forgets every entry and removes the file, loaded or not. Numbers are not given out again.
     *
     * @param directory the history directory, or {@code null} for the one of the last {@link #load}
     */
    void delete(Path directory) {
        synchronized (this) {
            entries.clear();
            unwritten.clear();
            left = 0;
        }
        Path stored = directory == null ? file : directory.resolve(fileName);
        file = null;
        if (stored == null) {
            return;
        }
        try {
            Files.deleteIfExists(stored);
            Files.deleteIfExists(stored.resolveSibling(fileName + TEMPORARY));
        } catch (IOException failure) {
            PanelConnectionLog.log(Level.WARNING, "UltiCloud: the local history file " + fileName
                    + " could not be deleted (" + failure.getClass().getSimpleName()
                    + "). Delete it by hand; it is no longer used.");
        }
    }
}
