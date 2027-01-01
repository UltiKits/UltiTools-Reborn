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
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class MysqlDataStepsTest {
    @TempDir Path folder;

    private void run(DataSource pool, DataSteps plan) {
        var module = mock(WalletModule.class);
        module.plan = plan;
        org.mockito.Mockito.doCallRealMethod().when(module).declare(any());
        var host = new ModuleHost(mock(PluginManager.class), module, WalletModule.class, WalletModule.class.getClassLoader());
        var scope = new DataScope("Wallets", folder.toFile(), Set.of(Original.class, Wallets.Cents.class, Values.class, Wallets.Primitive.class));
        var store = mock(MysqlDataStore.class);
        when(store.getDataSource(any())).thenReturn(pool);
        DataStepRunner.run(host, scope, store);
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
