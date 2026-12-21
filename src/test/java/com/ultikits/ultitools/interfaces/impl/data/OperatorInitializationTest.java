package com.ultikits.ultitools.interfaces.impl.data;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.annotations.Table;
import com.ultikits.ultitools.exceptions.DataAccessException;
import com.ultikits.ultitools.interfaces.DataStore;
import com.ultikits.ultitools.interfaces.impl.data.mysql.MysqlDataStore;
import com.ultikits.ultitools.interfaces.impl.data.sqlite.SQLiteDataStore;
import com.ultikits.ultitools.manager.DataScope;
import com.ultikits.ultitools.manager.DataSourceTransactionManager;
import com.zaxxer.hikari.HikariDataSource;
import org.bukkit.configuration.file.FileConfiguration;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.File;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.Mockito.*;

class OperatorInitializationTest {
    @Table("lookup_test")
    static class Entity extends BaseDataEntity<String> {}

    // The table has only the inherited id. Schema inspection precedes SQLite's ID repair.
    private static void stubSchema(Statement statement, String backend) throws SQLException {
        var columns = mock(ResultSet.class);
        if (backend.equals("sqlite")) {
            var metadata = mock(ResultSetMetaData.class);
            when(metadata.getColumnCount()).thenReturn(1);
            when(metadata.getColumnName(1)).thenReturn("id");
            when(columns.getMetaData()).thenReturn(metadata);
            when(statement.executeQuery(startsWith("SELECT * FROM"))).thenReturn(columns);
        } else {
            when(columns.next()).thenReturn(true, false);
            when(columns.getString(1)).thenReturn("id");
            when(statement.executeQuery(startsWith("SHOW COLUMNS FROM"))).thenReturn(columns);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"sqlite", "mysql"})
    void closeDuringBackfillOrTableCreationRejectsLateOperator(String backend, @TempDir File folder)
            throws Exception {
        var scope = mock(DataScope.class);
        when(scope.getDataFolder()).thenReturn(folder);
        when(scope.owns(Entity.class)).thenReturn(true);
        var core = mock(UltiTools.class);
        var config = mock(FileConfiguration.class);
        when(core.getConfig()).thenReturn(config);
        when(config.getInt("mysql.maximumPoolSize")).thenReturn(2);
        var connection = mock(Connection.class);
        when(connection.getMetaData()).thenReturn(mock(DatabaseMetaData.class));
        var statement = mock(Statement.class);
        when(connection.createStatement()).thenReturn(statement);
        stubSchema(statement, backend);
        var started = new CountDownLatch(1);
        var closed = new CountDownLatch(1);
        try (var framework = mockStatic(UltiTools.class);
             var pools = mockConstruction(HikariDataSource.class);
             var worker = Executors.newSingleThreadExecutor()) {
            framework.when(UltiTools::getInstance).thenReturn(core);
            DataStore store;
            if (backend.equals("sqlite")) {
                var sqlite = new SQLiteDataStore();
                sqlite.transactionManagerFor(scope);
                assertTrue(pools.constructed().isEmpty());
                sqlite.getDataSource(scope);
                store = sqlite;
                when(statement.executeQuery(startsWith("SELECT _rowid_"))).thenAnswer(call -> {
                    started.countDown();
                    assertTrue(closed.await(5, SECONDS));
                    return mock(ResultSet.class);
                });
            } else {
                var mysql = new MysqlDataStore();
                mysql.transactionManagerFor(scope);
                store = mysql;
                when(statement.executeUpdate(anyString())).thenAnswer(call -> {
                    started.countDown();
                    assertTrue(closed.await(5, SECONDS));
                    return 0;
                });
            }
            when(pools.constructed().getFirst().getConnection()).thenReturn(connection);
            var shutdown = worker.submit(() -> {
                assertTrue(started.await(5, SECONDS));
                store.destroyAllOperators();
                closed.countDown();
                return null;
            });

            try {
                var failure = assertThrows(DataAccessException.class, () -> store.getOperator(scope, Entity.class));
                assertTrue(failure.getMessage().contains("closed"));
                assertThrows(DataAccessException.class, () -> store.getOperator(scope, Entity.class));
                if (store instanceof SQLiteDataStore sqlite) {
                    assertThrows(DataAccessException.class, () -> sqlite.getDataSource(scope));
                    assertThrows(DataAccessException.class, () -> sqlite.transactionManagerFor(scope));
                }
            } finally {
                shutdown.get(6, SECONDS);
                assertEquals(1, pools.constructed().size(), "A pool was recreated after shutdown");
                verify(pools.constructed().getFirst()).close();
            }
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"mysql", "sqlite"})
    void concurrentLookupFailsPromptlyAndFailedCreationCanRetry(String backend, @TempDir File folder)
            throws Exception {
        var scope = mock(DataScope.class);
        when(scope.getDataFolder()).thenReturn(folder);
        when(scope.owns(Entity.class)).thenReturn(true);
        var core = mock(UltiTools.class);
        var config = mock(FileConfiguration.class);
        when(core.getConfig()).thenReturn(config);
        when(config.getInt("mysql.maximumPoolSize")).thenReturn(2);
        var started = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var connection = mock(Connection.class);
        when(connection.getMetaData()).thenReturn(mock(DatabaseMetaData.class));
        var statement = mock(Statement.class);
        when(connection.createStatement()).thenReturn(statement);
        stubSchema(statement, backend);
        when(statement.executeQuery(startsWith("SELECT _rowid_"))).thenReturn(mock(ResultSet.class));

        try (var framework = mockStatic(UltiTools.class);
             var pools = mockConstruction(HikariDataSource.class);
             var workers = Executors.newFixedThreadPool(2)) {
            framework.when(UltiTools::getInstance).thenReturn(core);
            DataStore store = backend.equals("mysql") ? new MysqlDataStore() : new SQLiteDataStore();
            store.getDataSource(scope);
            var pool = pools.constructed().getFirst();
            when(pool.getConnection()).thenAnswer(invocation -> {
                started.countDown();
                assertTrue(release.await(10, SECONDS));
                throw new SQLException("offline");
            }).thenReturn(connection);

            var first = workers.submit(() -> assertThrows(DataAccessException.class,
                    () -> store.getOperator(scope, Entity.class)));
            try {
                assertTrue(started.await(5, SECONDS));
                var concurrent = workers.submit(() -> assertThrows(DataAccessException.class,
                        () -> store.getOperator(scope, Entity.class)));
                concurrent.get(2, SECONDS);
                verify(pool).getConnection();
            } finally {
                release.countDown();
            }
            assertInstanceOf(SQLException.class, first.get(5, SECONDS).getCause());

            // Hold the successful retry between table creation and transaction manager binding.
            var binding = new CountDownLatch(1);
            var resume = new CountDownLatch(1);
            var retry = workers.submit(() -> {
                // Intercept manager construction for both backends. SQLite uses a subclass
                // for suspension, so obtain its type from a separate, unopened store.
                var managerType = store instanceof SQLiteDataStore
                        ? new SQLiteDataStore().transactionManagerFor(scope).getClass()
                        : DataSourceTransactionManager.class;
                var manager = new DataSourceTransactionManager(pool);
                try (var managers = mockConstruction(managerType,
                        withSettings().defaultAnswer(delegatesTo(manager)), (mock, context) -> {
                            binding.countDown();
                            assertTrue(resume.await(10, SECONDS));
                        })) {
                    return store.getOperator(scope, Entity.class);
                }
            });
            try {
                assertTrue(binding.await(5, SECONDS));
                var concurrent = workers.submit(() -> assertThrows(DataAccessException.class,
                        () -> store.getOperator(scope, Entity.class)));
                concurrent.get(2, SECONDS);
            } finally {
                resume.countDown();
            }
            var ready = retry.get(5, SECONDS);
            var manager = store instanceof SQLiteDataStore sqlite
                    ? sqlite.transactionManagerFor(scope)
                    : ((MysqlDataStore) store).transactionManagerFor(scope);
            assertTrue(ready.transaction(manager::hasActiveTransaction));
            assertFalse(manager.hasActiveTransaction());
            assertSame(ready, store.getOperator(scope, Entity.class));
            verify(statement).executeUpdate(startsWith("CREATE TABLE"));
        }
    }
}
