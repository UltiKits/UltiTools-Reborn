package com.ultikits.ultitools.manager;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.ReloadReport;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.annotations.EventListener;
import com.ultikits.ultitools.aop.ProxyFactory;
import com.ultikits.ultitools.api.ExternalPluginAdapter;
import com.ultikits.ultitools.config.ConfigOwner;
import com.ultikits.ultitools.context.MergedAnnotationResolver;
import com.ultikits.ultitools.context.SimpleContainer;
import org.bukkit.Bukkit;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.jetbrains.annotations.ApiStatus;

import java.util.*;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.stream.Stream;

/**
 * Listener manager.
 */
public class ListenerManager {
    private final Map<UltiToolsPlugin, List<Listener>> listenerListMap = new IdentityHashMap<>();
    private final Map<ExternalPluginAdapter, List<Listener>> externalListenerMap = new IdentityHashMap<>();
    /** The {@code @EnabledBy} switch of each tracked listener that has one; dropped with its last owner. */
    private final Map<Listener, ConfigSwitch> switches = new IdentityHashMap<>();

    private final Set<Listener> reportedTwice = Collections.newSetFromMap(new IdentityHashMap<>());

    /**
     * Register listener.
     *
     * @param plugin        UltiTools plugin instance
     * @param listenerClass Listener class
     */
    public void register(UltiToolsPlugin plugin, Class<? extends Listener> listenerClass) {
        Listener listener = plugin.getContext().getBean(listenerClass);
        registerListener(plugin, listener);
    }

    /**
     * Register all listeners in the UltiTools plugin class base package.
     * <p>
     * Beans are enumerated by name, so a listener bound under several names (a
     * {@code @Bean(name = {primary, alias})} product) is reached once per name; it is registered
     * with Bukkit once, on the first name (C50).
     *
     * @param plugin UltiTools plugin instance
     */
    public void registerAll(UltiToolsPlugin plugin) {
        registerBeans(plugin.getContext(), listener -> registerListener(plugin, listener));
    }

    private void registerBeans(SimpleContainer context, Consumer<Listener> registration) {
        if (context == null) return;
        Set<Listener> handled = Collections.newSetFromMap(new IdentityHashMap<>());
        for (String listenerBean : context.getBeanNamesForType(Listener.class)) {
            Listener listener = context.getBean(listenerBean, Listener.class);
            if (listener == null || context.isTestStandIn(listener)) continue;
            if (!handled.add(listener)) continue; // same instance under another name (C50)
            EventListener annotation = MergedAnnotationResolver.find(listener.getClass(), EventListener.class);
            if (annotation == null || annotation.manualRegister()) continue;
            registration.accept(listener);
        }
    }

    /**
     * Registers an already-constructed {@code listener} for {@code plugin} with Bukkit and
     * tracks it for later {@link #unregisterAll}. The shared registration step behind both
     * {@link #register(UltiToolsPlugin, Class)} (which resolves the listener as a bean first)
     * and {@link #registerAll(UltiToolsPlugin)}. Plan 07-14 (GEN-04) removed the public
     * {@code register(UltiToolsPlugin, Listener)} overload this logic used to live in -- that
     * overload took an already-constructed instance and therefore performed no dependency
     * injection of its own, so its actual registration behaviour is unchanged here, only its
     * public, unvalidated entry point is gone.
     *
     * @param plugin   UltiTools plugin instance
     * @param listener Listener
     */
    private void registerListener(UltiToolsPlugin plugin, Listener listener) {
        registerOwned(listenerListMap.computeIfAbsent(plugin, k -> new ArrayList<>()), listener,
                () -> UltiToolsPlugin.configOwner(plugin));
    }

    private void registerOwned(List<Listener> listeners, Listener listener, Supplier<ConfigOwner> configOwner) {
        if (!switches.containsKey(listener) && ConfigSwitch.declaredOn(listener) != null) {
            switches.put(listener, ConfigSwitch.of(configOwner.get(), listener));
        }
        // An inherited singleton can be the same object in two containers. Each owner
        // tracks it, but only the last one to leave should remove its Bukkit handlers.
        boolean owned = listeners.stream().anyMatch(existing -> existing == listener);
        boolean tracked = owned || hasOtherOwner(listeners, listener);
        if (!owned) {
            listeners.add(listener);
        }
        ConfigSwitch enabled = switches.get(listener);
        if (enabled != null && !enabled.getAsBoolean()) return;
        var framework = UltiTools.getInstance();
        // A direct Bukkit call may cover just one event. Check live handlers only for managed listeners.
        if (!tracked || HandlerList.getRegisteredListeners(framework).stream()
                .noneMatch(entry -> entry.getListener() == listener)) {
            Bukkit.getServer().getPluginManager().registerEvents(listener, framework);
        } else if (owned && reportedTwice.add(listener)) {
            Bukkit.getLogger().log(Level.WARNING, "[UltiTools-API] " + configOwner.get().name()
                    + ": listener " + ProxyFactory.unwrap(listener.getClass()).getName()
                    + " was registered again and stays registered once, so each event is handled once."
                    + " The framework registers a scanned @EventListener class by itself. Remove the extra call,"
                    + " or set manualRegister = true in the @EventListener annotation and register the listener once yourself.");
        }
    }

    /** Applies the reloaded {@code @EnabledBy} settings of one host's listeners. */
    void refreshSwitches(ConfigOwner owner, ReloadReport report) {
        List<Listener> listeners = owner.key() instanceof UltiToolsPlugin plugin
                ? listenerListMap.get(plugin) : externalListenerMap.get(owner.key());
        if (listeners == null) return;
        for (Listener listener : List.copyOf(listeners)) {
            ConfigSwitch enabled = switches.get(listener);
            if (enabled == null || !enabled.refresh(owner, report)) continue;
            // Never leaves a second registration behind, whatever the module did in between.
            removeBukkitEntries(Collections.singleton(listener));
            if (enabled.getAsBoolean()) {
                Bukkit.getServer().getPluginManager().registerEvents(listener, UltiTools.getInstance());
            }
        }
    }

    private Stream<List<Listener>> ownerLists() {
        return Stream.concat(listenerListMap.values().stream(), externalListenerMap.values().stream());
    }

    private boolean hasOtherOwner(List<Listener> owner, Listener listener) {
        return ownerLists()
                .filter(list -> list != owner)
                .anyMatch(list -> list.stream().anyMatch(existing -> existing == listener));
    }

    /**
     * Unregister listener. A reload does not turn it on again, even with {@code @EnabledBy}.
     *
     * @param listener Listener
     */
    public void unregister(Listener listener) {
        HandlerList.unregisterAll(listener);
        ownerLists().forEach(list -> list.removeIf(existing -> existing == listener));
        switches.remove(listener);
        reportedTwice.remove(listener);
    }

    /**
     * Unregisters from Bukkit every listener this framework registered for {@code plugin}, then stops
     * tracking {@code plugin}: once its listeners are released, this manager no longer references the
     * module or its listener objects, so an unloaded module is not kept reachable by it. A later
     * registration for the same instance starts a new list.
     *
     * @param plugin UltiTools plugin instance
     */
    public void unregisterAll(UltiToolsPlugin plugin) {
        List<Listener> listeners = listenerListMap.get(plugin);
        if (listeners == null) return;
        unregisterOwned(listeners);
        // Dropped only after every listener was released: if one release throws, the entry stays and a
        // later call can still release the rest.
        listenerListMap.remove(plugin);
    }

    /**
     * Register all @EventListener listeners from an external plugin's IoC container.
     * A listener bound under several names is registered once (C50), as in
     * {@link #registerAll(UltiToolsPlugin)}.
     *
     * @param adapter the external plugin adapter
     * @since 6.2.2
     */
    public void registerAllExternal(ExternalPluginAdapter adapter) {
        registerBeans(adapter.getContext(), listener ->
                registerOwned(externalListenerMap.computeIfAbsent(adapter, owner -> new ArrayList<>()), listener,
                        () -> ConfigOwner.forExternal(adapter, null, null)));
    }

    /**
     * Unregister all listeners for an external plugin.
     *
     * @param pluginName the external plugin name
     * @since 6.2.2
     */
    public void unregisterAllExternal(String pluginName) {
        for (ExternalPluginAdapter adapter : List.copyOf(externalListenerMap.keySet())) {
            if (adapter.getPluginName().equals(pluginName)) {
                unregisterExternalOwner(adapter);
            }
        }
    }

    /** Releases the Bukkit listeners of one external connection. */
    @ApiStatus.Internal
    public void unregisterExternalOwner(ExternalPluginAdapter adapter) {
        List<Listener> listeners = externalListenerMap.remove(adapter);
        if (listeners == null) return;
        unregisterOwned(listeners);
    }

    private void unregisterOwned(List<Listener> listeners) {
        // HandlerList.unregister(Listener) uses equals. A different host can have an
        // equal listener bean, so remove the actual Bukkit entries by identity.
        Set<Listener> owned = Collections.newSetFromMap(new IdentityHashMap<>());
        for (var listener : listeners) {
            if (!hasOtherOwner(listeners, listener)) owned.add(listener);
        }
        if (owned.isEmpty()) return;
        removeBukkitEntries(owned);
        owned.forEach(switches::remove);
        owned.forEach(reportedTwice::remove);
    }

    private static void removeBukkitEntries(Collection<Listener> removed) {
        // Compares by identity: a set lookup in an ordinary collection would use the listener's equals.
        Set<Listener> owned = Collections.newSetFromMap(new IdentityHashMap<>());
        owned.addAll(removed);
        var framework = UltiTools.getInstance();
        for (var handlers : HandlerList.getHandlerLists()) {
            for (var entry : handlers.getRegisteredListeners()) {
                if (entry.getPlugin() == framework && owned.contains(entry.getListener())) {
                    handlers.unregister(entry);
                }
            }
        }
    }
}
