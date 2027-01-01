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

import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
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
        return matchingDownloads(identity, includeCancelled).findFirst().orElse(null);
    }

    private java.util.stream.Stream<DownloadKey> matchingDownloads(RemovedModule identity, boolean includeCancelled) {
        return staging.entrySet().stream()
                .filter(entry -> transactions.transactionsFolder.equals(entry.getKey().folder()))
                .filter(entry -> includeCancelled || !cancelled.contains(entry.getKey()))
                .filter(entry -> identity.matches(entry.getValue()))
                .map(Map.Entry::getKey);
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
        return liveRecords(direct, null);
    }

    private List<Stored> liveRecords(Record direct, String runtimeName) throws IOException {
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
                if (runtimeName != null && file.equals(legacyRemovalFile(runtimeName))) {
                    throw new UnreadableRemoval(file, invalid);
                }
                dependencies.logger().log(Level.FINE, "Could not list " + file, invalid);
            }
        }
        var superseded = supersededIds(records.stream().map(Stored::record).toList());
        return records.stream().filter(stored -> !superseded.contains(idOf(stored.record))).toList();
    }

    private File legacyRemovalFile(String runtimeName) {
        // Older uninstalls used the exact runtime name instead of the normalized identifier.
        Record removal = new Record();
        removal.type = Record.REMOVE;
        removal.key = runtimeName;
        return journal.recordFileOf(removal);
    }

    static final class UnreadableRemoval extends IOException {
        private static final long serialVersionUID = 1L;
        private final File file;

        UnreadableRemoval(File file, Exception cause) {
            super(file.getAbsolutePath() + ": " + cause.getMessage(), cause);
            this.file = file;
        }

        ModuleFileTransactions.StageResult refusal(String previousFailure) {
            return ModuleFileTransactions.StageResult.failed(previousFailure, UpmKeys.REASON_RECORD_UNREADABLE,
                    file.getAbsolutePath(), text(getCause().getMessage()));
        }
    }

    java.util.Optional<Stored> findStored(RemovedModule identity, Record direct, String runtimeName) throws IOException {
        return liveRecords(direct, runtimeName).stream().filter(stored -> identity.matches(stored.record)).findFirst();
    }

    private List<Stored> downloadsAndRecords() throws IOException {
        var candidates = new ArrayList<Stored>();
        for (var download : staging.entrySet()) {
            if (transactions.transactionsFolder.equals(download.getKey().folder()) && !cancelled.contains(download.getKey())) {
                candidates.add(new Stored(download.getValue(), null));
            }
        }
        candidates.addAll(liveRecords(null));
        return candidates;
    }

    boolean targetReserved(String target, String key) throws IOException {
        return downloadsAndRecords().stream().anyMatch(entry ->
                (entry.revision == null || Record.PENDING.equals(entry.record.state))
                        && !key.equals(entry.record.key) && target.equals(entry.record.targetName));
    }

    private static final class AmbiguousModule extends IOException {
        AmbiguousModule(java.util.Collection<Stored> matches) {
            // The command renders the retry guidance in the sender's locale.
            super("/upm revoke " + String.join(", ", matches.stream().map(AmbiguousModule::choice).toList()));
        }

        private static String choice(Stored match) {
            return String.join(" / ", aliases(match.record));
        }
    }

    /** The module name, the identifier and the JAR names of a pending change. */
    private static Set<String> aliases(Record record) {
        var aliases = new java.util.LinkedHashSet<String>();
        aliases.add(displayName(record));
        aliases.add(record.key);
        aliases.add(record.oldName);
        aliases.add(record.targetName);
        record.removals.forEach(removal -> aliases.add(removal.name));
        aliases.remove(null);
        return aliases;
    }

    private static boolean isNamed(Record record, String name) {
        // An exact identifier can also be another pending module's runtime name.
        return normalize(name).equals(record.identifier()) || new RemovedModule(name).matches(record);
    }

    /** The downloads and stored changes that a name fits, one for each module. */
    private List<Stored> named(String name, boolean ignoreCase) throws IOException {
        var matches = new java.util.LinkedHashMap<String, Stored>();
        for (Stored candidate : downloadsAndRecords()) {
            Record record = candidate.record;
            if (ignoreCase ? aliases(record).stream().anyMatch(name::equalsIgnoreCase) : isNamed(record, name)) {
                // A download and its predecessor represent one choice.
                matches.putIfAbsent(record.identifier() == null ? idOf(record) : record.identifier(), candidate);
            }
        }
        return List.copyOf(matches.values());
    }

    /**
     * Resolve both sources together before a command mutates either one. Case is ignored only if nothing matches
     * exactly.
     */
    Stored resolve(String name) throws IOException {
        List<Stored> matches = named(name, false);
        if (matches.isEmpty()) {
            matches = named(name, true);
        }
        if (matches.size() > 1) {
            throw new AmbiguousModule(matches);
        }
        return matches.isEmpty() ? null : matches.getFirst();
    }

    List<Record> removalMatches(RemovedModule identity, Record direct) throws IOException {
        return liveRecords(direct, direct.moduleName).stream().map(Stored::record)
                .filter(identity::matches).toList();
    }

    /**
     * The installs still waiting or downloading that a name also matches, other than the loaded module's own.
     *
     * <p>If the loaded module has no identifier of its own, an install that shares its name can be the same
     * module or another one: an old JAR may lack the identifier its catalogue entry has. Such an install is
     * always included, whichever name was given, so the uninstall neither cancels it nor leaves it unmentioned.
     *
     * @param name   the name given to the command
     * @param loaded the loaded module that the name selects
     * @return one record per pending module, ordered by identifier
     * @throws IOException when the pending changes cannot be listed
     */
    List<Record> otherInstalls(String name, RemovedModule loaded) throws IOException {
        var installs = new java.util.TreeMap<String, Record>();
        for (Stored candidate : downloadsAndRecords()) {
            Record record = candidate.record;
            boolean waiting = candidate.revision == null || Record.PENDING.equals(record.state);
            boolean conflicts = loaded.matches(record) ? !loaded.hasIdentifier() : isNamed(record, name);
            if (waiting && Record.INSTALL.equals(record.type) && conflicts) {
                installs.putIfAbsent(record.key, record);
            }
        }
        return List.copyOf(installs.values());
    }

    /**
     * A name that {@code /upm revoke} resolves to this install alone, now and after the loaded module is
     * queued for removal under its own name and identifier.
     */
    String revokeName(Record install, String loadedName, String loadedKey) throws IOException {
        for (String name : new String[] {install.key, install.targetName, displayName(install)}) {
            if (name == null || name.equals(loadedName) || normalize(name).equals(loadedKey)) {
                continue;
            }
            try {
                Stored selected = resolve(name);
                if (selected != null && install.key.equals(selected.record.identifier())) {
                    return name;
                }
            } catch (AmbiguousModule shared) {
                dependencies.logger().log(Level.FINE, "Not offering a shared name", shared);
            }
        }
        return install.key;
    }

    static String choices(java.util.Collection<Record> records) {
        var choices = new ArrayList<String>();
        for (Record record : records) {
            String name = displayName(record);
            String choice = name.equals(record.key) ? name : name + " / " + record.key;
            choices.add(record.targetName == null ? choice : choice + " / " + record.targetName);
        }
        return String.join(", ", choices);
    }

    String ambiguousRemoval(RemovedModule identity, List<Record> stored) {
        // A replacement download and its stored predecessor belong to the same module.
        var modules = new java.util.TreeMap<String, Record>();
        stored.forEach(record -> modules.put(record.key, record));
        matchingDownloads(identity, false).map(staging::get).forEach(record -> modules.put(record.key, record));
        return modules.size() < 2 ? null : choices(modules.values());
    }

    static RemovedModule identityOf(Record record) {
        var files = new ArrayList<>(record.removals.stream().map(removal -> removal.name).toList());
        files.add(record.oldName);
        files.add(record.targetName);
        return new RemovedModule(Collections.singletonList(record.identifier()), Collections.singletonList(record.moduleName), files);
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

    private static String pendingId(Record record, boolean downloading) {
        return downloading ? record.downloadId : idOf(record);
    }

    private PendingChanges.PendingChange pendingView(Record record, String revision, boolean downloading) {
        PendingChanges.Kind kind = kindOf(record);
        List<String> files = kind == PendingChanges.Kind.UNINSTALL
                ? record.removals.stream().map(removal -> removal.name).toList()
                : record.targetName == null ? List.of() : List.of(record.targetName);
        String module = displayName(record);
        String id = pendingId(record, downloading);
        return new PendingChanges.PendingChange(id, revision, kind, module, record.fromVersion,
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

    ModuleFileTransactions.UpdateTarget updateTarget(String name, List<UltiToolsPlugin> loaded) {
        if (name == null || name.isBlank()) {
            return ModuleFileTransactions.UpdateTarget.NONE;
        }
        synchronized (lock) {
            try {
                List<UltiToolsPlugin> running = ModuleNames.exact(name, loaded);
                List<Stored> changes = named(name, false);
                if (running.isEmpty() && changes.isEmpty()) {
                    running = ModuleNames.find(name, loaded);
                    changes = named(name, true);
                }
                if (changes.isEmpty()) {
                    return ModuleFileTransactions.UpdateTarget.NONE;
                }
                var modules = new ArrayList<>(ModuleNames.labels(running));
                for (Stored change : changes) {
                    if (running.stream().noneMatch(module -> isChangeOf(change.record, module))) {
                        modules.add(choices(List.of(change.record)));
                    }
                }
                return modules.size() > 1 ? new ModuleFileTransactions.UpdateTarget(null, modules)
                        : new ModuleFileTransactions.UpdateTarget(normalize(changes.getFirst().record.key), List.of());
            } catch (IOException | SecurityException failure) {
                dependencies.logger().log(Level.WARNING, "Could not read module transactions", failure);
                return ModuleFileTransactions.UpdateTarget.NONE;
            }
        }
    }

    /** The identifier decides; only a removal can lack one, and then its module name does. */
    private static boolean isChangeOf(Record record, UltiToolsPlugin module) {
        String identifier = record.identifier();
        return identifier == null ? displayName(record).equals(module.getPluginName())
                : identifier.equals(ModuleNames.identifierOf(module));
    }

    PendingChanges.PendingChange findPending(String name) {
        synchronized (lock) {
            Stored selected = findUnique(name);
            return selected == null ? null : pendingView(selected.record, selected.revision, selected.revision == null);
        }
    }

    private Stored findUnique(String name) {
        try {
            return resolve(name);
        } catch (AmbiguousModule ambiguous) {
            return null;
        } catch (IOException | SecurityException failure) {
            dependencies.logger().log(Level.WARNING, "Could not read module transactions", failure);
            return null;
        }
    }

    PendingChanges.RevokeResult revokePending(String id, String expectedRevision, boolean checkRevision) {
        synchronized (lock) {
            try {
                for (var download : staging.entrySet()) {
                    if (transactions.transactionsFolder.equals(download.getKey().folder()) && !cancelled.contains(download.getKey())
                            && download.getValue().downloadId.equals(id)) {
                        if (checkRevision && expectedRevision != null) {
                            return PendingChanges.RevokeResult.changed();
                        }
                        cancelled.add(download.getKey());
                        PendingChanges.pendingChanged();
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
            try {
                Stored selected = resolve(name);
                return selected == null ? PendingChanges.RevokeResult.notFound()
                        : revokePending(pendingId(selected.record, selected.revision == null), null, false);
            } catch (AmbiguousModule ambiguous) {
                return PendingChanges.RevokeResult.failed(ambiguous.getMessage());
            } catch (IOException | SecurityException failure) {
                dependencies.logger().log(Level.WARNING, "Could not read module transactions", failure);
                return PendingChanges.RevokeResult.notFound();
            }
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
        PendingChanges.pendingChanged();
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
                if (record != null && (Record.NEEDS_OPERATOR.equals(record.state)
                        || record.stepBackup != null && !Record.COMMITTING.equals(record.state))
                        && removed.matches(record)) {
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
