package com.ultikits.ultitools.interfaces.impl.data;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.File;
import java.sql.Connection;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import javax.sql.DataSource;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.annotations.Column;
import com.ultikits.ultitools.annotations.Table;
import com.ultikits.ultitools.exceptions.DataAccessException;
import com.ultikits.ultitools.interfaces.TransactionManager;
import com.ultikits.ultitools.interfaces.impl.data.sqlite.SQLiteDataOperator;
import com.ultikits.ultitools.manager.DataSourceTransactionManager;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;

class QueryEngineTest {
    HikariDataSource pool;
    SQLiteDataOperator<Row> rows;
    CountingManager manager;

    @Table("engine")
    static class Row extends BaseDataEntity<String> {
        @Column("points") int score;
        static Runnable firstLoad;
        static int loads;
        static int deletes;
        static int failAt;
        static int transactionalReads;
        static CountingManager manager;

        @Override public void onLoad() {
            if (++loads == 1 && firstLoad != null) {
                firstLoad.run();
            }
            if (manager.hasActiveTransaction()) {
                transactionalReads++;
            }
        }

        @Override public void onDelete() {
            if (++deletes == failAt) {
                throw new IllegalStateException("delete hook");
            }
        }
    }

    static class CountingManager extends DataSourceTransactionManager {
        int begins;
        int commits;

        CountingManager(DataSource pool) {
            super(pool);
        }

        @Override public void begin() {
            begins++;
            super.begin();
        }

        @Override public void commit() {
            commits++;
            super.commit();
        }
    }

    @BeforeEach
    void open(@TempDir File directory) throws Exception {
        HikariConfig config = new HikariConfig();
        config.setJdbcUrl("jdbc:sqlite:" + new File(directory, "engine.db").getAbsolutePath());
        config.setMaximumPoolSize(1);
        config.addDataSourceProperty("journal_mode", "WAL");
        config.addDataSourceProperty("synchronous", "NORMAL");
        pool = new HikariDataSource(config);
        rows = new SQLiteDataOperator<>(pool, Row.class);
        rows.setTransactionManager(new DataSourceTransactionManager(pool));
        List<Row> seed = new ArrayList<>();
        for (int i = 0; i < 205; i++) {
            Row row = new Row();
            row.score = i;
            seed.add(row);
        }
        rows.insertAll(seed);
        manager = new CountingManager(pool);
        rows.setTransactionManager(manager);
        Row.manager = manager;
        Row.loads = Row.deletes = Row.failAt = Row.transactionalReads = 0;
    }

    @AfterEach
    void close() {
        Row.firstLoad = null;
        Row.manager = null;
        pool.close();
    }

    @Test
    void sqlReadsOnlyMaterializeTheReturnedEntity() throws Exception {
        DataSource source = mock(DataSource.class);
        List<Connection> connections = new ArrayList<>();
        when(source.getConnection()).thenAnswer(call -> {
            var connection = mock(Connection.class, delegatesTo(pool.getConnection()));
            connections.add(connection);
            return connection;
        });
        var db = new SQLiteDataOperator<>(source, Row.class);
        connections.clear();
        assertThat(db.query().where("points").eq(42).count()).isOne();
        assertThat(Row.loads).isZero();
        assertThat(db.query().offset(3).first().score).isEqualTo(3);
        assertThat(Row.loads).isOne();
        assertThat(connections).hasSize(2);
        verify(connections.getFirst()).prepareStatement("SELECT COUNT(*) FROM engine WHERE points = ?");
        verify(connections.getLast()).prepareStatement("SELECT * FROM engine LIMIT 1 OFFSET ?");
        assertThat(db.query().limit(0).first()).isNull();
        assertThat(Row.loads).isOne();
        assertThatThrownBy(() -> db.query().where("points").eq(Double.NaN).limit(0).first())
                .isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> db.query().where("points").count()).isInstanceOf(DataAccessException.class);
    }

    @Test
    void orderedAndFilteredQueriesStillUseInMemoryValues() {
        assertThat(rows.query().orderByDesc("points").offset(1).first().score).isEqualTo(203);
        assertThat(rows.query().where("points").gt(10).count()).isEqualTo(194);
        assertThat(Row.loads).isEqualTo(410);
    }

    @Test
    void customOperatorsKeepTheirOwnCandidateSet() {
        var custom = new SQLiteDataOperator<>(pool, Row.class) {
            @Override public List<Row> getAll() {
                return List.of();
            }
        };
        assertThat(custom.query().count()).isZero();
        assertThat(custom.query().first()).isNull();
    }

    @Test
    void validatesIdsBeyondTheFirstBatchBeforeAnyDelete() {
        var missingId = new QueryImpl<>(rows) {
            @Override public List<Row> list() {
                List<Row> selected = super.list();
                selected.add(new Row());
                return selected;
            }
        };
        assertThatThrownBy(() -> missingId.where("points").gte(0).delete())
                .isInstanceOf(DataAccessException.class).hasMessageContaining("null id");
        assertThat(Row.deletes).isZero();
        assertThat(rows.query().count()).isEqualTo(205);
    }

    @Test
    void commitsOncePerHundredIdsIncludingTheFinalPartialBatch() {
        assertThat(rows.query().where("points").gte(0).delete()).isEqualTo(205);
        assertThat(Row.deletes).isEqualTo(205);
        assertThat(manager.commits).isEqualTo(3);
        assertThat(Row.transactionalReads).isZero();
        assertThat(rows.getAll()).isEmpty();
    }

    @Test
    void sqliteWriterCommitsDuringSelection() throws Exception {
        try (var other = java.sql.DriverManager.getConnection(pool.getJdbcUrl());
             var writer = other.createStatement()) {
            writer.executeUpdate("CREATE TABLE audit (n INTEGER)");
            Row.firstLoad = () -> CompletableFuture.runAsync(() -> {
                try {
                    writer.executeUpdate("INSERT INTO audit VALUES (1)");
                } catch (java.sql.SQLException failure) {
                    throw new IllegalStateException(failure);
                }
            }).orTimeout(10, TimeUnit.SECONDS).join();
            assertThat(rows.query().where("points").lt(5).delete()).isEqualTo(5);
            assertThat(Row.deletes).isEqualTo(5);
            try (var result = writer.executeQuery("SELECT n FROM audit")) {
                assertThat(result.next()).isTrue();
            }
        }
    }

    @Test
    void sqliteRepeatedDeletesWithConcurrentWrites() throws Exception {
        try (var other = java.sql.DriverManager.getConnection(pool.getJdbcUrl());
             var writer = other.createStatement();
             var executor = Executors.newSingleThreadExecutor()) {
            writer.executeUpdate("CREATE TABLE audit (n INTEGER)");
            var start = new CyclicBarrier(2);
            var writes = executor.submit(() -> {
                int inserted = 0;
                for (int i = 0; i < 40; i++) {
                    start.await(10, TimeUnit.SECONDS);
                    inserted += writer.executeUpdate("INSERT INTO audit VALUES (1),(2),(3),(4),(5)");
                }
                return inserted;
            });
            for (int i = 0; i < 40; i++) {
                start.await(10, TimeUnit.SECONDS);
                assertThat(rows.query().where("points").lt(5 * (i + 1)).delete()).isEqualTo(5);
            }
            assertThat(writes.get(10, TimeUnit.SECONDS)).isEqualTo(200);
            assertThat(Row.deletes).isEqualTo(200);
        }
    }

    @Test
    void nonJdbcManagersKeepAutoCommit() {
        TransactionManager custom = mock(TransactionManager.class);
        rows.setTransactionManager(custom);
        assertThat(rows.query().where("points").eq(5).delete()).isOne();
        verify(custom, org.mockito.Mockito.never()).begin();
    }

    @Test
    void membershipDoesNotIterateTheLiveCollection() {
        List<Integer> values = new ArrayList<>(List.of(5)) {
            @Override public java.util.Iterator<Integer> iterator() {
                throw new AssertionError("unsynchronized iteration");
            }
        };
        assertThat(rows.query().where("points").in(values).list()).hasSize(1);
        assertThat(rows.query().where("points").in(values).delete()).isOne();
    }

    @Test
    void rollsBackOnlyTheFailingBatch() {
        Row.failAt = 103;
        assertThatThrownBy(() -> rows.query().where("points").gte(0).orderBy("points").delete())
                .hasMessage("delete hook");
        assertThat(rows.getAll()).hasSize(105).allMatch(row -> row.score >= 100);
        assertThat(manager.hasActiveTransaction()).isFalse();
        assertThat(manager.commits).isOne();
        assertThat(Row.deletes).isEqualTo(103);
    }

    @Test
    void callerKeepsControlOfOneTransaction() {
        manager.begin();
        try {
            assertThat(rows.query().where("points").gte(0).delete()).isEqualTo(205);
            assertThat(manager.begins).isOne();
            assertThat(manager.commits).isZero();
            assertThat(rows.query().count()).isZero();
        } finally {
            manager.rollback();
        }
        assertThat(rows.getAll()).hasSize(205);
    }

    @Test
    void directConstructionAlsoRollsBackHookFailures() {
        var direct = new SQLiteDataOperator<>(pool, Row.class);
        Row.failAt = 3;
        assertThatThrownBy(() -> direct.query().where("points").gte(0).delete()).hasMessage("delete hook");
        assertThat(rows.getAll()).hasSize(205);
    }
}
