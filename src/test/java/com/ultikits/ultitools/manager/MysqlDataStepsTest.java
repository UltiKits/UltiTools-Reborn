package com.ultikits.ultitools.manager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.ultikits.testfixtures.datasteps.Purses;
import com.ultikits.testfixtures.datasteps.Wallets;
import com.ultikits.testfixtures.datasteps.Wallets.Original;
import com.ultikits.testfixtures.datasteps.Wallets.Values;
import com.ultikits.testfixtures.datasteps.Wallets.WalletModule;
import com.ultikits.ultitools.interfaces.DataSteps;
import com.ultikits.ultitools.interfaces.impl.data.RelationalTestEngines;
import com.ultikits.ultitools.interfaces.impl.data.mysql.MysqlDataStore;
import com.zaxxer.hikari.HikariDataSource;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

class MysqlDataStepsTest {
    @TempDir Path folder;

    private void run(DataSource pool, DataSteps plan) {
        var module = mock(WalletModule.class);
        module.plan = plan;
        org.mockito.Mockito.doCallRealMethod().when(module).declare(any());
        var host = new ModuleHost(mock(PluginManager.class), module, WalletModule.class, WalletModule.class.getClassLoader());
        var types = new HashSet<>(Purses.TYPES);
        types.addAll(Set.of(Original.class, Wallets.Cents.class, Values.class, Wallets.Primitive.class, Wallets.CurrentMoney.class));
        var scope = new DataScope("Wallets", folder.toFile(), types);
        var store = mock(MysqlDataStore.class);
        when(store.getDataSource(any())).thenReturn(pool);
        DataStepRunner.run(host, scope, store);
    }

    /** Another host name over the same database, as after a rename or a change from module to external plugin. */
    private void runAs(String owner, DataSource pool, DataSteps plan) {
        var module = mock(WalletModule.class);
        module.plan = plan;
        org.mockito.Mockito.doCallRealMethod().when(module).declare(any());
        var scope = new DataScope(owner.substring(owner.indexOf(':') + 1), folder.toFile(), Set.of(Original.class,
                Wallets.Cents.class, Values.class, Wallets.Primitive.class, Wallets.OldLedger.class, Wallets.Ledger.class,
                Wallets.OldUpperCase.class, Wallets.UpperCase.class));
        var steps = new MysqlDataSteps(new DataStepRunner(owner, scope, DataStepPlan.read(module, scope)), pool);
        steps.apply(steps.probe());
    }

    @Test
    void probeOutageBlocksOnlyDeclaredSteps() throws SQLException {
        var pool = mock(DataSource.class);
        when(pool.getConnection()).thenThrow(new SQLException("offline"));
        run(pool, s -> { });
        verify(pool).getConnection();
        assertThatThrownBy(() -> run(pool, Wallets::declareBoth)).hasRootCauseMessage("offline");
    }

    @Test
    void foundButUnreadableHistoryBlocksEvenAnOldJar() throws SQLException {
        var pool = mock(DataSource.class);
        var db = mock(Connection.class);
        var statement = mock(Statement.class);
        when(pool.getConnection()).thenReturn(db);
        when(db.createStatement()).thenReturn(statement);
        when(db.prepareStatement(anyString())).thenThrow(new SQLException("cannot read"));
        assertThatThrownBy(() -> run(pool, s -> { })).hasRootCauseMessage("cannot read");
    }

    @Test
    void closingAnOperatorHandleNeverReturnsTheLockedSessionToThePool() throws SQLException {
        try (var pool = RelationalTestEngines.h2MysqlMode("data_step_session"); var db = pool.getConnection()) {
            var pinned = com.ultikits.ultitools.interfaces.impl.data.mysql.MysqlDataOperator.pinnedSession(pool, db);
            try (var schema = pinned.getConnection(); var statement = schema.createStatement()) {
                statement.execute("CREATE TABLE step_session_probe (id INT)");
            }
            var transaction = new DataSourceTransactionManager(pinned);
            transaction.beginWrite();
            try (var writer = pinned.getConnection(); var statement = writer.createStatement()) {
                statement.execute("INSERT INTO step_session_probe VALUES (1)");
            }
            transaction.rollback();
            try (var query = db.createStatement(); var result = query.executeQuery("SELECT * FROM step_session_probe")) {
                assertThat(result.next()).isFalse();
            }
        }
    }

    @Nested
    @EnabledIfSystemProperty(named = RelationalTestEngines.MYSQL_URL_PROPERTY, matches = ".+")
    class RealMysql {
        HikariDataSource pool;

        @BeforeEach
        void open() throws SQLException {
            pool = RelationalTestEngines.realMysql();
            RelationalTestEngines.dropTableIfExists(pool, "wallet");
            RelationalTestEngines.dropTableIfExists(pool, "ledger");
            RelationalTestEngines.dropTableIfExists(pool, "purse");
            RelationalTestEngines.dropTableIfExists(pool, StepRecord.TABLE);
        }

        @AfterEach
        void close() {
            pool.close();
        }

        private void execute(String sql) throws SQLException {
            try (var db = pool.getConnection(); var statement = db.createStatement()) {
                statement.execute(sql);
            }
        }

        private String read(String sql) throws SQLException {
            try (var db = pool.getConnection(); var statement = db.createStatement();
                 var row = statement.executeQuery(sql)) {
                assertThat(row.next()).isTrue();
                return row.getString(1);
            }
        }

        private void seed() throws SQLException {
            execute("CREATE TABLE wallet(id varchar(32) primary key,balance double) ENGINE=InnoDB");
            execute("INSERT INTO wallet VALUES ('a',1.23),('b',4.56)");
        }

        @Test
        void storesAllFourPrimitiveDefaults() throws SQLException {
            seed();
            run(pool, Wallets::defaults);
            assertThat(read("SELECT count(*) FROM wallet WHERE balance_cents=0 AND visits=0 AND rate=0 AND enabled=0"))
                    .isEqualTo("2");
        }

        /** SQL keeps a value in its column, so a renamed Java field holds it with or without a copy. */
        @ParameterizedTest
        @ValueSource(strings = {"copies", "never copies", "skips every row"})
        void renamedJavaFieldKeepsEveryValueOfItsColumn(String how) throws SQLException {
            seed();
            execute("INSERT INTO wallet VALUES ('c',0),('d',-5)");
            run(pool, s -> Wallets.renameBalance(s, how).mayChangeNothing());
            assertThat(read("SELECT group_concat(balance ORDER BY id) FROM wallet")).isEqualTo("1.23,4.56,0,-5");
            assertThat(read("SELECT step_id FROM ultitools_data_steps")).isEqualTo("rename");
        }

        private void purses(double balance, double bonus, double other) throws SQLException {
            execute("CREATE TABLE purse(id varchar(32) primary key,balance double,bonus double) ENGINE=InnoDB");
            execute("INSERT INTO purse VALUES ('row'," + balance + "," + bonus + "),('spent'," + other + ",0)");
        }

        /** The cases of the local stores. The Java names never decide which value of a column is the current one. */
        @ParameterizedTest(name = "{0} {1} 5 to {2}, all steps at once: {3}")
        @MethodSource("com.ultikits.ultitools.manager.ReturningFieldNameContract#releases")
        void columnKeepsItsNewestValueWhenItsFieldReturnsToAnEarlierName(Purses.Chain chain, Purses.Callback callback,
                double amount, boolean atOnce) throws SQLException {
            purses(5, 0, atOnce ? 0 : 2);
            if (!atOnce) {
                run(pool, chain::middleRelease);
                execute("UPDATE purse SET balance=IF(id='row'," + amount + ",0)");
            }
            run(pool, s -> chain.lastRelease(s, callback, value -> value == 5 ? amount : value));
            assertThat(read("SELECT group_concat(balance ORDER BY id) FROM purse")).isEqualTo((int) amount + ",0");
        }

        @ParameterizedTest
        @CsvSource({"true,true", "true,false", "false,true", "false,false"})
        void fieldsThatExchangeNamesKeepTheirOwnColumns(boolean amount, boolean bonus) throws SQLException {
            purses(5, 7, 0);
            run(pool, s -> Purses.swap(s, amount, bonus));
            assertThat(read("SELECT concat(balance, '/', bonus) FROM purse WHERE id='row'")).isEqualTo("5/7");
        }

        @ParameterizedTest
        @EnumSource(Purses.Callback.class)
        void nameThatNeverChangedKeepsItsColumn(Purses.Callback callback) throws SQLException {
            purses(5, 7, 0);
            run(pool, s -> Purses.sameNameAgain(s, callback));
            assertThat(read("SELECT concat(balance, '/', bonus) FROM purse WHERE id='row'")).isEqualTo("5/7");
        }

        @Test
        void brokenLockSessionRollsBackAndRestartCompletesBothSteps() throws SQLException {
            seed();
            var borrowed = new java.util.concurrent.atomic.AtomicReference<Connection>();
            var faulty = mock(DataSource.class, delegatesTo(pool));
            doAnswer(call -> {
                var db = pool.getConnection();
                borrowed.set(db);
                return db;
            }).when(faulty).getConnection();
            var visits = new AtomicInteger();
            assertThatThrownBy(() -> run(faulty, s -> s.convert("interrupted", Original.class, Values.class,
                    (old, next) -> {
                        next.receipt = old.getId();
                        if (visits.incrementAndGet() == 2) {
                            // Hikari eviction queues the physical close. Abort the locked session inline instead.
                            var session = borrowed.get();
                            assertDoesNotThrow(() -> session.abort(Runnable::run));
                            assertThat(assertDoesNotThrow(() -> session.isValid(1))).isFalse();
                        }
                        return true;
                    }))).isInstanceOf(IllegalStateException.class);
            assertThat(visits.get()).isEqualTo(2);
            assertThat(read("SELECT count(receipt) FROM wallet")).isEqualTo("0");
            assertThat(read("SELECT count(*) FROM ultitools_data_steps")).isEqualTo("0");
            run(pool, Wallets::declareBoth);
            run(pool, Wallets::declareBoth);
            assertThat(read("SELECT group_concat(receipt ORDER BY id) FROM wallet")).isEqualTo("a/123,b/456");
            assertThat(read("SELECT count(*) FROM ultitools_data_steps")).isEqualTo("2");
        }

        @Test
        void competingStartsRecheckHistoryUnderLock() throws Exception {
            seed();
            var entered = new CountDownLatch(1);
            var resume = new CountDownLatch(1);
            var conversions = new AtomicInteger();
            DataSteps plan = s -> s.convert("once", Original.class, Values.class, (old, next) -> {
                conversions.incrementAndGet();
                entered.countDown();
                try {
                    if (!resume.await(8, TimeUnit.SECONDS)) {
                        throw new IllegalStateException("second startup missing");
                    }
                } catch (InterruptedException e) {
                    throw new IllegalStateException(e);
                }
                next.receipt = old.getId();
                return true;
            });
            try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
                var first = workers.submit(() -> run(pool, plan));
                assertThat(entered.await(8, TimeUnit.SECONDS)).isTrue();
                var competing = mock(DataSource.class, delegatesTo(pool));
                doAnswer(call -> {
                    var db = pool.getConnection();
                    var session = mock(Connection.class, delegatesTo(db));
                    doAnswer(query -> {
                        String sql = query.getArgument(0);
                        if (sql.contains("GET_LOCK")) {
                            resume.countDown();
                        }
                        return db.prepareStatement(sql);
                    }).when(session).prepareStatement(anyString());
                    return session;
                }).when(competing).getConnection();
                run(competing, plan);
                first.get(10, TimeUnit.SECONDS);
            }
            assertThat(conversions.get()).isEqualTo(2);
            assertThat(read("SELECT count(*) FROM ultitools_data_steps")).isEqualTo("1");
        }

        @ParameterizedTest
        @ValueSource(strings = {"module:WalletsPlus", "module:wallets", "plugin:Wallets"})
        void anotherHostNameCannotRepeatAStepOverCurrentRows(String renamed) throws SQLException {
            seed();
            DataSteps toCents = Wallets::toCents;
            run(pool, toCents);
            execute("UPDATE wallet SET balance_cents=99999");
            execute("CREATE TABLE ledger(id varchar(32) primary key,balance double) ENGINE=InnoDB");
            DataSteps laterConflict = s -> {
                s.convert("ledger", Wallets.OldLedger.class, Wallets.Ledger.class, (old, next) -> true);
                toCents.declare(s);
            };
            for (DataSteps plan : java.util.List.<DataSteps>of(toCents, laterConflict)) {
                assertThatThrownBy(() -> runAs(renamed, pool, plan)).hasMessageContainingAll("'wallet'", "to-cents",
                        "module:Wallets", renamed, "Server owners:", "Authors:");
            }
            assertThat(read("SELECT group_concat(DISTINCT balance_cents) FROM wallet")).isEqualTo("99999");
            assertThat(read("SELECT group_concat(DISTINCT owner) FROM ultitools_data_steps")).isEqualTo("module:Wallets");
            assertThat(read("SELECT count(*) FROM information_schema.columns WHERE table_schema=DATABASE() "
                    + "AND table_name='ledger'")).isEqualTo("2");
            run(pool, toCents);
            assertThat(read("SELECT group_concat(step_id,'@',table_name ORDER BY ordinal_no) FROM ultitools_data_steps"))
                    .isEqualTo("to-cents@wallet");
        }

        @Test
        void unrelatedHostWithTheSameStepIdOnItsOwnTableStillConverts() throws SQLException {
            seed();
            execute("CREATE TABLE ledger(id varchar(32) primary key,balance double) ENGINE=InnoDB");
            execute("INSERT INTO ledger VALUES ('x',7.89)");
            run(pool, Wallets::declareBoth);
            runAs("module:Ledgers", pool, Wallets::ledger);
            assertThat(read("SELECT balance_cents FROM ledger")).isEqualTo("789");
            assertThat(read("SELECT count(*) FROM ultitools_data_steps WHERE step_id='to-cents'")).isEqualTo("2");
        }

        /** The server decides whether two spellings are one table. */
        @Test
        void recordOfATableWithOtherLetterCaseFollowsTheServerSetting() throws SQLException {
            execute("DROP TABLE IF EXISTS Wallet");
            seed();
            run(pool, Wallets::toCents);
            boolean sameTable = !"0".equals(read("SELECT @@lower_case_table_names"));
            if (!sameTable) {
                execute("CREATE TABLE Wallet(id varchar(32) primary key,balance double) ENGINE=InnoDB");
                execute("INSERT INTO Wallet VALUES ('x',7.89)");
            }
            try {
                if (sameTable) {
                    assertThatThrownBy(() -> runAs("module:Banks", pool, Wallets::upperCase)).hasMessageContaining("module:Wallets");
                } else {
                    runAs("module:Banks", pool, Wallets::upperCase);
                    assertThat(read("SELECT balance_cents FROM Wallet")).isEqualTo("789");
                }
            } finally {
                execute("DROP TABLE IF EXISTS Wallet");
            }
        }

        @Test
        void recordOfARemovedTableDoesNotRefuseAnotherHost() throws SQLException {
            seed();
            run(pool, Wallets::toCents);
            execute("DROP TABLE wallet");
            runAs("module:WalletsPlus", pool, Wallets::toCents);
            assertThat(read("SELECT count(*) FROM ultitools_data_steps WHERE owner='module:WalletsPlus'")).isEqualTo("1");
            assertThat(read("SELECT count(*) FROM information_schema.tables WHERE table_schema=DATABASE() "
                    + "AND table_name='wallet'")).isEqualTo("0");
        }

        /** Two unrelated hosts hold different conversion locks while both create the record table. */
        @RepeatedTest(5)
        void hostsOnDifferentTablesCanCreateTheRecordTableAtTheSameTime() throws Exception {
            seed();
            execute("CREATE TABLE ledger(id varchar(32) primary key,balance double) ENGINE=InnoDB");
            execute("INSERT INTO ledger VALUES ('x',7.89)");
            var ready = new java.util.concurrent.CyclicBarrier(2);
            try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
                var first = workers.submit(() -> {
                    ready.await(8, TimeUnit.SECONDS);
                    run(pool, Wallets::toCents);
                    return null;
                });
                var second = workers.submit(() -> {
                    ready.await(8, TimeUnit.SECONDS);
                    runAs("module:Ledgers", pool, Wallets::ledger);
                    return null;
                });
                first.get(20, TimeUnit.SECONDS);
                second.get(20, TimeUnit.SECONDS);
            }
            assertThat(read("SELECT group_concat(balance_cents ORDER BY id) FROM wallet")).isEqualTo("123,456");
            assertThat(read("SELECT balance_cents FROM ledger")).isEqualTo("789");
            assertThat(read("SELECT count(*) FROM ultitools_data_steps")).isEqualTo("2");
        }

        @Test
        void simultaneousFirstStartsUnderTwoNamesConvertOnce() throws Exception {
            seed();
            var entered = new CountDownLatch(1);
            var resume = new CountDownLatch(1);
            var conversions = new AtomicInteger();
            DataSteps plan = s -> s.convert("once", Original.class, Values.class, (old, next) -> {
                conversions.incrementAndGet();
                entered.countDown();
                assertThat(assertDoesNotThrow(() -> resume.await(8, TimeUnit.SECONDS))).isTrue();
                next.receipt = old.getId();
                return true;
            });
            try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
                var first = workers.submit(() -> run(pool, plan));
                assertThat(entered.await(8, TimeUnit.SECONDS)).isTrue();
                var second = workers.submit(() -> runAs("module:WalletsPlus", pool, plan));
                // The second session is queued for a lock: the conversion lock, or a row that the first one changed.
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
                while ("0".equals(read("SELECT count(*) FROM information_schema.processlist WHERE info LIKE 'SELECT GET_LOCK%'"))
                        && System.nanoTime() < deadline) {
                    Thread.sleep(20);
                }
                resume.countDown();
                first.get(10, TimeUnit.SECONDS);
                assertThatThrownBy(() -> second.get(15, TimeUnit.SECONDS)).hasStackTraceContaining("recorded by module:Wallets");
            }
            assertThat(conversions.get()).isEqualTo(2);
            assertThat(read("SELECT group_concat(owner) FROM ultitools_data_steps")).isEqualTo("module:Wallets");
        }

        @ParameterizedTest
        @ValueSource(strings = {"confirmed", "missing", "unavailable"})
        void lostCommitReplyNeverReplaysTheCallback(String outcome) throws SQLException {
            seed();
            var attempts = new AtomicInteger();
            var visits = new AtomicInteger();
            DataSteps plan = s -> s.convert("once", Original.class, Values.class, (old, next) -> {
                visits.incrementAndGet();
                next.receipt = old.getId();
                return true;
            });
            var faulty = mock(DataSource.class, delegatesTo(pool));
            doAnswer(call -> {
                if (attempts.get() > 0 && outcome.equals("unavailable")) {
                    throw new SQLException("offline");
                }
                var db = pool.getConnection();
                var session = mock(Connection.class, delegatesTo(db));
                doAnswer(commit -> {
                    attempts.incrementAndGet();
                    if (outcome.equals("missing")) {
                        db.rollback();
                    } else {
                        db.commit();
                    }
                    pool.evictConnection(db);
                    throw new SQLException("lost reply");
                }).when(session).commit();
                return session;
            }).when(faulty).getConnection();
            if (outcome.equals("confirmed")) {
                run(faulty, plan);
            } else {
                assertThatThrownBy(() -> run(faulty, plan))
                        .hasStackTraceContaining(outcome.equals("missing") ? "not committed" : "unknown");
            }
            assertThat(attempts.get()).isEqualTo(1);
            assertThat(visits.get()).isEqualTo(2);
            assertThat(read("SELECT count(receipt) FROM wallet")).isEqualTo(outcome.equals("missing") ? "0" : "2");
            assertThat(read("SELECT count(*) FROM ultitools_data_steps")).isEqualTo(outcome.equals("missing") ? "0" : "1");
        }

        @Test
        void freshInstallAndOtherOwners() throws SQLException {
            run(pool, Wallets::declareBoth);
            execute("INSERT INTO ultitools_data_steps(id,format,owner,ordinal_no,step_id) VALUES ('foreign-key',1,'plugin:Wallets',1,'other')");
            run(pool, Wallets::declareBoth);
            assertThat(read("SELECT count(*) FROM ultitools_data_steps")).isEqualTo("3");
            assertThat(read("SELECT count(*) FROM ultitools_data_steps WHERE table_name='wallet'")).isEqualTo("2");
            assertThat(read("SELECT count(*) FROM information_schema.tables WHERE table_schema=DATABASE() "
                    + "AND table_name='wallet'")).isEqualTo("0");
            assertThatThrownBy(() -> run(pool, s -> { })).hasMessageContaining("invalid data step");
        }

        @Test
        void secondRowFailureAndNonTransactionalTables() throws SQLException {
            seed();
            assertThatThrownBy(() -> run(pool, s -> s.convert("test", Original.class, Values.class, (old, next) -> {
                if ("b".equals(old.getId())) {
                    throw new IllegalStateException("bad row");
                }
                next.receipt = "first";
                return true;
            }))).hasRootCauseMessage("bad row");
            assertThat(read("SELECT count(receipt) FROM wallet")).isEqualTo("0");
            assertThat(read("SELECT count(*) FROM ultitools_data_steps")).isEqualTo("0");
            execute("ALTER TABLE wallet ENGINE=MyISAM");
            assertThatThrownBy(() -> run(pool, Wallets::declareBoth)).hasStackTraceContaining("InnoDB");
            assertThat(read("SELECT count(*) FROM ultitools_data_steps")).isEqualTo("0");
        }
    }
}
