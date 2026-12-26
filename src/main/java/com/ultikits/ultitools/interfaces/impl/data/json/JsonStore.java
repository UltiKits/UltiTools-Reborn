package com.ultikits.ultitools.interfaces.impl.data.json;

import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.jetbrains.annotations.ApiStatus;

import com.google.common.base.Equivalence;
import com.google.common.collect.MapMaker;
import com.ultikits.ultitools.scheduling.Ticks;
import com.ultikits.ultitools.scheduling.internal.FrameworkScheduling;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.annotations.Table;
import com.ultikits.ultitools.exceptions.DataAccessException;
import com.ultikits.ultitools.interfaces.Cached;
import com.ultikits.ultitools.interfaces.DataOperator;
import com.ultikits.ultitools.interfaces.DataStore;
import com.ultikits.ultitools.manager.ManagerKeys;
import com.ultikits.ultitools.manager.DataScope;
import com.ultikits.ultitools.manager.DataStoreManager;
import com.ultikits.ultitools.manager.JsonTransactionManager;
import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.text.internal.FrameworkMessages;
import com.ultikits.ultitools.utils.ReflectionUtil;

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

    private static final Logger LOGGER = Logger.getLogger(JsonStore.class.getName());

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

    private record Location(String identity, Path root) {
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

    /**
     * The table write locks of every operator this store hands out, across every identity: one
     * lock table, so a thread waiting for one plugin's table while holding another's is visible to
     * the same wait bookkeeping.
     */
    private final JsonLockTable lockTable = new JsonLockTable();

    /** The replacements of module copies that are running, the latest first. */
    private final List<Replacement> replacements = new CopyOnWriteArrayList<>();

    /**
     * A module copy that is being replaced, from before the newer one opens a table until that has started or failed.
     *
     * @param older    the older copy's scope, compared by identity: the newer copy's can be equal
     * @param location where the older copy's tables are
     * @param newer    the entity classes that the newer copy has asked for
     * @param merges   the tables that both have open, guarded by the identity's checkpoint mutex
     */
    private record Replacement(DataScope older, Location location, Set<Class<?>> newer, List<JsonTableMerge> merges) { }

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
     */
    void flushAllCaches() {
        checkpointEveryIdentity();
    }

    private void checkpointEveryIdentity() {
        Throwable failure = null;
        boolean fatalSeen = false;
        for (JsonTransactionManager manager : transactionManagers.values()) {
            try {
                JsonIdentity identity = manager.journalIdentity();
                identity.checkpoint();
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
        return getOperatorForIdentity(scope, locationFor(scope), dataEntity);
    }

    /**
     * Starts the replacement of a module copy by a newer one that has not opened a table yet. The tables that both
     * open from here on are merged when it ends. Framework-internal.
     *
     * @param older the scope of the copy to replace
     * @return ends the replacement: {@code true} merges the tables once the older copy is unloaded, {@code false} only
     *         forgets them because the newer copy did not start. Only the first call counts.
     */
    @ApiStatus.Internal
    public Consumer<Boolean> beginReplacement(DataScope older) {
        Replacement replacement = new Replacement(older, locationFor(older), ConcurrentHashMap.newKeySet(), new ArrayList<>());
        replacements.addFirst(replacement);
        return replaced -> {
            if (!replaced) {
                replacements.remove(replacement);
            } else if (replacements.contains(replacement)) {
                endReplacement(replacement);
            }
        };
    }

    /** Retires the operators of the older copy and merges what it stored into the newer copy's. */
    private void endReplacement(Replacement replacement) {
        String name = replacement.location.identity();
        JsonIdentity identity = transactionManagerFor(name, replacement.location.root()).journalIdentity();
        List<SimpleJsonDataOperator<?>> retired = new ArrayList<>();
        // With the mutex, no table is half open; with the gate, no write is half done.
        identity.checkpointMutex().lock();
        try {
            replacements.remove(replacement);
            Set<Class<?>> leaving = new HashSet<>(replacement.older.getOwnedEntities());
            leaving.removeAll(replacement.newer); // A class both use: they come from one class loader.
            leaving.stream().map(type -> dataOperatorMap.remove(new OperatorKey(name, type))).filter(Objects::nonNull)
                    .forEach(operator -> retired.add((SimpleJsonDataOperator<?>) operator));
            identity.commitGate().writeLock().lock();
            retired.forEach(SimpleJsonDataOperator::retire);
            identity.commitGate().writeLock().unlock();
        } finally {
            identity.checkpointMutex().unlock();
        }
        replacement.merges.forEach(merge -> logFailure(name, merge::settle));
        // The changes of a table that only the retired operator has are still dirty there. Nobody can open the table
        // before a checkpoint has written them, so the operator stays registered if this one fails.
        logFailure(name, () -> {
            identity.checkpoint();
            identity.operators().removeAll(retired);
        });
    }

    @SuppressWarnings("PMD.AvoidCatchingThrowable") // Module code can fail; the other tables have to be merged.
    private static void logFailure(String name, Runnable step) {
        try {
            step.run();
        } catch (Throwable failure) {
            LOGGER.log(Level.SEVERE, failure, () -> "Could not store everything that two copies of " + name
                    + " changed while one replaced the other. Changes that are still pending are written by the next flush.");
        }
    }

    /** The running replacement whose newer copy opens tables of {@code identity} with {@code scope}, or {@code null}. */
    @SuppressWarnings("PMD.CompareObjectsWithEquals")
    private Replacement replacementBy(DataScope scope, String identity) {
        return replacements.stream().filter(each -> each.older != scope && each.location.identity().equals(identity))
                .findFirst().orElse(null);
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
            DataScope scope, Location location, Class<T> dataEntity) {
        JsonTransactionManager manager = transactionManagerFor(location.identity(), location.root());
        JsonIdentity identity = manager.journalIdentity();
        identity.recoverOnce();
        Replacement replacement = replacementBy(scope, location.identity());
        if (replacement != null) {
            replacement.newer.add(dataEntity);
        }
        OperatorKey key = new OperatorKey(location.identity(), dataEntity);
        Cached cached = dataOperatorMap.get(key);
        if (cached == null) {
            cached = replacement == null && !identity.hasRowsToWrite(location.table(dataEntity))
                    ? dataOperatorMap.computeIfAbsent(key, absent -> construct(location, dataEntity, manager))
                    : openAfterCheckpoint(scope, location, dataEntity, manager);
        }
        return (SimpleJsonDataOperator<T>) cached;
    }

    @SuppressWarnings("unchecked") // Every data entity uses String ids.
    private SimpleJsonDataOperator<?> construct(Location location, Class<?> type, JsonTransactionManager manager) {
        return new SimpleJsonDataOperator<>(location.table(type), (Class<? extends BaseDataEntity<String>>) type, manager, lockTable);
    }

    /**
     * Opens a table whose files can be older than the rows of another operator. Table files change only while the
     * checkpoint mutex is held, because a commit writes the journal alone. So the new operator reads exactly the rows
     * that the other one had when the checkpoint captured them.
     */
    private Cached openAfterCheckpoint(DataScope scope, Location location, Class<?> type, JsonTransactionManager manager) {
        JsonIdentity identity = manager.journalIdentity();
        identity.checkpointMutex().lock();
        try {
            Replacement replacement = replacementBy(scope, location.identity());
            SimpleJsonDataOperator<?> older = replacement == null ? null : olderOperator(replacement, type, manager);
            Map<Object, Object> olderRows = new HashMap<>();
            identity.checkpoint(() -> {
                if (older != null) {
                    olderRows.putAll(older.rows());
                }
            });
            return dataOperatorMap.computeIfAbsent(new OperatorKey(location.identity(), type), absent -> {
                SimpleJsonDataOperator<?> opened = construct(location, type, manager);
                if (older != null) {
                    replacement.merges.add(new JsonTableMerge(older, olderRows, opened));
                }
                return opened;
            });
        } finally {
            identity.checkpointMutex().unlock();
        }
    }

    /**
     * The older copy's operator for the table of {@code type}, or {@code null} if it does not map that table or cannot
     * open it. Of several entity classes for the table, the one with the same name counts, else the first. Opens the
     * table if the older copy has not used it yet, because it still can.
     */
    private SimpleJsonDataOperator<?> olderOperator(Replacement replacement, Class<?> type, JsonTransactionManager manager) {
        Location location = replacement.location;
        Set<Class<?>> owned = replacement.older.getOwnedEntities();
        Optional<Class<?>> older = owned.contains(type) ? Optional.empty() : owned.stream()
                .filter(each -> each.isAnnotationPresent(Table.class) && location.table(each).equals(location.table(type)))
                .min(Comparator.<Class<?>, Boolean>comparing(each -> !each.getName().equals(type.getName()))
                        .thenComparing(Class::getName));
        try {
            return older.map(each -> (SimpleJsonDataOperator<?>) dataOperatorMap.computeIfAbsent(
                    new OperatorKey(location.identity(), each), absent -> construct(location, each, manager))).orElse(null);
        } catch (DataAccessException failure) {
            LOGGER.log(Level.WARNING, failure, () -> "The module copy that is being replaced cannot open "
                    + location.table(type) + ". What it stores there from now on can be lost.");
            return null;
        }
    }

    private static void ensureTableAnnotation(Class<?> dataEntity) {
        if (!dataEntity.isAnnotationPresent(Table.class)) {
            throw new IllegalArgumentException("No @Table annotation is present on: " + dataEntity.getName());
        }
    }

    private Location locationFor(DataScope scope) {
        return locations.computeIfAbsent(scope, token -> {
            UltiTools instance = UltiTools.getInstance();
            File core = instance == null ? null : instance.getDataFolder();
            File folder = token.getDataFolder();
            String canonical = canonicalPath(folder);
            if (core != null && Objects.equals(canonical, canonicalPath(core))) {
                String name = token.getPluginName();
                return new Location(name, Paths.get(storeLocation, name));
            }
            return new Location(canonical, Paths.get(folder.getAbsolutePath(), "data"));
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
        checkpointEveryIdentity();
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
