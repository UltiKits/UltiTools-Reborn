package com.ultikits.ultitools.interfaces.impl.data.sqlite;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeout;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.util.List;

import javax.sql.DataSource;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.ultikits.ultitools.annotations.Propagation;
import com.ultikits.ultitools.annotations.Transactional;
import com.ultikits.ultitools.aop.ReflectiveMethodInvocation;
import com.ultikits.ultitools.aop.TransactionInterceptor;
import com.ultikits.ultitools.interfaces.JdbcTransactionManager;
import com.ultikits.ultitools.manager.DataScope;

class SQLiteSuspensionTest {
    @TempDir Path directory;
    private final SQLiteDataStore store = new SQLiteDataStore();
    private DataSource source;
    private JdbcTransactionManager manager;

    @AfterEach
    void close() {
        store.destroyAllOperators();
    }

    @BeforeEach
    void prepare() throws SQLException {
        DataScope scope = mock(DataScope.class);
        when(scope.getDataFolder()).thenReturn(directory.toFile());
        source = store.getDataSource(scope);
        manager = store.transactionManagerFor(scope);
        try (Connection connection = source.getConnection(); var statement = connection.createStatement()) {
            statement.executeUpdate("CREATE TABLE first_table (id INTEGER)");
            statement.executeUpdate("CREATE TABLE second_table (id INTEGER)");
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
