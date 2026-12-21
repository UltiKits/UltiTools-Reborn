package com.ultikits.ultitools.manager;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.annotations.Column;
import com.ultikits.ultitools.annotations.Table;
import com.ultikits.ultitools.context.SimpleContainer;
import com.ultikits.ultitools.exceptions.DataAccessException;
import com.ultikits.ultitools.exceptions.ErrorCode;
import com.ultikits.ultitools.interfaces.DataStore;
import com.ultikits.ultitools.interfaces.JdbcTransactionManager;
import com.ultikits.ultitools.interfaces.TransactionManager;
import com.ultikits.ultitools.interfaces.impl.data.json.JsonStore;
import com.ultikits.ultitools.interfaces.impl.data.mysql.MysqlDataOperator;
import com.ultikits.ultitools.interfaces.impl.data.mysql.MysqlDataStore;
import com.ultikits.ultitools.interfaces.impl.data.sqlite.SQLiteDataStore;
import com.zaxxer.hikari.HikariDataSource;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

class StorageScopeLifecycleTest {
    @TempDir Path root;
    private final SQLiteDataStore sqlite = new SQLiteDataStore();

    @Table("scope_test")
    public static class Row extends BaseDataEntity<String> {
        @Column("name") public String name;
    }

    @AfterEach
    void shutdown() {
        sqlite.destroyAllOperators();
    }

    private DataScope external() {
        return DataScope.forExternal("Test", root.resolve("external").toFile(), Set.of(Row.class));
    }

    private TransactionManager wire(DataScope scope) {
        var context = new SimpleContainer();
        new PluginHostWiring(() -> sqlite, () -> null).wireAop(context, scope);
        context.refresh();
        return context.getBean(TransactionManager.class);
    }

    @Test
    void wiringUnusedHostsCreatesNoPoolsOrFiles() {
        var plugin = mock(UltiTools.class);
        when(plugin.getDataFolder()).thenReturn(root.toFile());
        try (var singleton = mockStatic(UltiTools.class);
             var pools = mockConstruction(HikariDataSource.class)) {
            singleton.when(UltiTools::getInstance).thenReturn(plugin);
            var module = new DataScope("Module", root.toFile(), Set.of());
            var external = external();
            assertThat(wire(module)).isSameAs(sqlite.transactionManagerFor(module));
            assertThat(wire(external)).isSameAs(sqlite.transactionManagerFor(external));
            assertThat(pools.constructed()).isEmpty();
            assertThat(root).isEmptyDirectory();
        }
    }

    @Test
    void concurrentFirstTransactionAndOperatorShareOnePool() throws Exception {
        var scope = external();
        var manager = wire(scope);
        var barrier = new CyclicBarrier(2);
        try (var workers = Executors.newFixedThreadPool(2)) {
            var transaction = workers.submit(() -> {
                barrier.await(5, TimeUnit.SECONDS);
                manager.begin();
                try {
                    return sqlite.getDataSource(scope);
                } finally {
                    manager.rollback();
                }
            });
            var operator = workers.submit(() -> {
                barrier.await(5, TimeUnit.SECONDS);
                sqlite.getOperator(scope, Row.class);
                return sqlite.getDataSource(scope);
            });
            var pool = (HikariDataSource) transaction.get(10, TimeUnit.SECONDS);
            assertThat(operator.get(10, TimeUnit.SECONDS)).isSameAs(pool);
            assertThat(pool.getMinimumIdle()).isOne();
            assertThat(pool.getMaximumPoolSize()).isEqualTo(10);
            assertThat(root.resolve("external/data.db")).isRegularFile();
            manager.begin();
            try {
                sqlite.getOperator(scope, Row.class).insert(new Row());
            } finally {
                manager.rollback();
            }
            assertThat(sqlite.getOperator(scope, Row.class).getAll()).isEmpty();
            sqlite.destroyAllOperators();
            assertThat(pool.isClosed()).isTrue();
        }
    }

    @Test
    void shutdownBeforeFirstTransactionDoesNotReopenTheStore() {
        var manager = wire(external());
        sqlite.destroyAllOperators();
        assertThatThrownBy(manager::begin).isInstanceOf(DataAccessException.class);
        assertThat(root.resolve("external")).doesNotExist();
    }

    @Test
    void shutdownClosesAPoolUnderConstruction() throws Exception {
        var scope = external();
        wire(scope);
        var constructing = new CountDownLatch(1);
        var stopping = new CountDownLatch(1);
        try (var workers = Executors.newFixedThreadPool(2)) {
            var opening = workers.submit(() -> {
                try (var pools = mockConstruction(HikariDataSource.class, (pool, context) -> {
                    constructing.countDown();
                    assertThat(stopping.await(5, TimeUnit.SECONDS)).isTrue();
                })) {
                    var pool = (HikariDataSource) sqlite.getDataSource(scope);
                    assertThat(pools.constructed()).containsExactly(pool);
                    return pool;
                }
            });
            assertThat(constructing.await(5, TimeUnit.SECONDS)).isTrue();
            var close = workers.submit(() -> {
                stopping.countDown();
                sqlite.destroyAllOperators();
            });
            var pool = opening.get(10, TimeUnit.SECONDS);
            close.get(10, TimeUnit.SECONDS);
            verify(pool).close();
            assertThatThrownBy(() -> sqlite.getDataSource(scope)).isInstanceOf(DataAccessException.class);
        }
    }

    @Test
    void replacementModuleResolvesItsOwnPathEvenWithAnEqualScope() throws Exception {
        var plugin = mock(UltiTools.class);
        when(plugin.getDataFolder()).thenReturn(root.toFile());
        try (var singleton = mockStatic(UltiTools.class)) {
            singleton.when(UltiTools::getInstance).thenReturn(plugin);
            var first = new DataScope("Module", root.toFile(), Set.of(Row.class));
            var replacement = new DataScope("Module", root.toFile(), Set.of(Row.class));
            assertThat(replacement).isEqualTo(first);
            var original = wire(first);
            assertThat(root.resolve("sqliteDB")).doesNotExist();
            var target = Files.createDirectory(root.resolve("moved"));
            Files.createSymbolicLink(root.resolve("sqliteDB"), target);
            var current = wire(replacement);
            assertThat(current).isNotSameAs(original);
            assertThat(sqlite.transactionManagerFor(replacement)).isSameAs(current);
            current.begin();
            current.commit();
            assertThat(target.resolve("Module.db")).isRegularFile();
            var next = new DataScope("Module", root.toFile(), Set.of());
            assertThat(wire(next)).isSameAs(current);
            assertThat(sqlite.getDataSource(next)).isSameAs(sqlite.getDataSource(replacement));
            assertThatThrownBy(() -> sqlite.getOperator(next, Row.class)).isInstanceOf(DataAccessException.class);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"transaction", "operator", "connection", "source"})
    void failedPoolCreationIsTypedAndRetryable(String entry) throws Throwable {
        var scope = external();
        var manager = wire(scope);
        var obstacle = Files.createDirectories(root.resolve("external/data.db"));
        ThrowingCallable access = switch (entry) {
            case "transaction" -> manager::begin;
            case "operator" -> () -> sqlite.getOperator(scope, Row.class);
            case "connection" -> () -> ((JdbcTransactionManager) manager).getConnection().close();
            default -> () -> sqlite.getDataSource(scope);
        };
        assertThatThrownBy(access).isInstanceOfSatisfying(DataAccessException.class, failure -> {
            assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.CONNECTION_FAILED);
            assertThat(failure.getCause()).isInstanceOf(com.zaxxer.hikari.pool.HikariPool.PoolInitializationException.class);
        });
        Files.move(obstacle, root.resolve("obstacle"));
        access.call();
        if (manager.hasActiveTransaction()) {
            manager.rollback();
        }
        assertThat(obstacle).isRegularFile();
    }

    @ParameterizedTest
    @ValueSource(strings = {"FULL", "full", "OFF", "invalid"})
    void fullAndUnknownSettingsKeepTheStrongerSyncOnEveryConnection(String level) throws Exception {
        var settings = YamlConfiguration.loadConfiguration(new File("src/main/resources/config.yml"));
        assertThat(settings.getString("sqlite.synchronous")).isEqualTo("NORMAL");
        settings.set("sqlite.synchronous", level);
        var plugin = mock(UltiTools.class);
        when(plugin.getConfig()).thenReturn(settings);
        try (var singleton = mockStatic(UltiTools.class)) {
            singleton.when(UltiTools::getInstance).thenReturn(plugin);
            var configured = new SQLiteDataStore();
            settings.set("sqlite.synchronous", "NORMAL"); // Reload does not rebuild a store.
            var logger = Logger.getLogger(SQLiteDataStore.class.getName());
            var handler = mock(Handler.class);
            logger.addHandler(handler);
            try {
                var pool = configured.getDataSource(external());
                try (var first = pool.getConnection(); var second = pool.getConnection()) {
                    for (var connection : java.util.List.of(first, second)) {
                        try (var statement = connection.createStatement();
                             var rows = statement.executeQuery("PRAGMA synchronous")) {
                            assertThat(rows.next()).isTrue();
                            assertThat(rows.getInt(1)).isEqualTo(2);
                        }
                    }
                }
                assertThat(configured.getDataSource(external())).isSameAs(pool);
                if ("FULL".equalsIgnoreCase(level)) {
                    verify(handler, never()).publish(any());
                } else {
                    var warning = ArgumentCaptor.forClass(LogRecord.class);
                    verify(handler).publish(warning.capture());
                    assertThat(warning.getValue().getLevel()).isEqualTo(Level.WARNING);
                    assertThat(warning.getValue().getMessage()).contains("sqlite.synchronous", level,
                            "NORMAL", "FULL", "using FULL", "data.db");
                }
            } finally {
                logger.removeHandler(handler);
                configured.destroyAllOperators();
            }
        }
    }

    @Test
    // checkLookups asserts operator identity, folder lookups and ownership checks for SQLite.
    @SuppressWarnings("PMD.JUnitTestsShouldIncludeAssert")
    void sqliteSkipsFolderResolutionOnHits() {
        checkLookups(sqlite);
    }

    @Test
    // checkLookups makes the same assertions while the JSON registry is isolated.
    @SuppressWarnings("PMD.JUnitTestsShouldIncludeAssert")
    void jsonSkipsFolderResolutionOnHits() {
        try (var registry = mockStatic(DataStoreManager.class)) {
            checkLookups(new JsonStore(root.toString()));
        }
    }

    @Test
    // checkLookups asserts cache hits and ownership even with pool construction mocked.
    @SuppressWarnings("PMD.JUnitTestsShouldIncludeAssert")
    void mysqlSkipsFolderResolutionOnHits() {
        var plugin = mock(UltiTools.class);
        when(plugin.getConfig()).thenReturn(YamlConfiguration.loadConfiguration(new File("src/main/resources/config.yml")));
        try (var singleton = mockStatic(UltiTools.class);
             var pools = mockConstruction(HikariDataSource.class);
             var operators = mockConstruction(MysqlDataOperator.class)) {
            singleton.when(UltiTools::getInstance).thenReturn(plugin);
            checkLookups(new MysqlDataStore());
        }
    }

    private void checkLookups(DataStore store) {
        var scope = spy(external());
        var operator = store.getOperator(scope, Row.class);
        verify(scope, atLeastOnce()).getDataFolder();
        clearInvocations(scope);
        for (int i = 0; i < 100; ++i) {
            assertThat(store.getOperator(scope, Row.class)).isSameAs(operator);
        }
        verify(scope, never()).getDataFolder();
        verify(scope, times(100)).owns(Row.class);
    }
}
