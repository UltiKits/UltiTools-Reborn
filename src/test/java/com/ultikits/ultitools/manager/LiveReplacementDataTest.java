package com.ultikits.ultitools.manager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.Mockito.when;

import com.google.gson.JsonParser;
import com.ultikits.testfixtures.livereplacement.LedgerCopy;
import com.ultikits.testfixtures.livereplacement.LedgerCopy.Hook;
import com.ultikits.testfixtures.livereplacement.LedgerCopy.Script;
import com.ultikits.testfixtures.livereplacement.ledger.Account;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.exceptions.DataAccessException;
import com.ultikits.ultitools.interfaces.impl.data.json.JsonCheckpointProbe;
import com.ultikits.ultitools.interfaces.impl.data.json.JsonStore;
import com.ultikits.ultitools.interfaces.impl.data.sqlite.SQLiteDataStore;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;
import java.util.function.Predicate;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * What both copies of a module store while one replaces the other at run time (#1981). Every case is checked in the
 * running server and again after a restart, which reads the files with a new store.
 */
@Timeout(60)
class LiveReplacementDataTest extends LiveReplacementTestBase {
    private static final String MODULE_PACKAGE = "com.ultikits.testfixtures.livereplacement.ledger";
    private static final String CURRENT = MODULE_PACKAGE + ".LedgerModule";
    /** A version with other fields in the same table. */
    private static final String REFORMATTED = MODULE_PACKAGE + "next.LedgerModule";
    private static final Script.Consumer NOTHING = copy -> { /* Nothing to do. */ };

    private final List<String> warnings = new CopyOnWriteArrayList<>();
    private final Logger dataLog = Logger.getLogger("com.ultikits.ultitools.interfaces.impl.data.json");
    private final Handler recorder = new Handler() {
        @Override
        public void publish(LogRecord entry) {
            if (entry.getLevel().intValue() >= Level.WARNING.intValue()) {
                warnings.add(entry.getMessage());
            }
        }

        @Override public void flush() { /* Nothing is buffered. */ }
        @Override public void close() { /* Nothing to release. */ }
    };
    private JsonCheckpointProbe checkpoints;

    @BeforeEach
    void observe() {
        dataLog.addHandler(recorder);
        checkpoints = new JsonCheckpointProbe(folder.resolve("jsonDB/Ledger"));
    }

    @AfterEach
    void stopObserving() {
        Hook.reset();
        checkpoints.close();
        dataLog.removeHandler(recorder);
    }

    // ===== Only one copy changed a row, and the new copy starts =====

    @ParameterizedTest
    @ValueSource(strings = {"json", "sqlite"})
    void theNewCopyStartsFromWhatTheOldOneHasNotFlushed(String type) throws Exception {
        use(type);
        running(NOTHING).save("gold", 2);

        LedgerCopy newer = replace(copy -> copy.save("gold", copy.trades("gold") + 1));

        assertThat(newer.trades("gold")).isEqualTo(3);
        assertThat(afterRestart().trades("gold")).isEqualTo(3);
    }

    @Test
    void whatTheOldCopyStoresOnAnotherThreadWhileTheNewOneStartsIsKept() throws Exception {
        LedgerCopy older = running(NOTHING);
        older.save("gold", 2);

        LedgerCopy newer = replace(copy -> {
            onAnotherThread(() -> {
                older.save("gold", 3);
                older.save("iron", 4);
                older.saveInTransaction("coal", 5, () -> { /* Commit at once. */ });
            });
            copy.save("own", 6);
        });

        for (LedgerCopy copy : List.of(newer, afterRestart())) {
            assertThat(copy.trades("gold")).isEqualTo(3);
            assertThat(copy.trades("iron")).isEqualTo(4);
            assertThat(copy.trades("coal")).isEqualTo(5);
            assertThat(copy.trades("own")).isEqualTo(6);
        }
        assertThat(warnings).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"json", "sqlite"})
    void theNewCopyKeepsWhatTheOldOneSavesWhileItIsUnloaded(String type) throws Exception {
        use(type);
        LedgerCopy older = running(copy -> copy.save("hook", 5), copy -> copy.save("bean", 6));
        older.save("hook", 1);

        LedgerCopy newer = replace(copy -> copy.save("own", 1));

        assertThat(newer.trades("hook")).isEqualTo(5);
        assertThat(newer.trades("bean")).isEqualTo(6);
        newer.save("own", 2);
        newer.addTradeInTransaction("hook", () -> { /* Nothing in between. */ });
        assertThat(newer.trades("hook")).isEqualTo(6);
        LedgerCopy restarted = afterRestart();
        assertThat(restarted.trades("hook")).isEqualTo(6);
        assertThat(restarted.trades("bean")).isEqualTo(6);
        assertThat(restarted.trades("own")).isEqualTo(2);
    }

    @Test
    void aRowTheOldCopyDeletesWhileItIsUnloadedIsGone() throws Exception {
        running(copy -> copy.delete("gold")).save("gold", 2);
        flush();

        LedgerCopy newer = replace(copy -> assertThat(copy.trades("gold")).isEqualTo(2));

        assertThat(newer.trades("gold")).isNull();
        assertThat(afterRestart().trades("gold")).isNull();
    }

    @Test
    void savingRowsUnchangedAtTheStartDoesNotDiscardTheOldCopysLastChange() throws Exception {
        running(copy -> copy.save("gold", 5)).save("gold", 2);
        flush();

        LedgerCopy newer = replace(copy -> {
            copy.save("gold", copy.trades("gold"));
            flush();
        });

        assertThat(newer.trades("gold")).isEqualTo(5);
        assertThat(warnings).isEmpty();
        assertThat(afterRestart().trades("gold")).isEqualTo(5);
    }

    @Test
    void aTableTheNewCopyOpensOnlyLaterHoldsTheOldOnesLastChange() throws Exception {
        running(copy -> copy.archive("gold", 5)).archive("gold", 2);

        LedgerCopy newer = replace(NOTHING);

        assertThat(newer.archived("gold")).isEqualTo(5);
        assertThat(afterRestart().archived("gold")).isEqualTo(5);
    }

    /** The old copy uses the table for the first time while it is unloaded, after the new one has opened it. */
    @Test
    void aTableOnlyTheNewCopyHasOpenedTakesInWhatTheOldOneStoresLater() throws Exception {
        running(copy -> copy.archive("late", 300));

        LedgerCopy newer = replace(copy -> copy.archive("own", 1));

        assertThat(newer.archived("late")).isEqualTo(300);
        assertThat(newer.archiveIfAbsent("late", 5)).isEqualTo(300);
        LedgerCopy restarted = afterRestart();
        assertThat(restarted.archived("late")).isEqualTo(300);
        assertThat(restarted.archived("own")).isEqualTo(1);
    }

    /** Row by row, either seat would take a place that the other one still holds. */
    @Test
    void uniqueValuesThatTheOldCopyExchangesAreTakenOverTogether() throws Exception {
        LedgerCopy older = running(copy -> copy.swapSeats("a", "b"));
        older.takeSeat("a", "front");
        older.takeSeat("b", "back");

        LedgerCopy newer = replace(NOTHING);

        for (LedgerCopy copy : List.of(newer, afterRestart())) {
            assertThat(copy.seat("a")).isEqualTo("back");
            assertThat(copy.seat("b")).isEqualTo("front");
        }
        assertThat(warnings).isEmpty();
    }

    @Test
    void anEntityTheOldCopyChangesAndUpdatesIsTakenOver() throws Exception {
        running(copy -> copy.changeEntity("gold", 5, "old", true)).save("gold", 2);

        LedgerCopy newer = replace(NOTHING);

        for (LedgerCopy copy : List.of(newer, afterRestart())) {
            assertThat(copy.trades("gold")).isEqualTo(5);
            assertThat(copy.tags("gold")).containsExactly("old");
        }
    }

    @Test
    void aCopyRegisteredAfterAnUnloadStartsFromWhatTheFirstOneHasNotFlushed() throws Exception {
        LedgerCopy first = running(NOTHING);
        first.save("gold", 2);
        plugins.unregister((UltiToolsPlugin) first);

        LedgerCopy second = running(NOTHING);

        assertThat(second.trades("gold")).isEqualTo(2);
        second.save("own", 1);
        assertThat(afterRestart().trades("gold")).isEqualTo(2);
    }

    // ===== Both copies changed the same row, and the new copy starts =====

    @Test
    void anUnchangedSaveByTheUnloadedCopyDoesNotUndoTheNewOnesChange() throws Exception {
        LedgerCopy older = running(copy -> copy.save("gold", copy.trades("gold")));
        older.save("gold", 2);
        flush();

        LedgerCopy newer = replace(copy -> {
            copy.save("gold", 10);
            flush();
        });

        assertThat(newer.trades("gold")).isEqualTo(10);
        assertThat(afterRestart().trades("gold")).isEqualTo(10);
        assertThat(warnings).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aLateChangeOfARowTheNewCopyChangedIsDroppedWithAWarning(boolean transaction) throws Exception {
        running(copy -> save(copy, "gold", 5, transaction)).save("gold", 2);
        flush();

        LedgerCopy newer = replace(copy -> save(copy, "gold", 10, transaction));

        assertThat(newer.trades("gold")).isEqualTo(10);
        assertThat(warnings).singleElement().asString().contains("ledger_account").contains("gold");
        assertThat(tradesAfterACrashNow("gold")).isEqualTo(10);
        assertThat(afterRestart().trades("gold")).isEqualTo(10);
    }

    @Test
    void anEntityTheOldCopyOnlyChangesInMemoryIsNotAChange() throws Exception {
        running(copy -> copy.changeEntity("gold", 50, "old", false)).save("gold", 2);

        LedgerCopy newer = replace(copy -> copy.changeEntity("gold", 10, "new", true));

        for (LedgerCopy copy : List.of(newer, afterRestart())) {
            assertThat(copy.trades("gold")).isEqualTo(10);
            assertThat(copy.tags("gold")).containsExactly("new");
        }
        assertThat(warnings).isEmpty();
    }

    /** Neither copy sees the other one's row before the replacement ends, whichever is first. */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void ofTwoTransactionsOnOneRowTheNewCopysIsKept(boolean newerFirst) throws Exception {
        LedgerCopy older = running(NOTHING);
        older.save("gold", 2);

        LedgerCopy newer = replace(copy -> {
            for (LedgerCopy next : newerFirst ? List.of(copy, older) : List.of(older, copy)) {
                onAnotherThread(() -> next.addTradeInTransaction("gold", () -> { /* Nothing in between. */ }));
            }
        });

        assertThat(newer.trades("gold")).isEqualTo(3);
        assertThat(warnings).singleElement().asString().contains("ledger_account").contains("gold");
        assertThat(afterRestart().trades("gold")).isEqualTo(3);
    }

    /** With both rows in its files, the table could not be opened again. */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aUniqueValueTheNewCopyTookStaysWithIt(boolean rowExists) throws Exception {
        LedgerCopy older = running(copy -> {
            if (rowExists) {
                copy.moveSeat("old", "front");
            } else {
                copy.takeSeat("old", "front");
            }
            flush();
        });
        if (rowExists) {
            older.takeSeat("old", "back");
        }

        LedgerCopy newer = replace(copy -> copy.takeSeat("new", "front"));

        assertThat(warnings).singleElement().asString().contains("ledger_seat").contains("old");
        for (LedgerCopy copy : List.of(newer, afterRestart())) {
            assertThat(copy.seat("new")).isEqualTo("front");
            assertThat(copy.seat("old")).isEqualTo(rowExists ? "back" : null);
        }
    }

    @Test
    void aRowBothInsertedIsKeptAfterTheOldCopyDeletesItsOwn() throws Exception {
        running(copy -> {
            copy.save("iron", 5);
            flush();
            copy.delete("iron");
            flush();
        });

        LedgerCopy newer = replace(copy -> copy.save("iron", 7));

        assertThat(newer.trades("iron")).isEqualTo(7);
        assertThat(afterRestart().trades("iron")).isEqualTo(7);
    }

    // ===== The new copy does not start =====

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aChangeByACopyThatFailsToStartIsUndone(boolean flushed) throws Exception {
        LedgerCopy older = running(NOTHING);
        older.save("gold", 2);

        refuse(CURRENT, copy -> {
            copy.save("gold", 99);
            if (flushed) {
                flush();
            }
        });

        assertThat(older.trades("gold")).isEqualTo(2);
        assertThat(tradesAfterACrashNow("gold")).isEqualTo(2);
        assertThat(afterRestart().trades("gold")).isEqualTo(2);
    }

    @Test
    void aTransactionOfACopyThatFailsToStartIsStoredAtOnceAndUndoneLater() throws Exception {
        LedgerCopy older = running(NOTHING);
        older.save("gold", 2);

        refuse(CURRENT, copy -> {
            copy.saveInTransaction("gold", 99, () -> { /* Commit at once. */ });
            assertThat(tradesAfterACrashNow("gold")).isEqualTo(99);
        });

        assertThat(older.trades("gold")).isEqualTo(2);
        assertThat(afterRestart().trades("gold")).isEqualTo(2);
    }

    @Test
    void aCopyWithOtherFieldsThatFailsToStartLeavesTheOldFieldsAlone() throws Exception {
        LedgerCopy older = running(NOTHING);
        older.save("gold", 2);

        refuse(REFORMATTED, copy -> {
            copy.save("gold", 99);
            flush();
        });
        older.addTradeInTransaction("gold", () -> { /* Nothing in between. */ });

        assertThat(older.trades("gold")).isEqualTo(3);
        assertThat(afterRestart().trades("gold")).isEqualTo(3);
    }

    /** The new copy changes nothing it knows about, but its class drops the fields it does not know. */
    @Test
    void anUnchangedSaveByACopyThatFailsToStartLeavesTheOldFieldsAlone() throws Exception {
        LedgerCopy older = running(NOTHING);
        older.save("gold", 2);

        refuse(REFORMATTED, copy -> {
            copy.save("gold", copy.trades("gold"));
            flush();
        });

        assertThat(older.trades("gold")).isEqualTo(2);
        assertThat(afterRestart().trades("gold")).isEqualTo(2);
    }

    /** The running copy has not stored the row, so only the file holds the field that its class does not know. */
    @Test
    void aFieldOnlyTheFailedCopyKnowsIsRestoredInTheFile() throws Exception {
        writeRow("ledger_account", "gold", "{\"id\": \"gold\", \"trades\": 100, \"tradeCount\": 500}");
        LedgerCopy older = running(NOTHING);

        refuse(REFORMATTED, copy -> {
            assertThat(copy.trades("gold")).isEqualTo(500);
            copy.save("gold", 90);
            flush();
        });

        assertThat(older.trades("gold")).isEqualTo(100);
        assertThat(storedNumber("gold", "trades")).isEqualTo(100);
        assertThat(storedNumber("gold", "tradeCount")).isEqualTo(500);
        assertThat(afterRestart().trades("gold")).isEqualTo(100);
    }

    @Test
    void aChangeOfATableTheRunningCopyHasNeverOpenedIsUndone() throws Exception {
        writeRow("ledger_archive", "gold", "{\"id\": \"gold\", \"amount\": 2}");
        LedgerCopy older = running(NOTHING);

        refuse(CURRENT, copy -> copy.saveAndArchiveInTransaction("own", 1, 99));
        refuse(CURRENT, copy -> copy.saveAndArchiveInTransaction("gold", 1, 99));

        assertThat(older.archived("gold")).isEqualTo(2);
        assertThat(afterRestart().archived("gold")).isEqualTo(2);
    }

    @ParameterizedTest
    @ValueSource(strings = {"json", "sqlite"})
    void aRowInsertedByACopyThatFailsToStartIsKept(String type) throws Exception {
        use(type);
        LedgerCopy older = running(NOTHING);
        older.save("gold", 2);

        refuse(CURRENT, copy -> copy.save("imported", 7));

        assertThat(older.trades("imported")).isEqualTo(7);
        assertThat(older.trades("gold")).isEqualTo(2);
        assertThat(afterRestart().trades("imported")).isEqualTo(7);
    }

    @Test
    void aRowDeletedByACopyThatFailsToStartIsKept() throws Exception {
        LedgerCopy older = running(NOTHING);
        older.save("gold", 2);
        flush();

        refuse(CURRENT, copy -> {
            copy.delete("gold");
            flush();
        });

        assertThat(older.trades("gold")).isEqualTo(2);
        assertThat(afterRestart().trades("gold")).isEqualTo(2);
    }

    @Test
    void aRowTheRunningCopyDeletesStaysDeletedWhenTheFailedOneChangedIt() throws Exception {
        LedgerCopy older = running(NOTHING);
        older.save("gold", 2);

        refuse(CURRENT, copy -> {
            copy.save("gold", 99);
            onAnotherThread(() -> older.delete("gold"));
            flush();
        });

        assertThat(older.trades("gold")).isNull();
        assertThat(afterRestart().trades("gold")).isNull();
    }

    /** Rows are settled one by one, so this transaction is undone only in part. */
    @Test
    void ofATransactionThatReplacesARowBothRowsAreKept() throws Exception {
        LedgerCopy older = running(NOTHING);
        older.save("gold", 2);

        refuse(CURRENT, copy -> copy.renameInTransaction("gold", "silver"));

        assertThat(warnings).singleElement().asString().contains("ledger_account").contains("silver")
                .doesNotContain("gold");
        for (LedgerCopy copy : List.of(older, afterRestart())) {
            assertThat(copy.trades("gold")).isEqualTo(2);
            assertThat(copy.trades("silver")).isEqualTo(2);
        }
    }

    @Test
    void anInsertedRowThatRepeatsAUniqueValueOfTheRunningCopyIsRemoved() throws Exception {
        LedgerCopy older = running(NOTHING);

        refuse(CURRENT, copy -> {
            copy.takeSeat("new", "front");
            onAnotherThread(() -> older.takeSeat("old", "front"));
            flush();
        });

        assertThat(warnings).singleElement().asString().contains("ledger_seat").contains("new");
        for (LedgerCopy copy : List.of(older, afterRestart())) {
            assertThat(copy.seat("old")).isEqualTo("front");
            assertThat(copy.seat("new")).isNull();
        }
    }

    @Test
    void theReplacementIsRefusedWhenPendingChangesCannotBeWritten() throws Exception {
        LedgerCopy older = running(NOTHING);
        older.save("gold", 2);
        blockJournal();

        assertThat(plugins.register(copy(CURRENT, "2.0.0", copy -> true, NOTHING, NOTHING))).isFalse();

        assertThat(plugins.getPluginList()).containsExactly((UltiToolsPlugin) older);
        assertThat(older.trades("gold")).isEqualTo(2);
        older.save("gold", 3);
        unblockJournal();
        assertThat(afterRestart().trades("gold")).isEqualTo(3);
    }

    /** The new copy has started when the framework fails before it unloads the old one. */
    @Test
    void aFailureBeforeTheOldCopyIsUnloadedUndoesTheNewCopysChange() throws Exception {
        LedgerCopy older = running(NOTHING);
        older.save("gold", 2);
        when(framework.getConfigManager().unsavedPaths((UltiToolsPlugin) older))
                .thenThrow(new IllegalStateException("cannot compare the configuration"));

        assertThat(plugins.register(copy(CURRENT, "2.0.0", copy -> {
            copy.save("gold", 99);
            return true;
        }, NOTHING, NOTHING))).isFalse();

        assertThat(plugins.getPluginList()).containsExactly((UltiToolsPlugin) older);
        assertThat(older.trades("gold")).isEqualTo(2);
        assertThat(tradesAfterACrashNow("gold")).isEqualTo(2);
        older.save("iron", 4);
        LedgerCopy restarted = afterRestart();
        assertThat(restarted.trades("gold")).isEqualTo(2);
        assertThat(restarted.trades("iron")).isEqualTo(4);
    }

    @Test
    void aSecondInstanceOfTheFailedCopysClassStartsAfresh() throws Exception {
        running(NOTHING).save("gold", 2);
        ClassLoader loader = newLoader(MODULE_PACKAGE);
        assertThat(plugins.register(copy(loader, CURRENT, "2.0.0", copy -> {
            copy.save("gold", 99);
            blockJournalUnchecked();
            return false;
        }, NOTHING, NOTHING))).isFalse();
        unblockJournal();
        Integer[] found = new Integer[1];

        UltiToolsPlugin second = copy(loader, CURRENT, "2.0.0", copy -> {
            found[0] = copy.trades("gold");
            copy.save("gold", 3);
            return true;
        }, NOTHING, NOTHING);
        assertThat(plugins.register(second)).isTrue();

        assertThat(found[0]).isEqualTo(2);
        assertThat(((LedgerCopy) second).trades("gold")).isEqualTo(3);
        assertThat(afterRestart().trades("gold")).isEqualTo(3);
    }

    // ===== Rows that one of the two classes cannot represent =====

    @Test
    void aFieldTheNewCopyDoesNotKnowStaysInTheFile() throws Exception {
        running(copy -> copy.save("gold", 6)).save("gold", 2);

        LedgerCopy newer = replace(REFORMATTED, NOTHING);

        assertThat(newer.trades("gold")).as("the new copy's own field").isZero();
        assertThat(storedNumber("gold", "trades")).isEqualTo(6);
        flush();
        assertThat(storedNumber("gold", "trades")).isEqualTo(6);
    }

    @Test
    void aRowTheNewCopyCannotReadIsNeitherShownNorOverwritten() throws Exception {
        running(copy -> copy.saveNote("gold", "not a number")).save("gold", 2);

        LedgerCopy newer = replace(REFORMATTED, copy -> assertThat(copy.trades("gold")).isNotNull());

        assertThat(newer.trades("gold")).isNull();
        assertThat(newer.unreadable()).containsExactly("gold");
        assertThatThrownBy(() -> newer.save("gold", 1)).isInstanceOf(DataAccessException.class);
        flush();
        assertThat(Files.readString(row("gold"))).contains("not a number");
    }

    /** The new copy could not read the file when it opened the table. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void aRowIsNoLongerUnreadableOnceTheOldCopyRepairsOrDeletesIt(boolean repaired) throws Exception {
        LedgerCopy older = running(copy -> {
            if (repaired) {
                copy.saveNote("gold", "12");
            } else {
                copy.delete("gold");
            }
        });
        older.save("gold", 2);
        older.saveNote("gold", "not a number");

        LedgerCopy newer = replace(REFORMATTED, copy -> assertThat(copy.unreadable()).containsExactly("gold"));

        assertThat(newer.unreadable()).isEmpty();
        assertThat(newer.trades("gold")).isEqualTo(repaired ? 0 : null);
        newer.save("gold", 4);
        assertThat(newer.trades("gold")).isEqualTo(4);
        flush();
        assertThat(storedNumber("gold", "tradeCount")).isEqualTo(4);
    }

    @Test
    void moduleCodeThatReadsARowCanWaitForAnotherReader() throws Exception {
        LedgerCopy older = running(copy -> copy.saveNote("gold", "12"));
        older.save("gold", 2);
        LedgerCopy[] started = new LedgerCopy[1];
        List<String> seen = new CopyOnWriteArrayList<>();

        LedgerCopy newer = replace(REFORMATTED, copy -> {
            started[0] = copy;
            Hook.READ_NOTE.does(() -> seen.add(CompletableFuture.supplyAsync(() -> "" + started[0].trades("gold"))
                    .orTimeout(5, TimeUnit.SECONDS).join()));
        });

        assertThat(seen).as("the old copy's row was read with the new class").isNotEmpty();
        assertThat(newer.unreadable()).isEmpty();
    }

    @Test
    void aClassOfTheNewCopyThatCannotBeInitializedLosesNothing() throws Exception {
        LedgerCopy older = running(NOTHING);
        assertThat(older.archived("gold")).isNull();

        LedgerCopy newer = replace(REFORMATTED, copy -> {
            assertThat(copy.archived("gold")).isNull();
            Hook.INITIALIZE_ARCHIVE.does(() -> {
                throw new IllegalStateException("a class of an optional plugin is missing");
            });
            onAnotherThread(() -> older.saveAndArchiveInTransaction("gold", 3, 7));
            assertThat(older.trades("gold")).isEqualTo(3);
            assertThat(older.archived("gold")).isEqualTo(7);
        });

        assertThat(older.trades("gold")).isEqualTo(3);
        assertThat(older.archived("gold")).isEqualTo(7);
        assertThat(newer.archived("gold")).isNull();
        LedgerCopy restarted = afterRestart();
        assertThat(restarted.trades("gold")).isEqualTo(3);
        assertThat(restarted.archived("gold")).isEqualTo(7);
    }

    // ===== After the replacement =====

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void theCopyThatDoesNotStayCanReadButNoLongerWrite(boolean replaced) throws Exception {
        LedgerCopy older = running(NOTHING);
        older.save("gold", 2);
        Attempt attempt = attempt(replaced, NOTHING);
        LedgerCopy left = replaced ? older : attempt.newer;
        LedgerCopy stays = replaced ? attempt.newer : older;
        String before = Files.readString(row("gold"));

        assertThat(left.trades("gold")).isEqualTo(2);
        assertThatThrownBy(() -> left.save("gold", 7)).isInstanceOf(DataAccessException.class)
                .hasMessageContaining("ledger_account").hasMessageContaining("replaced");
        assertThatThrownBy(() -> left.save("gold", 2)).as("unchanged").isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> left.saveInTransaction("iron", 7, () -> { /* Commit at once. */ }))
                .isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> left.delete("gold")).isInstanceOf(DataAccessException.class);

        flush();
        assertThat(Files.readString(row("gold"))).isEqualTo(before);
        assertThat(row("iron")).doesNotExist();
        assertThat(stays.trades("gold")).isEqualTo(2);
        stays.save("gold", 8);
        assertThat(afterRestart().trades("gold")).isEqualTo(8);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void aTransactionLeftOpenByTheCopyThatDoesNotStayCannotCommitAfterwards(boolean replaced) throws Exception {
        aWriteStartedBeforeTheEndIsRefused(replaced, (left, pause) -> left.saveInTransaction("gold", 7, pause));
    }

    /** The write has the table's lock and has seen the row, but has not changed anything yet. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void aPlainWriteThatHasTheTableLockCannotBePublishedAfterwards(boolean replaced) throws Exception {
        aWriteStartedBeforeTheEndIsRefused(replaced, (left, pause) -> {
            Hook.DELETE_ACCOUNT.does(pause);
            left.delete("gold");
        });
    }

    private void aWriteStartedBeforeTheEndIsRefused(boolean replaced, BiConsumer<LedgerCopy, Runnable> write)
            throws Exception {
        LedgerCopy older = running(NOTHING);
        older.save("gold", 2);
        CountDownLatch writing = new CountDownLatch(1);
        CountDownLatch ended = new CountDownLatch(1);
        CompletableFuture<Throwable> result = new CompletableFuture<>();

        Attempt attempt = attempt(replaced, copy -> {
            LedgerCopy left = replaced ? older : copy;
            CompletableFuture.runAsync(() -> result.complete(catchThrowable(() -> write.accept(left, () -> {
                writing.countDown();
                await(ended);
            }))));
            await(writing);
        });
        ended.countDown();

        assertThat(result.get(30, TimeUnit.SECONDS)).isInstanceOf(DataAccessException.class);
        Hook.reset();
        assertThat(tradesAfterACrashNow("gold")).isEqualTo(2);
        assertThat((replaced ? attempt.newer : older).trades("gold")).isEqualTo(2);
        assertThat(afterRestart().trades("gold")).isEqualTo(2);
    }

    @Test
    void aRowTheOldCopyCouldNotWriteYetDoesNotOverwriteTheNewOnesLaterChange() throws Exception {
        running(copy -> copy.save("gold", 5), copy -> blockJournal()).save("gold", 2);

        LedgerCopy newer = replace(NOTHING);

        assertThat(newer.trades("gold")).isEqualTo(5);
        newer.save("gold", 8);
        unblockJournal();
        flush();
        assertThat(newer.trades("gold")).isEqualTo(8);
        assertThat(afterRestart().trades("gold")).isEqualTo(8);
    }

    @Test
    void aRowTheOldCopyCouldNotWriteYetIsWrittenLater() throws Exception {
        running(copy -> copy.save("gold", 5), copy -> blockJournal()).save("gold", 2);

        replace(NOTHING);
        unblockJournal();

        assertThat(afterRestart().trades("gold")).isEqualTo(5);
    }

    @Test
    void aRowTheFailedCopyCouldNotWriteYetDoesNotOverwriteTheRunningOnesLaterChange() throws Exception {
        LedgerCopy older = running(NOTHING);
        older.save("gold", 2);

        refuse(CURRENT, copy -> {
            copy.save("imported", 7);
            blockJournal();
        });

        assertThat(older.trades("imported")).isEqualTo(7);
        older.save("imported", 8);
        unblockJournal();
        flush();
        assertThat(older.trades("imported")).isEqualTo(8);
        assertThat(afterRestart().trades("imported")).isEqualTo(8);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aChangeWhileTheLastCheckpointIsWrittenIsKept(boolean transaction) throws Exception {
        LedgerCopy[] started = new LedgerCopy[1];
        running(NOTHING, copy -> {
            copy.save("gold", 5);
            checkpoints.onNextCapture(() -> save(started[0], "gold", 8, transaction));
        }).save("gold", 2);

        LedgerCopy newer = replace(copy -> started[0] = copy);

        assertThat(checkpoints.isWaiting()).as("the replacement ends with a checkpoint").isFalse();
        assertThat(newer.trades("gold")).isEqualTo(8);
        assertThat(afterRestart().trades("gold")).isEqualTo(8);
    }

    /** The rows it could not take over are in the files, and the copy that stays does not overwrite them. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void aTransactionThatStaysOpenDoesNotHoldUpTheEnd(boolean replaced) throws Exception {
        JsonCheckpointProbe.limitLockWait((JsonStore) store, 200);
        LedgerCopy older = running(replaced ? copy -> copy.save("late", 7) : NOTHING);
        older.save("gold", 2);
        CountDownLatch staged = new CountDownLatch(1);
        CountDownLatch ended = new CountDownLatch(1);
        CompletableFuture<Throwable> commit = new CompletableFuture<>();

        Attempt attempt = attempt(replaced, copy -> {
            if (!replaced) {
                copy.save("late", 7);
            }
            LedgerCopy stays = replaced ? copy : older;
            CompletableFuture.runAsync(() -> commit.complete(catchThrowable(() ->
                    stays.saveInTransaction("gold", 3, () -> {
                        staged.countDown();
                        await(ended);
                    }))));
            await(staged);
        });
        LedgerCopy stays = replaced ? attempt.newer : older;
        assertThat(warnings).singleElement().asString().contains("ledger_account").contains("late");
        assertThat(stays.unreadable()).containsExactly("late");
        assertThatThrownBy(() -> stays.save("late", 1)).isInstanceOf(DataAccessException.class);
        ended.countDown();

        assertThat(commit.get(30, TimeUnit.SECONDS)).isNull();
        assertThat(stays.trades("gold")).isEqualTo(3);
        LedgerCopy restarted = afterRestart();
        assertThat(restarted.trades("gold")).isEqualTo(3);
        assertThat(restarted.trades("late")).isEqualTo(7);
    }

    @Test
    void aCopyFromTheSameClassLoaderKeepsUsingTheSameRows() throws Exception {
        ClassLoader loader = newLoader(MODULE_PACKAGE);
        LedgerCopy older = (LedgerCopy) copy(loader, CURRENT, "1.0.0", copy -> true, copy -> copy.save("hook", 5), NOTHING);
        assertThat(plugins.register((UltiToolsPlugin) older)).isTrue();
        older.save("gold", 2);
        LedgerCopy newer = (LedgerCopy) copy(loader, CURRENT, "2.0.0", copy -> {
            copy.save("gold", 3);
            return true;
        }, NOTHING, NOTHING);

        assertThat(plugins.register((UltiToolsPlugin) newer)).isTrue();

        assertThat(newer.trades("hook")).isEqualTo(5);
        newer.save("gold", 4);
        assertThat(afterRestart().trades("gold")).isEqualTo(4);
    }

    /** Unchanged by #1981: two entity classes of one copy each keep their own rows in memory. */
    @Test
    void twoEntityClassesOfOneCopyForOneTableAreNotLinked() throws Exception {
        LedgerCopy only = running(NOTHING);
        only.save("gold", 2);
        flush();
        assertThat(only.tradesInOtherView("gold")).isEqualTo(2);

        only.save("gold", 3);

        assertThat(only.tradesInOtherView("gold")).isEqualTo(2);
        assertThat(afterRestart().trades("gold")).isEqualTo(3);
    }

    // ===== Helpers =====

    private void use(String type) {
        if ("sqlite".equals(type)) {
            sqlite = true;
            openStore();
        }
    }

    private boolean sqlite;

    @Override
    void openStore() {
        if (sqlite) {
            store = new SQLiteDataStore();
            when(framework.getDataStore()).thenReturn(store);
        } else {
            super.openStore();
        }
    }

    private LedgerCopy running(Script.Consumer onUnregister) throws Exception {
        return running(onUnregister, NOTHING);
    }

    private LedgerCopy running(Script.Consumer onUnregister, Script.Consumer preDestroy) throws Exception {
        UltiToolsPlugin module = copy(CURRENT, "1.0.0", copy -> true, onUnregister, preDestroy);
        assertThat(plugins.register(module)).isTrue();
        return (LedgerCopy) module;
    }

    private LedgerCopy replace(Script.Consumer start) throws Exception {
        return replace(CURRENT, start);
    }

    /** Replaces the running copy with one that does {@code start} and then starts. */
    private LedgerCopy replace(String main, Script.Consumer start) throws Exception {
        UltiToolsPlugin module = register(main, start, true);
        assertThat(plugins.getPluginList()).containsExactly(module);
        return (LedgerCopy) module;
    }

    /** A copy that did something and then started or not. */
    private record Attempt(LedgerCopy newer) { }

    private Attempt attempt(boolean starts, Script.Consumer start) throws Exception {
        return new Attempt((LedgerCopy) register(CURRENT, start, starts));
    }

    /** Registers a copy that does {@code start} and then refuses to start. */
    private void refuse(String main, Script.Consumer start) throws Exception {
        UltiToolsPlugin module = register(main, start, false);
        assertThat(plugins.getPluginList()).hasSize(1).doesNotContain(module);
    }

    private UltiToolsPlugin register(String main, Script.Consumer start, boolean starts) throws Exception {
        Throwable[] failure = new Throwable[1];
        UltiToolsPlugin module = copy(main, "2.0.0", copy -> {
            failure[0] = catchThrowable(() -> start.accept(copy));
            return starts;
        }, NOTHING, NOTHING);
        assertThat(plugins.register(module)).isEqualTo(starts);
        assertThat(failure[0]).as("what the new copy did while it started").isNull();
        return module;
    }

    private UltiToolsPlugin copy(String main, String version, Predicate<LedgerCopy> start, Script.Consumer onUnregister,
            Script.Consumer preDestroy) throws Exception {
        return copy(newLoader(MODULE_PACKAGE), main, version, start, onUnregister, preDestroy);
    }

    private UltiToolsPlugin copy(ClassLoader loader, String main, String version, Predicate<LedgerCopy> start,
            Script.Consumer onUnregister, Script.Consumer preDestroy) throws Exception {
        return (UltiToolsPlugin) loader.loadClass(main).getDeclaredConstructor(String.class, String.class, Script.class)
                .newInstance(folder.toString(), version, new Script(start, onUnregister, preDestroy));
    }

    /** Stops the server without unload hooks changing anything more, and starts a copy over a new store. */
    private LedgerCopy afterRestart() throws Exception {
        restart();
        return running(NOTHING);
    }

    /** What a server would read if this one died now: a new store recovers a copy of the files. */
    private int tradesAfterACrashNow(String id) throws IOException {
        Path source = folder.resolve("jsonDB");
        Path target = Files.createTempDirectory(folder, "crashed");
        try (var files = Files.walk(source)) {
            for (Path file : (Iterable<Path>) files::iterator) {
                Path copied = target.resolve(source.relativize(file).toString());
                if (Files.isDirectory(file)) {
                    Files.createDirectories(copied);
                } else {
                    Files.copy(file, copied);
                }
            }
        }
        var scope = new DataScope("Ledger", framework.getDataFolder(), Set.of(Account.class));
        return new JsonStore(target.toString()).getOperator(scope, Account.class).getById(id).getTrades();
    }

    private void flush() {
        store.destroyAllOperators();
    }

    private static void save(LedgerCopy copy, String id, int trades, boolean transaction) {
        if (transaction) {
            copy.saveInTransaction(id, trades, () -> { /* Commit at once. */ });
        } else {
            copy.save(id, trades);
        }
    }

    private Path row(String id) {
        return folder.resolve("jsonDB/Ledger/ledger_account").resolve(id + ".json");
    }

    private void writeRow(String table, String id, String json) throws IOException {
        Path directory = Files.createDirectories(folder.resolve("jsonDB/Ledger").resolve(table));
        Files.writeString(directory.resolve(id + ".json"), json);
    }

    private int storedNumber(String id, String field) throws IOException {
        return JsonParser.parseString(Files.readString(row(id))).getAsJsonObject().get(field).getAsInt();
    }

    /** No checkpoint succeeds while a file stands where the journal directory belongs. */
    private void blockJournal() throws IOException {
        Path journal = folder.resolve("jsonDB/Ledger/.ultitools-journal");
        if (Files.exists(journal)) {
            Files.move(journal, journal.resolveSibling("journal-aside"));
        }
        Files.createDirectories(journal.getParent());
        Files.writeString(journal, "not a directory");
    }

    private void blockJournalUnchecked() {
        try {
            blockJournal();
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    private void unblockJournal() throws IOException {
        Path journal = folder.resolve("jsonDB/Ledger/.ultitools-journal");
        Files.delete(journal);
        if (Files.exists(journal.resolveSibling("journal-aside"))) {
            Files.move(journal.resolveSibling("journal-aside"), journal);
        }
    }

    private static void onAnotherThread(Runnable work) {
        CompletableFuture.runAsync(work).join();
    }

    private static void await(CountDownLatch latch) {
        try {
            assertThat(latch.await(30, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException interrupted) {
            throw new IllegalStateException(interrupted);
        }
    }
}
