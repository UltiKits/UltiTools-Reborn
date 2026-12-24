package com.ultikits.ultitools.interfaces.impl.data;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.nio.file.Path;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.sqlite.SQLiteErrorCode;
import org.sqlite.SQLiteException;

import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.annotations.Column;
import com.ultikits.ultitools.annotations.Table;
import com.ultikits.ultitools.entities.WhereCondition;
import com.ultikits.ultitools.exceptions.DataAccessException;
import com.ultikits.ultitools.exceptions.ErrorCode;
import com.ultikits.ultitools.interfaces.DataOperator;
import com.ultikits.ultitools.interfaces.JdbcTransactionManager;
import com.ultikits.ultitools.interfaces.impl.data.json.SimpleJsonDataOperator;
import com.ultikits.ultitools.interfaces.impl.data.mysql.MysqlDataOperator;
import com.ultikits.ultitools.interfaces.impl.data.sqlite.SQLiteDataOperator;
import com.ultikits.ultitools.interfaces.impl.data.sqlite.SQLiteDataStore;
import com.ultikits.ultitools.manager.DataScope;
import com.ultikits.ultitools.manager.DataSourceTransactionManager;
import com.ultikits.ultitools.utils.MockBukkitHelper;
import com.zaxxer.hikari.HikariDataSource;

/** {@code DataOperator#writeTransaction} on JSON, real SQLite and, when configured, real MySQL (#1848). */
@Timeout(60)
@ExtendWith(MockBukkitHelper.ServerStateExtension.class)
@DisplayName("DataOperator#writeTransaction (#1848)")
class WriteTransactionTest {

    private static final String ALICE = "alice";
    private static final String BOB = "bob";

    @Table("write_tx_account")
    public static class Account extends BaseDataEntity<String> {
        private static final long serialVersionUID = 1L;
        @Column(value = "cash", type = "BIGINT")
        private long cash;

        public Account() {
        }

        Account(String id, long cash) {
            setId(id);
            this.cash = cash;
        }
    }

    @SuppressWarnings("PMD.AbstractClassWithoutAbstractMethod")
    abstract static class Contract {
        final ExecutorService others = Executors.newCachedThreadPool();
        DataOperator<Account> accounts;

        @AfterEach
        void stopOthers() {
            others.shutdownNow();
        }

        long cash(String id) {
            return accounts.getById(id).cash;
        }

        Void add(String id, long amount) throws IllegalAccessException {
            Account row = accounts.getById(id);
            row.cash += amount;
            accounts.update(row);
            return null;
        }

        Void set(String id, long cash) throws IllegalAccessException {
            accounts.update(new Account(id, cash));
            return null;
        }

        /** Runs on another thread, so it never joins the calling thread's transaction. */
        void elsewhere(Callable<?> work) throws Exception {
            others.submit(work).get(30, TimeUnit.SECONDS);
        }

        void seed() {
            accounts.insert(new Account(ALICE, 100));
            accounts.insert(new Account(BOB, 0));
        }

        @Test
        void commitsEveryWriteAndReturnsTheResult() throws Exception {
            seed();
            String result = accounts.writeTransaction(() -> {
                add(ALICE, -30);
                add(BOB, 30);
                return "paid";
            });
            assertThat(result).isEqualTo("paid");
            assertThat(cash(ALICE)).isEqualTo(70);
            assertThat(cash(BOB)).isEqualTo(30);

            accounts.writeTransaction((Runnable) () -> accounts.delById(BOB));
            assertThat(accounts.getById(BOB)).isNull();
        }

        @Test
        void aThrowingActionRollsBackAndTheThreadCanGoOn() throws Exception {
            seed();
            Exception failure = new Exception("from the action");
            assertThatThrownBy(() -> accounts.writeTransaction(() -> {
                add(ALICE, -30);
                throw failure;
            })).isSameAs(failure);
            assertThat(cash(ALICE)).isEqualTo(100);

            accounts.writeTransaction(() -> add(ALICE, 1));
            accounts.transaction(() -> add(ALICE, 1));
            assertThat(cash(ALICE)).isEqualTo(102);
        }

        private void raise(Account row, long amount) {
            accounts.update("cash", cash(row.getId()) + amount, row.getId());
        }

        /** The walk holds no lock between batches, so another thread can write before each transaction. */
        @Test
        void aWalkCanCommitEachBatchInItsOwnWriteTransaction() {
            IntStream.range(0, 5).forEach(i -> accounts.insert(new Account("r" + i, 0)));
            IllegalStateException failure = new IllegalStateException("in the last batch");
            assertThatThrownBy(() -> accounts.forEachBatch(2, batch -> {
                CompletableFuture.runAsync(() -> raise(batch.getFirst(), 1), others).orTimeout(30, TimeUnit.SECONDS).join();
                accounts.writeTransaction(() -> {
                    batch.forEach(row -> raise(row, 10));
                    if (batch.size() == 1) {
                        throw failure;
                    }
                });
                return true;
            })).isSameAs(failure);
            assertThat(IntStream.range(0, 5).mapToLong(i -> cash("r" + i))).containsExactly(11L, 10L, 11L, 10L, 1L);
        }

        @Test
        void aWalkInsideAWriteTransactionSeesItsWritesAndRollsBackWithIt() {
            IntStream.range(0, 5).forEach(i -> accounts.insert(new Account("r" + i, 0)));
            IllegalStateException failure = new IllegalStateException("after the walk");
            List<Long> seen = new ArrayList<>();
            assertThatThrownBy(() -> accounts.writeTransaction(() -> {
                accounts.getAll().forEach(row -> raise(row, 5));
                accounts.forEachBatch(2, batch -> {
                    batch.forEach(row -> {
                        seen.add(row.cash);
                        raise(row, 1);
                    });
                    return true;
                });
                accounts.getAll().forEach(row -> seen.add(row.cash));
                throw failure;
            })).isSameAs(failure);
            assertThat(seen).containsExactly(5L, 5L, 5L, 5L, 5L, 6L, 6L, 6L, 6L, 6L);
            assertThat(accounts.getAll()).hasSize(5).allSatisfy(row -> assertThat(row.cash).isZero());
        }

        @Test
        void joinsAWriteTransactionAndLetsOrdinaryOnesJoin() {
            seed();
            IllegalStateException failure = new IllegalStateException("after the inner ones returned");
            assertThatThrownBy(() -> accounts.writeTransaction(() -> {
                accounts.writeTransaction(() -> add(ALICE, 1));
                accounts.transaction(() -> add(ALICE, 1));
                assertThat(cash(ALICE)).isEqualTo(102);
                throw failure;
            })).isSameAs(failure);
            assertThat(cash(ALICE)).isEqualTo(100);
        }

        @Test
        void isRefusedInsideAnOrdinaryTransactionWithoutEndingIt() throws Exception {
            seed();
            AtomicInteger runs = new AtomicInteger();
            accounts.writeTransaction(() -> null); // the mark must not outlive its own transaction
            accounts.transaction(() -> {
                add(ALICE, 5);
                assertThatThrownBy(() -> accounts.writeTransaction(runs::incrementAndGet))
                        .isInstanceOf(IllegalStateException.class)
                        .hasMessageContaining("Begin the outermost transaction with writeTransaction(...)");
                return null;
            });
            assertThat(runs).hasValue(0);
            assertThat(cash(ALICE)).isEqualTo(105);
        }
    }

    /** The backends whose locks protect what the action has read. */
    abstract static class LockingContract extends Contract {
        @Test
        void concurrentReadsAndWritesLoseNothing() throws Exception {
            int threads = 4;
            int each = 10;
            seed();
            CountDownLatch start = new CountDownLatch(1);
            List<Future<?>> done = new ArrayList<>();
            for (int thread = 0; thread < threads; thread++) {
                done.add(others.submit(() -> {
                    start.await();
                    for (int i = 0; i < each; i++) {
                        accounts.writeTransaction(() -> add(BOB, 1));
                    }
                    return null;
                }));
            }
            start.countDown();
            for (Future<?> future : done) {
                future.get(50, TimeUnit.SECONDS);
            }
            assertThat(cash(BOB)).isEqualTo(threads * each);
        }

        @Test
        void anotherWriterWaitsUntilTheActionHasWrittenWhatItRead() throws Exception {
            seed();
            CountDownLatch writing = new CountDownLatch(1);
            Future<?> late = accounts.writeTransaction(() -> {
                Account row = accounts.getById(ALICE);
                Future<?> other = others.submit(() -> {
                    writing.countDown();
                    return accounts.updateIf(new Account(ALICE, 7),
                            WhereCondition.eq("cash", 60L));
                });
                assertThat(writing.await(10, TimeUnit.SECONDS)).isTrue();
                assertThatThrownBy(() -> other.get(300, TimeUnit.MILLISECONDS))
                        .isInstanceOf(TimeoutException.class);
                row.cash -= 40;
                accounts.update(row);
                return other;
            });
            // It found 60, so it ran after the commit.
            assertThat(late.get(30, TimeUnit.SECONDS)).isEqualTo(true);
            assertThat(cash(ALICE)).isEqualTo(7);
        }
    }

    @Nested
    class Json extends LockingContract {
        @BeforeEach
        void open(@TempDir Path directory) {
            accounts = new SimpleJsonDataOperator<>(directory.resolve("rows").toString(), Account.class);
        }
    }

    @Nested
    class Sqlite extends LockingContract {
        private final SQLiteDataStore store = new SQLiteDataStore();
        private JdbcTransactionManager manager;

        @BeforeEach
        void open(@TempDir Path directory) {
            DataScope scope = mock(DataScope.class);
            when(scope.getDataFolder()).thenReturn(directory.toFile());
            when(scope.owns(Account.class)).thenReturn(true);
            accounts = store.getOperator(scope, Account.class);
            manager = store.transactionManagerFor(scope);
        }

        @AfterEach
        void close() {
            store.destroyAllOperators();
        }

        /** The control: this is the failure {@code writeTransaction} exists to prevent. */
        @Test
        void anOrdinaryTransactionThatReadFirstCannotWriteAfterAnotherWriter() {
            seed();
            assertThatThrownBy(() -> accounts.transaction(() -> {
                cash(ALICE);
                elsewhere(() -> add(BOB, 1));
                return add(ALICE, -30);
            })).isInstanceOf(DataAccessException.class).rootCause().hasMessageContaining("SQLITE_BUSY_SNAPSHOT");
            assertThat(cash(ALICE)).isEqualTo(100);
        }

        @Test
        void readersDoNotWait() throws Exception {
            seed();
            long seen = accounts.writeTransaction(() -> {
                add(ALICE, -30);
                return others.submit(() -> cash(ALICE)).get(2, TimeUnit.SECONDS);
            });
            assertThat(seen).isEqualTo(100);
        }

        /** Why the documentation tells authors to move every such action, not only one of them. */
        @Test
        void anOrdinaryTransactionThatReadFirstDoesNotWaitForTheLock() throws Exception {
            seed();
            CountDownLatch locked = new CountDownLatch(1);
            CountDownLatch release = new CountDownLatch(1);
            List<Future<?>> front = new ArrayList<>();
            long[] started = new long[1];

            assertThatThrownBy(() -> accounts.transaction(() -> {
                cash(ALICE);
                front.add(others.submit(() -> accounts.writeTransaction(() -> {
                    locked.countDown();
                    return release.await(30, TimeUnit.SECONDS);
                })));
                assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();
                started[0] = System.nanoTime();
                return add(ALICE, -30);
            })).isInstanceOf(DataAccessException.class).rootCause().hasMessageContaining("SQLITE_BUSY");

            assertThat(System.nanoTime() - started[0]).isLessThan(TimeUnit.SECONDS.toNanos(2));
            release.countDown();
            front.get(0).get(10, TimeUnit.SECONDS);
        }

        @Test
        void waitsForTheWriterInFrontAndReadsWhatItWrote() throws Exception {
            seed();
            CountDownLatch locked = new CountDownLatch(1);
            Future<?> front = others.submit(() -> accounts.writeTransaction(() -> {
                add(ALICE, -30);
                locked.countDown();
                Thread.sleep(300);
                return null;
            }));
            assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();
            accounts.writeTransaction(() -> add(ALICE, -30));
            front.get(10, TimeUnit.SECONDS);
            assertThat(cash(ALICE)).isEqualTo(40);
        }

        @Test
        void failsBeforeTheActionWhenTheLockStaysHeld() throws Exception {
            seed();
            CountDownLatch locked = new CountDownLatch(1);
            CountDownLatch release = new CountDownLatch(1);
            Future<?> front = others.submit(() -> accounts.writeTransaction(() -> {
                locked.countDown();
                return release.await(30, TimeUnit.SECONDS);
            }));
            assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();
            AtomicInteger runs = new AtomicInteger();

            DataAccessException failure = catchThrowableOfType(DataAccessException.class,
                    () -> accounts.writeTransaction(runs::incrementAndGet));

            assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.TRANSACTION_FAILED);
            assertThat(failure).rootCause().isInstanceOfSatisfying(SQLiteException.class, busy ->
                    assertThat(busy.getErrorCode()).isEqualTo(SQLiteErrorCode.SQLITE_BUSY.code));
            assertThat(runs).hasValue(0);
            assertThat(manager.hasActiveTransaction()).isFalse();
            release.countDown();
            front.get(10, TimeUnit.SECONDS);
            accounts.writeTransaction(() -> add(ALICE, 1));
            assertThat(cash(ALICE)).isEqualTo(101);
        }

        /**
         * The driver begins again inside each commit. If that asked for the lock too, a commit could
         * be reported as failed after it had been stored.
         */
        @Test
        void theDriversNextBeginDoesNotTakeTheLock() throws Exception {
            seed();
            accounts.writeTransaction(() -> {
                add(ALICE, -30);
                manager.getConnection().commit();
                elsewhere(() -> add(BOB, 1));
                return null;
            });
            assertThat(cash(ALICE)).isEqualTo(70);
            assertThat(cash(BOB)).isEqualTo(1);
        }

        @Test
        void failsAtOnceWhileASuspendedTransactionOfTheThreadHoldsTheLock() throws Exception {
            seed();
            AtomicInteger runs = new AtomicInteger();
            accounts.writeTransaction(() -> {
                Object suspended = manager.suspend();
                try {
                    long started = System.nanoTime();
                    assertThatThrownBy(() -> accounts.writeTransaction(runs::incrementAndGet))
                            .isInstanceOf(DataAccessException.class).rootCause()
                            .hasMessageContaining("suspended transaction");
                    // A write outside a transaction meets the same lock before it has written anything.
                    assertThatThrownBy(() -> add(BOB, 1)).rootCause().hasMessageContaining("suspended transaction");
                    assertThat(System.nanoTime() - started).isLessThan(TimeUnit.SECONDS.toNanos(2));
                } finally {
                    manager.resume(suspended);
                }
                return add(ALICE, 1);
            });
            assertThat(runs).hasValue(0);
            assertThat(cash(ALICE)).isEqualTo(101);
        }

        @Test
        void anOperatorWithoutTheFrameworksManagerSaysSo(@TempDir Path other) {
            try (HikariDataSource pool = RelationalTestEngines.realSqlite(other.toFile())) {
                DataOperator<Account> standalone = new SQLiteDataOperator<>(pool, Account.class);
                assertThatThrownBy(() -> standalone.writeTransaction(() -> null))
                        .isInstanceOf(UnsupportedOperationException.class).hasMessageContaining("writeTransaction");
            }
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
            RelationalTestEngines.dropTableIfExists(pool, "write_tx_account");
            MysqlDataOperator<Account> operator = new MysqlDataOperator<>(pool, Account.class);
            operator.setTransactionManager(new DataSourceTransactionManager(pool));
            accounts = operator;
        }

        @AfterEach
        void close() throws SQLException {
            RelationalTestEngines.dropTableIfExists(pool, "write_tx_account");
            pool.close();
        }

        /** The documented difference: MySQL locks nothing at the start, so this change is replaced. */
        @Test
        void aChangeMadeAfterTheReadIsReplaced() throws Exception {
            seed();
            accounts.writeTransaction(() -> {
                Account row = accounts.getById(ALICE);
                elsewhere(() -> accounts.writeTransaction(() -> set(ALICE, 500)));
                row.cash -= 10;
                accounts.update(row);
                return null;
            });
            assertThat(cash(ALICE)).isEqualTo(90);
        }

        /** The documented way to notice it. */
        @Test
        void aConditionalWriteNoticesTheChange() throws Exception {
            seed();
            boolean written = accounts.writeTransaction(() -> {
                Account row = accounts.getById(ALICE);
                elsewhere(() -> set(ALICE, 500));
                boolean applied = accounts.updateIf(new Account(ALICE, row.cash - 10),
                        WhereCondition.eq("cash", row.cash));
                // Reading again here does not help. A retry needs a new transaction.
                assertThat(cash(ALICE)).isEqualTo(100);
                return applied;
            });
            assertThat(written).isFalse();
            assertThat(cash(ALICE)).isEqualTo(500);
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void aThirdPartyOperatorWithoutItSaysSo() {
        DataOperator<Account> thirdParty = mock(DataOperator.class, CALLS_REAL_METHODS);
        assertThatThrownBy(() -> thirdParty.writeTransaction(() -> null))
                .isInstanceOf(UnsupportedOperationException.class).hasMessageContaining("writeTransaction");
        assertThatThrownBy(() -> thirdParty.writeTransaction((Runnable) () -> { }))
                .isInstanceOf(UnsupportedOperationException.class).hasMessageContaining("writeTransaction");
    }
}
