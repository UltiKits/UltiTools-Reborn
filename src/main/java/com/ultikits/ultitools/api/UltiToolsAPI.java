package com.ultikits.ultitools.api;

import java.lang.invoke.MethodHandles;
import java.util.ArrayList;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;

import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.ApiStatus;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.ReloadReport;
import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.commands.ReloadReplies;
import com.ultikits.ultitools.config.ConfigOwner;
import com.ultikits.ultitools.context.BeanRegistry;
import com.ultikits.ultitools.events.EventBus;
import com.ultikits.ultitools.exceptions.UltiToolsException;
import com.ultikits.ultitools.interfaces.DataOperator;
import com.ultikits.ultitools.manager.PluginManager;

/**
 * Public API for external Bukkit plugins to integrate with UltiTools framework.
 * <p>
 * Usage:
 * <pre>
 * public class MyPlugin extends JavaPlugin {
 *     public void onEnable() {
 *         UltiToolsAPI.connect(this);
 *     }
 *     public void onDisable() {
 *         UltiToolsAPI.disconnect(this);
 *     }
 * }
 * </pre>
 *
 * @since 6.2.2
 */
public final class UltiToolsAPI {
    private static final Map<JavaPlugin, ExternalPluginAdapter> adapters = new ConcurrentHashMap<>();
    private static final Set<ExternalPluginAdapter> disconnecting = ConcurrentHashMap.newKeySet();

    private UltiToolsAPI() {}

    /**
     * Connect an external Bukkit plugin to UltiTools framework.
     * Scans the plugin's package for @Service, @CmdExecutor, @EventListener, etc.
     *
     * @param plugin the external JavaPlugin to connect
     * @throws IllegalStateException if UltiTools is not loaded
     */
    public static void connect(JavaPlugin plugin) {
        connect(plugin, new Class<?>[0]);
    }

    /**
     * Connect an external Bukkit plugin to UltiTools framework, declaring entity classes that
     * legitimately live outside the plugin's own JAR (D-19) -- a shared library JAR, or a
     * multi-module build's common artifact. The plugin's own JAR is always scanned for
     * {@code @Table} classes automatically; {@code additionalEntities} is additive to that scan,
     * not a replacement for it. The single-argument {@link #connect(JavaPlugin)} overload is
     * unchanged and delegates here with an empty array.
     * <p>
     * <b>{@code additionalEntities} is validated, not trusted (02-14).</b> Each class must live on
     * {@code plugin}'s own classpath -- either its own JAR, or a jar/module not already known to
     * belong to a different, currently-loaded plugin. A class that structurally belongs to a
     * DIFFERENT plugin (its own JAR, or one already recorded as owned by another plugin) is
     * refused with an {@link IllegalStateException} wrapping a
     * {@code com.ultikits.ultitools.exceptions.PluginModuleException}, and no partial registration
     * is left behind -- {@code additionalEntities} cannot be used to obtain a working
     * {@link DataOperator} for another plugin's entity, only to declare entities this plugin
     * genuinely owns but does not package.
     *
     * @param plugin            the external JavaPlugin to connect
     * @param additionalEntities entity classes owned by this plugin that live outside its own JAR
     * @throws IllegalStateException if UltiTools is not loaded, or if an entity in
     *                                {@code additionalEntities} does not live on {@code plugin}'s
     *                                own classpath (02-14)
     * @since 6.3.0
     */
    public static void connect(JavaPlugin plugin, Class<?>... additionalEntities) {
        UltiTools instance = UltiTools.getInstance();
        if (instance == null) {
            var source = UltiTools.class.getProtectionDomain().getCodeSource();
            if (plugin != null && source != null && source.getLocation() != null
                    && source.equals(plugin.getClass().getProtectionDomain().getCodeSource())) {
                throw new IllegalStateException("UltiTools is not loaded! Your plugin JAR bundles UltiTools-API. "
                        + "Use provided (Maven) or compileOnly (Gradle) and install UltiTools separately.");
            }
            throw new IllegalStateException("UltiTools is not loaded! If it is installed, it was disabled or did not start; the server log above says why. Otherwise declare UltiTools as a dependency: dependencies.server.UltiTools in paper-plugin.yml, or depend: [UltiTools] in plugin.yml");
        }
        ExternalPluginAdapter adapter;
        try {
            adapter = new ExternalPluginAdapter(plugin);
        } catch (RuntimeException | Error failure) {
            if (plugin != null && instance.getPluginManager() != null) {
                instance.getPluginManager().connectionFailed(plugin, failure);
            }
            throw failure;
        }
        if (!reserveConnection(plugin, adapter)) {
            Bukkit.getLogger().log(Level.WARNING,
                    "[UltiTools-API] Plugin " + plugin.getName() + " is already connected. Ignoring duplicate connect().");
            return;
        }

        try {
            instance.getPluginManager().registerExternal(adapter, additionalEntities);
            adapter.setConnected(true);
        } catch (UltiToolsException diagnostic) {
            throw connectionFailure(plugin, diagnostic.getFormattedMessage(), diagnostic);
        } catch (Exception failure) {
            throw connectionFailure(plugin, failure.getMessage(), failure);
        } finally {
            if (!adapter.isConnected()) {
                adapters.remove(plugin, adapter);
            }
        }
        Bukkit.getLogger().log(Level.INFO,
                "[UltiTools-API] External plugin connected: " + plugin.getName() + " v" + adapter.getVersion());
    }

    private static boolean reserveConnection(JavaPlugin plugin, ExternalPluginAdapter adapter) {
        synchronized (adapters) {
            if (findConnectionByName(adapter.getPluginName()) != null) {
                return false;
            }
            return adapters.putIfAbsent(plugin, adapter) == null;
        }
    }

    private static ExternalPluginAdapter findConnectionByName(String name) {
        return adapters.values().stream().filter(adapter -> adapter.getPluginName().equals(name)).findFirst().orElse(null);
    }

    /** Resolves the external connection for a name-based registration. Only EventBus may call this. */
    @ApiStatus.Internal
    public static Object resolveEventOwner(MethodHandles.Lookup registry, String name) {
        if (registry.lookupClass() != EventBus.class || (registry.lookupModes() & MethodHandles.Lookup.ORIGINAL) == 0) {
            throw new IllegalArgumentException("Event ownership resolution requires an original EventBus lookup");
        }
        return findConnectionByName(name);
    }

    private static IllegalStateException connectionFailure(JavaPlugin plugin, String reason, Exception cause) {
        String firstLine = reason == null ? "" : reason.lines().findFirst().orElse("");
        return new IllegalStateException("Failed to connect plugin " + plugin.getName() + " to UltiTools"
                + (firstLine.isBlank() ? "" : ": " + firstLine), cause);
    }

    /**
     * Disconnect an external Bukkit plugin from UltiTools framework.
     * The connection stays listed until teardown finishes; calls to {@code connect} for the
     * same name during teardown are ignored. Panel responders registered by name are still
     * removed by name, before the name is available to a new connection.
     *
     * @param plugin the external JavaPlugin to disconnect
     * @throws IllegalStateException if called off the server thread
     */
    public static void disconnect(JavaPlugin plugin) {
        disconnect(plugin, true);
    }

    private static void disconnect(JavaPlugin plugin, boolean propagateFailure) {
        if (Bukkit.getServer() != null && !Bukkit.isPrimaryThread()) {
            throw new IllegalStateException("External plugin disconnect must run on the server thread");
        }
        ExternalPluginAdapter adapter = adapters.get(plugin);
        if (adapter == null || !adapter.isConnected() || !disconnecting.add(adapter)) {
            return;
        }
        EventBus events = null;
        try {
            UltiTools instance = UltiTools.getInstance();
            events = instance == null ? null : instance.getEventBus();
            var plugins = instance == null ? null : instance.getPluginManager();
            if (plugins != null) {
                try {
                    plugins.unregisterExternal(adapter);
                } catch (Throwable reportedFailure) {
                    if (propagateFailure) {
                        throw reportedFailure;
                    }
                    return;
                }
            } else {
                adapter.withdrawMessages();
            }
        } finally {
            Runnable releaseConnection = () -> {
                adapter.setConnected(false);
                adapters.remove(plugin, adapter);
                disconnecting.remove(adapter);
            };
            if (events == null) {
                releaseConnection.run();
            } else {
                events.completeExternalDisconnect(adapter, releaseConnection);
            }
        }
        try {
            Bukkit.getLogger().log(Level.INFO,
                    "[UltiTools-API] External plugin disconnected: " + plugin.getName());
        } catch (NullPointerException ignored) {
            // Bukkit.server may be null during shutdown or in test environments
        }
    }

    /**
     * Re-reads the message catalogues bundled in a connected external plugin's JAR and the
     * overrides in its {@code messages/} data directory. A malformed override file is ignored
     * with a warning in the server console, so the bundled messages remain available as fallback.
     * Does nothing if the plugin did not ship a message catalogue. A full {@code /ul reload}
     * also refreshes these overrides for connected plugins.
     * <p>
     * May be called from any thread; file I/O is synchronous under the text engine lock.
     * Call only after {@link #connect(JavaPlugin)} returns successfully, not from a bean
     * initializer or other code running during registration.
     *
     * @param plugin the connected external JavaPlugin
     * @throws IllegalStateException if the plugin is not connected to UltiTools, including
     *                               while it is still being registered by {@code connect}
     * @since 7.0.0
     */
    public static void reloadMessages(JavaPlugin plugin) {
        requireConnectedAdapter(plugin).reloadMessages();
    }

    /**
     * Reloads a connected external plugin's typed configuration, timing bindings and message overrides, as
     * {@code /ul reload <name>} does. Unlike {@link #reloadMessages(JavaPlugin)}, this operation
     * runs only on the server thread. Other threads receive a partial report explaining the
     * refusal, without reloading anything.
     *
     * @param plugin the connected external JavaPlugin
     * @return the reload report, empty when every step completed
     * @throws IllegalStateException if the plugin is not connected, including during registration
     * @throws com.ultikits.ultitools.exceptions.ConfigurationException if a configuration fails to reload
     * @since 7.2.0
     */
    public static ReloadReport reload(JavaPlugin plugin) {
        var adapter = requireConnectedAdapter(plugin);
        return PluginManager.reloadHost(ConfigOwner.forExternal(adapter, null, null), adapter::reloadMessages, null);
    }

    /**
     * Reloads a connected external plugin as {@link #reload(JavaPlugin)} does and tells {@code sender} the outcome
     * with the messages of {@code /ul reload <name>}, in the sender's language. Use it for the plugin's own reload
     * command. A failed reload is logged and replied, not thrown. The console gets no reply for a partial reload,
     * because the log line above it already names the parts.
     *
     * @param plugin the connected external JavaPlugin
     * @param sender receives the reply
     * @throws IllegalStateException if the plugin is not connected, including during registration
     * @since 7.10.0
     */
    public static void reloadAndReply(JavaPlugin plugin, CommandSender sender) {
        requireConnectedAdapter(plugin);
        ReloadReplies.reload(sender, plugin.getName(), plugin.getName(), () -> reload(plugin), true);
    }

    /**
     * Returns the registry for manual bean registration and lookup in an external plugin.
     * The registry is valid after {@link #connect(JavaPlugin)} returns successfully and until
     * disconnection begins. Do not retain or use the registry beyond that window.
     *
     * @param plugin the connected external JavaPlugin
     * @return the registry for the plugin's own container
     * @throws IllegalStateException if the plugin is not connected, is connecting, or is disconnecting
     * @since 7.6.0
     */
    public static BeanRegistry getBeanRegistry(JavaPlugin plugin) {
        ExternalPluginAdapter adapter = getAdapter(plugin);
        if (adapter != null) {
            boolean connected = adapter.isConnected();
            BeanRegistry registry = connected ? adapter.getBeanRegistry() : null;
            if (disconnecting.contains(adapter) || (connected && !adapter.isConnected())) {
                throw new IllegalStateException("Plugin " + plugin.getName() + " is disconnecting from UltiTools.");
            }
            if (connected) {
                return registry;
            }
            if (getAdapter(plugin) == adapter) {
                throw new IllegalStateException("Plugin " + plugin.getName()
                        + " connection to UltiTools is in progress. Call getBeanRegistry after connect returns.");
            }
        }
        throw new IllegalStateException("Plugin " + plugin.getName()
                + " is not connected to UltiTools. Call UltiToolsAPI.connect(plugin) first.");
    }

    private static ExternalPluginAdapter requireConnectedAdapter(JavaPlugin plugin) {
        ExternalPluginAdapter adapter = getAdapter(plugin);
        if (adapter == null || !adapter.isConnected()) {
            throw new IllegalStateException("Plugin " + plugin.getName() + " is not connected to UltiTools");
        }
        return adapter;
    }

    /**
     * Get a DataOperator for an external plugin's data entity.
     * Data is stored in the plugin's own data folder. Refuses outright if {@code dataEntity} is
     * not registered to {@code plugin} (D-14) -- checked against the same {@link
     * com.ultikits.ultitools.manager.DataScope} minted for this plugin at {@code connect(...)}
     * time, via the same refusal {@code DataStore.getOperator(DataScope, Class)} builds, so the
     * exception type, error code, and message shape are identical regardless of which entry point
     * a caller reaches.
     * <p>
     * <strong>02-13 (CR-03):</strong> before this, {@code scope.owns(...)} was checked here inline
     * and this method then delegated to the deprecated {@code getOperator(File, Class)} overload
     * directly -- so {@code DataStore.getOperator(DataScope, Class)}, the method D-17/02-07 built
     * specifically as the credential-typed supported path, had zero real callers anywhere in the
     * framework. This now routes through it, so production actually uses the path it was built
     * for. {@code scope} is non-null by the time a connected plugin calls this (set by {@code
     * PluginManager.registerExternal} right after minting). An adapter without a scope (its
     * registration was refused) is refused with {@code ENTITY_NOT_OWNED}, as the deprecated
     * {@code DataStore.getOperator(File, Class)} overload it fell back to before 6.4.0 refused an
     * unregistered data folder.
     *
     * @param plugin the external JavaPlugin
     * @param dataEntity the data entity class (must have @Table annotation)
     * @param <T> entity type
     * @return data operator
     * @throws com.ultikits.ultitools.exceptions.DataAccessException if {@code dataEntity} is not
     *         registered to {@code plugin}, or if another caller is initializing the same
     *         MySQL or SQLite operator. In the latter case, retry after initialization finishes.
     * @throws IllegalStateException if the framework is not running or the plugin is not connected
     */
    public static <T extends BaseDataEntity<String>> DataOperator<T> getDataOperator(JavaPlugin plugin, Class<T> dataEntity) {
        UltiTools framework = runningFramework();
        ExternalPluginAdapter adapter = adapters.get(plugin);
        if (adapter == null) {
            throw new IllegalStateException("Plugin " + plugin.getName() + " is not connected to UltiTools");
        }
        com.ultikits.ultitools.manager.DataScope scope = adapter.getDataScope();
        if (scope == null) {
            throw new com.ultikits.ultitools.exceptions.DataAccessException(
                    com.ultikits.ultitools.exceptions.ErrorCode.ENTITY_NOT_OWNED,
                    "Data folder is not a registered external plugin -- call UltiToolsAPI.connect(...) "
                            + "before requesting a data operator.");
        }
        return framework.getDataStore().getOperator(scope, dataEntity);
    }

    /**
     * Get the UltiTools EventBus for inter-plugin communication.
     *
     * @return the EventBus instance
     * @throws IllegalStateException if the framework is not running
     */
    public static EventBus getEventBus() {
        return runningFramework().getEventBus();
    }

    private static UltiTools runningFramework() {
        UltiTools framework = UltiTools.getInstance();
        if (framework == null) {
            throw new IllegalStateException("UltiTools is not running");
        }
        return framework;
    }

    /**
     * Check if a plugin is connected.
     * @param plugin the plugin to check
     * @return true if connected
     */
    public static boolean isConnected(JavaPlugin plugin) {
        return adapters.containsKey(plugin);
    }

    // --- Package-private methods for internal use and testing ---

    static ExternalPluginAdapter getAdapter(JavaPlugin plugin) {
        return adapters.get(plugin);
    }

    static void registerAdapter(JavaPlugin plugin, ExternalPluginAdapter adapter) {
        adapters.put(plugin, adapter);
    }

    static void removeAdapter(JavaPlugin plugin) {
        adapters.remove(plugin);
    }

    /**
     * Reset all state. For testing only.
     */
    static void reset() {
        adapters.clear();
    }

    /**
     * Auto-disconnect a plugin when it is disabled.
     * Called by the PluginDisableEvent listener in PluginManager.
     * Teardown failures already reported by the manager are not rethrown.
     *
     * @param plugin the plugin being disabled
     * @since 6.2.2
     */
    public static void onPluginDisable(JavaPlugin plugin) {
        disconnect(plugin, false);
    }

    /**
     * Disconnect all external plugins, rethrowing the first failure after all attempts finish.
     *
     * @since 6.2.2
     */
    public static void disconnectAll() {
        Throwable firstFailure = null;
        for (JavaPlugin plugin : new ArrayList<>(adapters.keySet())) {
            try {
                disconnect(plugin);
            } catch (RuntimeException | Error failure) {
                if (firstFailure == null) {
                    firstFailure = failure;
                } else {
                    try {
                        firstFailure.addSuppressed(failure);
                    } catch (IllegalArgumentException ignored) {
                        // Throwable rejects only the same exception instance here.
                    }
                }
            }
        }
        if (firstFailure instanceof RuntimeException runtimeFailure) {
            throw runtimeFailure;
        }
        if (firstFailure instanceof Error error) {
            throw error;
        }
    }
}
