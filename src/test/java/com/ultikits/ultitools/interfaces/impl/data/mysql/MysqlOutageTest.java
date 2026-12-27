package com.ultikits.ultitools.interfaces.impl.data.mysql;

import com.ultikits.testfixtures.commitunknown.DepositService;
import com.ultikits.testfixtures.commitunknown.DepositService.Account;
import com.ultikits.testfixtures.commitunknown.DepositService.Payment;
import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.exceptions.CommitOutcomeUnknownException;
import com.ultikits.ultitools.exceptions.DataAccessException;
import com.ultikits.ultitools.interfaces.impl.data.DeclaredIndexTest;
import com.ultikits.ultitools.interfaces.impl.data.RelationalTestEngines;
import com.ultikits.ultitools.manager.DataSourceTransactionManager;
import com.zaxxer.hikari.HikariDataSource;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import javax.sql.DataSource;
import java.io.File;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.SQLTransientConnectionException;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;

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
        /** A packet ends with its statement, so this does not match {@code SET autocommit=0}. */
        private static final Predicate<String> IS_COMMIT = sent -> sent.endsWith("commit");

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

        /** A lost answer to COMMIT: the server stored the payment, and repeating it must not pay twice (#1847). */
        @Test
        void aConnectionLostAfterTheCommitIsUnknownAndRepeatingPaysOnce() throws Exception {
            assertPaidOnceWhenTheCommitIsCut(true);
        }

        /** The same exception although the server never received COMMIT and rolled back (#1847). */
        @Test
        void aConnectionLostBeforeTheCommitIsUnknownAndRepeatingPaysOnce() throws Exception {
            assertPaidOnceWhenTheCommitIsCut(false);
        }

        private void assertPaidOnceWhenTheCommitIsCut(boolean reachesServer) throws Exception {
            try (var direct = RelationalTestEngines.realMysql()) {
                dropPaymentTables(direct);
                try (var relay = new CuttingRelay(direct.getJdbcUrl()); var pool = poolThrough(relay, direct)) {
                    var manager = new DataSourceTransactionManager(pool);
                    var accounts = new MysqlDataOperator<>(pool, Account.class);
                    accounts.setTransactionManager(manager);
                    var payments = new MysqlDataOperator<>(pool, Payment.class);
                    payments.setTransactionManager(manager);
                    accounts.insert(new Account("alex", 100));

                    relay.cutAt(IS_COMMIT, reachesServer);
                    assertThatThrownBy(() -> payments.transaction(() -> payments.insert(new Payment("lost"))))
                            .isExactlyInstanceOf(CommitOutcomeUnknownException.class)
                            .hasCauseInstanceOf(SQLException.class);
                    assertThat(relay.cuts()).isOne();
                    assertThat(rowsWithId(direct, "lost")).isEqualTo(reachesServer ? 1 : 0);

                    relay.cutAt(IS_COMMIT, reachesServer);
                    boolean repeated = new DepositService(accounts, payments).deposit("payment-1", "alex", 50);
                    assertThat(relay.cuts()).isEqualTo(2);
                    assertThat(repeated).isTrue();
                    assertThat(accounts.getById("alex").getCash()).isEqualTo(150);
                    assertThat(rowsWithId(direct, "payment-1")).isOne();
                } finally {
                    dropPaymentTables(direct);
                }
            }
        }

        /** The documented limit: a write outside a transaction can be stored and still throw the ordinary type. */
        @Test
        void aSingleWriteThatLosesItsAnswerIsStoredWithoutTheUnknownType() throws Exception {
            try (var direct = RelationalTestEngines.realMysql()) {
                dropPaymentTables(direct);
                try (var relay = new CuttingRelay(direct.getJdbcUrl()); var pool = poolThrough(relay, direct)) {
                    var payments = new MysqlDataOperator<>(pool, Payment.class);
                    payments.setTransactionManager(new DataSourceTransactionManager(pool));

                    relay.cutAt(sent -> sent.contains("insert into"), true);
                    assertThatThrownBy(() -> payments.insert(new Payment("single")))
                            .isExactlyInstanceOf(DataAccessException.class);
                    assertThat(relay.cuts()).isOne();
                    assertThat(rowsWithId(direct, "single")).isOne();
                } finally {
                    dropPaymentTables(direct);
                }
            }
        }

        private HikariDataSource poolThrough(CuttingRelay relay, HikariDataSource direct) {
            var config = MysqlDataStore.buildConfig(new MysqlConfig(settings));
            config.setJdbcUrl(relay.jdbcUrl());
            config.setUsername(direct.getUsername());
            config.setPassword(direct.getPassword());
            config.setMaximumPoolSize(2);
            return new HikariDataSource(config);
        }

        private void dropPaymentTables(HikariDataSource direct) throws SQLException {
            RelationalTestEngines.dropTableIfExists(direct, "cou_account");
            RelationalTestEngines.dropTableIfExists(direct, "cou_payment");
        }

        private int rowsWithId(HikariDataSource direct, String id) throws SQLException {
            try (var connection = direct.getConnection();
                 var statement = connection.prepareStatement("SELECT COUNT(*) FROM cou_payment WHERE id = ?")) {
                statement.setString(1, id);
                try (var rows = statement.executeQuery()) {
                    rows.next();
                    return rows.getInt(1);
                }
            }
        }
    }

    /**
     * Relays a plain-text MySQL connection and can break it once at a chosen statement: before the
     * server receives it, or after the server answered and before the driver receives the answer.
     */
    private static final class CuttingRelay implements AutoCloseable {
        // nosemgrep: java.lang.security.audit.crypto.unencrypted-socket.unencrypted-socket -- loopback test relay that must read the statements.
        private final ServerSocket listener = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
        private final Set<Socket> sockets = ConcurrentHashMap.newKeySet();
        private final AtomicReference<Cut> next = new AtomicReference<>();
        private final AtomicInteger cuts = new AtomicInteger();
        private final String url;
        private final URI server;
        private final Thread acceptor;

        private record Cut(Predicate<String> statement, boolean reachesServer) {}

        CuttingRelay(String jdbcUrl) throws IOException {
            server = URI.create(jdbcUrl.substring("jdbc:".length()));
            url = jdbcUrl.replace(server.getRawAuthority(), "127.0.0.1:" + listener.getLocalPort());
            acceptor = Thread.ofVirtual().start(this::accept);
        }

        String jdbcUrl() {
            return url;
        }

        void cutAt(Predicate<String> statement, boolean reachesServer) {
            next.set(new Cut(statement, reachesServer));
        }

        int cuts() {
            return cuts.get();
        }

        private void accept() {
            try {
                while (true) {
                    Socket driver = listener.accept();
                    sockets.add(driver);
                    // nosemgrep: java.lang.security.audit.crypto.unencrypted-socket.unencrypted-socket -- the local test database; the relay must read the statements.
                    Socket database = new Socket(server.getHost(), server.getPort() < 0 ? 3306 : server.getPort());
                    sockets.add(database);
                    var dropAnswer = new AtomicBoolean();
                    Thread.ofVirtual().start(() -> relay(driver, database, dropAnswer, true));
                    Thread.ofVirtual().start(() -> relay(database, driver, dropAnswer, false));
                }
            } catch (IOException closed) {
                // The test closed the relay.
            }
        }

        private void relay(Socket from, Socket to, AtomicBoolean dropAnswer, boolean statements) {
            byte[] buffer = new byte[64 * 1024];
            try (from; to) {
                for (int read = from.getInputStream().read(buffer); read >= 0; read = from.getInputStream().read(buffer)) {
                    if (statements) {
                        Cut cut = next.get();
                        String sent = new String(buffer, 0, read, StandardCharsets.ISO_8859_1).toLowerCase(Locale.ROOT);
                        if (cut != null && cut.statement().test(sent) && next.compareAndSet(cut, null)) {
                            cuts.incrementAndGet();
                            if (!cut.reachesServer()) {
                                return;
                            }
                            dropAnswer.set(true);
                        }
                    } else if (dropAnswer.get()) {
                        return;
                    }
                    to.getOutputStream().write(buffer, 0, read);
                    to.getOutputStream().flush();
                }
            } catch (IOException closed) {
                // One side closed the connection.
            }
        }

        @Override
        public void close() throws IOException, InterruptedException {
            listener.close();
            acceptor.join(); // It can still accept one more connection after the listener is closed.
            for (Socket socket : sockets) {
                socket.close();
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
