package com.ultikits.ultitools.context;

import java.lang.invoke.MethodType;
import java.lang.reflect.Method;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

import com.ultikits.ultitools.annotations.Configuration;

/** A single module's replacement plan, created only by the in-process boot's scanner. */
@ApiStatus.Internal
final class TestBeanReplacements {
    /** The fresh child container, never a server or parent container. */
    private final SimpleContainer container;
    /** Identifies the failing test module without consulting its assembled beans. */
    private final String module;
    /** The test bootstrap's immutable per-module requests; Paper does not supply any. */
    private final Map<Class<?>, Object> requests;
    /** Definitions the test scan actually accepted; overlapping scans of one class count once. */
    private final Set<Definition> definitions = new LinkedHashSet<>();
    /** Test factories whose singleton and aliases were already installed as stand-ins. */
    private final Set<Method> replacedFactories = new HashSet<>();

    /** Called only for a class with replacement requests in an in-process handover. */
    TestBeanReplacements(SimpleContainer container, String module, Map<Class<?>, Object> requests) {
        this.container = container;
        this.module = module;
        this.requests = requests;
    }

    /** Records only successfully discovered components, and only in a test scan. */
    void recordComponent(Class<?> type, String name) {
        definitions.add(new Definition(type, List.of(name), null));
    }

    /**
     * Validates every requested type against discovered declarations before installing any stand-ins.
     * This test-only step does not create configurations, call factories or query a live bean.
     */
    void install(List<Class<?>> configurations, Function<Method, String[]> factoryNames) {
        for (Class<?> configuration : new LinkedHashSet<>(configurations)) {
            recordFactories(configuration, factoryNames);
        }
        Map<Class<?>, Definition> selected = new LinkedHashMap<>();
        Set<Definition> claimed = new HashSet<>();
        var orderedTypes = requests.keySet().stream().sorted(Comparator.comparing(Class::getName)).toList();
        for (Class<?> type : orderedTypes) {
            Definition definition = select(type, requests.get(type));
            if (!claimed.add(definition)) {
                throw invalid(type, "more than one replacement targets " + definition.names());
            }
            selected.put(type, definition);
        }
        selected.forEach((type, definition) -> {
            container.installTestReplacement(type, definition.names(), requests.get(type));
            if (definition.factory() != null) {
                replacedFactories.add(definition.factory());
            }
        });
    }

    /** Whether an in-process scan should skip a factory whose result has already been replaced. */
    boolean replaces(Method method) {
        return replacedFactories.contains(method);
    }

    /** Reads factory metadata only for an in-process replacement request, not for a server scan. */
    private void recordFactories(Class<?> configuration, Function<Method, String[]> factoryNames) {
        try {
            Method[] declared = configuration.getDeclaredMethods();
            for (Method method : declared) {
                if (ComponentScanner.isBeanFactory(method, declared) && method.getParameterCount() == 0
                        && method.getReturnType() != void.class) {
                    Class<?> type = MethodType.methodType(method.getReturnType()).wrap().returnType();
                    definitions.add(new Definition(type, List.of(factoryNames.apply(method)), method));
                }
            }
        } catch (LinkageError unavailable) {
            // The ordinary configuration assembly still reports an unlinkable configuration.
        }
    }

    /** Resolves against the test module's declarations, without inheriting parent beans or priorities. */
    private Definition select(Class<?> type, Object instance) {
        List<Definition> candidates = definitions.stream().filter(d -> type.isAssignableFrom(d.type())).toList();
        if (candidates.isEmpty()) {
            throw invalid(type, "no scanned component or @Bean definition declares this type");
        }
        if (candidates.size() > 1) {
            throw invalid(type, "ambiguous bean definitions " + candidates.stream()
                    .map(d -> d.names().getFirst()).sorted().toList());
        }
        Definition target = candidates.getFirst();
        if (definitions.stream().anyMatch(d -> d != target && d.names().stream().anyMatch(target.names()::contains))) {
            throw invalid(type, "ambiguous bean names " + target.names());
        }
        if (container.hasBindingBeforeTestScan(type, target.names())) {
            throw invalid(type, "this type or bean name already has a framework or configuration binding");
        }
        if (target.factory() == null && target.type().isAnnotationPresent(Configuration.class)
                && !target.type().isInstance(instance)) {
            throw invalid(type, "configuration stand-ins must also implement " + target.type().getName());
        }
        return target;
    }

    /** Reports an invalid test arrangement before the module's components can run. */
    private InvalidTestBeanReplacement invalid(Class<?> type, String reason) {
        return new InvalidTestBeanReplacement("Cannot replace " + type.getName() + " in test module " + module + ": " + reason);
    }

    /** A discovered declaration for a test replacement, including any names of the same factory bean. */
    private record Definition(Class<?> type, List<String> names, @Nullable Method factory) {}
}
