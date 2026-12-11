package com.ultikits.ultitools.utils;

import static com.ultikits.ultitools.text.Arg.string;
import static com.ultikits.ultitools.utils.ModuleFileTransactions.CANCELLED;
import static com.ultikits.ultitools.utils.ModuleFileTransactions.GSON;
import static com.ultikits.ultitools.utils.ModuleFileTransactions.LOCK;
import static com.ultikits.ultitools.utils.ModuleFileTransactions.LOGGER;
import static com.ultikits.ultitools.utils.ModuleFileTransactions.STAGING;
import static com.ultikits.ultitools.utils.ModuleFileTransactions.normalize;
import static com.ultikits.ultitools.utils.ModuleFileTransactions.text;
import static com.ultikits.ultitools.utils.ModuleTransactionJournal.describe;
import static com.ultikits.ultitools.utils.ModuleTransactionJournal.idOf;
import static com.ultikits.ultitools.utils.ModuleTransactionJournal.isDirectChild;
import static com.ultikits.ultitools.utils.ModuleTransactionJournal.isJarName;
import static com.ultikits.ultitools.utils.ModuleTransactionJournal.readRecord;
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
import java.util.logging.Level;

import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.text.internal.FrameworkMessages;
import com.ultikits.ultitools.utils.ModuleFileTransactions.DownloadKey;
import com.ultikits.ultitools.utils.ModuleFileTransactions.FailureMessage;
import com.ultikits.ultitools.utils.ModuleFileTransactions.Record;
import com.ultikits.ultitools.utils.ModuleFileTransactions.RecordRefused;
import com.ultikits.ultitools.utils.ModuleFileTransactions.Removal;
import com.ultikits.ultitools.utils.ModuleFileTransactions.RemovedModule;
import org.bukkit.command.CommandSender;
import org.jetbrains.annotations.Nullable;

final class ModulePendingTransactions {

    private final ModuleFileTransactions transactions;

    private final ModuleTransactionJournal journal;
    private final ModuleTransactionStartup startup;

    ModulePendingTransactions(ModuleFileTransactions transactions) {
        this.transactions = transactions;
        journal = new ModuleTransactionJournal(transactions);
        startup = new ModuleTransactionStartup(transactions);
    }

    DownloadKey activeDownload(RemovedModule identity, boolean includeCancelled) {
        for (var download : STAGING.entrySet()) {
            DownloadKey slot = download.getKey();
            if (transactions.transactionsFolder.equals(slot.folder()) && (includeCancelled || !CANCELLED.contains(slot))
                    && matches(identity, download.getValue())) {
                return slot;
            }
        }
        return null;
    }

    record Stored(Record record, String revision) { }

    private List<Stored> liveRecords(Record direct) throws IOException {
        var records = new ArrayList<Stored>();
        for (File file : journal.recordFiles()) {
            try {
                byte[] bytes = Files.readAllBytes(file.toPath());
                Record record = GSON.fromJson(new String(bytes, StandardCharsets.UTF_8), Record.class);
                String problem = record == null ? "empty record" : journal.problemWith(record, file);
                if (problem != null) {
                    throw new IOException(problem);
                }
                records.add(new Stored(record, sha256(bytes).substring(0, 16)));
            } catch (IOException | RuntimeException invalid) {
                if (direct != null && file.equals(journal.recordFileOf(direct))) {
                    throw new IOException(invalid.getMessage(), invalid);
                }
                LOGGER.log(Level.FINE, "Could not list " + file, invalid);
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
        synchronized (LOCK) {
            var entries = new ArrayList<PendingChanges.PendingChange>();
            try {
                for (Stored stored : liveRecords(null)) {
                    if (activeDownload(identityOf(stored.record), false) == null) {
                        entries.add(pendingView(stored.record, stored.revision, false));
                    }
                }
            } catch (IOException | SecurityException unreadable) {
                LOGGER.log(Level.WARNING, "Could not list module transactions", unreadable);
            }
            for (var download : STAGING.entrySet()) {
                if (transactions.transactionsFolder.equals(download.getKey().folder()) && !CANCELLED.contains(download.getKey())) {
                    entries.add(pendingView(download.getValue(), null, true));
                }
            }
            entries.sort(Comparator.comparing(PendingChanges.PendingChange::requestedAt,
                    Comparator.nullsFirst(Comparator.naturalOrder())).thenComparing(PendingChanges.PendingChange::id));
            int size = entries.size();
            return new PendingChanges.Snapshot(entries.subList(0, Math.min(size, PendingChanges.MAX_ITEMS)),
                    Math.max(0, size - PendingChanges.MAX_ITEMS), transactions.pendingGeneration());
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
        synchronized (LOCK) {
            try {
                RemovedModule identity = identityOf(name);
                DownloadKey download = activeDownload(identity, false);
                if (download != null) {
                    return download.identifyString();
                }
                return findStored(identity, null).map(stored -> normalize(stored.record.key)).orElse(null);
            } catch (IOException | SecurityException unreadable) {
                LOGGER.log(Level.WARNING, "Could not read module transactions", unreadable);
                return null;
            }
        }
    }

    PendingChanges.PendingChange findPending(String name) {
        synchronized (LOCK) {
            try {
                var identity = identityOf(name);
                DownloadKey download = activeDownload(identity, false);
                if (download != null) {
                    return pendingView(STAGING.get(download), null, true);
                }
                return findStored(identity, null).map(stored -> pendingView(stored.record, stored.revision, false))
                        .orElse(null);
            } catch (IOException | SecurityException failure) {
                LOGGER.log(Level.WARNING, "Could not read module transactions", failure);
                return null;
            }
        }
    }

    PendingChanges.RevokeResult revokePending(String id, String expectedRevision, boolean checkRevision) {
        synchronized (LOCK) {
            try {
                for (var download : STAGING.entrySet()) {
                    if (transactions.transactionsFolder.equals(download.getKey().folder()) && !CANCELLED.contains(download.getKey())
                            && idOf(download.getValue()).equals(id)) {
                        if (checkRevision && expectedRevision != null) {
                            return PendingChanges.RevokeResult.changed();
                        }
                        CANCELLED.add(download.getKey());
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
        synchronized (LOCK) {
            var current = findPending(name);
            return current == null ? PendingChanges.RevokeResult.notFound() : revokePending(current.id(), null, false);
        }
    }

    PluginInstallUtils.PendingResult queueRemoval(String name, String key, String version, RemovedModule identity,
                                                  List<File> files, List<String> undetermined, CommandSender sender,
                                                  boolean running) {
        var result = PluginInstallUtils.PendingResult.builder();
        Record downloading = cancelDownload(identity);
        if (downloading != null) {
            result.add(UpmKeys.REVOKE_DONE_DOWNLOADING, string("module", displayName(downloading)));
        }
        try {
            Record record = new Record();
            record.type = Record.REMOVE;
            record.removalIdentifyString = normalize(key);
            record.key = record.removalIdentifyString == null ? name : record.removalIdentifyString;
            record.moduleName = name;
            record.fromVersion = version;
            Record previous = findStored(identity, record).map(Stored::record).orElse(null);
            return queueRemovalOf(record, previous, downloading, files, undetermined, sender, running, result);
        } catch (IOException | SecurityException failure) {
            return result.add(UpmKeys.UNINSTALL_NOT_RECORDED, string("module", name),
                    string("error", describe(failure))).build();
        }
    }

    @SuppressWarnings("PMD.ExcessiveParameterList")
    private PluginInstallUtils.PendingResult queueRemovalOf(Record record, Record previous, Record downloading,
                                                            List<File> files, List<String> undetermined, CommandSender sender,
                                                            boolean running, PluginInstallUtils.PendingResult.Builder result)
            throws IOException {
        Arg module = string("module", displayName(record));
        if (previous != null) {
            switch (previous.state) {
                case Record.NEEDS_OPERATOR:
                    return result.add(UpmKeys.UNINSTALL_REFUSED_HELD_FOR_OPERATOR, module,
                            string("file", journal.recordFileOf(previous).getAbsolutePath())).build();
                case Record.FAILED:
                    result.add(UpmKeys.PENDING_PREVIOUS_FAILED, module, string("failure", text(failureText(previous))));
                    String error = startup.discardFailed(previous);
                    if (error != null) {
                        throw new IOException(error);
                    }
                    previous = null;
                    break;
                case Record.PENDING:
                    if (Record.INSTALL.equals(previous.type) && !running) {
                        String cancelError = cancelPending(previous);
                        if (cancelError != null) {
                            throw new IOException(cancelError);
                        }
                        return result.add(UpmKeys.UNINSTALL_CANCELLED_INSTALL, string("module", displayName(previous)),
                                string("version", previous.newVersion)).build();
                    }
                    if (Record.REMOVE.equals(previous.type)) {
                        return result.add(UpmKeys.UNINSTALL_ALREADY_QUEUED, module)
                                .warning(displayName(previous), removalContent(previous)).build();
                    }
                    break;
                default:
                    return result.add(UpmKeys.PENDING_UNFINISHED, module).build();
            }
        }
        if (files.isEmpty()) {
            if (!running && downloading != null && Record.INSTALL.equals(downloading.type)) {
                return result.build();
            }
            if (running) {
                result.add(UpmKeys.UNINSTALL_NO_JAR, module, string("folder", transactions.modulesFolder.getAbsolutePath()));
            } else {
                result.add(UpmKeys.UNINSTALL_NOT_FOUND);
            }
            return result.undetermined(undetermined).build();
        }
        for (File file : files) {
            record.removals.add(captureRemoval(file));
        }
        record.state = Record.PENDING;
        record.requestedAt = System.currentTimeMillis();
        record.requestedBy = PendingChanges.Requester.from(sender);
        startup.checkReplacement(previous);
        journal.publish(record, previous);
        result.queued().add(UpmKeys.UNINSTALL_QUEUED, module,
                string("files", String.join(", ", record.removals.stream().map(r -> r.name).toList())));
        if (previous != null && Record.UPDATE.equals(previous.type)) {
            result.add(UpmKeys.UNINSTALL_ALSO_CANCELLED_UPDATE, module, string("version", previous.newVersion));
        }
        return result.warning(displayName(record), removalContent(record)).undetermined(undetermined).build();
    }

    private static ModuleContent removalContent(Record record) {
        return ModuleContentLedgers.contentOf(record.removalIdentifyString, displayName(record));
    }

    private Record cancelDownload(RemovedModule identity) {
        DownloadKey download = activeDownload(identity, false);
        if (download == null) {
            return null;
        }
        CANCELLED.add(download);
        return STAGING.get(download);
    }

    private Removal captureRemoval(File file) throws IOException {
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
        synchronized (LOCK) {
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
            Record record = readRecord(recordFile);
            return record != null && Record.UPDATE.equals(record.type)
                    && recordFile.getName().equals(journal.recordFileOf(record).getName()) ? record : null;
        } catch (IOException e) {
            return null;
        }
    }

    static @Nullable String failureText(Record record) {
        FailureMessage message = record.failureMessage;
        if (message == null || message.key() == null) {
            return record.failure;
        }
        String files = text(message.files());
        String rendered = FrameworkMessages.plain(message.key(), string("files", files));
        return rendered.equals(message.key().toString()) ? rendered + ": " + files : rendered;
    }
}
