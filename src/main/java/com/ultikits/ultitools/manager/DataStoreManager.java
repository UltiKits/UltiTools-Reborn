package com.ultikits.ultitools.manager;

import com.google.common.base.Equivalence;
import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.text.internal.FrameworkMessages;
import static com.ultikits.ultitools.manager.ManagerKeys.*;
import com.ultikits.ultitools.text.Text;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.interfaces.DataStore;
import com.ultikits.ultitools.interfaces.impl.data.json.JsonStore;
import org.bukkit.Bukkit;

import java.io.File;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.jetbrains.annotations.ApiStatus;

/**
 * Data store manager.
 */
@ApiStatus.Internal
public class DataStoreManager {
    /**
     * Registered stores by type. A {@link ConcurrentHashMap} because {@link #getDatastore(String)}
     * reads it without the writers' lock (#515): a plain {@code HashMap} read during a writer's
     * resize could miss a present key, and nothing ordered the read after the write.
     */
    private static final Map<String, DataStore> dataMap = new ConcurrentHashMap<>();

    /**
     * Register data store.
     *
     * @param dataStore Data store
     */
    public static synchronized void register(DataStore dataStore) {
        dataMap.put(dataStore.getStoreType(), dataStore);
    }

    /**
     * Unregister data store.
     *
     * @param dataStore Data store
     */
    public static synchronized void unregister(DataStore dataStore) {
        dataStore.destroyAllOperators();
        dataMap.remove(dataStore.getStoreType(), dataStore);
    }

    /**
     * Unregister all data stores.
     */
    public static void close() {
        Bukkit.getLogger().log(Level.INFO, "[UltiTools-API] Unregistering all data operators...");
        Throwable failure = null;
        boolean fatalSeen = false;
        for (DataStore dataStore : dataMap.values()) {
            try {
                dataStore.destroyAllOperators();
            } catch (VirtualMachineError fatal) {
                failure = fatalSeen ? keepFirst(failure, fatal) : keepFirst(fatal, failure);
                fatalSeen = true;
            } catch (RuntimeException | Error e) {
                failure = keepFirst(failure, e);
            }
        }
        dataMap.clear();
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
     * Get data store. If the data store does not exist, it will return the default Json store.
     *
     * @param type Data store type
     * @return Data store
     */
    public static DataStore getDatastore(String type) {
        String key = type == null ? "json" : type;
        // Each key is read once and the value read is the value returned (#515). The previous
        // version read the map up to three times per call, so a type registered when the call
        // started could be unregistered between the null check and the return, and the call
        // returned null instead of either that store or the json fallback.
        DataStore store = dataMap.get(key);
        if (store != null) {
            return store;
        }
        if ("json".equals(key)) {
            return new JsonStore(UltiTools.getInstance().getDataFolder().getAbsolutePath() + File.separator + "data");
        }
        return dataMap.get("json");
    }

    /**
     * Report at SEVERE level that the data store actually in use is not the configured one.
     * When the configured and actual types disagree, writes what config asked for, what is
     * actually in use, and why into the log.
     *
     * <p>Without a store in use the framework does not start (#2002); the report then says so, names the
     * consequence and tells how to fix it. With {@code datasource.allow-json-fallback} the server starts on json,
     * and what an operator sees is "the server came up but all the player data is gone". The INFO-level
     * "datasource: json" line in the startup banner does not explain this -- it only reports the
     * actual value, never mentioning that config asked for something else. See issue #183.
     *
     * <p>Produces no log at all when config and actual agree (including the default case where
     * {@code datasource.type} is not configured).
     *
     * @param logger         Logger to write to
     * @param configured     Configured {@code datasource.type}, may be null
     * @param mysqlEnabled   Whether {@code mysql.enable} is true
     * @param mysqlAvailable Whether the MySQL data source was actually created
     * @param actual         Store type actually in use, or {@code null} when startup is refused
     */
    public static void reportBackendSelection(Logger logger, String configured, boolean mysqlEnabled,
                                              boolean mysqlAvailable, String actual) {
        // getDatastore treats null as json -- this must use the same convention, or a server
        // that never set datasource.type would get a false degradation warning on every start.
        String requested = configured == null ? "json" : configured;
        if (requested.equals(actual)) {
            return;
        }
        Text reason;
        if ("mysql".equals(requested) && !mysqlEnabled) {
            // This branch used to produce no log at all: MysqlDataStore is never even
            // constructed, so the SEVERE line in its constructor never fires either.
            reason = Text.of(DATASTORE_REASON_MYSQL_DISABLED);
        } else if ("mysql".equals(requested) && !mysqlAvailable) {
            reason = Text.of(DATASTORE_REASON_MYSQL_FAILED);
        } else {
            reason = Text.of(DATASTORE_REASON_NO_PROVIDER);
        }
        if (actual == null) {
            logger.log(Level.SEVERE, FrameworkMessages.plain(DATASTORE_STARTUP_REFUSED,
                    Arg.string("configured", requested), Arg.text("reason", reason)));
            logger.log(Level.SEVERE, FrameworkMessages.plain(DATASTORE_STARTUP_REFUSED_EFFECT));
            logger.log(Level.SEVERE, FrameworkMessages.plain(DATASTORE_STARTUP_REFUSED_FIX));
            return;
        }
        // The type is compared literally, so a config of 'MySQL' or with stray whitespace also
        // reaches this branch -- quote the original value verbatim so case and whitespace
        // problems are visible in the log at a glance.
        logger.log(Level.SEVERE, FrameworkMessages.plain(DATASTORE_DOWNGRADED,
                Arg.string("configured", requested), Arg.string("actual", String.valueOf(actual)), Arg.text("reason", reason)));
        // The second line names only the actual backend: when the configured type is simply
        // wrong (e.g. 'postgres'), that backend never existed, so saying "it does not share data
        // with 'postgres'" would falsely imply a postgres dataset exists somewhere.
        logger.log(Level.SEVERE, FrameworkMessages.plain(DATASTORE_PLAYER_DATA_STORE, Arg.string("store", String.valueOf(actual))));
    }

}
