package com.ultikits.ultitools.utils;

import static com.ultikits.ultitools.text.Arg.string;
import static com.ultikits.ultitools.utils.ModuleFileTransactions.GENERATION;
import static com.ultikits.ultitools.utils.ModuleFileTransactions.GSON;
import static com.ultikits.ultitools.utils.ModuleFileTransactions.LOGGER;

import java.io.File;
import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.logging.Level;
import java.util.stream.Stream;

import com.google.gson.JsonParseException;
import com.ultikits.ultitools.utils.ModuleFileTransactions.CrashPoints;
import com.ultikits.ultitools.utils.ModuleFileTransactions.Record;
import com.ultikits.ultitools.utils.ModuleFileTransactions.RecordRefused;
import com.ultikits.ultitools.utils.ModuleFileTransactions.Removal;

final class ModuleTransactionJournal {

    private static final String RECORD_SUFFIX = ".json";
    private static final String TEMPORARY_PREFIX = "record-";
    private static final String TEMPORARY_SUFFIX = ".tmp";
    static final String STAGED_FOLDER = "staged";
    static final String BACKUP_FOLDER = "backup";

    private final ModuleFileTransactions transactions;

    ModuleTransactionJournal(ModuleFileTransactions transactions) {
        this.transactions = transactions;
    }

    void publish(Record record, Record previous) throws IOException {
        if (previous != null && !idOf(record).equals(idOf(previous))) {
            record.supersedes = idOf(previous);
        }
        writeRecord(record);
        GENERATION.incrementAndGet();
        if (record.supersedes != null) {
            try {
                purgeSuperseded(record);
            } catch (IOException cleanup) {
                // The new journal is authoritative even if cleanup could not finish; startup retries.
                LOGGER.log(Level.WARNING, "An obsolete transaction could not be cleaned up", cleanup);
            }
        }
    }

    void purgeSuperseded(Record record) throws IOException {
        String previousId = record.supersedes;
        if (previousId == null) {
            return;
        }
        if (!previousId.matches("(?:install|update|remove)-[0-9a-f]{16}") || previousId.equals(idOf(record))) {
            throw new IOException("unrecognised predecessor of " + idOf(record));
        }
        // The validated id is exactly a journal basename, never an arbitrary path.
        File retiredFile = new File(transactions.transactionsFolder, previousId + RECORD_SUFFIX);
        Files.deleteIfExists(retiredFile.toPath());
        deleteTree(new File(transactions.transactionsFolder, previousId));
        record.supersedes = null;
        try {
            writeRecord(record);
        } catch (IOException failure) {
            record.supersedes = previousId;
            throw failure;
        }
    }

    static java.util.Set<String> supersededIds(List<Record> records) {
        var ids = new java.util.HashSet<String>();
        for (Record record : records) {
            if (record.supersedes != null) {
                ids.add(record.supersedes);
            }
        }
        return ids;
    }

    String removePendingRecord(Record record) {
        try {
            purgeSuperseded(record);
            // Unlink the authoritative journal first. A scratch directory left after that cannot apply.
            Files.delete(recordFileOf(record).toPath());
        } catch (IOException | SecurityException failure) {
            return describe(failure);
        }
        deleteTree(workFolder(record));
        return null;
    }

    /**
     * A file's SHA-256, failing with the reason it cannot be read. {@link #sha256Of(File)} returns
     * {@code null} instead, which its other callers treat as a refusal or a held state; a recorded
     * removal needs the reason, and must not read "cannot be read" as "a different file".
     */
    static String readSha256(File file) throws IOException {
        try {
            return ResourceHashSidecar.sha256(file);
        } catch (java.io.UncheckedIOException e) {
            throw e.getCause();
        } catch (SecurityException e) {
            throw new IOException(file.getAbsolutePath() + ": access denied: " + describe(e), e);
        }
    }

    /**
     * The working folder and its two subfolders are this class's own; one that is a symbolic link
     * would take every name confined to it somewhere else, so the record is refused. (The
     * transactions folder itself, and the modules folder, may be links an operator set up.)
     */
    void refuseLinkedFolders(Record record) throws RecordRefused {
        File work = workFolder(record);
        for (File folder : new File[]{work, new File(work, BACKUP_FOLDER), new File(work, STAGED_FOLDER)}) {
            if (Files.isSymbolicLink(folder.toPath())) {
                throw new RecordRefused(folder.getAbsolutePath() + " is a symbolic link");
            }
        }
    }

    File stagedOf(Record record) throws RecordRefused {
        // The folder is this transaction's working folder plus a constant; the record's name goes
        // through confined(), which refuses anything but a plain JAR name directly inside it.
        // nosemgrep: java_inject_rule-SpotbugsPathTraversalAbsolute
        return confined(new File(workFolder(record), STAGED_FOLDER), record.stagedName);
    }

    File backupOf(Record record) throws RecordRefused {
        // The folder is this transaction's working folder plus a constant; the record's name goes
        // through confined(), which refuses anything but a plain JAR name directly inside it.
        // nosemgrep: java_inject_rule-SpotbugsPathTraversalAbsolute
        return confined(new File(workFolder(record), BACKUP_FOLDER), record.oldName);
    }

    /**
     * The record files, sorted by name.
     *
     * @return the records; empty when the transactions folder does not exist
     * @throws IOException when the folder exists -- or cannot be shown not to -- but cannot be
     *                     listed; a failed listing is never read as "no records"
     */
    List<File> recordFiles() throws IOException {
        File[] files;
        try {
            files = transactions.transactionsFolder.listFiles((dir, name) -> name.endsWith(RECORD_SUFFIX));
            if (files == null && Files.notExists(transactions.transactionsFolder.toPath())) {
                return Collections.emptyList();
            }
        } catch (SecurityException e) {
            throw new IOException(transactions.transactionsFolder.getAbsolutePath() + " cannot be listed: " + describe(e), e);
        }
        if (files == null) {
            throw new IOException(transactions.transactionsFolder.getAbsolutePath() + " cannot be listed");
        }
        List<File> sorted = new ArrayList<>();
        Collections.addAll(sorted, files);
        sorted.sort((a, b) -> a.getName().compareTo(b.getName()));
        return sorted;
    }

    Record readRecordOrReport(File recordFile) {
        try {
            Record record = readRecord(recordFile);
            String problem = record == null ? "unrecognised record" : problemWith(record, recordFile);
            if (problem != null) {
                transactions.report(Level.WARNING, UpmKeys.START_RECORD_REFUSED,
                        string("file", String.valueOf(recordFile.getAbsolutePath())),
                        string("reason", String.valueOf(problem)));
                return null;
            }
            return record;
        } catch (IOException | JsonParseException e) {
            transactions.report(Level.WARNING, UpmKeys.START_RECORD_UNREADABLE,
                    string("file", String.valueOf(recordFile.getAbsolutePath())),
                    string("error", String.valueOf(describe(e))));
            return null;
        }
    }

    /**
     * Why a record read from a file cannot be carried out, or {@code null} when it can: the one
     * validation start-up and staging share.
     */
    String problemWith(Record record, File recordFile) {
        if (!(Record.INSTALL.equals(record.type) || Record.UPDATE.equals(record.type) || Record.REMOVE.equals(record.type))
                || record.key == null || record.state == null
                || !recordFile.getName().equals(recordFileOf(record).getName())) {
            return "unrecognised record";
        }
        String missing = missingField(record);
        return missing == null ? null : "missing field " + missing;
    }

    /** The first field a record of its type needs and lacks, or {@code null} when it is complete. */
    private static String missingField(Record record) {
        if (Record.REMOVE.equals(record.type)) {
            if (record.removals == null || record.removals.isEmpty()) {
                return "removals";
            }
            for (Removal removal : record.removals) {
                if (removal == null || removal.name == null || removal.sha256 == null) {
                    return "removals[].name/sha256";
                }
            }
            return null;
        }
        if (Record.UPDATE.equals(record.type) && (record.oldName == null || record.oldVersion == null
                || record.oldSha256 == null)) {
            return record.oldName == null ? "oldName" : record.oldVersion == null ? "oldVersion" : "oldSha256";
        }
        String[][] fields = {
            {"moduleName", record.moduleName}, {"stagedName", record.stagedName}, {"targetName", record.targetName},
            {"newVersion", record.newVersion}, {"stagedSha256", record.stagedSha256}};
        for (String[] field : fields) {
            if (field[1] == null) {
                return field[0];
            }
        }
        return null;
    }

    /**
     * Reads one record.
     *
     * @return the record, or {@code null} for an empty file
     * @throws IOException when the file cannot be read, or cannot be parsed as a record -- a parse
     *                     failure (Gson's unchecked {@link JsonParseException}, or any other unchecked
     *                     exception while parsing) becomes an {@code IOException} naming the file, so
     *                     every reader handles a malformed record through its checked path
     */
    @SuppressWarnings("PMD.AvoidCatchingGenericException") // any parse failure means "this record cannot be read"
    static Record readRecord(File recordFile) throws IOException {
        try (Reader reader = Files.newBufferedReader(recordFile.toPath(), StandardCharsets.UTF_8)) {
            return GSON.fromJson(reader, Record.class);
        } catch (RuntimeException malformed) {
            throw new IOException(recordFile.getAbsolutePath() + " is not a readable record: " + describe(malformed),
                    malformed);
        }
    }

    /**
     * Writes and forces a temporary file in the same folder, then moves it atomically over the
     * record, so a crash leaves either the previous record or the new one, never a torn file.
     */
    private void writeRecord(Record record) throws IOException {
        File recordFile = recordFileOf(record);
        // A denied file access (SecurityException) is an IOException here, so every caller's
        // checked path -- a failure result, discarding the staging, a report line -- runs (Codex, #561).
        deniedAsIo(recordFile, () -> {
            Files.createDirectories(transactions.transactionsFolder.toPath());
            Path temporary = Files.createTempFile(transactions.transactionsFolder.toPath(), TEMPORARY_PREFIX, TEMPORARY_SUFFIX);
            try {
                try (Writer writer = Files.newBufferedWriter(temporary, StandardCharsets.UTF_8)) {
                    GSON.toJson(record, writer);
                }
                try (FileChannel channel = FileChannel.open(temporary, StandardOpenOption.WRITE)) {
                    channel.force(true);
                }
                transactions.crashPoints.reached(CrashPoints.BEFORE_RECORD_MOVED);
                Files.move(temporary, recordFile.toPath(), StandardCopyOption.ATOMIC_MOVE,
                        StandardCopyOption.REPLACE_EXISTING);
            } finally {
                // Gone once moved; a leftover is never a record and the next start sweeps it.
                deleteQuietly(temporary.toFile());
            }
        });
    }

    /** File work that may fail with an {@link IOException}. */
    @FunctionalInterface
    private interface FileWork {
        void run() throws IOException;
    }

    /**
     * Runs {@code work}, turning a denied file access -- a {@link SecurityException} from any of its
     * {@code Files} calls -- into an {@link IOException} naming {@code file}, so a caller that handles
     * the checked failure handles this one too.
     */
    private static void deniedAsIo(File file, FileWork work) throws IOException {
        try {
            work.run();
        } catch (SecurityException denied) {
            throw new IOException(file.getAbsolutePath() + ": access denied: " + describe(denied), denied);
        }
    }

    /**
     * {@link #writeRecord(Record)} at start-up, where a failure is a report line, not an abort.
     *
     * @return whether the record is on disk
     */
    boolean persist(Record record) {
        try {
            writeRecord(record);
            return true;
        } catch (IOException e) {
            transactions.report(Level.SEVERE, UpmKeys.START_RECORD_WRITE_FAILED,
                    string("file", String.valueOf(recordFileOf(record).getAbsolutePath())),
                    string("error", String.valueOf(describe(e))));
            return false;
        }
    }

    /** A crash while writing a record leaves a temporary file; it is never a record. */
    void deleteTemporaryRecords() {
        File[] temporaries;
        try {
            temporaries = transactions.transactionsFolder.listFiles((dir, name) -> name.startsWith(TEMPORARY_PREFIX)
                    && name.endsWith(TEMPORARY_SUFFIX));
        } catch (SecurityException e) {
            // Clean-up only: a leftover temporary file is never read as a record.
            LOGGER.log(Level.FINE, "Could not list " + transactions.transactionsFolder, e);
            return;
        }
        if (temporaries != null) {
            for (File temporary : temporaries) {
                deleteQuietly(temporary);
            }
        }
    }

    /**
     * A working folder no record refers to was left by a crash during staging, before its record
     * was written: it can hold only a partial download, which is deleted. One that holds a kept old
     * JAR is never deleted without its record; it is reported instead.
     */
    void sweepOrphanWorkFolders(List<String> ids) {
        File[] folders;
        try {
            folders = transactions.transactionsFolder.listFiles(File::isDirectory);
        } catch (SecurityException e) {
            // Clean-up only: an orphan folder is left for a later start, never deleted unread.
            LOGGER.log(Level.FINE, "Could not list " + transactions.transactionsFolder, e);
            return;
        }
        if (folders == null) {
            return;
        }
        for (File folder : folders) {
            if (ids.contains(folder.getName())) {
                continue;
            }
            File backups = new File(folder, BACKUP_FOLDER);
            if (mayHoldFiles(backups)) {
                String[] kept = namesIn(backups);
                transactions.report(Level.WARNING, UpmKeys.START_UPDATE_ORPHAN_BACKUP,
                        string("folder", String.valueOf(backups.getAbsolutePath())),
                        string("files", String.valueOf(kept == null ? "(the folder cannot be listed)" : String.join(", ", kept))));
            } else {
                deleteTree(folder);
            }
        }
    }

    File recordFileOf(Record record) {
        // idOf() is a lower-cased type plus 16 hex digits of a SHA-256: no separator or ".." can
        // reach the name, whatever the record contains.
        // nosemgrep: java_inject_rule-SpotbugsPathTraversalAbsolute
        return new File(transactions.transactionsFolder, idOf(record) + RECORD_SUFFIX);
    }

    File workFolder(Record record) {
        // Same name as recordFileOf() without the suffix: a hash, never text from the record.
        // nosemgrep: java_inject_rule-SpotbugsPathTraversalAbsolute
        return new File(transactions.transactionsFolder, idOf(record));
    }

    /** The name a record's files take: its type and a hash of its key, never text from the record. */
    static String idOf(Record record) {
        return record.type.toLowerCase(Locale.ROOT) + "-"
                + sha256(record.type + ":" + record.key).substring(0, 16);
    }

    static String stripSuffix(String name) {
        return name.endsWith(RECORD_SUFFIX) ? name.substring(0, name.length() - RECORD_SUFFIX.length()) : name;
    }

    /**
     * Resolves a file name a record carries against the one folder it belongs to, refusing any
     * name that would leave it.
     *
     * @param folder the folder the name belongs to
     * @param name   the name from the record
     * @return the file
     * @throws RecordRefused when the name is not a plain name inside {@code folder}
     */
    static File confined(File folder, String name) throws RecordRefused {
        if (name == null || name.isEmpty() || ".".equals(name) || "..".equals(name)
                || name.indexOf('/') >= 0 || name.indexOf('\\') >= 0 || name.indexOf('\0') >= 0) {
            throw new RecordRefused("not a plain file name: " + name);
        }
        if (!isJarName(name)) {
            throw new RecordRefused("not a JAR file name: " + name);
        }
        // This is the confinement itself: the name was refused above unless it is a plain JAR file
        // name, and the canonical check below refuses one that resolves anywhere but directly in
        // the folder (a link included).
        // nosemgrep: java_inject_rule-SpotbugsPathTraversalAbsolute
        File file = new File(folder, name);
        if (!isDirectChild(folder, file)) {
            throw new RecordRefused(file.getAbsolutePath() + " resolves outside " + folder.getAbsolutePath());
        }
        return file;
    }

    /**
     * Whether a folder holds anything, or might: {@code true} when it lists an entry, and also
     * when it exists (or cannot be shown not to) but cannot be listed -- a failed listing is never
     * read as an empty folder.
     */
    static boolean mayHoldFiles(File folder) {
        String[] names = namesIn(folder);
        if (names != null) {
            return names.length > 0;
        }
        try {
            return !Files.notExists(folder.toPath());
        } catch (SecurityException e) {
            return true;
        }
    }

    /** The names in a folder, or {@code null} when it does not exist or cannot be listed. */
    private static String[] namesIn(File folder) {
        try {
            return folder.list();
        } catch (SecurityException e) {
            return null;
        }
    }

    /** Whether a file name is one the module loader would load: it ends in {@code .jar}. */
    static boolean isJarName(String name) {
        return name != null && name.endsWith(".jar");
    }

    /** Whether {@code file}, canonicalised, sits directly in {@code folder}, canonicalised. */
    static boolean isDirectChild(File folder, File file) {
        try {
            File parent = file.getCanonicalFile().getParentFile();
            return parent != null && parent.equals(folder.getCanonicalFile());
        } catch (IOException | SecurityException e) {
            return false;
        }
    }

    static boolean exists(File file) {
        return Files.exists(file.toPath(), LinkOption.NOFOLLOW_LINKS);
    }

    static String canonicalPath(File file) {
        try {
            return file.getCanonicalPath();
        } catch (IOException | SecurityException e) {
            return file.getAbsolutePath();
        }
    }

    static boolean deleteQuietly(File file) {
        try {
            Files.deleteIfExists(file.toPath());
            return true;
        } catch (IOException | SecurityException e) {
            LOGGER.log(Level.FINE, "Could not delete " + file, e);
            return false;
        }
    }

    /**
     * Deletes what staging put in a working folder, and the folder itself only if nothing else is
     * in it -- a kept old JAR is never deleted by staging.
     */
    static void discardStaging(File work) {
        deleteTree(new File(work, STAGED_FOLDER));
        // Deleted only when shown empty: a folder that cannot be listed may hold a kept old JAR.
        if (!mayHoldFiles(work)) {
            deleteQuietly(work);
        }
    }

    /**
     * Deletes a folder this class derived itself (never one named by a record), bottom-up.
     *
     * @return whether it is gone
     */
    static boolean deleteTree(File folder) {
        // The existence check is inside the guard too: a denied access here is "not deleted", never an
        // exception, so discarding a staging or cancelling an update cannot throw (Codex, #561).
        try {
            if (!Files.exists(folder.toPath(), LinkOption.NOFOLLOW_LINKS)) {
                return true;
            }
            walkAndDelete(folder);
            return true;
        } catch (IOException | SecurityException | java.io.UncheckedIOException e) {
            LOGGER.log(Level.FINE, "Could not delete " + folder, e);
            return false;
        }
    }

    /** Deletes {@code folder} and everything under it, deepest first. */
    private static void walkAndDelete(File folder) throws IOException {
        try (Stream<Path> walk = Files.walk(folder.toPath())) {
            List<Path> paths = new ArrayList<>();
            walk.forEach(paths::add);
            Collections.reverse(paths);
            for (Path path : paths) {
                Files.deleteIfExists(path);
            }
        }
    }

    static String describe(Throwable error) {
        String message = error.getMessage();
        return message == null ? error.getClass().getSimpleName() : error.getClass().getSimpleName() + ": " + message;
    }

    static String sha256(byte[] bytes) {
        try {
            return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (java.security.NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException("SHA-256 is required", unavailable);
        }
    }

    static String sha256(String text) {
        return ResourceHashSidecar.sha256(text.getBytes(StandardCharsets.UTF_8));
    }

    /** A file's SHA-256 through the framework's one hashing helper, or {@code null} when it cannot be read. */
    static String sha256Of(File file) {
        try {
            return ResourceHashSidecar.sha256(file);
        } catch (java.io.UncheckedIOException | SecurityException e) {
            LOGGER.log(Level.FINE, "Could not read " + file, e);
            return null;
        }
    }
}
