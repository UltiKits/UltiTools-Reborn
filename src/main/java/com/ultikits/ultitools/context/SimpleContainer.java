package com.ultikits.ultitools.context;

import com.ultikits.ultitools.config.ConfigOwner;
import java.lang.ref.ReferenceQueue;
import java.lang.ref.WeakReference;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.annotations.Component;
import com.ultikits.ultitools.annotations.ComponentScan;
import com.ultikits.ultitools.annotations.ExceptionCatch;
import com.ultikits.ultitools.annotations.PostConstruct;
import com.ultikits.ultitools.annotations.PreDestroy;
import com.ultikits.ultitools.annotations.Service;
import com.ultikits.ultitools.annotations.Transactional;
import com.ultikits.ultitools.aop.AopEligibility;
import com.ultikits.ultitools.aop.ProxyFactory;
import com.ultikits.ultitools.bootstrap.BootstrapResult;
import com.ultikits.ultitools.exceptions.ContainerException;
import com.ultikits.ultitools.exceptions.Diagnostic;
import com.ultikits.ultitools.exceptions.ErrorCode;
import com.ultikits.ultitools.utils.ModuleScanDiagnostics;
import com.ultikits.ultitools.utils.ReflectionUtil;

import org.jetbrains.annotations.ApiStatus;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.TabCompleter;
import org.bukkit.command.TabExecutor;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.Nullable;

/**
 * Simple dependency injection container to replace Spring ApplicationContext.
 * <p>
 * One reentrant creation lock per container serializes first-time singleton creation, including
 * its callbacks. Same-thread dependencies can create recursively or read their own early references.
 * Published lookups and pure registration bookkeeping do not take the creation lock. Prototypes
 * do not take it unless their dependencies need singleton creation.
 * <p>
 * Lock order is creation lock before {@code singletonLock}, and child before parent for dependency
 * lookup and ownership checks. {@code singletonLock} protects bookkeeping only; it never runs user
 * code. Close advances the generation and wakes waiters without taking the creation lock, so
 * an in-flight callback cannot prevent close, and its old generation cannot publish afterward.
 */
@SuppressWarnings("PMD.AvoidAccessibilityAlteration") // IoC container invokes constructors and lifecycle methods
@ApiStatus.Internal
public class SimpleContainer implements BeanRegistry {
    private static final Logger LOGGER = Logger.getLogger(SimpleContainer.class.getName());
    private static final ThreadLocal<Set<ContainerException>> DEPENDENCY_FAILURES = new ThreadLocal<>();
    
    private final Map<String, Object> singletonObjects = new ConcurrentHashMap<>();
    private final ReentrantLock creationLock = new ReentrantLock();
    private final Object singletonLock = new Object();
    private final Map<Object, Long> singletonCreationOrder = new IdentityHashMap<>();
    private final Map<Object, Object> singletonReplacements = new IdentityHashMap<>();
    private final Map<Object, BeanCreation> pendingCreations = new HashMap<>();
    private final Map<Object, BeanCreation> pendingInstances = new IdentityHashMap<>();
    private volatile long closeGeneration;
    private boolean closing;
    private long nextSingletonOrder;
    
    // Legacy singletons reference (for backwards compatibility - points to singletonObjects)
    private final Map<String, Object> singletons = singletonObjects;
    
    private final Map<String, Supplier<Object>> suppliers = new ConcurrentHashMap<>();
    private final Map<Class<?>, Object> typeMappings = new ConcurrentHashMap<>();
    private final Map<Class<?>, Supplier<Object>> typeSuppliers = new ConcurrentHashMap<>();
    // By-type assignability resolution cache. Populated only by getBean(Class)'s ambiguity
    // adjudication (D-11/D-12) -- distinct from typeMappings, which holds author-declared
    // bindings (registerType/registerTypeSupplier/registerSingleton's own concrete-class
    // binding). Kept separate so a newly registered implementation can invalidate this cache
    // without dropping an explicit binding. Instance-scoped, not static: a static Class-keyed
    // map would pin module classes and block plugin ClassLoader unload (Phase 1 D-35/D-38).
    private volatile Map<Class<?>, Object> resolvedTypeCache = new ConcurrentHashMap<>();
    private final Map<String, BeanScope> beanScopes = new ConcurrentHashMap<>();
    private final Map<String, Class<?>> beanTypes = new ConcurrentHashMap<>();
    private final List<BeanPostProcessor> beanPostProcessors = new java.util.concurrent.CopyOnWriteArrayList<>();
    private final Map<String, BeanDefinition> beanDefinitions = new ConcurrentHashMap<>();
    private final ThreadLocal<Set<String>> prototypesInCreation = ThreadLocal.withInitial(HashSet::new);
    private ReferenceQueue<Object> retiredPrototypes = new ReferenceQueue<>();
    private final Set<PrototypeIdentity> suppliedPrototypes = new HashSet<>();
    private final Set<String> warnedUnproxiedExtensionBeans = new HashSet<>();
    // The container's own memory of a bean whose creation is DETERMINISTICALLY unresolvable for
    // the lifetime of this container's classloader (07-23) -- keyed by bean name, valued by the
    // EXACT LinkageError/TypeNotPresentException createBean already caught for that name. Once a
    // name is present here, getBean(String) fails fast and createBean is never re-invoked for it,
    // so a later, independent caller (e.g. PluginManager.validateCommandExecutorContracts's
    // second getBean() call after preInstantiateSingletons already tried and skipped the same
    // bean once) never re-attempts creation and never re-throws uncaught. Distinct from
    // pendingCreations' transient in-progress tracking: this map records a PERMANENT, terminal
    // failure, not work still underway.
    private final Map<String, Throwable> unresolvableBeans = new ConcurrentHashMap<>();
    // Cache for supplier types to avoid instantiation in getBeanNamesForType
    private final Map<String, Class<?>> supplierTypes = new ConcurrentHashMap<>();
    // Each @Configuration instance whose @Bean methods the scan's assembly phase has run, by
    // reference identity: a configuration class this container already holds -- created early
    // because a class assembled before it needed it, or assembled by an earlier discovery of the
    // same class -- is reused rather than constructed again, and its @Bean methods run once.
    // Guarded by singletonLock.
    private final Set<Object> assembledConfigurations = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
    // Test-owned objects remain visible to dependency lookup, never to managed lifecycle work.
    private final Set<Object> testStandIns = Collections.synchronizedSet(Collections.newSetFromMap(new IdentityHashMap<>()));
    private List<PluginCodeSource> testModuleScanSources = List.of();
    private volatile List<BeanInstantiationExtension> beanInstantiationExtensions = List.of();
    private SimpleContainer parent;
    private ClassLoader classLoader;
    private volatile boolean isStarted;
    // Guard registration and the claim on teardown, never bean callbacks or JVM hook removal.
    private final Object shutdownHookLock = new Object();
    private @Nullable Thread shutdownHook;
    /** A callback may itself need the waiting thread, so no caller waits indefinitely for release. */
    private static final long DEFAULT_CLOSE_WAIT_MILLIS = TimeUnit.SECONDS.toMillis(10);
    private final long closeWaitMillis;
    private record ActiveClose(Thread owner, CountDownLatch done) { }
    private @Nullable ActiveClose activeClose;
    private boolean closedForShutdownHooks;
    // The 07-21 D-19 diagnostic identifier for this container's own bean-creation phase --
    // independently keyed from ComponentScanner's basePackage-keyed summary. Set (for real) via
    // setDisplayName, wired during host assembly.
    private String displayName;
    private ConfigOwner conditionalConfigOwner;
    /**
     * Resolves which class to instantiate for a bean. Null means AOP is not wired for this
     * container, in which case every bean is instantiated as its declared class.
     */
    private com.ultikits.ultitools.aop.AopProxyResolver aopProxyResolver;

    private final class BeanCreation implements AutoCloseable {
        private final Object key;
        private final long generation;
        private Object original;
        private Object earlyReference;
        private Supplier<Object> earlyFactory;

        private BeanCreation(Object key, long generation) {
            this.key = key;
            this.generation = generation;
        }

        /** Levels 2 and 3 of the cache are visible only within this creation's own thread. */
        private Object earlyReference() {
            if (earlyReference == null && earlyFactory != null) {
                earlyReference = earlyFactory.get();
                earlyFactory = null;
            }
            return earlyReference;
        }

        @Override
        public void close() {
            synchronized (singletonLock) {
                pendingCreations.remove(key, this);
                if (original != null) {
                    pendingInstances.remove(original, this);
                }
            }
        }
    }

    /** A supplied prototype is never kept alive by its container. */
    private static final class PrototypeIdentity extends WeakReference<Object> {
        private final int identityHash;

        private PrototypeIdentity(Object instance, ReferenceQueue<Object> queue) {
            super(instance, queue);
            identityHash = System.identityHashCode(instance);
        }

        @Override
        public int hashCode() {
            return identityHash;
        }

        @Override
        public boolean equals(Object other) {
            Object instance = get();
            return this == other || (instance != null && other instanceof PrototypeIdentity identity
                    && identity.refersTo(instance));
        }
    }

    public enum BeanScope {
        SINGLETON, PROTOTYPE
    }

    public SimpleContainer() {
        this(DEFAULT_CLOSE_WAIT_MILLIS);
    }

    SimpleContainer(long closeWaitMillis) {
        this.closeWaitMillis = closeWaitMillis;
    }

    public SimpleContainer(SimpleContainer parent) {
        this();
        this.parent = parent;
    }

    /**
     * Looks up a published singleton without waiting for creation. If early references are
     * allowed, only the thread assembling a singleton can read its pending reference.
     *
     * @param beanName bean name
     * @param allowEarlyReference whether to look for an early reference on the creating thread
     * @return singleton instance or null if not found
     */
    protected Object getSingleton(String beanName, boolean allowEarlyReference) {
        Object published = singletonObjects.get(beanName);
        if (published != null || !allowEarlyReference) {
            return published;
        }
        BeanCreation creation = ownCreation(beanName);
        return creation == null ? null : creation.earlyReference();
    }
    
    /**
     * Records a factory on the creating thread's pending singleton, for circular dependency
     * resolution on that thread. The factory does not publish the bean to other threads.
     *
     * @param beanName bean name
     * @param singletonFactory factory for creating early reference
     */
    protected void addSingletonFactory(String beanName, Supplier<Object> singletonFactory) {
        BeanCreation creation = ownCreation(beanName);
        if (creation != null && !singletonObjects.containsKey(beanName)) {
            creation.earlyReference = null;
            creation.earlyFactory = singletonFactory;
        }
    }

    private @Nullable BeanCreation ownCreation(String beanName) {
        if (!creationLock.isHeldByCurrentThread()) {
            return null;
        }
        synchronized (singletonLock) {
            return pendingCreations.get(beanName);
        }
    }

    private Object withCreationLock(Object key, long generation, Supplier<Object> create) {
        lockForCreation(key, generation);
        try {
            return create.get();
        } finally {
            creationLock.unlock();
            if (!creationLock.isHeldByCurrentThread()) {
                synchronized (singletonLock) {
                    singletonLock.notifyAll();
                }
            }
        }
    }

    /** Await release or close rather than queuing on a lock that only the creator can release. */
    private void lockForCreation(Object key, long generation) {
        while (!creationLock.tryLock()) {
            synchronized (singletonLock) {
                requireOpen(key, generation);
                if (creationLock.isLocked()) {
                    try {
                        singletonLock.wait();
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        throw new ContainerException("Interrupted waiting for bean: " + key, interrupted);
                    }
                }
            }
        }
    }

    /** Keep the active keys for same-thread recursion and early references, not inter-thread waits. */
    private BeanCreation beginCreation(Object key, long generation) {
        synchronized (singletonLock) {
            requireOpen(key, generation);
            if (pendingCreations.containsKey(key)) {
                throw ContainerException.circularDependency(key.toString());
            }
            BeanCreation creation = new BeanCreation(key, generation);
            pendingCreations.put(key, creation);
            return creation;
        }
    }

    /** Returns a published owner or claims assembly for this exact instance. */
    private @Nullable Object claimInstance(BeanCreation creation, Object instance) {
        Objects.requireNonNull(instance, "instance");
        synchronized (singletonLock) {
            requireOpen(creation.key, creation.generation);
            Object managed = findManagedSingleton(instance);
            if (managed != null) {
                return managed;
            }
            if (pendingInstances.containsKey(instance)) {
                throw ContainerException.circularDependency(creation.key.toString());
            }
            creation.original = instance;
            pendingInstances.put(instance, creation);
            return null;
        }
    }

    private void requireOpen(Object key, long generation) {
        if (closing || closeGeneration != generation) {
            throw new ContainerClosedDuringCreation(key);
        }
    }

    private static final class ContainerClosedDuringCreation extends ContainerException {
        private ContainerClosedDuringCreation(Object key) {
            super("Cannot publish bean '" + key + "': its container is closing or closed.");
        }
    }

    /** Publication runs framework bookkeeping only; teardown of an unpublished bean runs outside the lock. */
    private Object commitCreation(BeanCreation creation, Supplier<Object> publish, @Nullable Object retireOnClose) {
        synchronized (singletonLock) {
            if (!closing && closeGeneration == creation.generation) {
                Object published = publish.get();
                creation.close();
                return published;
            }
        }
        if (retireOnClose != null) {
            invokePreDestroyMethods(retireOnClose);
        }
        throw new ContainerClosedDuringCreation(creation.key);
    }
    
    /**
     * Publishes a fully initialized singleton by name.
     *
     * @param beanName bean name
     * @param singletonObject fully initialized singleton
     */
    protected void addSingleton(String beanName, Object singletonObject) {
        synchronized (singletonLock) {
            requireOpen(beanName, closeGeneration);
            bindOwnedSingleton(beanName, singletonObject);
        }
    }

    private Object bindOwnedSingleton(String beanName, Object singletonObject) {
        bindSingletonName(beanName, singletonObject);
        if (!singletonCreationOrder.containsKey(singletonObject)) {
            singletonCreationOrder.put(singletonObject, nextSingletonOrder++);
        }
        return singletonObject;
    }

    /** Publishes another name for an already published singleton without taking ownership. */
    void publishSingletonAlias(String name, Object instance) {
        synchronized (singletonLock) {
            requireOpen(name, closeGeneration);
            bindSingletonName(name, instance);
        }
    }

    @SuppressWarnings("PMD.CompareObjectsWithEquals")
    private void bindSingletonName(String name, Object instance) {
        Object previous = singletonObjects.put(name, instance);
        if (previous != null && previous != instance
                && singletonObjects.values().stream().noneMatch(bean -> bean == previous)) {
            singletonCreationOrder.remove(previous);
            singletonReplacements.values().removeIf(replacement -> replacement == previous);
            typeMappings.computeIfPresent(previous.getClass(), (type, bound) -> bound == previous ? null : bound);
        }
    }

    /** Checks the owner of an instance, releasing each lifecycle lock before moving to its parent. */
    private Object findManagedSingleton(Object instance) {
        for (SimpleContainer scope = this; scope != null; scope = scope.parent) {
            synchronized (scope.singletonLock) {
                Object managed = scope.singletonCreationOrder.containsKey(instance)
                        ? instance : scope.singletonReplacements.get(instance);
                if (managed != null) {
                    return managed;
                }
            }
        }
        return null;
    }

    @SuppressWarnings("PMD.CompareObjectsWithEquals")
    private void rememberSingletonReplacement(Object original, Object replacement) {
        if (original != null && original != replacement && singletonCreationOrder.containsKey(replacement)) {
            singletonReplacements.put(original, replacement);
        }
    }

    private Object addSingletonAlias(String name, Object instance) {
        unresolvableBeans.remove(name);
        bindSingletonName(name, instance);
        invalidateResolvedTypeCache();
        return instance;
    }

    /**
     * Registers a singleton instance, fully assembling a new instance before storage.
     * <p>
     * Concurrent registrations of the same new object assemble it once. Re-registering the
     * original object or its post-processor replacement binds another name to the managed
     * instance without changing existing type bindings or its destruction order. Bean
     * post-processors, field injection, and {@code @PostConstruct} are not repeated.
     * An instance managed by an ancestor is likewise aliased without taking lifecycle ownership.
     * <p>
     * Runs the same {@code postProcessBeforeInitialization -> autowireBean -> @PostConstruct ->
     * postProcessAfterInitialization} sequence {@link #createBean} runs for a container-constructed
     * bean, in that order, before storing a newly assembled instance, whether or not
     * {@link #refresh()} has been called. Before 6.3.0 this method was two lines:
     * {@code addSingleton} plus a type-mapping write, with no autowiring, no {@code @PostConstruct} invocation, and no
     * {@link BeanPostProcessor} chain -- an object handed in through this method reached the
     * container half-initialised. {@link #refresh()} only pre-instantiates non-lazy singleton
     * <em>definitions</em> and never touches a {@code registerSingleton}-path object, so gating
     * assembly on refresh state (as a narrower, window-guard fix would) would have left the config
     * entities, the {@code @Configuration} instance, and the {@code @Bean} products -- all
     * registered <em>before</em> {@code refresh()} runs -- exactly as uninjected as before (D-14).
     * <p>
     * On first assembly, the bean stored and returned by a later {@link #getBean(String)} is the
     * reference {@code postProcessAfterInitialization} last returned -- not necessarily
     * {@code instance} itself, if a registered {@link BeanPostProcessor} substitutes it.
     * <p>
     * <b>Refuses to assemble {@code instance} when its class carries {@code @Transactional} or
     * {@code @ExceptionCatch} -- method-level or class-level -- that it can never honour (D-15).</b>
     * A ByteBuddy proxy is the bean itself in this framework's design; there is no separate
     * delegate target, so a proxy can never be retrofitted onto an object the caller already
     * constructed. Before this refusal existed, the annotation was silently inert: the method ran
     * completely unprotected/untransacted, with no signal anything was wrong. An instance that is
     * already a generated proxy ({@link ProxyFactory#isProxyClass}) is exempt -- it already honours
     * its own annotations, copied onto the generated subclass by {@code ProxyFactory} itself.
     * <p>
     * <b>No circular-dependency support between two {@code registerSingleton}-registered objects
     * (WR-02).</b> Unlike {@link #createBean}, this method does not add an early reference to
     * the early singleton cache before autowiring -- and, unlike
     * {@code createBean}, it structurally cannot benefit from doing so. {@code createBean}'s early
     * exposure works because the container itself triggers a dependency's construction lazily,
     * recursively, inside the same call stack that is still assembling the bean that depends on
     * it -- so an early, not-yet-autowired self-reference can be handed back partway through. A
     * {@code registerSingleton} caller, by contrast, hands in an object the caller already fully
     * constructed <em>outside</em> the container; the container never constructs it and has no
     * hook to trigger construction of a second, not-yet-registered object on the first one's
     * behalf. Concretely: if object A and object B are registered via two separate, sequential
     * {@code registerSingleton} calls and each has an {@code @Autowired} field pointing at the
     * other, A's autowiring runs while B does not exist in this container in any form yet (no
     * definition, no factory, nothing) -- there is nothing an early-reference mechanism could
     * expose. A's field then either throws (if {@code required = true}) or stays {@code null} (if
     * {@code required = false}); B, registered second, resolves normally since A already exists by
     * then. This is possible when a developer writes two {@code @Bean} methods (or a
     * {@code @Configuration} class and one of its own {@code @Bean} products) that reference each
     * other, since both paths register their product via this method. Workarounds: order the two
     * registrations so the one with the {@code required = true} field is registered second, use
     * {@code @Autowired(required = false)} plus manual post-registration wiring, or -- where
     * possible -- register the pair through component scanning instead
     * ({@code @Service}/{@code @Component}), where {@link #createBean} can expose early
     * references on the creating thread.
     * <p>
     * When assembly is needed, it is serialized with other first-time singleton creation
     * in this container. Callbacks run on the registering thread without the bookkeeping lock.
     * They can wait for a lookup of an already published bean on another thread, but must not
     * wait for that thread to create an unpublished singleton in the same container.
     *
     * @param name instance name
     * @param instance instance object
     * @throws com.ultikits.ultitools.exceptions.ContainerException if assembly is needed and
     *         {@code instance}'s class carries an AOP annotation it can never honour (D-15),
     *         if a required {@code @Autowired} dependency cannot be resolved (D-08), or if
     *         the container is closing or closes before publication
     */
    public void registerSingleton(String name, Object instance) {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(instance, "instance");
        long generation = closeGeneration;
        if (!registerExistingSingleton(name, instance, generation)) {
            withCreationLock(name, generation, () -> assembleAndRegisterSingleton(name, instance, generation));
        }
    }

    /** A free name for an already assembled object needs bookkeeping only. */
    private boolean registerExistingSingleton(String name, Object instance, long generation) {
        synchronized (singletonLock) {
            requireOpen(name, generation);
            if (pendingCreations.containsKey(name)) {
                return false;
            }
            if (isTestStandIn(instance)) {
                bindRegisteredSingleton(name, instance, instance);
                return true;
            }
            Object managed = findManagedSingleton(instance);
            if (managed == null) {
                return false;
            }
            addSingletonAlias(name, managed);
            return true;
        }
    }

    private Object assembleAndRegisterSingleton(String name, Object instance, long generation) {
        try (BeanCreation creation = beginCreation(name, generation)) {
            boolean standIn = isTestStandIn(instance);
            if (!standIn) {
                Object managed = claimInstance(creation, instance);
                if (managed != null) {
                    return commitCreation(creation, () -> addSingletonAlias(name, managed), null);
                }
                refuseIfAopAnnotated(instance);
            }

            Object bean = standIn ? instance : assembleSingletonInstance(name, instance);
            return commitCreation(creation, () -> bindRegisteredSingleton(name, instance, bean), standIn ? null : bean);
        }
    }

    private Object bindRegisteredSingleton(String name, Object original, Object bean) {
        unresolvableBeans.remove(name);
        bindOwnedSingleton(name, bean);
        rememberSingletonReplacement(original, bean);
        typeMappings.put(bean.getClass(), bean);
        invalidateResolvedTypeCache();
        return bean;
    }

    private Object assembleSingletonInstance(String name, Object bean) {
        Object assembled = bean;
        for (BeanPostProcessor processor : beanPostProcessors) {
            assembled = processor.postProcessBeforeInitialization(assembled, name);
        }
        getAutowireCapableBeanFactory().autowireBean(assembled);
        invokePostConstructMethods(name, assembled);
        for (BeanPostProcessor processor : beanPostProcessors) {
            assembled = processor.postProcessAfterInitialization(assembled, name);
        }
        return assembled;
    }

    /**
     * Refuses {@code instance} when its class carries an AOP annotation
     * ({@code @Transactional}/{@code @ExceptionCatch}) it can never honour (D-15).
     * <p>
     * A generated proxy ({@link ProxyFactory#isProxyClass}) is exempt -- it already honours its own
     * annotations. Otherwise, method-level annotations are read via
     * {@link AopEligibility#findAopAnnotatedMethods}, which deliberately omits class-level ones (see
     * its own javadoc), so the class-level half is checked separately here -- omitting it would
     * leave a class-level {@code @Transactional} silently inert, restating SILENT-10 rather than
     * fixing it.
     *
     * @param instance the instance about to be registered
     * @throws ContainerException naming the offending class and the annotated method (or
     *         {@code "class-level"}) when a refusal applies
     */
    private void refuseIfAopAnnotated(Object instance) {
        Class<?> clazz = instance.getClass();
        String annotationSite = unproxiedAopAnnotation(clazz);
        if (annotationSite != null) {
            throw ContainerException.aopAnnotationOnPreConstructedBean(clazz, annotationSite);
        }
    }

    private static @Nullable String unproxiedAopAnnotation(Class<?> clazz) {
        if (ProxyFactory.isProxyClass(clazz)) {
            return null;
        }
        Set<Method> annotatedMethods = AopEligibility.findAopAnnotatedMethods(clazz);
        if (!annotatedMethods.isEmpty()) {
            Method offending = annotatedMethods.iterator().next();
            return offending.getDeclaringClass().getName() + "#" + offending.getName();
        }
        if (MergedAnnotationResolver.isPresent(clazz, Transactional.class)
                || MergedAnnotationResolver.isPresent(clazz, ExceptionCatch.class)) {
            return "class-level";
        }
        return null;
    }

    /**
     * Register a supplier for lazy initialization.
     *
     * @param name supplier name
     * @param supplier supplier function
     */
    public void registerSupplier(String name, Supplier<Object> supplier) {
        synchronized (singletonLock) {
            requireOpen(name, closeGeneration);
            unresolvableBeans.remove(name);
            suppliers.put(name, supplier);
        }
    }

    /**
     * Register a supplier for lazy initialization with type information.
     *
     * @param name supplier name
     * @param supplier supplier function
     * @param type the type of bean this supplier produces
     */
    public void registerSupplier(String name, Supplier<Object> supplier, Class<?> type) {
        synchronized (singletonLock) {
            requireOpen(name, closeGeneration);
            suppliers.put(name, supplier);
            supplierTypes.put(name, type);
        }
    }

    /**
     * Register a type mapping.
     *
     * @param type class type
     * @param instance instance object
     */
    public <T> void registerType(Class<T> type, T instance) {
        synchronized (singletonLock) {
            requireOpen(type, closeGeneration);
            typeMappings.put(type, instance);
        }
    }

    /** Checks for a pre-scan binding only when validating an in-process replacement. */
    boolean hasBindingBeforeTestScan(Class<?> type, List<String> names) {
        return typeMappings.containsKey(type) || typeSuppliers.containsKey(type)
                || names.stream().anyMatch(name -> singletons.containsKey(name) || suppliers.containsKey(name));
    }

    /**
     * Installs a validated, prebuilt stand-in before the in-process scan can create any beans.
     * Only the test scanner calls this; ordinary registration and lifecycle order are unchanged.
     * The caller owns the stand-in's initialization and cleanup.
     */
    void installTestReplacement(Class<?> type, List<String> names, Object standIn) {
        testStandIns.add(standIn);
        for (String name : names) {
            // Do not leave a concrete-class shortcut for the displaced class when the stand-in
            // supplies only its requested interface. All aliases reference the same instance.
            beanDefinitions.remove(name);
            beanTypes.put(name, standIn.getClass());
            addSingleton(name, standIn);
        }
        typeMappings.put(type, standIn);
        invalidateResolvedTypeCache();
    }

    /** Whether this exact object is caller-owned and must be skipped by automatic registration. */
    public boolean isTestStandIn(Object instance) {
        return testStandIns.contains(instance);
    }

    /**
     * Register a type supplier.
     *
     * @param type class type
     * @param supplier supplier function
     */
    @SuppressWarnings("unchecked")
    public <T> void registerTypeSupplier(Class<T> type, Supplier<T> supplier) {
        synchronized (singletonLock) {
            requireOpen(type, closeGeneration);
            typeSuppliers.put(type, (Supplier<Object>) supplier);
        }
    }

    /**
     * Get bean by name.
     *
     * @param name bean name
     * @return bean instance
     */
    public Object getBean(String name) {
        long generation = closeGeneration;
        throwIfUnresolvable(name);
        Object bean = getSingleton(name, true);
        if (bean != null) {
            return bean;
        }

        BeanDefinition definition = beanDefinitions.get(name);
        if (definition != null) {
            if (!definition.isSingleton()) {
                return createPrototype(name, definition, generation);
            }
            return withCreationLock(name, generation, () -> {
                try (BeanCreation creation = beginCreation(name, generation)) {
                    throwIfUnresolvable(name);
                    Object published = singletonObjects.get(name);
                    return published == null ? createBean(name, definition, creation) : published;
                }
            });
        }

        Supplier<Object> supplier = suppliers.get(name);
        if (supplier != null) {
            if (beanScopes.getOrDefault(name, BeanScope.SINGLETON) != BeanScope.SINGLETON) {
                return supplier.get();
            }
            return withCreationLock(name, generation, () -> {
                try (BeanCreation creation = beginCreation(name, generation)) {
                    Object published = singletonObjects.get(name);
                    if (published != null) {
                        return published;
                    }
                    Object supplied = Objects.requireNonNull(supplier.get());
                    Object managed = claimInstance(creation, supplied);
                    if (managed != null) {
                        return commitCreation(creation, () -> addSingletonAlias(name, managed), null);
                    }
                    return commitCreation(creation, () -> bindOwnedSingleton(name, supplied), supplied);
                }
            });
        }

        if (parent != null) {
            return parent.getBean(name);
        }
        return null;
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
        Throwable memoized = unresolvableBeans.get(name);
        if (memoized != null) {
            if (memoized instanceof RuntimeException) {
                throw (RuntimeException) memoized;
            }
            if (memoized instanceof Error) {
                throw (Error) memoized;
            }
        }
    }

    /**
     * Get bean by type.
     *
     * @param type bean type
     * @return bean instance
     */
    // Cache only the exact instance published under the winning name, not a value-equal bean.
    @SuppressWarnings({"unchecked", "PMD.CompareObjectsWithEquals"})
    public <T> T getBean(Class<T> type) {
        long generation = closeGeneration;
        Object bean = typeMappings.get(type);
        if (bean != null) {
            return (T) bean;
        }

        Supplier<Object> supplier = typeSuppliers.get(type);
        if (supplier != null) {
            return (T) withCreationLock(type, generation, () -> {
                try (BeanCreation creation = beginCreation(type, generation)) {
                    Object published = typeMappings.get(type);
                    if (published != null) {
                        return published;
                    }
                    Object supplied = Objects.requireNonNull(supplier.get());
                    return commitCreation(creation, () -> typeMappings.computeIfAbsent(type, key -> supplied), null);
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
        BeanDefinition definition = beanDefinitions.get(beanName);
        if (definition != null && type.isAssignableFrom(definition.getBeanClass())
                && (definition.getBeanClass().equals(type) || declaresOwnBeanName(type))) {
            bean = getBean(beanName); // Use getBean(name) for thread-safe creation
            return (T) bean;
        }

        // A prior assignability adjudication for this exact type, if one has already happened
        // and no registration has invalidated it since (D-12).
        Map<Class<?>, Object> resolutionCache = resolvedTypeCache;
        bean = resolutionCache.get(type);
        if (bean != null) {
            return (T) bean;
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
        boolean commandCallback = type == CommandExecutor.class || type == TabCompleter.class || type == TabExecutor.class;
        Object host = commandCallback ? typeMappings.getOrDefault(UltiToolsPlugin.class, typeMappings.get(Plugin.class)) : null;
        List<ByTypeCandidate> candidates = describeCandidates(type);
        if (host != null) {
            candidates.removeIf(candidate -> candidate.instance == host);
        }

        if (candidates.isEmpty()) {
            // Total miss in this container -- only now is the parent consulted, so a child that
            // has any candidates (even an ambiguous pair that goes on to throw) never falls
            // through to a parent's unrelated bean (D-13).
            if (parent != null && host == null) {
                T inherited = parent.getBean(type);
                Object externalPlugin = typeMappings.get(Plugin.class);
                // A Plugin binding without a module owner identifies an external plugin container.
                if (inherited instanceof UltiTools && externalPlugin != null
                        && !typeMappings.containsKey(UltiToolsPlugin.class)) {
                    return type.isInstance(externalPlugin) ? type.cast(externalPlugin) : null;
                }
                return inherited;
            }
            return null;
        }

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
        bean = winner.instance != null ? winner.instance : getBean(winner.name);
        if (bean != null && singletonObjects.get(winner.name) == bean) {
            resolutionCache.put(type, bean);
        }
        return (T) bean;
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
     * @return the ordered candidates; empty when this container has none
     */
    private List<ByTypeCandidate> describeCandidates(Class<?> type) {
        List<ByTypeCandidate> candidates = new ArrayList<>();
        Map<Object, Boolean> seenByIdentity = new IdentityHashMap<>();
        Set<String> namesWithSingleton = new HashSet<>();
        for (Map.Entry<String, Object> entry : singletonObjects.entrySet()) {
            Object instance = entry.getValue();
            namesWithSingleton.add(entry.getKey());
            if (type.isInstance(instance) && seenByIdentity.put(instance, Boolean.TRUE) == null) {
                Class<?> instanceClass = instance.getClass();
                candidates.add(new ByTypeCandidate(entry.getKey(), instance, instanceClass,
                        getServicePriority(instanceClass)));
            }
        }
        for (Map.Entry<String, BeanDefinition> entry : beanDefinitions.entrySet()) {
            Class<?> beanClass = entry.getValue().getBeanClass();
            if (!type.isAssignableFrom(beanClass) || namesWithSingleton.contains(entry.getKey())) {
                continue;
            }
            Object appeared = singletonObjects.get(entry.getKey());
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
     * One by-type candidate as {@link #describeCandidates(Class)} sees it: a name, the existing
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

    /**
     * Get bean by name and type.
     *
     * @param name bean name
     * @param type bean type
     * @return bean instance
     */
    @SuppressWarnings("unchecked")
    public <T> T getBean(String name, Class<T> type) {
        Object bean = getBean(name);
        if (bean != null && type.isInstance(bean)) {
            return (T) bean;
        }
        return null;
    }

    /**
     * Report whether a constructed instance assignable to {@code type} already exists in this
     * container or any parent, without constructing anything.
     * <p>
     * This exists because {@link #getBeanNamesForType(Class)} answers a different question. That
     * method enumerates <i>names</i>, and it draws them from three of the four places an instance
     * can live: {@link #singletons}, {@link #beanDefinitions} and {@link #supplierTypes}. It does
     * not consult {@link #typeMappings}, so an instance installed only through
     * {@link #registerType(Class, Object)} -- which writes to that map and nowhere else -- is
     * invisible to a name-based presence check, even though {@link #getBean(Class)} returns it.
     * A caller asking "is it here?" rather than "what is it called?" needs both.
     * <p>
     * Name-derived candidates are additionally type-checked against the retrieved singleton:
     * the definition and supplier sources match on <i>declared</i> metadata, so a definition
     * naming {@code type} plus a singleton of something else under the same name would otherwise
     * report a presence that is not there.
     * <p>
     * Neither branch instantiates: {@link #getSingleton(String, boolean)} reads only published
     * singletons here, and {@link #typeMappings} holds already-constructed objects.
     *
     * @param type the type to look for
     * @return {@code true} if a constructed instance assignable to {@code type} is already held
     * @since 6.3.0
     */
    public boolean hasConstructedInstanceOfType(Class<?> type) {
        for (Map.Entry<Class<?>, Object> entry : typeMappings.entrySet()) {
            if (type.isInstance(entry.getValue())) {
                return true;
            }
        }
        for (String beanName : getBeanNamesForType(type)) {
            if (type.isInstance(getSingleton(beanName, false))) {
                return true;
            }
        }
        return parent != null && parent.hasConstructedInstanceOfType(type);
    }

    /**
     * Get bean names for type.
     * <p>
     * Enumerates names from {@link #singletons}, {@link #beanDefinitions} and
     * {@link #supplierTypes}, plus any parent container. It deliberately answers "what is it
     * called", not "is it here": {@link #typeMappings} holds instances bound by
     * {@link #registerType(Class, Object)} under no name at all, so they cannot appear here.
     * For a presence question, use {@link #hasConstructedInstanceOfType(Class)}.
     *
     * @param type bean type
     * @return bean names
     */
    public String[] getBeanNamesForType(Class<?> type) {
        Set<String> beanNames = new HashSet<>();
        
        // Check singletons
        for (Map.Entry<String, Object> entry : singletons.entrySet()) {
            if (type.isInstance(entry.getValue())) {
                beanNames.add(entry.getKey());
            }
        }
        
        // Check bean definitions by class type (no instantiation needed)
        for (Map.Entry<String, BeanDefinition> entry : beanDefinitions.entrySet()) {
            // 07-23: never offer a name already proven deterministically unresolvable -- this is
            // the fix for PluginManager.validateCommandExecutorContracts's uncaught retry (and
            // the identically-shaped CommandManager.registerAll/ListenerManager.registerAll):
            // all three enumerate via this method, then call getBean() per returned name.
            if (unresolvableBeans.containsKey(entry.getKey())) {
                continue;
            }
            if (type.isAssignableFrom(entry.getValue().getBeanClass())) {
                beanNames.add(entry.getKey());
            }
        }
        
        // Check suppliers using cached type information (avoiding instantiation)
        for (Map.Entry<String, Class<?>> entry : supplierTypes.entrySet()) {
            if (type.isAssignableFrom(entry.getValue())) {
                beanNames.add(entry.getKey());
            }
        }
        
        // Check parent container
        if (parent != null) {
            String[] parentNames = parent.getBeanNamesForType(type);
            beanNames.addAll(Arrays.asList(parentNames));
        }
        
        return beanNames.toArray(new String[0]);
    }

    /**
     * Get autowire capable bean factory.
     *
     * @return autowire factory
     */
    public AutowireFactory getAutowireCapableBeanFactory() {
        return new AutowireFactory(this);
    }

    /**
     * Close the container.
     * <p>
     * {@code @PreDestroy} runs in reverse order of completed singleton creation, once per managed
     * singleton <em>instance</em>, not once per name: an object
     * bound under several names (a {@code @Bean(name = {primary, alias})} product, or any other
     * {@link #addSingleton} alias) is released once (C50).
     * A nested close on the releasing thread returns immediately. Another caller waits up to ten
     * seconds for this container; if its wait times out or is interrupted, bean release may not
     * be finished when it returns. An interrupted waiter retains its interrupt status.
     */
    @SuppressWarnings("PMD.CompareObjectsWithEquals") // Only the registered hook thread may acknowledge its snapshot.
    public void close() {
        ActiveClose run;
        Thread hook;
        boolean owner;
        synchronized (shutdownHookLock) {
            owner = activeClose == null;
            if (owner) {
                if (closedForShutdownHooks && Thread.currentThread() == shutdownHook) {
                    // A normal close finished after the JVM had already taken its snapshot of hooks.
                    shutdownHook = null;
                    return;
                }
                activeClose = new ActiveClose(Thread.currentThread(), new CountDownLatch(1));
                closedForShutdownHooks = true;
            }
            run = activeClose;
            hook = shutdownHook;
        }
        if (!owner) {
            awaitClose(run);
            return;
        }
        try {
            closeBeans();
        } finally {
            synchronized (singletonLock) {
                closing = false;
            }
            try {
                if (hook != null) { removeShutdownHook(hook); }
            } finally {
                synchronized (shutdownHookLock) {
                    activeClose = null;
                    run.done().countDown();
                }
            }
        }
    }

    @SuppressWarnings("PMD.CompareObjectsWithEquals") // Ownership and the JVM's registered hook are thread identities.
    private void awaitClose(ActiveClose run) {
        Thread caller = Thread.currentThread();
        if (caller == run.owner()) { return; }
        try {
            if (run.done().await(closeWaitMillis, TimeUnit.MILLISECONDS)) { return; }
        } catch (InterruptedException interrupted) {
            caller.interrupt();
        } finally {
            synchronized (shutdownHookLock) {
                if (caller == shutdownHook) { shutdownHook = null; }
            }
        }
        LOGGER.warning("Stopped waiting for container close; the container may still be releasing its beans.");
    }

    @SuppressWarnings("PMD.CompareObjectsWithEquals") // Only this exact hook can release its own snapshot reference.
    private void removeShutdownHook(Thread hook) {
        try {
            Runtime.getRuntime().removeShutdownHook(hook);
        } catch (IllegalStateException ignored) {
            if (hook != Thread.currentThread()) {
                // The JVM will still call this particular thread. Keep its identity until it arrives.
                return;
            }
        }
        synchronized (shutdownHookLock) {
            shutdownHook = null;
        }
    }

    private void closeBeans() {
        LOGGER.fine("Closing container...");
        
        List<Object> beans;
        synchronized (singletonLock) {
            closing = true;
            closeGeneration++;
            pendingCreations.clear();
            pendingInstances.clear();
            singletonLock.notifyAll();
            beans = distinctManagedSingletonInstances();
            beans.sort(Comparator.comparingLong(singletonCreationOrder::get));
        }
        for (Object bean : beans.reversed()) {
            invokePreDestroyMethods(bean);
        }
        
        synchronized (singletonLock) {
            singletonObjects.clear();
            singletonCreationOrder.clear();
            singletonReplacements.clear();
            nextSingletonOrder = 0;
            testStandIns.clear();
            suppliers.clear();
            typeMappings.clear();
            typeSuppliers.clear();
            beanScopes.clear();
            beanTypes.clear();
            beanDefinitions.clear();
            beanPostProcessors.clear();
            beanInstantiationExtensions = List.of();
            supplierTypes.clear();
            invalidateResolvedTypeCache();
            unresolvableBeans.clear();
            warnedUnproxiedExtensionBeans.clear();
            suppliedPrototypes.clear();
            retiredPrototypes = new ReferenceQueue<>();
            assembledConfigurations.clear();
            isStarted = false;
        }
        
        LOGGER.info("Container closed.");
    }

    /**
     * Check if container contains bean.
     *
     * @param name bean name
     * @return true if contains
     */
    public boolean containsBean(String name) {
        return singletons.containsKey(name) || suppliers.containsKey(name) ||
                beanDefinitions.containsKey(name) ||
                (parent != null && parent.containsBean(name));
    }

    /**
     * Register bean with constructor arguments.
     *
     * @param type bean type
     * @param constructorArgs constructor arguments
     */
    public <T> void registerBean(Class<T> type, Object... constructorArgs) {
        String beanName;
        try {
            beanName = getBeanName(type);
        } catch (Exception e) {
            throw Diagnostic.fromCause(ErrorCode.BEAN_NAME_UNDETERMINED,
                    "Failed to register bean: " + type.getName(), e).asContainerException(e);
        }
        try {
            BeanDefinition definition = new BeanDefinition(type);
            if (constructorArgs.length > 0) {
                definition.setConstructorArgValues(constructorArgs);
            }
            registerBeanDefinition(beanName, definition);
        } catch (Exception e) {
            throw Diagnostic.fromCause(ErrorCode.BEAN_CREATION_FAILED,
                    "Failed to register bean: " + type.getName(), e).asContainerException(e);
        }
    }

    /**
     * Generate bean name for class.
     */
    private <T> String getBeanName(Class<T> type) {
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
    private boolean declaresOwnBeanName(Class<?> type) {
        Component component = type.getAnnotation(Component.class);
        if (component != null && !component.value().isEmpty()) {
            return true;
        }
        Service service = type.getAnnotation(Service.class);
        return service != null && !service.value().isEmpty();
    }

    /**
     * Refresh the container.
     */
    public void refresh() {
        preInstantiateSingletons();
    }

    /**
     * Get this container's managed singleton instances, each once. Test stand-ins and aliases
     * to ancestor-owned singletons are omitted from this lifecycle and registration view, but
     * remain available to dependency lookup.
     * <p>
     * Every per-instance consumer -- {@code @Scheduled} scheduling, {@code @PlayerCache}
     * registration, {@code @ModuleEventHandler} registration and their release -- iterates this
     * view, so it is deduplicated by reference identity: an object bound under several names (a
     * {@code @Bean(name = {primary, alias})} product, or any other singleton alias)
     * appears once, while two distinct objects appear twice even if they are {@code equals()}
     * (C50). The names themselves are untouched: each alias still resolves through
     * {@link #getBean(String)} and is still reported by {@link #getBeanNamesForType(Class)}.
     * <p>
     * The returned collection is a snapshot taken at the time of the call, in the iteration order
     * of the underlying name map.
     *
     * @return unmodifiable collection holding each distinct managed singleton instance once
     */
    public java.util.Collection<Object> getSingletonValues() {
        synchronized (singletonLock) {
            return Collections.unmodifiableCollection(distinctManagedSingletonInstances());
        }
    }

    /**
     * Each distinct owned singleton instance in this container once, by reference identity -- the same
     * {@link IdentityHashMap} technique {@link #getOrderedBeansOfType(Class)} uses, and for the
     * same reason: a bean may override {@code equals()}, and only the same object reached through
     * two names may collapse (C50).
     *
     * @return a new list of distinct singleton instances
     */
    private List<Object> distinctManagedSingletonInstances() {
        Map<Object, Boolean> seenByIdentity = new IdentityHashMap<>();
        List<Object> distinct = new ArrayList<>();
        for (Object bean : singletonObjects.values()) {
            if (singletonCreationOrder.containsKey(bean) && !testStandIns.contains(bean)
                    && seenByIdentity.put(bean, Boolean.TRUE) == null) {
                distinct.add(bean);
            }
        }
        return distinct;
    }

    /**
     * Set display name.
     *
     * @param displayName display name
     */
    public void setDisplayName(String displayName) {
        this.displayName = displayName;
    }

    /**
     * Set class loader.
     *
     * @param classLoader class loader
     */
    public void setClassLoader(ClassLoader classLoader) {
        this.classLoader = classLoader;
    }

    /** Installs extensions discovered for this host before scanning and creating its beans. */
    @ApiStatus.Internal
    public void setBeanInstantiationExtensions(List<BeanInstantiationExtension> extensions) {
        beanInstantiationExtensions = List.copyOf(extensions);
    }

    /**
     * Register one JVM fallback for this container. A request during or after close is ignored;
     * {@link #close()} removes the fallback. To reuse the container, explicitly {@link #start()}
     * a new run and register its hook again. A {@link #refresh()} does not start a new run.
     */
    public void registerShutdownHook() {
        synchronized (shutdownHookLock) {
            if (activeClose != null || shutdownHook != null || (closedForShutdownHooks && !isStarted)) {
                return;
            }
            Thread hook = new Thread(this::close);
            Runtime.getRuntime().addShutdownHook(hook);
            shutdownHook = hook;
            closedForShutdownHooks = false;
        }
    }

    /**
     * Set parent container.
     *
     * @param parent parent container
     */
    public void setParent(SimpleContainer parent) {
        this.parent = parent;
    }

    /**
     * Get bean factory.
     *
     * @return bean factory
     */
    public BeanFactory getBeanFactory() {
        return new BeanFactory(this);
    }

    /**
     * Get class loader.
     *
     * @return class loader
     */
    public ClassLoader getClassLoader() {
        if (classLoader != null) {
            return classLoader;
        }
        // Always use UltiTools JavaPlugin classloader as fallback
        return UltiTools.getJavaPluginClassLoader();
    }

    /**
     * Records that the scan's assembly phase runs the {@code @Bean} methods of {@code configuration}
     * (package-visible for {@link ComponentScanner}).
     *
     * @param configuration a {@code @Configuration} instance this container holds
     * @return {@code true} the first time for this instance, {@code false} on every later call
     */
    boolean markConfigurationAssembled(Object configuration) {
        synchronized (singletonLock) {
            return assembledConfigurations.add(configuration);
        }
    }

    /**
     * Register bean definition.
     *
     * @param name bean name
     * @param definition bean definition
     */
    public void registerBeanDefinition(String name, BeanDefinition definition) {
        // 07-fix: the memo describes ONE binding for this name. Re-binding the name makes it
        // stale, and getBean's fast-path answers from it before consulting any map, so a
        // valid replacement would stay permanently unreachable (and filtered out of
        // getBeanNamesForType). Same invariant registerBeanDefinition already honours for
        // resolvedTypeCache via invalidateResolvedTypeCache (D-12).
        Class<?> beanType = definition.getBeanClass();
        synchronized (singletonLock) {
            requireOpen(name, closeGeneration);
            unresolvableBeans.remove(name);
            beanDefinitions.put(name, definition);
            beanTypes.put(name, beanType);
            invalidateResolvedTypeCache();
        }
    }

    /**
     * Invalidates the by-type assignability resolution cache ({@link #resolvedTypeCache}).
     * <p>
     * Called whenever a new bean definition or singleton is registered, so a subsequently
     * registered implementation of an already-resolved type participates in the next
     * adjudication instead of being masked by a resolution cached before it existed (D-12).
     * Never touches {@link #typeMappings} -- that map holds author-declared bindings
     * ({@code registerType}/{@code registerTypeSupplier}/{@code registerSingleton}'s own
     * concrete-class binding), which must survive registration of unrelated beans.
     */
    private void invalidateResolvedTypeCache() {
        resolvedTypeCache = new ConcurrentHashMap<>();
    }

    private Object createPrototype(String name, BeanDefinition definition, long generation) {
        Set<String> pending = prototypesInCreation.get();
        if (!pending.add(name)) {
            throw new ContainerException(ErrorCode.CIRCULAR_DEPENDENCY,
                    "Circular dependency detected for prototype bean '" + name
                            + "'. Currently creating beans: " + pending);
        }
        try {
            return createBean(name, definition, new BeanCreation(name, generation));
        } finally {
            pending.remove(name);
            if (pending.isEmpty()) {
                prototypesInCreation.remove();
            }
        }
    }

    private void claimSuppliedPrototype(String name, Object instance, long generation) {
        synchronized (singletonLock) {
            requireOpen(name, generation);
            for (var retired = retiredPrototypes.poll(); retired != null; retired = retiredPrototypes.poll()) {
                suppliedPrototypes.remove(retired);
            }
            if (!suppliedPrototypes.add(new PrototypeIdentity(instance, retiredPrototypes))) {
                throw new ContainerException("Bean instantiation extension reused an instance for prototype bean '"
                        + name + "'; return a fresh instance or null.");
            }
        }
    }

    /**
     * Create bean from definition.
     * Exposes early singleton references only to the creating thread for circular dependencies.
     *
     * @param name bean name
     * @param definition bean definition
     * @return created bean
     */
    private Object createBean(String name, BeanDefinition definition, BeanCreation creation) {
        Set<ContainerException> enclosingFailures = DEPENDENCY_FAILURES.get();
        Set<ContainerException> dependencyFailures = Collections.newSetFromMap(new IdentityHashMap<>());
        DEPENDENCY_FAILURES.set(dependencyFailures);
        try {
            return doCreateBean(name, definition, creation, dependencyFailures);
        } catch (ContainerException failure) {
            if (enclosingFailures != null) {
                enclosingFailures.add(failure);
            }
            throw failure;
        } finally {
            if (enclosingFailures == null) {
                DEPENDENCY_FAILURES.remove();
            } else {
                DEPENDENCY_FAILURES.set(enclosingFailures);
            }
        }
    }

    // Keep generation-checked publication and callback-specific diagnostics in the same failure
    // boundary as instantiation and initialization.
    @SuppressWarnings("PMD.NPathComplexity")
    private Object doCreateBean(String name, BeanDefinition definition, BeanCreation creation,
            Set<ContainerException> dependencyFailures) {
        String callbackFailure = null;
        try {
            LOGGER.fine("Creating bean: " + name);

            Method factory = definition.getFactoryMethod();
            List<BeanInstantiationExtension> extensions = beanInstantiationExtensions;
            boolean supplied = false;
            Object original;
            if (factory != null) {
                original = factory.invoke(definition.getFactoryBean());
            } else if (extensions.isEmpty()) {
                original = instantiateBean(definition);
            } else {
                original = suppliedInstance(definition.getBeanClass(), extensions);
                supplied = original != null;
                if (!supplied) {
                    original = instantiateFromFilteredConstructors(definition, extensions);
                }
            }
            boolean singleton = definition.isSingleton();
            boolean standIn = isTestStandIn(original);
            Object managed = null;
            if (!standIn && (factory != null || supplied)) {
                managed = singleton ? claimInstance(creation, original) : findManagedSingleton(original);
            }
            Object bean = original;
            if (managed != null) {
                if (singleton) {
                    Class<?> declaredType = definition.getBeanClass();
                    Object alias = managed;
                    commitCreation(creation, () -> {
                        addSingletonAlias(name, alias);
                        if (!typeSuppliers.containsKey(declaredType)) {
                            typeMappings.putIfAbsent(declaredType, alias);
                        }
                        return alias;
                    }, null);
                }
                return managed;
            }
            if (supplied && !singleton) {
                claimSuppliedPrototype(name, original, creation.generation);
            }
            if (supplied && !standIn) {
                warnIfUnproxiedExtensionBean(name, original, creation.generation);
            }

            // Record the early-reference factory on this thread's pending creation before autowiring.
            if (singleton) {
                final Object earlyBean = bean;
                addSingletonFactory(name, () -> earlyBean);
            }

            // Apply bean post processors before initialization
            for (BeanPostProcessor processor : beanPostProcessors) {
                bean = processor.postProcessBeforeInitialization(bean, name);
            }

            // Autowire dependencies (may trigger circular dependency resolution)
            getAutowireCapableBeanFactory().autowireBean(bean);

            try {
                invokePostConstructMethods(name, bean);
            } catch (ContainerException e) {
                // Only this bean's callback supplies the headline; a failed dependency is logged
                // in the context of the bean that depended on it below.
                callbackFailure = Diagnostic.descriptionOf(e);
                throw e;
            }

            // Apply bean post processors after initialization
            for (BeanPostProcessor processor : beanPostProcessors) {
                bean = processor.postProcessAfterInitialization(bean, name);
            }

            if (singleton) {
                // Check if early reference was created and exposed
                Object earlySingletonRef = creation.earlyReference;
                if (earlySingletonRef != null && earlySingletonRef != bean) {
                    // Bean was modified during post-processing, but early ref was already exposed
                    // This is a circular dependency issue - log warning
                    LOGGER.warning(new Diagnostic(ErrorCode.CIRCULAR_DEPENDENCY,
                            "Bean " + beanSubject(name, definition)
                                    + " was modified after a circular dependency exposed its early reference.").render());
                }
                Object assembled = bean;
                Object initial = original;
                Class<?> declaredType = definition.getBeanClass();
                commitCreation(creation, () -> {
                    bindOwnedSingleton(name, assembled);
                    rememberSingletonReplacement(initial, assembled);
                    typeMappings.put(declaredType, assembled);
                    return assembled;
                }, standIn ? null : assembled);
            }

            LOGGER.fine("Successfully created bean: " + name);
            return bean;
        } catch (ContainerClosedDuringCreation e) {
            LOGGER.info(() -> "Abandoning creation of bean " + beanSubject(name, definition)
                    + ": its container closed before publication.");
            throw e;
        } catch (ContainerException e) {
            // A ContainerException raised deeper in bean creation (e.g. an unresolvable
            // @Autowired(required = true) dependency, or a constructor-injection failure) is
            // already a deliberate, correctly-typed refusal -- rethrow it unchanged instead of
            // letting the catch-all below downgrade it to an anonymous RuntimeException. Mirrors
            // ComponentScanner.scanPackage's own catch (ContainerException e) { throw e; }
            // rethrow for the same reason: a refusal that is swallowed or re-typed upstream is
            // indistinguishable from the silent no-op it replaces (D-08, D-09).
            if (dependencyFailures.contains(e)) {
                LOGGER.severe("Failed to create bean " + beanSubject(name, definition)
                        + " because a dependency failed; see the earlier error");
            } else {
                ErrorCode code = e.getErrorCode() == null ? ErrorCode.BEAN_CREATION_FAILED : e.getErrorCode();
                String occurrence = callbackFailure == null
                        ? "Failed to create bean: " + beanSubject(name, definition) : callbackFailure;
                new Diagnostic(code, occurrence).log(LOGGER, Level.SEVERE, e);
            }
            throw e;
        } catch (LinkageError | TypeNotPresentException e) {
            // Reflection can resolve a signature's types eagerly, or fail when the JVM
            // initializes the bean class. Neither case can recover by retrying this bean.
            //
            // Deliberately does NOT widen to Error or Throwable: OutOfMemoryError and
            // StackOverflowError are VirtualMachineError, a sibling branch of Error and not a
            // LinkageError subtype, and must keep propagating and aborting rather than letting
            // bean creation continue in a possibly corrupted VM state.
            // 07-23: remember this bean is deterministically unresolvable so getBean(String)'s
            // fast-path above short-circuits any later, independent caller instead of
            // re-invoking createBean and re-throwing. Because the fast-path means createBean can
            // now only ever run its real body once per bean name per container lifetime, this
            // single put is sufficient on its own -- no separate dedup guard is needed, and the
            // recordSkippedClass call below now fires exactly once per distinct poisoned bean
            // name rather than once per encounter.
            synchronized (singletonLock) {
                if (!closing && closeGeneration == creation.generation) {
                    unresolvableBeans.put(name, e);
                }
            }
            boolean failedInitializer = isFailedStaticInitializer(e);
            if (!failedInitializer) {
                SkippedBeanDiagnostics.warn(diagnosticOwnerLabel(), definition.getBeanClass(), e, LOGGER);
            }
            ModuleScanDiagnostics.recordSkippedClass(diagnosticOwnerLabel(), definition.getBeanClass().getName(), e);
            ErrorCode code = failedInitializer ? ErrorCode.BEAN_CREATION_FAILED : ErrorCode.MODULE_CLASSES_SKIPPED;
            String reason = failedInitializer ? "its class's static initializer failed."
                    : "its class references a symbol absent from the classpath.";
            Diagnostic.fromCause(code, "Skipping bean " + beanSubject(name, definition) + ": " + reason, e)
                    .log(LOGGER, Level.WARNING, e);
            throw e;
        } catch (Exception e) {
            Diagnostic diagnostic = Diagnostic.fromCause(ErrorCode.BEAN_CREATION_FAILED,
                    "Failed to create bean: " + beanSubject(name, definition), e);
            diagnostic.log(LOGGER, Level.SEVERE, e);
            // GATE-05 group two (08-21): routed to the typed container hierarchy. A
            // ContainerException raised deeper in this method is already caught and rethrown
            // unchanged by the catch (ContainerException e) clause above, so this branch only
            // ever wraps a genuinely different failure -- e.g. a no-arg constructor whose body
            // itself throws.
            throw diagnostic.asContainerException(e);
        }
    }

    private void warnIfUnproxiedExtensionBean(String name, Object bean, long generation) {
        Class<?> type = bean.getClass();
        String annotationSite = unproxiedAopAnnotation(type);
        if (annotationSite == null) {
            return;
        }
        synchronized (singletonLock) {
            if (closeGeneration != generation || !warnedUnproxiedExtensionBeans.add(name)) {
                return;
            }
        }
        LOGGER.warning(() -> "Bean '" + name + "' (" + type.getName() + ", " + annotationSite
                + "): AOP advice will not run because the instantiation extension supplied an unproxied instance. "
                + "If the container has a matching AOP advisor, return null from existingInstance "
                + "to let it create the proxy; "
                + "use constructorCandidates if constructor filtering is needed.");
    }

    private Object instantiateBean(BeanDefinition definition) throws ReflectiveOperationException {
        Class<?> beanClass = instantiatedType(definition.getBeanClass());
        Object[] constructorArgs = definition.getConstructorArgValues();
        if (constructorArgs != null && constructorArgs.length > 0) {
            Constructor<?> constructor = findMatchingConstructor(beanClass, constructorArgs);
            constructor.setAccessible(true);
            return constructor.newInstance(constructorArgs);
        }

        // Try no-arg constructor first, fall back to constructor auto-wiring
        try {
            Constructor<?> constructor = beanClass.getDeclaredConstructor();
            constructor.setAccessible(true);
            return constructor.newInstance();
        } catch (NoSuchMethodException e) {
            return createBeanWithConstructorInjection(beanClass, beanClass.getDeclaredConstructors());
        }
    }

    private Class<?> instantiatedType(Class<?> declaredType) {
        // AOP: resolve the class to instantiate BEFORE construction. An inheritance-based
        // proxy is the bean itself, so it must be the object every later step sees --
        // @Autowired injection, @PostConstruct, and the singleton cache all act on it.
        return aopProxyResolver == null ? declaredType : aopProxyResolver.resolve(declaredType);
    }

    private Object suppliedInstance(Class<?> declaredType, List<BeanInstantiationExtension> extensions) {
        for (BeanInstantiationExtension extension : extensions) {
            Object supplied = extension.existingInstance(declaredType);
            if (supplied != null) {
                if (!declaredType.isInstance(supplied)) {
                    throw new ContainerException(ErrorCode.BEAN_CREATION_FAILED, extension.getClass().getName()
                            + " returned an instance of " + supplied.getClass().getName()
                            + " that is not assignable to bean type " + declaredType.getName());
                }
                return supplied;
            }
        }
        return null;
    }

    private Object instantiateFromFilteredConstructors(BeanDefinition definition, List<BeanInstantiationExtension> extensions)
            throws ReflectiveOperationException {
        Class<?> declaredType = definition.getBeanClass();
        Class<?> beanClass = instantiatedType(declaredType);
        List<Constructor<?>> candidates = List.of(beanClass.getDeclaredConstructors());
        for (BeanInstantiationExtension extension : extensions) {
            List<Constructor<?>> retained = extension.constructorCandidates(declaredType, beanClass, candidates);
            if (retained == null || retained.isEmpty() || retained.stream().anyMatch(Objects::isNull)
                    || !candidates.containsAll(retained)) {
                String reason = retained == null || retained.isEmpty() ? "null or empty" : "not a subset of the input";
                throw new ContainerException(ErrorCode.BEAN_CREATION_FAILED, extension.getClass().getName()
                        + " returned a constructor list that is " + reason + " for bean type " + declaredType.getName());
            }
            candidates = candidates.stream().filter(retained::contains).toList();
        }

        Object[] constructorArgs = definition.getConstructorArgValues();
        if (constructorArgs != null && constructorArgs.length > 0) {
            Constructor<?> constructor = firstMatchingConstructor(candidates.toArray(Constructor<?>[]::new), constructorArgs);
            if (constructor == null) {
                throw new ContainerException(ErrorCode.BEAN_CREATION_FAILED,
                        "No remaining constructor matches the explicit arguments for bean type " + declaredType.getName());
            }
            constructor.setAccessible(true);
            return constructor.newInstance(constructorArgs);
        }
        for (Constructor<?> candidate : candidates) {
            if (candidate.getParameterCount() == 0) {
                candidate.setAccessible(true);
                return candidate.newInstance();
            }
        }
        return createBeanWithConstructorInjection(beanClass, candidates.toArray(Constructor<?>[]::new));
    }

    private static String beanSubject(String name, BeanDefinition definition) {
        Class<?> type = definition.getBeanClass();
        return "'" + name + "'" + (type == null ? "" : " (" + type.getName() + ")");
    }

    /**
     * Create bean using constructor auto-wiring.
     * Resolves constructor parameters from the container.
     *
     * @param beanClass the class to instantiate
     * @param constructors the eligible constructors in their original order
     * @return new bean instance
     */
    private Object createBeanWithConstructorInjection(Class<?> beanClass, Constructor<?>[] constructors) {
        // Pick the constructor with the most parameters
        Constructor<?> bestConstructor = null;
        for (Constructor<?> c : constructors) {
            if (bestConstructor == null || c.getParameterCount() > bestConstructor.getParameterCount()) {
                bestConstructor = c;
            }
        }
        if (bestConstructor == null) {
            throw new ContainerException(ErrorCode.BEAN_CREATION_FAILED,
                    "No constructor found for: " + beanClass.getName());
        }
        Class<?>[] paramTypes = bestConstructor.getParameterTypes();
        Object[] args = new Object[paramTypes.length];
        for (int i = 0; i < paramTypes.length; i++) {
            args[i] = getBean(paramTypes[i]);
            if (args[i] == null) {
                throw new ContainerException(ErrorCode.DEPENDENCY_INJECTION_FAILED,
                        "Cannot resolve constructor parameter " + paramTypes[i].getName() +
                    " for bean: " + beanClass.getName());
            }
        }
        bestConstructor.setAccessible(true);
        try {
            return bestConstructor.newInstance(args);
        } catch (Exception e) {
            throw Diagnostic.fromCause(ErrorCode.BEAN_CREATION_FAILED,
                    "Failed to instantiate via constructor injection: " + beanClass.getName(), e)
                    .asContainerException(e);
        }
    }

    /**
     * Find a matching constructor for the given arguments.
     * Supports interface/superclass parameter types and primitive type boxing.
     *
     * @param beanClass the class to find constructor for
     * @param args constructor arguments
     * @return matching constructor
     */
    private Constructor<?> findMatchingConstructor(Class<?> beanClass, Object[] args) throws NoSuchMethodException {
        Constructor<?> match = firstMatchingConstructor(beanClass.getDeclaredConstructors(), args);
        if (match != null) {
            return match;
        }
        // Fall back to exact type matching
        Class<?>[] paramTypes = new Class[args.length];
        for (int i = 0; i < args.length; i++) {
            paramTypes[i] = args[i].getClass();
        }
        return beanClass.getDeclaredConstructor(paramTypes);
    }

    private Constructor<?> firstMatchingConstructor(Constructor<?>[] constructors, Object[] args) {
        for (Constructor<?> constructor : constructors) {
            Class<?>[] paramTypes = constructor.getParameterTypes();
            if (paramTypes.length != args.length) {
                continue;
            }
            
            boolean matches = true;
            for (int i = 0; i < paramTypes.length; i++) {
                if (!isAssignable(paramTypes[i], args[i])) {
                    matches = false;
                    break;
                }
            }
            
            if (matches) {
                return constructor;
            }
        }
        return null;
    }

    /**
     * Check if a value can be assigned to a parameter type.
     * Handles primitive types, interfaces, and inheritance.
     *
     * @param paramType the parameter type
     * @param value the value to check
     * @return true if assignable
     */
    private boolean isAssignable(Class<?> paramType, Object value) {
        if (value == null) {
            return !paramType.isPrimitive();
        }
        
        Class<?> valueType = value.getClass();
        
        // Direct assignment
        if (paramType.isAssignableFrom(valueType)) {
            return true;
        }
        
        // Primitive type handling
        if (paramType.isPrimitive()) {
            return isPrimitiveWrapperOf(paramType, valueType);
        }
        
        // Wrapper to primitive
        if (valueType.isPrimitive()) {
            return isPrimitiveWrapperOf(valueType, paramType);
        }
        
        return false;
    }

    /**
     * Check if wrapper is the wrapper class for primitive type.
     */
    private boolean isPrimitiveWrapperOf(Class<?> primitive, Class<?> wrapper) {
        if (primitive == int.class) return wrapper == Integer.class;
        if (primitive == long.class) return wrapper == Long.class;
        if (primitive == double.class) return wrapper == Double.class;
        if (primitive == float.class) return wrapper == Float.class;
        if (primitive == boolean.class) return wrapper == Boolean.class;
        if (primitive == byte.class) return wrapper == Byte.class;
        if (primitive == short.class) return wrapper == Short.class;
        if (primitive == char.class) return wrapper == Character.class;
        return false;
    }

    /**
     * Invoke methods annotated with @PostConstruct.
     *
     * @param name the registered bean name
     * @param bean the bean instance
     */
    private void invokePostConstructMethods(String name, Object bean) {
        // Walk the hierarchy with override de-duplication. Iterating getDeclaredMethods() level by
        // level fires the callback once per level when an override repeats the annotation, and on
        // an AOP proxy that is the normal case rather than the exception. See issue #190.
        for (Method method : ReflectionUtil.getAllMethods(bean.getClass())) {
            if (method.isAnnotationPresent(PostConstruct.class)) {
                try {
                    method.setAccessible(true);
                    method.invoke(bean);
                    LOGGER.fine("Invoked @PostConstruct method: " + method.getName());
                } catch (Exception e) {
                    if (e instanceof InvocationTargetException invocation
                            && invocation.getCause() instanceof ContainerClosedDuringCreation refusal) {
                        throw refusal;
                    }
                    throw Diagnostic.forPostConstruct(name, method.getDeclaringClass(), method.getName(), e)
                            .asContainerException(e);
                }
            }
        }
    }

    /**
     * Invoke methods annotated with @PreDestroy on a bean.
     *
     * @param bean the bean instance
     */
    private void invokePreDestroyMethods(Object bean) {
        // Same hierarchy walk and de-dup as invokePostConstructMethods; see the comment there.
        for (Method method : ReflectionUtil.getAllMethods(bean.getClass())) {
            if (method.isAnnotationPresent(PreDestroy.class)) {
                try {
                    method.setAccessible(true);
                    method.invoke(bean);
                    LOGGER.fine("Invoked @PreDestroy method: " + method.getName());
                } catch (Throwable e) { // NOPMD - must catch Error (e.g. NoClassDefFoundError when dependency plugins unload first)
                    LOGGER.log(Level.WARNING, "Failed to invoke @PreDestroy method: " + method.getName(), e);
                }
            }
        }
    }

    /**
     * Add bean post processor.
     *
     * @param processor bean post processor
     */
    public void addBeanPostProcessor(BeanPostProcessor processor) {
        beanPostProcessors.add(processor);
    }

    /**
     * Sets the AOP proxy resolver for this container.
     * <p>
     * Must be called before {@link #refresh()}: the resolver participates in bean instantiation,
     * not in post-processing, so beans created earlier would not be proxied.
     *
     * @param resolver the resolver, or null to disable AOP for this container
     */
    public void setAopProxyResolver(com.ultikits.ultitools.aop.AopProxyResolver resolver) {
        this.aopProxyResolver = resolver;
    }

    /**
     * Gets the AOP proxy resolver for this container.
     *
     * @return the resolver, or null if AOP is not wired
     */
    public com.ultikits.ultitools.aop.AopProxyResolver getAopProxyResolver() {
        return aopProxyResolver;
    }

    /**
     * Get all bean names.
     *
     * @return bean names
     */
    public String[] getBeanDefinitionNames() {
        Set<String> names = new HashSet<>();
        names.addAll(singletons.keySet());
        names.addAll(suppliers.keySet());
        names.addAll(beanDefinitions.keySet());
        return names.toArray(new String[0]);
    }

    /**
     * Get beans of type.
     *
     * @param type bean type
     * @return beans map
     */
    // 07-23: deliberately NOT filtered against unresolvableBeans the way getBeanNamesForType is.
    // getBeanNamesForType is what PluginManager.validateCommandExecutorContracts and its two
    // identically-shaped siblings enumerate before an ordinary per-name getBean() lookup, where
    // excluding a poisoned name only removes redundant, already-doomed work. Filtering here would
    // be different in kind, not degree: this method returns instances by contract and backs
    // getOrderedBeansOfType and getHighestPriorityBean, so a caller whose SOLE candidate is
    // poisoned must see that bean's original error, not a silently empty result. getBean(Class)
    // no longer uses this method (C58, P-09): it adjudicates on descriptors first and constructs
    // only the winner (see describeCandidates), and it keeps the same rule for the same reason --
    // a poisoned definition stays a candidate, so a poisoned winner rethrows its original error
    // through getBean(String)'s fast-path instead of becoming a null return that
    // AutowireFactory.autowireBean would convert into an uncaught ContainerException for a
    // DIFFERENT bean. Left throwing exactly as it does today, this method still benefits from
    // that same fast-path (faster, deduplicated) without needing its own filter.
    @SuppressWarnings("unchecked")
    public <T> Map<String, T> getBeansOfType(Class<T> type) {
        Map<String, T> result = new HashMap<>();
        
        // Check singletons
        for (Map.Entry<String, Object> entry : singletons.entrySet()) {
            if (type.isInstance(entry.getValue())) {
                result.put(entry.getKey(), (T) entry.getValue());
            }
        }
        
        // Check bean definitions
        for (Map.Entry<String, BeanDefinition> entry : beanDefinitions.entrySet()) {
            BeanDefinition definition = entry.getValue();
            if (type.isAssignableFrom(definition.getBeanClass())) {
                if (!result.containsKey(entry.getKey())) {
                    T bean = (T) getBean(entry.getKey());
                    if (bean != null) {
                        result.put(entry.getKey(), bean);
                    }
                }
            }
        }
        
        return result;
    }

    /**
     * Get beans of type ordered by @Service priority.
     * Higher priority beans come first.
     *
     * @param type bean type
     * @return ordered list of beans
     */
    public <T> List<T> getOrderedBeansOfType(Class<T> type) {
        Map<String, T> beans = getBeansOfType(type);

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

    /**
     * Get the highest priority bean of the given type.
     *
     * @param type bean type
     * @return highest priority bean or null
     */
    public <T> T getHighestPriorityBean(Class<T> type) {
        java.util.List<T> ordered = getOrderedBeansOfType(type);
        return ordered.isEmpty() ? null : ordered.get(0);
    }

    /**
     * Get service priority from @Service annotation.
     *
     * @param clazz the class to check
     * @return priority value (default 0)
     */
    private int getServicePriority(Class<?> clazz) {
        Service service = clazz.getAnnotation(Service.class);
        return service != null ? service.priority() : 0;
    }

    /**
     * Check if bean is singleton.
     *
     * @param name bean name
     * @return true if singleton
     */
    public boolean isSingleton(String name) {
        BeanDefinition definition = beanDefinitions.get(name);
        if (definition != null) {
            return definition.isSingleton();
        }
        BeanScope scope = beanScopes.get(name);
        return scope == null || scope == BeanScope.SINGLETON;
    }

    /**
     * Check if bean is prototype.
     *
     * @param name bean name
     * @return true if prototype
     */
    public boolean isPrototype(String name) {
        BeanDefinition definition = beanDefinitions.get(name);
        if (definition != null) {
            return definition.isPrototype();
        }
        BeanScope scope = beanScopes.get(name);
        return scope == BeanScope.PROTOTYPE;
    }

    /**
     * Get bean type.
     *
     * @param name bean name
     * @return bean type
     */
    public Class<?> getType(String name) {
        Class<?> type = beanTypes.get(name);
        if (type != null) {
            return type;
        }
        
        Object bean = singletons.get(name);
        if (bean != null) {
            return bean.getClass();
        }
        
        BeanDefinition definition = beanDefinitions.get(name);
        if (definition != null) {
            return definition.getBeanClass();
        }
        
        return null;
    }

    /**
     * Initialize all singletons.
     */
    public void preInstantiateSingletons() {
        try {
            String[] beanNames = getBeanDefinitionNames();
            for (String beanName : beanNames) {
                BeanDefinition definition = beanDefinitions.get(beanName);
                if (definition != null && definition.isSingleton() && !definition.isLazyInit()) {
                    try {
                        getBean(beanName);
                    } catch (LinkageError | TypeNotPresentException e) {
                        // createBean already recorded the skip via ModuleScanDiagnostics and
                        // logged a local WARNING (07-21) -- this catch only needs to move on to
                        // the next bean, so one poisoned bean no longer takes the whole module
                        // (and every other bean it declares) down with it.
                        continue;
                    }
                }
            }
        } finally {
            // D-19: one SEVERE summary for this container's bean-creation phase, independently
            // keyed from ComponentScanner's own basePackage-keyed summary and from any
            // PluginManager-keyed one -- three independent accumulator keys, matching the
            // multi-keyed-accumulator design plan 07-04 already established. A container with no
            // skipped bean never invokes the emitter at all.
            ModuleScanDiagnostics.emitSummary(diagnosticOwnerLabel());
        }
    }

    /**
     * Start the container.
     */
    public void start() {
        if (!isStarted) {
            preInstantiateSingletons();
            isStarted = true;
        }
    }

    /**
     * Stop the container.
     */
    public void stop() {
        isStarted = false;
    }

    /**
     * Check if container is running.
     *
     * @return true if running
     */
    public boolean isRunning() {
        return isStarted;
    }

    /**
     * Scan components in packages.
     *
     * @param basePackages packages to scan
     */
    public void scanComponents(String... basePackages) {
        ComponentScanner scanner = new ComponentScanner(this);
        scanner.scanPackages(basePackages);
    }

    /**
     * Shared module scan for Paper and in-process boots. Replacements affect assembly only, not
     * which source or packages the scanner discovers.
     */
    public void scanModuleComponents(Class<? extends UltiToolsPlugin> module, @Nullable BootstrapResult testBoot,
                                     String... basePackages) {
        scanModuleComponentsFromSource(module, testBoot, PluginCodeSource.resolve(module), basePackages);
    }

    @Nullable String diagnosticOwnerLabel() {
        if (conditionalConfigOwner != null) {
            return conditionalConfigOwner.diagnosticLabel();
        }
        return displayName == null || displayName.isBlank() ? null : "Module '" + displayName + "'";
    }

    /** Scans the same resolved code source as module entity discovery. */
    @ApiStatus.Internal
    public void scanModuleComponentsFromSource(Class<? extends UltiToolsPlugin> module, @Nullable BootstrapResult testBoot,
            @Nullable PluginCodeSource source, String... basePackages) {
        var replacements = testBoot == null ? Map.<Class<?>, Object>of() : testBoot.testBeanReplacements(module);
        if (basePackages.length == 0 && replacements.isEmpty()) {
            return;
        }
        var plan = replacements.isEmpty() ? null : new TestBeanReplacements(this, module.getName(), replacements);
        var sources = new ArrayList<PluginCodeSource>();
        if (source != null) {
            sources.add(source);
            if (testBoot != null && source.isDirectory()) {
                testBoot.testModuleCodeSources(module).stream()
                        .filter(extra -> !extra.path().equals(source.path())).forEach(sources::add);
            }
        }
        var scanSources = List.copyOf(sources);
        testModuleScanSources = scanSources.size() > 1 ? scanSources : List.of();
        new ComponentScanner(this, plan).scanOwnedSources(scanSources, module.getClassLoader(),
                "Module '" + scanOwnerName(module.getName()) + "'", basePackages);
    }

    /** Scans the external plugin's package using the class that supplies its code location, if any. */
    @ApiStatus.Internal
    public void scanExternalComponents(@Nullable Class<?> sourceClass, String basePackage) {
        var source = sourceClass == null ? null : PluginCodeSource.resolve(sourceClass);
        var owner = sourceClass == null ? getClassLoader() : sourceClass.getClassLoader();
        scanExternalComponentsFromSource(source, owner, basePackage);
    }

    /** Scans the same resolved code source as external plugin entity discovery. */
    @ApiStatus.Internal
    public void scanExternalComponentsFromSource(@Nullable PluginCodeSource source, ClassLoader owner, String basePackage) {
        new ComponentScanner(this).scanOwnedSources(source == null ? List.of() : List.of(source), owner,
                "Plugin '" + scanOwnerName("external plugin") + "'", basePackage);
    }

    /** Sets the scan-time owner without making the internal owner available as a bean; returns its ledger cleanup. */
    @ApiStatus.Internal
    public Runnable bindConditionalConfigOwner(ConfigOwner owner) {
        conditionalConfigOwner = owner;
        return () -> {
            ConditionalRegistrationEvaluator.clearOwner(owner);
            conditionalConfigOwner = null;
        };
    }

    ConfigOwner conditionalConfigOwner() {
        return conditionalConfigOwner == null
                ? UltiToolsPlugin.configOwner(getBean(UltiToolsPlugin.class)) : conditionalConfigOwner;
    }

    private String scanOwnerName(String fallback) {
        return displayName == null ? fallback : displayName;
    }

    /**
     * Process configuration class.
     * <p>
     * Reads {@code @ComponentScan} through {@link MergedAnnotationResolver#find} rather than a
     * bare {@code configClass.getAnnotation(ComponentScan.class)} -- a class meta-annotated with
     * {@code @UltiToolsModule} carries its {@code scanBasePackages()}/{@code
     * scanBasePackageClasses()} values onto the merged {@code @ComponentScan} view via their
     * {@code @AliasFor} declarations (D-01), which a bare lookup would miss entirely. The result
     * is additive across {@code value()}, {@code basePackages()} and the packages named by
     * {@code basePackageClasses()} -- in that declaration order, with duplicates collapsed to
     * their first occurrence (GEN-06) -- not a first-match choice among them.
     * <p>
     * A configuration class from an in-process test module's declared scan sources can scan all
     * of those sources. Otherwise, only the configuration class's own code source is scanned.
     *
     * @param configClass configuration class
     */
    public void processConfigurationClass(Class<?> configClass) {
        ComponentScan merged = MergedAnnotationResolver.find(configClass, ComponentScan.class);
        if (merged == null) {
            return;
        }
        LinkedHashSet<String> basePackages = new LinkedHashSet<>();
        basePackages.addAll(Arrays.asList(merged.value()));
        basePackages.addAll(Arrays.asList(merged.basePackages()));
        for (Class<?> markerClass : merged.basePackageClasses()) {
            // Class.getPackage() is null for an array type/primitive/void -- skip rather than
            // fold a null entry into the scan set (T-03-31).
            Package markerPackage = markerClass.getPackage();
            if (markerPackage != null) {
                basePackages.add(markerPackage.getName());
            }
        }
        if (basePackages.isEmpty()) {
            // Default to the package of the configuration class, exactly as before.
            basePackages.add(configClass.getPackage().getName());
        }
        var sources = testModuleScanSources;
        if (sources.stream().noneMatch(source -> source.defines(configClass))) {
            var source = PluginCodeSource.resolve(configClass);
            sources = source == null ? List.of() : List.of(source);
        }
        new ComponentScanner(this).scanSources(sources, configClass.getClassLoader(),
                scanOwnerName(configClass.getName()), basePackages.toArray(String[]::new));
    }

    /**
     * Whether {@code failure} reports a failed static initializer: the first failure
     * ({@link ExceptionInInitializerError}) or the JVM's later
     * {@code NoClassDefFoundError: Could not initialize class ...} for the same class.
     */
    private static boolean isFailedStaticInitializer(Throwable failure) {
        if (failure instanceof ExceptionInInitializerError) {
            return true;
        }
        String message = failure.getMessage();
        return failure instanceof NoClassDefFoundError && message != null
                && message.startsWith("Could not initialize class ");
    }
}
