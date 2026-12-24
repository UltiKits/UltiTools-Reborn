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
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.logging.Logger;

import javax.sql.DataSource;

import org.bukkit.Bukkit;
import org.bukkit.Server;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.extension.ExtendWith;
import org.sqlite.SQLiteConfig;
import org.sqlite.SQLiteDataSource;

import com.ultikits.testfixtures.commitunknown.DepositService;
import com.ultikits.testfixtures.commitunknown.DepositService.Account;
import com.ultikits.testfixtures.commitunknown.DepositService.Payment;
import com.ultikits.ultitools.utils.MockBukkitHelper;
import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.annotations.Column;
import com.ultikits.ultitools.annotations.Propagation;
import com.ultikits.ultitools.annotations.Table;
import com.ultikits.ultitools.annotations.Transactional;
import com.ultikits.ultitools.aop.MethodInvocation;
import com.ultikits.ultitools.aop.TransactionInterceptor;
import com.ultikits.ultitools.entities.ModifyResult;
import com.ultikits.ultitools.exceptions.CommitOutcomeUnknownException;
import com.ultikits.ultitools.exceptions.DataAccessException;
import com.ultikits.ultitools.exceptions.ErrorCode;
import com.ultikits.ultitools.exceptions.UnexpectedRollbackException;
import com.ultikits.ultitools.interfaces.impl.data.mysql.MysqlDataOperator;
import com.ultikits.ultitools.interfaces.impl.data.sqlite.SQLiteDataOperator;
import com.ultikits.ultitools.manager.DataSourceTransactionManager;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;

/**
 * Characterizes what a failed SQLite or MySQL commit means for the data (UltiTools-Reborn#675,
 * expected behaviour 3) and that the caller recognises it by its type (#1847).
 * <p>
 * A commit can fail in two places that look the same to the caller: before the database applied it,
 * or after (the database committed, and the acknowledgement was lost on the way back, for example a
 * MySQL connection dropped after {@code COMMIT} executed). {@code DataOperator#transaction} raises
 * the same {@link CommitOutcomeUnknownException} ({@link ErrorCode#TRANSACTION_FAILED}) for both, the
 * framework issues no second commit and never switches auto-commit on, and discarding or evicting
 * the connection cannot undo a commit the database already applied. The outcome of a failed
 * relational commit is therefore unknown to the caller; a rollback that succeeded is the confirmed
 * outcome, in which nothing is stored.
 * <p>
 * Faults are injected below the operator by a {@link DataSource} wrapper, as in
 * {@link TransactionFailurePathsTest}: its connections either refuse a commit without reaching the
 * database, or delegate the commit to the database and then throw. Rows are counted on a raw
 * connection that bypasses the wrapper. The SQLite operator runs over a real SQLite file and over an
 * H2 database file in MySQL mode, the MySQL operator over an in-memory H2 database in MySQL mode; the
 * outcome depends on where the failure happens, not on the engine. {@code MysqlOutageTest} breaks the
 * connection to a real MySQL server during the commit.
 * <br>
 * 提交失败时结果未知：数据库可能已经应用了提交、只是确认丢失；框架不重试，也不会再次提交。
 */
@DisplayName("#675 a failed SQLite or MySQL commit has an unknown outcome")
@ExtendWith(MockBukkitHelper.ServerStateExtension.class)
class CommitOutcomeUnknownTest {

    private static final String ROW_ID = "r1";

    @TempDir
    Path tempDir;

    private final List<AutoCloseable> closeables = new ArrayList<>();

    @Table("cou_row")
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

    /** What the next commit on a wrapped connection does. */
    enum CommitMode {
        /** Delegates to the database. */
        NORMAL,
        /** Throws without reaching the database: the database never sees the commit. */
        REFUSE_BEFORE_DATABASE,
        /** Delegates to the database, which applies the commit, then throws: the acknowledgement is lost. */
        APPLY_THEN_LOSE_ACKNOWLEDGEMENT
    }

    /**
     * A data source whose connections fail their next commit as {@link #nextCommit} says (once, then
     * back to {@link CommitMode#NORMAL}) and record every call of interest as
     * {@code <connection number>:<call>}, in a thread-safe list.
     */
    static final class CommitFaultDataSource implements DataSource {
        private final DataSource target;
        final AtomicReference<CommitMode> nextCommit = new AtomicReference<>(CommitMode.NORMAL);
        final List<String> events = new CopyOnWriteArrayList<>();
        private final AtomicInteger connectionNumbers = new AtomicInteger();

        CommitFaultDataSource(DataSource target) {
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
            String number = "c" + connectionNumbers.incrementAndGet();
            InvocationHandler handler = (proxy, method, args) -> {
                String name = method.getName();
                boolean noArgs = args == null || args.length == 0;
                if ("commit".equals(name)) {
                    CommitMode mode = nextCommit.getAndSet(CommitMode.NORMAL);
                    if (mode == CommitMode.REFUSE_BEFORE_DATABASE) {
                        events.add(number + ":commit-refused");
                        throw new SQLException("injected: commit refused before it reached the database");
                    }
                    Object result = invoke(connection, method, args);
                    if (mode == CommitMode.APPLY_THEN_LOSE_ACKNOWLEDGEMENT) {
                        events.add(number + ":commit-applied-acknowledgement-lost");
                        throw new SQLException("injected: commit applied, acknowledgement lost");
                    }
                    events.add(number + ":commit");
                    return result;
                }
                if ("rollback".equals(name) && noArgs) {
                    events.add(number + ":rollback");
                } else if ("setAutoCommit".equals(name)) {
                    events.add(number + ":setAutoCommit(" + args[0] + ")");
                } else if ("close".equals(name)) {
                    events.add(number + ":close");
                }
                return invoke(connection, method, args);
            };
            return (Connection) Proxy.newProxyInstance(Connection.class.getClassLoader(),
                    new Class<?>[]{Connection.class}, handler);
        }

        private static Object invoke(Object target, Method method, Object[] args) throws Throwable {
            try {
                return method.invoke(target, args);
            } catch (InvocationTargetException e) {
                throw e.getCause();
            }
        }

        /** Every commit call, successful or not. */
        long commitCalls() {
            return events.stream().filter(e -> e.contains(":commit")).count();
        }

        /** The connection whose commit failed, or {@code null}. */
        String failedCommitConnection() {
            for (String event : events) {
                if (event.endsWith(":commit-refused") || event.endsWith(":commit-applied-acknowledgement-lost")) {
                    return event.substring(0, event.indexOf(':'));
                }
            }
            return null;
        }

        /** The calls made on {@code connection} after its failed commit. */
        List<String> afterFailedCommit(String connection) {
            List<String> after = new ArrayList<>();
            boolean seen = false;
            for (String event : events) {
                if (!event.startsWith(connection + ":")) {
                    continue;
                }
                if (seen) {
                    after.add(event.substring(event.indexOf(':') + 1));
                } else if (event.endsWith(":commit-refused") || event.endsWith(":commit-applied-acknowledgement-lost")) {
                    seen = true;
                }
            }
            return after;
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

    /** One backend: the raw database, the fault wrapper over it, the manager and the operator under test. */
    final class Backend {
        final String label;
        final DataSource raw;
        final CommitFaultDataSource faulty;
        final HikariDataSource pool;
        final DataSourceTransactionManager manager;
        final AbstractRelationalDataOperator<Row> operator;

        Backend(String label, DataSource raw, boolean pooled, Function<DataSource, AbstractRelationalDataOperator<Row>> factory) {
            this.label = label;
            this.raw = raw;
            faulty = new CommitFaultDataSource(raw);
            DataSource operatorSource;
            if (pooled) {
                HikariConfig config = new HikariConfig();
                config.setDataSource(faulty);
                config.setMaximumPoolSize(1);
                config.setPoolName("cou-" + label);
                pool = new HikariDataSource(config);
                closeables.add(pool);
                operatorSource = pool;
            } else {
                pool = null;
                operatorSource = faulty;
            }
            manager = new DataSourceTransactionManager(operatorSource);
            operator = factory.apply(operatorSource);
            operator.setTransactionManager(manager);
            faulty.events.clear();
        }

        /** Whether the row with {@code id} is stored, read on a connection that bypasses the wrapper. */
        boolean stored(String id) throws SQLException {
            try (Connection connection = raw.getConnection();
                 PreparedStatement statement = connection.prepareStatement("SELECT COUNT(*) FROM cou_row WHERE `id` = ?")) {
                statement.setString(1, id);
                try (ResultSet resultSet = statement.executeQuery()) {
                    resultSet.next();
                    return resultSet.getInt(1) == 1;
                }
            }
        }

        /** Inserts one row in a transaction whose commit fails as {@code mode} says; returns what the caller got. */
        Throwable insertWithFailingCommit(CommitMode mode) {
            faulty.nextCommit.set(mode);
            return catchThrowable(() -> operator.transaction((Callable<Object>) () -> {
                operator.insert(new Row(ROW_ID, "written"));
                return null;
            }));
        }

        /** Waits for the pool's own background close of an evicted connection. */
        boolean closedWithin(String connection, long millis) throws InterruptedException {
            long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(millis);
            while (System.nanoTime() < deadline) {
                if (faulty.afterFailedCommit(connection).contains("close")) {
                    return true;
                }
                Thread.sleep(10);
            }
            return faulty.afterFailedCommit(connection).contains("close");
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

    @AfterEach
    void close() throws Exception {
        for (AutoCloseable each : closeables) {
            each.close();
        }
        closeables.clear();
    }

    private Backend sqlite(boolean pooled) {
        String url = "jdbc:h2:file:" + tempDir.resolve("sqlite-standin-" + UUID.randomUUID()).toAbsolutePath()
                + ";MODE=MySQL";
        return new Backend("sqlite-operator-on-h2" + (pooled ? "+pool1" : ""), h2(url), pooled,
                source -> new SQLiteDataOperator<>(source, Row.class));
    }

    private Backend mysql(boolean pooled) {
        String url = "jdbc:h2:mem:cou-" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1;MODE=MySQL";
        return new Backend("mysql-operator-on-h2" + (pooled ? "+pool1" : ""), h2(url), pooled,
                source -> new MysqlDataOperator<>(source, Row.class));
    }

    private Backend realSqlite(boolean pooled) {
        SQLiteConfig config = new SQLiteConfig();
        config.enforceForeignKeys(true);
        SQLiteDataSource raw = new SQLiteDataSource(config);
        raw.setUrl("jdbc:sqlite:" + tempDir.resolve("real-" + UUID.randomUUID() + ".db").toAbsolutePath());
        return new Backend("real-sqlite" + (pooled ? "+pool1" : ""), raw, pooled,
                source -> new SQLiteDataOperator<>(source, Row.class));
    }

    private static DataSource h2(String url) {
        JdbcDataSource source = new JdbcDataSource();
        source.setURL(url);
        source.setUser("sa");
        return source;
    }

    private List<Backend> backends(boolean pooled) {
        List<Backend> backends = new ArrayList<>();
        backends.add(realSqlite(pooled));
        backends.add(sqlite(pooled));
        backends.add(mysql(pooled));
        return backends;
    }

    @Test
    @DisplayName("acknowledgement lost after the database applied the commit: the row is stored, the caller gets TRANSACTION_FAILED")
    void commitAcknowledgementLostLeavesTheRowStored() throws Exception {
        for (Backend backend : backends(false)) {
            Throwable thrown = backend.insertWithFailingCommit(CommitMode.APPLY_THEN_LOSE_ACKNOWLEDGEMENT);

            assertThat(thrown).as(backend.label).isExactlyInstanceOf(CommitOutcomeUnknownException.class)
                    .hasMessageContaining("Failed to commit transaction")
                    .hasCauseInstanceOf(SQLException.class);
            assertThat(((DataAccessException) thrown).getErrorCode()).as(backend.label)
                    .isEqualTo(ErrorCode.TRANSACTION_FAILED);
            assertThat(backend.stored(ROW_ID)).as("%s: row stored although the commit failed", backend.label).isTrue();
            assertThat(backend.manager.hasActiveTransaction()).as(backend.label).isFalse();
        }
    }

    @Test
    @DisplayName("writeTransaction and a modify in it: a lost acknowledgement gives the same type, and the row is stored")
    void writeTransactionReportsALostCommitTheSameWay() throws Exception {
        // Not on H2: it does not accept the exact text comparison that modify sends to SQLite and MySQL.
        for (Backend backend : List.of(realSqlite(false), realSqlite(true))) {
            backend.operator.insert(new Row(ROW_ID, "before"));
            backend.faulty.nextCommit.set(CommitMode.APPLY_THEN_LOSE_ACKNOWLEDGEMENT);
            List<ModifyResult> seen = new ArrayList<>();

            Throwable thrown = catchThrowable(() -> backend.operator.writeTransaction(() -> {
                seen.add(backend.operator.modify(ROW_ID, row -> {
                    row.setName("after");
                    return true;
                }));
            }));

            assertThat(thrown).as(backend.label).isExactlyInstanceOf(CommitOutcomeUnknownException.class);
            assertThat(seen).as("%s: the action ran once", backend.label).containsExactly(ModifyResult.WRITTEN);
            assertThat(backend.operator.getById(ROW_ID).getName()).as(backend.label).isEqualTo("after");
            assertThat(backend.manager.hasActiveTransaction()).as(backend.label).isFalse();
        }
    }

    @Test
    @DisplayName("acknowledgement lost under a HikariCP pool of one: evicting the connection does not undo the applied commit")
    void commitAcknowledgementLostUnderAPoolLeavesTheRowStored() throws Exception {
        for (Backend backend : backends(true)) {
            Throwable thrown = backend.insertWithFailingCommit(CommitMode.APPLY_THEN_LOSE_ACKNOWLEDGEMENT);

            assertThat(thrown).as(backend.label).isExactlyInstanceOf(CommitOutcomeUnknownException.class)
                    .hasCauseInstanceOf(SQLException.class);
            assertThat(((DataAccessException) thrown).getErrorCode()).as(backend.label)
                    .isEqualTo(ErrorCode.TRANSACTION_FAILED);
            String failed = backend.faulty.failedCommitConnection();
            assertThat(failed).as(backend.label).isNotNull();
            assertThat(backend.closedWithin(failed, 5000)).as("%s: the evicted connection is closed", backend.label).isTrue();
            assertThat(backend.pool.getHikariPoolMXBean().getActiveConnections())
                    .as("%s: active connections", backend.label).isZero();
            assertThat(backend.stored(ROW_ID)).as("%s: row stored after eviction", backend.label).isTrue();
            assertThat(backend.faulty.commitCalls()).as("%s: commit calls", backend.label).isEqualTo(1);
            assertThat(backend.faulty.afterFailedCommit(failed)).as("%s: calls after the failed commit", backend.label)
                    .doesNotContain("setAutoCommit(true)", "commit");
        }
    }

    @Test
    @DisplayName("commit refused before it reached the database: the row is absent, the caller gets TRANSACTION_FAILED")
    void commitRefusedBeforeTheDatabaseLeavesNothing() throws Exception {
        for (Backend backend : backends(false)) {
            Throwable thrown = backend.insertWithFailingCommit(CommitMode.REFUSE_BEFORE_DATABASE);

            assertThat(thrown).as(backend.label).isExactlyInstanceOf(CommitOutcomeUnknownException.class)
                    .hasMessageContaining("Failed to commit transaction")
                    .hasCauseInstanceOf(SQLException.class);
            assertThat(((DataAccessException) thrown).getErrorCode()).as(backend.label)
                    .isEqualTo(ErrorCode.TRANSACTION_FAILED);
            assertThat(backend.stored(ROW_ID)).as("%s: row stored", backend.label).isFalse();
            assertThat(backend.manager.hasActiveTransaction()).as(backend.label).isFalse();
        }
    }

    @Test
    @DisplayName("the caller cannot tell the two apart: same exception type, error code, message and cause type")
    void sameFailureEitherWay() throws Exception {
        List<Backend> applied = backends(false);
        List<Backend> refused = backends(false);
        for (int i = 0; i < applied.size(); i++) {
            Backend appliedBackend = applied.get(i);
            Backend refusedBackend = refused.get(i);
            Throwable afterApply = appliedBackend.insertWithFailingCommit(CommitMode.APPLY_THEN_LOSE_ACKNOWLEDGEMENT);
            Throwable afterRefusal = refusedBackend.insertWithFailingCommit(CommitMode.REFUSE_BEFORE_DATABASE);

            assertThat(afterApply).as(appliedBackend.label).isExactlyInstanceOf(CommitOutcomeUnknownException.class);
            assertThat(afterRefusal).as(refusedBackend.label).isExactlyInstanceOf(CommitOutcomeUnknownException.class);
            assertThat(afterApply.getClass()).as(appliedBackend.label).isEqualTo(afterRefusal.getClass());
            assertThat(((DataAccessException) afterApply).getErrorCode()).as(appliedBackend.label)
                    .isEqualTo(((DataAccessException) afterRefusal).getErrorCode());
            assertThat(afterApply.getMessage()).as(appliedBackend.label).isEqualTo(afterRefusal.getMessage());
            assertThat(afterApply.getCause().getClass()).as(appliedBackend.label)
                    .isEqualTo(afterRefusal.getCause().getClass());
            // ... while the stored data differs: that difference is what the caller cannot observe.
            assertThat(appliedBackend.stored(ROW_ID)).as(appliedBackend.label).isTrue();
            assertThat(refusedBackend.stored(ROW_ID)).as(refusedBackend.label).isFalse();
        }
    }

    @Test
    @DisplayName("either way: exactly one commit call, no auto-commit switched on after it, and the connection is discarded")
    void noRetryAndNoAutoCommitAfterAFailedCommit() throws Exception {
        for (CommitMode mode : new CommitMode[]{CommitMode.APPLY_THEN_LOSE_ACKNOWLEDGEMENT, CommitMode.REFUSE_BEFORE_DATABASE}) {
            for (Backend backend : backends(false)) {
                Throwable thrown = backend.insertWithFailingCommit(mode);

                String label = backend.label + " " + mode;
                assertThat(thrown).as(label).isInstanceOf(DataAccessException.class);
                assertThat(backend.faulty.commitCalls()).as("%s: commit calls", label).isEqualTo(1);
                String failed = backend.faulty.failedCommitConnection();
                assertThat(failed).as(label).isNotNull();
                List<String> after = backend.faulty.afterFailedCommit(failed);
                assertThat(after).as("%s: calls after the failed commit", label)
                        .doesNotContain("setAutoCommit(true)", "commit")
                        .contains("close");
                assertThat(backend.manager.hasActiveTransaction()).as(label).isFalse();
            }
        }
    }

    @Test
    @DisplayName("control, the confirmed outcome: the action fails and the rollback succeeds, nothing is stored, the caller gets the action's exception")
    void actionFailureWithSuccessfulRollbackStoresNothing() throws Exception {
        for (Backend backend : backends(false)) {
            IllegalStateException boom = new IllegalStateException("action failed");

            Throwable thrown = catchThrowable(() -> backend.operator.transaction((Callable<Object>) () -> {
                backend.operator.insert(new Row(ROW_ID, "written"));
                throw boom;
            }));

            assertThat(thrown).as(backend.label).isSameAs(boom);
            assertThat(backend.stored(ROW_ID)).as("%s: row stored", backend.label).isFalse();
            assertThat(backend.faulty.events).as(backend.label).anyMatch(e -> e.endsWith(":rollback"));
            assertThat(backend.faulty.commitCalls()).as("%s: commit calls", backend.label).isZero();
            assertThat(backend.manager.hasActiveTransaction()).as(backend.label).isFalse();
        }
    }

    // ===== The type reaches the caller through every way to commit, and only through those (#1847) =====

    /** Work of a transaction. Its failures, checked ones included, reach the caller. */
    @FunctionalInterface
    interface Work {
        Object run() throws Throwable;
    }

    /** The declarations that {@link #annotated} runs work under. */
    public static class Declarations {
        @Transactional
        public void required() {
            // Only its annotation is used.
        }

        @Transactional(propagation = Propagation.REQUIRES_NEW)
        public void requiresNew() {
            // Only its annotation is used.
        }

        @Transactional(noRollbackFor = IllegalStateException.class)
        public void commitsDespiteFailure() {
            // Only its annotation is used.
        }
    }

    /** Runs {@code work} the way the framework runs a {@code @Transactional} method. */
    private static Object annotated(Backend backend, String declaration, Work work) throws Throwable {
        MethodInvocation invocation = mock(MethodInvocation.class);
        when(invocation.getMethod()).thenReturn(Declarations.class.getMethod(declaration));
        when(invocation.proceed()).thenAnswer(call -> work.run());
        return new TransactionInterceptor(backend.manager).invoke(invocation);
    }

    private static Work insert(Backend backend, String id) {
        return () -> {
            backend.operator.insert(new Row(id, "written"));
            return null;
        };
    }

    private void assertUnknownCommit(String way, Function<Backend, Work> call) throws Exception {
        for (Backend backend : backends(false)) {
            String label = backend.label + ", " + way;
            Row stored = new Row("stored", "before");
            backend.operator.insert(stored);
            Work work = call.apply(backend);
            backend.faulty.nextCommit.set(CommitMode.APPLY_THEN_LOSE_ACKNOWLEDGEMENT);

            Throwable thrown = catchThrowable(work::run);

            assertThat(thrown).as(label).isExactlyInstanceOf(CommitOutcomeUnknownException.class)
                    .hasCauseInstanceOf(SQLException.class);
            assertThat(backend.manager.hasActiveTransaction()).as(label).isFalse();
        }
    }

    @Test
    @DisplayName("#1847 every operator call that commits throws the type unchanged")
    void everyOperatorCallThatCommitsKeepsTheType() throws Exception {
        assertUnknownCommit("transaction(Runnable)", backend -> () -> {
            backend.operator.transaction((Runnable) () -> backend.operator.insert(new Row(ROW_ID, "written")));
            return null;
        });
        assertUnknownCommit("nested transaction(...)", backend -> () -> backend.operator.transaction(
                (Callable<Object>) () -> backend.operator.transaction((Callable<Object>) () -> {
                    backend.operator.insert(new Row(ROW_ID, "written"));
                    return null;
                })));
        assertUnknownCommit("insertAll", backend -> () -> {
            backend.operator.insertAll(List.of(new Row("a", "x"), new Row("b", "y")));
            return null;
        });
        assertUnknownCommit("updateAll", backend -> () -> {
            backend.operator.updateAll(List.of(new Row("stored", "after")));
            return null;
        });
        assertUnknownCommit("Query#delete()", backend -> () -> backend.operator.query().where("name").eq("before").delete());
    }

    @Test
    @DisplayName("#1847 @Transactional throws the type unchanged, also through a joined, outer or failing method")
    void transactionalMethodsKeepTheType() throws Exception {
        assertUnknownCommit("REQUIRED", backend -> () -> annotated(backend, "required", insert(backend, ROW_ID)));
        assertUnknownCommit("REQUIRED joined by REQUIRED", backend -> () -> annotated(backend, "required",
                () -> annotated(backend, "required", insert(backend, ROW_ID))));
        assertUnknownCommit("REQUIRED joined by transaction(...)", backend -> () -> annotated(backend, "required",
                () -> backend.operator.transaction((Callable<Object>) () -> {
                    backend.operator.insert(new Row(ROW_ID, "written"));
                    return null;
                })));
    }

    @Test
    @DisplayName("#1847 a body exception that still commits is attached to the failed commit")
    void commitDespiteABodyExceptionKeepsTheType() {
        for (Backend backend : backends(false)) {
            IllegalStateException body = new IllegalStateException("the body fails, its rules commit");
            backend.faulty.nextCommit.set(CommitMode.REFUSE_BEFORE_DATABASE);

            Throwable thrown = catchThrowable(() -> annotated(backend, "commitsDespiteFailure", () -> {
                backend.operator.insert(new Row(ROW_ID, "written"));
                throw body;
            }));

            assertThat(thrown).as(backend.label).isExactlyInstanceOf(CommitOutcomeUnknownException.class)
                    .hasSuppressedException(body);
        }
    }

    @Test
    @DisplayName("#1847 a failed REQUIRES_NEW commit leaves the outer transaction, which is rolled back")
    void innerTransactionsUnknownCommitLeavesTheOuterMethodUnchanged() throws Exception {
        // H2 only: SQLite allows no second writer while the outer transaction has written.
        Backend backend = mysql(false);

        Throwable thrown = catchThrowable(() -> annotated(backend, "required", () -> {
            backend.operator.insert(new Row("outer", "outer"));
            backend.faulty.nextCommit.set(CommitMode.APPLY_THEN_LOSE_ACKNOWLEDGEMENT);
            return annotated(backend, "requiresNew", insert(backend, "inner"));
        }));

        assertThat(thrown).isExactlyInstanceOf(CommitOutcomeUnknownException.class);
        assertThat(backend.stored("inner")).isTrue();
        assertThat(backend.stored("outer")).isFalse();
        assertThat(backend.manager.hasActiveTransaction()).isFalse();
    }

    @Test
    @DisplayName("#1847 failures with a known outcome do not have the type")
    void otherTransactionFailuresAreNotUnknownCommits() throws Exception {
        for (Backend backend : backends(false)) {
            backend.operator.insert(new Row(ROW_ID, "before"));

            Throwable duplicate = catchThrowable(() -> backend.operator.transaction(
                    (Runnable) () -> backend.operator.insert(new Row(ROW_ID, "duplicate"))));
            assertThat(duplicate).as("%s: a failed statement", backend.label)
                    .isInstanceOf(DataAccessException.class).isNotInstanceOf(CommitOutcomeUnknownException.class);

            Throwable markedRollbackOnly = catchThrowable(() -> backend.operator.transaction((Runnable) () ->
                    catchThrowable(() -> backend.operator.transaction((Runnable) () -> {
                        throw new IllegalStateException("the nested scope fails");
                    }))));
            assertThat(markedRollbackOnly).as("%s: a rollback-only transaction", backend.label)
                    .isExactlyInstanceOf(UnexpectedRollbackException.class);

            DataSource unreachable = mock(DataSource.class);
            when(unreachable.getConnection()).thenThrow(new SQLException("offline", "08001"));
            Throwable notBegun = catchThrowable(() -> new DataSourceTransactionManager(unreachable).begin());
            assertThat(notBegun).as("a transaction that never began").isExactlyInstanceOf(DataAccessException.class);
        }
    }

    @Test
    @DisplayName("#1847 a commit that real SQLite refuses also has the type, and stored nothing")
    void commitRefusedByRealSqliteHasTheType() throws Exception {
        Backend backend = realSqlite(false);
        try (Connection connection = backend.raw.getConnection(); var statement = connection.createStatement()) {
            statement.execute("CREATE TABLE parent (id TEXT PRIMARY KEY)");
            statement.execute("CREATE TABLE child (parent TEXT REFERENCES parent(id) DEFERRABLE INITIALLY DEFERRED)");
        }

        Throwable thrown = catchThrowable(() -> backend.operator.transaction((Callable<Object>) () -> {
            backend.operator.insert(new Row(ROW_ID, "written"));
            try (var statement = backend.manager.getConnection().createStatement()) {
                return statement.executeUpdate("INSERT INTO child VALUES ('missing')");
            }
        }));

        assertThat(thrown).isExactlyInstanceOf(CommitOutcomeUnknownException.class);
        assertThat(backend.stored(ROW_ID)).isFalse();
    }

    @Test
    @DisplayName("#1847 third-party code that repeats a payment under one id pays once, whatever the failed commit did")
    void aRepeatedPaymentIsStoredOnce() {
        for (CommitMode mode : CommitMode.values()) {
            Backend backend = realSqlite(false);
            var accounts = new SQLiteDataOperator<>(backend.faulty, Account.class);
            accounts.setTransactionManager(backend.manager);
            var payments = new SQLiteDataOperator<>(backend.faulty, Payment.class);
            payments.setTransactionManager(backend.manager);
            accounts.insert(new Account("alex", 100));
            backend.faulty.nextCommit.set(mode);

            boolean repeated = new DepositService(accounts, payments).deposit("payment-1", "alex", 50);

            assertThat(repeated).as("%s: a second attempt", mode).isEqualTo(mode != CommitMode.NORMAL);
            assertThat(accounts.getById("alex").getCash()).as("%s: cash", mode).isEqualTo(150);
            assertThat(payments.getAll()).as("%s: payments", mode).hasSize(1);
        }
    }
}
