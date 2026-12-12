package com.ultikits.ultitools.utils;

import static com.ultikits.ultitools.text.Arg.string;
import static com.ultikits.ultitools.utils.ModuleFileTransactions.normalize;
import static com.ultikits.ultitools.utils.ModuleFileTransactions.text;
import static com.ultikits.ultitools.utils.ModuleTransactionJournal.describe;
import static com.ultikits.ultitools.utils.ModuleTransactionJournal.idOf;
import static com.ultikits.ultitools.utils.ModuleTransactionJournal.isDirectChild;
import static com.ultikits.ultitools.utils.ModuleTransactionJournal.isJarName;
import static com.ultikits.ultitools.utils.ModuleTransactionJournal.readSha256;
import static com.ultikits.ultitools.utils.ModuleTransactionJournal.sha256;
import static com.ultikits.ultitools.utils.ModuleTransactionJournal.supersededIds;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.logging.Level;

import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.text.MessageKey;
import com.ultikits.ultitools.utils.ModuleFileTransactions.Dependencies;
import com.ultikits.ultitools.utils.ModuleFileTransactions.DownloadKey;
import com.ultikits.ultitools.utils.ModuleFileTransactions.FailureMessage;
import com.ultikits.ultitools.utils.ModuleFileTransactions.Record;
import com.ultikits.ultitools.utils.ModuleFileTransactions.RecordRefused;
import com.ultikits.ultitools.utils.ModuleFileTransactions.Removal;
import com.ultikits.ultitools.utils.ModuleFileTransactions.RemovedModule;
import org.jetbrains.annotations.Nullable;

final class ModulePendingTransactions {

    private final ModuleFileTransactions transactions;

    private final ModuleTransactionJournal journal;
    private final ModuleTransactionStartup startup;
    private final Object lock;
    private final Map<DownloadKey, Record> staging;
    private final Set<DownloadKey> cancelled;
    private final Dependencies dependencies;

    ModulePendingTransactions(ModuleFileTransactions transactions, ModuleTransactionJournal journal,
                              ModuleTransactionStartup startup, Object lock, Map<DownloadKey, Record> staging,
                              Set<DownloadKey> cancelled, Dependencies dependencies) {
        this.transactions = transactions;
        this.journal = journal;
        this.startup = startup;
        this.lock = lock;
        this.staging = staging;
        this.cancelled = cancelled;
        this.dependencies = dependencies;
    }

    DownloadKey activeDownload(RemovedModule identity, boolean includeCancelled) {
        for (var download : staging.entrySet()) {
            DownloadKey slot = download.getKey();
            if (transactions.transactionsFolder.equals(slot.folder()) && (includeCancelled || !cancelled.contains(slot))
                    && matches(identity, download.getValue())) {
                return slot;
            }
        }
        return null;
    }

    record Stored(Record record, String revision) { }

    static final class UnreadableRecord extends IOException {
        private static final long serialVersionUID = 1L;
        private final File file;

        UnreadableRecord(File file, Exception cause) {
            super(file.getAbsolutePath() + ": " + cause.getMessage(), cause);
            this.file = file;
        }

        ModuleFileTransactions.StageResult refusal(String previousFailure) {
            return ModuleFileTransactions.StageResult.failed(previousFailure, UpmKeys.REASON_RECORD_UNREADABLE,
                    file.getAbsolutePath(), text(getCause().getMessage()));
        }
    }

    private List<Stored> liveRecords(Record direct) throws IOException {
        var records = new ArrayList<Stored>();
        for (File file : journal.recordFiles()) {
            try {
                byte[] bytes = Files.readAllBytes(file.toPath());
                Record record = journal.decodeRecord(new String(bytes, StandardCharsets.UTF_8));
                String problem = record == null ? "empty record" : transactions.problemWith(record, file);
                if (problem != null) {
                    throw new IOException(problem);
                }
                if (!journal.rolledBack(record)) {
                    records.add(new Stored(record, sha256(bytes).substring(0, 16)));
                }
            } catch (IOException | RuntimeException invalid) {
                if (direct != null && ModuleTransactionJournal.isRecordForKey(file, direct.key)) {
                    throw new UnreadableRecord(file, invalid);
                }
                dependencies.logger().log(Level.FINE, "Could not list " + file, invalid);
            }
        }
        var superseded = supersededIds(records.stream().map(Stored::record).toList());
        return records.stream().filter(stored -> !superseded.contains(idOf(stored.record))).toList();
    }

    java.util.Optional<Stored> findStored(RemovedModule identity, Record direct) throws IOException {
        return liveRecords(direct).stream().filter(stored -> matches(identity, stored.record)).findFirst();
    }

    static RemovedModule identityOf(Record record) {
        var files = new ArrayList<>(record.removals.stream().map(removal -> removal.name).toList());
        files.add(record.oldName);
        files.add(record.targetName);
        return new RemovedModule(Collections.singletonList(record.key), Collections.singletonList(record.moduleName), files);
    }

    static RemovedModule identityOf(String name) {
        return new RemovedModule(List.of(name), List.of(name), List.of(name));
    }

    private static boolean matches(RemovedModule identity, Record record) {
        return identity.matches(record.key, record.moduleName, record.oldName)
                || identity.matches(null, null, record.targetName)
                || record.removals.stream().anyMatch(removal -> identity.matches(null, null, removal.name));
    }

    static String displayName(Record record) {
        return record.moduleName == null || record.moduleName.isBlank() ? record.key : record.moduleName;
    }

    static PendingChanges.Kind kindOf(Record record) {
        return switch (record.type) {
            case Record.INSTALL -> PendingChanges.Kind.INSTALL;
            case Record.UPDATE -> PendingChanges.Kind.UPDATE;
            default -> PendingChanges.Kind.UNINSTALL;
        };
    }

    private static PendingChanges.State stateOf(Record record) {
        return switch (record.state) {
            case Record.PENDING -> PendingChanges.State.PENDING;
            case Record.FAILED -> PendingChanges.State.FAILED;
            case Record.NEEDS_OPERATOR -> PendingChanges.State.NEEDS_OPERATOR;
            default -> PendingChanges.State.IN_PROGRESS;
        };
    }

    private PendingChanges.PendingChange pendingView(Record record, String revision, boolean downloading) {
        PendingChanges.Kind kind = kindOf(record);
        List<String> files = kind == PendingChanges.Kind.UNINSTALL
                ? record.removals.stream().map(removal -> removal.name).toList()
                : record.targetName == null ? List.of() : List.of(record.targetName);
        String module = displayName(record);
        return new PendingChanges.PendingChange(idOf(record), revision, kind, module, record.fromVersion,
                record.newVersion, files, record.requestedAt, record.requestedBy,
                downloading ? PendingChanges.State.DOWNLOADING : stateOf(record), failureText(record),
                downloading ? null : journal.recordFileOf(record), kind == PendingChanges.Kind.UNINSTALL
                ? removalContent(record) : ModuleContent.NONE);
    }

    PendingChanges.Snapshot pendingSnapshot() {
        synchronized (lock) {
            var entries = new ArrayList<PendingChanges.PendingChange>();
            try {
                for (Stored stored : liveRecords(null)) {
                    if (activeDownload(identityOf(stored.record), false) == null) {
                        entries.add(pendingView(stored.record, stored.revision, false));
                    }
                }
            } catch (IOException | SecurityException unreadable) {
                dependencies.logger().log(Level.WARNING, "Could not list module transactions", unreadable);
            }
            for (var download : staging.entrySet()) {
                if (transactions.transactionsFolder.equals(download.getKey().folder()) && !cancelled.contains(download.getKey())) {
                    entries.add(pendingView(download.getValue(), null, true));
                }
            }
            entries.sort(Comparator.comparing(PendingChanges.PendingChange::requestedAt,
                    Comparator.nullsFirst(Comparator.naturalOrder())).thenComparing(PendingChanges.PendingChange::id));
            int size = entries.size();
            return new PendingChanges.Snapshot(entries.subList(0, Math.min(size, PendingChanges.MAX_ITEMS)),
                    Math.max(0, size - PendingChanges.MAX_ITEMS), journal.generation());
        }
    }

    /**
     * Finds the catalogue identity of a queued change without consulting update scan results.
     *
     * @param name a module name, catalogue identifier or JAR name
     * @return the queued catalogue identifier, or null if the change cannot be identified
     */
    String pendingIdentifyString(String name) {
        if (name == null || name.isBlank()) {
            return null;
        }
        synchronized (lock) {
            var matches = pendingMatches(name);
            return matches.size() == 1 ? normalize(matches.getFirst().record.key) : null;
        }
    }

    PendingChanges.PendingChange findPending(String name) {
        synchronized (lock) {
            var matches = pendingMatches(name);
            if (matches.size() != 1) {
                return null;
            }
            var match = matches.getFirst();
            return pendingView(match.record, match.revision, match.revision == null);
        }
    }

    // Use the same visible changes as the snapshot, before its display limit.
    private List<Stored> pendingMatches(String name) {
        var identity = identityOf(name);
        var results = new ArrayList<Stored>();
        try {
            for (Stored stored : liveRecords(null)) {
                if (matches(identity, stored.record) && activeDownload(identityOf(stored.record), false) == null) {
                    results.add(stored);
                }
            }
        } catch (IOException | SecurityException failure) {
            dependencies.logger().log(Level.WARNING, "Could not read module transactions", failure);
            return List.of();
        }
        for (var download : staging.entrySet()) {
            var slot = download.getKey();
            if (transactions.transactionsFolder.equals(slot.folder()) && !cancelled.contains(slot)
                    && matches(identity, download.getValue())) {
                results.add(new Stored(download.getValue(), null));
            }
        }
        return results;
    }

    PendingChanges.RevokeResult revokePending(String id, String expectedRevision, boolean checkRevision) {
        synchronized (lock) {
            try {
                for (var download : staging.entrySet()) {
                    if (transactions.transactionsFolder.equals(download.getKey().folder()) && !cancelled.contains(download.getKey())
                            && idOf(download.getValue()).equals(id)) {
                        if (checkRevision && expectedRevision != null) {
                            return PendingChanges.RevokeResult.changed();
                        }
                        cancelled.add(download.getKey());
                        return PendingChanges.RevokeResult.revoked(pendingView(download.getValue(), null, true));
                    }
                }
                for (Stored stored : liveRecords(null)) {
                    if (idOf(stored.record).equals(id)) {
                        if (activeDownload(identityOf(stored.record), false) != null
                                || checkRevision && !stored.revision.equals(expectedRevision)) {
                            return PendingChanges.RevokeResult.changed();
                        }
                        var before = pendingView(stored.record, stored.revision, false);
                        if (!before.revocable()) {
                            return PendingChanges.RevokeResult.notRevocable(before);
                        }
                        String error = cancelPending(stored.record);
                        return error == null ? PendingChanges.RevokeResult.revoked(before)
                                : PendingChanges.RevokeResult.failed(error);
                    }
                }
                return PendingChanges.RevokeResult.notFound();
            } catch (IOException | SecurityException failure) {
                return PendingChanges.RevokeResult.failed(describe(failure));
            }
        }
    }

    PendingChanges.RevokeResult revokeByModule(String name) {
        synchronized (lock) {
            var matches = pendingMatches(name);
            if (matches.isEmpty()) {
                return PendingChanges.RevokeResult.notFound();
            }
            if (matches.size() > 1) {
                var choices = new ArrayList<String>();
                for (var match : matches) {
                    Record record = match.record;
                    var aliases = new java.util.LinkedHashSet<String>();
                    aliases.add(displayName(record));
                    aliases.add(record.key);
                    aliases.add(record.oldName);
                    aliases.add(record.targetName);
                    record.removals.forEach(removal -> aliases.add(removal.name));
                    aliases.remove(null);
                    choices.add(String.join(" / ", aliases));
                }
                String options = String.join(", ", choices);
                String error = dependencies.plain().apply(UpmKeys.REVOKE_AMBIGUOUS, new Arg[]{string("matches", options)});
                return PendingChanges.RevokeResult.failed(error.equals(UpmKeys.REVOKE_AMBIGUOUS.toString())
                        ? "Multiple matches (" + options + "). Use /upm revoke with a unique name" : error);
            }
            return revokePending(idOf(matches.getFirst().record), null, false);
        }
    }

    ModuleContent removalContent(Record record) {
        return dependencies.content().apply(record.removalIdentifyString, displayName(record));
    }

    Record cancelDownload(RemovedModule identity) {
        DownloadKey download = activeDownload(identity, false);
        if (download == null) {
            return null;
        }
        cancelled.add(download);
        return staging.get(download);
    }

    Removal captureRemoval(File file) throws IOException {
        if (!isDirectChild(transactions.modulesFolder, file) || !isJarName(file.getName())) {
            throw new IOException(file.getAbsolutePath() + " is not a JAR in " + transactions.modulesFolder.getAbsolutePath());
        }
        Removal removal = new Removal();
        removal.name = file.getName();
        removal.size = Files.size(file.toPath());
        removal.lastModified = Files.getLastModifiedTime(file.toPath()).toMillis();
        removal.sha256 = readSha256(file);
        return removal;
    }

    String cancelPending(Record record) {
        try {
            startup.checkPendingFiles(record);
        } catch (RecordRefused refusal) {
            return refusal.getMessage();
        }
        return journal.removePendingRecord(record);
    }

    /**
     * The records of this module's updates held for the operator, which {@code /upm uninstall} refuses
     * to go past (foreign-file rule): the module is matched as a cancellation matches it.
     *
     * @param removed the module an uninstall would remove
     * @return the record files, empty when there is none (or the folder cannot be listed)
     */
    List<String> heldForOperator(RemovedModule removed) {
        List<String> held = new ArrayList<>();
        synchronized (lock) {
            List<File> recordFiles;
            try {
                recordFiles = journal.recordFiles();
            } catch (IOException e) {
                return held;
            }
            for (File recordFile : recordFiles) {
                Record record = updateRecordIn(recordFile);
                if (record != null && Record.NEEDS_OPERATOR.equals(record.state)
                        && removed.matches(record.key, record.moduleName, record.oldName)) {
                    held.add(recordFile.getAbsolutePath());
                }
            }
        }
        return held;
    }

    /** The update record in {@code recordFile}, or {@code null} when it cannot be read or is not one. */
    private Record updateRecordIn(File recordFile) {
        try {
            Record record = journal.readRecord(recordFile);
            return record != null && Record.UPDATE.equals(record.type)
                    && recordFile.getName().equals(journal.recordFileOf(record).getName()) ? record : null;
        } catch (IOException e) {
            return null;
        }
    }

    @Nullable String failureText(Record record) {
        return failureText(record, dependencies.plain());
    }

    static @Nullable String failureText(Record record, BiFunction<MessageKey, Arg[], String> plain) {
        FailureMessage message = record.failureMessage;
        if (message == null || message.key() == null) {
            return record.failure;
        }
        String files = text(message.files());
        String rendered = plain.apply(message.key(), new Arg[]{string("files", files)});
        return rendered.equals(message.key().toString()) ? rendered + ": " + files : rendered;
    }
}
