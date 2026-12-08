package com.ultikits.ultitools.context;

import java.lang.reflect.Constructor;
import java.util.List;

/**
 * Opt-in instance supply and constructor filtering for container-created beans.
 * Package a public implementation with a public no-argument constructor and declare
 * its class name in {@code META-INF/services/com.ultikits.ultitools.context.BeanInstantiationExtension}
 * in the module or connected external plugin's own JAR or compiled class directory.
 * If multiple modules declare the same provider class name, each uses the class first
 * resolved by the shared module loader, which searches module JARs in filename order.
 * Factory methods and entry points constructed outside the bean container do not use this extension.
 * An exception thrown by either callback fails creation of the corresponding bean.
 *
 * @since 7.5.0
 */
public interface BeanInstantiationExtension {

    /**
     * Supplies an existing instance instead of constructing a bean. The first non-null result
     * is used for ordinary bean assembly without creating an AOP subclass. A singleton already
     * managed by this container or an ancestor is reused without another lifecycle pass.
     *
     * @param declaredType the declared bean class
     * @return an instance assignable to {@code declaredType}, or {@code null} to leave this bean to other extensions or the container
     * @since 7.5.0
     */
    default Object existingInstance(Class<?> declaredType) {
        return null;
    }

    /**
     * Filters the remaining candidates when no extension supplied an instance. The container
     * retains the original order and selection rules: no-argument first, otherwise most parameters;
     * explicit constructor arguments must still match. Returning {@code null}, an empty list, or
     * an element not in the input fails bean creation and identifies the extension and bean.
     *
     * @param declaredType the declared bean class
     * @param instantiatedType the actual class to instantiate, which can be an AOP subclass
     * @param candidates the unmodifiable list of remaining constructors
     * @return a non-empty subset of {@code candidates}
     * @since 7.5.0
     */
    default List<Constructor<?>> constructorCandidates(Class<?> declaredType, Class<?> instantiatedType,
            List<Constructor<?>> candidates) {
        return candidates;
    }
}
