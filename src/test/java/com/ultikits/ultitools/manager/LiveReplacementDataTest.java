package com.ultikits.ultitools.manager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.Mockito.when;

import com.ultikits.testfixtures.livereplacement.LedgerCopy;
import com.ultikits.testfixtures.livereplacement.LedgerCopy.Hook;
import com.ultikits.testfixtures.livereplacement.LedgerCopy.Script;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.exceptions.DataAccessException;
import com.ultikits.ultitools.interfaces.impl.data.json.JsonCheckpointProbe;
import com.ultikits.ultitools.interfaces.impl.data.json.JsonStore;
import com.ultikits.ultitools.interfaces.impl.data.sqlite.SQLiteDataStore;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Predicate;
import org.bukkit.Bukkit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * What both copies of a module store while one replaces the other at run time (#1981): they share the rows of a table,
 * and the last save of a field counts. Every case is checked in the running server and again after a restart, which
 * reads the files with a new store. The cases that name a storage type give the same result on each of them.
 */
@Timeout(60)
class LiveReplacementDataTest extends LiveReplacementTestBase {
    private static final String MODULE_PACKAGE = "com.ultikits.testfixtures.livereplacement.ledger";
    private static final String CURRENT = MODULE_PACKAGE + ".LedgerModule";
    /** A version with one more field in the same table. */
    private static final String EXTENDED = MODULE_PACKAGE + "plus.LedgerModule";
    /** A version that renamed one field and can only read numbers in another one. */
    private static final String REFORMATTED = MODULE_PACKAGE + "next.LedgerModule";
    private static final Script.Consumer NOTHING = copy -> { /* Nothing to do. */ };

    private JsonCheckpointProbe checkpoints;
    private boolean sqlite;

    @BeforeEach
    void observe() {
        checkpoints = new JsonCheckpointProbe(folder.resolve("jsonDB/Ledger"));
    }

    @AfterEach
    void stopObserving() {
        Hook.reset();
        checkpoints.close();
        assertThat(checkpoints.repeatedRows()).as("rows that one checkpoint wrote twice").isEmpty();
    }

    // ===== The new copy starts =====

    @ParameterizedTest
    @ValueSource(strings = {"json", "sqlite"})
    void theNewCopyStartsFromWhatTheOldOneHasNotFlushed(String type) throws Exception {
        use(type);
        running(NOTHING).save("gold", 2);

        LedgerCopy newer = replace(copy -> copy.save("gold", copy.trades("gold") + 1));

        for (LedgerCopy copy : both(newer, CURRENT)) {
            assertThat(copy.trades("gold")).isEqualTo(3);
        }
    }

    /** The row's file still exists when the new copy opens the table. */
    @ParameterizedTest
    @CsvSource({"json,false", "json,true", "sqlite,false", "sqlite,true"})
    void aRowTheOldCopyDeletedBeforeTheLastFlushStaysDeleted(String type, boolean transaction) throws Exception {
        use(type);
        LedgerCopy older = running(NOTHING);
        older.save("gone", 1);
        flush();
        if (transaction) {
            older.deleteInTransaction("gone");
        } else {
            older.delete("gone");
        }

        LedgerCopy newer = replace(copy -> {
            assertThat(copy.trades("gone")).isNull();
            assertThat(older.trades("gone")).isNull();
        });
        flush();

        for (LedgerCopy copy : both(newer, CURRENT)) {
            assertThat(copy.trades("gone")).isNull();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"json", "sqlite"})
    void theNewCopySeesAtOnceWhatTheOldOneStoresOnAnotherThread(String type) throws Exception {
        use(type);
        LedgerCopy older = running(NOTHING);
        older.save("gold", 2);
        flush();

        LedgerCopy newer = replace(copy -> {
            assertThat(copy.trades("gold")).isEqualTo(2);
            onAnotherThread(() -> {
                older.save("gold", 3);
                older.save("iron", 4);
                older.saveInTransaction("coal", 5, () -> { /* Commit at once. */ });
            });
            assertThat(copy.trades("gold")).isEqualTo(3);
            assertThat(copy.trades("iron")).isEqualTo(4);
            assertThat(copy.trades("coal")).isEqualTo(5);
        });

        for (LedgerCopy copy : both(newer, CURRENT)) {
            assertThat(copy.trades("gold")).isEqualTo(3);
            assertThat(copy.trades("iron")).isEqualTo(4);
            assertThat(copy.trades("coal")).isEqualTo(5);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"json", "sqlite"})
    void theNewCopyKeepsWhatTheOldOneSavesWhileItIsUnloaded(String type) throws Exception {
        use(type);
        running(copy -> copy.save("hook", 5), copy -> copy.save("bean", 6)).save("hook", 1);
        flush();

        LedgerCopy newer = replace(copy -> copy.save("own", 1));
        assertThat(newer.trades("hook")).isEqualTo(5);
        assertThat(newer.trades("bean")).isEqualTo(6);
        newer.save("own", 2);
        flush();
        newer.save("own", 3);

        for (LedgerCopy copy : both(newer, CURRENT)) {
            assertThat(copy.trades("hook")).isEqualTo(5);
            assertThat(copy.trades("bean")).isEqualTo(6);
            assertThat(copy.trades("own")).isEqualTo(3);
        }
    }

    /** The old copy uses the table for the first time while it is unloaded, after the new one has opened it. */
    @Test
    void aTableOnlyTheNewCopyHasOpenedTakesInWhatTheOldOneStoresLater() throws Exception {
        running(copy -> copy.archive("late", 300));

        LedgerCopy newer = replace(copy -> copy.archive("own", 1));

        assertThat(newer.archiveIfAbsent("late", 5)).isEqualTo(300);
        for (LedgerCopy copy : both(newer, CURRENT)) {
            assertThat(copy.archived("late")).isEqualTo(300);
            assertThat(copy.archived("own")).isEqualTo(1);
        }
    }

    // ===== Both copies change the same row =====

    @ParameterizedTest
    @ValueSource(strings = {"json", "sqlite"})
    void theOldCopysLaterSaveOfARowItReadBeforeCounts(String type) throws Exception {
        use(type);
        Object[] held = new Object[1];
        LedgerCopy older = running(copy -> copy.saveHeld(held[0], 2));
        older.save("gold", 2);
        flush();
        held[0] = older.hold("gold");

        LedgerCopy newer = replace(copy -> copy.save("gold", 10));

        for (LedgerCopy copy : both(newer, CURRENT)) {
            assertThat(copy.trades("gold")).isEqualTo(2);
        }
    }

    @ParameterizedTest
    @CsvSource({"json,false", "json,true", "sqlite,false", "sqlite,true"})
    void aFieldOnlyTheNewCopyHasOutlivesASaveByTheOldOne(String type, boolean oneColumn) throws Exception {
        use(type);
        running(copy -> {
            if (oneColumn) {
                copy.updateTrades("gold", 7);
            } else {
                copy.save("gold", 7);
            }
        }).save("gold", 2);
        flush();

        LedgerCopy newer = replace(EXTENDED, copy -> copy.saveCoins("gold", 500));

        for (LedgerCopy copy : both(newer, EXTENDED)) {
            assertThat(copy.trades("gold")).isEqualTo(7);
            assertThat(copy.coins("gold")).isEqualTo(500);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"json", "sqlite"})
    void aRowTheOldCopyDeletesAndInsertsAgainHoldsNothingOfTheNewCopys(String type) throws Exception {
        use(type);
        running(copy -> copy.replaceInTransaction("gold")).save("gold", 2);
        flush();

        LedgerCopy newer = replace(EXTENDED, copy -> copy.saveCoins("gold", 500));

        for (LedgerCopy copy : both(newer, EXTENDED)) {
            assertThat(copy.trades("gold")).isEqualTo(2);
            assertThat(copy.coins("gold")).isZero();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"json", "sqlite"})
    void aConstantTheOldCopyDoesNotKnowOutlivesItsUpdateOfAnotherColumn(String type) throws Exception {
        use(type);
        running(copy -> copy.updateTrades("gold", 7)).save("gold", 2);
        flush();

        LedgerCopy newer = replace(EXTENDED, copy -> copy.saveGrade("gold", "DIAMOND"));

        for (LedgerCopy copy : both(newer, EXTENDED)) {
            assertThat(copy.trades("gold")).isEqualTo(7);
            assertThat(copy.grade("gold")).isEqualTo("DIAMOND");
        }
    }

    /** A still later version has another default value, and must not apply it to this row. */
    @ParameterizedTest
    @ValueSource(strings = {"json", "sqlite"})
    void theDefaultValueOfANewFieldIsStoredWithTheRow(String type) throws Exception {
        use(type);
        running(NOTHING).save("gold", 2);
        flush();

        LedgerCopy newer = replace(EXTENDED, copy -> copy.saveUnchanged("gold"));

        for (LedgerCopy copy : both(newer, EXTENDED)) {
            assertThat(copy.livesInLaterVersion("gold")).isEqualTo(3);
        }
    }

    /** The new version reads the field under its old name too. */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aRenamedFieldHoldsWhatEitherCopyStoredLast(boolean oneColumn) throws Exception {
        running(copy -> {
            assertThat(copy.trades("gold")).isEqualTo(2);
            if (oneColumn) {
                copy.updateTrades("gold", 7);
            } else {
                copy.save("gold", 7);
            }
        }).save("gold", 2);
        flush();

        LedgerCopy newer = replace(REFORMATTED, copy -> {
            assertThat(copy.trades("gold")).isEqualTo(2);
            copy.save("gold", 10);
            assertThat(copy.trades("gold")).isEqualTo(10);
        });

        assertThat(newer.trades("gold")).isEqualTo(7);
        LedgerCopy restarted = afterRestart(REFORMATTED);
        assertThat(restarted.trades("gold")).isEqualTo(7);
        restarted.save("gold", 12);
        assertThat(afterRestart(REFORMATTED).trades("gold")).isEqualTo(12);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void noChangeIsLostWhenBothCopiesAddToOneRow(boolean transaction) throws Exception {
        LedgerCopy older = running(NOTHING);
        older.save("gold", 0);
        flush();
        Consumer<LedgerCopy> add = copy -> {
            for (int i = 0; i < 500; i++) {
                if (transaction) {
                    copy.addTradeInTransaction("gold");
                } else {
                    copy.addTradeWithModify("gold");
                }
            }
        };

        LedgerCopy newer = replace(copy -> CompletableFuture.allOf(
                CompletableFuture.runAsync(() -> add.accept(older)),
                CompletableFuture.runAsync(() -> add.accept(copy))).join());

        for (LedgerCopy copy : both(newer, CURRENT)) {
            assertThat(copy.trades("gold")).isEqualTo(1000);
        }
    }

    // ===== The old copy has a transaction open when the new one opens the table =====

    @Test
    void theNewCopyOpensATableOnceTheOldCopysTransactionHasEnded() throws Exception {
        LedgerCopy older = running(NOTHING);
        older.save("gold", 2);
        flush();
        CountDownLatch opening = new CountDownLatch(1);
        checkpoints.onNextLockWait(opening::countDown);
        CompletableFuture<Void> commit = openTransaction(older, 5, opening);

        LedgerCopy newer = replace(EXTENDED, copy -> {
            assertThat(copy.trades("gold")).isEqualTo(5);
            copy.saveCoins("gold", 500);
        });
        commit.get(30, TimeUnit.SECONDS);

        for (LedgerCopy copy : both(newer, EXTENDED)) {
            assertThat(copy.trades("gold")).isEqualTo(5);
            assertThat(copy.coins("gold")).isEqualTo(500);
        }
    }

    @Test
    void theNewCopyIsRefusedWhenTheOldCopysTransactionStaysOpen() throws Exception {
        JsonCheckpointProbe.limitLockWait((JsonStore) store, 200);
        LedgerCopy older = running(NOTHING);
        older.save("gold", 2);
        flush();
        CountDownLatch refused = new CountDownLatch(1);
        CompletableFuture<Void> commit = openTransaction(older, 5, refused);

        List<String> log = new CopyOnWriteArrayList<>();
        Bukkit.getLogger().setFilter(entry -> log.add(entry.getMessage()));
        assertThat(plugins.register(copy(CURRENT, "2.0.0", copy -> true, NOTHING, NOTHING))).isFalse();
        Bukkit.getLogger().setFilter(null);
        refused.countDown();
        assertThat(log).filteredOn(line -> line.contains("JSON table 'ledger_account' could not be opened"))
                .singleElement().asString()
                .contains("another copy of this module, usually the running version", "The running version keeps working",
                        "Try the update again later or restart the server")
                .doesNotContain("JSON write failed");
        commit.get(30, TimeUnit.SECONDS);

        assertThat(plugins.getPluginList()).containsExactly((UltiToolsPlugin) older);
        older.save("iron", 4);
        for (LedgerCopy copy : both(older, CURRENT)) {
            assertThat(copy.trades("gold")).isEqualTo(5);
            assertThat(copy.trades("iron")).isEqualTo(4);
        }
    }

    // ===== The new copy does not start =====

    @ParameterizedTest
    @CsvSource({"json,false", "json,true", "sqlite,false", "sqlite,true"})
    void theOldCopySeesTheChangeOfACopyThatFailsToStart(String type, boolean transaction) throws Exception {
        use(type);
        LedgerCopy older = running(NOTHING);
        older.save("gold", 2);
        flush();

        refuse(CURRENT, copy -> save(copy, "gold", 99, transaction));

        for (LedgerCopy copy : both(older, CURRENT)) {
            assertThat(copy.trades("gold")).isEqualTo(99);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"json", "sqlite"})
    void theOldCopySeesWhichRowsACopyThatFailsToStartDeletedAndInserted(String type) throws Exception {
        use(type);
        LedgerCopy older = running(NOTHING);
        older.save("a", 2);
        flush();

        refuse(CURRENT, copy -> {
            copy.delete("a");
            copy.save("b", 3);
        });

        for (LedgerCopy copy : both(older, CURRENT)) {
            assertThat(copy.trades("a")).isNull();
            assertThat(copy.trades("b")).isEqualTo(3);
        }
    }

    @Test
    void theOldCopysFieldKeepsItsValueWhenACopyThatRenamedItFailsToStart() throws Exception {
        LedgerCopy older = running(NOTHING);
        older.save("gold", 2);
        flush();

        refuse(REFORMATTED, copy -> copy.save("gold", 99));

        for (LedgerCopy copy : both(older, CURRENT)) {
            assertThat(copy.trades("gold")).isEqualTo(2);
        }
    }

    // ===== Rows that the new copy cannot read =====

    /** The new copy could not read the row when it opened the table. */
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
        flush();

        LedgerCopy newer = replace(REFORMATTED, copy -> {
            assertThat(copy.trades("gold")).isNull();
            assertThat(copy.unreadable()).containsExactly("gold");
        });

        assertThat(newer.unreadable()).isEmpty();
        assertThat(newer.trades("gold")).isEqualTo(repaired ? 2 : null);
        newer.save("gold", 4);
        for (LedgerCopy copy : both(newer, REFORMATTED)) {
            assertThat(copy.trades("gold")).isEqualTo(4);
            assertThat(copy.unreadable()).isEmpty();
        }
    }

    @Test
    void aRowTheNewCopyCanNoLongerReadIsNeitherShownNorOverwritten() throws Exception {
        running(copy -> copy.saveNote("gold", "not a number")).save("gold", 2);
        flush();

        LedgerCopy newer = replace(REFORMATTED, copy -> assertThat(copy.trades("gold")).isEqualTo(2));

        assertThat(newer.trades("gold")).isNull();
        assertThat(newer.unreadable()).containsExactly("gold");
        assertThatThrownBy(() -> newer.save("gold", 1)).isInstanceOf(DataAccessException.class);
        assertThat(afterRestart(CURRENT).trades("gold")).isEqualTo(2);
    }

    /** Module code reads a row of the other copy. It runs without any lock of the storage layer. */
    @Test
    void moduleCodeThatReadsARowCanWaitForAnotherReader() throws Exception {
        LedgerCopy older = running(copy -> copy.saveNote("gold", "12"));
        older.save("gold", 2);
        LedgerCopy[] started = new LedgerCopy[1];
        List<String> seen = new CopyOnWriteArrayList<>();
        LedgerCopy newer = replace(REFORMATTED, copy -> started[0] = copy);
        newer.save("iron", 4);
        Hook.READ_NOTE.does(() -> {
            if (seen.isEmpty()) {
                seen.add("reading");
                seen.add(CompletableFuture.supplyAsync(() -> "" + started[0].trades("iron"))
                        .orTimeout(5, TimeUnit.SECONDS).join());
            }
        });

        assertThat(newer.trades("gold")).isEqualTo(2);
        assertThat(seen).containsExactly("reading", "4");
    }

    @Test
    void aClassOfTheNewCopyThatCannotBeInitializedLosesNothing() throws Exception {
        LedgerCopy older = running(NOTHING);
        older.archive("gold", 7);

        LedgerCopy newer = replace(REFORMATTED, copy -> {
            Hook.INITIALIZE_ARCHIVE.does(() -> {
                throw new IllegalStateException("a class of an optional plugin is missing");
            });
            assertThat(copy.archived("gold")).isNull();
            assertThat(older.archived("gold")).isEqualTo(7);
        });

        assertThat(newer.archived("gold")).isNull();
        assertThat(afterRestart(CURRENT).archived("gold")).isEqualTo(7);
    }

    // ===== The disk fails, or a checkpoint is running =====

    @Test
    void theLaterChangeCountsAfterAFlushThatFailed() throws Exception {
        running(copy -> copy.save("gold", 5), copy -> blockJournal()).save("gold", 2);

        LedgerCopy newer = replace(NOTHING);
        assertThat(newer.trades("gold")).isEqualTo(5);
        newer.save("gold", 8);
        unblockJournal();
        flush();

        for (LedgerCopy copy : both(newer, CURRENT)) {
            assertThat(copy.trades("gold")).isEqualTo(8);
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void theOtherCopysChangeWhileACheckpointIsWrittenIsKept(boolean transaction) throws Exception {
        LedgerCopy older = running(NOTHING);
        older.save("gold", 2);
        flush();

        LedgerCopy newer = replace(copy -> {
            older.save("gold", 5);
            checkpoints.onNextCapture(() -> save(copy, "gold", 8, transaction));
            flush();
            assertThat(checkpoints.isWaiting()).isFalse();
            assertThat(older.trades("gold")).isEqualTo(8);
        });

        for (LedgerCopy copy : both(newer, CURRENT)) {
            assertThat(copy.trades("gold")).isEqualTo(8);
        }
    }

    // ===== Other combinations of copies and classes =====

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

        for (LedgerCopy copy : both(newer, CURRENT)) {
            assertThat(copy.trades("hook")).isEqualTo(5);
            assertThat(copy.trades("gold")).isEqualTo(3);
        }
    }

    @Test
    void aCopyThatRegistersAnEvenNewerOneSharesItsRowsWithBoth() throws Exception {
        LedgerCopy older = running(NOTHING);
        older.save("gold", 2);
        flush();
        LedgerCopy[] newest = new LedgerCopy[1];

        UltiToolsPlugin middle = copy(CURRENT, "2.0.0", copy -> {
            copy.save("gold", copy.trades("gold") + 1);
            newest[0] = nested(third -> {
                third.save("gold", third.trades("gold") + 1);
                assertThat(older.trades("gold")).isEqualTo(4);
                assertThat(copy.trades("gold")).isEqualTo(4);
            });
            return true;
        }, NOTHING, NOTHING);
        plugins.register(middle);

        for (LedgerCopy copy : List.of(older, (LedgerCopy) middle, newest[0], afterRestart(CURRENT))) {
            assertThat(copy.trades("gold")).isEqualTo(4);
        }
    }

    @Test
    void twoEntityClassesOfOneModuleShareTheRowsOfTheirTable() throws Exception {
        LedgerCopy only = running(NOTHING);
        only.save("gold", 2);
        only.saveNote("gold", "kept");
        assertThat(only.tradesInOtherView("gold")).isEqualTo(2);

        only.saveInOtherView("gold", 3, "remark");
        assertThat(only.trades("gold")).isEqualTo(3);
        only.save("gold", 4);

        for (LedgerCopy copy : both(only, CURRENT)) {
            assertThat(copy.tradesInOtherView("gold")).isEqualTo(4);
            assertThat(copy.remark("gold")).isEqualTo("remark");
            }
    }

    // ===== Helpers =====

    private void use(String type) {
        if ("sqlite".equals(type)) {
            sqlite = true;
            openStore();
        }
    }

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

    /** Registers a copy that does {@code start} and then refuses to start. */
    private void refuse(String main, Script.Consumer start) throws Exception {
        UltiToolsPlugin module = register(main, start, false);
        assertThat(plugins.getPluginList()).hasSize(1).doesNotContain(module);
    }

    /** Registers a copy while another one is starting. */
    private LedgerCopy nested(Script.Consumer start) {
        try {
            return (LedgerCopy) register(CURRENT, "3.0.0", start, true);
        } catch (Exception failure) {
            throw new IllegalStateException(failure);
        }
    }

    private UltiToolsPlugin register(String main, Script.Consumer start, boolean starts) throws Exception {
        return register(main, "2.0.0", start, starts);
    }

    private UltiToolsPlugin register(String main, String version, Script.Consumer start, boolean starts)
            throws Exception {
        Throwable[] failure = {new AssertionError("the copy was not asked to start")};
        UltiToolsPlugin module = copy(main, version, copy -> {
            failure[0] = catchThrowable(() -> start.accept(copy));
            return starts;
        }, NOTHING, NOTHING);
        boolean registered = plugins.register(module);
        assertThat(failure[0]).as("what the new copy did while it started").isNull();
        assertThat(registered).isEqualTo(starts);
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

    /** {@code copy} as it runs now, and then a copy of {@code main} that starts after a restart. */
    private Iterable<LedgerCopy> both(LedgerCopy copy, String main) {
        return () -> new Iterator<>() {
            private int given;

            @Override
            public boolean hasNext() {
                return given < 2;
            }

            @Override
            public LedgerCopy next() {
                given++;
                try {
                    return given == 1 ? copy : afterRestart(main);
                } catch (Exception failure) {
                    throw new IllegalStateException(failure);
                }
            }
        };
    }

    /** Stops the server and starts a copy of {@code main} over a new store. */
    private LedgerCopy afterRestart(String main) throws Exception {
        restart();
        UltiToolsPlugin module = copy(main, "9.0.0", copy -> true, NOTHING, NOTHING);
        assertThat(plugins.register(module)).isTrue();
        return (LedgerCopy) module;
    }

    /** Lets the old copy save in a transaction on another thread, which commits after {@code end} or two seconds. */
    private static CompletableFuture<Void> openTransaction(LedgerCopy copy, int trades, CountDownLatch end)
            throws InterruptedException {
        CountDownLatch staged = new CountDownLatch(1);
        CompletableFuture<Void> commit = CompletableFuture.runAsync(() -> copy.saveInTransaction("gold", trades, () -> {
            staged.countDown();
            try {
                end.await(2, TimeUnit.SECONDS);
            } catch (InterruptedException interrupted) {
                throw new IllegalStateException(interrupted);
            }
        }));
        assertThat(staged.await(30, TimeUnit.SECONDS)).isTrue();
        return commit;
    }

    /** Runs a checkpoint of the JSON store, as the periodic flush does. */
    private void flush() {
        if (!sqlite) {
            store.destroyAllOperators();
        }
    }

    private static void save(LedgerCopy copy, String id, int trades, boolean transaction) {
        if (transaction) {
            copy.saveInTransaction(id, trades, () -> { /* Commit at once. */ });
        } else {
            copy.save(id, trades);
        }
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
}
