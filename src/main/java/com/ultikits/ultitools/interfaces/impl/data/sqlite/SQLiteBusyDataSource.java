package com.ultikits.ultitools.interfaces.impl.data.sqlite;

import java.io.PrintWriter;
import java.sql.Connection;
import java.sql.ConnectionBuilder;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.sql.ShardingKeyBuilder;
import java.sql.Statement;
import java.util.Locale;
import java.util.Properties;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;

import javax.sql.DataSource;

import com.google.common.base.Suppliers;
import com.ultikits.ultitools.manager.DataSourceTransactionManager;
import com.zaxxer.hikari.HikariDataSource;

import org.sqlite.BusyHandler;
import org.sqlite.SQLiteConfig.TransactionMode;
import org.sqlite.SQLiteConnection;
import org.sqlite.SQLiteDataSource;
import org.sqlite.SQLiteErrorCode;
import org.sqlite.jdbc4.JDBC4Connection;
import org.sqlite.jdbc4.JDBC4PreparedStatement;
import org.sqlite.jdbc4.JDBC4Statement;

/** Physical SQLite connections whose busy waits use elapsed time, even under native profiling. */
final class SQLiteBusyDataSource extends SQLiteDataSource {
    private static final Logger LOGGER = Logger.getLogger(SQLiteBusyDataSource.class.getName());
    private final String address;
    // One source per canonical file. Keep the first blocking handle through deeper suspensions.
    private final ThreadLocal<Object> blocker = new ThreadLocal<>();
    private final Pause pause;
    private final boolean fullSync;
    private boolean initialized;
    private boolean wal;
    private volatile StatementInterceptor interceptor;

    @FunctionalInterface
    interface Pause {
        void sleep(long nanos) throws InterruptedException, SQLException;
    }

    SQLiteBusyDataSource(String path) {
        this(path, false);
    }

    SQLiteBusyDataSource(String path, boolean fullSync) {
        this(path, fullSync, TimeUnit.NANOSECONDS::sleep);
    }

    SQLiteBusyDataSource(String path, boolean fullSync, Pause pause) {
        this.fullSync = fullSync;
        this.pause = pause;
        // Retain the existing pool's SQLite URL and address, including its double slash.
        address = "//" + path;
        setUrl("jdbc:sqlite:" + address);
    }

    @Override
    public SQLiteConnection getConnection(String username, String password) throws SQLException {
        Properties properties = getConfig().toProperties();
        if (username != null) {
            properties.setProperty("user", username);
        }
        if (password != null) {
            properties.setProperty("pass", password);
        }
        return new BusyConnection(getUrl(), address, properties);
    }

    void intercept(StatementInterceptor newInterceptor) {
        interceptor = newInterceptor;
    }

    private <T> T intercepted(Connection connection, String sql, StatementInterceptor.Call<T> call) throws SQLException {
        StatementInterceptor current = interceptor;
        return current == null ? call.run() : current.around(connection, sql, call);
    }

    // Journal mode persists on the file. Do not try to switch it while the pool is in use.
    private synchronized void initializeJournal(SQLiteConnection connection) {
        if (initialized) {
            return;
        }
        initialized = true;
        String mode = "unknown";
        SQLException refusal = null;
        try (var statement = connection.createStatement();
             var result = statement.executeQuery("PRAGMA journal_mode=WAL")) {
            if (result.next()) {
                mode = result.getString(1).toUpperCase(Locale.ROOT);
                if ("WAL".equals(mode)) {
                    wal = true;
                    return;
                }
            }
        } catch (SQLException failure) {
            refusal = failure;
        }

        // SQLite can either return a different mode or throw while switching journals.
        try (var statement = connection.createStatement();
             var result = statement.executeQuery("PRAGMA journal_mode")) {
            if (result.next()) {
                mode = result.getString(1).toUpperCase(Locale.ROOT);
            }
        } catch (SQLException failure) {
            if (refusal == null) {
                refusal = failure;
            } else {
                refusal.addSuppressed(failure);
            }
        }
        wal = "WAL".equals(mode);
        if (!wal) {
            LOGGER.log(Level.WARNING, "Cannot enable SQLite WAL for " + address
                    + ". Continuing with journal mode " + mode + ".", refusal);
        }
    }

    // Delegate the whole DataSource contract, including unwrap for failed-transaction eviction.
    // Only successful resolution is memoized. The store owns creation and shutdown of the pool.
    static final class LazyPool implements DataSource {
        private final Supplier<HikariDataSource> lookup;

        LazyPool(Supplier<HikariDataSource> factory) {
            lookup = Suppliers.memoize(factory::get);
        }

        @Override
        public Connection getConnection() throws SQLException {
            return lookup.get().getConnection();
        }

        @Override
        public Connection getConnection(String username, String password) throws SQLException {
            return lookup.get().getConnection(username, password);
        }

        @Override
        public PrintWriter getLogWriter() throws SQLException {
            return lookup.get().getLogWriter();
        }

        @Override
        public void setLogWriter(PrintWriter writer) throws SQLException {
            lookup.get().setLogWriter(writer);
        }

        @Override
        public int getLoginTimeout() throws SQLException {
            return lookup.get().getLoginTimeout();
        }

        @Override
        public void setLoginTimeout(int seconds) throws SQLException {
            lookup.get().setLoginTimeout(seconds);
        }

        @Override
        public Logger getParentLogger() throws SQLFeatureNotSupportedException {
            return lookup.get().getParentLogger();
        }

        @Override
        public ConnectionBuilder createConnectionBuilder() throws SQLException {
            return lookup.get().createConnectionBuilder();
        }

        @Override
        public ShardingKeyBuilder createShardingKeyBuilder() throws SQLException {
            return lookup.get().createShardingKeyBuilder();
        }

        @Override
        public <T> T unwrap(Class<T> type) throws SQLException {
            return lookup.get().unwrap(type);
        }

        @Override
        public boolean isWrapperFor(Class<?> type) throws SQLException {
            return lookup.get().isWrapperFor(type);
        }

        private SQLiteBusyDataSource source() {
            return (SQLiteBusyDataSource) lookup.get().getDataSource();
        }
    }

    static DataSourceTransactionManager managerFor(Supplier<HikariDataSource> lookup) {
        var pool = new LazyPool(lookup);
        return new DataSourceTransactionManager(pool) {
            @Override
            public Object suspend() {
                if (!hasActiveTransaction() || pool.source().blocker.get() != null) {
                    return super.suspend();
                }
                boolean blocks;
                try {
                    BusyConnection connection = getConnection().unwrap(BusyConnection.class);
                    blocks = connection.blocksWrite();
                } catch (SQLException failure) {
                    throw new IllegalStateException("Cannot inspect SQLite transaction before suspension", failure);
                }
                Object handle = super.suspend();
                if (blocks) {
                    pool.source().blocker.set(handle);
                }
                return handle;
            }

            @Override
            public void resume(Object handle) {
                super.resume(handle);
                if (handle != null && handle.equals(pool.source().blocker.get())) {
                    pool.source().blocker.remove();
                }
            }
        };
    }

    private void checkWrite() throws SQLException {
        if (blocker.get() != null) {
            throw new SQLException("SQLite cannot write to this database while a suspended transaction "
                    + "on the same thread holds a conflicting lock (REQUIRES_NEW or NOT_SUPPORTED).");
        }
    }

    private enum Access { NONE, READ, WRITE }

    @FunctionalInterface
    private interface Execution<T> {
        T run() throws SQLException;
    }

    private final class BusyConnection extends JDBC4Connection {
        private boolean read;
        private boolean wrote;
        private long initialChanges;

        private BusyConnection(String url, String address, Properties properties) throws SQLException {
            super(url, address, properties);
            try {
                installHandler(getBusyTimeout());
                initializeJournal(this);
                // Unlike journal_mode, synchronous belongs to each physical connection.
                try (var statement = createStatement()) {
                    statement.execute(wal && !fullSync ? "PRAGMA synchronous=NORMAL" : "PRAGMA synchronous=FULL");
                }
            } catch (SQLException failure) {
                try {
                    close();
                } catch (SQLException closeFailure) {
                    failure.addSuppressed(closeFailure);
                }
                throw failure;
            }
        }

        @Override
        public void setAutoCommit(boolean autoCommit) throws SQLException {
            boolean begins = !autoCommit && getAutoCommit();
            boolean locks = begins && getConnectionConfig().getTransactionMode() == TransactionMode.IMMEDIATE;
            if (locks) {
                checkWrite();
            }
            if (begins) {
                wrote = false;
                initialChanges = getDatabase().total_changes();
                read = false;
            }
            super.setAutoCommit(autoCommit);
            wrote |= locks;
        }

        @Override
        public void commit() throws SQLException {
            intercepted(this, StatementInterceptor.COMMIT, () -> {
                super.commit();
                return null;
            });
        }

        @Override
        public void rollback() throws SQLException {
            intercepted(this, StatementInterceptor.ROLLBACK, () -> {
                super.rollback();
                return null;
            });
        }

        private boolean blocksWrite() throws SQLException {
            // Include statements that return changed rows through a result set.
            return wrote || getDatabase().total_changes() != initialChanges || read;
        }

        // sqlite-jdbc does not expose sqlite3_txn_state. SQLite's Transaction opcode identifies
        // access to main (P1 = 0) and distinguishes a read (P2 = 0) from a write. This matters
        // even for executeUpdate: CREATE TABLE IF NOT EXISTS only reads an existing table.
        // EXPLAIN does not run the statement. Use the driver directly to avoid recursion.
        private Access access(String sql) throws SQLException {
            if (getAutoCommit() ? blocker.get() == null : wrote) {
                return Access.NONE;
            }
            try (var statement = new JDBC4Statement(this);
                 var plan = statement.executeQuery("EXPLAIN " + sql)) {
                while (plan.next()) {
                    if ("Transaction".equals(plan.getString("opcode")) && plan.getInt("p1") == 0) {
                        return plan.getInt("p2") == 0 ? Access.READ : Access.WRITE;
                    }
                }
            } catch (SQLException failure) {
                LOGGER.log(Level.FINE, "Cannot inspect SQLite query plan", failure);
            }
            return Access.NONE;
        }

        private <T> T track(Access access, Execution<T> execution) throws SQLException {
            if (access == Access.WRITE) {
                checkWrite();
            }
            try {
                T result = execution.run();
                wrote |= access == Access.WRITE;
                read |= !wal && access == Access.READ;
                return result;
            } catch (SQLException failure) {
                // The default ABORT conflict policy undoes the statement but keeps the writer lock.
                if (failure.getErrorCode() == SQLiteErrorCode.SQLITE_CONSTRAINT.code) {
                    wrote = true;
                }
                throw failure;
            }
        }

        // SQLite can skip the busy callback on a read-to-write upgrade. Check before execution
        // and remember even a zero-row update, which takes the same lock as a matching update.
        // The driver delegates executeUpdate and executeBatch to their large-count variants.
        @Override
        public PreparedStatement prepareStatement(String sql, int type, int concurrency, int holdability)
                throws SQLException {
            checkOpen();
            checkCursor(type, concurrency, holdability);
            return new JDBC4PreparedStatement(this, sql) {
                @Override
                public ResultSet executeQuery() throws SQLException {
                    return intercepted(BusyConnection.this, sql,
                            () -> track(wal || read ? Access.NONE : access(sql), super::executeQuery));
                }

                @Override
                public boolean execute() throws SQLException {
                    return intercepted(BusyConnection.this, sql, () -> track(access(sql), super::execute));
                }

                @Override
                public long executeLargeUpdate() throws SQLException {
                    return intercepted(BusyConnection.this, sql,
                            () -> track(access(sql), super::executeLargeUpdate));
                }

                @Override
                public long[] executeLargeBatch() throws SQLException {
                    return intercepted(BusyConnection.this, sql,
                            () -> track(batchQueryCount == 0 ? Access.NONE : access(sql), super::executeLargeBatch));
                }
            };
        }

        @Override
        public Statement createStatement(int type, int concurrency, int holdability) throws SQLException {
            checkOpen();
            checkCursor(type, concurrency, holdability);
            return new JDBC4Statement(this) {
                @Override
                public ResultSet executeQuery(String sql) throws SQLException {
                    return track(wal || read ? Access.NONE : access(sql), () -> super.executeQuery(sql));
                }

                @Override
                public boolean execute(String sql) throws SQLException {
                    return track(access(sql), () -> super.execute(sql));
                }

                @Override
                public long executeLargeUpdate(String sql) throws SQLException {
                    return track(access(sql), () -> super.executeLargeUpdate(sql));
                }

                @Override
                public long[] executeLargeBatch() throws SQLException {
                    Access required = Access.NONE;
                    for (int i = 0; i < batchPos && required != Access.WRITE; i++) {
                        Access next = access((String) batch[i]);
                        if (next != Access.NONE) {
                            required = next;
                        }
                    }
                    return track(required, super::executeLargeBatch);
                }
            };
        }

        @Override
        public void setBusyTimeout(int milliseconds) throws SQLException {
            super.setBusyTimeout(milliseconds);
            // JDBC query timeouts call this before execution AND when restoring the connection.
            // Reinstall here, not merely on checkout, so neither call restores the native handler.
            installHandler(milliseconds);
        }

        private void installHandler(int milliseconds) throws SQLException {
            if (milliseconds <= 0) {
                BusyHandler.clearHandler(this);
            } else {
                BusyHandler.setHandler(this, new ElapsedBusyHandler(milliseconds));
            }
        }
    }

    private final class ElapsedBusyHandler extends BusyHandler {
        private final long budgetNanos;
        private long startedNanos;

        private ElapsedBusyHandler(int milliseconds) {
            budgetNanos = TimeUnit.MILLISECONDS.toNanos(milliseconds);
        }

        @Override
        protected int callback(int previousInvocations) throws SQLException {
            checkWrite();
            if (previousInvocations == 0) {
                startedNanos = System.nanoTime();
            }
            long remaining = budgetNanos - (System.nanoTime() - startedNanos);
            if (remaining <= 0 || Thread.currentThread().isInterrupted()) {
                return 0;
            }
            try {
                // SQLite does not queue waiters: a longer pause misses the short gaps of a writer that keeps writing.
                pause.sleep(Math.min(remaining, TimeUnit.MILLISECONDS.toNanos(1)));
                return 1;
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return 0;
            }
        }
    }
}
