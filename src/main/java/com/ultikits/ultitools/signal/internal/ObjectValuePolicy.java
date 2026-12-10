package com.ultikits.ultitools.signal.internal;

import java.lang.reflect.Constructor;
import java.lang.reflect.Modifier;
import java.util.List;

import com.ultikits.ultitools.aop.ProxyFactory;

/**
 * Decides whether an object value can be represented by a generated field-observing proxy.
 *
 * <p>Value types (final classes, records, enums, interfaces, arrays), platform types and existing
 * proxies stay plain values. A mutable user class is wrapped only when it has at least one
 * instance field, at least one overridable method, and an accessible no-arg constructor. A
 * mutable user class that meets none of those conditions is rejected instead of silently losing
 * field notifications.
 */
final class ObjectValuePolicy {

    private static final List<String> PLATFORM_PREFIXES = List.of(
            "java.", "javax.", "jdk.", "sun.", "com.sun.",
            "org.bukkit.", "io.papermc.", "net.kyori.", "net.bytebuddy.",
            "net.minecraft.", "com.mojang.", "com.ultikits.ultitools.");

    enum Decision {
        PLAIN,
        WRAP,
        REJECT
    }

    private ObjectValuePolicy() {
    }

    static Decision decide(Class<?> type) {
        if (isPlainType(type) || !hasObservableShape(type)) {
            return Decision.PLAIN;
        }
        if (!hasProxyableShape(type) || !hasAccessibleNoArgConstructor(type)) {
            return Decision.REJECT;
        }
        return Decision.WRAP;
    }

    static String rejectionMessage(Class<?> type) {
        return "Object value " + type.getName() + " cannot be observed: it must be a non-final, "
                + "non-sealed, concrete class with an accessible no-arg constructor, at least one "
                + "instance field and one overridable method. Add a no-arg constructor, or store a "
                + "value type instead.";
    }

    private static boolean isPlainType(Class<?> type) {
        if (type == null) {
            return true;
        }
        if (hasValueShape(type)) {
            return true;
        }
        return ProxyFactory.isProxyClass(type) || isPlatform(type);
    }

    private static boolean hasValueShape(Class<?> type) {
        if (type.isPrimitive() || type.isArray() || type.isEnum() || type.isRecord()) {
            return true;
        }
        if (type.isInterface() || type.isSynthetic() || type.isHidden()) {
            return true;
        }
        return Modifier.isFinal(type.getModifiers()) || Modifier.isAbstract(type.getModifiers());
    }

    private static boolean hasObservableShape(Class<?> type) {
        return !ObjectFields.instanceFields(type).isEmpty()
                && ObservedProxyFactory.hasInterceptableMethods(type);
    }

    private static boolean hasProxyableShape(Class<?> type) {
        return !type.isSealed() && !type.isLocalClass() && !type.isAnonymousClass();
    }

    private static boolean hasAccessibleNoArgConstructor(Class<?> type) {
        Constructor<?> constructor;
        try {
            constructor = type.getDeclaredConstructor();
        } catch (NoSuchMethodException | SecurityException ignored) {
            return false;
        }
        return !Modifier.isPrivate(constructor.getModifiers());
    }

    private static boolean isPlatform(Class<?> type) {
        String name = type.getName();
        for (String prefix : PLATFORM_PREFIXES) {
            if (name.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }
}
