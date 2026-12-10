package com.ultikits.ultitools.signal.internal;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;

import com.ultikits.ultitools.aop.MethodInvocation;

/**
 * Per-signal observer for one object value graph.
 *
 * <p>The observer owns the generated proxies, wraps nested object fields, and detects changes at
 * overridable-method boundaries. A thread-local call depth makes a nested mutation inside a root
 * method publish once, after the outermost observed method returns. The observer is held strongly
 * by the signal and only weakly by {@link ObjectFieldRegistry}.
 */
@SuppressWarnings("PMD.AvoidAccessibilityAlteration") // The generated proxy constructor may be package-private
final class ObjectFieldObserver {

    private static final Logger LOGGER = Logger.getLogger("com.ultikits.ultitools.signal");
    private static final int MAX_DEPTH = 16;

    private final Object graphLock = new Object();
    private final Set<Object> proxies = Collections.newSetFromMap(new IdentityHashMap<>());
    private final IdentityHashMap<Object, Object> wrapped = new IdentityHashMap<>();
    private final Set<Class<?>> warned = Collections.newSetFromMap(new IdentityHashMap<>());
    private final ThreadLocal<Integer> depth = ThreadLocal.withInitial(() -> 0);
    private final ThreadLocal<Boolean> dirty = ThreadLocal.withInitial(() -> false);

    private volatile Runnable onChanged;
    private volatile boolean active = true;
    private Object rootProxy;

    void setCallback(Runnable callback) {
        Objects.requireNonNull(callback, "callback");
        synchronized (this) {
            if (onChanged != null) {
                throw new IllegalStateException("observer callback is already set");
            }
            onChanged = callback;
        }
    }

    boolean isActive() {
        return active;
    }

    void markInactive() {
        active = false;
    }

    Object wrapRoot(Object value) {
        synchronized (graphLock) {
            if (!active) {
                throw new IllegalStateException("observer is inactive");
            }
            Object proxy = wrap(value, 0);
            rootProxy = proxy;
            pruneUnreachable();
            return proxy;
        }
    }

    Object intercept(MethodInvocation invocation) throws Throwable {
        if (!active) {
            return invocation.proceed();
        }
        Object target = invocation.getTarget();
        enter();
        Object[] before = null;
        try {
            try {
                prepareFields(target);
                before = ObjectFields.snapshot(target);
            } catch (RuntimeException | LinkageError failure) {
                logFailure("prepare", invocation.getMethod(), target, failure);
            }
            return invocation.proceed();
        } finally {
            boolean changed = false;
            try {
                prepareFields(target);
                if (before != null) {
                    changed = !ObjectFields.same(before, ObjectFields.snapshot(target));
                }
            } catch (RuntimeException | LinkageError failure) {
                logFailure("refresh", invocation.getMethod(), target, failure);
            }
            exit(changed);
        }
    }

    void detach() {
        active = false;
        onChanged = null;
        List<Object> registered;
        synchronized (graphLock) {
            registered = new ArrayList<>(proxies);
            proxies.clear();
            wrapped.clear();
            warned.clear();
            rootProxy = null;
        }
        for (Object proxy : registered) {
            ObjectFieldRegistry.unregister(proxy);
        }
    }

    private void pruneUnreachable() {
        if (rootProxy == null) {
            return;
        }
        Set<Object> reachable = Collections.newSetFromMap(new IdentityHashMap<>());
        collectReachable(rootProxy, reachable);

        List<Object> removed = new ArrayList<>();
        for (Object proxy : proxies) {
            if (!reachable.contains(proxy)) {
                removed.add(proxy);
            }
        }
        for (Object proxy : removed) {
            proxies.remove(proxy);
            ObjectFieldRegistry.unregister(proxy);
        }
        wrapped.entrySet().removeIf(entry -> !reachable.contains(entry.getValue()));
    }

    private void collectReachable(Object proxy, Set<Object> reachable) {
        if (!reachable.add(proxy)) {
            return;
        }
        for (Field field : ObjectFields.instanceFields(proxy.getClass())) {
            Object value;
            try {
                value = field.get(proxy);
            } catch (IllegalAccessException ignored) {
                continue;
            }
            if (value != null && proxies.contains(value)) {
                collectReachable(value, reachable);
            }
        }
    }

    private void prepareFields(Object target) {
        synchronized (graphLock) {
            if (!active) {
                return;
            }
            wrapFields(target, 0);
            pruneUnreachable();
        }
    }

    @SuppressWarnings("PMD.CompareObjectsWithEquals") // Identity decides whether the field was replaced by a proxy.
    private void wrapFields(Object target, int depth) {
        if (depth > MAX_DEPTH) {
            return;
        }
        for (Field field : ObjectFields.instanceFields(target.getClass())) {
            Object value;
            try {
                value = field.get(target);
            } catch (IllegalAccessException failure) {
                throw new IllegalStateException("Cannot read field "
                        + field.getDeclaringClass().getName() + "#" + field.getName()
                        + " of " + target.getClass().getName() + ".", failure);
            }
            Object replacement = wrapIfPossible(value, depth + 1);
            if (replacement != value) {
                try {
                    field.set(target, replacement);
                } catch (IllegalAccessException | IllegalArgumentException failure) {
                    throw new IllegalStateException("Cannot observe field "
                            + field.getDeclaringClass().getName() + "#" + field.getName()
                            + " of " + target.getClass().getName() + ".", failure);
                }
            }
        }
    }

    private Object wrapIfPossible(Object value, int depth) {
        if (value == null || depth > MAX_DEPTH) {
            return value;
        }
        Object existing = wrapped.get(value);
        if (existing != null) {
            return existing;
        }
        ObjectValuePolicy.Decision decision;
        try {
            decision = ObjectValuePolicy.decide(value.getClass());
        } catch (RuntimeException | LinkageError failure) {
            warnOnce(value.getClass(), failure);
            return value;
        }
        if (decision != ObjectValuePolicy.Decision.WRAP) {
            return value;
        }
        try {
            return wrap(value, depth);
        } catch (RuntimeException | LinkageError failure) {
            warnOnce(value.getClass(), failure);
            return value;
        }
    }

    private Object wrap(Object original, int depth) {
        Object existing = wrapped.get(original);
        if (existing != null) {
            return existing;
        }
        Class<?> proxyClass = ObservedProxyFactory.proxyClass(original.getClass());
        Object proxy = newProxy(proxyClass, original);
        wrapped.put(original, proxy);
        proxies.add(proxy);
        try {
            ObjectFields.copy(original, proxy);
            wrapFields(proxy, depth);
        } catch (RuntimeException | LinkageError failure) {
            proxies.remove(proxy);
            wrapped.remove(original);
            throw failure;
        }
        ObjectFieldRegistry.register(proxy, this);
        return proxy;
    }

    private static Object newProxy(Class<?> proxyClass, Object original) {
        Constructor<?> constructor;
        try {
            constructor = proxyClass.getDeclaredConstructor();
        } catch (NoSuchMethodException failure) {
            throw new IllegalStateException("No accessible no-arg constructor on "
                    + original.getClass().getName()
                    + ". Add one, or do not use an object value with field observation.", failure);
        }
        try {
            constructor.setAccessible(true);
            return constructor.newInstance();
        } catch (InvocationTargetException failure) {
            throw new IllegalStateException("No-arg constructor for "
                    + original.getClass().getName() + " threw.", failure.getCause());
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("Could not instantiate observed "
                    + original.getClass().getName() + ".", failure);
        }
    }

    private void warnOnce(Class<?> type, Throwable failure) {
        if (warned.add(type)) {
            LOGGER.log(Level.WARNING, "Could not observe nested field of " + type.getName()
                    + "; it stays a plain value.", failure);
        }
    }

    private void enter() {
        depth.set(depth.get() + 1);
    }

    private void exit(boolean changed) {
        if (changed) {
            dirty.set(true);
        }
        int remaining = depth.get() - 1;
        if (remaining > 0) {
            depth.set(remaining);
            return;
        }
        depth.set(0);
        boolean notify = Boolean.TRUE.equals(dirty.get());
        dirty.set(false);
        if (notify) {
            notifyChanged();
        }
    }

    private void notifyChanged() {
        Runnable callback = onChanged;
        if (!active || callback == null) {
            return;
        }
        try {
            callback.run();
        } catch (RuntimeException | LinkageError failure) {
            LOGGER.log(Level.WARNING, "An object-value signal observer failed to publish.", failure);
        }
    }

    private static void logFailure(String phase, Method method, Object target, Throwable failure) {
        LOGGER.log(Level.WARNING, "Could not " + phase + " observed fields of "
                + target.getClass().getName() + " around " + method.getName() + "().", failure);
    }
}
