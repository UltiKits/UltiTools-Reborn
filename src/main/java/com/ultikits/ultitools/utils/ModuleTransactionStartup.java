package com.ultikits.ultitools.utils;

import static com.ultikits.ultitools.text.Arg.string;
import static com.ultikits.ultitools.utils.ModuleFileTransactions.LOGGER;
import static com.ultikits.ultitools.utils.ModuleFileTransactions.MISSING;
import static com.ultikits.ultitools.utils.ModuleFileTransactions.normalize;
import static com.ultikits.ultitools.utils.ModuleFileTransactions.text;
import static com.ultikits.ultitools.utils.ModulePendingTransactions.displayName;
import static com.ultikits.ultitools.utils.ModulePendingTransactions.failureText;
import static com.ultikits.ultitools.utils.ModuleTransactionJournal.BACKUP_FOLDER;
import static com.ultikits.ultitools.utils.ModuleTransactionJournal.STAGED_FOLDER;
import static com.ultikits.ultitools.utils.ModuleTransactionJournal.canonicalPath;
import static com.ultikits.ultitools.utils.ModuleTransactionJournal.confined;
import static com.ultikits.ultitools.utils.ModuleTransactionJournal.deleteQuietly;
import static com.ultikits.ultitools.utils.ModuleTransactionJournal.deleteTree;
import static com.ultikits.ultitools.utils.ModuleTransactionJournal.describe;
import static com.ultikits.ultitools.utils.ModuleTransactionJournal.exists;
import static com.ultikits.ultitools.utils.ModuleTransactionJournal.idOf;
import static com.ultikits.ultitools.utils.ModuleTransactionJournal.readSha256;
import static com.ultikits.ultitools.utils.ModuleTransactionJournal.sha256Of;
import static com.ultikits.ultitools.utils.ModuleTransactionJournal.stripSuffix;
import static com.ultikits.ultitools.utils.ModuleTransactionJournal.supersededIds;

import java.io.File;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;
import java.util.logging.Level;
import java.util.stream.Collectors;

import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.text.MessageKey;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.text.internal.CatalogueLoader;
import com.ultikits.ultitools.text.internal.ConfiguredLocaleResolver;
import com.ultikits.ultitools.text.internal.MessageRenderer;
import com.ultikits.ultitools.utils.ModuleFileTransactions.CrashPoints;
import com.ultikits.ultitools.utils.ModuleFileTransactions.FailureMessage;
import com.ultikits.ultitools.utils.ModuleFileTransactions.HeldFile;
import com.ultikits.ultitools.utils.ModuleFileTransactions.NeedsOperator;
import com.ultikits.ultitools.utils.ModuleFileTransactions.Record;
import com.ultikits.ultitools.utils.ModuleFileTransactions.RecordRefused;
import com.ultikits.ultitools.utils.ModuleFileTransactions.Removal;
import com.ultikits.ultitools.utils.ModuleFileTransactions.Report;
import com.ultikits.ultitools.utils.ModuleFileTransactions.StartOutcome;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.jetbrains.annotations.Nullable;

final class ModuleTransactionStartup {

    private final ModuleFileTransactions transactions;

    private final ModuleTransactionJournal journal;

    ModuleTransactionStartup(ModuleFileTransactions transactions) {
        this.transactions = transactions;
        journal = new ModuleTransactionJournal(transactions);
    }

    /** Which start-up step a rollback is finished from; it decides what the log line says. */
    private enum RollbackPhase {
        /** After the modules loaded and the module was not among them; the old version loads next start. */
        AFTER_LOAD,
        /** Before loading, for a change the previous start applied but never decided. */
        UNCONFIRMED,
        /** Before loading, after the journal could not record an install that just moved. */
        INSTALL_NOT_RECORDED,
        /** Before loading, finishing a rollback an earlier start decided but could not complete. */
        RESUMED
    }

    void checkReplacement(Record previous) throws IOException {
        if (previous == null) {
            return;
        }
        journal.purgeSuperseded(previous);
        try {
            checkPendingFiles(previous);
        } catch (RecordRefused refusal) {
            throw new IOException(refusal.getMessage(), refusal);
        }
    }

    void checkPendingFiles(Record record) throws RecordRefused {
        journal.refuseLinkedFolders(record);
        if (Record.INSTALL.equals(record.type)) {
            requireRecorded(record, may(journal.stagedOf(record), record.stagedSha256));
        } else if (Record.UPDATE.equals(record.type)) {
            requireRecorded(record, may(journal.backupOf(record)), may(journal.stagedOf(record), record.stagedSha256));
        }
    }

    /**
     * Carries out every recorded transaction that has to happen before the module class loader is
     * built. Called once per start, before any module JAR is opened. Never throws for a problem
     * with one transaction; every problem becomes a report line and the next record is processed.
     */
    void applyBeforeLoad() {
        List<String> ids = new ArrayList<>();
        List<Record> removals = new ArrayList<>();
        List<Record> updates = new ArrayList<>();
        List<File> recordFiles;
        try {
            // Listed first, and guarded: every other listing of this folder runs only once this one
            // has succeeded, so a folder that cannot be listed is reported here and never ends the start.
            recordFiles = journal.recordFiles();
        } catch (IOException e) {
            // Nothing is carried out and nothing is deleted: the records stay for a start that can read them.
            transactions.report(Level.SEVERE, UpmKeys.START_RECORDS_UNLISTABLE,
                    string("folder", String.valueOf(transactions.transactionsFolder.getAbsolutePath())),
                    string("error", String.valueOf(describe(e))));
            return;
        }
        journal.deleteTemporaryRecords();
        for (File recordFile : recordFiles) {
            Record record = journal.readRecordOrReport(recordFile);
            if (record == null) {
                ids.add(stripSuffix(recordFile.getName()));
                continue;
            }
            ids.add(idOf(record));
            (Record.REMOVE.equals(record.type) ? removals : updates).add(record);
        }
        // Deletions an uninstall recorded run first, by rule and not by how record names sort: an
        // update whose old JAR an uninstall removed, or still has to remove, must see that before
        // it moves anything.
        transactions.pendingRemovals.clear();
        var candidates = new ArrayList<>(removals);
        candidates.addAll(updates);
        var superseded = supersededIds(candidates);
        for (Record record : removals) {
            if (!superseded.contains(idOf(record))) {
                applyGuarded(record);
            }
        }
        for (Record record : updates) {
            if (!superseded.contains(idOf(record))) {
                applyGuarded(record);
            }
        }
        journal.sweepOrphanWorkFolders(ids);
    }

    /**
     * Carries out one record. The transaction is the boundary: an unchecked exception from any file
     * operation in it -- a {@link SecurityException}, or anything else unexpected -- fails that
     * transaction and never the start (round-4 review; orchestrator decision 2026-09-30).
     */
    @SuppressWarnings("PMD.AvoidCatchingGenericException") // the boundary of one transaction, by design
    private void applyGuarded(Record record) {
        String entryState = record.state;
        try {
            journal.purgeSuperseded(record);
            applyRecord(record);
        } catch (NeedsOperator held) {
            // Already recorded and reported by requireRecorded.
            transactions.appliedThisStart.remove(record);
        } catch (IOException | RecordRefused refused) {
            transactions.outcome(record, StartOutcome.Result.NOT_APPLIED);
            transactions.report(Level.WARNING, UpmKeys.START_RECORD_REFUSED,
                    string("file", String.valueOf(journal.recordFileOf(record).getAbsolutePath())),
                    string("reason", String.valueOf(refused.getMessage())));
        } catch (RuntimeException unexpected) {
            failUnexpectedly(record, entryState, unexpected);
        }
    }

    /**
     * An unchecked exception ended one transaction. An update being applied goes through the same
     * failure path as every other apply failure ({@link #failApply}): whatever step already
     * happened is undone, the record is {@code FAILED}, and one SEVERE line names the transaction
     * and the exception.
     *
     * <p>A record already past its apply ({@code APPLIED}, {@code COMMITTING}, {@code ROLLING_BACK}),
     * a {@code FAILED} one, or a removal is not re-marked: its state already says what is left,
     * every step is idempotent, and the next start finishes it, as after a crash at that point.
     * Marking a decided update {@code FAILED} instead would put the old JAR back beside a committed
     * new one. It is reported with one SEVERE line.
     */
    @SuppressWarnings("PMD.AvoidCatchingGenericException") // the failure handling itself must not end the start
    private void failUnexpectedly(Record record, String entryState, RuntimeException error) {
        transactions.appliedThisStart.remove(record);
        if (Record.UPDATE.equals(record.type) && Record.PENDING.equals(entryState)) {
            try {
                failApply(record, journal.recordFileOf(record), error);
                return;
            } catch (NeedsOperator held) {
                return;
            } catch (RecordRefused | RuntimeException again) {
                error.addSuppressed(again);
            }
        }
        transactions.outcome(record, StartOutcome.Result.NOT_APPLIED);
        transactions.report(Level.SEVERE, UpmKeys.START_RECORD_TRANSACTION_ERROR,
                string("file", String.valueOf(journal.recordFileOf(record).getAbsolutePath())),
                string("error", String.valueOf(describe(error))));
    }

    private void applyRecord(Record record) throws RecordRefused {
        if (Record.NEEDS_OPERATOR.equals(record.state)) {
            transactions.outcome(record, StartOutcome.Result.NEEDS_OPERATOR);
            transactions.report(Level.SEVERE, UpmKeys.START_UPDATE_NEEDS_OPERATOR,
                    string("module", String.valueOf(displayName(record))),
                    string("failure", startupHoldDiagnostic(record)),
                    string("file", String.valueOf(journal.recordFileOf(record).getAbsolutePath())));
            return;
        }
        if (Record.REMOVE.equals(record.type)) {
            applyRemoval(record);
            return;
        }
        if (!Record.UPDATE.equals(record.type) && !Record.INSTALL.equals(record.type)) {
            throw new RecordRefused("unknown record type " + record.type);
        }
        journal.refuseLinkedFolders(record);
        switch (record.state) {
            case Record.PENDING:
                if (Record.INSTALL.equals(record.type)) {
                    applyInstall(record);
                } else {
                    applyUpdate(record);
                }
                break;
            case Record.APPLIED:
                // The previous start swapped the files and ended before it observed anything.
                // Nothing was observed, so nothing may be committed: restore before loading.
                record.state = Record.ROLLING_BACK;
                journal.persist(record);
                finishRollback(record, RollbackPhase.UNCONFIRMED);
                break;
            case Record.COMMITTING:
                finishCommit(record);
                break;
            case Record.ROLLING_BACK:
                finishRollback(record, RollbackPhase.RESUMED);
                break;
            case Record.FAILED:
                // A failed install with its JAR still staged never moved a file into modules/.
                // Keep the failure visible until the next request, without reporting it at every start.
                if (!Record.INSTALL.equals(record.type) || !present(journal.stagedOf(record))) {
                    restoreAfterFailure(record);
                    transactions.outcome(record, StartOutcome.Result.NOT_APPLIED);
                }
                break;
            default:
                throw new RecordRefused("unknown state " + record.state);
        }
    }

    /**
     * Decides every update applied at this start from what loaded: committed when the module is
     * loaded from the new JAR at the new version, rolled back otherwise.
     *
     * @param loaded     the modules that loaded at this start; empty when loading failed
     * @param codeSource which JAR a loaded module came from
     */
    @SuppressWarnings("PMD.AvoidCatchingGenericException") // one transaction never ends the start
    void observeAfterLoad(List<UltiToolsPlugin> loaded, Function<UltiToolsPlugin, File> codeSource) {
        List<Record> decided = new ArrayList<>(transactions.appliedThisStart);
        transactions.appliedThisStart.clear();
        for (Record record : decided) {
            try {
                File target = confined(transactions.modulesFolder, record.targetName);
                if (isLoadedFrom(record, target, loaded, codeSource)) {
                    record.state = Record.COMMITTING;
                    if (!journal.persist(record)) {
                        // The kept old JAR may be deleted only once the decision is on disk. The
                        // record still says APPLIED, so the next start restores the old version as
                        // unconfirmed -- deleting the old JAR now would leave it nothing to restore.
                        transactions.outcome(record, StartOutcome.Result.NOT_APPLIED);
                        continue;
                    }
                    transactions.crashPoints.reached(CrashPoints.AFTER_DECISION_RECORDED);
                    finishCommit(record);
                } else {
                    record.state = Record.ROLLING_BACK;
                    if (journal.persist(record)) {
                        transactions.crashPoints.reached(CrashPoints.AFTER_DECISION_RECORDED);
                    }
                    finishRollback(record, RollbackPhase.AFTER_LOAD);
                }
            } catch (NeedsOperator held) {
                // Already recorded and reported by requireRecorded.
                continue;
            } catch (RecordRefused refused) {
                transactions.outcome(record, StartOutcome.Result.NOT_APPLIED);
                transactions.report(Level.WARNING, UpmKeys.START_RECORD_REFUSED,
                        string("file", String.valueOf(journal.recordFileOf(record).getAbsolutePath())),
                        string("reason", String.valueOf(refused.getMessage())));
            } catch (RuntimeException unexpected) {
                // One transaction's problem never ends the start, and never hides a load failure.
                transactions.outcome(record, StartOutcome.Result.NOT_APPLIED);
                transactions.report(Level.WARNING, UpmKeys.START_RECORD_REFUSED,
                        string("file", String.valueOf(journal.recordFileOf(record).getAbsolutePath())),
                        string("reason", String.valueOf(describe(unexpected))));
            }
        }
    }

    private void applyInstall(Record record) throws RecordRefused {
        File staged = journal.stagedOf(record);
        File target = confined(transactions.modulesFolder, record.targetName);
        if (present(staged) && present(target)) {
            record.state = Record.FAILED;
            rememberFailure(record, UpmKeys.PENDING_FAILURE_TARGET_EXISTS, target.getName());
            journal.persist(record);
            transactions.outcome(record, StartOutcome.Result.NOT_APPLIED);
            reportInstall(Level.SEVERE, UpmKeys.START_INSTALL_TARGET_EXISTS, record,
                    string("file", target.getName()), string("folder", transactions.modulesFolder.getAbsolutePath()));
            return;
        }
        try {
            if (present(staged) && isStagedJar(staged, record)) {
                Files.createDirectories(transactions.modulesFolder.toPath());
                transactions.ops.move(staged.toPath(), target.toPath());
                transactions.crashPoints.reached(CrashPoints.AFTER_INSTALL_MOVED);
            } else if (present(staged) || !isStagedJar(target, record)) {
                throw new IOException("the checked staged JAR is missing or its SHA-256 has changed");
            }
        } catch (IOException | SecurityException failure) {
            failInstall(record, failure);
            return;
        }
        record.state = Record.APPLIED;
        if (!journal.persist(record)) {
            finishInstallRollback(record, RollbackPhase.INSTALL_NOT_RECORDED);
            return;
        }
        transactions.crashPoints.reached(CrashPoints.AFTER_INSTALL_APPLIED_RECORDED);
        transactions.appliedThisStart.add(record);
    }

    private void failInstall(Record record, Throwable failure) {
        record.state = Record.FAILED;
        boolean crossFileSystem = isAcrossFileSystems(failure);
        rememberFailure(record, crossFileSystem ? UpmKeys.PENDING_FAILURE_CROSS_FILE_SYSTEM
                : UpmKeys.PENDING_FAILURE_INSTALL_FAILED,
                record.targetName);
        journal.persist(record);
        transactions.outcome(record, StartOutcome.Result.NOT_APPLIED);
        if (crossFileSystem) {
            reportInstall(Level.SEVERE, UpmKeys.START_INSTALL_CROSS_FILE_SYSTEM, record,
                    string("folder", transactions.modulesFolder.getAbsolutePath()), string("work", transactions.transactionsFolder.getAbsolutePath()));
        } else {
            reportInstall(Level.SEVERE, UpmKeys.START_INSTALL_FAILED, record, string("error", describe(failure)));
        }
    }

    private void reportInstall(Level level, MessageKey key, Record record, Arg... details) {
        Arg[] args = Arrays.copyOf(details, details.length + 2);
        args[details.length] = string("module", displayName(record));
        args[details.length + 1] = string("version", record.newVersion);
        transactions.report(level, key, args);
    }

    private void finishInstallRollback(Record record, RollbackPhase phase) throws RecordRefused {
        File target = confined(transactions.modulesFolder, record.targetName);
        requireRecorded(record, may(target, record.stagedSha256), may(journal.stagedOf(record), record.stagedSha256));
        String error = returnStagedJar(record);
        if (error == null && (!deleteTree(journal.workFolder(record)) || !deleteQuietly(journal.recordFileOf(record)))) {
            error = "could not clean the transaction folder or record";
        }
        if (error != null) {
            transactions.outcome(record, StartOutcome.Result.NOT_APPLIED);
            reportInstall(Level.SEVERE, UpmKeys.START_INSTALL_ROLLBACK_DEFERRED, record, string("error", error));
            return;
        }
        transactions.outcome(record, StartOutcome.Result.ROLLED_BACK);
        MessageKey message = switch (phase) {
            case UNCONFIRMED -> UpmKeys.START_INSTALL_UNCONFIRMED;
            case INSTALL_NOT_RECORDED -> UpmKeys.START_INSTALL_NOT_RECORDED;
            case AFTER_LOAD, RESUMED -> UpmKeys.START_INSTALL_ROLLED_BACK;
        };
        reportInstall(Level.WARNING, message, record);
    }

    @SuppressWarnings("PMD.AvoidCatchingGenericException") // a refusal of any kind fails the apply, never the start
    private void applyUpdate(Record record) throws RecordRefused {
        File work = journal.workFolder(record);
        File old = confined(transactions.modulesFolder, record.oldName);
        File target = confined(transactions.modulesFolder, record.targetName);
        File backup = confined(new File(work, BACKUP_FOLDER), record.oldName);
        File staged = confined(new File(work, STAGED_FOLDER), record.stagedName);

        if (!present(staged)) {
            resumeWithoutStagedJar(record, target, staged);
            return;
        }
        // The swap moves the old JAR aside and the staged JAR in: each file it touches must be the
        // recorded one, and the places it moves them to must be free (foreign-file rule).
        requireRecorded(record, may(old, record.oldSha256), may(backup, record.oldSha256),
                must(staged, record.stagedSha256), may(target));
        if (stoppedBeforeMoving(record, work, old, target, backup, staged)) {
            return;
        }
        if (!present(backup)) {
            try {
                Files.createDirectories(backup.getParentFile().toPath());
                transactions.ops.move(old.toPath(), backup.toPath());
            } catch (IOException | RuntimeException e) {
                failApply(record, old, e);
                return;
            }
            transactions.crashPoints.reached(CrashPoints.AFTER_OLD_MOVED);
        }
        try {
            transactions.ops.move(staged.toPath(), target.toPath());
        } catch (IOException | RuntimeException e) {
            failApply(record, target, e);
            return;
        }
        transactions.crashPoints.reached(CrashPoints.AFTER_NEW_MOVED);
        markApplied(record);
    }

    /**
     * The checks an apply makes before it moves anything; each that fails ends the transaction.
     *
     * @return whether the transaction was ended (failed or abandoned)
     */
    private boolean stoppedBeforeMoving(Record record, File work, File old, File target, File backup, File staged)
            throws RecordRefused {
        // The staged JAR must still be the file that was downloaded, checked before anything in the
        // modules folder is touched -- on a first attempt and on one resumed after the old JAR moved.
        String actual = sha256Of(staged);
        if (!record.stagedSha256.equals(actual)) {
            failStagedIdentity(record, staged, actual == null ? MISSING : actual);
            return true;
        }
        if (abandonedBeforeApply(record, work, old, backup)) {
            return true;
        }
        boolean oldStillAtTarget = record.targetName.equals(record.oldName) && !present(backup);
        if (present(target) && !oldStillAtTarget) {
            failApply(record, target, new FileAlreadyExistsException(target.getAbsolutePath(), null,
                    "a file already has the new JAR's name; it is never replaced"));
            return true;
        }
        return false;
    }

    /**
     * The staged JAR is not in its folder: either the new JAR was moved in and the start ended
     * before {@code APPLIED} was recorded, or the staged JAR is gone. Its content decides which --
     * never its name.
     */
    private void resumeWithoutStagedJar(Record record, File target, File staged) throws RecordRefused {
        if (isStagedJar(target, record)) {
            markApplied(record);
        } else {
            failStagedIdentity(record, staged, MISSING);
        }
    }

    /**
     * The staged JAR is not the file recorded at staging (changed, or gone): the apply fails through
     * {@link #failApply}, so a kept old JAR goes back and the record is {@code FAILED}; the line
     * names the staged path and both hashes. Nothing is downloaded again.
     */
    private void failStagedIdentity(Record record, File staged, String actual) throws RecordRefused {
        String detail = "the staged JAR is not the one recorded at staging: expected SHA-256 "
                + record.stagedSha256 + ", actual " + actual;
        Throwable error = MISSING.equals(actual)
                ? new NoSuchFileException(staged.getAbsolutePath(), null, detail)
                : new IOException(detail);
        failApply(record, staged, error,
                new Report(Level.SEVERE, UpmKeys.START_UPDATE_STAGED_JAR_MISMATCH,
                        string("module", String.valueOf(record.moduleName)),
                        string("file", String.valueOf(staged.getAbsolutePath())),
                        string("expected", String.valueOf(record.stagedSha256)),
                        string("actual", String.valueOf(actual))));
    }

    /**
     * Abandons the transaction, before anything is moved, when the old JAR is no longer the one
     * staged against. Only while the old JAR is still in the modules folder: once it is kept aside,
     * the kept copy is the one that was checked.
     *
     * <ul>
     *   <li>The module's JAR left the modules folder after the update was staged -- an uninstall,
     *       whatever name it was given, or a hand removal -- or an uninstall recorded it for a
     *       deletion that has not happened yet. Installing the update now would bring back a module
     *       the operator removed.</li>
     *   <li>A different file now has the old JAR's name -- an install of the current version, a
     *       hand-made hotfix. Moving it aside would make the commit delete it; its content is
     *       compared with the SHA-256 recorded at staging, so the same bytes put back still count.</li>
     * </ul>
     *
     * @return whether the transaction was abandoned
     */
    private boolean abandonedBeforeApply(Record record, File work, File old, File backup) {
        if (exists(backup)) {
            return false;
        }
        // A different file under the old JAR's name never reaches this point: the swap's guard holds
        // the transaction for the operator instead (foreign-file rule).
        if (exists(old) && !transactions.pendingRemovals.contains(record.oldName)) {
            return false;
        }
        deleteTree(work);
        deleteQuietly(journal.recordFileOf(record));
        transactions.outcome(record, StartOutcome.Result.NOT_APPLIED);
        transactions.report(Level.WARNING, UpmKeys.START_UPDATE_ABANDONED, string("module", String.valueOf(record.moduleName)),
                string("version", String.valueOf(record.newVersion)),
                string("file", String.valueOf(old.getAbsolutePath())));
        return true;
    }

    /** An existence check of the apply or a rollback, through {@link FileOps} so a test can make it fail. */
    private boolean present(File file) {
        return transactions.ops.exists(file.toPath());
    }

    private void markApplied(Record record) {
        record.state = Record.APPLIED;
        journal.persist(record);
        transactions.crashPoints.reached(CrashPoints.AFTER_APPLIED_RECORDED);
        transactions.appliedThisStart.add(record);
    }

    /**
     * The apply could not be made. The old JAR goes back if it was moved, the record is kept as
     * {@code FAILED} for the next {@code /upm update} to report, and one SEVERE line names the file
     * and the error.
     */
    private void failApply(Record record, File file, Throwable error) throws RecordRefused {
        failApply(record, file, error, null);
    }

    /**
     * {@link #failApply(Record, File, Throwable)} with the line to log, when the old JAR is back in
     * place, given by the caller instead of the generic one.
     *
     * @param specific the line to log when nothing is left out of place, or {@code null} for the generic one
     */
    private void failApply(Record record, File file, Throwable error, Report specific) throws RecordRefused {
        String restoreError = undoApply(record);
        record.state = Record.FAILED;
        transactions.outcome(record, StartOutcome.Result.NOT_APPLIED);
        if (restoreError == null && specific != null) {
            rememberFailure(record, UpmKeys.PENDING_FAILURE_STAGED_MISMATCH, file.getName());
            journal.persist(record);
            transactions.reports.add(specific);
            return;
        }
        if (restoreError == null && isAcrossFileSystems(error)) {
            // plugins/ is on another file system than the records folder: the swap is a rename, and
            // a rename cannot cross file systems. Nothing moved; there is no copy fallback.
            rememberFailure(record, UpmKeys.PENDING_FAILURE_CROSS_FILE_SYSTEM, file.getName());
            journal.persist(record);
            transactions.report(Level.SEVERE, UpmKeys.START_UPDATE_APPLY_CROSS_FILE_SYSTEM,
                    string("module", String.valueOf(record.moduleName)),
                    string("old_version", String.valueOf(record.oldVersion)),
                    string("new_version", String.valueOf(record.newVersion)),
                    string("modules_folder", String.valueOf(transactions.modulesFolder.getAbsolutePath())),
                    string("update_folder", String.valueOf(transactions.transactionsFolder.getAbsolutePath())),
                    string("loaded", String.valueOf(record.oldVersion)));
            return;
        }
        rememberFailure(record, restoreError == null ? UpmKeys.PENDING_FAILURE_UPDATE_FAILED
                : UpmKeys.PENDING_FAILURE_RESTORE_FAILED,
                file.getName());
        journal.persist(record);
        if (restoreError == null) {
            transactions.report(Level.SEVERE, UpmKeys.START_UPDATE_APPLY_FAILED,
                    string("module", String.valueOf(record.moduleName)),
                    string("old_version", String.valueOf(record.oldVersion)),
                    string("new_version", String.valueOf(record.newVersion)),
                    string("file", String.valueOf(file.getAbsolutePath())),
                    string("error", String.valueOf(describe(error))),
                    string("loaded", String.valueOf(record.oldVersion)));
        } else {
            transactions.report(Level.SEVERE, UpmKeys.START_UPDATE_APPLY_FAILED_UNRESTORED,
                    string("module", String.valueOf(record.moduleName)),
                    string("old_version", String.valueOf(record.oldVersion)),
                    string("new_version", String.valueOf(record.newVersion)),
                    string("file", String.valueOf(file.getAbsolutePath())),
                    string("error", String.valueOf(describe(error))),
                    string("restore_error", String.valueOf(restoreError)),
                    string("backup", String.valueOf(journal.backupOf(record).getAbsolutePath())),
                    string("target", String.valueOf(confined(transactions.modulesFolder, record.oldName).getAbsolutePath())));
        }
    }

    /**
     * Undoes whatever part of an apply happened: the new JAR goes back to the staged folder if it is
     * in the modules folder ({@link #returnStagedJar}, by its recorded hash), then the kept old JAR goes
     * back ({@link #restoreBackup}) -- in that order, and the second only once the first is done, so
     * the modules folder never holds both. The one undo of a failed apply: when it fails
     * ({@link #failApply}), at every later start while the record is {@code FAILED}
     * ({@link #restoreAfterFailure}), and when {@code /upm update} discards the record
     * ({@link #discardFailed}). Restoring only the old JAR at those later points put it back beside a
     * new JAR whose return had failed (Codex round 14, #561).
     *
     * @return {@code null} when nothing of the apply is left in the modules folder and the old JAR is in
     *         place (or there was none), otherwise what failed
     */
    private String undoApply(Record record) throws RecordRefused {
        if (Record.REMOVE.equals(record.type)) {
            return null;
        }
        if (Record.INSTALL.equals(record.type)) {
            // A failed install may have been refused because its target was already occupied.
            // In that case the staged copy still proves nothing was ever moved into modules/.
            requireRecorded(record, may(journal.stagedOf(record), record.stagedSha256));
            return returnStagedJar(record);
        }
        File target = confined(transactions.modulesFolder, record.targetName);
        File old = confined(transactions.modulesFolder, record.oldName);
        requireRecorded(record, may(target, record.stagedSha256), may(journal.stagedOf(record), record.stagedSha256),
                may(journal.backupOf(record), record.oldSha256), may(old, record.oldSha256));
        String error = returnStagedJar(record);
        return error != null ? error : restoreBackup(record);
    }

    /** A file a destructive step touches, and the recorded hashes it may hold; none means it must be absent. */
    private static final class Expected {
        private final File file;
        private final java.util.Set<String> hashes = new java.util.LinkedHashSet<>();
        private boolean mustExist;

        Expected(File file, boolean mustExist, String... hashes) {
            this.file = file;
            this.mustExist = mustExist;
            Collections.addAll(this.hashes, hashes);
        }
    }

    /** {@code file} may be absent, or hold one of {@code hashes}; with none given it must be absent. */
    private static Expected may(File file, String... hashes) {
        return new Expected(file, false, hashes);
    }

    /** {@code file} must be there and hold {@code hash}. */
    private static Expected must(File file, String hash) {
        return new Expected(file, true, hash);
    }

    /**
     * The foreign-file rule, at every destructive step: the transaction only ever moves, replaces or
     * deletes a file whose SHA-256 matches the record -- the staged new JAR or the kept old JAR -- and
     * only into a place that is free. Each file the step touches, source and target, is checked here
     * before the step does anything. When one is not what the record says -- another actor replaced
     * the new JAR, dropped a file where the old one is kept, and so on -- nothing is done to any file:
     * the record is kept as {@code NEEDS_OPERATOR}, which later starts do not act on and which
     * {@code /upm update} and {@code /upm uninstall} of the module refuse to go past, and one SEVERE
     * line names each unexpected file with its expected and actual hash and says how to resolve it
     * (Codex round 19, #561; the maintainer's precedent for ambiguous identity: write nothing, warn).
     * Two expectations for the same path (the old and new JAR sharing a name) are merged.
     *
     * @throws NeedsOperator when a file is not the recorded one; the record is already held
     */
    private void requireRecorded(Record record, Expected... expected) throws NeedsOperator {
        java.util.Map<String, Expected> byPath = new java.util.LinkedHashMap<>();
        for (Expected each : expected) {
            Expected merged = byPath.computeIfAbsent(canonicalPath(each.file), path -> new Expected(each.file, false));
            merged.hashes.addAll(each.hashes);
            merged.mustExist |= each.mustExist;
        }
        List<HeldFile> unexpected = new ArrayList<>();
        List<String> unexpectedNames = new ArrayList<>();
        for (Expected each : byPath.values()) {
            HeldFile problem = unexpected(each);
            if (problem != null) {
                unexpected.add(problem);
                unexpectedNames.add(each.file.getName());
            }
        }
        if (!unexpected.isEmpty()) {
            holdForOperator(record, String.join(", ", unexpectedNames), unexpected);
        }
    }

    /** What is wrong with one expected file, or {@code null} when it is as recorded. */
    private @Nullable HeldFile unexpected(Expected expected) {
        String actual = exists(expected.file) ? sha256Of(expected.file) : MISSING;
        boolean recorded = MISSING.equals(actual) ? !expected.mustExist : expected.hashes.contains(actual);
        if (recorded) {
            return null;
        }
        String wanted = expected.hashes.isEmpty() ? "no file" : "SHA-256 " + String.join(" or ", expected.hashes);
        String found = MISSING.equals(actual) ? "no file" : actual == null ? "an unreadable file" : "SHA-256 " + actual;
        Path path = expected.file.toPath().toAbsolutePath();
        Path modules = transactions.modulesFolder.toPath().toAbsolutePath();
        boolean installed = path.startsWith(modules);
        Path root = installed ? modules : transactions.transactionsFolder.toPath().toAbsolutePath();
        return new HeldFile(installed, root.relativize(path).toString(), wanted, found);
    }

    private String startupHoldDiagnostic(Record record) {
        if (record.heldFiles == null || record.heldFiles.isEmpty()) {
            return String.valueOf(failureText(record));
        }
        return record.heldFiles.stream().map(file -> {
            File root = file.installed() ? transactions.modulesFolder : transactions.transactionsFolder;
            return new File(root, file.relativePath()).getAbsolutePath()
                    + " (expected " + file.expected() + ", found " + file.found() + ")";
        }).collect(Collectors.joining("; "));
    }

    /** Keeps the record as {@code NEEDS_OPERATOR}, says so once, and ends the step. */
    private void holdForOperator(Record record, String files, List<HeldFile> unexpected) throws NeedsOperator {
        record.state = Record.NEEDS_OPERATOR;
        rememberFailure(record, UpmKeys.PENDING_FAILURE_UNEXPECTED_FILE, files);
        record.heldFiles = unexpected;
        journal.persist(record);
        transactions.outcome(record, StartOutcome.Result.NEEDS_OPERATOR);
        String detail = startupHoldDiagnostic(record);
        transactions.report(Level.SEVERE, UpmKeys.START_UPDATE_NEEDS_OPERATOR, string("module", String.valueOf(record.moduleName)),
                string("failure", String.valueOf(detail)),
                string("file", String.valueOf(journal.recordFileOf(record).getAbsolutePath())));
        throw new NeedsOperator(detail);
    }

    /**
     * Moves the new JAR back to the staged folder when it was already moved into the modules
     * folder -- recognised by its recorded hash, so nothing else is ever moved. Part of undoing a
     * failed apply; the old JAR goes back after it.
     *
     * @return {@code null} when the new JAR is not in the modules folder (or is back), otherwise what failed
     */
    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    private String returnStagedJar(Record record) throws RecordRefused {
        File target = confined(transactions.modulesFolder, record.targetName);
        // The folder is this transaction's working folder plus a constant; the record's name goes
        // through confined(), which refuses anything but a plain JAR name directly inside it.
        // nosemgrep: java_inject_rule-SpotbugsPathTraversalAbsolute
        File staged = confined(new File(journal.workFolder(record), STAGED_FOLDER), record.stagedName);
        if (exists(staged) || !isStagedJar(target, record)) {
            return null;
        }
        try {
            Files.createDirectories(staged.getParentFile().toPath());
            transactions.ops.move(target.toPath(), staged.toPath());
            return null;
        } catch (IOException | RuntimeException e) {
            return target.getAbsolutePath() + " could not be moved back: " + describe(e);
        }
    }

    /** Whether a move failed because its two ends are on different file systems. */
    private static boolean isAcrossFileSystems(Throwable error) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof AtomicMoveNotSupportedException) {
                return true;
            }
        }
        return false;
    }

    /**
     * A failed apply found at a later start: make sure it is undone -- the new JAR out of the modules
     * folder and the old JAR back ({@link #undoApply}) -- and say so if it cannot be.
     */
    private void restoreAfterFailure(Record record) throws RecordRefused {
        String restoreError = undoApply(record);
        if (restoreError != null && Record.INSTALL.equals(record.type)) {
            reportInstall(Level.SEVERE, UpmKeys.START_INSTALL_ROLLBACK_DEFERRED, record, string("error", restoreError));
        } else if (restoreError != null) {
            transactions.report(Level.SEVERE, UpmKeys.START_UPDATE_RESTORE_FAILED,
                    string("module", String.valueOf(record.moduleName)),
                    string("backup", String.valueOf(journal.backupOf(record).getAbsolutePath())),
                    string("target", String.valueOf(confined(transactions.modulesFolder, record.oldName).getAbsolutePath())),
                    string("error", String.valueOf(restoreError)));
        }
    }

    /**
     * Moves the kept old JAR back into the modules folder when it is not there.
     *
     * @return {@code null} when the old JAR is in place (or there was none), otherwise what failed
     */
    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    private String restoreBackup(Record record) throws RecordRefused {
        File backup = journal.backupOf(record);
        File old = confined(transactions.modulesFolder, record.oldName);
        if (!exists(backup)) {
            return null;
        }
        if (exists(old)) {
            return old.getAbsolutePath() + " is occupied";
        }
        try {
            transactions.ops.move(backup.toPath(), old.toPath());
            return null;
        } catch (IOException | RuntimeException e) {
            return describe(e);
        }
    }

    /**
     * Discards a {@code FAILED} record before staging again: the apply is undone ({@link #undoApply}:
     * the new JAR out of the modules folder, the old JAR back if it is still aside), then the working
     * folder and the record are deleted.
     *
     * @return {@code null} on success, otherwise why the old JAR could not be put back
     */
    String discardFailed(Record record) {
        try {
            String restoreError = undoApply(record);
            if (restoreError != null) {
                return restoreError;
            }
        } catch (RecordRefused refused) {
            return refused.getMessage();
        }
        return journal.removePendingRecord(record);
    }

    private boolean isLoadedFrom(Record record, File target, List<UltiToolsPlugin> loaded,
                                 Function<UltiToolsPlugin, File> codeSource) {
        String targetPath = canonicalPath(target);
        for (UltiToolsPlugin plugin : loaded) {
            if (!Record.INSTALL.equals(record.type) && !record.key.equals(normalize(plugin.getIdentifyString()))) {
                continue;
            }
            File source = codeSource.apply(plugin);
            if (source != null && targetPath.equals(canonicalPath(source))
                    && record.newVersion.equals(plugin.getVersion())) {
                return true;
            }
        }
        return false;
    }

    private void finishCommit(Record record) throws RecordRefused {
        if (Record.INSTALL.equals(record.type)) {
            requireRecorded(record, may(journal.stagedOf(record), record.stagedSha256),
                    must(confined(transactions.modulesFolder, record.targetName), record.stagedSha256));
            transactions.outcome(record, StartOutcome.Result.APPLIED);
            if (!deleteTree(journal.workFolder(record)) || !deleteQuietly(journal.recordFileOf(record))) {
                reportInstall(Level.WARNING, UpmKeys.START_INSTALL_CLEANUP_DEFERRED, record,
                        string("folder", journal.workFolder(record).getAbsolutePath()));
            } else {
                reportInstall(Level.INFO, UpmKeys.START_INSTALL_COMMITTED, record);
            }
            return;
        }
        // The commit deletes the kept old JAR: it must be the recorded one, and the new JAR it commits
        // to must still be the staged one at the new JAR's name (Codex round 19, foreign-file rule).
        requireRecorded(record, may(journal.backupOf(record), record.oldSha256), may(journal.stagedOf(record), record.stagedSha256),
                must(confined(transactions.modulesFolder, record.targetName), record.stagedSha256));
        transactions.outcome(record, StartOutcome.Result.APPLIED);
        if (!deleteTree(journal.workFolder(record)) || !deleteQuietly(journal.recordFileOf(record))) {
            // Kept as COMMITTING: the next start finishes it. The module is updated either way.
            transactions.report(Level.WARNING, UpmKeys.START_UPDATE_CLEANUP_DEFERRED,
                    string("module", String.valueOf(record.moduleName)),
                    string("folder", String.valueOf(journal.workFolder(record).getAbsolutePath())));
            return;
        }
        transactions.report(Level.INFO, UpmKeys.START_UPDATE_COMMITTED, string("module", String.valueOf(record.moduleName)),
                string("old_version", String.valueOf(record.oldVersion)),
                string("new_version", String.valueOf(record.newVersion)));
    }

    /**
     * Removes the new JAR -- recognised by content, so nothing else is ever deleted -- and puts the
     * old JAR back. A step that fails leaves the record at {@code ROLLING_BACK} for the next start,
     * which finishes it before the modules load.
     */
    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    private void finishRollback(Record record, RollbackPhase phase) throws RecordRefused {
        if (Record.INSTALL.equals(record.type)) {
            finishInstallRollback(record, phase);
            return;
        }
        File target = confined(transactions.modulesFolder, record.targetName);
        File old = confined(transactions.modulesFolder, record.oldName);
        File backup = journal.backupOf(record);
        // The rollback deletes the new JAR and puts the kept old JAR back: nothing is removed or put
        // back beside a file it cannot identify (Codex round 19, foreign-file rule).
        requireRecorded(record, may(target, record.stagedSha256), may(backup, record.oldSha256),
                may(old, record.oldSha256), may(journal.stagedOf(record), record.stagedSha256));
        if (!present(backup)) {
            // Nothing is kept to put back. Either an earlier attempt already put it back (then the
            // new JAR is gone too, and only the record is left to clean up), or the kept JAR went
            // missing -- and removing the new JAR then would leave no version at all, so it stays.
            boolean noBackup = isStagedJar(target, record);
            transactions.outcome(record, noBackup ? StartOutcome.Result.NOT_APPLIED : StartOutcome.Result.ROLLED_BACK);
            if (noBackup) {
                transactions.report(Level.WARNING, UpmKeys.START_UPDATE_ROLLBACK_NO_BACKUP,
                        string("module", String.valueOf(record.moduleName)),
                        string("backup", String.valueOf(backup.getAbsolutePath())),
                        string("target", String.valueOf(target.getAbsolutePath())));
            }
            deleteTree(journal.workFolder(record));
            deleteQuietly(journal.recordFileOf(record));
            return;
        }
        try {
            if (isStagedJar(target, record)) {
                transactions.ops.delete(target.toPath());
            }
            if (exists(old)) {
                throw new FileAlreadyExistsException(old.getAbsolutePath(), null,
                        "the previous JAR's name is taken, so it cannot be put back");
            }
            transactions.ops.move(backup.toPath(), old.toPath());
        } catch (IOException | RuntimeException e) {
            transactions.outcome(record, StartOutcome.Result.NOT_APPLIED);
            transactions.report(Level.SEVERE, phase == RollbackPhase.AFTER_LOAD ? UpmKeys.START_UPDATE_ROLLBACK_DEFERRED
                    : UpmKeys.START_UPDATE_ROLLBACK_FAILED_BEFORE_LOAD,
                    string("module", String.valueOf(record.moduleName)),
                    string("new_version", String.valueOf(record.newVersion)),
                    string("old_version", String.valueOf(record.oldVersion)),
                    string("error", String.valueOf(describe(e))));
            return;
        }
        deleteTree(journal.workFolder(record));
        deleteQuietly(journal.recordFileOf(record));
        transactions.outcome(record, StartOutcome.Result.ROLLED_BACK);
        if (phase == RollbackPhase.AFTER_LOAD) {
            transactions.report(Level.WARNING, UpmKeys.START_UPDATE_ROLLED_BACK,
                    string("module", String.valueOf(record.moduleName)),
                    string("new_version", String.valueOf(record.newVersion)),
                    string("old_version", String.valueOf(record.oldVersion)),
                    string("loaded", String.valueOf(record.oldVersion)));
        } else if (phase == RollbackPhase.UNCONFIRMED) {
            transactions.report(Level.WARNING, UpmKeys.START_UPDATE_UNCONFIRMED_ROLLED_BACK,
                    string("module", String.valueOf(record.moduleName)),
                    string("new_version", String.valueOf(record.newVersion)),
                    string("old_version", String.valueOf(record.oldVersion)),
                    string("loaded", String.valueOf(record.oldVersion)));
        } else {
            transactions.report(Level.INFO, UpmKeys.START_UPDATE_ROLLBACK_FINISHED,
                    string("module", String.valueOf(record.moduleName)),
                    string("old_version", String.valueOf(record.oldVersion)),
                    string("loaded", String.valueOf(record.oldVersion)));
        }
    }

    /**
     * Deletes the JARs an uninstall recorded, before any module loads: each only if it is confirmed
     * to still be the file that was recorded. One that still cannot be deleted stays recorded for the
     * next start and is reported; one confirmed to be a different file -- replaced since -- is left
     * alone, reported, and its entry dropped. One whose content or metadata cannot be read to confirm
     * its identity is not deleted either, and keeps its entry exactly as recorded, reported SEVERE
     * with the read error:
     * whether it is still the recorded file is unknown, and dropping the entry would let a module the
     * operator uninstalled load at every later start.
     */
    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    private void applyRemoval(Record record) throws RecordRefused {
        List<Removal> recorded = record.removals == null ? Collections.<Removal>emptyList() : record.removals;
        List<File> targets = new ArrayList<>();
        for (Removal removal : recorded) {
            // Every name is checked before any file is touched, so a record with one bad name
            // deletes nothing at all.
            targets.add(confined(transactions.modulesFolder, removal.name));
        }
        List<Removal> remaining = new ArrayList<>();
        List<String> deleted = new ArrayList<>();
        boolean skipped = false;
        for (int i = 0; i < recorded.size(); i++) {
            Removal removal = recorded.get(i);
            File file = targets.get(i);
            if (!exists(file)) {
                continue;
            }
            RecordedIdentity identity = recordedIdentity(removal, file);
            if (identity.readError != null) {
                transactions.report(Level.SEVERE, UpmKeys.START_REMOVAL_UNREADABLE, string("module", displayName(record)),
                        string("file", file.getAbsolutePath()), string("error", describe(identity.readError)));
                remaining.add(removal);
                transactions.pendingRemovals.add(removal.name);
                continue;
            }
            if (!identity.same) {
                skipped = true;
                transactions.report(Level.WARNING, UpmKeys.START_REMOVAL_SKIPPED, string("module", displayName(record)),
                        string("file", file.getAbsolutePath()));
                continue;
            }
            try {
                transactions.ops.delete(file.toPath());
                deleted.add(file.getName());
            } catch (IOException | RuntimeException e) {
                transactions.report(Level.SEVERE, UpmKeys.START_REMOVAL_FAILED, string("module", displayName(record)),
                        string("file", file.getAbsolutePath()), string("error", describe(e)));
                remaining.add(removal);
                transactions.pendingRemovals.add(removal.name);
            }
        }
        if (!deleted.isEmpty()) {
            transactions.report(Level.INFO, UpmKeys.START_REMOVAL_REMOVED, string("module", displayName(record)),
                    string("files", String.join(", ", deleted)));
        }
        transactions.outcome(record, remaining.isEmpty() && !skipped ? StartOutcome.Result.APPLIED : StartOutcome.Result.NOT_APPLIED);
        if (remaining.isEmpty()) {
            deleteQuietly(journal.recordFileOf(record));
        } else {
            record.removals = remaining;
            journal.persist(record);
        }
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

    /** Whether {@code file} is the JAR this transaction staged, by content. */
    private static boolean isStagedJar(File file, Record record) {
        if (record.stagedSha256 == null || !Files.isRegularFile(file.toPath(), LinkOption.NOFOLLOW_LINKS)) {
            return false;
        }
        return record.stagedSha256.equals(sha256Of(file));
    }

    private static void rememberFailure(Record record, MessageKey key, String files) {
        record.failureMessage = new FailureMessage(key, files);
        String rendered = PlainTextComponentSerializer.plainText().serialize(
                LegacyFailureText.RENDERER.render(Text.of(key, string("files", text(files))), Locale.ENGLISH));
        record.failure = rendered.equals(key.toString()) ? rendered + ": " + text(files) : rendered;
    }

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
}
