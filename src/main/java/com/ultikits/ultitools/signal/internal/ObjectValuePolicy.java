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
        if (type == null || type.isPrimitive() || type.isArray() || type.isEnum()
                || type.isRecord() || type.isInterface() || type.isSynthetic()
                || type.isHidden()) {
            return Decision.PLAIN;
        }
        if (Modifier.isFinal(type.getModifiers()) || Modifier.isAbstract(type.getModifiers())) {
            return Decision.PLAIN;
        }
        if (ProxyFactory.isProxyClass(type) || isPlatform(type)) {
            return Decision.PLAIN;
        }
        if (ObjectFields.instanceFields(type).isEmpty()
                || !ObservedProxyFactory.hasInterceptableMethods(type)) {
            return Decision.PLAIN;
        }
        if (type.isSealed() || type.isLocalClass() || type.isAnonymousClass()) {
            return Decision.REJECT;
        }
        Constructor<?> constructor;
        try {
            constructor = type.getDeclaredConstructor();
        } catch (NoSuchMethodException | SecurityException ignored) {
            return Decision.REJECT;
        }
        if (Modifier.isPrivate(constructor.getModifiers())) {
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
