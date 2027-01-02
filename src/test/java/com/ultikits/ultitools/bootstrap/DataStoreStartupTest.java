package com.ultikits.ultitools.bootstrap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.Driver;
import java.sql.DriverManager;
import java.sql.DriverPropertyInfo;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Consumer;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.stream.Collectors;

import org.bukkit.Bukkit;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.api.UltiToolsAPI;
import com.ultikits.ultitools.manager.PluginManager;
import com.ultikits.ultitools.utils.MockBukkitHelper;
import com.ultikits.ultitools.utils.ModuleContentLedgers;
import com.ultikits.ultitools.utils.PanelReceiverStateExtension;
import com.ultikits.ultitools.utils.TestHelper;

/** The production startup when the store named by {@code datasource.type} can or cannot be used (#2002). */
@ExtendWith({MockBukkitHelper.ServerStateExtension.class, PanelReceiverStateExtension.class,
        TestHelper.UltiToolsStateExtension.class})
class DataStoreStartupTest {
    private static final String EFFECT = "The server keeps running, but the modules and plugins that depend on UltiTools"
            + " are not active. The protection they provide, such as login protection, is not in effect."
            + " Errors they report next about missing com.ultikits.ultitools classes have the same cause.";
    private static final String FIX = "Fix config.yml or the database, then restart the server. datasource.type must be"
            + " exactly json, sqlite or mysql. To start on the json store instead, set datasource.allow-json-fallback"
            + " to true: json does not contain the data of the configured store, and what is written to it is not merged"
            + " back later.";
    private static final String MYSQL_FAILED =
            "MySQL connection failed, the data source is unavailable (see the connection error above)";

    @TempDir
    Path root;
    private final List<LogRecord> log = new CopyOnWriteArrayList<>();
    private Set<Thread> housekeepersBefore;

    @BeforeEach
    void cleanState() {
        MockBukkitHelper.ensureCleanState();
        housekeepersBefore = housekeepers();
    }

    @AfterEach
    void releaseServer() {
        MockBukkitHelper.safeUnmock();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "mysql    | mysql.enable is false, so the MySQL data source was never initialized",
            "MySQL    | no registered data store provides that type",
            "postgres | no registered data store provides that type"})
    @SuppressWarnings("PMD.JUnitTestsShouldIncludeAssert") // assertRefused makes the assertions in the callback
    void unusableStoreStopsStartup(String type, String reason) throws Exception {
        boot("datasource:\n  type: " + type + "\n", framework -> assertRefused(framework, type, reason));
    }

    @Test
    void refusedPasswordStopsStartupAfterThreeAttempts() throws Exception {
        try (var server = new FakeMysql(Reply.DENY)) {
            boot(mysql(server.port(), ""), framework -> assertRefused(framework, "mysql", MYSQL_FAILED));
            assertThat(server.connections()).isEqualTo(3);
        }
        assertThat(messages(Level.SEVERE)).filteredOn(line -> line.contains("Access denied")).hasSize(3);
    }

    /** Each attempt meets a server that accepts the connection and stops answering at a later point. */
    @Test
    void stalledServerIsGivenUpInBoundedTime() throws Exception {
        try (var server = new FakeMysql(Reply.NOTHING, Reply.GREETING, Reply.LOGIN)) {
            long start = System.nanoTime();
            boot(mysql(server.port(), ""), framework -> {
                assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(17));
                assertRefused(framework, "mysql", MYSQL_FAILED);
            });
            assertThat(server.connections()).isEqualTo(3);
        }
        assertNoPoolThreads();
    }

    @Test
    void mysqlThatRecoversBetweenAttemptsIsUsed() throws Exception {
        var attempts = new CopyOnWriteArrayList<Long>();
        var healthy = connection();
        try (var driver = new StubDriver(() -> {
            attempts.add(System.nanoTime());
            if (attempts.size() < 3) {
                throw new SQLException("still starting", "08001");
            }
            return healthy;
        })) {
            boot(mysql(3306, "  maximumPoolSize: 1\n"), framework -> {
                assertThat(framework.isEnabled()).isTrue();
                assertThat(framework.getDataStore().getStoreType()).isEqualTo("mysql");
            });
        }
        assertThat(messages(Level.SEVERE)).noneMatch(line -> line.contains("did not start"));
        // The interval comes from HikariCP; the framework adds none.
        for (int i = 1; i < 3; i++) {
            assertThat(Duration.ofNanos(attempts.get(i) - attempts.get(i - 1)))
                    .isBetween(Duration.ofMillis(900), Duration.ofSeconds(3));
        }
    }

    /** A connection slower than the default limit is accepted once the operator raised the timeout. */
    @Test
    void raisedConnectionTimeoutExtendsTheAttempt() throws Exception {
        var healthy = connection();
        try (var driver = new StubDriver(() -> {
            Thread.sleep(5300);
            return healthy;
        })) {
            boot(mysql(3306, "  connectionTimeout: 6000\n  maximumPoolSize: 1\n"),
                    framework -> assertThat(framework.getDataStore().getStoreType()).isEqualTo("mysql"));
        }
        assertThat(messages(Level.SEVERE)).isEmpty();
    }

    /** A wait that cannot be interrupted, as a host name lookup, outlives the attempt; its pool must not. */
    @Test
    void poolOpenedAfterTheAttemptIsClosed() throws Exception {
        var late = connection();
        var answer = new CountDownLatch(1);
        try (var driver = new StubDriver(() -> {
            // Ignores interrupts, as a native lookup does. The limit only keeps a broken framework from hanging the test.
            long giveUp = System.nanoTime() + Duration.ofSeconds(20).toNanos();
            while (answer.getCount() > 0 && System.nanoTime() < giveUp) {
                LockSupport.parkNanos(Duration.ofMillis(10).toNanos());
                Thread.interrupted();
            }
            return late;
        })) {
            boot("datasource:\n  type: sqlite\nmysql:\n  enable: true\n  connectionTimeout: 250\n  maximumPoolSize: 1\n",
                    framework -> {
                        assertThat(framework.getDataStore().getStoreType()).isEqualTo("sqlite");
                        assertThat(messages(Level.SEVERE)).containsExactly("MySQL connection failed: not connected within 2250 ms");
                        answer.countDown();
                        closesSoon(late);
                    });
        }
        assertNoPoolThreads();
    }

    @Test
    void refusalClosesAPoolThatDidConnect() throws Exception {
        var healthy = connection();
        try (var driver = new StubDriver(() -> healthy)) {
            boot("datasource:\n  type: MySQL\nmysql:\n  enable: true\n  maximumPoolSize: 1\n",
                    framework -> assertRefused(framework, "MySQL", "no registered data store provides that type"));
        }
        closesSoon(healthy);
        assertNoPoolThreads();
    }

    @Test
    void allowedFallbackStartsOnJsonAndReportsIt() throws Exception {
        boot("datasource:\n  type: mysql\n  allow-json-fallback: true\n", framework -> {
            assertThat(framework.isEnabled()).isTrue();
            assertThat(framework.getDataStore().getStoreType()).isEqualTo("json");
            assertThat(framework.getPluginManager()).isNotNull();
        });
        assertThat(messages(Level.SEVERE)).containsExactly(
                "Data store downgraded: datasource.type in config.yml is 'mysql', but 'json' is actually in use."
                        + " Reason: mysql.enable is false, so the MySQL data source was never initialized",
                "Player data will be read from and written to the 'json' store. Data is not shared between backends - if"
                        + " this is not what you want, stop the server, fix config.yml and restart.");
    }

    /**
     * The first start after an update shows the settings that the old file lacked, also when the store stops it (#2445).
     * What the refusal asks for can then be changed in the file, and the next start follows it.
     */
    @Test
    void refusedStartHasAddedTheSettingThatItsMessageNames() throws Exception {
        String written;
        try (var server = new FakeMysql(Reply.DENY)) {
            String old = releasedConfig().replace("type: \"sqlite\"", "type: mysql   # ours")
                    .replace("enable: false\n  host: localhost\n  port: 3306",
                            "enable: true\n  host: 127.0.0.1\n  port: " + server.port())
                    .replace("connectionTimeout: 30000", "connectionTimeout: 1500");
            assertThat(old).contains("# ours", "port: " + server.port(), "connectionTimeout: 1500")
                    .doesNotContain("allow-json-fallback");
            var after = new AtomicReference<String>();
            bootFile("refused", old, framework -> {
                assertRefused(framework, "mysql", MYSQL_FAILED);
                after.set(configOf(framework));
                assertReadsItsFile(framework);
            });
            written = after.get();
            assertThat(written.lines().toList()).contains("  allow-json-fallback: false")
                    .containsSubsequence(old.lines().toList());
            assertThat(server.connections()).isEqualTo(3);

            bootFile("refused-again", written, framework -> {
                assertThat(framework.isEnabled()).isFalse();
                assertThat(configOf(framework)).isEqualTo(written);
            });
            log.clear();
            bootFile("allowed", written.replace("allow-json-fallback: false", "allow-json-fallback: true"), framework -> {
                assertThat(framework.isEnabled()).isTrue();
                assertThat(framework.getDataStore().getStoreType()).isEqualTo("json");
            });
        }
        assertThat(messages(Level.SEVERE)).noneMatch(line -> line.contains("did not start"));
    }

    /** A start that succeeds writes the same file, and neither a reload nor the next start writes it again. */
    @Test
    void missingSettingsAreAddedOnceWhenTheStoreOpens() throws Exception {
        String old = releasedConfig();
        var after = new AtomicReference<String>();
        bootFile("first", old, framework -> {
            assertThat(framework.isEnabled()).isTrue();
            after.set(configOf(framework));
            assertReadsItsFile(framework);
            reload(framework);
            assertThat(configOf(framework)).isEqualTo(after.get());
        });
        assertThat(after.get().lines().toList()).contains("  allow-json-fallback: false", "snapshots:")
                .containsSubsequence(old.lines().toList());

        bootFile("second", after.get(), framework -> {
            assertThat(framework.isEnabled()).isTrue();
            assertThat(configOf(framework)).isEqualTo(after.get());
        });
        assertThat(messages(Level.SEVERE)).isEmpty();
    }

    /** HikariCP rejects this timeout while the pool is configured, before it connects. */
    @ParameterizedTest
    @CsvSource({"sqlite, true", "mysql, false"})
    void invalidMysqlSettingOnlyStopsStartupOnMysql(String type, boolean starts) throws Exception {
        boot("datasource:\n  type: " + type + "\nmysql:\n  enable: true\n  connectionTimeout: 100\n",
                framework -> assertThat(framework.isEnabled()).isEqualTo(starts));
        assertThat(messages(Level.SEVERE)).contains(
                "MySQL connection failed: connectionTimeout cannot be less than 250ms");
    }

    private void assertRefused(UltiTools framework, String type, String reason) {
        assertThat(framework.isEnabled()).isFalse();
        assertThat(UltiTools.getInstance()).isNull();
        assertThat(framework.getDataStore()).isNull();
        // Nothing after the store selection ran: modules, panel features, commands and their service.
        assertThat(framework.getPluginManager()).isNull();
        assertThat(framework.getPanelResponderRegistry()).isNull();
        assertThat(framework.getCloudPlayerLinks()).isNull();
        assertThat(framework.getServerMonitorManager()).isNull();
        assertThat(framework.getLogStreamManager()).isNull();
        assertThat(Bukkit.getServicesManager().isProvidedFor(PluginManager.class)).isFalse();

        assertThat(messages(Level.SEVERE)).endsWith(
                "UltiTools did not start. datasource.type in config.yml is '" + type
                        + "', but this data store cannot be used. Reason: " + reason, EFFECT, FIX);

        // Paper still enables a plugin that depends on UltiTools.
        var external = mock(JavaPlugin.class);
        assertThatThrownBy(() -> UltiToolsAPI.connect(external)).isExactlyInstanceOf(IllegalStateException.class)
                .hasNoCause().hasMessageContaining("it was disabled or did not start; the server log above says why");
        assertThat(UltiToolsAPI.isConnected(external)).isFalse();
    }

    /** The settings in use are those of the file, {@code datasource} and {@code mysql} included. */
    private static void assertReadsItsFile(UltiTools framework) {
        var file = YamlConfiguration.loadConfiguration(framework.getDataFolder().toPath().resolve("config.yml").toFile());
        assertThat(file.getKeys(true)).contains("datasource.allow-json-fallback", "mysql.connectTimeout")
                .allSatisfy(key -> assertThat(framework.getConfig().isSet(key)).as(key).isTrue());
        assertThat(framework.getConfig().saveToString()).isEqualTo(file.saveToString());
    }

    private static void reload(UltiTools framework) {
        try {
            framework.reloadPluginsAndReport();
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    private static String configOf(UltiTools framework) {
        try {
            return Files.readString(framework.getDataFolder().toPath().resolve("config.yml"));
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    /** The {@code config.yml} of 7.0.0, which lacks settings of later versions, in English and without the log stream. */
    private static String releasedConfig() throws IOException {
        try (InputStream in = DataStoreStartupTest.class.getResourceAsStream("/framework-config/config-7.0.0.yml")) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8)
                    .replace("\nlanguage: \"auto\"", "\nlanguage: en").replace("\n    logs: true", "\n    logs: false");
        }
    }

    private void boot(String config, Consumer<UltiTools> check) throws Exception {
        bootFile("", "language: en\n" + config + "ultipanel:\n  capabilities:\n    logs: false\n", check);
    }

    /** Starts a server in its own {@code folder} with exactly this {@code config.yml}. */
    private void bootFile(String folder, String config, Consumer<UltiTools> check) throws Exception {
        var previousLedger = ModuleContentLedgers.current();
        Logger rootLogger = Logger.getLogger("");
        var recorder = new Recorder(log);
        var handlers = new ArrayList<Handler>();
        try {
            RealFrameworkTestBootTest.boot(root.resolve(folder), file -> Files.writeString(file, config), server -> {
                // MockBukkit has just reset the logging configuration.
                rootLogger.addHandler(recorder);
                handlers.addAll(List.of(rootLogger.getHandlers()));
            }, check);
            assertThat(rootLogger.getHandlers()).as("log handlers after the server stopped")
                    .containsExactlyElementsOf(handlers);
        } finally {
            rootLogger.removeHandler(recorder);
            ModuleContentLedgers.install(previousLedger);
        }
        assertThat(messages(Level.WARNING)).as("failed shutdown steps").noneMatch(line -> line.contains("during shutdown"));
    }

    private static String mysql(int port, String settings) {
        return "datasource:\n  type: mysql\nmysql:\n  enable: true\n  host: 127.0.0.1\n  port: " + port + "\n" + settings;
    }

    private List<String> messages(Level level) {
        return log.stream().filter(line -> level.equals(line.getLevel())).map(LogRecord::getMessage)
                .map(line -> line.replaceFirst("^\\[UltiTools\\] ", "")).toList();
    }

    private static Connection connection() throws SQLException {
        var connection = mock(Connection.class);
        when(connection.createStatement()).thenReturn(mock(Statement.class));
        return connection;
    }

    private static void closesSoon(Connection connection) {
        try {
            verify(connection, timeout(5000).atLeastOnce()).close();
        } catch (SQLException impossible) {
            throw new AssertionError(impossible);
        }
    }

    /** Looks only at threads this test started: another test class may have left a pool open in the same JVM. */
    private void assertNoPoolThreads() throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        while (!newHousekeepers().isEmpty() && System.nanoTime() < deadline) {
            Thread.sleep(20);
        }
        assertThat(newHousekeepers()).isEmpty();
    }

    private Set<Thread> newHousekeepers() {
        Set<Thread> found = housekeepers();
        found.removeAll(housekeepersBefore);
        return found;
    }

    private static Set<Thread> housekeepers() {
        return Thread.getAllStackTraces().keySet().stream().filter(thread ->
                thread.getName().startsWith("HikariPool") && thread.getName().endsWith("housekeeper"))
                .collect(Collectors.toSet());
    }

    private static final class Recorder extends Handler {
        private final List<LogRecord> records;

        Recorder(List<LogRecord> records) {
            this.records = records;
        }

        @Override
        public void publish(LogRecord line) {
            records.add(line);
        }

        @Override
        public void flush() {
            // Immediate capture.
        }

        @Override
        public void close() {
            // No resource.
        }
    }

    /** Answers {@code jdbc:mysql:} in place of Connector/J until it is closed. */
    private static final class StubDriver implements Driver, AutoCloseable {
        private final List<Driver> replaced = DriverManager.drivers()
                .filter(driver -> driver.getClass().getName().startsWith("com.mysql.")).toList();
        private final Callable<Connection> answer;

        StubDriver(Callable<Connection> answer) throws SQLException {
            this.answer = answer;
            for (Driver driver : replaced) {
                DriverManager.deregisterDriver(driver);
            }
            DriverManager.registerDriver(this);
        }

        @Override
        public Connection connect(String url, Properties info) throws SQLException {
            try {
                return answer.call();
            } catch (SQLException failure) {
                throw failure;
            } catch (Exception failure) {
                throw new SQLException(failure);
            }
        }

        @Override
        public boolean acceptsURL(String url) {
            return url.startsWith("jdbc:mysql:");
        }

        @Override
        public DriverPropertyInfo[] getPropertyInfo(String url, Properties info) {
            return new DriverPropertyInfo[0];
        }

        @Override
        public int getMajorVersion() {
            return 1;
        }

        @Override
        public int getMinorVersion() {
            return 0;
        }

        @Override
        public boolean jdbcCompliant() {
            return false;
        }

        @Override
        public Logger getParentLogger() {
            return Logger.getAnonymousLogger();
        }

        @Override
        public void close() throws SQLException {
            DriverManager.deregisterDriver(this);
            for (Driver driver : replaced) {
                DriverManager.registerDriver(driver);
            }
        }
    }

    /** How far {@link FakeMysql} answers one connection before it goes silent. */
    private enum Reply { NOTHING, GREETING, LOGIN, DENY }

    /** Speaks the start of the MySQL protocol; connection {@code n} gets reply {@code n}, the last one repeats. */
    private static final class FakeMysql implements AutoCloseable {
        private static final int CAPABILITIES = 0x1 | 0x8 | 0x200 | 0x2000 | 0x8000 | 0x80000 | 0x1000000;
        // nosemgrep: java.lang.security.audit.crypto.unencrypted-socket.unencrypted-socket -- loopback test server.
        private final ServerSocket listener = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
        private final Set<Socket> sockets = ConcurrentHashMap.newKeySet();
        private final AtomicInteger connections = new AtomicInteger();
        private final Reply[] replies;
        private final Thread acceptor;

        FakeMysql(Reply... replies) throws IOException {
            this.replies = replies.clone();
            acceptor = Thread.ofVirtual().start(this::accept);
        }

        int port() {
            return listener.getLocalPort();
        }

        int connections() {
            return connections.get();
        }

        private void accept() {
            try {
                while (true) {
                    Socket client = listener.accept();
                    sockets.add(client);
                    if (listener.isClosed()) { // Accepted while close() ran, which may have missed it.
                        client.close();
                        return;
                    }
                    answer(client, replies[Math.min(connections.getAndIncrement(), replies.length - 1)]);
                }
            } catch (IOException closed) {
                // The test closed the server.
            }
        }

        private static void answer(Socket client, Reply reply) throws IOException {
            if (reply == Reply.NOTHING) {
                return;
            }
            client.getOutputStream().write(packet(0, greeting()));
            if (reply == Reply.GREETING) {
                return;
            }
            readPacket(client.getInputStream());
            client.getOutputStream().write(packet(2, reply == Reply.LOGIN ? new byte[]{0, 0, 0, 2, 0, 0, 0}
                    : "\u00ff\u0015\u0004#28000Access denied for user 'root'".getBytes(StandardCharsets.ISO_8859_1)));
        }

        private static byte[] greeting() throws IOException {
            var body = new ByteArrayOutputStream();
            body.write(10);
            body.write("8.0.36\0".getBytes(StandardCharsets.US_ASCII));
            body.write(new byte[]{1, 0, 0, 0});
            body.write("abcdefgh\0".getBytes(StandardCharsets.US_ASCII));
            body.write(new byte[]{(byte) CAPABILITIES, (byte) (CAPABILITIES >> 8), 45, 2, 0,
                    (byte) (CAPABILITIES >> 16), (byte) (CAPABILITIES >> 24), 21});
            body.write(new byte[10]);
            body.write("ijklmnopqrst\0mysql_native_password\0".getBytes(StandardCharsets.US_ASCII));
            return body.toByteArray();
        }

        private static byte[] packet(int sequence, byte[] body) {
            byte[] packet = new byte[body.length + 4];
            packet[0] = (byte) body.length;
            packet[3] = (byte) sequence;
            System.arraycopy(body, 0, packet, 4, body.length);
            return packet;
        }

        private static void readPacket(InputStream in) throws IOException {
            byte[] header = in.readNBytes(4);
            in.readNBytes((header[0] & 255) | (header[1] & 255) << 8 | (header[2] & 255) << 16);
        }

        @Override
        public void close() throws IOException, InterruptedException {
            listener.close();
            for (Socket socket : sockets) {
                socket.close();
            }
            acceptor.join(); // Until it ends, the listener can still take connections.
        }
    }
}
