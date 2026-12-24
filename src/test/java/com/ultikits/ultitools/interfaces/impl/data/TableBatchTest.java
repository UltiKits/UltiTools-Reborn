package com.ultikits.ultitools.interfaces.impl.data;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.mock;

import java.io.File;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;

import org.apache.commons.dbutils.QueryRunner;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;

import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.annotations.Column;
import com.ultikits.ultitools.annotations.Table;
import com.ultikits.ultitools.entities.WhereCondition;
import com.ultikits.ultitools.exceptions.DataAccessException;
import com.ultikits.ultitools.interfaces.DataOperator;
import com.ultikits.ultitools.interfaces.impl.data.json.SimpleJsonDataOperator;
import com.ultikits.ultitools.interfaces.impl.data.mysql.MysqlDataOperator;
import com.ultikits.ultitools.interfaces.impl.data.sqlite.SQLiteDataOperator;
import com.ultikits.ultitools.utils.MockBukkitHelper;
import com.zaxxer.hikari.HikariDataSource;

/** {@code DataOperator#forEachBatch} on every backend (#1849). The contract uses only the public interface. */
@ExtendWith(MockBukkitHelper.ServerStateExtension.class)
class TableBatchTest {
    private static final String TABLE = "batch_account";

    @TempDir
    File directory;

    @Table(TABLE)
    public static class Account extends BaseDataEntity<String> {
        private static final long serialVersionUID = 1L;

        @Column(value = "balance", type = "INT")
        private int balance;
        private transient int loads;
        private static int totalLoads;

        @Override
        public void onLoad() {
            loads++;
            totalLoads++;
        }
    }

    abstract static class Contract {
        DataOperator<Account> accounts;

        abstract DataOperator<Account> open() throws SQLException;

        @BeforeEach
        void openTable() throws SQLException {
            accounts = open();
        }

        private void seed(String... ids) {
            for (String id : ids) {
                Account account = new Account();
                account.setId(id);
                account.balance = 10;
                accounts.insert(account);
            }
        }

        private void seed(int count) {
            seed(IntStream.range(0, count).mapToObj("p%03d"::formatted).toArray(String[]::new));
        }

        private List<List<String>> batches(int size) {
            List<List<String>> batches = new ArrayList<>();
            accounts.forEachBatch(size, batch -> batches.add(ids(batch)));
            return batches;
        }

        private static List<String> ids(List<Account> batch) {
            return batch.stream().map(Account::getId).toList();
        }

        @Test
        void ordersEveryRowByIdInBoundedBatches() {
            seed("d", "a", "e", "c", "b");
            assertThat(batches(2)).containsExactly(List.of("a", "b"), List.of("c", "d"), List.of("e"));
            assertThat(batches(5)).containsExactly(List.of("a", "b", "c", "d", "e"));
            assertThat(batches(Integer.MAX_VALUE)).hasSize(1);
        }

        @Test
        void emptyTableNeverCallsTheAction() {
            assertThat(batches(3)).isEmpty();
        }

        @Test
        void falseStopsBeforeTheNextBatch() {
            seed(6);
            List<String> seen = new ArrayList<>();
            accounts.forEachBatch(2, batch -> {
                seen.addAll(ids(batch));
                return seen.size() < 4;
            });
            assertThat(seen).containsExactly("p000", "p001", "p002", "p003");
        }

        // A page offset would skip rows here, because each deletion moves the rest forward.
        @Test
        void deletingTheVisitedRowsSkipsNone() {
            seed(7);
            List<String> seen = new ArrayList<>();
            accounts.forEachBatch(3, batch -> {
                seen.addAll(ids(batch));
                batch.forEach(account -> accounts.delById(account.getId()));
                batch.clear();
                return true;
            });
            assertThat(seen).hasSize(7).doesNotHaveDuplicates();
            assertThat(accounts.getAll()).isEmpty();
        }

        @Test
        void rowsInsertedAndUpdatedMeanwhileNeverRepeatOrHideOthers() throws IllegalAccessException {
            seed(6);
            List<String> seen = new ArrayList<>();
            accounts.forEachBatch(2, batch -> {
                seen.addAll(ids(batch));
                for (Account account : batch) {
                    accounts.update("balance", account.balance + 1, account.getId());
                }
                if (seen.size() == 2) {
                    seed("a-before");
                }
                return true;
            });
            assertThat(seen).containsExactly("p000", "p001", "p002", "p003", "p004", "p005");
            assertThat(accounts.getAll(WhereCondition.eq("balance", 11))).hasSize(6);
        }

        @Test
        void firesTheLoadHookOncePerRow() {
            seed(3);
            List<Integer> loads = new ArrayList<>();
            accounts.forEachBatch(2, batch -> loads.addAll(batch.stream().map(account -> account.loads).toList()));
            assertThat(loads).containsExactly(1, 1, 1);
        }

        @Test
        void anExceptionFromTheActionEndsTheCall() {
            seed(4);
            var failure = new IllegalStateException("stop");
            int[] calls = {0};
            assertThatThrownBy(() -> accounts.forEachBatch(2, batch -> {
                calls[0]++;
                throw failure;
            })).isSameAs(failure);
            assertThat(calls[0]).isOne();
        }

        @Test
        void seesTheWritesOfTheSurroundingTransaction() throws Exception {
            seed(3);
            List<List<String>> seen = accounts.transaction(() -> {
                accounts.delById("p001");
                seed("p009");
                return batches(2);
            });
            assertThat(seen).containsExactly(List.of("p000", "p002"), List.of("p009"));
        }

        @Test
        void refusesInvalidArguments() {
            assertThatThrownBy(() -> accounts.forEachBatch(0, batch -> true))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> accounts.forEachBatch(1, null)).isInstanceOf(NullPointerException.class);
        }
    }

    abstract static class SqlContract extends Contract {
        HikariDataSource pool;

        @Test
        void loadsNoMoreRowsThanTheCurrentBatch() {
            for (int i = 0; i < 5; i++) {
                accounts.insert(new Account());
            }
            Account.totalLoads = 0;
            List<Integer> loaded = new ArrayList<>();
            accounts.forEachBatch(2, batch -> loaded.add(Account.totalLoads));
            assertThat(loaded).containsExactly(2, 4, 5);
        }

        @AfterEach
        void closePool() {
            pool.close();
        }

        @Test
        void holdsNoConnectionWhileTheActionRuns() {
            accounts.insert(new Account());
            List<Integer> active = new ArrayList<>();
            accounts.forEachBatch(1, batch -> active.add(pool.getHikariPoolMXBean().getActiveConnections()));
            assertThat(active).containsExactly(0);
        }
    }

    @Nested
    class Json extends Contract {
        @Override
        DataOperator<Account> open() {
            return new SimpleJsonDataOperator<>(new File(directory, "json").getAbsolutePath(), Account.class);
        }

        @Test
        void skipsRowsDeletedBeforeTheirBatch() {
            for (String id : List.of("a", "b", "c", "d")) {
                Account account = new Account();
                account.setId(id);
                accounts.insert(account);
            }
            List<List<String>> seen = new ArrayList<>();
            accounts.forEachBatch(2, batch -> {
                accounts.delById("c");
                return seen.add(batch.stream().map(Account::getId).toList());
            });
            assertThat(seen).containsExactly(List.of("a", "b"), List.of("d"));
        }
    }

    /** Someone else's operator inherits the default, which relies on {@code getAll()} alone. */
    @Nested
    class ThirdPartyDefault extends Contract {
        @Override
        @SuppressWarnings("unchecked")
        DataOperator<Account> open() {
            var stored = new SimpleJsonDataOperator<>(new File(directory, "json").getAbsolutePath(), Account.class);
            DataOperator<Account> custom = mock(DataOperator.class, delegatesTo(stored));
            doCallRealMethod().when(custom).forEachBatch(anyInt(), any());
            return custom;
        }
    }

    @Nested
    class RealSqlite extends SqlContract {
        @Override
        DataOperator<Account> open() {
            pool = RelationalTestEngines.realSqlite(directory);
            return new SQLiteDataOperator<>(pool, Account.class);
        }

        @Test
        void refusesARowWithoutAnIdBeforeTheFirstBatch() throws SQLException {
            new QueryRunner(pool).update("INSERT INTO " + TABLE + " VALUES (1, NULL), (2, 'a')");
            int[] calls = {0};
            assertThatThrownBy(() -> accounts.forEachBatch(1, batch -> ++calls[0] > 0))
                    .isInstanceOf(DataAccessException.class).hasMessageContaining(TABLE).hasMessageContaining("without an id");
            assertThat(calls[0]).isZero();
        }
    }

    @Nested
    class H2MysqlMode extends SqlContract {
        @Override
        DataOperator<Account> open() {
            pool = RelationalTestEngines.h2MysqlMode(UUID.randomUUID().toString());
            return new MysqlDataOperator<>(pool, Account.class);
        }
    }

    @Nested
    @EnabledIfSystemProperty(named = RelationalTestEngines.MYSQL_URL_PROPERTY, matches = ".+")
    class RealMysql extends SqlContract {
        @Override
        DataOperator<Account> open() throws SQLException {
            pool = RelationalTestEngines.realMysql();
            RelationalTestEngines.dropTableIfExists(pool, TABLE);
            return new MysqlDataOperator<>(pool, Account.class);
        }

        // The table's collation ignores case, so ids come back in another order than String.compareTo.
        @Test
        void followsTheColumnCollationWithoutLosingRows() {
            for (String id : List.of("B", "a", "C", "\u00e9", "f", "z-1", "Z 2", "\uD83D\uDE00")) {
                Account account = new Account();
                account.setId(id);
                accounts.insert(account);
            }
            List<String> seen = new ArrayList<>();
            accounts.forEachBatch(1, batch -> seen.add(batch.getFirst().getId()));
            assertThat(seen).hasSize(8).doesNotHaveDuplicates().containsSubsequence("a", "B", "C", "\u00e9", "f");
        }
    }
}
