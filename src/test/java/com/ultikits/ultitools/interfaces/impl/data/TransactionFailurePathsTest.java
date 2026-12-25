package com.ultikits.ultitools.interfaces.impl.data;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.PrintWriter;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.logging.Level;
import java.util.logging.Logger;

import javax.sql.DataSource;

import org.bukkit.Bukkit;
import org.bukkit.Server;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.extension.ExtendWith;

import com.ultikits.ultitools.utils.MockBukkitHelper;
import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.annotations.Column;
import com.ultikits.ultitools.annotations.Table;
import com.ultikits.ultitools.annotations.Transactional;
import com.ultikits.ultitools.aop.MethodInvocation;
import com.ultikits.ultitools.aop.TransactionInterceptor;
import com.ultikits.ultitools.exceptions.DataAccessException;
import com.ultikits.ultitools.exceptions.UnexpectedRollbackException;
import com.ultikits.ultitools.interfaces.impl.data.json.SimpleJsonDataOperator;
import com.ultikits.ultitools.interfaces.impl.data.mysql.MysqlDataOperator;
import com.ultikits.ultitools.interfaces.impl.data.sqlite.SQLiteDataOperator;
import com.ultikits.ultitools.manager.DataSourceTransactionManager;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;

/**
 * UltiTools-Reborn#634: the transaction manager never commits what it was asked to roll back, and
 * {@code DataOperator#transaction(Callable)} rolls back on an {@link Error}. JDBC commits an open
 * transaction when auto-commit is switched on ({@code Connection#setAutoCommit}), so a connection
 * whose rollback or commit failed must be closed -- and discarded by a pool -- without that switch.
 * <p>
 * Faults are injected below the operator, where a driver raises them: a {@link DataSource} wrapper
 * whose connections throw {@link SQLException} from {@code rollback()} or {@code commit()} a set
 * number of times and otherwise delegate, recording what was called on them. Rows are counted on an
 * independent connection that bypasses the wrapper. The SQLite operator runs over an H2 database
 * file in MySQL mode (H2 keeps the fault-injection cases independent of the SQLite driver, whose
 * real behaviour is covered by the {@code Relational*Test} classes, and this plan adds no
 * dependency); the MySQL operator over an in-memory H2 database in MySQL mode.
 * <br>
 * #634：回滚或提交失败后不再打开自动提交（JDBC 会因此提交事务），连接被关闭并从连接池中剔除；
 * {@code transaction(Callable)} 遇到 {@link Error} 时回滚并原样抛出。
 */
@DisplayName("#634 transaction failure paths never end in an implicit commit")
@ExtendWith(MockBukkitHelper.ServerStateExtension.class)
class TransactionFailurePathsTest {

    @TempDir
    Path tempDir;

    private final List<AutoCloseable> closeables = new ArrayList<>();

    /** An {@link Error} the tests own, so no JVM condition has to be provoked. */
    static final class TestError extends Error {
        private static final long serialVersionUID = 1L;

        TestError(String message) {
            super(message);
        }
    }

    @Table("tfp_row")
    public static class Row extends BaseDataEntity<String> {
        private static final long serialVersionUID = 1L;

        @Column("name")
        private String name;

        public Row() {
        }

        Row(String id, String name) {
            setId(id);
            this.name = name;
        }

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }
    }

    /** Failures to inject and the calls observed, shared by every connection of one wrapper. */
    static final class Faults {
        final AtomicInteger rollbackFailures = new AtomicInteger();
        final AtomicInteger commitFailures = new AtomicInteger();
        /** How many times switching auto-commit back on throws. */
        final AtomicInteger autoCommitRestoreFailures = new AtomicInteger();
        /** The id-assignment UPDATE number (1-based) that throws, or 0. */
        volatile int failIdAssignment;
        final AtomicInteger idAssignments = new AtomicInteger();
        final List<String> events = new CopyOnWriteArrayList<>();
        /**
         * One permit per physical {@code close()} that has returned. HikariCP closes an evicted
         * connection on its own connection-closer thread, so a test waits on this before it counts
         * rows (see {@link TransactionFailurePathsTest#awaitEvictedConnectionClosed(Backend)}).
         */
        final Semaphore closesCompleted = new Semaphore(0);

        /** The calls recorded after the first injected failure. */
        List<String> afterFirstFailure() {
            for (int i = 0; i < events.size(); i++) {
                if (events.get(i).endsWith("-failed")) {
                    return new ArrayList<>(events.subList(i + 1, events.size()));
                }
            }
            return new ArrayList<>();
        }

        long count(String event) {
            return events.stream().filter(event::equals).count();
        }
    }

    /** A data source whose connections fail as {@link Faults} says and record their calls. */
    static final class FaultyDataSource implements DataSource {
        private final DataSource target;
        final Faults faults = new Faults();

        FaultyDataSource(DataSource target) {
            this.target = target;
        }

        @Override
        public Connection getConnection() throws SQLException {
            return wrap(target.getConnection());
        }

        @Override
        public Connection getConnection(String username, String password) throws SQLException {
            return wrap(target.getConnection(username, password));
        }

        private Connection wrap(Connection connection) {
            InvocationHandler handler = (proxy, method, args) -> {
                String name = method.getName();
                boolean noArgs = args == null || args.length == 0;
                if ("rollback".equals(name) && noArgs) {
                    if (faults.rollbackFailures.getAndUpdate(n -> Math.max(0, n - 1)) > 0) {
                        faults.events.add("rollback-failed");
                        throw new SQLException("injected rollback failure");
                    }
                    faults.events.add("rollback");
                } else if ("commit".equals(name)) {
                    if (faults.commitFailures.getAndUpdate(n -> Math.max(0, n - 1)) > 0) {
                        faults.events.add("commit-failed");
                        throw new SQLException("injected commit failure");
                    }
                    faults.events.add("commit");
                } else if ("setAutoCommit".equals(name)) {
                    if (Boolean.TRUE.equals(args[0])
                            && faults.autoCommitRestoreFailures.getAndUpdate(n -> Math.max(0, n - 1)) > 0) {
                        faults.events.add("auto-commit-restore-failed");
                        throw new SQLException("injected auto-commit failure");
                    }
                    faults.events.add("setAutoCommit(" + args[0] + ")");
                } else if ("close".equals(name)) {
                    faults.events.add("close");
                } else if ("abort".equals(name)) {
                    faults.events.add("abort");
                }
                Object result = invoke(connection, method, args);
                if ("close".equals(name)) {
                    faults.closesCompleted.release();
                }
                if ("prepareStatement".equals(name) && result instanceof PreparedStatement
                        && String.valueOf(args[0]).contains("SET `id` = ?")) {
                    return failingIdAssignment((PreparedStatement) result);
                }
                return result;
            };
            return (Connection) Proxy.newProxyInstance(Connection.class.getClassLoader(),
                    new Class<?>[]{Connection.class}, handler);
        }

        private PreparedStatement failingIdAssignment(PreparedStatement statement) {
            InvocationHandler handler = (proxy, method, args) -> {
                if ("executeUpdate".equals(method.getName()) && (args == null || args.length == 0)) {
                    int number = faults.idAssignments.incrementAndGet();
                    if (number == faults.failIdAssignment) {
                        faults.events.add("id-assignment-failed");
                        throw new SQLException("injected id assignment failure");
                    }
                }
                return invoke(statement, method, args);
            };
            return (PreparedStatement) Proxy.newProxyInstance(PreparedStatement.class.getClassLoader(),
                    new Class<?>[]{PreparedStatement.class}, handler);
        }

        private static Object invoke(Object target, Method method, Object[] args) throws Throwable {
            try {
                return method.invoke(target, args);
            } catch (InvocationTargetException e) {
                throw e.getCause();
            }
        }

        @Override
        public PrintWriter getLogWriter() throws SQLException {
            return target.getLogWriter();
        }

        @Override
        public void setLogWriter(PrintWriter out) throws SQLException {
            target.setLogWriter(out);
        }

        @Override
        public void setLoginTimeout(int seconds) throws SQLException {
            target.setLoginTimeout(seconds);
        }

        @Override
        public int getLoginTimeout() throws SQLException {
            return target.getLoginTimeout();
        }

        @Override
        public Logger getParentLogger() throws SQLFeatureNotSupportedException {
            return target.getParentLogger();
        }

        @Override
        public <T> T unwrap(Class<T> iface) throws SQLException {
            throw new SQLException("not a wrapper");
        }

        @Override
        public boolean isWrapperFor(Class<?> iface) {
            return false;
        }
    }

    /** One backend: the raw database, the faulty wrapper over it, and the operator under test. */
    final class Backend {
        final String label;
        final JdbcDataSource raw;
        final FaultyDataSource faulty;
        final DataSource operatorSource;
        final DataSourceTransactionManager manager;
        final AbstractRelationalDataOperator<Row> operator;
        final HikariDataSource pool;

        Backend(String label, String url, boolean pooled,
                Function<DataSource, AbstractRelationalDataOperator<Row>> factory) {
            this(label, url, pooled ? 2 : 0, false, factory);
        }

        /**
         * @param poolSize       0 for no pool, otherwise the HikariCP pool size
         * @param managerWrapped whether the transaction manager sees the pool only through a
         *                       delegating wrapper (the operators' own {@code TransactionAwareDataSource})
         */
        Backend(String label, String url, int poolSize, boolean managerWrapped,
                Function<DataSource, AbstractRelationalDataOperator<Row>> factory) {
            boolean pooled = poolSize > 0;
            this.label = label;
            raw = new JdbcDataSource();
            raw.setURL(url);
            raw.setUser("sa");
            faulty = new FaultyDataSource(raw);
            if (pooled) {
                HikariConfig config = new HikariConfig();
                config.setDataSource(faulty);
                config.setMaximumPoolSize(poolSize);
                config.setPoolName("tfp-" + label);
                pool = new HikariDataSource(config);
                closeables.add(pool);
                operatorSource = pool;
            } else {
                pool = null;
                operatorSource = faulty;
            }
            manager = new DataSourceTransactionManager(managerWrapped
                    ? new TransactionAwareDataSource(operatorSource, () -> null) : operatorSource);
            operator = factory.apply(operatorSource);
            operator.setTransactionManager(manager);
            faulty.faults.events.clear();
        }

        int rows() throws SQLException {
            try (Connection connection = raw.getConnection();
                 Statement statement = connection.createStatement();
                 ResultSet resultSet = statement.executeQuery("SELECT COUNT(*) FROM tfp_row")) {
                resultSet.next();
                return resultSet.getInt(1);
            }
        }
    }

    @BeforeAll
    static void bukkit() {
        if (Bukkit.getServer() == null) {
            Server server = mock(Server.class);
            when(server.getLogger()).thenReturn(mock(Logger.class));
            org.mockito.Mockito.lenient().when(server.getVersion()).thenReturn("MockBukkit (MC: 1.21.11)");
            org.mockito.Mockito.lenient().when(server.getBukkitVersion()).thenReturn("1.21.11-R0.1-SNAPSHOT");
            Bukkit.setServer(server);
        }
    }

    @BeforeEach
    void reset() {
        closeables.clear();
    }

    @AfterEach
    void close() throws Exception {
        for (AutoCloseable each : closeables) {
            each.close();
        }
    }

    private Backend sqlite(boolean pooled) {
        String url = "jdbc:h2:file:" + tempDir.resolve("sqlite-standin-" + UUID.randomUUID()).toAbsolutePath()
                + ";MODE=MySQL";
        return new Backend("sqlite" + (pooled ? "+pool" : ""), url, pooled,
                source -> new SQLiteDataOperator<>(source, Row.class));
    }

    private Backend mysql(boolean pooled) {
        String url = "jdbc:h2:mem:tfp-" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1;MODE=MySQL";
        return new Backend("mysql" + (pooled ? "+pool" : ""), url, pooled,
                source -> new MysqlDataOperator<>(source, Row.class));
    }

    private List<Backend> backends(boolean pooled) {
        List<Backend> backends = new ArrayList<>();
        backends.add(sqlite(pooled));
        backends.add(mysql(pooled));
        return backends;
    }

    /**
     * Waits until the physical connection the pool evicted has been closed. HikariCP's
     * {@code evictConnection} only hands the physical {@code close()} to its connection-closer
     * thread, and H2 rolls the open transaction back inside that close. While the rollback runs,
     * {@code SELECT COUNT(*)} on another session can still include the row being rolled back
     * (H2 2.5.252: observed in 63 of 3000 races, never committed), so counting before the close
     * returns made these tests flaky. The wait also asserts that eviction closed the connection.
     */
    static void awaitEvictedConnectionClosed(Backend backend) throws InterruptedException {
        assertThat(backend.faulty.faults.closesCompleted.tryAcquire(10, TimeUnit.SECONDS))
                .as("%s: the evicted connection was closed", backend.label).isTrue();
    }

    private static void assertNoImplicitCommit(Backend backend) {
        List<String> after = backend.faulty.faults.afterFirstFailure();
        assertThat(after).as("%s: calls after the injected failure", backend.label)
                .doesNotContain("setAutoCommit(true)", "commit");
    }

    @Nested
    @DisplayName("a failed rollback")
    class FailedRollback {

        @Test
        @DisplayName("the written row is not stored, the caller gets its exception, auto-commit is not switched on, the connection is closed")
        void failedRollbackDoesNotCommit() throws Exception {
            for (Backend backend : backends(false)) {
                backend.faulty.faults.rollbackFailures.set(1);
                IllegalStateException boom = new IllegalStateException("action failed");

                Throwable thrown = catchThrowable(() -> backend.operator.transaction((Callable<Object>) () -> {
                    backend.operator.insert(new Row("r1", "written"));
                    throw boom;
                }));

                assertThat(thrown).as(backend.label).isSameAs(boom);
                assertThat(backend.rows()).as("%s: rows stored", backend.label).isZero();
                assertNoImplicitCommit(backend);
                assertThat(backend.faulty.faults.afterFirstFailure()).as(backend.label).contains("close");
                assertThat(backend.manager.hasActiveTransaction()).as(backend.label).isFalse();
            }
        }

        @Test
        @DisplayName("with a HikariCP pool: nothing stored, zero active connections, and the next transaction commits only its own row")
        void failedRollbackUnderAPoolLeavesNothing() throws Exception {
            for (Backend backend : backends(true)) {
                backend.faulty.faults.rollbackFailures.set(1);

                Throwable thrown = catchThrowable(() -> backend.operator.transaction((Callable<Object>) () -> {
                    backend.operator.insert(new Row("r1", "written"));
                    throw new IllegalStateException("action failed");
                }));

                assertThat(thrown).as(backend.label).isInstanceOf(IllegalStateException.class);
                // No event assertion here: HikariCP's own close() rolls the connection back and then
                // resets its auto-commit, and its housekeeping opens connections in the background;
                // what counts is that nothing was stored.
                awaitEvictedConnectionClosed(backend);
                assertThat(backend.rows()).as("%s: rows stored", backend.label).isZero();
                assertThat(backend.pool.getHikariPoolMXBean().getActiveConnections())
                        .as("%s: active connections", backend.label).isZero();

                backend.operator.transaction((Callable<Object>) () -> {
                    backend.operator.insert(new Row("r2", "next"));
                    return null;
                });
                assertThat(backend.rows()).as("%s: rows after the next transaction", backend.label).isEqualTo(1);
                assertThat(backend.operator.getById("r1")).as(backend.label).isNull();
            }
        }
    }

    /**
     * Gate-1 WR-02: with a rollback that keeps failing, HikariCP's own {@code close()} cannot roll
     * the connection back and returns it to the pool with auto-commit off and the transaction still
     * open (measured, and read in HikariCP 5.1.0's {@code ProxyConnection#close}). Only eviction keeps
     * the next borrower out of it. A pool of one makes the next borrower get that same slot.
     */
    @Nested
    @DisplayName("a rollback that keeps failing, under a HikariCP pool of one")
    class PersistentRollbackFailureUnderAPool {

        private void assertNextBorrowerIsClean(Backend backend) throws Exception {
            backend.faulty.faults.rollbackFailures.set(0);
            try (Connection next = backend.pool.getConnection(); Statement statement = next.createStatement()) {
                assertThat(next.getAutoCommit()).as("%s: next borrower's auto-commit", backend.label).isTrue();
                statement.executeUpdate("INSERT INTO tfp_row (`id`, `name`) VALUES ('next', 'next')");
            }
            assertThat(backend.rows()).as("%s: the next borrower's own insert is stored, and nothing else", backend.label)
                    .isEqualTo(1);
            assertThat(backend.operator.getById("r1")).as(backend.label).isNull();
        }

        @Test
        @DisplayName("the connection is evicted: nothing stored, and the next borrower does not join the open transaction")
        void persistentRollbackFailureEvictsTheConnection() throws Exception {
            List<Backend> backends = new ArrayList<>();
            backends.add(new Backend("sqlite+pool1", "jdbc:h2:file:" + tempDir.resolve("persist-" + UUID.randomUUID())
                    .toAbsolutePath() + ";MODE=MySQL", 1, false, source -> new SQLiteDataOperator<>(source, Row.class)));
            backends.add(new Backend("mysql+pool1", "jdbc:h2:mem:tfp-persist-" + UUID.randomUUID()
                    + ";DB_CLOSE_DELAY=-1;MODE=MySQL", 1, false, source -> new MysqlDataOperator<>(source, Row.class)));
            for (Backend backend : backends) {
                backend.faulty.faults.rollbackFailures.set(Integer.MAX_VALUE);

                Throwable thrown = catchThrowable(() -> backend.operator.transaction((Callable<Object>) () -> {
                    backend.operator.insert(new Row("r1", "written"));
                    throw new IllegalStateException("action failed");
                }));

                assertThat(thrown).as(backend.label).isInstanceOf(IllegalStateException.class);
                awaitEvictedConnectionClosed(backend);
                assertThat(backend.rows()).as("%s: rows stored", backend.label).isZero();
                assertThat(backend.pool.getHikariPoolMXBean().getActiveConnections())
                        .as("%s: active connections", backend.label).isZero();
                assertNextBorrowerIsClean(backend);
            }
        }

        @Test
        @DisplayName("the manager sees the pool through a delegating wrapper: the pool is still found and evicts it")
        void evictionThroughADelegatingWrapper() throws Exception {
            Backend backend = new Backend("mysql+pool1+wrapped", "jdbc:h2:mem:tfp-wrapped-" + UUID.randomUUID()
                    + ";DB_CLOSE_DELAY=-1;MODE=MySQL", 1, true, source -> new MysqlDataOperator<>(source, Row.class));
            backend.faulty.faults.rollbackFailures.set(Integer.MAX_VALUE);

            Throwable thrown = catchThrowable(() -> backend.operator.transaction((Callable<Object>) () -> {
                backend.operator.insert(new Row("r1", "written"));
                throw new IllegalStateException("action failed");
            }));

            assertThat(thrown).isInstanceOf(IllegalStateException.class);
            awaitEvictedConnectionClosed(backend);
            assertThat(backend.rows()).as("rows stored").isZero();
            assertNextBorrowerIsClean(backend);
        }
    }

    @Nested
    @DisplayName("a failed commit, and the commit of a transaction a nested scope marked rollback-only")
    class FailedCommitAndRollbackOnly {

        @Test
        @DisplayName("a commit that fails once: the caller gets the failure, nothing is stored, no second commit follows")
        void failedCommitDoesNotCommitLater() throws Exception {
            for (Backend backend : backends(false)) {
                backend.faulty.faults.commitFailures.set(1);

                Throwable thrown = catchThrowable(() -> backend.operator.transaction((Callable<Object>) () -> {
                    backend.operator.insert(new Row("r1", "written"));
                    return null;
                }));

                assertThat(thrown).as(backend.label).isInstanceOf(DataAccessException.class);
                assertThat(backend.rows()).as("%s: rows stored", backend.label).isZero();
                assertThat(backend.faulty.faults.count("commit")).as("%s: successful commits", backend.label).isZero();
                assertNoImplicitCommit(backend);
                assertThat(backend.manager.hasActiveTransaction()).as(backend.label).isFalse();
            }
        }

        @Test
        @DisplayName("rollback-only, its real rollback failing once: UnexpectedRollbackException, nothing stored")
        void rollbackOnlyWithAFailedRollbackStoresNothing() throws Exception {
            for (Backend backend : backends(false)) {
                backend.faulty.faults.rollbackFailures.set(1);

                Throwable thrown = catchThrowable(() -> backend.operator.transaction((Callable<Object>) () -> {
                    backend.operator.insert(new Row("outer", "outer"));
                    catchThrowable(() -> backend.operator.transaction((Callable<Object>) () -> {
                        backend.operator.insert(new Row("inner", "inner"));
                        throw new IllegalStateException("inner failed");
                    }));
                    return null;
                }));

                assertThat(thrown).as(backend.label).isInstanceOf(UnexpectedRollbackException.class);
                assertThat(backend.rows()).as("%s: rows stored", backend.label).isZero();
                assertNoImplicitCommit(backend);
            }
        }

        @Test
        @DisplayName("control: rollback-only without an injected failure rolls back as before")
        void rollbackOnlyWithoutFailure() throws Exception {
            for (Backend backend : backends(false)) {
                Throwable thrown = catchThrowable(() -> backend.operator.transaction((Callable<Object>) () -> {
                    backend.operator.insert(new Row("outer", "outer"));
                    catchThrowable(() -> backend.operator.transaction((Callable<Object>) () -> {
                        throw new IllegalStateException("inner failed");
                    }));
                    return null;
                }));

                assertThat(thrown).as(backend.label).isInstanceOf(UnexpectedRollbackException.class);
                assertThat(backend.rows()).as(backend.label).isZero();
            }
        }
    }

    @Nested
    @DisplayName("a commit that throws is not followed by a second rollback (review round 1)")
    class NoRollbackAfterAFailedCommit {

        @Test
        @DisplayName("relational: a marked transaction's commit throws UnexpectedRollbackException with no 'Rollback called but no active' WARNING")
        void relationalMarkedCommitLogsNoStrayRollbackWarning() throws Exception {
            for (Backend backend : backends(false)) {
                try (ManagerLog log = ManagerLog.capture(DataSourceTransactionManager.class)) {
                    Throwable thrown = catchThrowable(() -> backend.operator.transaction((Callable<Object>) () -> {
                        backend.operator.insert(new Row("outer", "outer"));
                        catchThrowable(() -> backend.operator.transaction((Callable<Object>) () -> {
                            throw new IllegalStateException("inner failed");
                        }));
                        return null;
                    }));

                    assertThat(thrown).as(backend.label).isInstanceOf(UnexpectedRollbackException.class);
                    assertThat(log.strayRollbackWarnings()).as("%s: stray rollback WARNINGs", backend.label).isEmpty();
                }
                assertThat(backend.rows()).as(backend.label).isZero();
                assertThat(backend.manager.hasActiveTransaction()).as(backend.label).isFalse();
            }
        }

        @Test
        @DisplayName("relational: a commit that fails logs no 'Rollback called but no active' WARNING and stores nothing")
        void relationalFailedCommitLogsNoStrayRollbackWarning() throws Exception {
            for (Backend backend : backends(false)) {
                backend.faulty.faults.commitFailures.set(1);
                try (ManagerLog log = ManagerLog.capture(DataSourceTransactionManager.class)) {
                    Throwable thrown = catchThrowable(() -> backend.operator.transaction((Callable<Object>) () -> {
                        backend.operator.insert(new Row("r1", "written"));
                        return null;
                    }));

                    assertThat(thrown).as(backend.label).isInstanceOf(DataAccessException.class);
                    assertThat(log.strayRollbackWarnings()).as("%s: stray rollback WARNINGs", backend.label).isEmpty();
                }
                assertThat(backend.rows()).as(backend.label).isZero();
                assertThat(backend.manager.hasActiveTransaction()).as(backend.label).isFalse();
            }
        }

        @Test
        @DisplayName("JSON: a marked transaction's commit throws UnexpectedRollbackException with no 'Rollback called but no active' WARNING")
        void jsonMarkedCommitLogsNoStrayRollbackWarning() throws Exception {
            SimpleJsonDataOperator<Row> operator = new SimpleJsonDataOperator<>(
                    tempDir.resolve("json-marked").resolve("rows").toString(), Row.class);
            try (ManagerLog log = ManagerLog.capture(com.ultikits.ultitools.manager.JsonTransactionManager.class)) {
                Throwable thrown = catchThrowable(() -> operator.transaction((Callable<Object>) () -> {
                    operator.insert(new Row("outer", "outer"));
                    catchThrowable(() -> operator.transaction((Callable<Object>) () -> {
                        throw new IllegalStateException("inner failed");
                    }));
                    return null;
                }));

                assertThat(thrown).isInstanceOf(UnexpectedRollbackException.class);
                assertThat(log.strayRollbackWarnings()).as("stray rollback WARNINGs").isEmpty();
            }
            assertThat(operator.getById("outer")).as("the marked transaction's write").isNull();
        }

        @Test
        @DisplayName("control: an action that fails is still rolled back, on both backends")
        void failingActionIsStillRolledBack() throws Exception {
            for (Backend backend : backends(false)) {
                Throwable thrown = catchThrowable(() -> backend.operator.transaction((Callable<Object>) () -> {
                    backend.operator.insert(new Row("r1", "written"));
                    throw new IllegalStateException("action failed");
                }));
                assertThat(thrown).as(backend.label).isInstanceOf(IllegalStateException.class);
                assertThat(backend.rows()).as(backend.label).isZero();
                assertThat(backend.manager.hasActiveTransaction()).as(backend.label).isFalse();
            }
            SimpleJsonDataOperator<Row> operator = new SimpleJsonDataOperator<>(
                    tempDir.resolve("json-failing").resolve("rows").toString(), Row.class);
            Throwable thrown = catchThrowable(() -> operator.transaction((Callable<Object>) () -> {
                operator.insert(new Row("r1", "written"));
                throw new IllegalStateException("action failed");
            }));
            assertThat(thrown).isInstanceOf(IllegalStateException.class);
            assertThat(operator.getById("r1")).isNull();
        }
    }

    /** Captures a transaction manager's logger while open. */
    static final class ManagerLog implements AutoCloseable {
        private final Logger logger;
        private final List<java.util.logging.LogRecord> records = new CopyOnWriteArrayList<>();
        private final java.util.logging.Handler handler = new java.util.logging.Handler() {
            @Override
            public void publish(java.util.logging.LogRecord record) {
                records.add(record);
            }

            @Override
            public void flush() {
                // Nothing buffered.
            }

            @Override
            public void close() {
                // Nothing to release.
            }
        };

        private ManagerLog(Class<?> manager) {
            logger = Logger.getLogger(manager.getName());
        }

        static ManagerLog capture(Class<?> manager) {
            ManagerLog log = new ManagerLog(manager);
            log.logger.addHandler(log.handler);
            return log;
        }

        /** The messages logged at {@code level}. */
        List<String> messages(java.util.logging.Level level) {
            List<String> found = new ArrayList<>();
            for (java.util.logging.LogRecord record : records) {
                if (level.equals(record.getLevel())) {
                    found.add(record.getMessage());
                }
            }
            return found;
        }

        /** WARNING records saying a rollback found no active transaction. */
        List<String> strayRollbackWarnings() {
            List<String> stray = new ArrayList<>();
            for (java.util.logging.LogRecord record : records) {
                if (record.getLevel().intValue() >= java.util.logging.Level.WARNING.intValue()
                        && record.getMessage() != null && record.getMessage().startsWith("Rollback called but no active")) {
                    stray.add(record.getMessage());
                }
            }
            return stray;
        }

        @Override
        public void close() {
            logger.removeHandler(handler);
        }
    }

    @Nested
    @DisplayName("an Error inside transaction(...) on the relational operators")
    class ErrorOnRelational {

        @Test
        @DisplayName("rolls back, rethrows the same Error, leaves no context; the next transaction starts at depth 1")
        void errorRollsBackAndIsRethrown() throws Exception {
            for (Backend backend : backends(false)) {
                TestError error = new TestError("out of something");

                Throwable thrown = catchThrowable(() -> backend.operator.transaction((Callable<Object>) () -> {
                    backend.operator.insert(new Row("r1", "written"));
                    throw error;
                }));

                assertThat(thrown).as(backend.label).isSameAs(error);
                assertThat(backend.manager.hasActiveTransaction()).as("%s: context after the Error", backend.label)
                        .isFalse();
                assertThat(backend.rows()).as("%s: rows stored", backend.label).isZero();

                int[] depth = new int[1];
                backend.operator.transaction((Callable<Object>) () -> {
                    depth[0] = backend.manager.getTransactionDepth();
                    backend.operator.insert(new Row("r2", "next"));
                    return null;
                });
                assertThat(depth[0]).as("%s: depth of the next transaction", backend.label).isEqualTo(1);
                assertThat(backend.rows()).as(backend.label).isEqualTo(1);
            }
        }

        @Test
        @DisplayName("the Runnable overload lets the Error through unwrapped, after the rollback")
        void runnableOverloadRethrowsTheError() throws Exception {
            for (Backend backend : backends(false)) {
                TestError error = new TestError("out of something");

                Throwable thrown = catchThrowable(() -> backend.operator.transaction((Runnable) () -> {
                    backend.operator.insert(new Row("r1", "written"));
                    throw error;
                }));

                assertThat(thrown).as(backend.label).isSameAs(error);
                assertThat(backend.manager.hasActiveTransaction()).as(backend.label).isFalse();
                assertThat(backend.rows()).as(backend.label).isZero();
            }
        }

        @Test
        @DisplayName("a rollback that throws while an Error or an exception is handled: the original reaches the caller, the rollback failure is suppressed")
        void rollbackFailureIsSuppressed() throws Exception {
            Backend backend = mysql(false);
            IllegalStateException rollbackBroke = new IllegalStateException("rollback broke");
            DataSourceTransactionManager throwing = new DataSourceTransactionManager(backend.operatorSource) {
                @Override
                public void rollback() {
                    super.rollback();
                    throw rollbackBroke;
                }
            };
            backend.operator.setTransactionManager(throwing);

            TestError error = new TestError("out of something");
            Throwable fromError = catchThrowable(() -> backend.operator.transaction((Callable<Object>) () -> {
                throw error;
            }));
            assertThat(fromError).isSameAs(error);
            assertThat(fromError.getSuppressed()).containsExactly(rollbackBroke);

            IllegalStateException boom = new IllegalStateException("action failed");
            Throwable fromException = catchThrowable(() -> backend.operator.transaction((Callable<Object>) () -> {
                throw boom;
            }));
            assertThat(fromException).isSameAs(boom);
            assertThat(fromException.getSuppressed()).containsExactly(rollbackBroke);
        }
    }

    @Nested
    @DisplayName("an Error inside transaction(...) on the JSON operator")
    class ErrorOnJson {

        @Test
        @DisplayName("discards the staged writes, rethrows the same Error and leaves no transaction on the thread, on both overloads")
        void jsonDiscardsTheStagedWrites() throws Exception {
            SimpleJsonDataOperator<Row> operator = new SimpleJsonDataOperator<>(
                    tempDir.resolve("json").toString(), Row.class);
            operator.insert(new Row("kept", "kept"));
            TestError error = new TestError("out of something");

            Throwable thrown = catchThrowable(() -> operator.transaction((Callable<Object>) () -> {
                operator.insert(new Row("written", "written"));
                throw error;
            }));
            assertThat(thrown).isSameAs(error);
            assertThat(operator.getById("written")).as("entry written before the Error").isNull();

            Throwable fromRunnable = catchThrowable(() -> operator.transaction((Runnable) () -> {
                operator.insert(new Row("written", "written"));
                throw error;
            }));
            assertThat(fromRunnable).isSameAs(error);
            assertThat(operator.getById("written")).as("entry written before the Error (Runnable)").isNull();
            assertThat(operator.getById("kept")).isNotNull();

            // No transaction is left on this thread: a plain insert now is applied at once, so
            // another thread reads it (a write inside a leftover transaction would stay staged).
            operator.insert(new Row("after", "after"));
            ExecutorService reader = Executors.newSingleThreadExecutor();
            try {
                assertThat(reader.submit(() -> operator.getById("after")).get(10, TimeUnit.SECONDS))
                        .as("a plain insert after the Error is committed").isNotNull();
            } finally {
                reader.shutdown();
            }
        }
    }

    @Nested
    @DisplayName("the startup id backfill")
    class StartupIdBackfill {
        private static final String NOTHING_CHANGED = "nothing was changed";
        private static final String MAY_BE_STORED = "the ids may already be stored";

        private JdbcDataSource raw;
        private FaultyDataSource faulty;

        @BeforeEach
        void createRowsWithoutId() throws Exception {
            raw = new JdbcDataSource();
            raw.setURL("jdbc:h2:file:" + tempDir.resolve("backfill").toAbsolutePath() + ";MODE=MySQL");
            raw.setUser("sa");
            try (Connection connection = raw.getConnection(); Statement statement = connection.createStatement()) {
                // The table as 6.2.0 left it on SQLite: no NOT NULL on the id (H2 refuses NULL in a
                // PRIMARY KEY, so the key is left out, as NullIdRowsTest does).
                statement.execute("CREATE TABLE tfp_row (`id` VARCHAR(255), `name` VARCHAR(255))");
                statement.execute("INSERT INTO tfp_row (`id`, `name`) VALUES (NULL, 'a'), (NULL, 'b'), (NULL, 'c')");
            }
            faulty = new FaultyDataSource(raw);
        }

        private int rowsWithAnId() throws SQLException {
            try (Connection connection = raw.getConnection(); Statement statement = connection.createStatement();
                 ResultSet resultSet = statement.executeQuery("SELECT COUNT(*) FROM tfp_row WHERE `id` IS NOT NULL")) {
                resultSet.next();
                return resultSet.getInt(1);
            }
        }

        private ManagerLog openOperator() {
            try (ManagerLog log = ManagerLog.capture(AbstractRelationalDataOperator.class)) {
                new SQLiteDataOperator<>(faulty, Row.class);
                return log;
            }
        }

        @Test
        @DisplayName("an id assignment fails and the rollback fails: no partial assignment is stored, and the log says so")
        void failedBackfillRollbackStoresNoPartialAssignment() throws Exception {
            faulty.faults.failIdAssignment = 2;
            faulty.faults.rollbackFailures.set(1);

            ManagerLog log = openOperator();

            assertThat(rowsWithAnId()).as("rows given an id").isZero();
            assertThat(faulty.faults.events).contains("id-assignment-failed", "rollback-failed");
            assertThat(faulty.faults.afterFirstFailure()).doesNotContain("commit");
            List<String> afterRollback = new ArrayList<>(faulty.faults.events.subList(
                    faulty.faults.events.indexOf("rollback-failed") + 1, faulty.faults.events.size()));
            assertThat(afterRollback).as("calls after the failed rollback").doesNotContain("setAutoCommit(true)");
            assertThat(log.messages(Level.SEVERE)).singleElement().asString()
                    .contains(NOTHING_CHANGED).doesNotContain(MAY_BE_STORED);
        }

        @Test
        @DisplayName("the commit fails and the rollback succeeds: the log says that nothing was changed")
        void failedCommitThatIsRolledBackChangedNothing() throws Exception {
            faulty.faults.commitFailures.set(1);

            ManagerLog log = openOperator();

            assertThat(rowsWithAnId()).isZero();
            assertThat(faulty.faults.events).containsSubsequence("commit-failed", "rollback", "setAutoCommit(true)");
            assertThat(log.messages(Level.SEVERE)).singleElement().asString()
                    .contains(NOTHING_CHANGED).doesNotContain(MAY_BE_STORED);
        }

        @Test
        @DisplayName("the commit and the rollback fail: the log says that the ids may already be stored (#1972)")
        void failedCommitAndRollbackIsReportedAsUnknown() {
            faulty.faults.commitFailures.set(1);
            faulty.faults.rollbackFailures.set(1);

            ManagerLog log = openOperator();

            assertThat(faulty.faults.events).containsSubsequence("commit-failed", "rollback-failed", "close")
                    .doesNotContain("setAutoCommit(true)");
            assertThat(log.messages(Level.SEVERE)).singleElement().asString()
                    .contains("tfp_row", MAY_BE_STORED, "The next start checks again").doesNotContain(NOTHING_CHANGED);
        }

        @Test
        @DisplayName("auto-commit cannot be restored after the commit: the repair is reported as done (#1972)")
        void failedAutoCommitRestoreStillReportsTheStoredIds() throws Exception {
            faulty.faults.autoCommitRestoreFailures.set(1);

            ManagerLog log = openOperator();

            assertThat(rowsWithAnId()).isEqualTo(3);
            assertThat(log.messages(Level.SEVERE)).isEmpty();
            assertThat(log.messages(Level.INFO)).singleElement().asString()
                    .startsWith("Assigned an id to 3 row(s) of table 'tfp_row'");
            assertThat(log.messages(Level.WARNING)).singleElement().asString()
                    .contains("Failed to restore auto-commit", "tfp_row", "discarding the connection");
            assertThat(faulty.faults.events).containsSubsequence("commit", "auto-commit-restore-failed");
            assertThat(faulty.faults.afterFirstFailure()).as("the discarded connection is closed once")
                    .containsExactly("close");
        }
    }

    @Nested
    @DisplayName("controls")
    class Controls {

        @Test
        @DisplayName("no injected failure: an exception rolls back; a success commits, restores auto-commit and closes")
        void withoutFailuresAsBefore() throws Exception {
            for (Backend backend : backends(false)) {
                Throwable thrown = catchThrowable(() -> backend.operator.transaction((Callable<Object>) () -> {
                    backend.operator.insert(new Row("r1", "written"));
                    throw new IllegalStateException("action failed");
                }));
                assertThat(thrown).as(backend.label).isInstanceOf(IllegalStateException.class);
                assertThat(backend.rows()).as(backend.label).isZero();
                List<String> afterRollback = new ArrayList<>(backend.faulty.faults.events.subList(
                        backend.faulty.faults.events.indexOf("rollback"), backend.faulty.faults.events.size()));
                assertThat(afterRollback).as(backend.label).containsSubsequence("rollback", "setAutoCommit(true)", "close");

                backend.faulty.faults.events.clear();
                backend.operator.transaction((Callable<Object>) () -> {
                    backend.operator.insert(new Row("r2", "kept"));
                    return null;
                });
                assertThat(backend.rows()).as(backend.label).isEqualTo(1);
                assertThat(backend.faulty.faults.events).as(backend.label)
                        .containsSubsequence("setAutoCommit(false)", "commit", "setAutoCommit(true)", "close");
            }
        }

        @Test
        @DisplayName("with a pool and no failure, a transaction leaves zero active connections")
        void pooledWithoutFailures() throws Exception {
            for (Backend backend : backends(true)) {
                backend.operator.transaction((Callable<Object>) () -> {
                    backend.operator.insert(new Row("r1", "kept"));
                    return null;
                });
                assertThat(backend.rows()).as(backend.label).isEqualTo(1);
                assertThat(backend.pool.getHikariPoolMXBean().getActiveConnections()).as(backend.label).isZero();
            }
        }

        @Test
        @DisplayName("@Transactional already rolls back on an Error, on a real H2 data source")
        void transactionalRollsBackOnError() throws Throwable {
            Backend backend = mysql(false);
            TransactionInterceptor interceptor = new TransactionInterceptor(backend.manager);
            Method method = Service.class.getMethod("write");
            TestError error = new TestError("out of something");
            MethodInvocation invocation = new MethodInvocation() {
                @Override
                public Object getTarget() {
                    return new Service();
                }

                @Override
                public Method getMethod() {
                    return method;
                }

                @Override
                public Object[] getArguments() {
                    return new Object[0];
                }

                @Override
                public Object proceed() {
                    backend.operator.insert(new Row("r1", "written"));
                    throw error;
                }
            };

            Throwable thrown = catchThrowable(() -> interceptor.invoke(invocation));

            assertThat(thrown).isSameAs(error);
            assertThat(backend.rows()).isZero();
            assertThat(backend.manager.hasActiveTransaction()).isFalse();
        }
    }

    /** A {@code @Transactional} method for the interceptor control. */
    public static class Service {
        @Transactional
        public void write() {
            // the invocation above stands in for the body
        }
    }
}
