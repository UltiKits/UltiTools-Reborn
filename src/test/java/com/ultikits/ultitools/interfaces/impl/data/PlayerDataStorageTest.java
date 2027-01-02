package com.ultikits.ultitools.interfaces.impl.data;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Predicate;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import org.bukkit.plugin.IllegalPluginAccessException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockbukkit.mockbukkit.MockBukkit;

import com.ultikits.testfixtures.playerdata.TradeSettings;
import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.annotations.Column;
import com.ultikits.ultitools.annotations.Table;
import com.ultikits.ultitools.entities.InsertResult;
import com.ultikits.ultitools.entities.ModifyResult;
import com.ultikits.ultitools.exceptions.DataAccessException;
import com.ultikits.ultitools.exceptions.ErrorCode;
import com.ultikits.ultitools.interfaces.DataOperator;
import com.ultikits.ultitools.interfaces.impl.data.json.SimpleJsonDataOperator;
import com.ultikits.ultitools.interfaces.impl.data.mysql.MysqlDataOperator;
import com.ultikits.ultitools.interfaces.impl.data.sqlite.SQLiteDataOperator;
import com.ultikits.ultitools.playerdata.PlayerData;
import com.ultikits.ultitools.playerdata.internal.HostPlayerData;
import com.ultikits.ultitools.scheduling.ManualScheduler;
import com.ultikits.ultitools.scheduling.Scheduler;
import com.ultikits.ultitools.scheduling.TaskContext;
import com.ultikits.ultitools.utils.MockBukkitHelper;
import com.zaxxer.hikari.HikariDataSource;

/** Player data on JSON, real SQLite and, when configured, real MySQL (#1851). */
@Timeout(60)
@ExtendWith(MockBukkitHelper.ServerStateExtension.class)
@DisplayName("Player data keeps one stored row per online player (#1851)")
class PlayerDataStorageTest {
    private static final UUID ALICE = new UUID(7, 1);
    private static final UUID BOB = new UUID(7, 2);
    /** Not shared with another test class: the real-MySQL job runs them at the same time in one database. */
    private static final String WALLETS = "player_data_wallet";

    @Table(WALLETS)
    public static class Wallet extends BaseDataEntity<String> {
        private static final long serialVersionUID = 1L;
        @Column("cash")
        private long cash;
        @Column("note")
        private String note;

        private Wallet() {
            // Creates the row of a player who has none, and reads stored ones.
        }

        private Wallet(UUID player, long cash) {
            setId(player.toString());
            this.cash = cash;
        }

        public long getCash() {
            return cash;
        }

        public void setCash(long cash) {
            this.cash = cash;
        }

        public String getNote() {
            return note;
        }

        public void setNote(String note) {
            this.note = note;
        }
    }

    /** A second table of the same host. Its operator is the wallets' own, so both change the same rows. */
    public static class Savings extends Wallet {
        private static final long serialVersionUID = 1L;

        private Savings() {
            // Creates the row of a player who has none, and reads stored ones.
        }
    }

    /** Opens player data over a test's operator, as a module's {@code getDataOperator} would. */
    private static HostPlayerData host(Scheduler scheduler, DataOperator<?> operator) {
        return new HostPlayerData(scheduler, new HostPlayerData.Operators() {
            @Override
            @SuppressWarnings("unchecked")
            public <T extends BaseDataEntity<String>> DataOperator<T> open(Class<T> entity) {
                return (DataOperator<T>) operator;
            }
        });
    }

    private static DataAccessException outage() {
        return new DataAccessException(ErrorCode.DATA_OPERATION_FAILED, "storage is down");
    }

    @SuppressWarnings("PMD.AbstractClassWithoutAbstractMethod")
    abstract static class Contract {
        private static final AtomicInteger TESTS = new AtomicInteger();
        private final int test = TESTS.incrementAndGet();
        /** What this test's own hosts logged. */
        final List<LogRecord> logged = new ArrayList<>();
        private final Logger logger = Logger.getLogger("com.ultikits.ultitools.playerdata.internal.StoredPlayerData");
        private final Handler capture = new Handler() {
            @Override
            public void publish(LogRecord entry) {
                // An earlier test's storage work may end, and log, only now. Every line names its owner.
                if (entry.getMessage().contains(mark(test))) {
                    synchronized (logged) {
                        logged.add(entry);
                    }
                }
            }

            @Override
            public void flush() {
                // Nothing is buffered.
            }

            @Override
            public void close() {
                // Nothing to release.
            }
        };
        ManualScheduler.Engine clock;
        /** The backend's own operator, as another writer uses it. */
        DataOperator<Wallet> stored;
        /** What the player data uses. Tests make single calls fail or interleave. */
        DataOperator<Wallet> seen;
        HostPlayerData host;
        PlayerData<Wallet> wallets;

        private static String mark(int test) {
            return "[test " + test + "]";
        }

        /** An owner name that no other test uses. The log of this test takes only lines of such owners. */
        String owner(String name) {
            return name + mark(test);
        }

        @SuppressWarnings("unchecked")
        void openWith(DataOperator<Wallet> operator) {
            stored = operator;
            // The backend's own type, because player data treats SQLite differently.
            seen = mock((Class<DataOperator<Wallet>>) operator.getClass(), delegatesTo(operator));
            clock = new ManualScheduler.Engine();
            host = host(clock.scheduler(owner("Fixture")), seen);
            wallets = host.of(Wallet.class);
            logger.addHandler(capture);
        }

        @AfterEach
        void closeHost() {
            logger.removeHandler(capture);
            host.close(Duration.ofMillis(1));
            clock.close();
        }

        /** Runs every async task that is due, on the clock's async thread. */
        void settle() {
            clock.elapseAsync(Duration.ZERO);
        }

        void join(UUID player) {
            host.joined(player);
            settle();
        }

        <R> R await(CompletableFuture<R> future) throws Exception {
            settle();
            return future.get(30, TimeUnit.SECONDS);
        }

        void store(UUID player, long cash) {
            stored.insert(new Wallet(player, cash));
        }

        long storedCash(UUID player) {
            return stored.getById(player.toString()).getCash();
        }

        CompletableFuture<ModifyResult> add(UUID player, long amount) {
            return wallets.change(player, row -> {
                row.setCash(row.getCash() + amount);
                return true;
            });
        }

        @Test
        void tellsNotLoadedFromNoRowFromARow() {
            store(ALICE, 100);
            assertThat(wallets.get(ALICE).isLoaded()).isFalse();
            host.joined(ALICE);
            host.joined(BOB);
            assertThat(wallets.get(ALICE).isLoaded()).isFalse();
            assertThat(wallets.get(ALICE).row()).isEmpty();
            verify(seen, never()).getById(any());

            settle();

            assertThat(wallets.get(ALICE).isLoaded()).isTrue();
            assertThat(wallets.get(ALICE).row()).get().extracting(Wallet::getCash).isEqualTo(100L);
            assertThat(wallets.get(BOB).isLoaded()).isTrue();
            assertThat(wallets.get(BOB).row()).isEmpty();
        }

        @Test
        void quittingDropsTheCopyAndReadingItNeverTouchesStorage() {
            store(ALICE, 100);
            join(ALICE);
            for (int tick = 0; tick < 20; tick++) {
                wallets.get(ALICE);
            }
            verify(seen, times(1)).getById(any());

            host.left(ALICE);

            assertThat(wallets.get(ALICE).isLoaded()).isFalse();
            assertThat(wallets.get(ALICE).row()).isEmpty();
        }

        @Test
        void aLoadThatEndsAfterThePlayerLeftIsIgnored() {
            store(ALICE, 100);
            doAnswer(call -> {
                host.left(ALICE);
                return stored.getById(call.getArgument(0));
            }).when(seen).getById(any());

            join(ALICE);

            assertThat(wallets.get(ALICE).isLoaded()).isFalse();
        }

        /** The first visit's read ends in the second visit and must not count as that visit's load. */
        @Test
        void aLoadThatEndsAfterThePlayerRejoinedIsIgnored() {
            store(ALICE, 100);
            AtomicInteger reads = new AtomicInteger();
            List<Boolean> loadedBeforeSecondRead = new ArrayList<>();
            doAnswer(call -> {
                if (reads.incrementAndGet() == 1) {
                    Wallet old = stored.getById(call.getArgument(0));
                    host.left(ALICE);
                    host.joined(ALICE);
                    stored.update("cash", 7, ALICE.toString());
                    return old;
                }
                loadedBeforeSecondRead.add(wallets.get(ALICE).isLoaded());
                return stored.getById(call.getArgument(0));
            }).when(seen).getById(any());

            join(ALICE);

            assertThat(loadedBeforeSecondRead).containsExactly(false);
            assertThat(wallets.get(ALICE).row()).get().extracting(Wallet::getCash).isEqualTo(7L);
        }

        /** A test may end while its storage still works, so that the failure is logged during the next one. */
        @Test
        void whatAnEarlierTestLogsLateIsNotTakenForThisTest() {
            doThrow(outage()).when(seen).modify(any(), any());
            HostPlayerData earlier = host(clock.scheduler("Fixture" + mark(test - 1)), seen);
            CompletableFuture<ModifyResult> late = earlier.of(Wallet.class).change(BOB, row -> true);
            CompletableFuture<ModifyResult> own = add(ALICE, 1);

            settle();

            assertThat(late).isCompletedExceptionally();
            assertThat(own).isCompletedExceptionally();
            assertThat(logged).singleElement().satisfies(entry -> assertThat(entry.getMessage())
                    .contains("A change failed", ALICE.toString()));
        }

        @Test
        void aFailedLoadIsNotNoRowAndIsTriedAgainUntilItWorks() {
            store(ALICE, 100);
            doThrow(outage()).when(seen).getById(any());
            join(ALICE);
            assertThat(wallets.get(ALICE).isLoaded()).isFalse();

            clock.elapseAsync(Duration.ofSeconds(5));
            clock.elapseAsync(Duration.ofSeconds(9));
            verify(seen, times(2)).getById(any());
            doAnswer(call -> stored.getById(call.getArgument(0))).when(seen).getById(any());
            assertThat(wallets.get(ALICE).isLoaded()).isFalse();
            clock.elapseAsync(Duration.ofSeconds(1));

            assertThat(wallets.get(ALICE).row()).get().extracting(Wallet::getCash).isEqualTo(100L);
            assertThat(logged).singleElement().satisfies(entry -> assertThat(entry.getMessage())
                    .contains("Fixture", "could not be loaded", ALICE.toString()));
            clock.elapseAsync(Duration.ofMinutes(10));
            verify(seen, times(3)).getById(any());
        }

        @Test
        void retriesSlowDownToOneAMinuteAndStopWhenThePlayerLeaves() {
            doThrow(outage()).when(seen).getById(any());
            join(ALICE);
            // After 5, 10, 20 and 40 seconds, then every 60.
            clock.elapseAsync(Duration.ofSeconds(75));
            verify(seen, times(5)).getById(any());
            clock.elapseAsync(Duration.ofSeconds(120));
            verify(seen, times(7)).getById(any());

            host.left(ALICE);
            clock.elapseAsync(Duration.ofMinutes(10));

            verify(seen, times(7)).getById(any());
        }

        @Test
        void aRowThatStorageCannotReadIsNotNoRow() {
            doReturn(Set.of(ALICE.toString())).when(seen).unreadableIds();

            join(ALICE);

            assertThat(wallets.get(ALICE).isLoaded()).isFalse();
            assertThat(wallets.load(ALICE)).satisfies(load -> assertThatThrownBy(() -> await(load))
                    .isInstanceOf(ExecutionException.class).cause().isInstanceOf(DataAccessException.class));
        }

        @Test
        void changesTheStoredRowAndThenTheCopy() throws Exception {
            store(ALICE, 100);
            join(ALICE);
            // Another server spent money that this copy does not know about.
            stored.update("cash", 40, ALICE.toString());

            CompletableFuture<ModifyResult> change = add(ALICE, -10);
            assertThat(wallets.get(ALICE).row()).get().extracting(Wallet::getCash).isEqualTo(100L);

            assertThat(await(change)).isEqualTo(ModifyResult.WRITTEN);
            assertThat(storedCash(ALICE)).isEqualTo(30);
            assertThat(wallets.get(ALICE).row()).get().extracting(Wallet::getCash).isEqualTo(30L);
        }

        @Test
        void aRefusedChangeStoresNothingAndRefreshesTheCopy() throws Exception {
            store(ALICE, 100);
            join(ALICE);
            stored.update("cash", 5, ALICE.toString());

            assertThat(await(wallets.change(ALICE, row -> {
                boolean enough = row.getCash() >= 50;
                row.setCash(-1);
                return enough;
            }))).isEqualTo(ModifyResult.UNCHANGED);

            assertThat(storedCash(ALICE)).isEqualTo(5);
            assertThat(wallets.get(ALICE).row()).get().extracting(Wallet::getCash).isEqualTo(5L);
        }

        @Test
        void theFirstChangeCreatesTheRowUnlessItIsRefused() throws Exception {
            join(ALICE);
            assertThat(await(wallets.change(ALICE, row -> false))).isEqualTo(ModifyResult.UNCHANGED);
            assertThat(stored.getAll()).isEmpty();

            assertThat(await(wallets.change(ALICE, row -> {
                row.setCash(3);
                row.setId("somebody else");
                return true;
            }))).isEqualTo(ModifyResult.WRITTEN);

            assertThat(stored.getAll()).singleElement().satisfies(row -> {
                assertThat(row.getId()).isEqualTo(ALICE.toString());
                assertThat(row.getCash()).isEqualTo(3);
            });
            assertThat(wallets.get(ALICE).row()).get().extracting(Wallet::getCash).isEqualTo(3L);
        }

        @Test
        void aRowThatAnotherServerCreatesInBetweenIsChangedNotReplaced() throws Exception {
            AtomicInteger runs = new AtomicInteger();

            assertThat(await(wallets.change(ALICE, row -> {
                if (runs.incrementAndGet() == 1) {
                    store(ALICE, 100);
                }
                row.setCash(row.getCash() + 1);
                return true;
            }))).isEqualTo(ModifyResult.WRITTEN);

            assertThat(runs).hasValue(2);
            assertThat(storedCash(ALICE)).isEqualTo(101);
        }

        @Test
        void changesOfOnePlayerRunInTheOrderOfTheCalls() throws Exception {
            join(ALICE);
            List<CompletableFuture<ModifyResult>> all = new ArrayList<>();
            StringBuilder expected = new StringBuilder();
            for (int i = 0; i < 10; i++) {
                String digit = String.valueOf(i);
                expected.append(digit);
                all.add(wallets.change(ALICE, row -> {
                    row.setNote(row.getNote() == null ? digit : row.getNote() + digit);
                    return true;
                }));
            }
            // Giving up on a result does not reorder or stop the rest.
            all.get(3).cancel(true);
            settle();

            assertThat(stored.getById(ALICE.toString()).getNote()).isEqualTo(expected.toString());
            assertThat(wallets.get(ALICE).row()).get().extracting(Wallet::getNote).isEqualTo(expected.toString());
        }

        @Test
        void anOfflinePlayerIsChangedAndLoadedWithoutKeepingACopy() throws Exception {
            store(ALICE, 100);

            assertThat(await(add(ALICE, 1))).isEqualTo(ModifyResult.WRITTEN);
            assertThat(await(wallets.load(ALICE)).row()).get().extracting(Wallet::getCash).isEqualTo(101L);
            assertThat(await(wallets.load(BOB)).isLoaded()).isTrue();

            assertThat(wallets.get(ALICE).isLoaded()).isFalse();
        }

        @Test
        void loadRefreshesTheCopyAndAFailedOneKeepsIt() throws Exception {
            store(ALICE, 100);
            join(ALICE);
            stored.update("cash", 8, ALICE.toString());
            await(wallets.load(ALICE));
            assertThat(wallets.get(ALICE).row()).get().extracting(Wallet::getCash).isEqualTo(8L);

            doThrow(outage()).when(seen).getById(any());
            assertThatThrownBy(() -> await(wallets.load(ALICE))).hasCauseInstanceOf(DataAccessException.class);

            assertThat(wallets.get(ALICE).row()).get().extracting(Wallet::getCash).isEqualTo(8L);
        }

        @Test
        void aThrowingFunctionStoresNothingFailsTheFutureAndIsLogged() {
            store(ALICE, 100);
            join(ALICE);
            IllegalStateException failure = new IllegalStateException("from the function");

            assertThatThrownBy(() -> await(wallets.change(ALICE, row -> {
                row.setCash(0);
                throw failure;
            }))).hasCause(failure);

            assertThat(storedCash(ALICE)).isEqualTo(100);
            assertThat(wallets.get(ALICE).row()).get().extracting(Wallet::getCash).isEqualTo(100L);
            assertThat(logged).singleElement().satisfies(entry -> assertThat(entry.getThrown()).isSameAs(failure));
        }

        /** The answer was lost, but the write reached the database: the copy must show it. */
        @Test
        void aWriteWithAnUnknownOutcomeFailsAndTheCopyIsReadAgain() {
            store(ALICE, 100);
            join(ALICE);
            doAnswer(call -> {
                stored.modify(call.getArgument(0), call.getArgument(1));
                throw outage();
            }).when(seen).modify(any(), any());

            assertThatThrownBy(() -> await(add(ALICE, 1))).hasCauseInstanceOf(DataAccessException.class);

            assertThat(wallets.get(ALICE).row()).get().extracting(Wallet::getCash).isEqualTo(101L);
        }

        @Test
        void anUnknownInsertFailsInsteadOfCountingAsStored() {
            doReturn(InsertResult.ofUnknown(outage())).when(seen).insertIfAbsent(any());

            assertThatThrownBy(() -> await(add(ALICE, 1))).cause()
                    .isInstanceOf(DataAccessException.class).hasMessageContaining("unknown whether");
        }

        @Test
        void aContendedChangeIsReportedAndLogged() throws Exception {
            store(ALICE, 100);
            doReturn(ModifyResult.CONTENDED).when(seen).modify(any(), any());

            assertThat(await(add(ALICE, 1))).isEqualTo(ModifyResult.CONTENDED);

            assertThat(logged).singleElement().satisfies(entry -> assertThat(entry.getMessage())
                    .contains("was not stored", ALICE.toString()));
        }

        @Test
        void aCopyThatCouldNotBeReadAfterAWriteIsKeptAndReadLater() throws Exception {
            store(ALICE, 100);
            join(ALICE);
            doThrow(outage()).when(seen).getById(any());

            assertThat(await(add(ALICE, 1))).isEqualTo(ModifyResult.WRITTEN);
            assertThat(wallets.get(ALICE).row()).get().extracting(Wallet::getCash).isEqualTo(100L);

            doAnswer(call -> stored.getById(call.getArgument(0))).when(seen).getById(any());
            clock.elapseAsync(Duration.ofSeconds(5));
            assertThat(wallets.get(ALICE).row()).get().extracting(Wallet::getCash).isEqualTo(101L);
        }

        @Test
        void unloadingStoresEveryChangeAlreadyCalledAndRefusesLaterOnes() throws Exception {
            store(ALICE, 0);
            Threads threads = new Threads(owner("Threads"), 1);
            HostPlayerData live = host(threads.scheduler, seen);
            PlayerData<Wallet> data = live.of(Wallet.class);
            CountDownLatch started = new CountDownLatch(1);
            CountDownLatch closing = new CountDownLatch(1);
            List<CompletableFuture<ModifyResult>> all = new ArrayList<>();
            try {
                all.add(data.change(ALICE, row -> {
                    started.countDown();
                    row.setCash(await(closing) ? 1 : -1);
                    return true;
                }));
                for (int i = 0; i < 5; i++) {
                    all.add(data.change(ALICE, row -> {
                        row.setCash(row.getCash() + 1);
                        return true;
                    }));
                }
                assertThat(started.await(10, TimeUnit.SECONDS)).isTrue();
                // Paper refuses new tasks while the server stops, so nothing may depend on one.
                threads.refuseWith(new IllegalPluginAccessException("disabled"));
                closing.countDown();
                live.close(Duration.ofSeconds(10));

                assertThat(all).allSatisfy(change -> assertThat(change).isCompletedWithValue(ModifyResult.WRITTEN));
                assertThat(storedCash(ALICE)).isEqualTo(6);
                assertThatThrownBy(() -> data.change(ALICE, row -> true)).isInstanceOf(RejectedExecutionException.class);
                assertThatThrownBy(() -> data.load(ALICE)).isInstanceOf(RejectedExecutionException.class);
                assertThatThrownBy(() -> live.of(Wallet.class)).isInstanceOf(RejectedExecutionException.class);
            } finally {
                closing.countDown();
                threads.close();
            }
        }

        private static boolean await(CountDownLatch latch) {
            return await(latch, 10_000);
        }

        private static boolean await(CountDownLatch latch, long millis) {
            try {
                return latch.await(millis, TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }

        /** MockBukkit starts async tasks only when it ticks, and a busy pool may start them too late. */
        @Test
        void unloadingRunsWhatNoTaskHasStarted() {
            CompletableFuture<ModifyResult> first = add(ALICE, 1);
            CompletableFuture<ModifyResult> second = add(ALICE, 1);
            long before = System.nanoTime();

            // The clock stands still, so the task never starts.
            host.close(Duration.ofSeconds(30));

            assertThat(Duration.ofNanos(System.nanoTime() - before)).isLessThan(Duration.ofSeconds(20));
            assertThat(first).isCompletedWithValue(ModifyResult.WRITTEN);
            assertThat(second).isCompletedWithValue(ModifyResult.WRITTEN);
            settle();
            assertThat(storedCash(ALICE)).isEqualTo(2);
            assertThat(logged).isEmpty();
        }

        @Test
        void unloadingGivesUpAtItsLimitAndSaysWhatWasDropped() throws Exception {
            Threads threads = new Threads(owner("Threads"), 1);
            HostPlayerData live = host(threads.scheduler, seen);
            PlayerData<Wallet> data = live.of(Wallet.class);
            CountDownLatch started = new CountDownLatch(1);
            CountDownLatch end = new CountDownLatch(1);
            try {
                CompletableFuture<ModifyResult> running = data.change(ALICE, row -> {
                    started.countDown();
                    return await(end);
                });
                CompletableFuture<ModifyResult> waiting = data.change(ALICE, row -> true);
                assertThat(started.await(10, TimeUnit.SECONDS)).isTrue();

                live.close(Duration.ofMillis(20));

                assertThat(waiting).failsWithin(Duration.ofSeconds(5));
                assertThat(logged).singleElement().satisfies(entry -> assertThat(entry.getMessage())
                        .contains("Threads", "1 operation(s) were dropped", "1 player(s) had one running"));
                end.countDown();
                assertThat(running.get(10, TimeUnit.SECONDS)).isEqualTo(ModifyResult.WRITTEN);
                assertThat(stored.getAll()).hasSize(1);
            } finally {
                end.countDown();
                threads.close();
            }
        }

        /** MockBukkit starts async tasks only when it ticks; the limit holds for that work too. */
        @Test
        void unloadingGivesUpAtItsLimitOnWorkThatNoTaskHadStarted() throws Exception {
            CountDownLatch end = new CountDownLatch(1);
            try {
                CompletableFuture<ModifyResult> slow = wallets.change(ALICE, row -> await(end));
                CompletableFuture<ModifyResult> waiting = add(ALICE, 1);
                long before = System.nanoTime();

                host.close(Duration.ofSeconds(2));

                assertThat(Duration.ofNanos(System.nanoTime() - before)).isLessThan(Duration.ofSeconds(8));
                assertThat(waiting).failsWithin(Duration.ofSeconds(5));
                assertThat(logged).singleElement().satisfies(entry -> assertThat(entry.getMessage())
                        .contains("1 operation(s) were dropped", "1 player(s) had one running"));
                end.countDown();
                assertThat(slow.get(10, TimeUnit.SECONDS)).isEqualTo(ModifyResult.WRITTEN);
            } finally {
                end.countDown();
            }
        }

        /** Between the two parts the owner's tasks are cancelled, and a refund can come from there. */
        @Test
        void aRefundWhileTheUnloadCancelsTasksIsStoredOnce() {
            store(ALICE, 100);
            store(BOB, 7);
            HostPlayerData otherOwner = host(clock.scheduler(owner("Other")), seen);
            join(ALICE);
            CountDownLatch cancelling = new CountDownLatch(1);
            CompletableFuture<ModifyResult> payment = wallets.change(ALICE, row -> {
                row.setCash(row.getCash() - 30);
                return await(cancelling);
            });
            CompletableFuture<ModifyResult> unpaid = payment.thenCompose(result -> add(ALICE, 30));
            CompletableFuture<ModifyResult> others = otherOwner.of(Wallet.class).change(BOB, row -> {
                row.setCash(8);
                return true;
            });

            host.beginClose(Duration.ofSeconds(30));
            host.joined(BOB);
            host.left(ALICE);
            cancelling.countDown();
            // On the server thread, like a runOrElse callback; no task of the clock starts by itself.
            assertThat(add(ALICE, 1).join()).isEqualTo(ModifyResult.WRITTEN);
            assertThat(host.of(Wallet.class).change(ALICE, row -> false).join()).isEqualTo(ModifyResult.UNCHANGED);
            host.close(Duration.ofSeconds(30));

            assertThat(payment).isCompletedWithValue(ModifyResult.WRITTEN);
            assertThat(unpaid).isCompletedWithValue(ModifyResult.WRITTEN);
            assertThat(storedCash(ALICE)).isEqualTo(101);
            assertThat(others).isNotDone();
            assertThat(wallets.get(BOB).isLoaded()).isFalse();
            assertThat(logged).isEmpty();
            otherOwner.close(Duration.ofSeconds(30));
            assertThat(storedCash(BOB)).isEqualTo(8);
        }

        /** A follow-up may go to a table whose own queues were already empty. */
        @Test
        void changesThatFollowEachOtherAcrossTablesAreAllStored() {
            store(ALICE, 0);
            PlayerData<Savings> savings = host.of(Savings.class);
            Predicate<Wallet> slowly = row -> {
                row.setCash(row.getCash() + 1);
                return !await(new CountDownLatch(1), 100);
            };
            CompletableFuture<ModifyResult> last = savings.change(ALICE, slowly)
                    .thenCompose(result -> wallets.change(ALICE, slowly))
                    .thenCompose(result -> savings.change(ALICE, slowly));

            host.close(Duration.ofSeconds(30));

            assertThat(last).isCompletedWithValue(ModifyResult.WRITTEN);
            assertThat(storedCash(ALICE)).isEqualTo(3);
            assertThat(logged).isEmpty();
        }

        /** Storage that does not answer must not hold the server thread, which waits in a callback. */
        @Test
        void aCallbackThatWaitsForStorageIsReleasedAtTheLimit() throws Exception {
            CountDownLatch end = new CountDownLatch(1);
            try {
                CompletableFuture<ModifyResult> stuck = wallets.change(ALICE, row -> await(end));
                CompletableFuture<ModifyResult> waiting = add(ALICE, 1);
                long before = System.nanoTime();

                host.beginClose(Duration.ofMillis(500));
                assertThatThrownBy(stuck::join).hasCauseInstanceOf(TimeoutException.class);
                assertThatThrownBy(waiting::join).hasCauseInstanceOf(RejectedExecutionException.class);
                assertThatThrownBy(() -> add(BOB, 1)).isInstanceOf(RejectedExecutionException.class);
                host.close(Duration.ofSeconds(30));

                assertThat(Duration.ofNanos(System.nanoTime() - before))
                        .isBetween(Duration.ofMillis(500), Duration.ofSeconds(8));
                assertThat(logged).extracting(LogRecord::getMessage).satisfiesExactlyInAnyOrder(
                        entry -> assertThat(entry).contains("1 operation(s) were dropped",
                                "1 player(s) had one running", ALICE.toString()),
                        entry -> assertThat(entry).contains("A change was refused", BOB.toString()));
            } finally {
                end.countDown();
            }
        }

        /** For example a stop routine that holds the plugin's own lock, which the stage needs too. */
        @Test
        void aStageOfADroppedChangeHoldsNeitherTheUnloadNorOtherChanges() throws Exception {
            CountDownLatch end = new CountDownLatch(1);
            ReentrantLock lock = new ReentrantLock();
            lock.lock();
            try {
                CompletableFuture<ModifyResult> stuck = wallets.change(ALICE, row -> await(end));
                List<CompletableFuture<ModifyResult>> blocked = new ArrayList<>();
                List<CompletableFuture<ModifyResult>> others = new ArrayList<>();
                for (int i = 0; i < 1_000; i++) {
                    blocked.add(add(ALICE, 1).whenComplete((result, failure) -> {
                        // Gives up some time, so that a deadlock fails the test instead of hanging it.
                        if (tryLock(lock)) {
                            lock.unlock();
                        }
                    }));
                    others.add(add(ALICE, 1));
                }
                long before = System.nanoTime();

                host.close(Duration.ofMillis(500));

                assertThat(Duration.ofNanos(System.nanoTime() - before)).isLessThan(Duration.ofSeconds(8));
                assertThat(logged).singleElement().satisfies(entry -> assertThat(entry.getMessage())
                        .contains("2000 operation(s) were dropped", "1 player(s) had one running"));
                assertThat(others).allSatisfy(change -> assertThat(change).failsWithin(Duration.ofSeconds(5))
                        .withThrowableThat().withCauseInstanceOf(RejectedExecutionException.class));
                assertThat(blocked).noneMatch(CompletableFuture::isDone);
                assertThat(stuck).isNotDone();
                lock.unlock();
                assertThat(blocked).allSatisfy(change -> assertThat(change).failsWithin(Duration.ofSeconds(5)));
            } finally {
                end.countDown();
            }
        }

        /** Before Java 24, a virtual thread that waits while it holds a monitor keeps the thread that carries it. */
        @Test
        void stagesThatHoldMonitorsDoNotHoldOtherChanges() {
            CountDownLatch end = new CountDownLatch(1);
            int stages = Math.clamp(Runtime.getRuntime().availableProcessors(), 20, 60);
            try {
                CompletableFuture<ModifyResult> stuck = wallets.change(ALICE, row -> await(end));
                List<CompletableFuture<ModifyResult>> others = new ArrayList<>();
                for (int i = 0; i < stages; i++) {
                    add(ALICE, 1).whenComplete((result, failure) -> {
                        synchronized (new Object()) {
                            await(end);
                        }
                    });
                    for (int j = 0; j < 30; j++) {
                        others.add(add(ALICE, 1));
                    }
                }

                host.close(Duration.ofMillis(500));

                assertThat(others).allSatisfy(change -> assertThat(change).failsWithin(Duration.ofSeconds(5))
                        .withThrowableThat().withCauseInstanceOf(RejectedExecutionException.class));
                assertThat(stuck).isNotDone();
            } finally {
                end.countDown();
            }
        }

        private static boolean tryLock(ReentrantLock lock) {
            try {
                return lock.tryLock(15, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }

        /** An author's mistake that the documentation warns of costs the time limit, not the server. */
        @Test
        void aStageThatWaitsForItsOwnQueueIsReleasedAtTheLimit() {
            CompletableFuture<Void> selfBlocked = add(ALICE, -1).thenRun(() -> add(ALICE, 1).join());
            long before = System.nanoTime();

            host.close(Duration.ofMillis(500));

            assertThat(Duration.ofNanos(System.nanoTime() - before)).isLessThan(Duration.ofSeconds(8));
            assertThat(selfBlocked).failsWithin(Duration.ofSeconds(10)).withThrowableThat()
                    .withRootCauseInstanceOf(RejectedExecutionException.class);
            // The first change is stored; only its stage has not ended.
            assertThat(logged).singleElement().satisfies(entry -> assertThat(entry.getMessage())
                    .contains("1 operation(s) were dropped", "0 player(s) had one running", ALICE.toString()));
        }

        @Test
        void aChangeThatFailsDuringTheUnloadIsLoggedAndDoesNotDelayIt() {
            doThrow(outage()).when(seen).modify(any(), any());
            CompletableFuture<ModifyResult> payment = add(ALICE, -1);
            CompletableFuture<ModifyResult> refund = payment.exceptionallyCompose(failure -> add(ALICE, 1));
            long before = System.nanoTime();

            host.close(Duration.ofSeconds(30));

            assertThat(Duration.ofNanos(System.nanoTime() - before)).isLessThan(Duration.ofSeconds(20));
            assertThat(refund).isCompletedExceptionally();
            assertThat(logged).hasSize(2).allSatisfy(entry -> assertThat(entry.getMessage())
                    .contains("A change failed", ALICE.toString()));
        }

        /** Work that never ends uses up the limit of its owner, and what it is refused then is logged. */
        @Test
        void changesThatNeverEndAreStoppedAtTheLimit() throws Exception {
            store(ALICE, 0);
            CompletableFuture<ModifyResult> endless = addForever();
            long before = System.nanoTime();

            host.close(Duration.ofMillis(500));

            assertThat(Duration.ofNanos(System.nanoTime() - before))
                    .isBetween(Duration.ofMillis(500), Duration.ofSeconds(8));
            assertThatThrownBy(() -> endless.get(10, TimeUnit.SECONDS))
                    .hasRootCauseInstanceOf(RejectedExecutionException.class);
            // At the limit the next change is either waiting already or about to be called.
            assertThat(logged).extracting(LogRecord::getMessage).anySatisfy(entry -> assertThat(entry)
                    .containsAnyOf("1 operation(s) were dropped", "A change was refused").contains(ALICE.toString()));
        }

        private CompletableFuture<ModifyResult> addForever() {
            return add(ALICE, 1).thenCompose(result -> addForever());
        }

        /** Screens that end while the server stops the framework still store their last changes. */
        @Test
        void changesWhilePaperTakesNoTasksAreStoredWithoutHoldingTheCaller() {
            Threads threads = new Threads(owner("Threads"), 1);
            CountDownLatch end = new CountDownLatch(1);
            Set<Thread> ranOn = ConcurrentHashMap.newKeySet();
            try {
                threads.refuseWith(new IllegalPluginAccessException("disabled"));
                HostPlayerData live = host(threads.scheduler, seen);
                PlayerData<Wallet> data = live.of(Wallet.class);
                List<CompletableFuture<ModifyResult>> all = new ArrayList<>();
                for (UUID player : List.of(ALICE, BOB, ALICE)) {
                    all.add(data.change(player, row -> {
                        ranOn.add(Thread.currentThread());
                        row.setCash(row.getCash() + 1);
                        return await(end);
                    }));
                }
                assertThat(all).allSatisfy(change -> assertThat(change).isNotDone());

                end.countDown();
                live.close(Duration.ofSeconds(30));

                assertThat(all).allSatisfy(change -> assertThat(change).isCompletedWithValue(ModifyResult.WRITTEN));
                assertThat(storedCash(ALICE)).isEqualTo(2);
                assertThat(storedCash(BOB)).isEqualTo(1);
                assertThat(ranOn).isNotEmpty().doesNotContain(Thread.currentThread());
                assertThat(logged).isEmpty();
            } finally {
                end.countDown();
                threads.close();
            }
        }

        @Test
        void changesOfManyPlayersFromManyThreadsLoseNothing() throws Exception {
            Threads threads = new Threads(owner("Threads"), 4);
            HostPlayerData live = host(threads.scheduler, seen);
            PlayerData<Wallet> data = live.of(Wallet.class);
            List<UUID> players = List.of(ALICE, BOB);
            List<CompletableFuture<ModifyResult>> all = new ArrayList<>();
            store(ALICE, 0);
            store(BOB, 0);
            try {
                players.forEach(live::joined);
                for (int i = 0; i < 25; i++) {
                    players.forEach(player -> all.add(data.change(player, row -> {
                        row.setCash(row.getCash() + 1);
                        return true;
                    })));
                }
                live.close(Duration.ofSeconds(30));
            } finally {
                threads.close();
            }
            assertThat(all).allSatisfy(change -> assertThat(change).isCompletedWithValue(ModifyResult.WRITTEN));
            assertThat(players).allSatisfy(player -> assertThat(storedCash(player)).isEqualTo(25));
        }
    }

    /** A scheduler whose async tasks start at once on real threads, as Paper's do. */
    private static final class Threads implements AutoCloseable {
        final Scheduler scheduler = mock(Scheduler.class);
        private final TaskContext async = mock(TaskContext.class);
        private final ExecutorService executor;

        Threads(String owner, int count) {
            executor = Executors.newFixedThreadPool(count);
            when(scheduler.owner()).thenReturn(owner);
            when(scheduler.async()).thenReturn(async);
            when(scheduler.global()).thenReturn(mock(TaskContext.class));
            doAnswer(call -> {
                executor.execute(call.getArgument(0));
                return null;
            }).when(async).execute(any());
        }

        void refuseWith(RuntimeException refusal) {
            doThrow(refusal).when(async).execute(any());
        }

        @Override
        public void close() {
            executor.shutdownNow();
        }
    }

    @Nested
    class Json extends Contract {
        private Path directory;

        @BeforeEach
        void open(@TempDir Path directory) {
            this.directory = directory.resolve("rows");
            openWith(new SimpleJsonDataOperator<>(this.directory.toString(), Wallet.class));
        }

        /** The real case behind {@code unreadableIds()}: a damaged file is neither "no row" nor overwritten. */
        @Test
        void aDamagedFileIsNeitherNoRowNorReplaced() throws Exception {
            MockBukkit.mock(); // The operator reports the file through the server's logger.
            Path damaged = directory.resolve(ALICE + ".json");
            Files.createDirectories(directory);
            Files.writeString(damaged, "{ not json");
            HostPlayerData reopened = host(clock.scheduler(owner("Reopened")),
                    new SimpleJsonDataOperator<>(directory.toString(), Wallet.class));
            PlayerData<Wallet> data = reopened.of(Wallet.class);

            reopened.joined(ALICE);
            settle();
            assertThat(data.get(ALICE).isLoaded()).isFalse();
            assertThatThrownBy(() -> await(data.change(ALICE, row -> true))).hasCauseInstanceOf(DataAccessException.class);

            assertThat(damaged).hasContent("{ not json");
        }

        @AfterEach
        void removeServer() {
            MockBukkitHelper.safeUnmock();
        }
    }

    @Nested
    class Sqlite extends Contract {
        private HikariDataSource pool;

        @BeforeEach
        void open(@TempDir Path directory) {
            pool = RelationalTestEngines.realSqlite(directory.toFile());
            openWith(new SQLiteDataOperator<>(pool, Wallet.class));
        }

        @AfterEach
        void close() {
            pool.close();
        }
    }

    @Nested
    @DisplayName("Real MySQL (throwaway local database)")
    @EnabledIfSystemProperty(named = RelationalTestEngines.MYSQL_URL_PROPERTY, matches = ".+")
    class RealMysql extends Contract {
        private HikariDataSource pool;

        @BeforeEach
        void open() throws SQLException {
            pool = RelationalTestEngines.realMysql();
            RelationalTestEngines.dropTableIfExists(pool, WALLETS);
            openWith(new MysqlDataOperator<>(pool, Wallet.class));
        }

        @AfterEach
        void close() throws SQLException {
            RelationalTestEngines.dropTableIfExists(pool, WALLETS);
            pool.close();
        }
    }

    private static final class NoDefaultConstructor extends BaseDataEntity<String> {
        private static final long serialVersionUID = 1L;

        private NoDefaultConstructor(String id) {
            setId(id);
        }
    }

    @Test
    void anEntityWithoutADefaultConstructorIsRefusedAtOnce() {
        try (ManualScheduler.Engine clock = new ManualScheduler.Engine()) {
            HostPlayerData host = host(clock.scheduler("Fixture"), mock(DataOperator.class));

            assertThatThrownBy(() -> host.of(NoDefaultConstructor.class)).isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("NoDefaultConstructor").hasMessageContaining("constructor without parameters");
            assertThat(host.of(TradeSettings.class)).isSameAs(host.of(TradeSettings.class));
            assertThat(new NoDefaultConstructor("x").getId()).isEqualTo("x");
        }
    }
}
