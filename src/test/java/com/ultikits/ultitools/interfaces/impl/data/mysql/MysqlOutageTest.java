package com.ultikits.ultitools.interfaces.impl.data.mysql;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.interfaces.impl.data.DeclaredIndexTest;
import com.ultikits.ultitools.interfaces.impl.data.RelationalTestEngines;
import com.zaxxer.hikari.HikariDataSource;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import javax.sql.DataSource;
import java.io.File;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.SQLTransientConnectionException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

class MysqlOutageTest {
    private final YamlConfiguration settings = YamlConfiguration.loadConfiguration(
            new File("src/main/resources/config.yml"));

    @Test
    void driverTimeoutsApplyToFreshAndUpgradedConfigs() {
        assertThat(settings.getInt("mysql.connectTimeout")).isEqualTo(3000);
        assertThat(settings.getInt("mysql.socketTimeout")).isEqualTo(30000);
        for (Object missingOrInvalid : new Object[]{null, "bad"}) {
            settings.set("mysql.socketTimeout", missingOrInvalid);
            settings.set("mysql.connectTimeout", missingOrInvalid);
            var properties = MysqlDataStore.buildConfig(new MysqlConfig(settings)).getDataSourceProperties();
            assertThat(properties.getProperty("socketTimeout")).isEqualTo("30000");
            assertThat(properties.getProperty("connectTimeout")).isEqualTo("3000");
            assertThat(settings.get("mysql.socketTimeout")).isEqualTo(missingOrInvalid);
        }
    }

    @Test
    void configuredDriverTimeoutsAreIndependentOfPoolAcquisition() {
        settings.set("mysql.connectionTimeout", 4500);
        settings.set("mysql.socketTimeout", 0);
        settings.set("mysql.connectTimeout", 1700);
        var config = MysqlDataStore.buildConfig(new MysqlConfig(settings));
        assertThat(config.getDataSourceProperties().getProperty("socketTimeout")).isEqualTo("0");
        assertThat(config.getDataSourceProperties().getProperty("connectTimeout")).isEqualTo("1700");
        assertThat(config.getConnectionTimeout()).isEqualTo(4500);
        assertThat(settings.getInt("mysql.socketTimeout")).isZero();
    }

    @Nested
    @EnabledIfSystemProperty(named = RelationalTestEngines.MYSQL_URL_PROPERTY, matches = ".+")
    class RealMysql {
        @Test
        @SuppressWarnings("PMD.JUnitTestsShouldIncludeAssert") // verifyLateCompletion asserts warnings and DDL count.
        void indexCompletedAfterTimeoutIsNotRebuilt() throws SQLException {
            try (var pool = RelationalTestEngines.realMysql()) {
                RelationalTestEngines.dropTableIfExists(pool, "homes");
                DeclaredIndexTest.verifyLateCompletion(pool);
            }
        }

        @Test
        @SuppressWarnings("PMD.JUnitTestsShouldIncludeAssert") // verifyMysqlLimits asserts warnings and index columns.
        void invalidIndexTypesAndOversizedKeysWarnWithoutBlockingStartup() throws SQLException {
            try (var pool = RelationalTestEngines.realMysql()) {
                RelationalTestEngines.dropTableIfExists(pool, "wide_indexes");
                DeclaredIndexTest.verifyMysqlLimits(pool);
            }
        }

        @Test
        void realMysqlStalledReadTimesOutAndPoolRecovers() throws SQLException {
            settings.set("mysql.socketTimeout", 300);
            var config = MysqlDataStore.buildConfig(new MysqlConfig(settings));
            try (var fixture = RelationalTestEngines.realMysql()) {
                config.setJdbcUrl(fixture.getJdbcUrl());
                config.setUsername(fixture.getUsername());
                config.setPassword(fixture.getPassword());
            }
            config.setMaximumPoolSize(1);
            try (var pool = new HikariDataSource(config)) {
                try (var connection = pool.getConnection(); var statement = connection.createStatement()) {
                    assertThatThrownBy(() -> statement.executeQuery("SELECT SLEEP(2)"))
                            .isInstanceOf(SQLException.class).hasRootCauseInstanceOf(java.net.SocketTimeoutException.class);
                }
                try (var connection = pool.getConnection(); var statement = connection.createStatement();
                     var rows = statement.executeQuery("SELECT 1")) {
                    assertThat(rows.next()).isTrue();
                    assertThat(rows.getInt(1)).isOne();
                    assertThat(connection.getNetworkTimeout()).isEqualTo(300);
                }
            }
        }
    }

    @Test
    void shorterDefaultRespectsExistingTimeouts() {
        assertThat(timeout(settings)).isEqualTo(3000);
        settings.set("mysql.connectionTimeout", null);
        assertThat(timeout(settings)).isEqualTo(3000);
        settings.set("mysql.connectionTimeout", 30000);
        assertThat(timeout(settings)).isEqualTo(30000);
    }

    private long timeout(YamlConfiguration config) {
        return MysqlDataStore.buildConfig(new MysqlConfig(config)).getConnectionTimeout();
    }

    @Test
    void repeatedDisconnectsStopFurtherPoolWaits() throws SQLException {
        UltiTools plugin = mock(UltiTools.class);
        when(plugin.getConfig()).thenReturn(settings);
        try (var singleton = mockStatic(UltiTools.class);
             var pools = mockConstruction(HikariDataSource.class)) {
            singleton.when(UltiTools::getInstance).thenReturn(plugin);
            var store = new MysqlDataStore();
            var pool = pools.constructed().getFirst();
            var healthy = mock(Connection.class);
            var offline = new SQLTransientConnectionException("offline", "08001");
            when(pool.getConnection()).thenReturn(healthy).thenThrow(offline);
            var source = store.getDataSource(null);
            assertThat(source.getConnection()).isSameAs(healthy);
            assertThatThrownBy(source::getConnection).isSameAs(offline);
            assertThatThrownBy(source::getConnection).isSameAs(offline);
            assertThatThrownBy(source::getConnection).isInstanceOf(SQLTransientConnectionException.class);
            verify(pool, times(3)).getConnection();
        }
    }

    @Test
    void onlyOneCallerProbesAndFailedProbeRestartsCooldown() throws Exception {
        var pool = mock(HikariDataSource.class);
        var now = new AtomicLong();
        var source = new MysqlAcquisitionGuard(pool, 100, now::get);
        var offline = new SQLException("offline", "08S01");
        var healthy = mock(Connection.class);
        var probing = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        when(pool.getConnection()).thenThrow(offline).thenThrow(offline).thenAnswer(invocation -> {
            probing.countDown();
            assertThat(release.await(5, TimeUnit.SECONDS)).isTrue();
            throw offline;
        }).thenReturn(healthy);

        assertThatThrownBy(source::getConnection).isSameAs(offline);
        assertThatThrownBy(source::getConnection).isSameAs(offline);
        now.set(TimeUnit.MILLISECONDS.toNanos(100));
        try (var executor = Executors.newSingleThreadExecutor()) {
            var probe = executor.submit(() -> assertThatThrownBy(source::getConnection).isSameAs(offline));
            try {
                assertThat(probing.await(5, TimeUnit.SECONDS)).isTrue();
                assertThatThrownBy(source::getConnection).isInstanceOf(SQLTransientConnectionException.class);
            } finally {
                release.countDown();
            }
            probe.get(5, TimeUnit.SECONDS);
        }
        now.addAndGet(TimeUnit.MILLISECONDS.toNanos(99));
        assertThatThrownBy(source::getConnection).isInstanceOf(SQLTransientConnectionException.class);
        verify(pool, times(3)).getConnection();
        now.addAndGet(TimeUnit.MILLISECONDS.toNanos(1));
        assertThat(source.getConnection()).isSameAs(healthy);
        assertThat(source.getConnection()).isSameAs(healthy);
    }

    @Test
    void sqlErrorsAndSuccessfulAcquisitionsBreakTheFailureSequence() throws SQLException {
        var pool = mock(HikariDataSource.class);
        var source = new MysqlAcquisitionGuard(pool, 5000, System::nanoTime);
        var offline = new SQLTransientConnectionException("offline");
        var invalid = new SQLTransientConnectionException("validation SQL", "42000");
        var healthy = mock(Connection.class);
        when(pool.getConnection()).thenThrow(offline).thenThrow(invalid).thenThrow(invalid)
                .thenThrow(offline).thenReturn(healthy).thenThrow(offline).thenReturn(healthy);
        assertThatThrownBy(source::getConnection).isSameAs(offline);
        assertThatThrownBy(source::getConnection).isSameAs(invalid);
        assertThatThrownBy(source::getConnection).isSameAs(invalid);
        assertThatThrownBy(source::getConnection).isSameAs(offline);
        assertThat(source.getConnection()).isSameAs(healthy);
        assertThatThrownBy(source::getConnection).isSameAs(offline);
        assertThat(source.getConnection()).isSameAs(healthy);
    }

    @Test
    void staleConnectionValidationUsesTheAcquisitionBudget() throws Exception {
        settings.set("mysql.connectionTimeout", 1000);
        var config = MysqlDataStore.buildConfig(new MysqlConfig(settings));
        var driver = mock(DataSource.class);
        var stale = mock(Connection.class);
        var statement = mock(Statement.class);
        when(driver.getConnection(anyString(), anyString())).thenReturn(stale).thenThrow(new SQLException("offline", "08001"));
        when(stale.createStatement()).thenReturn(statement);
        var networkTimeout = new AtomicLong();
        doAnswer(call -> {
            networkTimeout.set(call.getArgument(1, Integer.class));
            return null;
        }).when(stale).setNetworkTimeout(any(), anyInt());
        config.setJdbcUrl(null);
        config.setDataSource(driver);
        config.setMaximumPoolSize(1);
        try (var pool = new HikariDataSource(config)) {
            var observed = new AtomicLong();
            when(statement.execute(anyString())).thenAnswer(call -> {
                observed.set(networkTimeout.get());
                Thread.sleep(observed.get());
                throw new SQLException("validation timed out", "08S01");
            });
            // Hikari skips validation for connections used within the last 500 ms.
            Thread.sleep(600);
            assertThatThrownBy(pool::getConnection).isInstanceOf(SQLException.class);
            assertThat(observed.get()).isBetween(250L, config.getConnectionTimeout());
        }
    }

    @Test
    void interruptedProbeKeepsOtherCallersOutUntilTheNextWindow() throws Exception {
        var pool = mock(HikariDataSource.class);
        var now = new AtomicLong();
        var source = new MysqlAcquisitionGuard(pool, 100, now::get);
        var offline = new SQLException("offline", "08S01");
        var probing = new CountDownLatch(1);
        var healthy = mock(Connection.class);
        when(pool.getConnection()).thenThrow(offline).thenThrow(offline).thenAnswer(call -> {
            probing.countDown();
            try {
                Thread.sleep(5000);
                throw new AssertionError("Probe was not interrupted");
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new SQLException("Interrupted during connection acquisition", e);
            }
        }).thenReturn(healthy);

        assertThatThrownBy(source::getConnection).isSameAs(offline);
        assertThatThrownBy(source::getConnection).isSameAs(offline);
        now.addAndGet(TimeUnit.MILLISECONDS.toNanos(100));
        try (var executor = Executors.newSingleThreadExecutor()) {
            var probe = executor.submit(() -> source.getConnection());
            assertThat(probing.await(5, TimeUnit.SECONDS)).isTrue();
            executor.shutdownNow();
            assertThatThrownBy(() -> probe.get(5, TimeUnit.SECONDS))
                    .hasRootCauseInstanceOf(InterruptedException.class);
        }
        assertThatThrownBy(source::getConnection).isInstanceOf(SQLTransientConnectionException.class);
        verify(pool, times(3)).getConnection();
        now.addAndGet(TimeUnit.MILLISECONDS.toNanos(100));
        assertThat(source.getConnection()).isSameAs(healthy);
    }

    @Test
    void busyPoolAcceptsRequestsAsSoonAsAConnectionReturns() throws SQLException {
        settings.set("mysql.connectionTimeout", 250);
        var config = MysqlDataStore.buildConfig(new MysqlConfig(settings));
        var driver = mock(DataSource.class);
        var connection = mock(Connection.class);
        when(connection.createStatement()).thenReturn(mock(Statement.class));
        when(driver.getConnection(anyString(), anyString())).thenReturn(connection);
        config.setJdbcUrl(null);
        config.setDataSource(driver);
        config.setMaximumPoolSize(1);
        try (var pool = new HikariDataSource(config)) {
            var source = new MysqlAcquisitionGuard(pool, 5000, System::nanoTime);
            try (var held = source.getConnection()) {
                for (int i = 0; i < 2; i++) {
                    assertThatThrownBy(source::getConnection)
                            .isInstanceOf(SQLTransientConnectionException.class)
                            .hasNoCause();
                }
            }
            assertThat(pool.getHikariPoolMXBean().getIdleConnections()).isOne();
            try (var available = source.getConnection()) {
                assertThat(available.isClosed()).isFalse();
            }
        }
    }
}
