package com.ultikits.ultitools.interfaces.impl.data;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;

import java.nio.file.Path;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;

import com.ultikits.testfixtures.modify.WalletService;
import com.ultikits.testfixtures.modify.WalletService.Wallet;
import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.annotations.Column;
import com.ultikits.ultitools.annotations.Table;
import com.ultikits.ultitools.exceptions.DataAccessException;
import com.ultikits.ultitools.interfaces.DataOperator;
import com.ultikits.ultitools.interfaces.DataOperator.ModifyResult;
import com.ultikits.ultitools.interfaces.impl.data.json.SimpleJsonDataOperator;
import com.ultikits.ultitools.interfaces.impl.data.mysql.MysqlDataOperator;
import com.ultikits.ultitools.interfaces.impl.data.sqlite.SQLiteDataOperator;
import com.ultikits.ultitools.manager.DataSourceTransactionManager;
import com.ultikits.ultitools.utils.MockBukkitHelper;
import com.zaxxer.hikari.HikariDataSource;

/** {@code DataOperator#modify} on JSON, real SQLite and, when configured, real MySQL (#1844). */
@Timeout(60)
@ExtendWith(MockBukkitHelper.ServerStateExtension.class)
@DisplayName("DataOperator#modify writes only over the row it read (#1844)")
class ModifyTest {

    private static final String ID = "w1";

    /** Runs on another thread, so it never joins the calling thread's transaction. */
    private static void asAnotherWriter(Callable<?> write) {
        try (var other = Executors.newSingleThreadExecutor()) {
            other.submit(write).get(30, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new IllegalStateException("The other writer failed", e);
        }
    }

    @SuppressWarnings("PMD.AbstractClassWithoutAbstractMethod")
    abstract static class Contract {
        DataOperator<Wallet> wallets;

        void write(String id, Consumer<Wallet> edit) {
            asAnotherWriter(() -> {
                Wallet row = wallets.getById(id);
                edit.accept(row);
                wallets.update(row);
                return null;
            });
        }

        @Test
        void reportsWrittenUnchangedAndMissing() {
            wallets.insert(new Wallet(ID, "alice", 100));
            WalletService service = new WalletService(wallets);

            assertThat(service.withdraw(ID, 30)).isEqualTo(ModifyResult.WRITTEN);
            assertThat(wallets.getById(ID).getCash()).isEqualTo(70);
            assertThat(service.withdraw(ID, 71)).isEqualTo(ModifyResult.UNCHANGED);
            assertThat(service.withdraw("nobody", 1)).isEqualTo(ModifyResult.MISSING);
            assertThat(wallets.getById(ID).getCash()).isEqualTo(70);
            assertThat(wallets.getAll()).hasSize(1);
        }

        @Test
        void anEditThatIsNotReturnedAsTrueIsDiscarded() {
            wallets.insert(new Wallet(ID, "alice", 100));

            assertThat(wallets.modify(ID, row -> {
                row.setCash(0);
                return false;
            })).isEqualTo(ModifyResult.UNCHANGED);

            assertThat(wallets.getById(ID).getCash()).isEqualTo(100);
        }

        @Test
        void aChangeToAColumnTheFunctionIgnoresIsKept() {
            wallets.insert(new Wallet(ID, "alice", 100));
            AtomicInteger runs = new AtomicInteger();

            ModifyResult result = wallets.modify(ID, row -> {
                if (runs.incrementAndGet() == 1) {
                    write(ID, other -> other.setNote("filled in between"));
                }
                row.setCash(row.getCash() - 10);
                return true;
            });

            assertThat(result).isEqualTo(ModifyResult.WRITTEN);
            assertThat(runs).hasValue(2);
            assertThat(wallets.getById(ID).getCash()).isEqualTo(90);
            assertThat(wallets.getById(ID).getNote()).isEqualTo("filled in between");
        }

        @Test
        void aChangeOfLetterCaseAccentOrTrailingSpaceIsAChange() {
            List<String> renames = List.of("alice", "Alice ", "Alicé");
            for (int i = 0; i < renames.size(); i++) {
                String id = "row" + i;
                String renamed = renames.get(i);
                wallets.insert(new Wallet(id, "Alice", 100));
                AtomicInteger runs = new AtomicInteger();

                assertThat(wallets.modify(id, row -> {
                    if (runs.incrementAndGet() == 1) {
                        write(id, other -> other.setOwner(renamed));
                    }
                    row.setCash(1);
                    return true;
                })).isEqualTo(ModifyResult.WRITTEN);

                assertThat(wallets.getById(id).getOwner()).isEqualTo(renamed);
                assertThat(runs).hasValue(2);
            }
        }

        @Test
        void stopsAtTheLimitWithoutWriting() {
            wallets.insert(new Wallet(ID, "alice", 0));
            AtomicInteger runs = new AtomicInteger();

            ModifyResult result = wallets.modify(ID, row -> {
                int run = runs.incrementAndGet();
                write(ID, other -> other.setCash(run));
                row.setCash(-1);
                return true;
            });

            assertThat(result).isEqualTo(ModifyResult.CONTENDED);
            assertThat(runs).hasValue(ModifyAttempts.LIMIT);
            assertThat(wallets.getById(ID).getCash()).isEqualTo(ModifyAttempts.LIMIT);
        }

        @Test
        void aRowDeletedInBetweenIsNotBroughtBack() {
            wallets.insert(new Wallet(ID, "alice", 100));

            assertThat(wallets.modify(ID, row -> {
                asAnotherWriter(() -> {
                    wallets.delById(ID);
                    return null;
                });
                return true;
            })).isEqualTo(ModifyResult.MISSING);

            assertThat(wallets.getById(ID)).isNull();
        }

        @Test
        void aThrowingFunctionWritesNothing() {
            wallets.insert(new Wallet(ID, "alice", 100));
            IllegalStateException failure = new IllegalStateException("from the function");

            assertThatThrownBy(() -> wallets.modify(ID, row -> {
                row.setCash(0);
                throw failure;
            })).isSameAs(failure);

            assertThat(wallets.getById(ID).getCash()).isEqualTo(100);
        }

        @Test
        void theRowKeepsItsId() {
            wallets.insert(new Wallet(ID, "alice", 100));

            assertThat(wallets.modify(ID, row -> {
                row.setId("other");
                row.setCash(5);
                return true;
            })).isEqualTo(ModifyResult.WRITTEN);

            assertThat(wallets.getById(ID).getCash()).isEqualTo(5);
            assertThat(wallets.getById("other")).isNull();
        }

        @Test
        void refusesANullId() {
            assertThatThrownBy(() -> wallets.modify(null, row -> true)).isInstanceOf(DataAccessException.class);
        }

        @Test
        void aTransactionThatFailsUndoesTheWrite() {
            wallets.insert(new Wallet(ID, "alice", 100));

            assertThatThrownBy(() -> wallets.transaction((Runnable) () -> {
                assertThat(new WalletService(wallets).withdraw(ID, 40)).isEqualTo(ModifyResult.WRITTEN);
                assertThat(new WalletService(wallets).withdraw(ID, 40)).isEqualTo(ModifyResult.WRITTEN);
                assertThat(wallets.getById(ID).getCash()).isEqualTo(20);
                throw new IllegalStateException("undo");
            })).hasMessage("undo");

            assertThat(wallets.getById(ID).getCash()).isEqualTo(100);
        }

        @Test
        void concurrentWithdrawalsLoseNothing() throws Exception {
            int threads = 4;
            int each = 25;
            wallets.insert(new Wallet(ID, "alice", threads * each));
            CountDownLatch start = new CountDownLatch(1);
            AtomicInteger written = new AtomicInteger();
            try (var pool = Executors.newFixedThreadPool(threads)) {
                List<java.util.concurrent.Future<?>> done = new ArrayList<>();
                for (int thread = 0; thread < threads; thread++) {
                    done.add(pool.submit(() -> {
                        start.await();
                        for (int i = 0; i < each; i++) {
                            if (new WalletService(wallets).withdraw(ID, 1) == ModifyResult.WRITTEN) {
                                written.incrementAndGet();
                            }
                        }
                        return null;
                    }));
                }
                start.countDown();
                for (var future : done) {
                    future.get(50, TimeUnit.SECONDS);
                }
            }
            assertThat(written.get()).isPositive();
            assertThat(wallets.getById(ID).getCash()).isEqualTo(threads * each - written.get());
        }
    }

    /** The operator of a store whose callers can hold a transaction open. */
    private static <O extends AbstractRelationalDataOperator<?>> O transactional(O operator, HikariDataSource pool) {
        operator.setTransactionManager(new DataSourceTransactionManager(pool));
        return operator;
    }

    /** One attempt inside a transaction that has already read the row, while another writer changes it. */
    private static void contendInTransaction(Contract contract) {
        DataOperator<Wallet> wallets = contract.wallets;
        wallets.insert(new Wallet(ID, "alice", 100));
        AtomicInteger runs = new AtomicInteger();

        wallets.transaction((Runnable) () -> assertThat(wallets.modify(ID, row -> {
            runs.incrementAndGet();
            contract.write(ID, other -> other.setCash(500));
            row.setCash(0);
            return true;
        })).isEqualTo(ModifyResult.CONTENDED));

        assertThat(runs).hasValue(1);
        assertThat(wallets.getById(ID).getCash()).isEqualTo(500);
    }

    @Nested
    class Json extends Contract {
        @BeforeEach
        void open(@TempDir Path directory) {
            wallets = new SimpleJsonDataOperator<>(directory.resolve("rows").toString(), Wallet.class);
        }

        /** {@code transaction(...)} locks the table at its first read, so other writers wait instead. */
        @Test
        void aTransactionMakesOneAttempt() {
            wallets.insert(new Wallet(ID, "alice", 100));
            AtomicInteger runs = new AtomicInteger();

            wallets.transaction((Runnable) () -> assertThat(wallets.modify(ID, row -> {
                Wallet nested = wallets.getById(ID);
                nested.setCash(500 + runs.incrementAndGet());
                try {
                    wallets.update(nested);
                } catch (IllegalAccessException e) {
                    throw new IllegalStateException(e);
                }
                row.setCash(0);
                return true;
            })).isEqualTo(ModifyResult.CONTENDED));

            assertThat(runs).hasValue(1);
            assertThat(wallets.getById(ID).getCash()).isEqualTo(501);
        }
    }

    @Table("modify_types")
    public static class SqliteTypes extends BaseDataEntity<String> {
        private static final long serialVersionUID = 1L;
        @Column("text_float")
        private float textFloat = 0.1f;
        @Column(value = "real_float", type = "FLOAT")
        private float realFloat = 0.1f;
        @Column(value = "real_double", type = "DOUBLE")
        private double realDouble = 0.1 + 0.2;
        @Column(value = "flag", type = "BOOLEAN")
        private boolean flag = true;
        @Column("tags")
        private List<String> tags = List.of("a", "雪");
        @Column(value = "name", type = "VARCHAR(20) COLLATE NOCASE")
        private String name = "Bob";
        @Column(value = "big", type = "BIGINT")
        private long big = Long.MAX_VALUE;
    }

    @Nested
    class Sqlite extends Contract {
        private HikariDataSource pool;

        @BeforeEach
        void open(@TempDir Path directory) throws SQLException {
            pool = RelationalTestEngines.realSqlite(directory.toFile());
            execute("PRAGMA journal_mode=WAL");
            wallets = transactional(new SQLiteDataOperator<>(pool, Wallet.class), pool);
        }

        @AfterEach
        void close() {
            pool.close();
        }

        private void execute(String sql) throws SQLException {
            try (var connection = pool.getConnection(); var statement = connection.createStatement()) {
                statement.execute(sql);
            }
        }

        @Test
        void aConflictInsideATransactionIsReportedAfterOneAttempt() {
            contendInTransaction(this);
        }

        @Test
        void everyColumnTypeComparesWithWhatWasRead() throws SQLException {
            DataOperator<SqliteTypes> rows = new SQLiteDataOperator<>(pool, SqliteTypes.class);
            SqliteTypes row = new SqliteTypes();
            row.setId(ID);
            rows.insert(row);

            assertThat(rows.modify(ID, read -> {
                read.flag = false;
                return true;
            })).isEqualTo(ModifyResult.WRITTEN);
            assertThat(rows.getById(ID).flag).isFalse();

            AtomicInteger runs = new AtomicInteger();
            assertThat(rows.modify(ID, read -> {
                if (runs.incrementAndGet() == 1) {
                    asAnotherWriter(() -> {
                        execute("UPDATE modify_types SET name = 'BOB'");
                        return null;
                    });
                }
                return true;
            })).isEqualTo(ModifyResult.WRITTEN);
            assertThat(runs).hasValue(2);
            assertThat(rows.getById(ID).name).isEqualTo("BOB");
        }
    }

    @Table("modify_types")
    public static class MysqlTypes extends BaseDataEntity<String> {
        private static final long serialVersionUID = 1L;
        @Column("text_float")
        private float textFloat = 0.1f;
        @Column(value = "real_double", type = "DOUBLE")
        private double realDouble = 0.1 + 0.2;
        @Column(value = "price", type = "DECIMAL(20,8)")
        private double price = 1.1;
        @Column(value = "flag", type = "BOOLEAN")
        private boolean flag = true;
        @Column(value = "tags", type = "JSON")
        private Map<String, Integer> tags = Map.of("雪", 1);
        @Column(value = "wide", type = "BIGINT UNSIGNED")
        private long wide = (1L << 53) + 1;
        @Column(value = "latin", type = "VARCHAR(20) CHARACTER SET latin1")
        private String latin = "é";
        @Column(value = "at", type = "TIMESTAMP(6) NULL")
        private String at;
    }

    @Table("modify_float")
    public static class FloatRow extends BaseDataEntity<String> {
        private static final long serialVersionUID = 1L;
        @Column(value = "speed", type = "FLOAT")
        private float speed = 0.5f;
    }

    @Nested
    @DisplayName("Real MySQL (throwaway local database)")
    @EnabledIfSystemProperty(named = RelationalTestEngines.MYSQL_URL_PROPERTY, matches = ".+")
    class RealMysql extends Contract {
        private HikariDataSource pool;

        @BeforeEach
        void open() throws SQLException {
            pool = RelationalTestEngines.realMysql();
            drop();
            wallets = transactional(new MysqlDataOperator<>(pool, Wallet.class), pool);
        }

        @AfterEach
        void close() throws SQLException {
            drop();
            pool.close();
        }

        private void drop() throws SQLException {
            for (String table : List.of("modify_wallet", "modify_types", "modify_float")) {
                RelationalTestEngines.dropTableIfExists(pool, table);
            }
        }

        private void execute(String sql) throws SQLException {
            try (var connection = pool.getConnection(); var statement = connection.createStatement()) {
                statement.execute(sql);
            }
        }

        @Test
        void aConflictInsideATransactionIsReportedAfterOneAttempt() {
            contendInTransaction(this);
        }

        @Test
        void everyColumnTypeComparesWithWhatWasRead() throws SQLException {
            DataOperator<MysqlTypes> rows = new MysqlDataOperator<>(pool, MysqlTypes.class);
            MysqlTypes row = new MysqlTypes();
            row.setId(ID);
            rows.insert(row);

            assertThat(rows.modify(ID, read -> {
                read.flag = false;
                return true;
            })).isEqualTo(ModifyResult.WRITTEN);
            assertThat(rows.getById(ID).flag).isFalse();
        }

        /** 2^53 + 1 and 2^53 are the same number in double precision. */
        @Test
        void aChangeInTheLastDigitOfAnUnsignedNumberIsAChange() {
            DataOperator<MysqlTypes> rows = new MysqlDataOperator<>(pool, MysqlTypes.class);
            MysqlTypes row = new MysqlTypes();
            row.setId(ID);
            rows.insert(row);
            AtomicInteger runs = new AtomicInteger();

            assertThat(rows.modify(ID, read -> {
                if (runs.incrementAndGet() == 1) {
                    asAnotherWriter(() -> {
                        execute("UPDATE modify_types SET wide = wide - 1");
                        return null;
                    });
                }
                return true;
            })).isEqualTo(ModifyResult.WRITTEN);

            assertThat(runs).hasValue(2);
            assertThat(rows.getById(ID).wide).isEqualTo(1L << 53);
        }

        @Test
        void aFloatColumnIsRefusedBeforeTheFunctionRuns() {
            DataOperator<FloatRow> rows = new MysqlDataOperator<>(pool, FloatRow.class);
            FloatRow row = new FloatRow();
            row.setId(ID);
            rows.insert(row);
            AtomicInteger runs = new AtomicInteger();

            // 0.5 happens to compare equal, 0.1 does not. The answer must not depend on the value.
            assertThatThrownBy(() -> rows.modify(ID, read -> runs.incrementAndGet() > 0))
                    .isInstanceOf(DataAccessException.class).hasMessageContaining("speed").hasMessageContaining("FLOAT");
            assertThat(runs).hasValue(0);
        }

        /** The driver reads any non-zero TINYINT(1) as true, and MySQL compares true as 1. */
        @Test
        void aValueThatNeverEqualsWhatWasReadIsNamedInsteadOfRetried() throws SQLException {
            DataOperator<MysqlTypes> rows = new MysqlDataOperator<>(pool, MysqlTypes.class);
            MysqlTypes row = new MysqlTypes();
            row.setId(ID);
            rows.insert(row);
            execute("UPDATE modify_types SET flag = 5");
            AtomicInteger runs = new AtomicInteger();

            assertThatThrownBy(() -> rows.modify(ID, read -> runs.incrementAndGet() > 0))
                    .isInstanceOf(DataAccessException.class).hasMessageContaining("[flag]");
            assertThat(runs).hasValue(1);
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void aThirdPartyOperatorWithoutItSaysSo() {
        DataOperator<Wallet> thirdParty = mock(DataOperator.class, CALLS_REAL_METHODS);

        assertThatThrownBy(() -> thirdParty.modify(ID, row -> true))
                .isInstanceOf(UnsupportedOperationException.class).hasMessageContaining("modify");
    }
}
