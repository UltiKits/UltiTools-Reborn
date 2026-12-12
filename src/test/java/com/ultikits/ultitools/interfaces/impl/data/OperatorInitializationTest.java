package com.ultikits.ultitools.interfaces.impl.data;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.annotations.Table;
import com.ultikits.ultitools.exceptions.DataAccessException;
import com.ultikits.ultitools.interfaces.DataStore;
import com.ultikits.ultitools.interfaces.impl.data.mysql.MysqlDataStore;
import com.ultikits.ultitools.interfaces.impl.data.sqlite.SQLiteDataStore;
import com.ultikits.ultitools.manager.DataScope;
import com.zaxxer.hikari.HikariDataSource;
import org.bukkit.configuration.file.FileConfiguration;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.File;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class OperatorInitializationTest {
    @Table("lookup_test")
    static class Entity extends BaseDataEntity<String> {}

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
        var statement = mock(Statement.class);
        when(connection.createStatement()).thenReturn(statement);
        when(statement.executeQuery(anyString())).thenReturn(mock(ResultSet.class));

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
            var ready = store.getOperator(scope, Entity.class);
            assertSame(ready, store.getOperator(scope, Entity.class));
            verify(statement).executeUpdate(startsWith("CREATE TABLE"));
        }
    }
}
