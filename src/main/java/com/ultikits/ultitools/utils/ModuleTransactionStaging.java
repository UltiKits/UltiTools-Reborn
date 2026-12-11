package com.ultikits.ultitools.utils;

import static com.ultikits.ultitools.text.Arg.string;
import static com.ultikits.ultitools.utils.ModuleFileTransactions.CANCELLED;
import static com.ultikits.ultitools.utils.ModuleFileTransactions.LOCK;
import static com.ultikits.ultitools.utils.ModuleFileTransactions.LOGGER;
import static com.ultikits.ultitools.utils.ModuleFileTransactions.STAGING;
import static com.ultikits.ultitools.utils.ModuleFileTransactions.moduleJars;
import static com.ultikits.ultitools.utils.ModuleFileTransactions.normalize;
import static com.ultikits.ultitools.utils.ModuleFileTransactions.text;
import static com.ultikits.ultitools.utils.ModulePendingTransactions.displayName;
import static com.ultikits.ultitools.utils.ModulePendingTransactions.failureText;
import static com.ultikits.ultitools.utils.ModulePendingTransactions.identityOf;
import static com.ultikits.ultitools.utils.ModuleTransactionJournal.BACKUP_FOLDER;
import static com.ultikits.ultitools.utils.ModuleTransactionJournal.STAGED_FOLDER;
import static com.ultikits.ultitools.utils.ModuleTransactionJournal.canonicalPath;
import static com.ultikits.ultitools.utils.ModuleTransactionJournal.deleteQuietly;
import static com.ultikits.ultitools.utils.ModuleTransactionJournal.deleteTree;
import static com.ultikits.ultitools.utils.ModuleTransactionJournal.describe;
import static com.ultikits.ultitools.utils.ModuleTransactionJournal.discardStaging;
import static com.ultikits.ultitools.utils.ModuleTransactionJournal.exists;
import static com.ultikits.ultitools.utils.ModuleTransactionJournal.idOf;
import static com.ultikits.ultitools.utils.ModuleTransactionJournal.isDirectChild;
import static com.ultikits.ultitools.utils.ModuleTransactionJournal.isJarName;
import static com.ultikits.ultitools.utils.ModuleTransactionJournal.mayHoldFiles;
import static com.ultikits.ultitools.utils.ModuleTransactionJournal.readSha256;
import static com.ultikits.ultitools.utils.ModuleTransactionJournal.sha256Of;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import java.util.logging.Level;

import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.manager.ModuleApiLevels;
import com.ultikits.ultitools.utils.ModuleFileTransactions.Catalogue;
import com.ultikits.ultitools.utils.ModuleFileTransactions.CrashPoints;
import com.ultikits.ultitools.utils.ModuleFileTransactions.DownloadKey;
import com.ultikits.ultitools.utils.ModuleFileTransactions.Downloader;
import com.ultikits.ultitools.utils.ModuleFileTransactions.NoCompatibleVersionException;
import com.ultikits.ultitools.utils.ModuleFileTransactions.Record;
import com.ultikits.ultitools.utils.ModuleFileTransactions.RecordRefused;
import com.ultikits.ultitools.utils.ModuleFileTransactions.RemovedModule;
import com.ultikits.ultitools.utils.ModuleFileTransactions.StageResult;
import com.ultikits.ultitools.utils.ModulePendingTransactions.Stored;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

final class ModuleTransactionStaging {

    private final ModuleFileTransactions transactions;

    private final ModulePendingTransactions pending;
    private final ModuleTransactionJournal journal;
    private final ModuleTransactionStartup startup;

    ModuleTransactionStaging(ModuleFileTransactions transactions) {
        this.transactions = transactions;
        pending = new ModulePendingTransactions(transactions);
        journal = new ModuleTransactionJournal(transactions);
        startup = new ModuleTransactionStartup(transactions);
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
        boolean explicitInstall = installName != null;
        var runningKey = new DownloadKey(transactions.transactionsFolder, key);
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
                File oldJar = module == null ? null : codeSource.apply(module);
                record.oldName = oldJar == null ? null : oldJar.getName();
                RemovedModule identity = identityOf(record);
                StageResult refusal = refuseReservation(record, identity, identifyString);
                if (refusal != null) {
                    return refusal;
                }
                previous = pending.findStored(identity, record).map(Stored::record).orElse(null);
                if (previous != null) {
                    if (Record.NEEDS_OPERATOR.equals(previous.state)) {
                        return StageResult.failed(null, UpmKeys.REASON_NEEDS_OPERATOR, failureText(previous),
                                journal.recordFileOf(previous).getAbsolutePath()).withModule(displayName(previous));
                    }
                    if (Record.FAILED.equals(previous.state)) {
                        previousFailure = failureText(previous);
                        String error = startup.discardFailed(previous);
                        if (error != null) {
                            return cleanupRefusal(previous, error);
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
                    StageResult noDownload = decideVersion(record, previous, previousFailure, explicitInstall);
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
                    reservation = locate(key, identifyString, modules, codeSource, previousFailure);
                    if (reservation.refusal != null) {
                        return reservation.refusal;
                    }
                    record.oldSha256 = reservation.oldSha256;
                }
                STAGING.put(runningKey, record);
            } catch (SecurityException denied) {
                return StageResult.failed(previousFailure, UpmKeys.REASON_ACCESS_DENIED, describe(denied));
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
                record.newVersion = version;
                record.targetName = target;
                StageResult noDownload = decideTarget(record, previous, previousFailure, explicitInstall);
                if (noDownload != null) {
                    return noDownload;
                }
            }
            String url = target == null ? null : catalogue.downloadLink(identifyString, version);
            if (url == null) {
                return StageResult.failed(previousFailure, UpmKeys.REASON_NO_DOWNLOAD, identifyString);
            }
            if (reservation != null) {
                StageResult refusal = refuseBeforeDownload(identifyString, url, target, reservation, mainClassOf);
                if (refusal != null) {
                    return refusal;
                }
            }
            // Keep the previous journal and staged bytes intact until the replacement is durable.
            Files.createDirectories(transactions.transactionsFolder.toPath());
            incoming = Files.createTempDirectory(transactions.transactionsFolder.toPath(), "incoming-").toFile();
            File stagedFolder = new File(incoming, STAGED_FOLDER);
            String error = fetch(downloader, url, target, incoming, stagedFolder);
            File staged = new File(stagedFolder, target);
            StageResult refusal = error == null ? verifyStaged(record, incoming, staged, version, previousFailure)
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
                    Record match = pending.findStored(identityOf(record), record).map(Stored::record).orElse(null);
                    if (match != null && (previous == null || !idOf(match).equals(idOf(previous)))) {
                        return StageResult.of(StageResult.Outcome.BUSY, displayName(record), null, null, previousFailure);
                    }
                }
                record.state = Record.PENDING;
                publishDownload(record, previous, staged);
                // Show the durable entry, not the download reservation, as soon as it is published.
                STAGING.remove(runningKey);
            }
            transactions.crashPoints.reached(CrashPoints.AFTER_RECORD_WRITTEN);
            StageResult.Outcome queued = reservation == null
                    ? previous == null ? StageResult.Outcome.QUEUED_INSTALL : StageResult.Outcome.REPLACED_INSTALL
                    : previous == null ? StageResult.Outcome.STAGED : Record.REMOVE.equals(previous.type)
                    ? StageResult.Outcome.CANCELLED_UNINSTALL : StageResult.Outcome.REPLACED_UPDATE;
            return resultFor(queued, record, previous, previousFailure);
        } catch (NoCompatibleVersionException e) {
            return StageResult.failed(previousFailure, UpmKeys.REASON_NO_COMPATIBLE_UPDATE, identifyString,
                    e.getFrameworkLevel(), ModuleApiLevels.MIN_INSTALLABLE_API_LEVEL, e.getFrameworkLevel());
        } catch (SecurityException denied) {
            return StageResult.failed(previousFailure, UpmKeys.REASON_ACCESS_DENIED, describe(denied));
        } catch (IOException failure) {
            return StageResult.failed(previousFailure, UpmKeys.REASON_RECORD_FAILED, describe(failure));
        } finally {
            if (incoming != null) {
                discardStaging(incoming);
            }
            synchronized (LOCK) {
                STAGING.remove(runningKey, record);
                // Only this reservation can be cancelled while it is still registered.
                if (!STAGING.containsKey(runningKey)) {
                    CANCELLED.remove(runningKey);
                }
            }
        }
    }

    private StageResult refuseReservation(Record record, RemovedModule identity, String identifyString) {
        if (pending.activeDownload(identity, true) != null) {
            return StageResult.of(StageResult.Outcome.BUSY, displayName(record), null, null, null);
        }
        if (!Record.INSTALL.equals(record.type) || record.newVersion == null) {
            return null;
        }
        return refuseOccupiedInstallTarget(PluginInstallUtils.installedJarName(identifyString, record.newVersion), null);
    }

    private StageResult decideTarget(Record record, Record previous, String previousFailure, boolean explicitInstall) {
        if (Record.INSTALL.equals(record.type)) {
            StageResult occupied = refuseOccupiedInstallTarget(record.targetName, previousFailure);
            if (occupied != null) {
                return occupied;
            }
        }
        return decideVersion(record, previous, previousFailure, explicitInstall);
    }

    private StageResult refuseOccupiedInstallTarget(String target, String previousFailure) {
        // The generated basename is safe to probe, including a directory entry or link of that name.
        if (target != null && exists(new File(transactions.modulesFolder, target))) {
            return StageResult.failed(previousFailure, UpmKeys.INSTALL_REFUSED_TARGET_EXISTS, target);
        }
        return null;
    }

    private static StageResult cancelled(String previousFailure) {
        return StageResult.failed(previousFailure, UpmKeys.REASON_CANCELLED_WHILE_DOWNLOADING);
    }

    private StageResult decideVersion(Record record, Record previous, String previousFailure, boolean explicitInstall) {
        if (record.newVersion == null) {
            return null;
        }
        if (explicitInstall && record.newVersion.equals(record.oldVersion)) {
            if (previous == null) {
                return resultFor(StageResult.Outcome.ALREADY_CURRENT, record, null, previousFailure);
            }
            String error = pending.cancelPending(previous);
            if (error != null) {
                return cleanupRefusal(previous, error);
            }
            return resultFor(Record.REMOVE.equals(previous.type) ? StageResult.Outcome.CANCELLED_UNINSTALL_SAME
                    : StageResult.Outcome.CANCELLED_UPDATE, record, previous, previousFailure);
        }
        if (previous != null && record.newVersion.equals(previous.newVersion)) {
            return resultFor(StageResult.Outcome.ALREADY_STAGED, previous, null, previousFailure);
        }
        return null;
    }

    private static StageResult resultFor(StageResult.Outcome outcome, Record record, Record previous, String failure) {
        return StageResult.of(outcome, displayName(record), record.oldVersion, record.newVersion, failure)
                .withPreviousVersion(previous == null ? null : previous.newVersion);
    }

    private StageResult cleanupRefusal(Record previous, String error) {
        return Record.NEEDS_OPERATOR.equals(previous.state)
                ? StageResult.failed(null, UpmKeys.REASON_NEEDS_OPERATOR, failureText(previous),
                        journal.recordFileOf(previous).getAbsolutePath()).withModule(displayName(previous))
                : StageResult.failed(failureText(previous), UpmKeys.REASON_PREVIOUS_UNRESTORED, error);
    }

    private void publishDownload(Record record, Record previous, File source) throws IOException {
        startup.checkReplacement(previous);
        File destination;
        try {
            journal.refuseLinkedFolders(record);
            record.stagedName = record.targetName;
            destination = journal.stagedOf(record);
            if (exists(destination)) {
                // Even when two version strings sanitise to the same basename, never overwrite the
                // previous record's bytes before replacing the journal that references them.
                record.stagedName = "download-" + java.util.UUID.randomUUID() + ".jar";
                destination = journal.stagedOf(record);
            }
        } catch (RecordRefused refusal) {
            throw new IOException(refusal.getMessage(), refusal);
        }
        Files.createDirectories(destination.getParentFile().toPath());
        Files.move(source.toPath(), destination.toPath(), StandardCopyOption.ATOMIC_MOVE);
        try {
            journal.publish(record, previous);
        } catch (IOException failure) {
            deleteQuietly(destination);
            if (previous == null || !idOf(previous).equals(idOf(record))) {
                deleteTree(journal.workFolder(record));
            }
            throw failure;
        }
        if (previous != null && idOf(previous).equals(idOf(record))) {
            try {
                deleteQuietly(journal.stagedOf(previous));
            } catch (RecordRefused refusal) {
                LOGGER.log(Level.WARNING, "Could not clean the earlier staged JAR", refusal);
            }
        }
    }

    /** The loaded module to update and the JAR in the modules folder it was loaded from. */
    private Reservation locate(String key, String identifyString, List<UltiToolsPlugin> loaded,
                               Function<UltiToolsPlugin, File> codeSource, String previousFailure) {
        UltiToolsPlugin module = null;
        for (UltiToolsPlugin plugin : loaded) {
            if (key.equals(normalize(plugin.getIdentifyString()))) {
                module = plugin;
                break;
            }
        }
        if (module == null) {
            return Reservation.refused(StageResult.failed(previousFailure, UpmKeys.REASON_NOT_LOADED, identifyString));
        }
        File oldJar = codeSource.apply(module);
        if (oldJar == null || !isDirectChild(transactions.modulesFolder, oldJar) || !isJarName(oldJar.getName())) {
            return Reservation.refused(StageResult.failed(previousFailure, UpmKeys.REASON_NOT_IN_MODULES_FOLDER,
                    oldJar == null ? "?" : oldJar.getAbsolutePath(), transactions.modulesFolder.getAbsolutePath()));
        }
        StageResult sharedOrAmbiguous = refuseSharedOrAmbiguous(module, oldJar, key, identifyString, loaded, codeSource,
                previousFailure);
        if (sharedOrAmbiguous != null) {
            return Reservation.refused(sharedOrAmbiguous);
        }
        String oldSha256 = sha256Of(oldJar);
        if (oldSha256 == null) {
            return Reservation.refused(StageResult.failed(previousFailure, UpmKeys.REASON_OLD_JAR_UNREADABLE,
                    oldJar.getAbsolutePath()));
        }
        return new Reservation(module, oldJar, oldSha256, previousFailure, null);
    }

    /**
     * The refusal when the JAR to replace is not the selected module's alone, or {@code null}: another
     * loaded module came from the same JAR, or another loaded module in another JAR declares the same
     * identify-string. {@code /upm update} names a module only by its identify-string, so in the second
     * case which module was meant cannot be told apart, and updating the first match could replace --
     * and commit -- the other module's JAR while reporting the requested one staged (Codex, #561).
     * The same-JAR check runs first, so the second only ever sees modules from other JARs.
     */
    private static StageResult refuseSharedOrAmbiguous(UltiToolsPlugin module, File oldJar, String key,
                                                       String identifyString, List<UltiToolsPlugin> loaded,
                                                       Function<UltiToolsPlugin, File> codeSource,
                                                       String previousFailure) {
        String sharedWith = sharedWith(module, oldJar, loaded, codeSource);
        if (sharedWith != null) {
            return StageResult.failed(previousFailure, UpmKeys.REASON_SHARED_JAR, oldJar.getAbsolutePath(), sharedWith);
        }
        List<String> declarers = new ArrayList<>();
        for (UltiToolsPlugin plugin : loaded) {
            if (key.equals(normalize(plugin.getIdentifyString()))) {
                declarers.add(plugin.getPluginName());
            }
        }
        return declarers.size() > 1 ? StageResult.failed(previousFailure, UpmKeys.REASON_AMBIGUOUS_IDENTIFY_STRING,
                identifyString, String.join(", ", declarers)) : null;
    }

    /**
     * The other loaded modules that came from the same JAR, or {@code null} when there are none.
     * Two module classes can be packaged in one archive; replacing it would replace them too, so
     * such an update is refused, as the uninstall refuses to delete a JAR another module uses.
     *
     * <p>Only the selected instance itself is exempt (reference identity). Every other instance is
     * compared by where it was loaded from, whatever its identify-string: that string is read from
     * the archive's {@code plugin.yml}, so all module classes of one JAR report the same one (round-8
     * review).
     */
    private static String sharedWith(UltiToolsPlugin module, File oldJar, List<UltiToolsPlugin> loaded,
                                     Function<UltiToolsPlugin, File> codeSource) {
        String jarPath = canonicalPath(oldJar);
        List<String> others = new ArrayList<>();
        for (UltiToolsPlugin plugin : loaded) {
            if (plugin == module) {
                continue;
            }
            File source = codeSource.apply(plugin);
            if (source != null && jarPath.equals(canonicalPath(source))) {
                others.add(plugin.getPluginName());
            }
        }
        return others.isEmpty() ? null : String.join(", ", others);
    }

    /** The loaded module and its JAR, or the reason it cannot be staged. */
    private record Reservation(UltiToolsPlugin module, File oldJar, String oldSha256, String previousFailure,
                               StageResult refusal) {
        static Reservation refused(StageResult result) {
            return new Reservation(null, null, null, null, result);
        }
    }

    /**
     * The refusals decided once the new JAR's file name is known, before anything is downloaded or
     * written: no download offered, or another copy of the module that would load instead of the new
     * JAR at the next start (maintainer follow-up 19).
     *
     * @return the refusal, or {@code null} to download
     */
    private StageResult refuseBeforeDownload(String identifyString, String link, String targetName,
                                             Reservation reservation, Function<UltiToolsPlugin, String> mainClassOf) {
        if (link == null || targetName == null) {
            return StageResult.failed(reservation.previousFailure, UpmKeys.REASON_NO_DOWNLOAD, identifyString);
        }
        List<String> copies = copiesLoadingFirst(reservation.oldJar, targetName, mainClassOf(reservation, mainClassOf));
        return copies.isEmpty() ? null : StageResult.failed(reservation.previousFailure,
                UpmKeys.REASON_OTHER_COPY_LOADS_FIRST, targetName, String.join(", ", copies));
    }

    /**
     * The module's main class: as the module loader recorded it, else as the old JAR's own
     * {@code plugin.yml} declares it -- the same entry the loader reads. {@code null} when neither
     * says.
     */
    private static String mainClassOf(Reservation reservation, Function<UltiToolsPlugin, String> recorded) {
        String mainClass = recorded == null ? null : recorded.apply(reservation.module);
        return mainClass != null ? mainClass : PluginYmlReader.readFromJarFile(reservation.oldJar).getMain();
    }

    /**
     * The other JARs in the modules folder that would supply {@code mainClass} ahead of a new JAR
     * named {@code targetName}: those the start-up would put on the module class path, whose
     * {@code plugin.yml} declares it now and whose file name sorts before {@code targetName} in the
     * order the module loader reads the folder (#476; {@link #loadsAhead}). The
     * old JAR is not one: the update moves it away. Judged by what each file declares now, not by
     * the start-up index alone, which goes stale when a copy is removed or replaced. Reads only
     * {@code plugin.yml}.
     *
     * @return their file names in file-name order; empty when there is none, when the main class is
     *         unknown, or when the folder cannot be listed (the observation still backs the update)
     */
    private List<String> copiesLoadingFirst(File oldJar, String targetName, String mainClass) {
        List<String> copies = new ArrayList<>();
        File[] jars = mainClass == null ? null : moduleJars(transactions.modulesFolder);
        if (jars == null) {
            return copies;
        }
        String oldPath = canonicalPath(oldJar);
        for (File jar : jars) {
            if (jar.getName().compareTo(targetName) >= 0) {
                break;
            }
            if (loadsAhead(jar, oldPath, mainClass)) {
                copies.add(jar.getName());
            }
        }
        return copies;
    }

    /**
     * Whether {@code jar}, sorting before the new JAR, would supply {@code mainClass} at the next start:
     * it is not the old JAR, it passes the check the start-up applies before putting a JAR on the
     * module class path ({@link SecurityPolicy#isValidModuleJar}, as {@code ModuleClassPath#collectModuleJarUrls}
     * and {@code PluginManager#loadPluginMainClass} do; a JAR failing it is never loaded -- Codex round
     * 17), its API declaration meets the shared minimum, and its {@code plugin.yml} declares the class.
     */
    private static boolean loadsAhead(File jar, String oldPath, String mainClass) {
        if (oldPath.equals(canonicalPath(jar)) || !SecurityPolicy.isValidModuleJar(jar)) {
            return false;
        }
        PluginYmlReader.PluginYmlInfo metadata = PluginYmlReader.readFromJarFile(jar);
        return mainClass.equals(metadata.getMain())
                && ModuleApiLevels.isLoadable(ModuleApiLevels.parse(metadata.getApiVersion()));
    }

    /**
     * Checks the downloaded JAR -- the size/entry guard, its identity, that it declares the version
     * the catalogue offered, and that its {@code api-version} is one this framework installs
     * ({@link ModuleApiLevels}; plan 18-40) -- and on success records its version and SHA-256.
     *
     * @return the refusal, with the staging discarded, or {@code null} when the JAR is accepted
     */
    private static StageResult verifyStaged(Record record, File work, File staged, String latest,
                                            String previousFailure) {
        String targetName = staged.getName();
        if (!staged.isFile() || !SecurityPolicy.isValidModuleJar(staged)) {
            discardStaging(work);
            return StageResult.failed(previousFailure, UpmKeys.REASON_INVALID_JAR, targetName);
        }
        String stagedVersion;
        String stagedHash;
        try {
            stagedVersion = declaredVersion(staged, record.key);
            stagedHash = readSha256(staged);
        } catch (IOException readError) {
            discardStaging(work);
            return StageResult.failed(previousFailure, UpmKeys.REASON_STAGED_UNREADABLE, targetName, describe(readError));
        }
        if (stagedVersion == null) {
            discardStaging(work);
            return StageResult.failed(previousFailure, UpmKeys.REASON_WRONG_IDENTITY, targetName, record.key);
        }
        StageResult wrongVersion = refuseOtherVersion(work, targetName, stagedVersion, latest, previousFailure);
        if (wrongVersion != null) {
            return wrongVersion;
        }
        StageResult wrongLevel = refuseOtherApiLevel(work, staged, previousFailure);
        if (wrongLevel != null) {
            return wrongLevel;
        }
        record.newVersion = stagedVersion;
        record.stagedSha256 = stagedHash;
        return null;
    }

    /**
     * A download must be the version the catalogue offered: a stale or misconfigured endpoint can
     * serve a valid JAR of the same module declaring another version, which would otherwise be
     * recorded -- and committed -- under the offered version's file name (round-6 review).
     *
     * @return the refusal, with the staging discarded, or {@code null} when the versions agree
     */
    private static StageResult refuseOtherVersion(File work, String targetName, String stagedVersion, String latest,
                                                  String previousFailure) {
        if (stagedVersion.trim().equals(latest.trim())) {
            return null;
        }
        discardStaging(work);
        return StageResult.failed(previousFailure, UpmKeys.REASON_WRONG_VERSION, targetName, stagedVersion.trim(),
                latest.trim());
    }

    /**
     * A download must declare an {@code api-version} this framework installs: from
     * {@link ModuleApiLevels#MIN_INSTALLABLE_API_LEVEL} to its own level. A catalogue that does not
     * filter by level, or a version recorded wrongly, can otherwise stage a module that cannot load
     * here -- one built before 6.3.0 overrides the now-final {@code unregisterSelf()} -- and every
     * start would roll it back (plan 18-40).
     *
     * @return the refusal, with the staging discarded, or {@code null} when the level is accepted
     */
    private static StageResult refuseOtherApiLevel(File work, File staged, String previousFailure) {
        int level = ModuleApiLevels.frameworkLevel();
        int floor = ModuleApiLevels.MIN_INSTALLABLE_API_LEVEL;
        String declared = PluginYmlReader.readFromStagedJar(staged).getApiVersion();
        if (declared == null || declared.trim().isEmpty()) {
            discardStaging(work);
            return StageResult.failed(previousFailure, UpmKeys.REASON_NO_API_LEVEL, staged.getName(), level, floor, level);
        }
        Integer moduleLevel = ModuleApiLevels.parse(declared);
        if (moduleLevel != null && ModuleApiLevels.isInstallable(moduleLevel, floor, level)) {
            return null;
        }
        discardStaging(work);
        return StageResult.failed(previousFailure, UpmKeys.REASON_INCOMPATIBLE_API_LEVEL, staged.getName(), declared.trim(),
                level, floor, level);
    }

    /**
     * Downloads the new JAR into a fresh staged folder.
     *
     * @return {@code null} when it was downloaded, otherwise the failure, described; the staged
     *         folder is then discarded
     */
    @SuppressWarnings("PMD.AvoidCatchingGenericException") // a download failure of any kind is reported
    private static String fetch(Downloader downloader, String link, String targetName, File work,
                                File stagedFolder) {
        discardStaging(work);
        try {
            Files.createDirectories(stagedFolder.toPath());
            downloader.download(link, targetName, stagedFolder);
            return null;
        } catch (IOException | RuntimeException e) {
            discardStaging(work);
            return describe(e);
        }
    }

    /**
     * The version a staged JAR's {@code plugin.yml} declares, when it declares the expected
     * identify-string and a version -- identity and version only, read the same way
     * {@code UltiToolsPlugin} reads them, and nothing about whether its classes would load.
     */
    private static String declaredVersion(File jar, String key) throws IOException {
        try (java.util.jar.JarFile jarFile = new java.util.jar.JarFile(jar)) {
            java.util.jar.JarEntry entry = jarFile.getJarEntry("plugin.yml");
            if (entry == null) {
                return null;
            }
            try (InputStream in = jarFile.getInputStream(entry);
                 BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
                YamlConfiguration yml = new YamlConfiguration();
                yml.load(reader);
                String version = yml.getString("version");
                if (!key.equals(normalize(yml.getString("identify-string")))
                        || version == null || version.trim().isEmpty()) {
                    return null;
                }
                return version;
            }
        } catch (InvalidConfigurationException e) {
            LOGGER.log(Level.FINE, "Could not parse plugin.yml of " + jar, e);
            return null;
        } catch (SecurityException e) {
            throw new IOException(jar.getName() + ": plugin.yml access denied", e);
        }
    }
}
