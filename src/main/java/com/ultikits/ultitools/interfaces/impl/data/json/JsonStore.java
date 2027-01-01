package com.ultikits.ultitools.interfaces.impl.data.json;

import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.logging.Level;

import com.google.common.base.Equivalence;
import com.google.common.collect.MapMaker;
import com.ultikits.ultitools.exceptions.DataAccessException;
import com.ultikits.ultitools.exceptions.ErrorCode;
import com.ultikits.ultitools.scheduling.Ticks;
import com.ultikits.ultitools.scheduling.internal.FrameworkScheduling;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.annotations.Table;
import com.ultikits.ultitools.interfaces.Cached;
import com.ultikits.ultitools.interfaces.DataOperator;
import com.ultikits.ultitools.interfaces.DataStore;
import com.ultikits.ultitools.interfaces.impl.data.StoredData;
import com.ultikits.ultitools.manager.ManagerKeys;
import com.ultikits.ultitools.manager.DataScope;
import com.ultikits.ultitools.manager.DataStoreManager;
import com.ultikits.ultitools.manager.JsonTransactionManager;
import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.text.internal.FrameworkMessages;
import com.ultikits.ultitools.utils.ReflectionUtil;
import org.jetbrains.annotations.ApiStatus;

/**
 * Json Data store.
 * <p>
 * The operator cache is keyed by (requesting identity, entity class), not by entity class alone
 * -- two callers resolving to two different identities (two plugins on the plugin path, or two
 * data folders on the external {@code File} path) never share a {@link DataOperator} instance
 * (SILENT-04). Not {@code static}: {@code DataStoreManager} registers exactly one {@code
 * JsonStore} instance, and instance scoping is what stops the cache from outliving a {@code
 * /reload}.
 *
 * @author wisdomme
 * @version 1.0.0
 */
public class JsonStore implements DataStore {

    /**
     * Operator cache, keyed by (requesting identity, entity class). Not static -- see class
     * javadoc.
     */
    private final Map<OperatorKey, Cached> dataOperatorMap = new ConcurrentHashMap<>();
    private static boolean schedulerInitialized;
    /** Guarded by the class monitor, independently of successful scheduler registration. */
    private static boolean negativeFlushRateWarned;

    private final String storeLocation;

    // Keep no reference from a value back to a host. A replacement has its own weak identity key.
    private final Map<DataScope, Location> locations = new MapMaker().weakKeys().makeMap();

    private record Location(String identity, Path root, StoredData data) {
        String table(Class<?> entity) {
            return root + File.separator + ReflectionUtil.getAnnotation(entity, Table.class).value();
        }
    }

    /**
     * Per-identity {@link JsonTransactionManager}, one per requesting identity -- the same
     * identity {@link #dataOperatorMap} already keys by -- shared by every {@link
     * SimpleJsonDataOperator} this store hands out for that identity (02-05, D-03). Each manager
     * holds the identity's {@link JsonIdentity}: its journal, commit gate and operators. Not
     * static, same reasoning as {@link #dataOperatorMap}.
     */
    private final Map<String, JsonTransactionManager> transactionManagers = new ConcurrentHashMap<>();

    /** Whose data this store has opened, by identity. */
    private final Map<String, StoredData> used = new ConcurrentHashMap<>();
    private volatile Consumer<StoredData> beforeOpening = data -> { };

    /**
     * The table write locks of every operator this store hands out, across every identity: one
     * lock table, so a thread waiting for one plugin's table while holding another's is visible to
     * the same wait bookkeeping.
     */
    private final JsonLockTable lockTable = new JsonLockTable();

    private static final long FIRST_LOAD_ROUND_NANOS = TimeUnit.MILLISECONDS.toNanos(50);

    /**
     * Initialize the flush scheduler. Called lazily when first JsonStore is created.
     * This avoids static initializer issues in test environments.
     * <p>
     * The periodic flush task is registered at most once per JVM. In production there is exactly
     * one {@code JsonStore} instance, so the task flushes that instance's own cache, not a shared
     * static one. A negative {@code datasource.flushRate} logs one startup warning per JVM and
     * starts no periodic flush; the shutdown checkpoint ({@link #destroyAllOperators()}) still runs.
     */
    private void initScheduler() {
        synchronized (JsonStore.class) {
            if (schedulerInitialized) {
                return;
            }
            try {
                UltiTools plugin = UltiTools.getInstance();
                int flushRate = plugin.getConfig().getInt("datasource.flushRate");
                if (flushRate < 0) {
                    if (!negativeFlushRateWarned) {
                        plugin.getLogger().log(Level.WARNING, FrameworkMessages.plain(ManagerKeys.DATASTORE_FLUSH_RATE_NEGATIVE,
                                Arg.string("value", Integer.toString(flushRate))));
                        negativeFlushRateWarned = true;
                    }
                    return;
                }
                flushRate = flushRate == 0 ? 10 : flushRate;
                FrameworkScheduling.scheduler().async().runRepeating(
                        Ticks.of(20), Ticks.of(20L * flushRate), handle -> flushAllCaches());
                schedulerInitialized = true;
            } catch (Exception e) {
                // Keep scheduler setup best-effort: the framework instance or scheduler can
                // be unavailable outside a running server, as in tests.
            }
        }
    }

    /**
     * The periodic flush: runs one checkpoint per identity ({@link JsonIdentity#checkpoint()}),
     * writing every entry of that plugin changed since its last checkpoint through one checkpoint
     * record. An identity whose checkpoint
     * fails keeps its changed entries pending and does not stop the others; the first failure is
     * rethrown afterwards with the rest suppressed. The first VirtualMachineError takes precedence.
     * An identity whose files are held, for example by {@link #snapshot}, waits for the next round, so that the others
     * do not have to wait with it.
     */
    void flushAllCaches() {
        checkpointEveryIdentity(false);
    }

    private void checkpointEveryIdentity(boolean wait) {
        Throwable failure = null;
        boolean fatalSeen = false;
        for (JsonTransactionManager manager : transactionManagers.values()) {
            try {
                JsonIdentity identity = manager.journalIdentity();
                if (wait) {
                    identity.checkpoint();
                } else if (identity.checkpointMutex().tryLock()) {
                    try {
                        identity.checkpoint();
                    } finally {
                        identity.checkpointMutex().unlock();
                    }
                }
            } catch (VirtualMachineError fatal) {
                failure = fatalSeen ? keepFirst(failure, fatal) : keepFirst(fatal, failure);
                fatalSeen = true;
            } catch (RuntimeException | Error e) {
                failure = keepFirst(failure, e);
            }
        }
        if (failure instanceof Error error) {
            throw error;
        }
        if (failure instanceof RuntimeException exception) {
            throw exception;
        }
    }

    private static Throwable keepFirst(Throwable first, Throwable next) {
        if (first == null) {
            return next;
        }
        // Self-suppression depends on identity, even if a store overrides exception equality.
        if (next != null && !Equivalence.identity().equivalent(first, next)) {
            first.addSuppressed(next);
        }
        return first;
    }

    /**
     * Get the number of registered data operators. Used for testing.
     */
    int getDataOperatorCount() {
        return dataOperatorMap.size();
    }

    /**
     * Test seam: sets the default upper bound of one table-lock wait for every operator of this
     * store (5 seconds unless set).
     *
     * @param millis the bound in milliseconds
     */
    void setLockWaitBoundMillis(long millis) {
        lockTable.setDefaultWaitMillis(millis);
    }

    /**
     * Reset the scheduler state. Used for testing.
     */
    void resetSchedulerState() {
        synchronized (JsonStore.class) {
            schedulerInitialized = false;
            negativeFlushRateWarned = false;
        }
    }

    public JsonStore(String storeLocation) {
        initScheduler();
        DataStoreManager.register(this);
        this.storeLocation = storeLocation;
    }

    /** Operator and transaction wiring must agree on the identity and its journal root. */
    @Override
    public <T extends BaseDataEntity<String>> DataOperator<T> getOperatorUnchecked(DataScope scope, Class<T> dataEntity) {
        ensureTableAnnotation(dataEntity);
        return getOperatorForIdentity(locationFor(scope), dataEntity);
    }

    /**
     * Operator-construction body for {@link #getOperatorUnchecked(DataScope, Class)}, once
     * ownership and the {@code @Table} annotation have already been established. Single-sourced so the operator cache (keyed by (identity, entity)) and the {@code
     * transactionManagerFor(...)} wiring are each written in exactly one place.
     * <p>
     * Recovers the identity's journal before its first operator is constructed, so no table of
     * the identity is ever read before its committed records are applied. A refused recovery (a
     * damaged record, question 8 option A) fails this request and every later one for the same
     * identity, until a request finds the journal recoverable; other identities are unaffected.
     */
    @SuppressWarnings("unchecked")
    private <T extends BaseDataEntity<String>> DataOperator<T> getOperatorForIdentity(
            Location location, Class<T> dataEntity) {
        JsonTransactionManager manager = transactionManagerFor(location.identity(), location.root());
        // A second caller for the same data waits until the first has saved it.
        used.computeIfAbsent(location.identity(), identity -> {
            beforeOpening.accept(location.data());
            return location.data();
        });
        manager.journalIdentity().recoverOnce();
        return (SimpleJsonDataOperator<T>) open(location, dataEntity, manager);
    }

    /**
     * Finds the operator of {@code dataEntity}, or opens its table for one more class. With the table lock, no write
     * or transaction of another thread is unfinished. A later class also takes the checkpoint mutex: the files and the
     * marks of the changed rows stay as they are while it reads both. Nothing is loaded inside the operator cache,
     * which would hold up other tables.
     */
    private <T extends BaseDataEntity<String>> Cached open(
            Location location, Class<T> dataEntity, JsonTransactionManager manager) {
        OperatorKey key = new OperatorKey(location.identity(), dataEntity);
        JsonIdentity identity = manager.journalIdentity();
        JsonTable table = identity.table(identity.tableName(location.table(dataEntity)));
        Cached cached = dataOperatorMap.get(key);
        while (cached == null) {
            // Another thread can still load the table, and then lock it again at once. Ask the cache in short rounds.
            boolean opened = table.opened;
            long deadline = opened ? lockTable.defaultDeadlineNanos() : System.nanoTime() + FIRST_LOAD_ROUND_NANOS;
            try {
                lockTable.acquire(table, deadline);
            } catch (DataAccessException failedWait) {
                cached = dataOperatorMap.get(key);
                if (System.nanoTime() - deadline < 0L) {
                    // A deadlock or an interrupt, not a timeout.
                    throw failedWait;
                }
                if (cached == null && opened) {
                    // A diagnostic shows the innermost coded message, so the cause has no code.
                    throw new DataAccessException(ErrorCode.TRANSACTION_FAILED, "JSON table '" + table.name
                            + "' could not be opened: another copy of this module, usually the running version, has a"
                            + " transaction open on it. The running version keeps working. Try the update again later"
                            + " or restart the server.", new TimeoutException(failedWait.getMessage()));
                }
                continue;
            }
            try {
                cached = dataOperatorMap.get(key);
                if (cached == null) {
                    cached = load(location.table(dataEntity), dataEntity, manager, table.opened);
                    dataOperatorMap.put(key, cached);
                }
            } finally {
                lockTable.release(table);
            }
        }
        return cached;
    }

    private <T extends BaseDataEntity<String>> Cached load(
            String directory, Class<T> dataEntity, JsonTransactionManager manager, boolean later) {
        if (!later) {
            return new SimpleJsonDataOperator<>(directory, dataEntity, manager, lockTable);
        }
        ReentrantLock mutex = manager.journalIdentity().checkpointMutex();
        mutex.lock();
        try {
            return new SimpleJsonDataOperator<>(directory, dataEntity, manager, lockTable);
        } finally {
            mutex.unlock();
        }
    }

    private static void ensureTableAnnotation(Class<?> dataEntity) {
        if (!dataEntity.isAnnotationPresent(Table.class)) {
            throw new IllegalArgumentException("No @Table annotation is present on: " + dataEntity.getName());
        }
    }

    private static Location location(String identity, Path root, DataScope scope, boolean internal) {
        return new Location(identity, root, new StoredData(scope.getPluginName(), scope.getVersion(), internal,
                root.toAbsolutePath().normalize()));
    }

    private Location locationFor(DataScope scope) {
        return locations.computeIfAbsent(scope, token -> {
            UltiTools instance = UltiTools.getInstance();
            File core = instance == null ? null : instance.getDataFolder();
            File folder = token.getDataFolder();
            String canonical = canonicalPath(folder);
            if (core != null && Objects.equals(canonical, canonicalPath(core))) {
                String name = token.getPluginName();
                return location(name, Paths.get(storeLocation, name), token, true);
            }
            return location(canonical, Paths.get(folder.getAbsolutePath(), "data"), token, false);
        });
    }

    /**
     * Resolves (creating on first use) the {@link JsonTransactionManager} for {@code scope},
     * giving the JSON backend a real {@link com.ultikits.ultitools.interfaces.TransactionManager}
     * so {@code @Transactional} is no longer refused on {@code datasource.type: json} (02-05,
     * D-03). Called by {@code PluginHostWiring.wireJsonTransactional}, a different package -- public
     * for that reason, even though it is not part of the officially-extensible {@link DataStore}
     * contract; the staging, table locking and journaling it drives stay package-private in this
     * package, on {@link SimpleJsonDataOperator}, {@link JsonTransaction}, {@link JsonIdentity} and
     * this store's lock table.
     * <p>
     * Shares one instance with every {@link SimpleJsonDataOperator} {@link #getOperator} hands
     * out for the same identity, so a single {@code @Transactional} method's writes across
     * several of that plugin's entities are governed by the same transaction: staged until the
     * outermost commit and invisible to other threads until then; made durable at commit by one
     * journal record, forced to disk before the commit returns; then applied to every table so
     * other threads see them at one instant. Each table a transaction writes is locked against
     * other writers until it ends. The record is replayed at the next start if the server stops
     * before the next flush, before any of the plugin's tables is read.
     *
     * @param scope the identity token minted for the caller
     * @return this store's manager for that caller's identity
     */
    public JsonTransactionManager transactionManagerFor(DataScope scope) {
        Location location = locationFor(scope);
        return transactionManagerFor(location.identity(), location.root());
    }

    private JsonTransactionManager transactionManagerFor(String identity, Path root) {
        return transactionManagers.computeIfAbsent(identity,
                key -> new JsonTransactionManager(JsonIdentity.atRoot(key, root)));
    }

    /**
     * Resolves the existing data and replays any committed journal before probing step history.
     * @since 7.17.0
     */
    @ApiStatus.Internal
    @ApiStatus.Experimental
    public StoredData dataForSteps(DataScope scope, boolean recover) {
        Location location = locationFor(scope);
        if (recover) {
            transactionManagerFor(location.identity(), location.root()).journalIdentity().recoverOnce();
        }
        return location.data();
    }

    /** The data that this store has opened since the server started, or tried to open. No other folder is its own. */
    @ApiStatus.Internal
    public List<StoredData> usedFiles() {
        return List.copyOf(used.values());
    }

    /** Sets what runs before this store opens the data of an owner for the first time; that use waits for it. */
    @ApiStatus.Internal
    public void beforeOpening(Consumer<StoredData> action) {
        beforeOpening = action;
    }

    /**
     * Copies all tables of one owner into the zip file {@code target}, as of one instant, and checks the copy. Works
     * with or without an open table, and replays a journal that a crash left, as the first use of a table does. An
     * external plugin can keep folders of its own beside its tables. They are copied too, but only the files of tables
     * that this store has opened are reported as unreadable.
     *
     * @param data    from {@link #usedFiles()} or {@link #beforeOpening}
     * @param target  the new file
     * @param stopped ends the copy with a {@link java.util.concurrent.CancellationException} when it turns true
     * @return the rows of each table, and the files that cannot be read as JSON
     * @throws DataAccessException if the data cannot be read or flushed
     * @throws IOException         if {@code target} cannot be written
     */
    @ApiStatus.Internal
    public JsonSnapshot.Copy snapshot(StoredData data, Path target, BooleanSupplier stopped) throws IOException {
        // The same identity as in locationFor.
        String identity = data.internal() ? data.plugin() : canonicalPath(data.path().getParent().toFile());
        JsonIdentity journal = transactionManagerFor(identity, data.path()).journalIdentity();
        return JsonSnapshot.copy(journal, target, table -> data.internal() || journal.isOpen(table), stopped);
    }

    private static String canonicalPath(File dataFolder) {
        if (dataFolder == null) {
            return null;
        }
        try {
            return dataFolder.getCanonicalPath();
        } catch (IOException e) {
            return dataFolder.getAbsolutePath();
        }
    }

    /**
     * {@inheritDoc}
     * <p>
     * Runs one final checkpoint per identity, as {@link #flushAllCaches()} does.
     */
    @Override
    public void destroyAllOperators() {
        locations.clear();
        checkpointEveryIdentity(true);
    }

    @Override
    public String getStoreType() {
        return "json";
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
