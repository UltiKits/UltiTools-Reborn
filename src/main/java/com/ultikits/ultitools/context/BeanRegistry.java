package com.ultikits.ultitools.context;

import java.util.List;
import java.util.Map;

import com.ultikits.ultitools.annotations.Component;
import com.ultikits.ultitools.annotations.Service;
import com.ultikits.ultitools.exceptions.ContainerException;

/**
 * Public bean registration and lookup for a module or a connected external plugin.
 * Registration is local to that host's container. This interface does not expose
 * container lifecycle operations or prototype scope configuration.
 * <p>
 * Registration and lookup are safe to call concurrently while the registry is valid.
 * This does not make returned beans or their methods thread-safe. First-time singleton
 * creation is serialized within each container. Constructors and
 * initialization callbacks run on the creating thread. If a callback waits for another
 * thread that needs to create an unpublished singleton in the same container, both threads
 * can block each other, even if they need different beans. Looking up an already published
 * bean does not wait for the creation lock.
 * <p>
 * Single-bean lookups fall back to the parent (the framework's shared container) if there
 * is no local match. The container remembers {@link LinkageError} and
 * {@link TypeNotPresentException} from bean creation and rethrows them on later lookups
 * of that bean instead of retrying or falling back to the parent. Other creation failures
 * are not cached; lookup retries creation the next time.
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
     * Initialization runs on the registering thread outside the container's bookkeeping lock.
     * The new binding is available only after initialization succeeds.
     * Reusing a name for a different instance replaces its binding. If no other name in this
     * container refers to the replaced instance, all local type bindings to it are removed
     * and it does not receive {@code @PreDestroy} from this container.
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
     * explicit constructor arguments. The name comes from a nonempty {@link Component#value()}
     * or {@link Service#value()} on the class (in that order), otherwise from the simple class
     * name with its first character lowercased.
     *
     * @param <T> the bean type
     * @param type the class to construct
     * @param constructorArgs the optional constructor arguments
     * @throws ContainerException if the name cannot be determined or the definition cannot be
     *                            registered, including while the container is closing
     * @since 7.6.0
     */
    <T> void registerBean(Class<T> type, Object... constructorArgs);

    /**
     * Looks up a bean by type, preferring an exact type binding. When distinct instances
     * of the same concrete class are registered under different names with
     * {@link #registerSingleton}, the last registration supplies that exact-class binding.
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
