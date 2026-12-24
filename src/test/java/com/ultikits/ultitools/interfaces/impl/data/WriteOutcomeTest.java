package com.ultikits.ultitools.interfaces.impl.data;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.SQLTransientConnectionException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import javax.sql.DataSource;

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
import com.ultikits.ultitools.entities.InsertResult;
import com.ultikits.ultitools.entities.InsertResult.Outcome;
import com.ultikits.ultitools.exceptions.DataAccessException;
import com.ultikits.ultitools.interfaces.DataOperator;
import com.ultikits.ultitools.interfaces.impl.data.json.SimpleJsonDataOperator;
import com.ultikits.ultitools.interfaces.impl.data.mysql.MysqlDataOperator;
import com.ultikits.ultitools.interfaces.impl.data.sqlite.SQLiteDataOperator;
import com.ultikits.ultitools.manager.DataSourceTransactionManager;
import com.ultikits.ultitools.utils.MockBukkitHelper;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;

/**
 * {@code updateCounted(column, value, id)}, {@code deleteById} (#1843) and {@code insertIfAbsent}
 * (#1845) report what the backend did. The contract uses only the public {@link DataOperator} API
 * and runs on JSON, real SQLite and, when configured, real MySQL.
 */
@ExtendWith(MockBukkitHelper.ServerStateExtension.class)
class WriteOutcomeTest {
    private static final String TABLE = "write_outcome_row";
    private static final String CONNECTION_LOST = "08S01";
    private static final int CALLERS = 8;
    /** Extra work for {@link Row#onLoad()} on the thread that sets it. */
    private static final ThreadLocal<Runnable> DURING_LOAD = new ThreadLocal<>();

    @Table(TABLE)
    public static class Row extends BaseDataEntity<String> {
        private static final long serialVersionUID = 1L;

        @Column("name")
        private String name;

        @Column("note")
        private String note;

        private transient int loads;

        public Row() {
        }

        Row(String id, String name) {
            setId(id);
            this.name = name;
            this.note = "note of " + name;
        }

        @Override
        public void onLoad() {
            loads++;
            Runnable work = DURING_LOAD.get();
            if (work != null) {
                DURING_LOAD.remove();
                work.run();
            }
        }
    }

    /** What a caller sees through the public API, on every backend. */
    abstract static class Contract {
        DataOperator<Row> rows;

        @Test
        void insertIfAbsentCreatesOnceAndThenReturnsTheStoredRow() {
            Row first = new Row("a", "first");
            InsertResult<Row> created = rows.insertIfAbsent(first);
            assertThat(created.created()).isTrue();
            assertThat(created.outcome()).isEqualTo(Outcome.CREATED);
            assertThat(created.row()).isSameAs(first);
            assertThat(created.failure()).isNull();

            Row second = new Row("a", "second");
            InsertResult<Row> existed = rows.insertIfAbsent(second);
            assertThat(existed.created()).isFalse();
            assertThat(existed.outcome()).isEqualTo(Outcome.EXISTED);
            assertThat(existed.row()).isNotSameAs(first).isNotSameAs(second);
            assertThat(existed.row().name).isEqualTo("first");
            assertThat(existed.row().loads).isOne();
            assertThat(rows.getAll()).extracting(row -> row.name).containsExactly("first");
        }

        @Test
        void insertIfAbsentAssignsAMissingIdAndTheCreatedRowCanBeUpdated() throws IllegalAccessException {
            Row row = rows.insertIfAbsent(new Row(null, "new")).row();
            assertThat(row.getId()).isNotBlank();
            row.name = "changed";
            rows.update(row);
            assertThat(rows.getById(row.getId()).name).isEqualTo("changed");
        }

        @Test
        void exactlyOneOfSeveralCallersCreatesTheRow() throws Exception {
            List<InsertResult<Row>> results = concurrently(caller -> rows.insertIfAbsent(new Row("a", "caller " + caller)));

            assertThat(results).filteredOn(InsertResult::created).hasSize(1);
            assertThat(results).filteredOn(result -> result.outcome() == Outcome.EXISTED).hasSize(CALLERS - 1);
            String stored = rows.getById("a").name;
            assertThat(results).allSatisfy(result -> assertThat(result.row().name).isEqualTo(stored));
        }

        @Test
        void exactlyOneOfSeveralCallersDeletesTheRow() throws Exception {
            rows.insert(new Row("a", "first"));
            assertThat(concurrently(caller -> rows.deleteById("a"))).filteredOn(removed -> removed).hasSize(1);
            assertThat(rows.getById("a")).isNull();
        }

        @Test
        void deleteByIdReportsWhetherARowWasRemoved() {
            rows.insert(new Row("a", "first"));
            rows.insert(new Row("b", "other"));
            assertThat(rows.deleteById("missing")).isFalse();
            assertThat(rows.deleteById("a")).isTrue();
            assertThat(rows.deleteById("a")).isFalse();
            assertThat(rows.getAll()).extracting(BaseDataEntity::getId).containsExactly("b");
            assertThatThrownBy(() -> rows.deleteById(null)).isInstanceOf(DataAccessException.class);
        }

        @Test
        void columnUpdateCountsTheRowAndLeavesOtherColumnsAlone() {
            rows.insert(new Row("a", "first"));
            assertThat(rows.updateCounted("name", "second", "a")).isOne();
            assertThat(rows.updateCounted("name", "second", "a")).as("a row that already holds the value").isOne();
            assertThat(rows.updateCounted("name", "ghost", "missing")).isZero();
            Row stored = rows.getById("a");
            assertThat(stored.name).isEqualTo("second");
            assertThat(stored.note).isEqualTo("note of first");
            assertThat(rows.getById("missing")).isNull();
            assertThatThrownBy(() -> rows.updateCounted("name", "x", null)).isInstanceOf(DataAccessException.class);
            assertThatThrownBy(() -> rows.updateCounted("id", "x", "a")).isInstanceOf(DataAccessException.class);
        }

        @Test
        void outcomesInsideATransactionFollowItsRollbackAndCommit() throws Exception {
            rows.insert(new Row("kept", "kept"));
            assertThatThrownBy(() -> rows.transaction((Callable<Void>) () -> {
                assertThat(rows.insertIfAbsent(new Row("a", "rolled back")).created()).isTrue();
                assertThat(rows.insertIfAbsent(new Row("a", "again")).row().name).isEqualTo("rolled back");
                assertThat(rows.updateCounted("name", "rolled back", "kept")).isOne();
                assertThat(rows.deleteById("kept")).isTrue();
                throw new IllegalStateException("roll back");
            })).isInstanceOf(IllegalStateException.class);
            assertThat(rows.getAll()).extracting(row -> row.name).containsExactly("kept");

            // A refused key must not spoil the transaction.
            rows.transaction((Callable<Void>) () -> {
                assertThat(rows.insertIfAbsent(new Row("kept", "other")).outcome()).isEqualTo(Outcome.EXISTED);
                assertThat(rows.deleteById("kept")).isTrue();
                assertThat(rows.insertIfAbsent(new Row("kept", "replaced")).created()).isTrue();
                return null;
            });
            assertThat(rows.getAll()).extracting(row -> row.name).containsExactly("replaced");
        }
    }

    @Nested
    class Json extends Contract {
        @BeforeEach
        void open(@TempDir Path folder) {
            rows = new SimpleJsonDataOperator<>(folder.resolve(TABLE).toString(), Row.class);
        }
    }

    abstract static class Relational extends Contract {
        HikariDataSource pool;

        abstract AbstractRelationalDataOperator<Row> operator(DataSource source);

        void open(HikariDataSource opened) throws SQLException {
            pool = opened;
            RelationalTestEngines.dropTableIfExists(pool, TABLE);
            rows = managed(pool);
        }

        AbstractRelationalDataOperator<Row> managed(DataSource source) {
            var operator = operator(source);
            operator.setTransactionManager(new DataSourceTransactionManager(source));
            return operator;
        }

        @AfterEach
        void close() {
            pool.close();
        }

        void execute(String sql) throws SQLException {
            try (var connection = pool.getConnection(); var statement = connection.createStatement()) {
                statement.execute(sql);
            }
        }

        /** A pool whose next INSERT is executed and then handled by {@code after}. */
        DataSource afterInsert(AfterInsert after) throws SQLException {
            DataSource source = spy(pool);
            doAnswer(call -> {
                Connection connection = spy((Connection) call.callRealMethod());
                doAnswer(prepare -> {
                    PreparedStatement statement = (PreparedStatement) prepare.callRealMethod();
                    if (!prepare.getArgument(0, String.class).startsWith("INSERT")) {
                        return statement;
                    }
                    PreparedStatement insert = spy(statement);
                    doAnswer(run -> {
                        try {
                            run.callRealMethod();
                        } catch (SQLException refused) {
                            after.run(refused);
                            throw refused;
                        }
                        after.run(null);
                        return 1;
                    }).when(insert).executeUpdate();
                    return insert;
                }).when(connection).prepareStatement(anyString());
                return connection;
            }).when(source).getConnection();
            return source;
        }

        @Test
        void aLostAnswerIsUnknownAndNeverReadsAsExisting() throws SQLException {
            var lossy = managed(afterInsert(AfterInsert.LOSE_CONNECTION));
            InsertResult<Row> result = lossy.insertIfAbsent(new Row("a", "stored anyway"));

            assertThat(result.outcome()).isEqualTo(Outcome.UNKNOWN);
            assertThat(result.created()).isFalse();
            assertThat(result.failure()).hasRootCauseInstanceOf(SQLException.class);
            assertThatThrownBy(result::row).isInstanceOf(DataAccessException.class).hasCause(result.failure());
            assertThat(rows.getById("a").name).as("the row the caller could not be told about").isEqualTo("stored anyway");
        }

        @Test
        void aLostAnswerInsideATransactionThrowsAndRollsBack() throws SQLException {
            var lossy = managed(afterInsert(AfterInsert.LOSE_CONNECTION));
            assertThatThrownBy(() -> lossy.transaction(() -> lossy.insertIfAbsent(new Row("a", "first"))))
                    .isInstanceOf(DataAccessException.class).hasMessageContaining("Failed to insert entity");
            assertThat(rows.getById("a")).isNull();
        }

        @Test
        void aConnectionThatWasNeverObtainedIsAFailureNotAnUnknownOutcome() throws SQLException {
            DataSource source = spy(pool);
            var offline = managed(source);
            doThrow(new SQLTransientConnectionException("offline", "08001")).when(source).getConnection();
            assertThatThrownBy(() -> offline.insertIfAbsent(new Row("a", "first"))).isInstanceOf(DataAccessException.class);
            assertThat(rows.getById("a")).isNull();
        }

        @Test
        void aKeyFreedAfterTheRefusalIsInsertedAgain() throws SQLException {
            rows.insert(new Row("a", "leaving"));
            var racing = managed(afterInsert(refused -> {
                if (refused != null) {
                    rows.delById("a");
                }
            }));
            InsertResult<Row> result = racing.insertIfAbsent(new Row("a", "arriving"));
            assertThat(result.created()).isTrue();
            assertThat(rows.getById("a").name).isEqualTo("arriving");
        }

        /** {@code onLoad()} may read the database, so the insert must have returned its connection by then. */
        @Test
        void onLoadOfAnExistingRowCanUseTheOnlyConnection() {
            rows.insert(new Row("a", "first"));
            HikariConfig config = new HikariConfig();
            pool.copyStateTo(config);
            config.setMinimumIdle(1);
            config.setMaximumPoolSize(1);
            config.setConnectionTimeout(1000);
            List<String> seen = new ArrayList<>();
            try (var single = new HikariDataSource(config)) {
                var operator = managed(single);
                DURING_LOAD.set(() -> seen.add(operator.getById("a").name));
                assertThat(operator.insertIfAbsent(new Row("a", "second")).outcome()).isEqualTo(Outcome.EXISTED);
            } finally {
                DURING_LOAD.remove();
            }
            assertThat(seen).containsExactly("first");
        }

        @Test
        void aConflictInAnotherUniqueColumnThrows() throws SQLException {
            execute("CREATE UNIQUE INDEX one_name ON " + TABLE + " (name)");
            rows.insert(new Row("a", "taken"));
            assertThatThrownBy(() -> rows.insertIfAbsent(new Row("b", "taken")))
                    .isInstanceOf(DataAccessException.class).hasCauseInstanceOf(SQLException.class);
            assertThat(rows.getAll()).extracting(BaseDataEntity::getId).containsExactly("a");
        }
    }

    @Nested
    class RealSqlite extends Relational {
        @TempDir
        Path folder;

        @BeforeEach
        void open() throws SQLException {
            open(RelationalTestEngines.realSqlite(folder.toFile()));
        }

        @Override
        AbstractRelationalDataOperator<Row> operator(DataSource source) {
            return new SQLiteDataOperator<>(source, Row.class);
        }

        @Test
        void aRowSkippedByATriggerIsNotReportedAsCreated() throws SQLException {
            execute("CREATE TRIGGER skip_all BEFORE INSERT ON " + TABLE + " BEGIN SELECT RAISE(IGNORE); END");
            assertThatThrownBy(() -> rows.insertIfAbsent(new Row("a", "first"))).isInstanceOf(DataAccessException.class);
            assertThat(rows.getById("a")).isNull();
        }
    }

    @Nested
    @EnabledIfSystemProperty(named = RelationalTestEngines.MYSQL_URL_PROPERTY, matches = ".+")
    class RealMysql extends Relational {
        @BeforeEach
        void open() throws SQLException {
            open(RelationalTestEngines.realMysql());
        }

        @Override
        AbstractRelationalDataOperator<Row> operator(DataSource source) {
            return new MysqlDataOperator<>(source, Row.class);
        }

        @Test
        void aRowCommittedAfterTheSnapshotIsReturned() throws Exception {
            var other = managed(pool);
            InsertResult<Row> result = rows.transaction(() -> {
                assertThat(rows.getById("a")).isNull(); // Takes the snapshot.
                inAnotherThread(() -> other.insertIfAbsent(new Row("a", "other server")));
                assertThat(rows.getById("a")).as("the snapshot hides the row").isNull();
                return rows.insertIfAbsent(new Row("a", "too late"));
            });
            assertThat(result.outcome()).isEqualTo(Outcome.EXISTED);
            assertThat(result.row().name).isEqualTo("other server");
        }

        @Test
        void twoTransactionsRefusedByTheSameKeyDoNotDeadlock() throws Exception {
            rows.insert(new Row("a", "first"));
            var other = managed(pool);
            List<Outcome> outcomes = rows.transaction(() -> {
                Outcome own = rows.insertIfAbsent(new Row("a", "x")).outcome();
                return List.of(own, inAnotherThread(() ->
                        other.transaction(() -> other.insertIfAbsent(new Row("a", "y")))).outcome());
            });
            assertThat(outcomes).containsExactly(Outcome.EXISTED, Outcome.EXISTED);
        }

        @Test
        void aConnectionKilledByTheServerWhileTheInsertWaitsIsUnknown() throws Exception {
            try (var holder = pool.getConnection(); var hold = holder.createStatement();
                 var executor = Executors.newSingleThreadExecutor()) {
                holder.setAutoCommit(false);
                hold.executeUpdate("INSERT INTO " + TABLE + " (id, name) VALUES ('a', 'uncommitted')");
                Future<InsertResult<Row>> waiting = executor.submit(() -> rows.insertIfAbsent(new Row("a", "waiting")));
                execute("KILL " + waitingInsert());
                InsertResult<Row> result = waiting.get(20, TimeUnit.SECONDS);
                holder.rollback();
                assertThat(result.outcome()).isEqualTo(Outcome.UNKNOWN);
            }
            assertThat(rows.insertIfAbsent(new Row("b", "after recovery")).created()).isTrue();
        }

        private long waitingInsert() throws Exception {
            String find = "SELECT ID FROM information_schema.PROCESSLIST WHERE INFO LIKE 'INSERT INTO " + TABLE + "%'";
            for (int attempt = 0; attempt < 200; attempt++) {
                try (var connection = pool.getConnection(); var statement = connection.createStatement();
                     var found = statement.executeQuery(find)) {
                    if (found.next()) {
                        return found.getLong(1);
                    }
                }
                Thread.sleep(50);
            }
            throw new AssertionError("The insert never waited for the held key.");
        }
    }

    /** A third-party operator inherits the defaults. */
    @Nested
    class ThirdPartyDefaults {
        @SuppressWarnings("unchecked")
        private final DataOperator<Row> rows = mock(DataOperator.class, CALLS_REAL_METHODS);

        @Test
        void insertIfAbsentIsRefusedInsteadOfGuessed() {
            assertThatThrownBy(() -> rows.insertIfAbsent(new Row("a", "first")))
                    .isInstanceOf(UnsupportedOperationException.class).hasMessageContaining("insertIfAbsent");
            verify(rows, never()).insert(any());
        }

        @Test
        void columnUpdateAndDeleteCheckThatTheRowExists() {
            doReturn(false).when(rows).exist(any(com.ultikits.ultitools.entities.WhereCondition[].class));
            assertThat(rows.updateCounted("name", "x", "a")).isZero();
            verify(rows, never()).update(any(), any(), any());
            assertThat(rows.deleteById("a")).isFalse();

            doReturn(true).when(rows).exist(any(com.ultikits.ultitools.entities.WhereCondition[].class));
            assertThat(rows.updateCounted("name", "x", "a")).isOne();
            verify(rows).update("name", "x", "a");
            assertThat(rows.deleteById("a")).as("the row is still there").isFalse();

            doReturn(true, false).when(rows).exist(any(com.ultikits.ultitools.entities.WhereCondition[].class));
            assertThat(rows.deleteById("a")).isTrue();
            assertThatThrownBy(() -> rows.deleteById(null)).isInstanceOf(DataAccessException.class);
            assertThatThrownBy(() -> rows.updateCounted("name", "x", null)).isInstanceOf(DataAccessException.class);
        }
    }

    interface AfterInsert {
        AfterInsert LOSE_CONNECTION = refused -> {
            throw new SQLException("Communications link failure", CONNECTION_LOST);
        };

        void run(SQLException refused) throws SQLException;
    }

    interface Caller<R> {
        R call(int caller) throws Exception;
    }

    private static <R> List<R> concurrently(Caller<R> action) throws Exception {
        var start = new CyclicBarrier(CALLERS);
        try (var executor = Executors.newFixedThreadPool(CALLERS)) {
            List<Future<R>> pending = new ArrayList<>();
            for (int i = 0; i < CALLERS; i++) {
                int caller = i;
                pending.add(executor.submit(() -> {
                    start.await(10, TimeUnit.SECONDS);
                    return action.call(caller);
                }));
            }
            List<R> results = new ArrayList<>();
            for (Future<R> each : pending) {
                results.add(each.get(30, TimeUnit.SECONDS));
            }
            return results;
        }
    }

    private static <R> R inAnotherThread(Callable<R> action) throws Exception {
        try (var executor = Executors.newSingleThreadExecutor()) {
            return executor.submit(action).get(30, TimeUnit.SECONDS);
        }
    }
}
