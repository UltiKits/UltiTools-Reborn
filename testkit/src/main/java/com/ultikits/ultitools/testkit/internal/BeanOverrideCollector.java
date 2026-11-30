package com.ultikits.ultitools.testkit.internal;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.platform.commons.support.AnnotationSupport;
import org.junit.platform.commons.support.HierarchyTraversalMode;
import org.junit.platform.commons.support.ReflectionSupport;

import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.testkit.beans.BeanOverrides;
import com.ultikits.ultitools.testkit.beans.ConfigureTestBeans;

/** Collects test declarations; only the framework's scanner knows which bean definitions actually exist. */
final class BeanOverrideCollector implements BeanOverrides {
    private final List<Class<? extends UltiToolsPlugin>> modules;
    private final Map<Class<? extends UltiToolsPlugin>, Map<Class<?>, Object>> bindings;
    private volatile boolean closed;

    private BeanOverrideCollector(List<Class<? extends UltiToolsPlugin>> modules,
                                  Map<Class<? extends UltiToolsPlugin>, Map<Class<?>, Object>> bindings) {
        this.bindings = bindings;
        this.modules = modules;
    }

    static List<Method> configureMethods(Class<?> testClass) {
        return AnnotationSupport.findAnnotatedMethods(testClass, ConfigureTestBeans.class, HierarchyTraversalMode.TOP_DOWN);
    }

    static Map<Class<? extends UltiToolsPlugin>, Map<Class<?>, Object>> collect(
            Class<?> testClass, List<Class<? extends UltiToolsPlugin>> modules) {
        Map<Class<? extends UltiToolsPlugin>, Map<Class<?>, Object>> bindings = new LinkedHashMap<>();
        for (var method : configureMethods(testClass)) {
            if (!Modifier.isStatic(method.getModifiers()) || method.getReturnType() != void.class
                    || method.getParameterCount() != 1 || method.getParameterTypes()[0] != BeanOverrides.class) {
                throw InProcessDiagnostic.CONFIGURATION.failure(method + " must be static void with one BeanOverrides parameter.", null);
            }
            var collector = new BeanOverrideCollector(modules, bindings);
            try {
                ReflectionSupport.invokeMethod(method, null, collector);
            } finally {
                collector.closed = true;
            }
        }
        return bindings;
    }

    @Override
    public <T> void replace(Class<? extends UltiToolsPlugin> module, Class<T> type, T standIn) {
        if (closed) {
            throw InProcessDiagnostic.CONFIGURATION.failure("BeanOverrides.replace is only valid inside its @ConfigureTestBeans callback.", null);
        }
        if (module == null || !modules.contains(module)) {
            throw InProcessDiagnostic.BEAN_MODULE.failure("Replacement module " + typeName(module)
                    + " is not listed. Listed modules: " + modules.stream().map(Class::getName).toList() + ".", null);
        }
        if (type == null || !type.isInstance(standIn)) {
            throw InProcessDiagnostic.BEAN_INSTANCE.failure("Replacement in " + module.getName() + " expected " + typeName(type)
                    + " but received " + typeName(standIn == null ? null : standIn.getClass()) + ".", null);
        }
        if (bindings.computeIfAbsent(module, ignored -> new LinkedHashMap<>()).putIfAbsent(type, standIn) != null) {
            throw InProcessDiagnostic.BEAN_DUPLICATE.failure("A replacement for " + module.getName() + " / " + type.getName()
                    + " was declared more than once.", null);
        }
    }

    private static String typeName(Class<?> type) {
        return type == null ? "null" : type.getName();
    }
}
