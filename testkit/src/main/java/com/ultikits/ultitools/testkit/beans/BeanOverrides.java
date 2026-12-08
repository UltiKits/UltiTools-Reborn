package com.ultikits.ultitools.testkit.beans;

import org.jetbrains.annotations.ApiStatus;

import com.ultikits.ultitools.abstracts.UltiToolsPlugin;

/** Module bean replacements for one in-process test class. Use only during {@link ConfigureTestBeans}. */
@ApiStatus.Experimental
@FunctionalInterface
public interface BeanOverrides {
    /**
     * Replaces the single matching component or bean factory in this module, before injection.
     * The caller supplies and owns the instance; the framework will not initialize or dispose of it.
     * The type is a raw class, so it cannot distinguish different generic arguments. Replacing one
     * binding displaces the original component for its other bindings too.
     *
     * @param module a module main class listed in {@code @UltiToolsTest}
     * @param type the exact dependency type to request in that module
     * @param standIn the non-null instance to inject
     * @param <T> dependency type
     */
    <T> void replace(Class<? extends UltiToolsPlugin> module, Class<T> type, T standIn);
}
