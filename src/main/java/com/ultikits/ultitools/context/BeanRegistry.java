package com.ultikits.ultitools.context;

import java.util.List;
import java.util.Map;

import com.ultikits.ultitools.annotations.Service;
import com.ultikits.ultitools.exceptions.ContainerException;

/**
 * Public bean registration and lookup for a module or a connected external plugin.
 * Registration is local to that host's container. This interface does not expose
 * container lifecycle operations or prototype scope configuration.
 *
 * @since 7.6.0
 */
public interface BeanRegistry {
    /**
     * Binds an existing instance to an exact type without injecting its fields or running
     * lifecycle hooks. Does not register a bean name.
     *
     * @param <T> the bound type
     * @param type the exact type to bind
     * @param instance the existing instance
     * @throws ContainerException if the container is closing
     * @since 7.6.0
     */
    <T> void registerType(Class<T> type, T instance);

    /**
     * Registers an existing instance by name. The container injects fields and runs
     * initialization hooks when it first manages the instance. Registering the same
     * managed instance under another name does not initialize it again.
     * Initialization runs on the registering thread without holding a container lock.
     * The new binding is available only after initialization succeeds.
     * Concurrent registration of the same instance can wait for its initialization;
     * initialization must not wait for another thread to finish registering that instance.
     *
     * @param name the bean name
     * @param instance the existing instance
     * @throws ContainerException if an already constructed instance needs a proxy or a required
     *                            dependency cannot be resolved during registration, or the
     *                            container closes before registration can complete
     * @since 7.6.0
     */
    void registerSingleton(String name, Object instance);

    /**
     * Registers a singleton definition for the container to construct, optionally using
     * explicit constructor arguments.
     *
     * @param <T> the bean type
     * @param type the class to construct
     * @param constructorArgs the optional constructor arguments
     * @throws ContainerException if the container is closing
     * @since 7.6.0
     */
    <T> void registerBean(Class<T> type, Object... constructorArgs);

    /**
     * Looks up a bean by type, preferring an exact type binding. When distinct instances
     * of the same concrete class are registered under different names with
     * {@link #registerSingleton}, the last registration supplies that exact-class binding.
     * During lazy creation, callbacks must not synchronously wait for another thread to look up
     * the same bean.
     *
     * @param <T> the requested type
     * @param type the requested type
     * @return the resolved bean, or {@code null} if no bean matches
     * @throws ContainerException if lookup reaches assignable candidates and their highest priorities tie
     * @since 7.6.0
     */
    <T> T getBean(Class<T> type);

    /**
     * Looks up a bean by name and checks that it has the requested type.
     * During lazy creation, callbacks must not synchronously wait for another thread to look up
     * the same bean.
     *
     * @param <T> the requested type
     * @param name the bean name
     * @param type the requested type
     * @return the bean, or {@code null} if the name is not found or the bean has the wrong type
     * @since 7.6.0
     */
    <T> T getBean(String name, Class<T> type);

    /**
     * Looks up a bean by name without a type check.
     * During lazy creation, callbacks must not synchronously wait for another thread to look up
     * the same bean.
     *
     * @param name the bean name
     * @return the bean, or {@code null} if the name is not found
     * @since 7.6.0
     */
    Object getBean(String name);

    /**
     * Returns the beans from {@link #getBeansOfType(Class)} in descending {@link Service}
     * priority (zero if unannotated). The same object appears only once by reference
     * identity, even if registered under several names. The order within a tie is unspecified.
     *
     * @param <T> the requested type
     * @param type the requested type
     * @return a new list of the matching beans, empty if there are no matches
     * @since 7.6.0
     */
    <T> List<T> getOrderedBeansOfType(Class<T> type);

    /**
     * Looks up matching named singletons and definitions in this container, creating beans
     * from matching definitions as needed. A bean registered under several names appears
     * once per name. This lookup excludes parent beans and bindings made solely through
     * {@link #registerType}.
     *
     * @param <T> the requested type
     * @param type the requested type
     * @return a new unordered map from matching names to beans, empty if there are no matches
     * @since 7.6.0
     */
    <T> Map<String, T> getBeansOfType(Class<T> type);
}
