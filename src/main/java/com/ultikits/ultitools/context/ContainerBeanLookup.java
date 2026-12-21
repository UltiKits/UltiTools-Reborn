package com.ultikits.ultitools.context;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.annotations.Component;
import com.ultikits.ultitools.annotations.Service;
import com.ultikits.ultitools.context.SimpleContainer.BeanCreation;
import com.ultikits.ultitools.context.SimpleContainer.BeanScope;
import com.ultikits.ultitools.exceptions.ContainerException;

import org.bukkit.command.CommandExecutor;
import org.bukkit.command.TabCompleter;
import org.bukkit.command.TabExecutor;
import org.bukkit.plugin.Plugin;

final class ContainerBeanLookup {
    private static final Object LOCAL_MISS = new Object();
    private final SimpleContainer container;

    ContainerBeanLookup(SimpleContainer container) {
        this.container = container;
    }

    Object getBean(String name) {
        long generation = container.closeGeneration;
        throwIfUnresolvable(name);
        Object bean = container.getSingleton(name, true);
        if (bean != null) {
            return bean;
        }

        BeanDefinition definition = container.beanDefinitions.get(name);
        if (definition != null) {
            if (!definition.isSingleton()) {
                return container.beanAssembly().createPrototype(name, definition, generation);
            }
            return container.withCreationLock(name, generation, () -> {
                try (BeanCreation creation = container.beginCreation(name, generation)) {
                    throwIfUnresolvable(name);
                    Object published = container.singletonObjects.get(name);
                    return published == null ? container.beanAssembly().createBean(name, definition, creation) : published;
                }
            });
        }

        Supplier<Object> supplier = container.suppliers.get(name);
        if (supplier != null) {
            return getSuppliedBean(name, supplier, generation);
        }

        if (container.parent != null) {
            return container.parent.getBean(name);
        }
        return null;
    }

    private Object getSuppliedBean(String name, Supplier<Object> supplier, long generation) {
        if (container.beanScopes.getOrDefault(name, BeanScope.SINGLETON) != BeanScope.SINGLETON) {
            return supplier.get();
        }
        return container.withCreationLock(name, generation, () -> {
            try (BeanCreation creation = container.beginCreation(name, generation)) {
                Object published = container.singletonObjects.get(name);
                if (published != null) {
                    return published;
                }
                Object supplied = Objects.requireNonNull(supplier.get());
                Object managed = container.claimInstance(creation, supplied);
                if (managed != null) {
                    return container.commitCreation(creation, managed,
                            () -> container.addSingletonAlias(name, managed), null);
                }
                return container.commitCreation(creation, supplied,
                        () -> container.bindOwnedSingleton(name, supplied), supplied);
            }
        });
    }

    private void throwIfUnresolvable(String name) {
        // Fast-path: a bean already proven deterministically unresolvable (07-23) is never
        // retried -- rethrow its ORIGINAL exception type, never null. A null return would flow
        // into AutowireFactory.autowireBean's `dependency == null` branch and, for any OTHER bean
        // with a required=true field of the SAME poisoned type, convert what is today a reliably
        // caught LinkageError into an uncaught ContainerException that
        // preInstantiateSingletons's narrow catch does NOT catch -- silently turning today's
        // correct per-bean skip into a NEW whole-module abort for a different bean. Only these
        // two types are ever stored (see createBean's catch below), so the two checks are
        // exhaustive.
        Throwable memoized = container.unresolvableBeans.get(name);
        if (memoized != null) {
            if (memoized instanceof RuntimeException) {
                throw (RuntimeException) memoized;
            }
            if (memoized instanceof Error) {
                throw (Error) memoized;
            }
        }
    }

    @SuppressWarnings("unchecked")
    <T> T getBean(Class<T> type) {
        long generation = container.closeGeneration;
        Object bean = container.typeBinding(type);
        if (bean != null) {
            return (T) bean;
        }

        Supplier<Object> supplier = container.typeSuppliers.get(type);
        if (supplier != null) {
            Object pending = container.pendingReference(type);
            if (pending != null) {
                return type.cast(pending);
            }
            return (T) container.withCreationLock(type, generation, () -> {
                try (BeanCreation creation = container.beginCreation(type, generation)) {
                    Object published = container.typeMappings.get(type);
                    if (published != null) {
                        return published;
                    }
                    Object supplied = Objects.requireNonNull(supplier.get());
                    return container.commitCreation(creation, supplied,
                            () -> container.typeMappings.computeIfAbsent(type, key -> supplied), null);
                }
            });
        }

        // Check bean definitions and create bean if found -- but only take this shortcut for a
        // genuine self-match. getBeanName(type) synthesizes a decapitalized default name when
        // `type` carries no explicit @Component/@Service of its own -- for an INTERFACE (the
        // exact case this by-type lookup exists for), that default is just "decapitalize the
        // interface's own simple name". If an unrelated implementer happens to be registered
        // under that exact name (an ordinary, Spring-idiomatic naming choice: e.g.
        // @Service("notificationService") on some impl of NotificationService), returning it
        // here unconditionally would bypass the priority/ambiguity adjudication below entirely,
        // even when a strictly higher-priority implementer also exists (CR-01).
        //
        // Two cases are still trusted as a deliberate, specific request and skip adjudication,
        // matching Spring's own precedent that a by-name resolution is more specific than a
        // by-type one (DefaultListableBeanFactory#resolveNamedBean) -- but note Spring itself
        // never derives that name from the requested TYPE the way getBeanName(type) does here;
        // it only trusts a name the caller or the bean itself explicitly supplied:
        //   1. `type` IS the registered class -- querying a concrete class by itself always
        //      resolves to itself, exactly the exactNameMatchStillShortCircuits case.
        //   2. `type` itself explicitly declares @Component/@Service(value = beanName) -- i.e.
        //      beanName did NOT come from getBeanName's decapitalized-default fallback, but from
        //      a real annotation on `type`. This is `type` naming its own registration, not an
        //      unrelated class's registration happening to collide with a synthesized guess.
        // Anything else falls through to the same candidate-set/priority adjudication every
        // other by-type lookup goes through.
        String beanName = getBeanName(type);
        BeanDefinition definition = container.beanDefinitions.get(beanName);
        if (definition != null && type.isAssignableFrom(definition.getBeanClass())
                && (definition.getBeanClass().equals(type) || declaresOwnBeanName(type))) {
            T namedBean = container.getBean(beanName, type);
            if (namedBean != null) {
                return namedBean;
            }
        }

        return (T) resolveAssignableBean(type);
    }

    @SuppressWarnings("PMD.CompareObjectsWithEquals")
    private <T> Object resolveAssignableBean(Class<T> type) {
        Map<Class<?>, Object> resolutionCache = container.resolvedTypeCache;
        Map<String, Object> singletons = container.visibleSingletons();
        // Creator-local candidates and callbacks filtered by the current host binding can vary
        // independently of singleton publication. Neither may use the shared cache.
        boolean commandCallback = type == CommandExecutor.class || type == TabCompleter.class || type == TabExecutor.class;
        if (!commandCallback && singletons == container.singletonObjects) {
            Object cached = resolutionCache.get(type);
            if (cached == LOCAL_MISS) {
                return lookupParentOnMiss(type, null);
            }
            if (cached != null) {
                return cached;
            }
        } else {
            resolutionCache = null;
        }

        // Decide the winner on descriptors first, and construct only the winner (C58, P-09).
        // Every assignable candidate in this container is described without being built: an
        // existing singleton instance by its own class, and a definition whose name has no
        // singleton instance yet by its definition's bean class. Building every candidate
        // before choosing (the previous getOrderedBeansOfType call) constructed losers for
        // nothing, and a losing candidate whose constructor needed the requested type re-entered
        // its own creation until the stack overflowed. Spring does the same:
        // DefaultListableBeanFactory.findAutowireCandidates records a not-yet-created candidate's
        // type and instantiates only the one it selects.
        Object host = commandCallback ? container.typeMappings.getOrDefault(UltiToolsPlugin.class, container.typeMappings.get(Plugin.class)) : null;
        List<ByTypeCandidate> candidates = describeCandidates(type, singletons);
        if (host != null) {
            candidates.removeIf(candidate -> candidate.instance == host);
        }

        if (candidates.isEmpty()) {
            // Cache only a local absence. The parent may be replaced or publish a new service
            // at any time. A root must not retain classes from a child that missed here.
            if (resolutionCache != null && container.parent != null) {
                resolutionCache.put(type, LOCAL_MISS);
            }
            return lookupParentOnMiss(type, host);
        }

        return resolveWinner(type, candidates, resolutionCache);
    }

    // Cache only the exact instance published under the winning name.
    @SuppressWarnings("PMD.CompareObjectsWithEquals")
    private <T> Object resolveWinner(Class<T> type, List<ByTypeCandidate> candidates,
            Map<Class<?>, Object> resolutionCache) {
        if (candidates.size() > 1) {
            // Only the top two matter: a tie further down the list, among beans that already
            // lose to the top candidate, is not ambiguous. Nothing has been constructed yet.
            ByTypeCandidate first = candidates.get(0);
            ByTypeCandidate second = candidates.get(1);
            if (first.priority == second.priority) {
                throw ContainerException.ambiguousBeanType(type, first.candidateClass, second.candidateClass);
            }
        }

        // Adjudicate before caching: this is reached only once exactly one winner is
        // determined -- either there was a single candidate, or priority broke the tie (D-12).
        // A winning definition is created through getBean(String), so its thread-safe creation
        // and its 07-23 fast path (a deterministically unresolvable bean rethrows its original
        // error) apply unchanged; a losing one is never touched.
        ByTypeCandidate winner = candidates.get(0);
        Object bean = winner.instance != null ? winner.instance : container.getBean(winner.name);
        if (!type.isInstance(bean)) {
            return null;
        }
        if (resolutionCache == null) {
            container.recordLookup(winner.name);
        } else if (container.singletonObjects.get(winner.name) == bean) {
            resolutionCache.put(type, bean);
        }
        return bean;
    }

    private <T> T lookupParentOnMiss(Class<T> type, Object host) {
        // Total miss in this container -- only now is the parent consulted, so a child that
        // has any candidates (even an ambiguous pair that goes on to throw) never falls
        // through to a parent's unrelated bean (D-13).
        if (container.parent != null && host == null) {
            T inherited = container.parent.getBean(type);
            Object externalPlugin = container.typeMappings.get(Plugin.class);
            // A Plugin binding without a module owner identifies an external plugin container.
            if (inherited instanceof UltiTools && externalPlugin != null
                    && !container.typeMappings.containsKey(UltiToolsPlugin.class)) {
                return type.isInstance(externalPlugin) ? type.cast(externalPlugin) : null;
            }
            return inherited;
        }
        return null;
    }

    /**
     * Describes, without constructing anything, every candidate in this container (not the
     * parent) that {@link #getBean(Class)} adjudicates for {@code type}, ordered by
     * {@code @Service(priority)} descending (C58, P-09).
     * <ul>
     *   <li>Each singleton instance assignable to {@code type}, once by reference identity -- an
     *       object bound under two names (e.g. DependenceManagers' TeleportService and
     *       EmailService, each aliased under a short name plus the interface FQN) is one candidate,
     *       while two distinct objects stay two even if {@code equals()}. Its priority is read
     *       off its own class, so a proxied bean's priority is read correctly: ProxyFactory
     *       copies the target's annotations onto the generated subclass.</li>
     *   <li>Each bean definition assignable to {@code type} whose name the singleton pass did not
     *       see, with the priority of its definition's bean class. Deterministically
     *       unresolvable definitions are deliberately <em>not</em> filtered out (07-23): for a
     *       sole poisoned implementor, filtering would turn its original error into a null
     *       resolution and an uncaught failure for a different bean.</li>
     * </ul>
     * The definition pass skips only the names the singleton pass collected, never a name that has
     * a singleton by the time the definition pass reads it: another thread may create a candidate
     * between the two passes, and skipping it by the live map would leave it in neither pass, so
     * the lookup would return {@code null} or settle on a lower-priority candidate. Such a candidate
     * is described by its new instance (once by identity, as above), and the winner is unchanged.
     * The sort is stable, so candidates of equal priority keep the order above.
     *
     * @param type the requested type
     * @param singletons registrations visible to this lookup
     * @return the ordered candidates; empty when this container has none
     */
    private List<ByTypeCandidate> describeCandidates(Class<?> type, Map<String, Object> singletons) {
        List<ByTypeCandidate> candidates = new ArrayList<>();
        Map<Object, Boolean> seenByIdentity = new IdentityHashMap<>();
        Set<String> namesWithSingleton = new HashSet<>();
        for (Map.Entry<String, Object> entry : singletons.entrySet()) {
            Object instance = entry.getValue();
            namesWithSingleton.add(entry.getKey());
            if (type.isInstance(instance) && seenByIdentity.put(instance, Boolean.TRUE) == null) {
                Class<?> instanceClass = instance.getClass();
                candidates.add(new ByTypeCandidate(entry.getKey(), instance, instanceClass,
                        getServicePriority(instanceClass)));
            }
        }
        for (Map.Entry<String, BeanDefinition> entry : container.beanDefinitions.entrySet()) {
            Class<?> beanClass = entry.getValue().getBeanClass();
            if (!type.isAssignableFrom(beanClass) || namesWithSingleton.contains(entry.getKey())) {
                continue;
            }
            Object appeared = container.singletonObjects.get(entry.getKey());
            if (appeared == null) {
                candidates.add(new ByTypeCandidate(entry.getKey(), null, beanClass,
                        getServicePriority(beanClass)));
            } else if (type.isInstance(appeared) && seenByIdentity.put(appeared, Boolean.TRUE) == null) {
                // Created by another thread after the singleton pass: described by its instance.
                Class<?> instanceClass = appeared.getClass();
                candidates.add(new ByTypeCandidate(entry.getKey(), appeared, instanceClass,
                        getServicePriority(instanceClass)));
            }
        }
        candidates.sort((a, b) -> Integer.compare(b.priority, a.priority)); // descending
        return candidates;
    }

    /**
     * One by-type candidate as {@link #describeCandidates(Class, Map)} sees it: a name, the existing
     * instance if there is one, and the class its priority is read from.
     */
    private static final class ByTypeCandidate {
        private final String name;
        private final Object instance;
        private final Class<?> candidateClass;
        private final int priority;

        private ByTypeCandidate(String name, Object instance, Class<?> candidateClass, int priority) {
            this.name = name;
            this.instance = instance;
            this.candidateClass = candidateClass;
            this.priority = priority;
        }
    }

    boolean hasConstructedInstanceOfType(Class<?> type) {
        for (Map.Entry<Class<?>, Object> entry : container.typeMappings.entrySet()) {
            if (type.isInstance(entry.getValue())) {
                return true;
            }
        }
        for (String beanName : container.getBeanNamesForType(type)) {
            if (type.isInstance(container.getSingleton(beanName, false))) {
                return true;
            }
        }
        return container.parent != null && container.parent.hasConstructedInstanceOfType(type);
    }

    String[] getBeanNamesForType(Class<?> type) {
        Set<String> beanNames = new HashSet<>();
        Map<String, Object> singletons = container.visibleSingletons();

        // Check singletons
        for (Map.Entry<String, Object> entry : singletons.entrySet()) {
            if (type.isInstance(entry.getValue())) {
                beanNames.add(entry.getKey());
            }
        }

        // Check bean definitions by class type (no instantiation needed)
        for (Map.Entry<String, BeanDefinition> entry : container.beanDefinitions.entrySet()) {
            // 07-23: never offer a name already proven deterministically unresolvable -- this is
            // the fix for PluginManager.validateCommandExecutorContracts's uncaught retry (and
            // the identically-shaped CommandManager.registerAll/ListenerManager.registerAll):
            // all three enumerate via this method, then call getBean() per returned name.
            if (container.unresolvableBeans.containsKey(entry.getKey())) {
                continue;
            }
            if (matchesLocalType(singletons, entry.getKey(), entry.getValue().getBeanClass(), type)) {
                beanNames.add(entry.getKey());
            }
        }

        // Check suppliers using cached type information (avoiding instantiation)
        for (Map.Entry<String, Class<?>> entry : container.supplierTypes.entrySet()) {
            if (matchesLocalType(singletons, entry.getKey(), entry.getValue(), type)) {
                beanNames.add(entry.getKey());
            }
        }

        // Check parent container
        if (container.parent != null) {
            String[] parentNames = container.parent.getBeanNamesForType(type);
            beanNames.addAll(Arrays.asList(parentNames));
        }

        return beanNames.toArray(new String[0]);
    }

    /**
     * Generate bean name for class.
     */
    static <T> String getBeanName(Class<T> type) {
        Component component = type.getAnnotation(Component.class);
        if (component != null && !component.value().isEmpty()) {
            return component.value();
        }
        Service service = type.getAnnotation(Service.class);
        if (service != null && !service.value().isEmpty()) {
            return service.value();
        }
        // Default to simple class name with first letter lowercase
        String className = type.getSimpleName();
        return Character.toLowerCase(className.charAt(0)) + className.substring(1);
    }

    /**
     * True iff {@code type} itself carries an explicit {@code @Component(value = ...)} or
     * {@code @Service(value = ...)} name -- the same condition {@link #getBeanName(Class)} checks
     * before falling back to a decapitalized-simple-name guess.
     * <p>
     * Used by {@link #getBean(Class)}'s by-name shortcut (CR-01) to tell a deliberate, specific
     * request ("{@code type} declares this exact name as its own") apart from an accidental
     * collision between an unrelated implementer's explicit bean name and an interface's
     * synthesized default -- only the former is a genuine self-match that should skip the
     * priority/ambiguity adjudication a few lines below.
     *
     * @param type the requested type to check
     * @return true if {@code type} declares its own non-empty {@code @Component}/{@code @Service} name
     */
    private static boolean declaresOwnBeanName(Class<?> type) {
        Component component = type.getAnnotation(Component.class);
        if (component != null && !component.value().isEmpty()) {
            return true;
        }
        Service service = type.getAnnotation(Service.class);
        return service != null && !service.value().isEmpty();
    }

    String[] getBeanDefinitionNames() {
        Set<String> names = new HashSet<>();
        names.addAll(container.visibleSingletons().keySet());
        names.addAll(container.suppliers.keySet());
        names.addAll(container.beanDefinitions.keySet());
        return names.toArray(new String[0]);
    }

    private static boolean matchesLocalType(Map<String, Object> singletons, String name,
            Class<?> declaredType, Class<?> type) {
        Object singleton = singletons.get(name);
        return singleton == null ? type.isAssignableFrom(declaredType) : type.isInstance(singleton);
    }

    <T> Map<String, T> getBeansOfType(Class<T> type) {
        Map<String, T> result = new HashMap<>();

        // A singleton shadows its definition even when it does not match the requested type.
        Set<String> namesWithSingleton = new HashSet<>();
        for (Map.Entry<String, Object> entry : container.visibleSingletons().entrySet()) {
            namesWithSingleton.add(entry.getKey());
            if (type.isInstance(entry.getValue())) {
                container.recordLookup(entry.getKey());
                result.put(entry.getKey(), type.cast(entry.getValue()));
            }
        }

        for (Map.Entry<String, BeanDefinition> entry : container.beanDefinitions.entrySet()) {
            String name = entry.getKey();
            if (!namesWithSingleton.contains(name) && type.isAssignableFrom(entry.getValue().getBeanClass())) {
                // The binding may have changed since the singleton pass.
                Object bean = container.getBean(name);
                if (type.isInstance(bean)) {
                    result.put(name, type.cast(bean));
                }
            }
        }

        return result;
    }

    <T> List<T> getOrderedBeansOfType(Class<T> type) {
        Map<String, T> beans = container.getBeansOfType(type);

        // Identity-dedup before ordering: getBeansOfType() is keyed by bean NAME, so the same
        // singleton instance registered under two names (e.g. DependenceManagers.initCoreServices()
        // deliberately registers TeleportService/EmailService twice each --
        // once under a short internal name, once under the interface's FQN, so both getBean(String)
        // and getBean(Class) resolve it) appears as two separate map entries whose VALUES are the
        // same object. Without this dedup, getBean(Class)'s ambiguity check below sees that one
        // object twice and throws a false "ambiguous" error naming the same instance against
        // itself (regression caught by real-machine UAT on PR #352).
        //
        // IdentityHashMap (== semantics), not a HashSet/equals()-based dedup: a bean may override
        // equals()/hashCode(), and two DISTINCT instances of the same class that happen to be
        // equal must still be counted as two separate candidates so the ambiguity check below can
        // still refuse a genuine tie (SILENT-06 / this milestone's own success criterion). Only
        // reference identity -- the same object reached through two names -- collapses to one.
        Map<T, Boolean> seenByIdentity = new IdentityHashMap<>();
        List<T> result = new ArrayList<>();
        for (T bean : beans.values()) {
            if (seenByIdentity.put(bean, Boolean.TRUE) == null) {
                result.add(bean);
            }
        }

        result.sort((a, b) -> {
            int priorityA = getServicePriority(a.getClass());
            int priorityB = getServicePriority(b.getClass());
            return Integer.compare(priorityB, priorityA); // Descending order
        });
        return result;
    }

    <T> T getHighestPriorityBean(Class<T> type) {
        List<T> ordered = container.getOrderedBeansOfType(type);
        return ordered.isEmpty() ? null : ordered.get(0);
    }

    /**
     * Get service priority from @Service annotation.
     *
     * @param clazz the class to check
     * @return priority value (default 0)
     */
    private static int getServicePriority(Class<?> clazz) {
        Service service = clazz.getAnnotation(Service.class);
        return service != null ? service.priority() : 0;
    }

    boolean isSingleton(String name) {
        BeanDefinition definition = container.beanDefinitions.get(name);
        if (definition != null) {
            return definition.isSingleton();
        }
        BeanScope scope = container.beanScopes.get(name);
        return scope == null || scope == BeanScope.SINGLETON;
    }

    boolean isPrototype(String name) {
        BeanDefinition definition = container.beanDefinitions.get(name);
        if (definition != null) {
            return definition.isPrototype();
        }
        BeanScope scope = container.beanScopes.get(name);
        return scope == BeanScope.PROTOTYPE;
    }

    Class<?> getType(String name) {
        Class<?> type = container.beanTypes.get(name);
        if (type != null) {
            return type;
        }

        Object bean = container.visibleSingletons().get(name);
        if (bean != null) {
            return bean.getClass();
        }

        BeanDefinition definition = container.beanDefinitions.get(name);
        if (definition != null) {
            return definition.getBeanClass();
        }

        return null;
    }
}
