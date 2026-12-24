package com.ultikits.ultitools.interfaces.impl.data.sqlite;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeout;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import javax.sql.DataSource;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.sqlite.SQLiteOpenMode;

import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.annotations.Propagation;
import com.ultikits.ultitools.annotations.Table;
import com.ultikits.ultitools.annotations.Transactional;
import com.ultikits.ultitools.aop.ReflectiveMethodInvocation;
import com.ultikits.ultitools.aop.TransactionInterceptor;
import com.ultikits.ultitools.interfaces.JdbcTransactionManager;
import com.ultikits.ultitools.manager.DataScope;
import com.ultikits.ultitools.manager.DataSourceTransactionManager;
import com.zaxxer.hikari.HikariDataSource;

class SQLiteSuspensionTest {
    @TempDir Path directory;
    private final SQLiteDataStore store = new SQLiteDataStore();
    private DataScope scope;
    private DataSource source;
    private JdbcTransactionManager manager;

    @AfterEach
    void close() {
        store.destroyAllOperators();
    }

    @BeforeEach
    void prepare() throws SQLException {
        scope = mock(DataScope.class);
        when(scope.getDataFolder()).thenReturn(directory.toFile());
        source = store.getDataSource(scope);
        manager = store.transactionManagerFor(scope);
        try (Connection connection = source.getConnection(); var statement = connection.createStatement()) {
            statement.executeUpdate("CREATE TABLE first_table (id INTEGER PRIMARY KEY)");
            statement.executeUpdate("CREATE TABLE second_table (id INTEGER)");
        }
    }

    @Test
    void lazyPoolRetriesFailedLookupAndExposesTheSamePoolForEviction() throws SQLException {
        var attempts = new AtomicInteger();
        var lazy = new SQLiteBusyDataSource.LazyPool(() -> {
            if (attempts.incrementAndGet() == 1) {
                throw new IllegalStateException("pool unavailable");
            }
            return (HikariDataSource) source;
        });
        assertEquals(0, attempts.get());
        assertThrows(IllegalStateException.class, lazy::getConnection);
        try (Connection connection = lazy.getConnection()) {
            assertThat(connection.isClosed()).isFalse();
            assertThat(lazy.isWrapperFor(HikariDataSource.class)).isTrue();
            assertSame(source, lazy.unwrap(HikariDataSource.class));
        }
        assertEquals(2, attempts.get());
    }

    // A second connection holding a read lock prevents the pool from switching to WAL.
    private void useRollbackJournal() throws SQLException {
        scope = mock(DataScope.class);
        when(scope.getDataFolder()).thenReturn(directory.resolve("rollback").toFile());
        Path path = scope.getDataFolder().toPath().resolve("data.db");
        assertThat(scope.getDataFolder().mkdir()).isTrue();
        try (Connection reader = DriverManager.getConnection("jdbc:sqlite:" + path);
             var statement = reader.createStatement()) {
            statement.executeUpdate("CREATE TABLE first_table (id INTEGER PRIMARY KEY)");
            statement.executeUpdate("CREATE TABLE second_table (id INTEGER)");
            reader.setAutoCommit(false);
            statement.executeQuery("SELECT * FROM first_table").close();
            source = store.getDataSource(scope);
            manager = store.transactionManagerFor(scope);
            reader.rollback();
        }
        try (Connection connection = source.getConnection(); var statement = connection.createStatement();
             var rows = statement.executeQuery("PRAGMA journal_mode")) {
            assertThat(rows.next()).isTrue();
            assertThat(rows.getString(1)).isEqualToIgnoringCase("delete");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"requiresNew", "notSupported"})
    void rollbackJournalPreparedReaderBlocksWrite(String mode) throws SQLException {
        useRollbackJournal();
        manager.begin();
        try {
            try (var query = manager.getConnection().prepareStatement("SELECT * FROM first_table WHERE id = ?")) {
                query.setInt(1, 42);
                assertThat(query.executeQuery().next()).isFalse();
            }
            SQLException failure = assertTimeout(Duration.ofSeconds(1),
                    () -> assertThrows(SQLException.class, () -> independentWrite(mode)));
            assertThat(failure.getMessage()).contains("SQLite", "suspended");
        } finally {
            manager.rollback();
        }
    }

    @Test
    void rollbackJournalConstantQueryAllowsWrite() throws Throwable {
        useRollbackJournal();
        manager.begin();
        try {
            try (var statement = manager.getConnection().createStatement();
                 var rows = statement.executeQuery("SELECT 1")) {
                assertThat(rows.next()).isTrue();
            }
            independentWrite("requiresNew");
            assertThat(count(manager.getConnection())).isOne();
        } finally {
            manager.rollback();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"DELETE", "MEMORY"})
    void warningNamesActiveJournalMode(String expected) throws SQLException {
        Path path = directory.resolve("fallback.db");
        SQLiteBusyDataSource database = new SQLiteBusyDataSource(path.toString());
        database.getConfig().setBusyTimeout(50);
        if ("MEMORY".equals(expected)) {
            database.getConfig().setOpenMode(SQLiteOpenMode.OPEN_MEMORY);
        }

        Logger logger = Logger.getLogger(SQLiteBusyDataSource.class.getName());
        Handler handler = mock(Handler.class);
        logger.addHandler(handler);
        try (Connection reader = DriverManager.getConnection("jdbc:sqlite:" + path);
             var statement = reader.createStatement()) {
            // The file refuses WAL with SQLITE_BUSY. An in-memory database returns MEMORY instead.
            reader.setAutoCommit(false);
            statement.executeQuery("SELECT * FROM sqlite_schema").close();
            try (Connection connection = database.getConnection(); var check = connection.createStatement();
                 var rows = check.executeQuery("PRAGMA journal_mode")) {
                assertThat(rows.next()).isTrue();
                assertThat(rows.getString(1)).isEqualToIgnoringCase(expected);
            }
            reader.rollback();
            ArgumentCaptor<LogRecord> warning = ArgumentCaptor.forClass(LogRecord.class);
            verify(handler).publish(warning.capture());
            assertThat(warning.getValue().getLevel()).isEqualTo(Level.WARNING);
            assertThat(warning.getValue().getMessage()).contains(path.toString(), "WAL", "journal mode " + expected);
        } finally {
            logger.removeHandler(handler);
        }
    }

    @Test
    void walDefaultAppliesToEveryPhysicalConnection() throws SQLException {
        try (var first = source.getConnection(); var second = source.getConnection()) {
            assertSynchronous(first, 1);
            assertSynchronous(second, 1);
        }
    }

    @Test
    void rollbackJournalKeepsFullOnEveryPhysicalConnection() throws SQLException {
        useRollbackJournal();
        try (var first = source.getConnection(); var second = source.getConnection()) {
            assertSynchronous(first, 2);
            assertSynchronous(second, 2);
        }
    }

    private static void assertSynchronous(Connection connection, int expected) throws SQLException {
        try (var statement = connection.createStatement(); var result = statement.executeQuery("PRAGMA synchronous")) {
            assertThat(result.next()).isTrue();
            assertThat(result.getInt(1)).isEqualTo(expected);
        }
    }

    @Test
    void busyWaitStartsAtOneMillisecondAndCapsAtTen() throws SQLException {
        List<Long> pauses = new ArrayList<>();
        try (var holder = source.getConnection(); var lock = holder.createStatement()) {
            var database = new SQLiteBusyDataSource(directory.resolve("data.db").toString(), false, nanos -> {
                pauses.add(TimeUnit.NANOSECONDS.toMillis(nanos));
                if (pauses.size() == 6) {
                    holder.rollback();
                }
            });
            try (var other = database.getConnection(); var writer = other.createStatement()) {
                holder.setAutoCommit(false);
                lock.executeUpdate("INSERT INTO first_table VALUES (1)");
                assertThat(writer.executeUpdate("INSERT INTO first_table VALUES (2)")).isOne();
                assertThat(pauses).containsExactly(1L, 2L, 4L, 8L, 10L, 10L);
            }
        }
    }

    @Test
    void poolEnablesWal() throws SQLException {
        try (Connection connection = source.getConnection(); var statement = connection.createStatement();
             var rows = statement.executeQuery("PRAGMA journal_mode")) {
            assertThat(rows.next()).isTrue();
            assertThat(rows.getString(1)).isEqualToIgnoringCase("wal");
        }
    }

    @Test
    void fourSuspendedReadersCanEachCommitRequiresNew() throws Exception {
        var readers = new CyclicBarrier(4);
        Callable<Void> task = () -> {
            manager.begin();
            try {
                assertEquals(0, count(manager.getConnection()));
                readers.await(5, TimeUnit.SECONDS);
                var inner = new ReflectiveMethodInvocation(this, Service.class.getMethod("requiresNew"), null,
                        List.of(new TransactionInterceptor(manager)), () -> {
                            try (var statement = manager.getConnection().createStatement()) {
                                return statement.executeUpdate("INSERT INTO second_table VALUES (1)");
                            }
                        });
                assertDoesNotThrow(inner::proceed);
                assertEquals(0, count(manager.getConnection())); // Original snapshot restored.
            } finally {
                manager.rollback();
            }
            return null;
        };
        try (var workers = Executors.newFixedThreadPool(4)) {
            var results = workers.invokeAll(Collections.nCopies(4, task), 5, TimeUnit.SECONDS);
            for (var result : results) {
                result.get();
            }
        }
        try (var connection = source.getConnection()) {
            assertEquals(4, count(connection));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"requiresNew", "notSupported"})
    void suspendedReaderAllowsIndependentCommit(String mode) throws Throwable {
        manager.begin();
        try {
            try (var statement = manager.getConnection().createStatement();
                 var rows = statement.executeQuery("SELECT count(*) FROM first_table")) {
                assertThat(rows.next()).isTrue();
            }
            independentWrite(mode);
        } finally {
            manager.rollback();
        }
        try (Connection connection = source.getConnection()) {
            assertThat(count(connection)).isOne();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"requiresNew", "notSupported"})
    void suspendedWriterRejectsIndependentWritePromptly(String mode) throws Throwable {
        manager.begin();
        try {
            try (var statement = manager.getConnection().createStatement()) {
                statement.executeUpdate("INSERT INTO first_table VALUES (1)");
            }
            SQLException failure = assertTimeout(Duration.ofSeconds(1),
                    () -> assertThrows(SQLException.class, () -> independentWrite(mode)));
            assertThat(failure.getMessage()).contains("SQLite", "suspended");
            assertThat(manager.hasActiveTransaction()).isTrue();
            try (var statement = manager.getConnection().createStatement()) {
                statement.executeUpdate("INSERT INTO first_table VALUES (2)");
            }
            manager.commit();
        } finally {
            if (manager.hasActiveTransaction()) {
                manager.rollback();
            }
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void aWriteTransactionThatHasNotWrittenYetBlocksIndependentWrites(boolean wal) throws SQLException {
        if (!wal) {
            useRollbackJournal();
        }
        ((DataSourceTransactionManager) manager).beginWrite();
        try {
            SQLException failure = assertTimeout(Duration.ofSeconds(1),
                    () -> assertThrows(SQLException.class, () -> independentWrite("requiresNew")));
            assertThat(failure.getMessage()).contains("SQLite", "suspended");
        } finally {
            manager.rollback();
        }
    }

    /** Without WAL the suspended reader would let it begin and then block its commit. */
    @Test
    void rollbackJournalSuspendedReaderRefusesAWriteTransactionAtItsStart() throws SQLException {
        useRollbackJournal();
        manager.begin();
        try {
            assertEquals(0, count(manager.getConnection()));
            Object suspended = manager.suspend();
            try {
                var writer = (DataSourceTransactionManager) manager;
                assertThatThrownBy(writer::beginWrite).rootCause().hasMessageContaining("suspended transaction");
                assertThat(manager.hasActiveTransaction()).isFalse();
            } finally {
                manager.resume(suspended);
            }
        } finally {
            manager.rollback();
        }
    }

    @Test
    void zeroRowUpdateStillHoldsTheWriterLock() throws SQLException {
        manager.begin();
        try {
            try (var statement = manager.getConnection().prepareStatement("UPDATE first_table SET id = 2")) {
                assertThat(statement.executeUpdate()).isZero();
            }
            SQLException failure = assertTimeout(Duration.ofSeconds(1),
                    () -> assertThrows(SQLException.class, () -> independentWrite("requiresNew")));
            assertThat(failure.getMessage()).contains("SQLite", "suspended");
        } finally {
            manager.rollback();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"prepared", "plain", "duplicate"})
    void unchangedRowCountCanStillMeanAWriter(String operation) throws SQLException {
        try (Connection connection = source.getConnection(); var statement = connection.createStatement()) {
            statement.executeUpdate("INSERT INTO first_table VALUES (1)");
        }
        manager.begin();
        try {
            Connection outer = manager.getConnection();
            String sql = "UPDATE first_table SET id = 2 WHERE id = 99";
            switch (operation) {
                case "prepared" -> {
                    try (var update = outer.prepareStatement(sql)) {
                        assertThat(update.execute()).isFalse();
                    }
                }
                case "plain" -> {
                    try (var update = outer.createStatement()) {
                        assertThat(update.execute(sql)).isFalse();
                    }
                }
                case "duplicate" -> {
                    try (var insert = outer.prepareStatement("INSERT INTO first_table VALUES (1)")) {
                        assertThat(assertThrows(SQLException.class, insert::executeUpdate).getErrorCode()).isEqualTo(19);
                    }
                }
                default -> throw new AssertionError("Unexpected operation: " + operation);
            }
            SQLException failure = assertTimeout(Duration.ofSeconds(1),
                    () -> assertThrows(SQLException.class, () -> independentWrite("notSupported")));
            assertThat(failure.getMessage()).contains("SQLite", "suspended");
        } finally {
            manager.rollback();
        }
    }

    @Test
    void untouchedCallerDoesNotPreventIndependentCommit() throws Throwable {
        manager.begin();
        try {
            independentWrite("requiresNew");
            assertThat(count(manager.getConnection())).isOne();
        } finally {
            manager.rollback();
        }
    }

    @Table("second_table")
    static class SecondRow extends BaseDataEntity<String> {}

    @Test
    void firstLookupOfExistingTableCanReadUnderSuspendedWriter() throws Throwable {
        when(scope.owns(SecondRow.class)).thenReturn(true);
        manager.begin();
        try {
            Connection outer = manager.getConnection();
            try (var statement = outer.createStatement()) {
                statement.executeUpdate("INSERT INTO first_table VALUES (1)");
            }
            new ReflectiveMethodInvocation(this, Service.class.getMethod("requiresNew"), null,
                    List.of(new TransactionInterceptor(manager)), () -> {
                        assertThat(store.getOperator(scope, SecondRow.class).getById("42")).isNull();
                        try (var statement = manager.getConnection().createStatement()) {
                            SQLException failure = assertThrows(SQLException.class,
                                    () -> statement.executeUpdate("CREATE TABLE IF NOT EXISTS missing (id INTEGER)"));
                            assertThat(failure.getMessage()).contains("suspended");
                        }
                        return null;
                    }).proceed();
            assertSame(outer, manager.getConnection(), "The outer writer must resume on its original connection");
        } finally {
            manager.rollback();
        }
    }

    @Test
    void existingTableCheckDoesNotMakeTheCallerAWriter() throws Throwable {
        manager.begin();
        try {
            try (var check = manager.getConnection().prepareStatement(
                    "CREATE TABLE IF NOT EXISTS first_table (id INTEGER)")) {
                check.executeUpdate();
            }
            independentWrite("notSupported");
        } finally {
            manager.rollback();
        }
        try (Connection connection = source.getConnection()) {
            assertEquals(1, count(connection), "The independent insert must survive the outer rollback");
        }
    }

    interface Service {
        @Transactional(propagation = Propagation.REQUIRES_NEW)
        void requiresNew();

        @Transactional(propagation = Propagation.NOT_SUPPORTED)
        void notSupported();
    }

    private void independentWrite(String mode) throws Throwable {
        new ReflectiveMethodInvocation(this, Service.class.getMethod(mode), null,
                List.of(new TransactionInterceptor(manager)), () -> {
                    Connection connection = manager.getConnection();
                    try (Connection borrowed = manager.hasActiveTransaction() ? null : connection) {
                        assertThat(count(connection)).isZero();
                        try (var statement = connection.prepareStatement("INSERT INTO second_table VALUES (1)")) {
                            statement.executeUpdate();
                        }
                    }
                    return null;
                }).proceed();
    }

    private int count(Connection connection) throws SQLException {
        try (var statement = connection.createStatement();
             var rows = statement.executeQuery("SELECT count(*) FROM second_table")) {
            rows.next();
            return rows.getInt(1);
        }
    }
}
