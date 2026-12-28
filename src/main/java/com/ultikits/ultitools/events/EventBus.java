package com.ultikits.ultitools.events;

import java.lang.invoke.MethodHandles;
import java.lang.ref.WeakReference;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.bukkit.Bukkit;
import org.jetbrains.annotations.ApiStatus;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.api.ExternalPluginAdapter;
import com.ultikits.ultitools.api.UltiToolsAPI;
import com.ultikits.ultitools.entities.HandlerEntry;
import com.ultikits.ultitools.entities.Subscription;
import com.ultikits.ultitools.manager.PluginManager;

/**
 * Central event bus for inter-module communication.
 * Supports sync and async dispatch, annotation and programmatic subscriptions.
 *
 * @since 6.2.2
 */
@SuppressWarnings("PMD.AvoidAccessibilityAlteration") // Invokes @ModuleEventHandler methods
public class EventBus {
    private static final Logger LOGGER = Logger.getLogger(EventBus.class.getName());

    private final Map<Class<? extends ModuleEvent>, CopyOnWriteArrayList<HandlerEntry>> handlers =
            new ConcurrentHashMap<>();
    private final Object namedRegistrationLock = new Object();

    private final ThreadPoolExecutor asyncPool;
    private final Set<String> shutdownWarnings = ConcurrentHashMap.newKeySet();

    /**
     * The module instance the framework is loading on this thread, if any (#506): set by
     * {@link #beginRegistrationScope(UltiToolsPlugin)} while a module's container refreshes and its
     * {@code registerSelf()} runs, and recorded on every handler registered meanwhile without an
     * explicit owner instance. A {@code ThreadLocal}, like {@code TabCompletionManager}'s scope, so a
     * registration another thread makes during that window is not attributed to the module.
     */
    private final ThreadLocal<UltiToolsPlugin> registrationScopeOwner = new ThreadLocal<>();

    public EventBus() {
        this.asyncPool = new ThreadPoolExecutor(
                4, 4, 60L, TimeUnit.SECONDS,
                new DispatchQueue(Integer.MAX_VALUE),
                r -> {
                    Thread t = new Thread(r, "UltiTools-EventBus-Async");
                    t.setDaemon(true);
                    return t;
                },
                (task, pool) -> {
                    if (pool.isShutdown()) {
                        warnShutdown(task);
                    } else {
                        task.run();
                    }
                }
        );
        asyncPool.allowCoreThreadTimeOut(true);
    }

    private record Delivery(Class<?> type, Runnable dispatch) implements Runnable {
        @Override public void run() { dispatch.run(); }
    }

    private void warnShutdown(Runnable task) {
        Class<?> type = ((Delivery) task).type();
        if (shutdownWarnings.add(type.getName())) {
            LOGGER.warning("[EventBus] Dropped async event " + type.getName() + " during shutdown. Use publish() for teardown.");
        }
    }

    /** Keep inline dispatch for saturated background producers, never for the server thread. */
    static final class DispatchQueue extends LinkedBlockingQueue<Runnable> {
        private static final int SOFT_LIMIT = 256;
        private static final long WARNING_INTERVAL = TimeUnit.SECONDS.toNanos(30);
        private long lastWarning = System.nanoTime() - WARNING_INTERVAL;

        DispatchQueue(int capacity) {
            super(capacity);
        }

        @Override
        public boolean offer(Runnable task) {
            int depth;
            synchronized (this) {
                depth = size();
                if (depth < SOFT_LIMIT) {
                    return super.offer(task);
                }
                if (Bukkit.getServer() == null || !Bukkit.isPrimaryThread()) {
                    return false;
                }
                if (!super.offer(task)) {
                    // Returning false here would run the task inline on the server thread.
                    throw new RejectedExecutionException("Async event queue capacity exhausted");
                }
                long now = System.nanoTime();
                if (now - lastWarning < WARNING_INTERVAL) {
                    return true;
                }
                lastWarning = now;
            }
            LOGGER.warning("[EventBus] Async queue depth " + (depth + 1)
                    + " exceeds 256. Slow handlers can increase memory use.");
            return true;
        }
    }

    // --- Registration ---

    /**
     * Register an annotation-based handler.
     */
    public void register(Class<? extends ModuleEvent> eventType, EventPriority priority,
                         boolean ignoreCancelled, String ownerModule,
                         Method method, Object instance) {
        register(eventType, priority, ignoreCancelled, ownerModule, null, method, instance);
    }

    /**
     * Register an annotation-based handler and record the module instance that owns it (#506).
     * <p>
     * {@link #unregisterByOwnerInstance(UltiToolsPlugin)} then releases exactly this instance's
     * handlers, whatever name they were filed under. The framework registers every module's
     * {@code @ModuleEventHandler} methods this way, so unloading a superseded copy of a module
     * cannot release its replacement's handlers, which share its name.
     *
     * @param eventType       the event type handled
     * @param priority        the dispatch priority
     * @param ignoreCancelled whether a cancelled event skips this handler
     * @param ownerModule     the owning module's name, used by {@link #unregisterAll(String)}
     * @param ownerInstance   the owning module instance; {@code null} records none
     * @param method          the handler method
     * @param instance        the bean the method is invoked on
     * @since 6.3.0
     */
    public void register(Class<? extends ModuleEvent> eventType, EventPriority priority,
                         boolean ignoreCancelled, String ownerModule, UltiToolsPlugin ownerInstance,
                         Method method, Object instance) {
        method.setAccessible(true); // NOPMD - required for handler invocation
        addHandler(eventType, ownerModule, ownerInstance,
                owner -> new OwnedHandler(eventType, priority, ignoreCancelled, ownerModule, owner, method, instance));
    }

    /**
     * Register a programmatic handler. Returns a Subscription for manual unsubscribe.
     */
    public <T extends ModuleEvent> Subscription subscribe(Class<T> eventType, Consumer<T> consumer) {
        return subscribe(eventType, EventPriority.NORMAL, false, null, consumer);
    }

    /**
     * Register a programmatic handler with full options.
     * <p>
     * The handler is recorded against the host the framework is loading on this thread, if any;
     * otherwise the loaded module under {@code ownerModule} (#506, #562 item 1); otherwise the
     * external connection under that name (as of 7.3.0). With no matching host it is filed by name
     * only. Disconnecting an external plugin also releases handlers filed only under its name.
     * Releasing the owning host releases the handler. Prefer {@link
     * #subscribe(Class, EventPriority, boolean, String, UltiToolsPlugin, Consumer)} when the module
     * instance is at hand.
     */
    public <T extends ModuleEvent> Subscription subscribe(Class<T> eventType, EventPriority priority,
                                                           boolean ignoreCancelled, String ownerModule,
                                                           Consumer<T> consumer) {
        return subscribe(eventType, priority, ignoreCancelled, ownerModule, null, consumer);
    }

    /**
     * Register a programmatic handler and record the module instance that owns it (#506), so
     * {@link #unregisterByOwnerInstance(UltiToolsPlugin)} releases it whatever name it was filed
     * under. Without an explicit instance, ownership follows the same rules as
     * {@link #subscribe(Class, EventPriority, boolean, String, Consumer)}.
     *
     * @param eventType       the event type handled
     * @param priority        the dispatch priority
     * @param ignoreCancelled whether a cancelled event skips this handler
     * @param ownerModule     the owning module's name, used by {@link #unregisterAll(String)}
     * @param ownerInstance   the owning module instance; {@code null} resolves ownership from the
     *                        current registration scope or {@code ownerModule}
     * @param consumer        the handler
     * @param <T>             the event type
     * @return a subscription for manual unsubscribe
     * @since 6.3.0
     */
    @SuppressWarnings("unchecked")
    public <T extends ModuleEvent> Subscription subscribe(Class<T> eventType, EventPriority priority,
                                                           boolean ignoreCancelled, String ownerModule,
                                                           UltiToolsPlugin ownerInstance, Consumer<T> consumer) {
        var removal = addHandler(eventType, ownerModule, ownerInstance,
                owner -> new OwnedHandler(eventType, priority, ignoreCancelled, ownerModule, owner, consumer));
        return new Subscription() {
            @Override
            public void unsubscribe() {
                removal.run();
            }

            @Override
            public boolean isActive() {
                return removal.active.get();
            }
        };
    }

    private HandlerRemoval addHandler(Class<? extends ModuleEvent> eventType, String ownerModule,
            UltiToolsPlugin explicitOwner, Function<Object, HandlerEntry> createEntry) {
        var removal = new HandlerRemoval(eventType);
        if (!PluginManager.recordScopedRegistration(MethodHandles.lookup(), (owner, token) -> {
            removal.add(createEntry.apply(explicitOwner != null ? explicitOwner : token));
            return removal;
        }, null)) {
            synchronized (namedRegistrationLock) {
                removal.add(createEntry.apply(ownerInstanceOrScope(explicitOwner, ownerModule)));
            }
        }
        return removal;
    }

    private static final class OwnedHandler extends HandlerEntry {
        private final Object ownerToken;

        private OwnedHandler(Class<? extends ModuleEvent> eventType, EventPriority priority, boolean ignoreCancelled,
                String ownerModule, Object ownerToken, Method method, Object instance) {
            super(eventType, priority, ignoreCancelled, ownerModule, moduleOwner(ownerToken), method, instance);
            this.ownerToken = ownerToken;
        }

        private OwnedHandler(Class<? extends ModuleEvent> eventType, EventPriority priority, boolean ignoreCancelled,
                String ownerModule, Object ownerToken, Consumer<? extends ModuleEvent> consumer) {
            super(eventType, priority, ignoreCancelled, ownerModule, moduleOwner(ownerToken), consumer);
            this.ownerToken = ownerToken;
        }

        private static UltiToolsPlugin moduleOwner(Object ownerToken) {
            return ownerToken instanceof UltiToolsPlugin module ? module : null;
        }
    }

    private final class HandlerRemoval implements Runnable {
        private final Class<? extends ModuleEvent> eventType;
        private final AtomicBoolean active = new AtomicBoolean(true);
        private HandlerEntry entry;

        private HandlerRemoval(Class<? extends ModuleEvent> eventType) {
            this.eventType = eventType;
        }

        private void add(HandlerEntry entry) {
            this.entry = entry;
            handlers.computeIfAbsent(eventType, type -> {
                if (org.bukkit.event.Cancellable.class.isAssignableFrom(type) && !Cancellable.class.isAssignableFrom(type)) {
                    LOGGER.warning("[EventBus] " + type.getName() + " implements org.bukkit.event.Cancellable. Use "
                            + Cancellable.class.getName() + " for ignoreCancelled.");
                }
                return new CopyOnWriteArrayList<>();
            }).add(entry);
        }

        @Override
        public void run() {
            if (active.compareAndSet(true, false)) {
                var list = handlers.get(eventType);
                if (list != null) {
                    list.remove(entry);
                }
            }
        }
    }

    /**
     * Unregister all handlers owned by a module.
     */
    public void unregisterAll(String moduleName) {
        for (CopyOnWriteArrayList<HandlerEntry> list : handlers.values()) {
            Iterator<HandlerEntry> it = list.iterator();
            while (it.hasNext()) {
                HandlerEntry entry = it.next();
                if (moduleName.equals(entry.getOwnerModule())) {
                    list.remove(entry);
                }
            }
        }
    }

    /**
     * Unregister every handler registered with {@code ownerInstance} as its owner (#506), whatever
     * module name it was filed under. Handlers registered with a name only are not matched here;
     * {@link #unregisterAll(String)} releases those.
     *
     * @param ownerInstance the module instance being unloaded; {@code null} matches nothing
     * @since 6.3.0
     */
    public void unregisterByOwnerInstance(UltiToolsPlugin ownerInstance) {
        unregisterByOwnerInstance((Object) ownerInstance);
    }

    /** Releases handlers owned by one framework host instance, including an external connection. */
    @ApiStatus.Internal
    @SuppressWarnings("PMD.CompareObjectsWithEquals")
    public void unregisterByOwnerInstance(Object ownerInstance) {
        if (ownerInstance == null) {
            return;
        }
        for (CopyOnWriteArrayList<HandlerEntry> list : handlers.values()) {
            list.removeIf(entry -> entry instanceof OwnedHandler owned && owned.ownerToken == ownerInstance);
        }
    }

    /**
     * Sweeps late and name-only handlers after teardown, then releases the connection name.
     * Holding the same lock as unscoped registration prevents a handler from resolving the
     * retiring connection but being added after the sweep.
     */
    @ApiStatus.Internal
    @SuppressWarnings("PMD.CompareObjectsWithEquals")
    public void completeExternalDisconnect(ExternalPluginAdapter adapter, Runnable releaseConnection) {
        synchronized (namedRegistrationLock) {
            try {
                String name = adapter.getPluginName();
                for (CopyOnWriteArrayList<HandlerEntry> list : handlers.values()) {
                    list.removeIf(entry -> entry instanceof OwnedHandler owned && (owned.ownerToken == adapter
                            || (owned.ownerToken == null && name.equals(owned.getOwnerModule()))));
                }
            } finally {
                releaseConnection.run();
            }
        }
    }

    /**
     * Releases every handler recorded against {@code ownerInstance} and returns the action that
     * gives them back (#562). {@code PluginManager} calls this for a loaded copy of a module just
     * before a newer copy of the same module builds its container and runs {@code registerSelf()}:
     * from then on the older copy receives no event, so nothing the newer copy publishes while it
     * loads reaches code of the copy it replaces. If loading fails before the new copy's
     * {@code registerSelf()} returns {@code true}, the framework releases the failed copy's
     * registrations and runs the returned action. Each handler regains its place in its event
     * type's list and its original {@link Subscription} still removes it. Once the hook returns
     * {@code true}, the framework discards the action and unloads the old copy. A later resource,
     * command or listener registration failure can leave both copies unloaded. Running the action
     * more than once restores nothing more.
     * A handler recorded against another copy is never released or
     * restored here: only entries recorded against {@code ownerInstance} are matched, whichever
     * copy's code registered them.
     * Intended for {@code PluginManager} only.
     *
     * @param ownerInstance the loaded copy being superseded; {@code null} releases nothing
     * @return the action that restores what this call released
     * @since 6.3.0
     */
    @ApiStatus.Internal
    public Runnable releaseForSupersede(UltiToolsPlugin ownerInstance) {
        List<ReleasedHandler> released = new ArrayList<>();
        if (ownerInstance != null) {
            for (Map.Entry<Class<? extends ModuleEvent>, CopyOnWriteArrayList<HandlerEntry>> byType : handlers.entrySet()) {
                CopyOnWriteArrayList<HandlerEntry> list = byType.getValue();
                int position = 0;
                for (HandlerEntry entry : list) {
                    // The iterator is a snapshot; positions are those of the list as it was.
                    if (entry.getOwnerInstance() == ownerInstance && list.remove(entry)) {
                        released.add(new ReleasedHandler(byType.getKey(), entry, position));
                    }
                    position++;
                }
            }
        }
        AtomicBoolean pending = new AtomicBoolean(true);
        return () -> {
            if (pending.compareAndSet(true, false)) {
                restore(released);
            }
        };
    }

    private void restore(List<ReleasedHandler> released) {
        for (ReleasedHandler handler : released) {
            CopyOnWriteArrayList<HandlerEntry> list = handlers.computeIfAbsent(handler.eventType,
                    k -> new CopyOnWriteArrayList<>());
            if (list.contains(handler.entry)) {
                continue;
            }
            try {
                list.add(Math.min(handler.position, list.size()), handler.entry);
            } catch (IndexOutOfBoundsException shrunkMeanwhile) {
                // Another thread removed a handler between size() and add(): keep the handler, at the end.
                list.add(handler.entry);
            }
        }
    }

    /** One handler {@link #releaseForSupersede(UltiToolsPlugin)} removed, and where it stood. */
    private static final class ReleasedHandler {
        private final Class<? extends ModuleEvent> eventType;
        private final HandlerEntry entry;
        private final int position;

        private ReleasedHandler(Class<? extends ModuleEvent> eventType, HandlerEntry entry, int position) {
            this.eventType = eventType;
            this.entry = entry;
            this.position = position;
        }
    }

    /**
     * Attributes every handler registered on this thread, until {@link #endRegistrationScope()},
     * to {@code owner} when the registration names no owner instance itself (#506). The framework
     * opens this scope while it loads a module -- around the module's container refresh, where
     * {@code @PostConstruct} runs, and around its {@code registerSelf()} -- so that a module's
     * programmatic subscriptions made while it loads are released with that module instance.
     * Intended for {@code PluginManager} only. Scopes do not nest.
     *
     * @param owner the module instance being loaded
     * @since 6.3.0
     */
    public void beginRegistrationScope(UltiToolsPlugin owner) {
        if (owner != null) {
            registrationScopeOwner.set(owner);
        } else {
            registrationScopeOwner.remove();
        }
    }

    /**
     * Ends the scope started by {@link #beginRegistrationScope(UltiToolsPlugin)} on this thread.
     *
     * @since 6.3.0
     */
    public void endRegistrationScope() {
        registrationScopeOwner.remove();
    }

    /**
     * The module instance a registration is recorded against: the one it names; otherwise the
     * module the framework is loading on this thread; otherwise the copy listed as loaded under
     * {@code ownerModule} (#562 item 1); otherwise the external connection listed under that name.
     */
    private Object ownerInstanceOrScope(UltiToolsPlugin ownerInstance, String ownerModule) {
        if (ownerInstance != null) {
            return ownerInstance;
        }
        UltiToolsPlugin scoped = registrationScopeOwner.get();
        if (scoped != null || ownerModule == null) {
            return scoped;
        }
        UltiTools framework = UltiTools.getInstance();
        PluginManager modules = framework == null ? null : framework.getPluginManager();
        var module = modules == null ? null : modules.findRegistrationOwner(ownerModule);
        return module != null ? module : UltiToolsAPI.resolveEventOwner(MethodHandles.lookup(), ownerModule);
    }

    // --- Dispatch ---

    /**
     * Publish an event synchronously. Handlers run on the calling thread in priority order.
     */
    public void publish(ModuleEvent event) {
        List<HandlerEntry> sorted = collectHandlers(event.getClass());
        for (HandlerEntry entry : sorted) {
            if (entry.isIgnoreCancelled() && event instanceof Cancellable && ((Cancellable) event).isCancelled()) {
                continue;
            }
            invokeHandler(entry, event);
        }
    }

    /**
     * Publish an event to up to four workers. With 256 events waiting, another server-thread
     * publication queues and can increase memory use. Other publishers run the handlers inline.
     * A queued event skips handlers removed before dispatch and never targets later registrations.
     * Cancellable events are rejected — cancellation is only meaningful for sync dispatch.
     * Shutdown drops async deliveries and warns once per event type with subscribers. Use {@link #publish}
     * in {@code onUnregister()} and {@code @PreDestroy} while recipients are still registered.
     *
     * @throws RejectedExecutionException if the server thread reaches the queue's physical capacity
     */
    public void publishAsync(ModuleEvent event) {
        if (event instanceof Cancellable) {
            throw new IllegalArgumentException(
                    "Cannot publish Cancellable event asynchronously: " + event.getClass().getName());
        }
        List<HandlerEntry> sorted = collectHandlers(event.getClass());
        if (sorted.isEmpty()) {
            return;
        }
        // A blocked worker must not keep the subscriber's entire module alive through its backlog.
        var recipients = sorted.stream().map(WeakReference::new).toList();
        asyncPool.execute(new Delivery(event.getClass(), () -> {
            for (var recipient : recipients) {
                HandlerEntry entry = recipient.get();
                if (entry != null && handlers.get(entry.getEventType()).contains(entry)) {
                    invokeHandler(entry, event);
                }
            }
        }));
    }

    /**
     * Stop accepting work and allow up to five seconds for accepted deliveries to finish.
     * Then discard any remaining queue and interrupt workers.
     */
    public void shutdown() {
        asyncPool.shutdown();
        try {
            if (!asyncPool.awaitTermination(5, TimeUnit.SECONDS)) {
                asyncPool.shutdownNow().forEach(this::warnShutdown);
            }
        } catch (InterruptedException e) {
            asyncPool.shutdownNow().forEach(this::warnShutdown);
            Thread.currentThread().interrupt();
        }
    }

    // --- Internal ---

    /**
     * Collect all handlers matching the event type (including superclass handlers), sorted by priority.
     */
    private List<HandlerEntry> collectHandlers(Class<? extends ModuleEvent> eventType) {
        List<HandlerEntry> result = new ArrayList<>();
        for (Map.Entry<Class<? extends ModuleEvent>, CopyOnWriteArrayList<HandlerEntry>> entry : handlers.entrySet()) {
            if (entry.getKey().isAssignableFrom(eventType)) {
                result.addAll(entry.getValue());
            }
        }
        Collections.sort(result);
        return result;
    }

    @SuppressWarnings("unchecked")
    private void invokeHandler(HandlerEntry entry, ModuleEvent event) {
        try {
            if (entry.isProgrammatic()) {
                ((Consumer<ModuleEvent>) entry.getConsumer()).accept(event);
            } else {
                entry.getMethod().invoke(entry.getInstance(), event);
            }
        } catch (Exception | Error e) {
            String handlerDesc = entry.isProgrammatic()
                    ? "programmatic handler"
                    : entry.getInstance().getClass().getName() + "#" + entry.getMethod().getName();
            LOGGER.log(Level.WARNING,
                    String.format("[EventBus] Handler %s (module: %s) threw exception", handlerDesc, entry.getOwnerModule()),
                    e);
        }
    }
}
