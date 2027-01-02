package com.ultikits.ultitools.utils;

import static com.ultikits.ultitools.text.Arg.string;
import static com.ultikits.ultitools.utils.ModulePendingTransactions.displayName;
import static com.ultikits.ultitools.utils.ModulePendingTransactions.identityOf;
import static com.ultikits.ultitools.utils.ModulePendingTransactions.kindOf;
import static com.ultikits.ultitools.utils.ModuleTransactionJournal.BACKUP_FOLDER;
import static com.ultikits.ultitools.utils.ModuleTransactionJournal.STAGED_FOLDER;
import static com.ultikits.ultitools.utils.ModuleTransactionJournal.confined;
import static com.ultikits.ultitools.utils.ModuleTransactionJournal.describe;
import static com.ultikits.ultitools.utils.ModuleTransactionJournal.exists;
import static com.ultikits.ultitools.utils.ModuleTransactionJournal.idOf;
import static com.ultikits.ultitools.utils.ModuleTransactionJournal.mayHoldFiles;
import static com.ultikits.ultitools.utils.ModuleTransactionJournal.readSha256;
import static com.ultikits.ultitools.utils.ModuleTransactionStaging.cancelled;
import static com.ultikits.ultitools.utils.ModuleTransactionStaging.resultFor;

import java.io.File;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.IntSupplier;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.stream.Collectors;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.manager.ModuleApiLevels;
import com.ultikits.ultitools.manager.StepRestore;
import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.text.MessageKey;
import com.ultikits.ultitools.text.Messages;
import com.ultikits.ultitools.text.internal.CatalogueLoader;
import com.ultikits.ultitools.text.internal.ConfiguredLocaleResolver;
import com.ultikits.ultitools.text.internal.FrameworkMessages;
import com.ultikits.ultitools.text.internal.MessageRenderer;
import com.ultikits.ultitools.utils.ModulePendingTransactions.Stored;
import com.ultikits.ultitools.utils.ModuleTransactionStaging.Reservation;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

/**
 * The files of the module subsystem and the transactions that change them: which folder modules
 * load from, and how {@code /upm} installs, updates or uninstalls them at the next restart.
 *
 * <p><b>Observation, not prediction.</b> An update never decides before a restart whether the new
 * JAR will load. {@code /upm update} downloads the new JAR into the transactions folder,
 * {@code <server root>/.ultikits/upm-transactions} -- never into the modules folder -- and writes a
 * record. At the next start, before the module
 * class loader is built, {@link #applyBeforeLoad()} moves the old JAR aside (it is kept) and puts
 * the new one in place. After the modules have loaded, {@link #observeAfterLoad(List, Function)}
 * looks at what actually loaded: the update is committed only when the module is loaded from the
 * new JAR at the new version, and otherwise rolled back -- the old JAR restored, the new one
 * removed. Staging never touches the modules folder; the only change while the server runs is a
 * rollback right after loading, which removes the JAR of a module that did not load and puts the
 * old JAR back for the next start.
 *
 * <p><b>States.</b> {@code PENDING} (staged) -&gt; {@code APPLIED} (swapped at a start) -&gt;
 * {@code COMMITTING} or {@code ROLLING_BACK} (decided) -&gt; record deleted. {@code FAILED} (the
 * swap could not be made; nothing in the modules folder changed) is kept until the next
 * {@code /upm update} of that module reports it. An {@code APPLIED} record found at a start means
 * the previous start ended before the decision; nothing was observed, so it is rolled back before
 * the modules load.
 *
 * <p><b>Crash safety.</b> Every state change is written to the record atomically before the step
 * that depends on it, and each step decides from the record plus which files exist -- the new JAR
 * is recognised by its SHA-256, recorded when it was staged -- so running a step again after a
 * crash completes it rather than repeating it, and never deletes a file that is not the staged
 * JAR. Both versions are kept until the decision.
 *
 * <p><b>Restart-time removal.</b> An uninstall records the files without unloading the module or
 * deleting JARs while it runs. At the next start, before any module loads, a file is deleted only
 * if its size and SHA-256 still match. A different file is left alone and its
 * entry dropped; an unreadable file or one that could not be deleted stays recorded for a later
 * start. The modification time is read only to detect metadata read failures, not to decide
 * whether the file matches. A removal is not queued if its file identity cannot be captured.
 *
 * <p><b>Where the records live.</b> Under the server root, beside the credential store
 * ({@link #transactionsFolder(File)}), not under {@code plugins/}: the panel's file interface can
 * write under {@code plugins/} when its file writing is enabled, and a forged removal record there
 * would delete a module JAR at the next start (maintainer decision, 2026-09-30). The price is that
 * the start-up swap is an atomic rename between the modules folder and this folder: when
 * {@code plugins/} is on another file system the rename is refused, the update is not applied, and
 * one SEVERE line names both folders. There is deliberately no copy fallback -- a copy is not
 * atomic, and the crash-window guarantees below rely on every move being a rename.
 *
 * <p><b>Confinement.</b> A record names files only by their file name. Each name is resolved
 * against the one folder it belongs to and canonicalised; a name that leaves that folder -- a
 * separator, {@code ..}, or a link pointing elsewhere -- makes the whole record refused with a
 * warning, so a crafted record cannot move or delete an arbitrary file. The transaction's own
 * working folder is derived from a hash of the record's type and key, never read from the record.
 *
 * @since 6.3.0
 */
@ApiStatus.Internal
public final class ModuleFileTransactions {

    /** The data-folder child modules are loaded from. */
    private static final String MODULES_FOLDER_NAME = "plugins";

    /** The server-root folder the credential store also lives in ({@code CredentialStore}). */
    private static final String ULTIKITS_FOLDER_NAME = ".ultikits";

    /** The {@link #ULTIKITS_FOLDER_NAME} child that holds transaction records and staged JARs. */
    private static final String TRANSACTIONS_FOLDER_NAME = "upm-transactions";

    /** The "actual hash" a report gives for a staged JAR that is not there. */
    static final String MISSING = "<missing>";

    private static final Logger LOGGER = Logger.getLogger(ModuleFileTransactions.class.getName());

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    /**
     * Serialises every change to the transaction folder made while the server runs, so two
     * {@code /upm} commands running on async threads cannot both stage the same module.
     */
    private static final Object LOCK = new Object();

    /**
     * The modules (by identify-string) whose update is being downloaded right now, each with the
     * module's name and old JAR file name an uninstall matches on; guarded by {@link #LOCK}.
     */
    private static final java.util.Map<DownloadKey, Record> STAGING = new java.util.HashMap<>();

    /**
     * The downloads in {@link #STAGING} an uninstall cancelled while they ran: their record is never
     * written (round-9 review); guarded by {@link #LOCK}.
     */
    private static final java.util.Set<DownloadKey> CANCELLED = new java.util.HashSet<>();

    private static final Dependencies DEFAULT_DEPENDENCIES = new Dependencies(LOGGER, GSON,
            ModuleApiLevels::frameworkLevel, FrameworkMessages::plain, () -> LegacyFailureText.RENDERER,
            ModuleContentLedgers::contentOf);

    final File modulesFolder;
    final File transactionsFolder;
    final FileOps ops;
    final CrashPoints crashPoints;
    private static final AtomicLong GENERATION = new AtomicLong();
    private final Dependencies dependencies;
    final List<Report> reports = new ArrayList<>();
    private final List<StartOutcome> startOutcomes = new ArrayList<>();

    final List<Record> unconfirmedLoads = new ArrayList<>();

    /** Retries decisions blocked by persistent storage errors before shutdown.
     * @since 7.17.0
     */
    @ApiStatus.Internal
    @ApiStatus.Experimental
    public void retryDataConfirmations() {
        synchronized (LOCK) {
            var journal = journal();
            for (var record : unconfirmedLoads) {
                var disk = journal.readRecordOrReport(journal.recordFileOf(record));
                if (disk != null && Record.DATA_APPLIED.equals(disk.state) && record.stepBackup.equals(disk.stepBackup)) {
                    if (!journal.confirmData(record) && !journal.persist(record)) {
                        LOGGER.severe("Restarting will restore pre-update data for " + record.moduleName);
                    }
                }
            }
        }
    }

    final List<Record> appliedThisStart = new ArrayList<>();
    final java.util.Set<String> awaitingRestore = new java.util.concurrent.ConcurrentSkipListSet<>(String.CASE_INSENSITIVE_ORDER);

    /**
     * Rejects a module whose update could not be rolled back before discovery.
     * @since 7.17.0
     */
    @ApiStatus.Internal
    @ApiStatus.Experimental
    public void requireDataReady(String name) {
        if (awaitingRestore.contains(name)) {
            throw new IllegalStateException("Data rollback pending for " + name + ". Fix the cause and restart.");
        }
    }

    /**
     * Binds a local backup to this start's staged update before the first conversion.
     * @since 7.17.0
     */
    @ApiStatus.Internal
    @ApiStatus.Experimental
    public @Nullable Consumer<String> dataStepBinding(UltiToolsPlugin module) {
        if (appliedThisStart.isEmpty()) {
            return null;
        }
        return dataStepBinding(module, codeSourceOf(module));
    }

    @Nullable Consumer<String> dataStepBinding(UltiToolsPlugin module, File source) {
        for (Record record : appliedThisStart) {
            if (!Record.UPDATE.equals(record.type)) {
                continue;
            }
            boolean sameName = record.moduleName.equalsIgnoreCase(module.getPluginName());
            boolean sameKey = record.key.equals(normalize(module.getIdentifyString()));
            boolean sameJar = source != null && ModuleTransactionJournal.canonicalPath(source)
                    .equals(ModuleTransactionJournal.canonicalPath(new File(modulesFolder, record.targetName)));
            if (!sameName && !sameKey && !sameJar) {
                continue;
            }
            if (!sameKey || !sameJar || !record.moduleName.equals(module.getPluginName())
                    || !record.newVersion.equals(module.getVersion())) {
                throw new IllegalStateException("Data step module does not match staged update for " + record.moduleName);
            }
            return hash -> bindBackup(record, hash);
        }
        return null;
    }

    private void bindBackup(Record record, String hash) {
        var journal = journal();
        try {
            journal.refuseLinkedFolders(record);
            File target = confined(modulesFolder, record.targetName);
            File old = journal.backupOf(record);
            if (!appliedThisStart.contains(record) || !Record.APPLIED.equals(record.state) || record.stepBackup != null
                    || Files.isSymbolicLink(target.toPath()) || Files.isSymbolicLink(old.toPath())
                    || !record.stagedSha256.equals(readSha256(target)) || !record.oldSha256.equals(readSha256(old))) {
                throw new IOException("Staged update changed");
            }
            if (!hash.matches("[a-f0-9]{64}")) {
                throw new IOException("Invalid data backup identifier");
            }
            Files.createFile(journal.workFolder(record).toPath().resolve("awaiting-" + hash));
            StepRestore.pin(modulesFolder.getParentFile().toPath(), record.moduleName, hash);
            record.state = Record.DATA_APPLIED;
            record.stepBackup = hash;
            if (!journal.persist(record)) {
                record.state = Record.APPLIED;
                record.stepBackup = null;
                StepRestore.release(modulesFolder.getParentFile().toPath(), record.moduleName, hash);
                throw new IOException("Update record could not be saved");
            }
        } catch (IOException | RecordRefused e) {
            throw new IllegalStateException("Cannot bind data backup for " + record.moduleName + ": " + e.getMessage(), e);
        }
    }
    /** The modules-folder file names a recorded deletion still has to remove after this start's removals. */
    final java.util.Set<String> pendingRemovals = new java.util.HashSet<>();

    record DownloadKey(File folder, String identifyString) { }

    record Dependencies(Logger logger, Gson gson, IntSupplier frameworkLevel,
                        BiFunction<MessageKey, Arg[], String> plain,
                        java.util.function.Supplier<MessageRenderer> legacyRenderer,
                        BiFunction<String, String, ModuleContent> content) { }

    private static final class LegacyFailureText {
        private static final MessageRenderer RENDERER = renderer();

        private static MessageRenderer renderer() {
            var source = ModuleFileTransactions.class.getProtectionDomain().getCodeSource();
            var catalogue = new CatalogueLoader().load(MessageKey.FRAMEWORK_NAMESPACE, Locale.ENGLISH,
                    source == null ? null : source.getLocation()).catalogue();
            return new MessageRenderer(namespace -> catalogue.namespace().equals(namespace) ? catalogue : null,
                    new ConfiguredLocaleResolver(() -> "en", () -> "en", LOGGER), LOGGER);
        }
    }

    /** A decision observed at this start; kept in memory until shutdown. */
    @ApiStatus.Internal
    public record StartOutcome(PendingChanges.Kind kind, String module, String fromVersion,
                               String toVersion, Result result) {
        /** The result of trying to apply a change. */
        public enum Result { APPLIED, ROLLED_BACK, NOT_APPLIED, NEEDS_OPERATOR }
    }

    /** @return the start-up decisions, as an immutable snapshot */
    public List<StartOutcome> startOutcomes() {
        synchronized (LOCK) {
            return List.copyOf(startOutcomes);
        }
    }

    /** @return the number of additions and replacements made during this process */
    public long pendingGeneration() {
        return GENERATION.get();
    }

    void outcome(Record record, StartOutcome.Result result) {
        // Recovery uses oldVersion; fromVersion is optional for records written by older versions.
        synchronized (LOCK) {
            startOutcomes.add(new StartOutcome(kindOf(record), displayName(record),
                    record.fromVersion == null ? record.oldVersion : record.fromVersion, record.newVersion, result));
        }
    }

    /**
     * The transactions of the framework whose data folder is given.
     *
     * @param dataFolder the framework's data folder
     */
    public ModuleFileTransactions(File dataFolder) {
        this(modulesFolder(dataFolder), transactionsFolder(dataFolder), FileOps.DEFAULT, CrashPoints.fromSystemProperty());
    }

    /**
     * The seam tests use to inject a failing file operation or a crash at a named point.
     *
     * @param modulesFolder      the folder modules load from
     * @param transactionsFolder the folder records and staged JARs live in
     * @param ops                how files are moved and deleted
     * @param crashPoints        called at every named point of a transaction
     */
    ModuleFileTransactions(File modulesFolder, File transactionsFolder, FileOps ops, CrashPoints crashPoints) {
        this(modulesFolder, transactionsFolder, ops, crashPoints, DEFAULT_DEPENDENCIES);
    }

    ModuleFileTransactions(File modulesFolder, File transactionsFolder, FileOps ops, CrashPoints crashPoints,
                           Dependencies dependencies) {
        this.modulesFolder = modulesFolder;
        this.transactionsFolder = transactionsFolder;
        this.ops = ops;
        this.crashPoints = crashPoints;
        this.dependencies = dependencies;
    }

    private ModuleTransactionJournal journal() {
        return new ModuleTransactionJournal(this, dependencies.gson(), dependencies.logger(), GENERATION);
    }

    private ModuleTransactionStartup startup(ModuleTransactionJournal journal) {
        return new ModuleTransactionStartup(this, journal, dependencies.plain(), dependencies.legacyRenderer(),
                this::applyRemoval);
    }

    private ModulePendingTransactions pending(ModuleTransactionJournal journal, ModuleTransactionStartup startup) {
        return new ModulePendingTransactions(this, journal, startup, LOCK, STAGING, CANCELLED, dependencies);
    }

    private ModulePendingTransactions pending() {
        var journal = journal();
        return pending(journal, startup(journal));
    }

    private ModuleTransactionStaging staging(ModulePendingTransactions pending, ModuleTransactionJournal journal,
                                             ModuleTransactionStartup startup) {
        return new ModuleTransactionStaging(this, pending, journal, startup, dependencies.logger(),
                dependencies.frameworkLevel());
    }

    /**
     * The folder modules are loaded from: the framework's data folder plus {@code plugins}.
     *
     * <p>The one place this is computed (#517). The module class loader's URLs, the start-up scan,
     * install, update and uninstall all come from here; the transactions folder comes from the same
     * data folder ({@link #transactionsFolder(File)}). The data folder
     * follows Bukkit's own plugin-directory option, so this is right wherever the server keeps its
     * plugins -- unlike the JVM's working directory, which a launcher may set anywhere.
     *
     * @param dataFolder the framework's data folder
     * @return the modules folder
     */
    public static File modulesFolder(File dataFolder) {
        return new File(dataFolder, MODULES_FOLDER_NAME);
    }

    /**
     * The module JARs of a modules folder, in file-name order: the entries whose names end in
     * {@code .jar}, the test the module loader applies. The start-up scan and the module class
     * loader both read this one listing (#476).
     *
     * <p>Sorted because {@code File#listFiles} promises no order (on ext4 it is hash order), and the
     * order decides which of two JARs carrying the same class supplies it and which copy of a
     * duplicated module is read first. Sorting by name, compared as plain strings, gives the same
     * answer for the same folder on every file system and in every locale.
     *
     * @param modulesFolder the modules folder
     * @return the JARs sorted by file name, or {@code null} when the folder cannot be listed
     */
    public static File[] moduleJars(File modulesFolder) {
        return sortedByName(modulesFolder.listFiles(file -> file.getName().endsWith(".jar")));
    }

    /**
     * {@code files} sorted by file name, compared as plain strings (#476).
     *
     * @param files a folder listing, or {@code null}
     * @return the same array, sorted, or {@code null}
     */
    public static File[] sortedByName(File[] files) {
        if (files != null) {
            Arrays.sort(files, Comparator.comparing(File::getName));
        }
        return files;
    }

    /**
     * The folder transaction records and staged JARs live in:
     * {@code <server root>/.ultikits/upm-transactions}, beside the credential store. It is outside
     * {@code plugins/}, so the module loader never reads anything in it and the panel's file
     * interface, whose default editable roots do not include it, cannot forge a record.
     *
     * @param dataFolder the framework's data folder
     * @return the transactions folder
     * @throws IllegalStateException when the absolute data folder has no grandparent and no test root is set
     */
    public static File transactionsFolder(File dataFolder) {
        File root = ServerRoot.forDataFolder(dataFolder.getAbsoluteFile());
        if (root == null) {
            throw new IllegalStateException("the data folder " + dataFolder.getAbsolutePath()
                    + " is not inside <server root>/plugins/");
        }
        return new File(new File(root, ULTIKITS_FOLDER_NAME), TRANSACTIONS_FOLDER_NAME);
    }

    /**
     * Which file a loaded module was loaded from -- the question the uninstall asks, asked the same
     * way here.
     *
     * @param module a loaded module
     * @return its code source, or {@code null} when it cannot be determined
     */
    public static File codeSourceOf(UltiToolsPlugin module) {
        return PluginInstallUtils.DEFAULT_MODULE_CODE_SOURCE.apply(module);
    }

    // ------------------------------------------------------------------------------------------
    // While the server runs
    // ------------------------------------------------------------------------------------------

    /**
     * Stages an update of a loaded module: downloads its latest version into the transaction
     * folder and records it, leaving the modules folder untouched. It takes effect at the next
     * start. One update per module waits at a time; a failed apply recorded by an earlier start is
     * reported through {@link StageResult#getPreviousFailure()} and cleared before staging again.
     *
     * @param identifyString the module's identify-string
     * @param loaded         the loaded modules
     * @param codeSource     which JAR a loaded module came from
     * @param catalogue      where the latest version and its download link come from
     * @param downloader     how the new JAR is downloaded
     * @return what happened
     */
    public StageResult stageUpdate(String identifyString, List<UltiToolsPlugin> loaded,
                                   Function<UltiToolsPlugin, File> codeSource, Catalogue catalogue,
                                   Downloader downloader) {
        return stageUpdate(identifyString, loaded, codeSource, catalogue, downloader, module -> null);
    }

    /**
     * Stages an update of a loaded module, as {@link #stageUpdate(String, List, Function, Catalogue,
     * Downloader)} does, with the module's main class as the module loader recorded it.
     *
     * <p>Once the new JAR's file name is known and before anything is downloaded, the update is
     * refused when another copy of the module would load instead of it at the next start: a JAR in
     * the modules folder whose {@code plugin.yml} declares the same {@code main:} and whose file name
     * sorts before the new JAR's (maintainer follow-up 19). All module JARs share one class loader
     * whose class path is in file-name order (#476), so such a copy supplies the module's classes
     * and the observation would roll the update back at every attempt. A copy that sorts after the
     * new JAR does not stop it; the start-up duplicate warning names that copy. A copy added after
     * staging is caught by the observation.
     *
     * @param identifyString the module's identify-string
     * @param loaded         the loaded modules
     * @param codeSource     which JAR a loaded module came from
     * @param catalogue      where the latest version and its download link come from
     * @param downloader     how the new JAR is downloaded
     * @param mainClassOf    the main class the module loader recorded for a loaded module, or
     *                       {@code null} when it has none; the old JAR's own {@code plugin.yml}
     *                       {@code main:} is used then
     * @return what happened
     */
    public StageResult stageUpdate(String identifyString, List<UltiToolsPlugin> loaded,
                                   Function<UltiToolsPlugin, File> codeSource, Catalogue catalogue,
                                   Downloader downloader, Function<UltiToolsPlugin, String> mainClassOf) {
        return stageUpdate(identifyString, () -> loaded, codeSource, catalogue, downloader, mainClassOf);
    }

    /**
     * Stages an update, as {@link #stageUpdate(String, List, Function, Catalogue, Downloader, Function)}
     * does, reading the loaded modules only under the lock that an uninstall's cancellation also takes
     * (Codex round 16, #561). A list taken before the lock could still name a module an uninstall
     * removed in between, and that uninstall would have found neither a running download nor a record
     * to cancel. Read under the lock, either the module is already gone from the list (refused as not
     * loaded) or the download is marked running before the cancellation can look (and is cancelled).
     *
     * @param identifyString the module's identify-string
     * @param loaded         reads the modules loaded now; called once, under the lock
     * @param codeSource     which JAR a loaded module came from
     * @param catalogue      where the latest version and its download link come from
     * @param downloader     how the new JAR is downloaded
     * @param mainClassOf    the main class the module loader recorded for a loaded module, or
     *                       {@code null}
     * @return what happened
     */
    public StageResult stageUpdate(String identifyString, java.util.function.Supplier<List<UltiToolsPlugin>> loaded,
                                   Function<UltiToolsPlugin, File> codeSource, Catalogue catalogue,
                                   Downloader downloader, Function<UltiToolsPlugin, String> mainClassOf) {
        return stageChange(identifyString, null, null, null, loaded, codeSource, catalogue, downloader, mainClassOf);
    }

    /**
     * Stages a change to a specified version, or the latest compatible version when unspecified.
     * A non-null install name identifies an explicit install request, even when it becomes an update.
     */
    @SuppressWarnings("PMD.ExcessiveParameterList")
    StageResult stageChange(String identifyString, String requestedVersion, String installName,
                            PendingChanges.Requester requester, java.util.function.Supplier<List<UltiToolsPlugin>> loaded,
                            Function<UltiToolsPlugin, File> codeSource, Catalogue catalogue, Downloader downloader,
                            Function<UltiToolsPlugin, String> mainClassOf) {
        String key = normalize(identifyString);
        if (key == null) {
            return StageResult.failed(null, UpmKeys.REASON_NO_IDENTIFY_STRING);
        }
        var journal = journal();
        var startup = startup(journal);
        var pending = pending(journal, startup);
        var staging = staging(pending, journal, startup);
        boolean explicitInstall = installName != null;
        var runningKey = new DownloadKey(transactionsFolder, key);
        Record record = new Record();
        record.key = key;
        record.requestedBy = requester;
        record.requestedAt = System.currentTimeMillis();
        record.newVersion = requestedVersion;
        Record previous;
        String previousFailure = null;
        Reservation reservation = null;
        synchronized (LOCK) {
            try {
                List<UltiToolsPlugin> modules = loaded.get();
                UltiToolsPlugin module = modules.stream().filter(it -> key.equals(normalize(it.getIdentifyString())))
                        .findFirst().orElse(null);
                record.type = module == null ? Record.INSTALL : Record.UPDATE;
                record.moduleName = module == null ? (explicitInstall ? installName : identifyString) : module.getPluginName();
                record.oldVersion = module == null ? null : module.getVersion();
                record.fromVersion = record.oldVersion;
                File inPlugins = PluginInstallUtils.pluginsFolderJar(module, key, record.moduleName);
                if (inPlugins != null) {
                    return StageResult.failed(null, UpmKeys.REASON_IN_PLUGINS_FOLDER, inPlugins.getAbsolutePath());
                }
                File oldJar = module == null ? null : codeSource.apply(module);
                record.oldName = oldJar == null ? null : oldJar.getName();
                RemovedModule identity = identityOf(record);
                StageResult refusal = staging.refuseReservation(record, identity, identifyString);
                if (refusal != null) {
                    return refusal;
                }
                previous = pending.findStored(identity, record, module == null ? null : record.moduleName)
                        .map(Stored::record).orElse(null);
                if (previous != null) {
                    if (Record.NEEDS_OPERATOR.equals(previous.state)) {
                        return StageResult.failed(null, UpmKeys.REASON_NEEDS_OPERATOR, pending.failureText(previous),
                                journal.recordFileOf(previous).getAbsolutePath()).withModule(displayName(previous));
                    }
                    if (Record.FAILED.equals(previous.state)) {
                        previousFailure = pending.failureText(previous);
                        String error = startup.discardFailed(previous);
                        if (error != null) {
                            return staging.cleanupRefusal(previous, error);
                        }
                        previous = null;
                    } else if (!Record.PENDING.equals(previous.state)) {
                        return resultFor(StageResult.Outcome.UNFINISHED, previous, null, null);
                    } else if (!explicitInstall && Record.REMOVE.equals(previous.type)) {
                        return resultFor(StageResult.Outcome.PENDING_UNINSTALL, previous, null, null);
                    }
                }
                if (module == null && !explicitInstall && (previous == null || !Record.INSTALL.equals(previous.type))) {
                    return StageResult.failed(previousFailure, UpmKeys.REASON_NOT_LOADED, identifyString);
                }
                if (previous != null && module == null) {
                    record.moduleName = previous.moduleName;
                }
                if (requestedVersion != null) {
                    StageResult noDownload = staging.decideVersion(record, previous, previousFailure, explicitInstall);
                    if (noDownload != null) {
                        return noDownload;
                    }
                }
                File work = journal.workFolder(record);
                if (mayHoldFiles(new File(work, BACKUP_FOLDER))) {
                    return StageResult.failed(previousFailure, UpmKeys.REASON_LEFTOVER_BACKUP,
                            new File(work, BACKUP_FOLDER).getAbsolutePath());
                }
                if (module != null) {
                    reservation = staging.locate(key, identifyString, modules, codeSource, previousFailure);
                    if (reservation.refusal() != null) {
                        return reservation.refusal();
                    }
                    record.oldSha256 = reservation.oldSha256();
                }
                // Downloads have no journal revision, so their provisional ID identifies one attempt.
                record.downloadId = record.type.toLowerCase(Locale.ROOT) + "-"
                        + ModuleTransactionJournal.sha256(java.util.UUID.randomUUID().toString()).substring(0, 16);
                STAGING.put(runningKey, record);
                PendingChanges.pendingChanged();
            } catch (ModulePendingTransactions.UnreadableRemoval invalid) {
                return invalid.refusal(previousFailure);
            } catch (SecurityException denied) {
                return StageResult.failed(previousFailure, UpmKeys.REASON_ACCESS_DENIED, describe(denied));
            } catch (ModulePendingTransactions.UnreadableRecord invalid) {
                return invalid.refusal(previousFailure);
            } catch (IOException failure) {
                return StageResult.failed(previousFailure, UpmKeys.REASON_RECORD_UNREADABLE,
                        journal.recordFileOf(record).getAbsolutePath(), text(failure.getMessage()));
            }
        }
        File incoming = null;
        try {
            String version = requestedVersion == null ? catalogue.latestVersion(identifyString) : requestedVersion;
            String target = PluginInstallUtils.installedJarName(identifyString, version);
            synchronized (LOCK) {
                if (CANCELLED.contains(runningKey)) {
                    return cancelled(previousFailure);
                }
                // Reserve the filename under the same lock as publication, independently of module identity.
                if (target != null && pending.targetReserved(target, key)) {
                    return StageResult.of(StageResult.Outcome.BUSY, displayName(record), null, null, previousFailure);
                }
                record.newVersion = version;
                record.targetName = target;
                StageResult noDownload = staging.decideTarget(record, previous, previousFailure, explicitInstall);
                if (noDownload != null) {
                    return noDownload;
                }
            }
            String url = target == null ? null : catalogue.downloadLink(identifyString, version);
            if (url == null) {
                return StageResult.failed(previousFailure, UpmKeys.REASON_NO_DOWNLOAD, identifyString);
            }
            if (reservation != null) {
                StageResult refusal = staging.refuseBeforeDownload(identifyString, url, target, reservation, mainClassOf);
                if (refusal != null) {
                    return refusal;
                }
            }
            // Keep the previous journal and staged bytes intact until the replacement is durable.
            Files.createDirectories(transactionsFolder.toPath());
            incoming = Files.createTempDirectory(transactionsFolder.toPath(), "incoming-").toFile();
            File stagedFolder = new File(incoming, STAGED_FOLDER);
            String error = staging.fetch(downloader, url, target, incoming, stagedFolder);
            File staged = new File(stagedFolder, target);
            StageResult refusal = error == null ? staging.verifyStaged(record, incoming, staged, version, previousFailure)
                    : StageResult.failed(previousFailure, UpmKeys.REASON_DOWNLOAD_FAILED, error);
            synchronized (LOCK) {
                if (CANCELLED.contains(runningKey)) {
                    return cancelled(previousFailure);
                }
                if (refusal != null) {
                    return refusal;
                }
                // The lock and the download reservation prevent other writers from replacing this slot.
                // If a caller revoked its predecessor by id while downloading, cancel rather than revive it.
                if (previous != null && !exists(journal.recordFileOf(previous))) {
                    return StageResult.of(StageResult.Outcome.BUSY, displayName(record), null, null, previousFailure);
                }
                if (reservation == null) {
                    String name = PluginYmlReader.readFromStagedJar(staged).getName();
                    if (name != null && !name.isBlank()) {
                        record.moduleName = name;
                    }
                    Record match = pending.findStored(identityOf(record), record, name)
                            .map(Stored::record).orElse(null);
                    if (match != null && (previous == null || !idOf(match).equals(idOf(previous)))) {
                        // The staged descriptor can reveal a name-keyed uninstall missed under the catalogue name.
                        if (Record.REMOVE.equals(match.type) && Record.PENDING.equals(match.state)) {
                            return resultFor(StageResult.Outcome.PENDING_UNINSTALL, match, null, previousFailure);
                        }
                        return StageResult.of(StageResult.Outcome.BUSY, displayName(record), null, null, previousFailure);
                    }
                    previous = match;
                }
                record.state = Record.PENDING;
                staging.publishDownload(record, previous, staged);
                // Show the durable entry, not the download reservation, as soon as it is published.
                STAGING.remove(runningKey);
            }
            crashPoints.reached(CrashPoints.AFTER_RECORD_WRITTEN);
            StageResult.Outcome queued = reservation == null
                    ? previous == null ? StageResult.Outcome.QUEUED_INSTALL : StageResult.Outcome.REPLACED_INSTALL
                    : previous == null ? StageResult.Outcome.STAGED : Record.REMOVE.equals(previous.type)
                    ? StageResult.Outcome.CANCELLED_UNINSTALL : StageResult.Outcome.REPLACED_UPDATE;
            return resultFor(queued, record, previous, previousFailure);
        } catch (CatalogueClient.LookupFailure failure) {
            return StageResult.catalogueFailure(previousFailure, identifyString, failure);
        } catch (NoCompatibleVersionException e) {
            return StageResult.failed(previousFailure, UpmKeys.REASON_NO_COMPATIBLE_UPDATE, identifyString,
                    e.getFrameworkLevel(), ModuleApiLevels.MIN_INSTALLABLE_API_LEVEL, e.getFrameworkLevel());
        } catch (ModulePendingTransactions.UnreadableRemoval invalid) {
            return invalid.refusal(previousFailure);
        } catch (SecurityException denied) {
            return StageResult.failed(previousFailure, UpmKeys.REASON_ACCESS_DENIED, describe(denied));
        } catch (ModulePendingTransactions.UnreadableRecord invalid) {
            return invalid.refusal(previousFailure);
        } catch (IOException failure) {
            return StageResult.failed(previousFailure, UpmKeys.REASON_RECORD_FAILED, describe(failure));
        } finally {
            if (incoming != null) {
                journal.discardStaging(incoming);
            }
            synchronized (LOCK) {
                if (STAGING.remove(runningKey, record)) {
                    PendingChanges.pendingChanged();
                }
                // Only this reservation can be cancelled while it is still registered.
                if (!STAGING.containsKey(runningKey)) {
                    CANCELLED.remove(runningKey);
                }
            }
        }
    }

    PendingChanges.Snapshot pendingSnapshot() {
        return pending().pendingSnapshot();
    }

    /**
     * Finds the catalogue identity of a queued change without consulting update scan results.
     *
     * @param name a module name, catalogue identifier or JAR name
     * @return the queued catalogue identifier, or null if the change cannot be identified
     */
    public String pendingIdentifyString(String name) {
        return updateTarget(name, List.of()).identifyString();
    }

    /**
     * What {@code /upm update <name>} acts on, if the name fits a pending change.
     *
     * @param identifyString the catalogue identifier of the pending change to refresh, or null if the name fits no
     *                       pending change or several modules
     * @param modules        the modules the name fits, loaded or pending, if there are several; otherwise empty
     */
    public record UpdateTarget(String identifyString, List<String> modules) {
        static final UpdateTarget NONE = new UpdateTarget(null, List.of());
    }

    /**
     * Looks for a name among the pending changes and the loaded modules together. Case is ignored only if neither has
     * an exact match. A pending change of a loaded module is the same module as that one.
     *
     * @param name   a module name, catalogue identifier or JAR name
     * @param loaded the loaded modules
     * @return the pending change to refresh, or the modules that share the name
     */
    public UpdateTarget updateTarget(String name, List<UltiToolsPlugin> loaded) {
        return pending().updateTarget(name, loaded);
    }

    PendingChanges.PendingChange findPending(String name) {
        return pending().findPending(name);
    }

    PendingChanges.RevokeResult revokePending(String id, String expectedRevision, boolean checkRevision) {
        return pending().revokePending(id, expectedRevision, checkRevision);
    }

    PendingChanges.RevokeResult revokeByModule(String name) {
        return pending().revokeByModule(name);
    }

    static <T> T underLock(java.util.function.Supplier<T> work) {
        synchronized (LOCK) {
            return work.get();
        }
    }

    /**
     * Refuses an uninstall whose name selects an installed module and also matches another module's pending install,
     * or whose installed module has no identifier to tell it from a pending install of the same name.
     *
     * @param requested the name given to the command
     * @param module    the runtime name of the loaded module, or the declared name of a module that is not loaded
     * @param key       the module's identifier, or null if it has none of its own
     * @param identity  the module, whose own pending changes do not conflict
     * @param names     the names that select the same loaded module and no other
     * @param unloaded  the JARs of a module that is not loaded, or empty if the module is loaded
     * @return the refusal, or null if no other install matches
     */
    PluginInstallUtils.PendingResult refuseSharedWithInstall(String requested, String module, String key,
                                                             RemovedModule identity, List<String> names,
                                                             List<File> unloaded) {
        var pending = pending();
        try {
            List<Record> installs = pending.otherInstalls(requested, identity);
            if (installs.isEmpty()) {
                return null;
            }
            var revocations = new ArrayList<String>();
            for (Record install : installs) {
                revocations.add("/upm revoke " + StringArgumentType.escapeIfRequired(pending.revokeName(install, module, key)));
            }
            String selected = key == null || key.equals(module) ? module : module + " / " + key;
            if (!unloaded.isEmpty()) {
                // Once the installs are revoked, the argument selects this module alone: anything else was refused before.
                return PluginInstallUtils.PendingResult.reply(UpmKeys.UNINSTALL_REFUSED_ON_DISK_AND_PENDING,
                        string("module", requested), string("on_disk", selected),
                        string("files", String.join(", ", unloaded.stream().map(File::getName).toList())),
                        string("matches", ModulePendingTransactions.choices(installs)),
                        string("revoke_commands", String.join(", ", revocations)),
                        string("uninstall_command", "/upm uninstall " + StringArgumentType.escapeIfRequired(requested)));
            }
            String unique = null;
            for (String name : names) {
                if (pending.otherInstalls(name, identity).isEmpty()) {
                    unique = name;
                    break;
                }
            }
            return PluginInstallUtils.PendingResult.reply(
                    unique == null ? UpmKeys.UNINSTALL_REFUSED_LOADED_AND_PENDING_REVOKE_FIRST
                            : UpmKeys.UNINSTALL_REFUSED_LOADED_AND_PENDING,
                    string("module", requested),
                    string("loaded", selected),
                    string("matches", ModulePendingTransactions.choices(installs)),
                    string("revoke_commands", String.join(", ", revocations)),
                    string("uninstall_command", "/upm uninstall "
                            + StringArgumentType.escapeIfRequired(unique == null ? requested : unique)));
        } catch (IOException | SecurityException failure) {
            return PluginInstallUtils.PendingResult.reply(UpmKeys.UNINSTALL_NOT_RECORDED, string("module", module),
                    string("error", describe(failure)));
        }
    }

    PluginInstallUtils.PendingResult queueRemoval(String name, String key, String version, RemovedModule identity,
                                                  List<File> files, List<String> undetermined, CommandSender sender,
                                                  boolean running) {
        var pending = pending();
        var result = PluginInstallUtils.PendingResult.builder();
        try {
            Record record = new Record();
            record.type = Record.REMOVE;
            record.removalIdentifyString = normalize(key);
            record.key = record.removalIdentifyString == null ? name : record.removalIdentifyString;
            record.moduleName = name;
            record.fromVersion = version;
            var matches = pending.removalMatches(identity, record);
            Record previous = matches.isEmpty() ? null : matches.getFirst();
            if (!running) {
                // A provisional catalogue label cannot override a stored install matching both name and identifier.
                if (identity.lookup && matches.size() == 1 && Record.INSTALL.equals(previous.type)
                        && name.equals(previous.moduleName) && normalize(name).equals(previous.identifier())) {
                    identity = identityOf(previous);
                }
                String choices = pending.ambiguousRemoval(identity, matches);
                if (choices != null) {
                    return PluginInstallUtils.PendingResult.reply(UpmKeys.UNINSTALL_REFUSED_PENDING_AMBIGUOUS,
                            string("module", name), string("matches", choices));
                }
            }
            Record downloading = pending.cancelDownload(identity);
            if (downloading != null) {
                result.add(UpmKeys.REVOKE_DONE_DOWNLOADING, string("module", displayName(downloading)));
            }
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
        var journal = journal();
        var startup = startup(journal);
        var pending = pending(journal, startup);
        Arg module = string("module", displayName(record));
        if (previous != null) {
            switch (previous.state) {
                case Record.NEEDS_OPERATOR:
                    return result.add(UpmKeys.UNINSTALL_REFUSED_HELD_FOR_OPERATOR, module,
                            string("file", journal.recordFileOf(previous).getAbsolutePath())).build();
                case Record.FAILED:
                    result.add(UpmKeys.PENDING_PREVIOUS_FAILED, module, string("failure", text(pending.failureText(previous))));
                    String error = startup.discardFailed(previous);
                    if (error != null) {
                        throw new IOException(error);
                    }
                    previous = null;
                    break;
                case Record.PENDING:
                    if (Record.INSTALL.equals(previous.type) && !running) {
                        String cancelError = pending.cancelPending(previous);
                        if (cancelError != null) {
                            throw new IOException(cancelError);
                        }
                        return result.add(UpmKeys.UNINSTALL_CANCELLED_INSTALL, string("module", displayName(previous)),
                                string("version", previous.newVersion)).build();
                    }
                    boolean withoutJar = running && files.isEmpty() && !displayName(record).equals(displayName(previous));
                    if (Record.REMOVE.equals(previous.type) && !withoutJar) {
                        // The identifier finds the removal, but another module or a later JAR can share it.
                        List<Removal> removals = previous.removals;
                        List<String> queued = removals.stream().map(removal -> removal.name).toList();
                        List<String> left = files.stream().filter(file -> !isQueued(removals, file))
                                .map(File::getName).toList();
                        if (!left.isEmpty()) {
                            return result.add(UpmKeys.UNINSTALL_OTHER_QUEUED, module, string("files", String.join(", ", left)),
                                    string("pending", displayName(previous)), string("pending_files", String.join(", ", queued)),
                                    string("revoke_target", previous.key), string("uninstall_command", "/upm uninstall "
                                            + StringArgumentType.escapeIfRequired(displayName(record)))).build();
                        }
                        return result.add(UpmKeys.UNINSTALL_ALREADY_QUEUED, module)
                                .warning(removalWarningName(previous), pending.removalContent(previous)).build();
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
                result.add(UpmKeys.UNINSTALL_NO_JAR, module, string("folder", modulesFolder.getAbsolutePath()));
            } else {
                result.add(UpmKeys.UNINSTALL_MODULE_NOT_FOUND, module);
            }
            return result.undetermined(undetermined).build();
        }
        for (File file : files) {
            record.removals.add(pending.captureRemoval(file));
        }
        record.state = Record.PENDING;
        record.requestedAt = System.currentTimeMillis();
        record.requestedBy = PendingChanges.Requester.from(sender);
        startup.checkReplacement(previous);
        journal.publish(record, previous);
        result.queued().add(running ? UpmKeys.UNINSTALL_QUEUED : UpmKeys.UNINSTALL_QUEUED_NOT_LOADED, module, string("revoke_target", record.key),
                string("files", String.join(", ", record.removals.stream().map(r -> r.name).toList())));
        if (previous != null && Record.UPDATE.equals(previous.type)) {
            result.add(UpmKeys.UNINSTALL_ALSO_CANCELLED_UPDATE, module, string("version", previous.newVersion));
        }
        return result.warning(removalWarningName(record), pending.removalContent(record)).undetermined(undetermined).build();
    }

    /** Whether the next start deletes this file. One that cannot be read now stays queued then too. */
    private static boolean isQueued(List<Removal> removals, File file) {
        return removals.stream().filter(removal -> file.getName().equals(removal.name))
                .map(removal -> recordedIdentity(removal, file)).anyMatch(found -> found.same || found.readError != null);
    }

    // The content warning also uses this name as the argument to /upm revoke.
    private static String removalWarningName(Record record) {
        return record.key.equals(normalize(displayName(record))) ? displayName(record) : record.key;
    }

    static String text(String value) {
        return value == null ? "?" : value;
    }

    /**
     * The records of this module's updates held for the operator, which {@code /upm uninstall} refuses
     * to go past (foreign-file rule): the module is matched as a cancellation matches it.
     *
     * @param removed the module an uninstall would remove
     * @return the record files, empty when there is none (or the folder cannot be listed)
     */
    public List<String> heldForOperator(RemovedModule removed) {
        return pending().heldForOperator(removed);
    }

    // ------------------------------------------------------------------------------------------
    // Start-up -- before the module class loader is built, and after the modules load
    // ------------------------------------------------------------------------------------------

    /**
     * Carries out every recorded transaction that has to happen before the module class loader is
     * built. Called once per start, before any module JAR is opened. Never throws for a problem
     * with one transaction; every problem becomes a report line and the next record is processed.
     */
    public void applyBeforeLoad() {
        startup(journal()).applyBeforeLoad();
    }

    /**
     * Decides every update applied at this start from what loaded: committed when the module is
     * loaded from the new JAR at the new version, rolled back otherwise.
     *
     * @param loaded     the modules that loaded at this start; empty when loading failed
     * @param codeSource which JAR a loaded module came from
     */
    public void observeAfterLoad(List<UltiToolsPlugin> loaded, Function<UltiToolsPlugin, File> codeSource) {
        startup(journal()).observeAfterLoad(loaded, codeSource);
    }

    /**
     * Writes the lines this start collected in the server language. If the text engine is unavailable,
     * logs the catalogue key and its argument values instead.
     *
     * @param logger where to write them
     * @param messages the text engine, or null if it could not be initialized
     */
    public void flushReports(Logger logger, @Nullable Messages messages) {
        for (Report report : reports) {
            String line;
            if (messages != null) {
                line = PlainTextComponentSerializer.plainText().serialize(
                        messages.render(report.messageKey, Bukkit.getConsoleSender(), report.messageArgs));
            } else {
                line = report.messageKey.translationKey() + " " + Arrays.stream(report.messageArgs)
                        .map(arg -> switch (arg) {
                            case Arg.Unparsed value -> value.value();
                            case Arg.Numeric number -> number.value().toString();
                            case Arg.Moment moment -> moment.value().toString();
                            case Arg.Span span -> span.value().toString();
                            case Arg.Localized text -> text.value().toString();
                        }).collect(Collectors.joining(", "));
            }
            logger.log(report.getLevel(), line);
        }
        reports.clear();
    }

    void report(Level level, MessageKey key, Arg... args) {
        reports.add(new Report(level, key, args));
    }

    /**
     * The lines collected and not yet written.
     *
     * @return the lines, in order
     */
    List<Report> pendingReports() {
        return Collections.unmodifiableList(new ArrayList<>(reports));
    }

    /**
     * Deletes the JARs an uninstall recorded, before any module loads: each only if it is confirmed
     * to still be the file that was recorded. One that still cannot be deleted stays recorded for the
     * next start and is reported; one confirmed to be a different file -- replaced since -- is left
     * alone, reported, and its entry dropped. One whose content or metadata cannot be read to confirm
     * its identity is not deleted either, and keeps its entry exactly as recorded, reported SEVERE
     * with the read error:
     * whether it is still the recorded file is unknown, and dropping the entry would let a module the
     * operator uninstalled load at every later start. One that is gone is reported, and so is any JAR with
     * its content under another name, which is kept: the owner may have renamed it to keep it.
     */
    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    private void applyRemoval(Record record) throws RecordRefused {
        var journal = journal();
        List<Removal> recorded = record.removals == null ? Collections.<Removal>emptyList() : record.removals;
        List<File> targets = new ArrayList<>();
        for (Removal removal : recorded) {
            // Every name is checked before any file is touched, so a record with one bad name
            // deletes nothing at all.
            targets.add(confined(modulesFolder, removal.name));
        }
        List<Removal> remaining = new ArrayList<>();
        List<String> deleted = new ArrayList<>();
        List<Removal> missing = new ArrayList<>();
        boolean skipped = false;
        for (int i = 0; i < recorded.size(); i++) {
            Removal removal = recorded.get(i);
            File file = targets.get(i);
            if (!exists(file)) {
                missing.add(removal);
                continue;
            }
            RecordedIdentity identity = recordedIdentity(removal, file);
            if (identity.readError != null) {
                report(Level.SEVERE, UpmKeys.START_REMOVAL_UNREADABLE, string("module", displayName(record)),
                        string("file", file.getAbsolutePath()), string("error", describe(identity.readError)));
                remaining.add(removal);
                pendingRemovals.add(removal.name);
                continue;
            }
            if (!identity.same) {
                skipped = true;
                report(Level.WARNING, UpmKeys.START_REMOVAL_SKIPPED, string("module", displayName(record)),
                        string("file", file.getAbsolutePath()));
                continue;
            }
            try {
                ops.delete(file.toPath());
                deleted.add(file.getName());
            } catch (IOException | RuntimeException e) {
                report(Level.SEVERE, UpmKeys.START_REMOVAL_FAILED, string("module", displayName(record)),
                        string("file", file.getAbsolutePath()), string("error", describe(e)));
                remaining.add(removal);
                pendingRemovals.add(removal.name);
            }
        }
        if (!deleted.isEmpty()) {
            report(Level.INFO, UpmKeys.START_REMOVAL_REMOVED, string("module", displayName(record)),
                    string("files", String.join(", ", deleted)));
        }
        for (Removal removal : missing) {
            skipped |= reportMissing(record, removal);
        }
        outcome(record, remaining.isEmpty() && !skipped ? StartOutcome.Result.APPLIED : StartOutcome.Result.NOT_APPLIED);
        if (remaining.isEmpty()) {
            File file = journal.recordFileOf(record);
            if (!journal.deleteQuietly(file)) {
                report(Level.WARNING, UpmKeys.START_REMOVAL_CLEANUP_DEFERRED, string("module", displayName(record)),
                        string("file", file.getAbsolutePath()));
            }
        } else {
            record.removals = remaining;
            journal.persist(record);
        }
    }

    /**
     * Reports a recorded JAR that was not found; returns whether another JAR in the modules folder has its content,
     * or has its size and cannot be read.
     */
    private boolean reportMissing(Record record, Removal removal) {
        File[] jars = moduleJars(modulesFolder);
        List<File> candidates = Arrays.stream(jars == null ? new File[0] : jars)
                .filter(jar -> jar.isFile() && jar.length() == removal.size)
                .filter(jar -> record.removals.stream().noneMatch(other -> jar.getName().equals(other.name))).toList();
        List<String> copies = candidates.stream().filter(jar -> recordedIdentity(removal, jar).same)
                .map(File::getName).toList();
        MessageKey key = copies.isEmpty() ? UpmKeys.START_REMOVAL_MISSING : UpmKeys.START_REMOVAL_RENAMED;
        if (copies.isEmpty()) {
            copies = candidates.stream().filter(jar -> recordedIdentity(removal, jar).readError != null)
                    .map(File::getName).toList();
            key = copies.isEmpty() ? key : UpmKeys.START_REMOVAL_UNREADABLE_COPY;
        }
        report(Level.WARNING, key,
                string("module", displayName(record)), string("file", new File(modulesFolder, removal.name).getAbsolutePath()),
                string("copies", String.join(", ", copies)));
        return !copies.isEmpty();
    }

    /**
     * Whether a file still matches the recorded size and SHA-256. A changed timestamp does not
     * cancel the removal, and an unchanged timestamp cannot substitute for hashing the file.
     * The timestamp is still read so that a metadata read failure defers the uninstall, just like
     * a content read failure: the file is neither confirmed the same nor confirmed different.
     */
    private static RecordedIdentity recordedIdentity(Removal removal, File file) {
        if (removal.sha256 == null) {
            return RecordedIdentity.DIFFERENT;
        }
        try {
            if (Files.size(file.toPath()) != removal.size) {
                return RecordedIdentity.DIFFERENT;
            }
            Files.getLastModifiedTime(file.toPath());
            return removal.sha256.equals(readSha256(file)) ? RecordedIdentity.SAME : RecordedIdentity.DIFFERENT;
        } catch (IOException e) {
            return new RecordedIdentity(false, e);
        } catch (SecurityException e) {
            return new RecordedIdentity(false, new IOException(file.getAbsolutePath() + ": access denied", e));
        }
    }

    /**
     * What {@link #recordedIdentity} found: the same file, a different file, or -- with the read
     * error -- a file whose content could not be read to tell.
     */
    private static final class RecordedIdentity {
        static final RecordedIdentity SAME = new RecordedIdentity(true, null);
        static final RecordedIdentity DIFFERENT = new RecordedIdentity(false, null);

        final boolean same;
        /** Why the content or metadata could not be read; {@code null} when the reads succeeded. */
        final IOException readError;

        RecordedIdentity(boolean same, IOException readError) {
            this.same = same;
            this.readError = readError;
        }
    }

    /**
     * Why a record read from a file cannot be carried out, or {@code null} when it can: the one
     * validation start-up and staging share.
     */
    String problemWith(Record record, File recordFile) {
        var journal = journal();
        if (!(Record.INSTALL.equals(record.type) || Record.UPDATE.equals(record.type) || Record.REMOVE.equals(record.type))
                || record.key == null || record.state == null
                || !recordFile.getName().equals(journal.recordFileOf(record).getName())) {
            return "unrecognised record";
        }
        String missing = missingField(record);
        return missing == null ? null : "missing field " + missing;
    }

    /** The first field a record of its type needs and lacks, or {@code null} when it is complete. */
    private static String missingField(Record record) {
        if (record.state.startsWith("DATA_") && (record.stepBackup == null || !record.stepBackup.matches("[a-f0-9]{64}"))) {
            return "stepBackup";
        }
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

    // ------------------------------------------------------------------------------------------
    // Files
    // ------------------------------------------------------------------------------------------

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
        return ModuleTransactionJournal.confined(folder, name);
    }

    /** The identify-string normalisation every install, update and lookup shares (one implementation). */
    static String normalize(String identifyString) {
        return PluginInstallUtils.normalizeIdentifyString(identifyString);
    }

    /** A file's SHA-256 through the framework's one hashing helper, or {@code null} when it cannot be read. */
    static String sha256Of(File file) {
        return ModuleTransactionJournal.sha256Of(file, LOGGER);
    }

    // ------------------------------------------------------------------------------------------
    // Types
    // ------------------------------------------------------------------------------------------

    /** Where the latest version of a module, and its download, come from. */
    public interface Catalogue {
        /**
         * The latest version of a module.
         *
         * @param identifyString the module's identify-string
         * @return the version, or {@code null} when there is none
         * @throws NoCompatibleVersionException when the catalogue has versions of the module but
         *         none this framework installs
         */
        String latestVersion(String identifyString);

        /**
         * The download link of one version of a module.
         *
         * @param identifyString the module's identify-string
         * @param version        the version
         * @return the link, or {@code null} when there is none
         */
        String downloadLink(String identifyString, String version);
    }

    /**
     * Thrown by {@link Catalogue#latestVersion} when the catalogue answers that versions of the
     * module exist but none is compatible with this framework's API level (HTTP 409 from the
     * level-filtered {@code latest}; plan 18-40), so staging can say so instead of "no download".
     */
    public static final class NoCompatibleVersionException extends RuntimeException {
        private static final long serialVersionUID = 1L;

        private final int frameworkLevel;

        /**
         * @param frameworkLevel the API level the request carried
         */
        public NoCompatibleVersionException(int frameworkLevel) {
            super("the catalogue has no version compatible with UltiTools API level " + frameworkLevel);
            this.frameworkLevel = frameworkLevel;
        }

        /** @return the API level the request carried */
        public int getFrameworkLevel() {
            return frameworkLevel;
        }
    }

    /** How a JAR is downloaded. */
    @FunctionalInterface
    public interface Downloader {
        /**
         * Downloads a file.
         *
         * @param link     the link
         * @param fileName the file name to write
         * @param folder   the folder to write it into
         * @throws IOException when the download fails
         */
        void download(String link, String fileName, File folder) throws IOException;
    }

    /** How files are moved and deleted; a test substitutes a failing one. */
    interface FileOps {
        /**
         * An atomic rename that never replaces an existing file, and a plain delete. A rename
         * across file systems throws {@link AtomicMoveNotSupportedException}, which the apply
         * reports as such; it is never replaced by a copy.
         */
        FileOps DEFAULT = new FileOps() {
            @Override
            public void move(Path from, Path to) throws IOException {
                if (Files.exists(to, LinkOption.NOFOLLOW_LINKS)) {
                    throw new FileAlreadyExistsException(to.toString());
                }
                Files.move(from, to, StandardCopyOption.ATOMIC_MOVE);
            }

            @Override
            public void delete(Path path) throws IOException {
                Files.deleteIfExists(path);
            }
        };

        void move(Path from, Path to) throws IOException;

        void delete(Path path) throws IOException;

        /**
         * Whether a file exists, links not followed -- the existence checks of an apply.
         *
         * @param path the file
         * @return whether it exists
         */
        default boolean exists(Path path) {
            return Files.exists(path, LinkOption.NOFOLLOW_LINKS);
        }
    }

    /** Named points of a transaction; a test crashes at one to reproduce that window. */
    @FunctionalInterface
    interface CrashPoints {
        CrashPoints NONE = point -> { };
        String AFTER_RECORD_WRITTEN = "after-record-written";
        String BEFORE_RECORD_MOVED = "before-record-moved";
        String AFTER_OLD_MOVED = "after-old-moved";
        String AFTER_NEW_MOVED = "after-new-moved";
        String AFTER_APPLIED_RECORDED = "after-applied-recorded";
        String AFTER_DECISION_RECORDED = "after-decision-recorded";
        String AFTER_DATA_ISOLATION = "after-data-isolation";
        String AFTER_DATA_RESTORED = "after-data-restored";
        String AFTER_INSTALL_MOVED = "after-install-moved";
        String AFTER_INSTALL_APPLIED_RECORDED = "after-install-applied-recorded";

        static CrashPoints fromSystemProperty() {
            String armed = System.getProperty("ultitools.upm.testCrashAt");
            if (armed == null) {
                return NONE;
            }
            return switch (armed) {
                case BEFORE_RECORD_MOVED, AFTER_RECORD_WRITTEN, AFTER_OLD_MOVED, AFTER_NEW_MOVED,
                        AFTER_APPLIED_RECORDED, AFTER_DECISION_RECORDED, AFTER_INSTALL_MOVED,
                        AFTER_INSTALL_APPLIED_RECORDED, AFTER_DATA_ISOLATION, AFTER_DATA_RESTORED -> point -> {
                    if (armed.equals(point)) {
                        LOGGER.severe("Test crash point reached: " + point);
                        Runtime.getRuntime().halt(86);
                    }
                };
                default -> {
                    LOGGER.warning("Ignoring unknown ultitools.upm.testCrashAt test crash point.");
                    yield NONE;
                }
            };
        }

        void reached(String point);
    }

    /** A record whose names would leave their folder, or that this version does not understand. */
    static class RecordRefused extends Exception {
        private static final long serialVersionUID = 1L;

        RecordRefused(String message) {
            super(message);
        }
    }

    /** A step found a file the transaction cannot identify; the record is held for the operator. */
    static final class NeedsOperator extends RecordRefused {
        private static final long serialVersionUID = 1L;

        NeedsOperator(String message) {
            super(message);
        }
    }

    record FailureMessage(MessageKey key, String files) { }

    record HeldFile(boolean installed, String relativePath, String expected, String found) { }

    /** The persisted record of one transaction. Field names are the on-disk format. */
    @SuppressWarnings("PMD.DataClass")
    static final class Record {
        static final String INSTALL = "INSTALL";
        static final String UPDATE = "UPDATE";
        static final String REMOVE = "REMOVE";
        static final String PENDING = "PENDING";
        static final String APPLIED = "APPLIED";
        static final String COMMITTING = "COMMITTING";
        // Older frameworks must leave the journal intact instead of rolling back just the JAR.
        static final String DATA_APPLIED = "DATA_APPLIED";
        static final String DATA_ROLLING_BACK = "DATA_ROLLING_BACK";
        static final String DATA_COMMITTING = "DATA_COMMITTING";

        boolean committing() {
            return COMMITTING.equals(state) || DATA_COMMITTING.equals(state);
        }
        static final String ROLLING_BACK = "ROLLING_BACK";
        static final String FAILED = "FAILED";
        /** Held for the operator: a file the transaction cannot identify; later starts do nothing to it. */
        static final String NEEDS_OPERATOR = "NEEDS_OPERATOR";

        transient String downloadId;
        String type;
        String key;
        String state;
        String moduleName;
        String oldName;
        String oldVersion;
        /** The old JAR's content when the update was staged; the apply moves only that file aside. */
        String oldSha256;
        String stagedName;
        String targetName;
        String newVersion;
        String stagedSha256;
        String stepBackup;
        boolean dataRestored;
        String failure;
        FailureMessage failureMessage;
        List<HeldFile> heldFiles;
        Long requestedAt;
        PendingChanges.Requester requestedBy;
        String fromVersion;
        // Unlike key, this is never a fallback module name.
        String removalIdentifyString;
        // A replacement of another kind can be durable before its predecessor is unlinked.
        String supersedes;
        List<Removal> removals = new ArrayList<>();

        String identifier() {
            return REMOVE.equals(type) ? normalize(removalIdentifyString) : key;
        }
    }

    /** One file a {@code REMOVE} record deletes at the next start, and what it was when recorded. */
    @SuppressWarnings("PMD.DataClass")
    static final class Removal {
        String name;
        long size;
        long lastModified;
        String sha256;
    }

    /**
     * A module an uninstall removed, in every form a transaction can name it by: the
     * identify-strings and runtime names of the instances it unloaded (plus the argument it was
     * given), and the file names of its JARs -- the ones those instances were loaded from, the ones
     * the start-up scan recorded as declaring their main class, and the ones it deleted or recorded
     * for deletion. Known identifiers take precedence. Names and files remain available
     * for command lookups and transactions without identifiers.
     */
    public static final class RemovedModule {
        private final java.util.Set<String> identifyKeys = new java.util.HashSet<>();
        private final java.util.Set<String> moduleNames = new java.util.LinkedHashSet<>();
        private final java.util.Set<String> jarNames = new java.util.HashSet<>();

        private final boolean lookup;

        /** A command argument may be an identifier, module name or JAR name. */
        RemovedModule(String alias) {
            lookup = true;
            identifyKeys.add(normalize(alias));
            moduleNames.add(alias);
            jarNames.add(alias);
        }

        /**
         * The uninstalled module.
         *
         * @param identifyStrings its identify-strings; a {@code null} or blank one is skipped
         * @param moduleNames     the names it was loaded under or named by
         * @param jarNames        the file names of its JARs in the modules folder
         */
        public RemovedModule(java.util.Collection<String> identifyStrings, java.util.Collection<String> moduleNames,
                             java.util.Collection<String> jarNames) {
            lookup = false;
            for (String identifyString : identifyStrings) {
                String key = normalize(identifyString);
                if (key != null) {
                    identifyKeys.add(key);
                }
            }
            addNonNull(this.moduleNames, moduleNames);
            addNonNull(this.jarNames, jarNames);
        }

        private static void addNonNull(java.util.Set<String> into, java.util.Collection<String> values) {
            for (String value : values) {
                if (value != null) {
                    into.add(value);
                }
            }
        }

        boolean hasIdentifier() {
            return !identifyKeys.isEmpty();
        }

        boolean matches(Record record) {
            String identifier = record.identifier();
            if (!lookup && identifier != null && !identifyKeys.isEmpty()) {
                return identifyKeys.contains(identifier);
            }
            return (lookup && identifyKeys.contains(record.key))
                    || moduleNames.contains(record.moduleName)
                    || jarNames.contains(record.oldName) || jarNames.contains(record.targetName)
                    || record.removals.stream().anyMatch(removal -> jarNames.contains(removal.name));
        }

        @Override
        public String toString() {
            return String.join("/", moduleNames);
        }
    }

    /** One line for the start-up log, with its catalogue key and arguments. */
    public static final class Report {
        private final Level level;
        private final MessageKey messageKey;
        private final Arg[] messageArgs;

        Report(Level level, MessageKey key, Arg... args) {
            this.level = level;
            this.messageKey = key;
            this.messageArgs = args.clone();
        }

        /** @return the log level */
        public Level getLevel() {
            return level;
        }

        /** @return the namespaced catalogue key */
        public String getKey() {
            return messageKey.translationKey();
        }

        /** @return a copy of the named message arguments */
        public Object[] getArgs() {
            return messageArgs.clone();
        }
    }

    private static Arg[] namedArgs(MessageKey key, Object[] values) {
        String names = reasonParameterNames(key);
        String[] tags = names.isEmpty() ? new String[0] : names.split(" ");
        if (tags.length != values.length) {
            throw new IllegalArgumentException("Wrong argument count for " + key);
        }
        Arg[] result = new Arg[tags.length];
        for (int i = 0; i < tags.length; i++) {
            result[i] = values[i] instanceof Number number ? Arg.number(tags[i], number)
                    : string(tags[i], values[i] == null ? "?" : values[i].toString());
        }
        return result;
    }

    private static String reasonParameterNames(MessageKey key) {
        return switch (key.path()) {
            case "upm.reason.no_identify_string" -> "";
            case "upm.reason.not_loaded" -> "module";
            case "upm.reason.in_plugins_folder" -> "file";
            case "upm.reason.not_in_modules_folder" -> "file folder";
            case "upm.reason.shared_jar" -> "file modules";
            case "upm.reason.old_jar_unreadable" -> "file";
            case "upm.reason.ambiguous_identify_string" -> "module modules";
            case "upm.reason.no_download", "upm.reason.module_not_found", "upm.reason.module_unreadable" -> "module";
            case "upm.reason.version_not_found", "upm.reason.version_unreadable" -> "module version";
            case "upm.reason.incompatible_api_level" -> "file declared level floor max";
            case "upm.reason.no_api_level" -> "file level floor max";
            case "upm.reason.no_compatible_update" -> "module level floor max";
            case "upm.reason.other_copy_loads_first" -> "file files";
            case "upm.reason.download_failed" -> "error";
            case "upm.reason.invalid_jar", "upm.install.refused.target_exists" -> "file";
            case "upm.reason.wrong_identity" -> "file module";
            case "upm.reason.staged_unreadable" -> "file error";
            case "upm.reason.wrong_version" -> "file declared version";
            case "upm.reason.cancelled_while_downloading" -> "";
            case "upm.reason.needs_operator" -> "failure file";
            case "upm.reason.record_failed" -> "error";
            case "upm.reason.access_denied" -> "error";
            case "upm.reason.record_unreadable" -> "file error";
            case "upm.reason.leftover_backup" -> "folder";
            case "upm.reason.previous_unrestored" -> "error";
            default -> throw new IllegalArgumentException("Not an update reason: " + key);
        };
    }

    /** What {@link #stageUpdate} did. */
    public static final class StageResult {
        /** The outcome. */
        public enum Outcome {
            /** Downloaded and recorded; takes effect at the next start. */
            STAGED,
            QUEUED_INSTALL, REPLACED_INSTALL, REPLACED_UPDATE, CANCELLED_UPDATE,
            CANCELLED_UNINSTALL, CANCELLED_UNINSTALL_SAME, ALREADY_CURRENT, PENDING_UNINSTALL, UNFINISHED,
            /** An update of this module is already staged; nothing changed. */
            ALREADY_STAGED,
            /** An earlier update of this module is still being finished at the next start; nothing changed. */
            BUSY,
            /** Nothing was staged; the reason says why. */
            FAILED
        }

        private final Outcome outcome;
        private String moduleName;
        private final String oldVersion;
        private final String newVersion;
        private final String previousFailure;
        private final MessageKey reasonKey;
        private final Arg[] reasonArgs;
        private String previousVersion;

        @SuppressWarnings("PMD.ExcessiveParameterList")
        private StageResult(Outcome outcome, String moduleName, String oldVersion, String newVersion,
                            String previousFailure, MessageKey reasonKey, Arg[] reasonArgs) {
            this.outcome = outcome;
            this.moduleName = moduleName;
            this.oldVersion = oldVersion;
            this.newVersion = newVersion;
            this.previousFailure = previousFailure;
            this.reasonKey = reasonKey;
            this.reasonArgs = reasonArgs.clone();
        }

        static StageResult of(Outcome outcome, String moduleName, String oldVersion, String newVersion,
                              String previousFailure) {
            return new StageResult(outcome, moduleName, oldVersion, newVersion, previousFailure, null,
                    new Arg[0]);
        }

        static StageResult catalogueFailure(String previous, String module, CatalogueClient.LookupFailure failure) {
            if (failure.version == null) {
                return failed(previous, failure.missing ? UpmKeys.REASON_MODULE_NOT_FOUND : UpmKeys.REASON_MODULE_UNREADABLE,
                        module);
            }
            return failed(previous, failure.missing ? UpmKeys.REASON_VERSION_NOT_FOUND : UpmKeys.REASON_VERSION_UNREADABLE,
                    module, failure.version);
        }

        static StageResult failed(String previousFailure, MessageKey reasonKey, Object... values) {
            return new StageResult(Outcome.FAILED, null, null, null, previousFailure, reasonKey,
                    namedArgs(reasonKey, values));
        }

        StageResult withModule(String module) {
            moduleName = module;
            return this;
        }

        StageResult withPreviousVersion(String version) {
            previousVersion = version;
            return this;
        }

        /** @return the earlier pending version when an operation replaced or cancelled it */
        public String getPreviousVersion() {
            return previousVersion;
        }

        /** @return the outcome */
        public Outcome getOutcome() {
            return outcome;
        }

        /** @return the module's runtime name, when known */
        public String getModuleName() {
            return moduleName;
        }

        /** @return the version that is loaded now, when known */
        public String getOldVersion() {
            return oldVersion;
        }

        /** @return the staged version, when known */
        public String getNewVersion() {
            return newVersion;
        }

        /**
         * An earlier start's failed apply of this module -- file and error -- which the operator is
         * told about before anything else, or {@code null}.
         *
         * @return the failure, or {@code null}
         */
        public String getPreviousFailure() {
            return previousFailure;
        }

        /** @return the catalogue key of the reason nothing was staged, or {@code null} */
        public MessageKey getReasonKey() {
            return reasonKey;
        }

        /** @return the reason's format arguments */
        public Arg[] getReasonArgs() {
            return reasonArgs.clone();
        }
    }
}
