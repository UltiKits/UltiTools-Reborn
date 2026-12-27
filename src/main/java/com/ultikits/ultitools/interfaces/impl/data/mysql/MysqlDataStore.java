package com.ultikits.ultitools.interfaces.impl.data.mysql;

import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.text.internal.FrameworkMessages;
import com.ultikits.ultitools.interfaces.impl.data.DataKeys;
import com.ultikits.ultitools.interfaces.impl.data.StoredData;

import com.google.common.collect.MapMaker;
import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.annotations.Table;
import com.ultikits.ultitools.exceptions.DataAccessException;
import com.ultikits.ultitools.exceptions.ErrorCode;
import com.ultikits.ultitools.interfaces.DataOperator;
import com.ultikits.ultitools.interfaces.DataStore;
import com.ultikits.ultitools.interfaces.JdbcTransactionManager;
import com.ultikits.ultitools.manager.DataScope;
import com.ultikits.ultitools.manager.DataSourceTransactionManager;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import lombok.Getter;

import java.io.File;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.logging.Level;
import org.jetbrains.annotations.ApiStatus;

/**
 * MySQL-backed {@link DataStore}.
 * <p>
 * There is exactly one global {@link HikariDataSource} for the whole server (constructed once
 * from {@code config.yml}'s {@code mysql.*} settings), so re-scoping does not move any MySQL data
 * -- but the operator cache below is keyed by (requesting identity, entity class), not by entity
 * class alone, so two plugins sharing an entity class no longer share one {@link DataOperator}
 * instance and cannot read each other's rows through it (SILENT-04). Neither map is {@code
 * static}: {@code DataStoreManager} registers exactly one {@code MysqlDataStore} instance.
 *
 * @author wisdomme
 * @version 1.0.0
 */
public class MysqlDataStore implements DataStore {

    // Shutdown excludes cache updates, never table creation or backfill.
    private final ReentrantReadWriteLock lifecycle = new ReentrantReadWriteLock();
    private volatile boolean closed;
    // Weak identity keys disappear with the host. Even an equal replacement scope resolves afresh.
    private final Map<DataScope, String> identities = new MapMaker().weakKeys().makeMap();

    /**
     * Operator cache, keyed by (requesting identity, entity class). Not static -- see class
     * javadoc. Deliberately not Lombok-{@code @Getter}'d -- it must stay encapsulated, unlike
     * {@link #dataSource} below which the framework already exposes.
     */
    private final Map<OperatorKey, AtomicReference<DataOperator<?>>> dataOperatorMap = new ConcurrentHashMap<>();
    @Getter
    private HikariDataSource dataSource;
    private javax.sql.DataSource guardedPool;
    /** Whose data was opened, by identity; the newest scope wins. */
    private final Map<String, StoredData> used = new ConcurrentHashMap<>();

    /**
     * {@link JdbcTransactionManager} cache, keyed by requesting identity -- one manager per
     * plugin container even though every plugin shares the one global {@link #dataSource} (D-02):
     * {@code contextHolder} is a per-instance {@code ThreadLocal} (FOUND-04), so two plugins each
     * doing a {@code @Transactional} write on MySQL must never cross transaction state, exactly
     * as {@code PluginHostWiring.wireTransactional}'s own javadoc already documents for the JDBC
     * path. Not static -- same reload-safety reasoning as {@link #dataOperatorMap}.
     * <p>
     * The single seam through which both {@link #transactionManagerFor(DataScope)} (called by
     * {@code PluginHostWiring.wireTransactional} for the AOP interceptor) and {@link #getOperator}
     * (below) resolve a manager for the same identity -- {@code computeIfAbsent} guarantees the
     * second caller gets back the exact instance the first one built (T-02-TAM-11).
     */
    private final Map<String, JdbcTransactionManager> transactionManagerMap = new ConcurrentHashMap<>();

    public MysqlDataStore() {
        var settings = UltiTools.getInstance().getConfig();
        MysqlConfig mysqlConfig = new MysqlConfig(settings);

        try {
            // Building the configuration already rejects values such as a connectionTimeout below 250.
            dataSource = new HikariDataSource(buildConfig(mysqlConfig));
            guardedPool = new MysqlAcquisitionGuard(dataSource, settings.getLong("mysql.failFastMillis", 5000), System::nanoTime);
        } catch (Exception e) {
            UltiTools.getInstance().getLogger().log(Level.SEVERE, FrameworkMessages.plain(DataKeys.DATA_MYSQL_CONNECTION_FAILED, Arg.string("error", String.valueOf(e.getMessage()))));
        }
    }

    /** Builds the pool configuration without opening a database connection. */
    static HikariConfig buildConfig(MysqlConfig mysqlConfig) {
        HikariConfig config = new HikariConfig();
        config.setJdbcUrl("jdbc:mysql://" + mysqlConfig.getHost() + ":" + mysqlConfig.getPort() + "/" + mysqlConfig.getDatabase());
        config.setUsername(mysqlConfig.getUsername());
        config.setPassword(mysqlConfig.getPassword());
        config.addDataSourceProperty("cachePrepStmts", String.valueOf(mysqlConfig.isCachePrepStmts()));
        config.addDataSourceProperty("prepStmtCacheSize", String.valueOf(mysqlConfig.getPrepStmtCacheSize()));
        config.addDataSourceProperty("prepStmtCacheSqlLimit", String.valueOf(mysqlConfig.getPrepStmtCacheSqlLimit()));
        config.addDataSourceProperty("connectTimeout", String.valueOf(mysqlConfig.getConnectTimeout()));
        config.addDataSourceProperty("socketTimeout", String.valueOf(mysqlConfig.getSocketTimeout()));
        config.setConnectionTimeout(mysqlConfig.getConnectionTimeout());
        // Hikari checks elapsed acquisition time only after validating a borrowed connection.
        // Reserve half the wait for validation, respecting Hikari's 250 ms minimum.
        config.setValidationTimeout(Math.min(config.getValidationTimeout(),
                Math.max(250L, config.getConnectionTimeout() / 2)));
        config.setKeepaliveTime(mysqlConfig.getKeepaliveTime());
        config.setMaxLifetime(mysqlConfig.getMaxLifetime());
        config.setConnectionTestQuery(mysqlConfig.getConnectionTestQuery());
        config.setMaximumPoolSize(mysqlConfig.getMaximumPoolSize());
        return config;
    }

    @Override
    public String getStoreType() {
        return "mysql";
    }

    /**
     * Internal, unchecked construction path (CR-01/CR-03, 02-13): {@link
     * com.ultikits.ultitools.interfaces.DataStore#getOperator(DataScope, Class)}'s default body
     * calls this only after its own {@code scope.owns(...)} check has already passed. Resolves
     * {@code scope} to the exact same identity {@link #identityFor(DataScope)} already derives for
     * {@link #transactionManagerFor(DataScope)} -- internal scopes resolve to the plugin's own
     * name, external scopes to the canonical data-folder path.
     */
    @Override
    public <T extends BaseDataEntity<String>> DataOperator<T> getOperatorUnchecked(DataScope scope, Class<T> dataEntity) {
        String identity = identityFor(scope);
        used.put(identity, new StoredData(scope.getPluginName(), scope.getVersion(),
                identity.equals(scope.getPluginName()), null));
        return getOperatorForIdentity(identity, dataEntity);
    }

    /** Whose data this store has opened since the server started. */
    @ApiStatus.Internal
    public List<StoredData> usedBy() {
        return List.copyOf(used.values());
    }

    /**
     * Operator-construction body for {@link #getOperatorUnchecked(DataScope, Class)}, once
     * ownership has already been established. Single-sourced so the
     * operator cache (keyed by (identity, entity)) and the {@code transactionManagerForIdentity}
     * wiring are each written in exactly one place.
     */
    @SuppressWarnings("unchecked")
    private <T extends BaseDataEntity<String>> DataOperator<T> getOperatorForIdentity(String identity, Class<T> dataEntity) {
        if (!dataEntity.isAnnotationPresent(Table.class)) {
            // GATE-05 group two (08-21): routed to the typed data-access hierarchy -- the entity
            // itself is misconfigured, not a runtime data-operation failure.
            throw new DataAccessException(ErrorCode.DATA_ENTITY_INVALID, "No Table annotation is presented!");
        }
        return (DataOperator<T>) getOrInitialize(new OperatorKey(identity, dataEntity),
                key -> {
                    MysqlDataOperator<T> operator = new MysqlDataOperator<>(guardedPool, dataEntity);
                    operator.setTransactionManager(transactionManagerForIdentity(identity));
                    return operator;
                });
    }

    private <T> T whileOpen(Supplier<T> action) {
        lifecycle.readLock().lock();
        try {
            if (closed) {
                throw new DataAccessException(ErrorCode.DATA_OPERATION_FAILED, "MySQL store is closed.");
            }
            return action.get();
        } finally {
            lifecycle.readLock().unlock();
        }
    }

    private DataOperator<?> getOrInitialize(OperatorKey key, Function<OperatorKey, DataOperator<?>> factory) {
        var slot = whileOpen(() -> dataOperatorMap.get(key));
        if (slot == null) {
            var pending = new AtomicReference<DataOperator<?>>();
            slot = whileOpen(() -> dataOperatorMap.putIfAbsent(key, pending));
            if (slot == null) {
                // Only the reservation owner runs DDL. Publish after transaction wiring.
                try {
                    DataOperator<?> operator = factory.apply(key);
                    return whileOpen(() -> {
                        pending.set(operator);
                        return operator;
                    });
                } finally {
                    if (pending.get() == null) {
                        dataOperatorMap.remove(key, pending);
                        // A late factory can have bound a manager to the already closed pool.
                        if (closed) {
                            transactionManagerMap.remove(key.identity);
                        }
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
    public javax.sql.DataSource getDataSource(DataScope scope) {
        return guardedPool;
    }

    /**
     * Resolves the same per-plugin-container {@link JdbcTransactionManager} instance {@link
     * #getOperator} wires onto the operators it hands out for {@code scope}'s own identity -- the
     * seam {@code PluginHostWiring.wireTransactional} calls to bind the AOP {@code @Transactional}
     * interceptor to it, so a module's data operators and its {@code @Transactional} beans share
     * one transaction, not two (T-02-TAM-11), despite every plugin sharing the one global {@link
     * #dataSource}.
     *
     * @param scope the identity token to resolve the manager for
     * @return the shared manager for that scope's identity
     */
    public JdbcTransactionManager transactionManagerFor(DataScope scope) {
        return whileOpen(() -> transactionManagerForIdentity(identityFor(scope)));
    }

    /**
     * Resolves {@code scope}'s operator-cache identity: the internal (plugin
     * name) shape when {@code scope} is an internal plugin's own scope (its {@code dataFolder} is
     * exactly the core framework's own data folder, {@code DataScope.forPlugin}'s construction --
     * the same disambiguation {@code JsonStore.locationFor(DataScope)} and {@code
     * SQLiteDataStore.dbPathFor(DataScope)} use, 02-05), the external (canonical folder path)
     * shape otherwise. Shared by {@link #transactionManagerFor(DataScope)} and {@link
     * #getOperatorUnchecked(DataScope, Class)} (02-13) so the two never disagree on identity.
     */
    private String identityFor(DataScope scope) {
        String cached = identities.get(scope);
        return cached != null ? cached : whileOpen(() -> identities.computeIfAbsent(scope, MysqlDataStore::resolveIdentity));
    }

    private static String resolveIdentity(DataScope scope) {
        UltiTools ultiTools = UltiTools.getInstance();
        boolean internal = ultiTools != null && ultiTools.getDataFolder() != null
                && ultiTools.getDataFolder().equals(scope.getDataFolder());
        return internal ? scope.getPluginName() : canonicalPath(scope.getDataFolder());
    }

    /**
     * Returns the manager for {@code identity}, building it on first touch.
     */
    private JdbcTransactionManager transactionManagerForIdentity(String identity) {
        return transactionManagerMap.computeIfAbsent(identity, key -> new DataSourceTransactionManager(guardedPool));
    }

    private static String canonicalPath(File dataFolder) {
        try {
            return dataFolder.getCanonicalPath();
        } catch (IOException e) {
            return dataFolder.getAbsolutePath();
        }
    }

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
            identities.clear();
        } finally {
            lifecycle.writeLock().unlock();
        }
        dataSource.close();
    }

    /**
     * Composite operator-cache key: the requesting identity (plugin name on the plugin path,
     * canonical data-folder path on the external {@code File} path) plus the entity class. Both
     * {@code getOperator} overloads resolve their key through this same shape so the two entry
     * paths cannot diverge again.
     */
    private static final class OperatorKey {
        private final String identity;
        private final Class<?> entityClass;

        OperatorKey(String identity, Class<?> entityClass) {
            this.identity = identity;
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
            return identity.equals(that.identity) && entityClass.equals(that.entityClass);
        }

        @Override
        public int hashCode() {
            return Objects.hash(identity, entityClass);
        }
    }
}
