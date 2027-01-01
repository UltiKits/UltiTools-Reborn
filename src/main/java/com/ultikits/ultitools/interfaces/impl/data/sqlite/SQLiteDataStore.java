package com.ultikits.ultitools.interfaces.impl.data.sqlite;

import java.io.File;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;

import javax.sql.DataSource;

import org.jetbrains.annotations.ApiStatus;

import com.google.common.base.Equivalence;
import com.google.common.collect.MapMaker;
import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.annotations.Table;
import com.ultikits.ultitools.exceptions.DataAccessException;
import com.ultikits.ultitools.exceptions.ErrorCode;
import com.ultikits.ultitools.interfaces.DataOperator;
import com.ultikits.ultitools.interfaces.DataStore;
import com.ultikits.ultitools.interfaces.JdbcTransactionManager;
import com.ultikits.ultitools.interfaces.impl.data.StoredData;
import com.ultikits.ultitools.manager.DataScope;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import com.zaxxer.hikari.pool.HikariPool.PoolInitializationException;

/**
 * SQLite-backed {@link DataStore}.
 * <p>
 * A connection pool is keyed by the canonical path of the backing {@code .db} file, independent
 * of any single entity class -- two entity classes stored in the same file share exactly one
 * {@link HikariDataSource}. The operator cache is keyed by (that same file path, entity class), so
 * two callers resolving to two different files (two plugins, or the plugin path vs. the external
 * {@code File} path) never share a {@link DataOperator} instance. Neither map is {@code static}:
 * {@code DataStoreManager} registers exactly one {@code SQLiteDataStore} instance, and instance
 * scoping is what stops both maps from outliving a {@code /reload}.
 *
 * @author wisdomme
 * @since 1.0.0
 */
public class SQLiteDataStore implements DataStore {

    private static final Logger LOGGER = Logger.getLogger(SQLiteDataStore.class.getName());

    // Shutdown excludes cache updates, never table creation or backfill.
    private final ReentrantReadWriteLock lifecycle = new ReentrantReadWriteLock();
    private boolean closed;
    private final String synchronous = configuredSync();
    // Keys use object identity. A replacement gets a new scope even for an equal name and folder.
    // Values never reference the scope or its entity classes, so unload can release the key.
    private final Map<DataScope, String> paths = new MapMaker().weakKeys().makeMap();
    /** Whose data is in which file, by canonical path; the newest scope wins. */
    private final Map<String, StoredData> files = new ConcurrentHashMap<>();
    /** The files this store has opened or tried to open. */
    private final Map<String, Boolean> used = new ConcurrentHashMap<>();
    private volatile Consumer<StoredData> beforeOpening = data -> { };

    private static String configuredSync() {
        UltiTools plugin = UltiTools.getInstance();
        var config = plugin == null ? null : plugin.getConfig();
        String level = config == null ? null : config.getString("sqlite.synchronous");
        return level == null ? "NORMAL" : level;
    }

    /**
     * Operator cache, keyed by (backing .db file canonical path, entity class). Not static -- see
     * class javadoc.
     */
    private final Map<OperatorKey, AtomicReference<DataOperator<?>>> dataOperatorMap = new ConcurrentHashMap<>();

    /**
     * Connection pool cache, keyed by the backing .db file's canonical path. One pool per file,
     * regardless of how many entity classes or callers resolve to it. Not static -- see class
     * javadoc.
     */
    private final Map<String, HikariDataSource> dataSourceMap = new ConcurrentHashMap<>();

    /**
     * {@link JdbcTransactionManager} cache, keyed identically to {@link #dataSourceMap} -- the
     * backing .db file's canonical path (D-02: one JDBC {@link DataSource} per file already means
     * one manager per file is "one per plugin container", since each plugin has its own file).
     * Not static -- same reload-safety reasoning as the other two maps.
     * <p>
     * This is the single seam through which BOTH {@link #transactionManagerFor(DataScope)}
     * (called by {@code PluginHostWiring.wireTransactional} for the AOP interceptor) and {@link
     * #getOperator} (below, for the operators this store returns to callers) resolve a manager
     * for the same file -- {@code computeIfAbsent} guarantees the second caller to touch a given
     * key gets back the exact instance the first one built, never a second, independent one
     * (T-02-TAM-11: two managers over one file would give a {@code @Transactional} method calling
     * {@code insertAll} two independent transactions, which is worse than no transaction at all
     * because it looks correct).
     */
    private final Map<String, JdbcTransactionManager> transactionManagerMap = new ConcurrentHashMap<>();

    @Override
    public String getStoreType() {
        return "sqlite";
    }

    /**
     * Internal, unchecked construction path (CR-01/CR-03, 02-13): {@link
     * com.ultikits.ultitools.interfaces.DataStore#getOperator(DataScope, Class)}'s default body
     * calls this only after its own {@code scope.owns(...)} check has already passed. Resolves
     * {@code scope} to the exact same {@code .db} path {@link #dbPathFor(DataScope)} already
     * derives for {@link #transactionManagerFor(DataScope)} -- internal scopes resolve to a file
     * named after the plugin, external scopes to one in the plugin's own folder -- so an internal scope never collapses onto the framework's shared
     * core folder (the regression 02-07 guarded against and CR-01 found reopened as a security
     * bypass).
     */
    @Override
    public <T extends BaseDataEntity<String>> DataOperator<T> getOperatorUnchecked(DataScope scope, Class<T> dataEntity) {
        return getOperatorForPath(dbPathFor(scope), dataEntity);
    }

    /**
     * Operator-construction body for {@link #getOperatorUnchecked(DataScope, Class)}, once
     * ownership has already been established. Single-sourced so the pool
     * cache (keyed by backing-file path), the operator cache (keyed by (path, entity)), and the
     * {@code transactionManagerFor(...)} wiring are each written in exactly one place.
     */
    @SuppressWarnings("unchecked")
    private <T extends BaseDataEntity<String>> DataOperator<T> getOperatorForPath(String dbPath, Class<T> dataEntity) {
        if (!dataEntity.isAnnotationPresent(Table.class)) {
            // GATE-05 group two (08-21): routed to the typed data-access hierarchy -- the entity
            // itself is misconfigured, not a runtime data-operation failure.
            throw new DataAccessException(ErrorCode.DATA_ENTITY_INVALID, "No Table annotation is presented!");
        }
        return (DataOperator<T>) getOrInitialize(dbPath, dataEntity);
    }

    private <T> T whileOpen(Supplier<T> action) {
        lifecycle.readLock().lock();
        try {
            if (closed) {
                throw new DataAccessException(ErrorCode.DATA_OPERATION_FAILED, "SQLite store is closed.");
            }
            return action.get();
        } finally {
            lifecycle.readLock().unlock();
        }
    }

    private <T extends BaseDataEntity<String>> DataOperator<?> getOrInitialize(String dbPath, Class<T> dataEntity) {
        OperatorKey key = new OperatorKey(dbPath, dataEntity);
        var slot = whileOpen(() -> dataOperatorMap.get(key));
        if (slot == null) {
            var pending = new AtomicReference<DataOperator<?>>();
            slot = whileOpen(() -> dataOperatorMap.putIfAbsent(key, pending));
            if (slot == null) {
                // Only the reservation owner runs DDL. Publish after transaction wiring.
                try {
                    // Only an existing manager can hold a transaction on this thread.
                    JdbcTransactionManager manager = transactionManagerMap.get(dbPath);
                    if (manager != null && manager.hasActiveTransaction()) {
                        // A rollback can undo CREATE TABLE. Never share an uncommitted schema.
                        var local = new SQLiteDataOperator<>(poolFor(dbPath), dataEntity, manager);
                        return whileOpen(() -> local);
                    }
                    var operator = new SQLiteDataOperator<>(poolFor(dbPath), dataEntity);
                    operator.setTransactionManager(transactionManagerForPath(dbPath));
                    return whileOpen(() -> {
                        pending.set(operator);
                        return operator;
                    });
                } finally {
                    if (pending.get() == null) {
                        dataOperatorMap.remove(key, pending);
                    }
                }
            }
        }
        DataOperator<?> ready = slot.get();
        if (ready == null) {
            throw new DataAccessException(ErrorCode.DATA_OPERATION_FAILED,
                    "Operator initialization in progress for " + key.entityClass.getName() + ". Retry later.");
        }
        return ready;
    }

    @Override
    public DataSource getDataSource(DataScope scope) {
        return poolFor(dbPathFor(scope));
    }

    /**
     * Resolves the same per-plugin-container {@link JdbcTransactionManager} instance {@link
     * #getOperator} wires onto the operators it hands out for {@code scope}'s own database file
     * -- the seam {@code PluginHostWiring.wireTransactional} calls to bind the AOP {@code
     * @Transactional} interceptor to it, so a module's data operators and its {@code
     * @Transactional} beans share one transaction, not two (T-02-TAM-11).
     *
     * @param scope the identity token to resolve the manager for
     * @return the shared manager for that scope's database file
     */
    public JdbcTransactionManager transactionManagerFor(DataScope scope) {
        return transactionManagerForPath(dbPathFor(scope));
    }

    /**
     * Returns the manager for {@code dbPath}, building it on first touch -- the same {@code
     * computeIfAbsent} single-construction guarantee {@link #poolFor(String)} already gives the
     * connection pool for that file.
     */
    private JdbcTransactionManager transactionManagerForPath(String dbPath) {
        return whileOpen(() -> transactionManagerMap.computeIfAbsent(dbPath,
                path -> SQLiteBusyDataSource.managerFor(() -> poolFor(path))));
    }

    /**
     * Resolves {@code scope}'s backing .db file path: the internal shape {@code
     * <core data folder>/sqliteDB/<plugin name>.db} when {@code scope} is an internal plugin's own scope (its {@code
     * dataFolder} is exactly the core framework's own data folder, {@code DataScope.forPlugin}'s
     * construction -- the same disambiguation {@code JsonStore.locationFor(DataScope)} uses, 02-05),
     * the external shape {@code <plugin's own data folder>/data.db} otherwise.
     */
    private String dbPathFor(DataScope scope) {
        String cached = paths.get(scope);
        return cached != null ? cached : whileOpen(() -> paths.computeIfAbsent(scope, this::resolvePath));
    }

    /**
     * Resolve the backing file without opening a pool or creating any directories.
     * @since 7.17.0
     */
    @ApiStatus.Internal
    @ApiStatus.Experimental
    public static File databaseFile(DataScope scope) {
        return internal(scope) ? new File(new File(scope.getDataFolder(), "sqliteDB"), scope.getPluginName() + ".db")
                : new File(scope.getDataFolder(), "data.db");
    }

    private static boolean internal(DataScope scope) {
        UltiTools ultiTools = UltiTools.getInstance();
        return ultiTools != null && ultiTools.getDataFolder() != null
                && ultiTools.getDataFolder().equals(scope.getDataFolder());
    }

    private String resolvePath(DataScope scope) {
        boolean internal = internal(scope);
        File file = databaseFile(scope);
        String path = canonicalPath(file);
        files.put(path, new StoredData(scope.getPluginName(), scope.getVersion(), internal,
                file.toPath().toAbsolutePath().normalize()));
        return path;
    }

    /**
     * Returns the pool for {@code dbPath}, building it on first touch. {@link Map#computeIfAbsent}
     * makes a concurrent first touch by two callers build exactly one pool, never two.
     *
     * @param dbPath canonical path of the backing .db file
     * @return the shared pool for that file
     */
    private HikariDataSource poolFor(String dbPath) {
        // A second caller for the same file waits until the first has saved it.
        whileOpen(() -> used.computeIfAbsent(dbPath, path -> {
            beforeOpening.accept(files.get(path));
            return true;
        }));
        return whileOpen(() -> dataSourceMap.computeIfAbsent(dbPath, path -> {
            ensureExists(new File(path).getParentFile());
            HikariConfig config = new HikariConfig();
            config.setMinimumIdle(1);
            config.setMaximumPoolSize(10);
            // The data source alone names the database file and opens its connections; Hikari
            // ignores jdbcUrl and driverClassName once a data source is set, so neither is set.
            String level = synchronous.trim();
            boolean fullSync = !"NORMAL".equalsIgnoreCase(level);
            config.setDataSource(new SQLiteBusyDataSource(path, fullSync));
            HikariDataSource pool;
            try {
                pool = new HikariDataSource(config);
            } catch (PoolInitializationException failure) {
                throw DataAccessException.connectionFailed(failure);
            }
            if (fullSync && !"FULL".equalsIgnoreCase(level)) {
                LOGGER.warning("Invalid sqlite.synchronous '" + synchronous + "' for " + path
                        + ". Expected NORMAL or FULL, using FULL.");
            }
            return pool;
        }));
    }

    /**
     * The files that this store has opened since the server started, or tried to open: a damaged one can fail. No other
     * file is this store's own, wherever it is and whatever its name.
     */
    @ApiStatus.Internal
    public List<StoredData> usedFiles() {
        return used.keySet().stream().map(files::get).toList();
    }

    /** Sets what runs before this store opens a file for the first time; that use of the file waits for it. */
    @ApiStatus.Internal
    public void beforeOpening(Consumer<StoredData> action) {
        beforeOpening = action;
    }

    private static void ensureExists(File dataFolder) {
        if (!dataFolder.exists()) {
            dataFolder.mkdirs();
        }
    }

    private static String canonicalPath(File dbFile) {
        try {
            return dbFile.getCanonicalPath();
        } catch (IOException e) {
            return dbFile.getAbsolutePath();
        }
    }

    /**
     * Attempts to close every pool and clears the store caches. Runtime exceptions alone
     * are logged so the caller can close other stores. The first Error is rethrown after
     * cleanup, with the first VirtualMachineError taking precedence.
     */
    @Override
    public void destroyAllOperators() {
        lifecycle.writeLock().lock();
        try {
            if (closed) {
                return;
            }
            closed = true;
            dataOperatorMap.clear();
            transactionManagerMap.clear();
            paths.clear();
        } finally {
            lifecycle.writeLock().unlock();
        }
        Throwable failure = null;
        String firstPath = null;
        for (Map.Entry<String, HikariDataSource> entry : dataSourceMap.entrySet()) {
            HikariDataSource pool = entry.getValue();
            try {
                if (!pool.isClosed()) {
                    pool.close();
                }
            } catch (RuntimeException | Error e) {
                if (failure == null) {
                    failure = e;
                    firstPath = entry.getKey();
                } else {
                    failure = combineCloseFailures(failure, e);
                }
            }
        }
        dataSourceMap.clear();
        if (failure instanceof Error error) {
            throw error;
        }
        if (failure != null) {
            LOGGER.log(Level.WARNING, "Failed to close SQLite connection pool for " + firstPath, failure);
        }
    }

    private static Throwable combineCloseFailures(Throwable first, Throwable next) {
        if ((next instanceof Error && first instanceof RuntimeException)
                || (next instanceof VirtualMachineError && !(first instanceof VirtualMachineError))) {
            next.addSuppressed(first);
            return next;
        }
        // Self-suppression depends on identity even when a throwable overrides equals.
        if (!Equivalence.identity().equivalent(first, next)) {
            first.addSuppressed(next);
        }
        return first;
    }

    /**
     * Composite operator-cache key: the backing .db file's canonical path plus the entity class.
     * Both {@code getOperator} overloads resolve their key through this same shape so the two
     * entry paths cannot diverge again.
     */
    private static final class OperatorKey {
        private final String dbPath;
        private final Class<?> entityClass;

        OperatorKey(String dbPath, Class<?> entityClass) {
            this.dbPath = dbPath;
            this.entityClass = entityClass;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) {
                return true;
            }
            if (!(o instanceof OperatorKey)) {
                return false;
            }
            OperatorKey that = (OperatorKey) o;
            return dbPath.equals(that.dbPath) && entityClass.equals(that.entityClass);
        }

        @Override
        public int hashCode() {
            return Objects.hash(dbPath, entityClass);
        }
    }
}
