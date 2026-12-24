package com.ultikits.ultitools.testkit.server;

import java.lang.reflect.AccessibleObject;
import java.lang.reflect.InvocationTargetException;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Stream;

/**
 * Looks up server members by name, because the test kit compiles against the Paper API only. Lookups record what
 * is missing instead of failing, so one message can name everything a new Paper version changed.
 */
class PaperReflection {
    private final ClassLoader loader;
    private final String version;
    private final Set<String> missing = new LinkedHashSet<>();

    /** A resolved member; {@code target} is null for static methods, static fields and constructors. */
    interface Call {
        /** Invokes a method or constructor. A field is read without arguments and written with one. */
        Object on(Object target, Object... arguments);
    }

    private interface Invocation {
        Object run(Object target, Object... arguments) throws ReflectiveOperationException;
    }

    PaperReflection(ClassLoader loader, String version) {
        this.loader = loader;
        this.version = version;
    }

    final Class<?> type(String name) {
        try {
            // nosemgrep: java.lang.security.audit.unsafe-reflection.unsafe-reflection -- Names are constants in the kit.
            return Class.forName(name, false, loader);
        } catch (ClassNotFoundException | LinkageError absent) {
            missing.add(name);
            return null;
        }
    }

    final Call method(String type, String name, int parameters) {
        return member(type, "#" + name + " with " + parameters + " parameter(s)", Class::getMethods,
                method -> method.getName().equals(name) && method.getParameterCount() == parameters && !method.isBridge(),
                method -> method::invoke);
    }

    /** Matches the simple names of the parameter types, so a changed packet layout counts as missing. */
    final Call constructor(String type, String... parameters) {
        return member(type, "(" + String.join(", ", parameters) + ")", Class::getConstructors,
                constructor -> List.of(parameters).equals(
                        Stream.of(constructor.getParameterTypes()).map(Class::getSimpleName).toList()),
                constructor -> (target, arguments) -> constructor.newInstance(arguments));
    }

    final Call field(String type, String name) {
        return member(type, "." + name, Class::getDeclaredFields, field -> field.getName().equals(name),
                field -> (target, arguments) -> {
                    if (arguments.length == 0) {
                        return field.get(target);
                    }
                    field.set(target, arguments[0]);
                    return null;
                });
    }

    /** Call this before using any member: unresolved ones are null. */
    final void requireAll() {
        if (!missing.isEmpty()) {
            throw new IllegalStateException("Test players do not support Paper " + version
                    + " yet. Missing server members: " + String.join("; ", missing));
        }
    }

    private <T extends AccessibleObject> Call member(String type, String suffix, Function<Class<?>, T[]> members,
                                                     Predicate<T> wanted, Function<T, Invocation> access) {
        Class<?> owner = type(type);
        if (owner == null) {
            return null;
        }
        String label = type + suffix;
        T member = Stream.of(members.apply(owner)).filter(wanted).findFirst().orElse(null);
        if (member == null) {
            missing.add(label);
            return null;
        }
        member.setAccessible(true); // NOPMD - the server keeps some of these members private
        Invocation invocation = access.apply(member);
        return (target, arguments) -> {
            try {
                return invocation.run(target, arguments);
            } catch (InvocationTargetException thrown) {
                throw failed(label, thrown.getCause());
            } catch (ReflectiveOperationException | IllegalArgumentException failure) {
                throw failed(label, failure);
            }
        };
    }

    private IllegalStateException failed(String label, Throwable cause) {
        return new IllegalStateException(label + " failed on Paper " + version + ": " + cause, cause);
    }
}
