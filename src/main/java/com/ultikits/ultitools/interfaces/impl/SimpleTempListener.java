package com.ultikits.ultitools.interfaces.impl;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.interfaces.TempEventHandler;
import com.ultikits.ultitools.interfaces.TempListener;
import com.ultikits.ultitools.utils.ReflectionUtil;
import lombok.*;
import org.bukkit.Bukkit;
import org.bukkit.event.Event;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.plugin.IllegalPluginAccessException;

import java.lang.reflect.Modifier;
import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.Function;

/**
 * Simple temp listener.
 *
 * @param <E> Event type
 * @see <a href="https://dev.ultikits.com/en/guide/essentials/event-listener.html#temporary-listener">Temporary Listener</a>
 */
@AllArgsConstructor
@Setter
@Getter
public class SimpleTempListener<E extends Event> implements TempListener {
    private Class<E> eventClass;
    private EventPriority priority = EventPriority.NORMAL;
    private TempEventHandler<E> eventHandler;
    private Function<E, Boolean> filter = (ignored) -> true;

    /**
     * Keep the list selected at registration even if the caller later changes eventClass.
     * Weak keys let Bukkit discard a listener independently. Only map operations take the
     * monitor, never Bukkit calls, since asynchronous dispatch can unregister a listener.
     */
    private static final Map<SimpleTempListener<?>, HandlerList> REGISTERED =
            Collections.synchronizedMap(new WeakHashMap<>());

    // Bukkit uses the first declaration in the event hierarchy, including non-public methods.
    private static HandlerList handlersFor(Class<? extends Event> type) {
        for (Class<?> current = type; current != Event.class; current = current.getSuperclass()) {
            try {
                var method = current.getDeclaredMethod("getHandlerList");
                if (!Modifier.isStatic(method.getModifiers())) {
                    throw new IllegalPluginAccessException(current.getName() + ".getHandlerList must be static");
                }
                return ReflectionUtil.invoke(null, method);
            } catch (NoSuchMethodException missing) {
                // A subclass can share the handler list declared by its parent.
            }
        }
        throw new IllegalPluginAccessException("No static getHandlerList found for " + type.getName());
    }

    /**
     * Register the listener with Bukkit. A second call on an instance that is still registered is
     * a no-op.
     *
     * <p>May be called on any thread. Distinct listeners may be registered and unregistered
     * concurrently from different threads; one instance must not be registered on one thread
     * while it is being unregistered on another.
     */
    public void register() {
        Class<E> type = eventClass;
        if (type == null) {
            throw new IllegalStateException(
                    "Cannot register a TempListener: eventClass is not set.");
        }
        if (eventHandler == null) {
            throw new IllegalStateException(
                    "Cannot register a TempListener: eventHandler is not set.");
        }
        if (REGISTERED.containsKey(this) || REGISTERED.putIfAbsent(this, handlersFor(type)) != null) {
            return;
        }
        try {
            Bukkit.getServer().getPluginManager().registerEvent(type, this, priority, (ignored, event) -> {
                // Bukkit can dispatch a parent or sibling event through the same handler list.
                if (!type.isInstance(event)) {
                    return;
                }
                E match = type.cast(event);
                if (filter != null && !Boolean.TRUE.equals(filter.apply(match))) {
                    return;
                }
                if (eventHandler.handle(match)) {
                    unregister();
                }
            }, UltiTools.getInstance());
        } catch (RuntimeException | Error failure) {
            REGISTERED.remove(this);
            throw failure;
        }
    }

    /**
     * Unregister the listener and clear its registration tracking so a later {@link #register()}
     * call on the same instance actually re-registers.
     *
     * <p>May be called on any thread, including an asynchronous event thread when the handler
     * returns {@code true}. The registration marker is cleared under the shared map's lock first;
     * Bukkit's handler cleanup then runs outside that lock. The same-instance restriction of
     * {@link #register()} applies.
     */
    @Override
    public void unregister() {
        HandlerList handlers = REGISTERED.remove(this);
        if (handlers != null) {
            handlers.unregister(this);
        }
    }
}
