package com.ultikits.ultitools.context;

import com.ultikits.ultitools.config.ConfigOwner;
import java.lang.ref.ReferenceQueue;
import java.lang.ref.WeakReference;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.logging.Logger;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.aop.ProxyFactory;
import com.ultikits.ultitools.bootstrap.BootstrapResult;
import com.ultikits.ultitools.exceptions.ContainerException;
import com.ultikits.ultitools.exceptions.Diagnostic;
import com.ultikits.ultitools.exceptions.ErrorCode;
import com.ultikits.ultitools.utils.ModuleScanDiagnostics;

import org.jetbrains.annotations.ApiStatus;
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
@ApiStatus.Internal
public class SimpleContainer implements BeanRegistry {
    private static final Logger LOGGER = Logger.getLogger(SimpleContainer.class.getName());
    
    final Map<String, Object> singletonObjects = new ConcurrentHashMap<>();
    private final ReentrantLock creationLock = new ReentrantLock();
    final Object singletonLock = new Object();
    final Map<Object, Long> singletonCreationOrder = new IdentityHashMap<>();
    final Map<Object, Object> singletonReplacements = new IdentityHashMap<>();
    final Map<Object, BeanCreation> pendingCreations = new HashMap<>();
    final Map<Class<?>, PendingType> pendingTypes = new HashMap<>();
    final Map<Object, BeanCreation> pendingInstances = new IdentityHashMap<>();
    volatile long closeGeneration;
    boolean closing;
    long nextSingletonOrder;
    
    // Legacy singletons reference (for backwards compatibility - points to singletonObjects)
    final Map<String, Object> singletons = singletonObjects;
    
    final Map<String, Supplier<Object>> suppliers = new ConcurrentHashMap<>();
    final Map<Class<?>, Object> typeMappings = new ConcurrentHashMap<>();
    final Map<Class<?>, Supplier<Object>> typeSuppliers = new ConcurrentHashMap<>();
    // By-type assignability cache for resolved singletons and child-local misses.
    // Distinct from typeMappings, which holds author-declared
    // bindings (registerType/registerTypeSupplier/registerSingleton's own concrete-class
    // binding). Kept separate so a newly registered implementation can invalidate this cache
    // without dropping an explicit binding. Instance-scoped, not static: a static Class-keyed
    // map would pin module classes and block plugin ClassLoader unload (Phase 1 D-35/D-38).
    volatile Map<Class<?>, Object> resolvedTypeCache = new ConcurrentHashMap<>();
    final Map<String, BeanScope> beanScopes = new ConcurrentHashMap<>();
    final Map<String, Class<?>> beanTypes = new ConcurrentHashMap<>();
    final List<BeanPostProcessor> beanPostProcessors = new java.util.concurrent.CopyOnWriteArrayList<>();
    final Map<String, BeanDefinition> beanDefinitions = new ConcurrentHashMap<>();
    final ThreadLocal<Set<String>> prototypesInCreation = ThreadLocal.withInitial(HashSet::new);
    ReferenceQueue<Object> retiredPrototypes = new ReferenceQueue<>();
    final Set<PrototypeIdentity> suppliedPrototypes = new HashSet<>();
    final Set<String> warnedUnproxiedExtensionBeans = new HashSet<>();
    // The container's own memory of a bean whose creation is DETERMINISTICALLY unresolvable for
    // the lifetime of this container's classloader (07-23) -- keyed by bean name, valued by the
    // EXACT LinkageError/TypeNotPresentException createBean already caught for that name. Once a
    // name is present here, getBean(String) fails fast and createBean is never re-invoked for it,
    // so a later, independent caller (e.g. PluginManager.validateCommandExecutorContracts's
    // second getBean() call after preInstantiateSingletons already tried and skipped the same
    // bean once) never re-attempts creation and never re-throws uncaught. Distinct from
    // pendingCreations' transient in-progress tracking: this map records a PERMANENT, terminal
    // failure, not work still underway.
    final Map<String, Throwable> unresolvableBeans = new ConcurrentHashMap<>();
    // Cache for supplier types to avoid instantiation in getBeanNamesForType
    final Map<String, Class<?>> supplierTypes = new ConcurrentHashMap<>();
    // Each @Configuration instance whose @Bean methods the scan's assembly phase has run, by
    // reference identity: a configuration class this container already holds -- created early
    // because a class assembled before it needed it, or assembled by an earlier discovery of the
    // same class -- is reused rather than constructed again, and its @Bean methods run once.
    // Guarded by singletonLock.
    final Set<Object> assembledConfigurations = Collections.newSetFromMap(new IdentityHashMap<>());
    // Only actual factory declarations participate, across all scans of this host.
    final Map<String, Method> beanFactories = new ConcurrentHashMap<>();
    // Test-owned objects remain visible to dependency lookup, never to managed lifecycle work.
    final Set<Object> testStandIns = Collections.synchronizedSet(Collections.newSetFromMap(new IdentityHashMap<>()));
    List<PluginCodeSource> testModuleScanSources = List.of();
    volatile List<BeanInstantiationExtension> beanInstantiationExtensions = List.of();
    SimpleContainer parent;
    private ClassLoader classLoader;
    volatile boolean isStarted;
    // Guard registration and the claim on teardown, never bean callbacks or JVM hook removal.
    final Object shutdownHookLock = new Object();
    @Nullable Thread shutdownHook;
    /** A callback may itself need the waiting thread, so no caller waits indefinitely for release. */
    private static final long DEFAULT_CLOSE_WAIT_MILLIS = TimeUnit.SECONDS.toMillis(10);
    final long closeWaitMillis;
    @Nullable ActiveClose activeClose;
    boolean closedForShutdownHooks;
    // The 07-21 D-19 diagnostic identifier for this container's own bean-creation phase --
    // independently keyed from ComponentScanner's basePackage-keyed summary. Set (for real) via
    // setDisplayName, wired during host assembly.
    String displayName;
    private ConfigOwner conditionalConfigOwner;
    /**
     * Resolves which class to instantiate for a bean. Null means AOP is not wired for this
     * container, in which case every bean is instantiated as its declared class.
     */
    com.ultikits.ultitools.aop.AopProxyResolver aopProxyResolver;

    private record PendingType(BeanCreation owner, Object instance) { }

    record ActiveClose(Thread owner, CountDownLatch done) { }

    // Only the thread holding creationLock walks the nested singleton creation stack.
    private BeanCreation activeCreation;

    final class BeanCreation implements AutoCloseable {
        private BeanCreation parentCreation;
        private boolean deferPublication;
        private Supplier<Object> publication;
        private Object retireOnFailure;
        private List<BeanCreation> completed = List.of();

        private final Object key;
        final long generation;
        private Object original;
        private Object earlyReference;
        private Supplier<Object> earlyFactory;

        BeanCreation(Object key, long generation) {
            this.key = key;
            this.generation = generation;
        }

        /** Levels 2 and 3 of the cache are visible only within this creation's own thread. */
        private Object earlyReference() {
            if (earlyReference == null && earlyFactory != null) {
                earlyReference = earlyFactory.get();
                earlyFactory = null;
            }
            if (earlyReference != null) {
                recordDependency();
            }
            return earlyReference;
        }

        private void recordDependency() {
            // A completed member still depends on the active creation holding its publication.
            BeanCreation owner = this;
            while (owner.publication != null) {
                owner = owner.parentCreation;
            }
            for (BeanCreation consumer = activeCreation; !sameReference(consumer, owner); consumer = consumer.parentCreation) {
                consumer.deferPublication = true;
            }
        }

        private void publishTypes() {
            pendingTypes.forEach((type, binding) -> {
                if (sameReference(binding.owner, this)) {
                    typeMappings.put(type, binding.instance);
                }
            });
        }

        void warnIfEarlyReferenceReplaced(String name, BeanDefinition definition, Object bean) {
            // Check if early reference was created and exposed
            if (isReplacedReference(earlyReference, bean)) {
                // Bean was modified during post-processing, but early ref was already exposed
                // This is a circular dependency issue - log warning
                LOGGER.warning(new Diagnostic(ErrorCode.CIRCULAR_DEPENDENCY,
                        "Bean " + ContainerBeanAssembly.beanSubject(name, definition)
                                + " was modified after a circular dependency exposed its early reference.").render());
            }
        }

        private void defer(Object bean, Supplier<Object> publish, Object retire) {
            earlyReference = bean;
            publication = publish;
            retireOnFailure = retire;
            // Both the original and its post-processed instance identify the same pending owner.
            if (retire != null) {
                pendingInstances.putIfAbsent(bean, this);
            }
            if (parentCreation.completed.isEmpty()) {
                parentCreation.completed = new ArrayList<>();
            }
            parentCreation.completed.addAll(completed);
            parentCreation.completed.add(this);
            completed = List.of();
        }

        private void release() {
            if (!pendingCreations.remove(key, this)) {
                return;
            }
            pendingTypes.values().removeIf(binding -> sameReference(binding.owner, this));
            if (original != null) {
                pendingInstances.remove(original, this);
            }
            if (publication != null) {
                pendingInstances.remove(earlyReference, this);
            }
        }

        @Override
        public void close() {
            activeCreation = parentCreation;
            if (publication != null) {
                return; // The enclosing creation now owns publication or rollback.
            }
            synchronized (singletonLock) {
                release();
                completed.forEach(BeanCreation::release);
            }
            // Only a failed creation still holds completed members. Run callbacks outside the lock.
            if (completed.isEmpty()) {
                return;
            }
            Set<Object> retired = Collections.newSetFromMap(new IdentityHashMap<>());
            for (BeanCreation member : completed.reversed()) {
                if (member.retireOnFailure != null && retired.add(member.retireOnFailure)) {
                    ContainerBeanAssembly.invokePreDestroyMethods(member.retireOnFailure, LOGGER);
                }
            }
        }
    }

    /** A supplied prototype is never kept alive by its container. */
    static final class PrototypeIdentity extends WeakReference<Object> {
        private final int identityHash;

        PrototypeIdentity(Object instance, ReferenceQueue<Object> queue) {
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
        Object pending = allowEarlyReference ? pendingReference(beanName) : null;
        return pending != null ? pending : singletonObjects.get(beanName);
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

    private @Nullable BeanCreation ownCreation(Object key) {
        if (!creationLock.isHeldByCurrentThread()) {
            return null;
        }
        synchronized (singletonLock) {
            return pendingCreations.get(key);
        }
    }

    final @Nullable Object pendingReference(Object key) {
        BeanCreation creation = ownCreation(key);
        return creation == null ? null : creation.earlyReference();
    }

    /** Only the creator can see completed registrations awaiting cycle publication. */
    final Map<String, Object> visibleSingletons() {
        if (!creationLock.isHeldByCurrentThread()) {
            return singletonObjects;
        }
        synchronized (singletonLock) {
            Map<String, Object> view = null;
            for (BeanCreation creation : pendingCreations.values()) {
                if (creation.publication != null && creation.key instanceof String name) {
                    if (view == null) {
                        view = new HashMap<>(singletonObjects);
                    }
                    view.put(name, creation.earlyReference);
                }
            }
            return view == null ? singletonObjects : view;
        }
    }

    /** Inspecting candidates does not make a bean dependent on them. Returning one does. */
    final void recordLookup(String name) {
        BeanCreation creation = ownCreation(name);
        if (creation != null && creation.publication != null) {
            creation.recordDependency();
        }
    }

    final Object withCreationLock(Object key, long generation, Supplier<Object> create) {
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
    final BeanCreation beginCreation(Object key, long generation) {
        synchronized (singletonLock) {
            requireOpen(key, generation);
            if (pendingCreations.containsKey(key)) {
                throw ContainerException.circularDependency(key.toString());
            }
            BeanCreation creation = new BeanCreation(key, generation);
            creation.parentCreation = activeCreation;
            activeCreation = creation;
            pendingCreations.put(key, creation);
            return creation;
        }
    }

    /** Reuse a published or fully assembled pending owner before claiming a new instance. */
    final @Nullable Object claimInstance(BeanCreation creation, Object instance) {
        Objects.requireNonNull(instance, "instance");
        synchronized (singletonLock) {
            requireOpen(creation.key, creation.generation);
            Object managed = findManagedSingleton(instance);
            if (managed != null) {
                return managed;
            }
            BeanCreation pending = pendingInstances.get(instance);
            if (pending != null) {
                if (pending.publication != null) {
                    // Reading the completed member also defers this alias until its cycle succeeds.
                    return pending.earlyReference();
                }
                throw ContainerException.circularDependency(creation.key.toString());
            }
            creation.original = instance;
            pendingInstances.put(instance, creation);
            return null;
        }
    }

    final void requireOpen(Object key, long generation) {
        if (closing || closeGeneration != generation) {
            throw new ContainerClosedDuringCreation(key);
        }
    }

    static final class ContainerClosedDuringCreation extends ContainerException {
        private ContainerClosedDuringCreation(Object key) {
            super("Cannot publish bean '" + key + "': its container is closing or closed.");
        }
    }

    /** Publication runs framework bookkeeping only; teardown of an unpublished bean runs outside the lock. */
    final Object commitCreation(BeanCreation creation, Object bean, Supplier<Object> publish,
            @Nullable Object retireOnClose) {
        return commitCreation(creation, bean, publish, retireOnClose, null);
    }

    final Object commitCreation(BeanCreation creation, Object bean, Supplier<Object> publish,
            @Nullable Object retireOnClose, @Nullable Class<?> boundType) {
        synchronized (singletonLock) {
            if (!closing && closeGeneration == creation.generation) {
                if (boundType != null) {
                    pendingTypes.put(boundType, new PendingType(creation, bean));
                }
                if (creation.deferPublication) {
                    creation.defer(bean, publish, retireOnClose);
                    return bean;
                }
                // All callbacks in the cycle succeeded. Preserve completion order for teardown.
                for (BeanCreation member : creation.completed) {
                    member.publication.get();
                    member.publishTypes();
                    member.release();
                }
                creation.completed = List.of();
                Object published = publish.get();
                creation.publishTypes();
                creation.release();
                return published;
            }
        }
        if (retireOnClose != null) {
            ContainerBeanAssembly.invokePreDestroyMethods(retireOnClose, LOGGER);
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

    final Object bindOwnedSingleton(String beanName, Object singletonObject) {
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
            typeMappings.values().removeIf(bound -> bound == previous);
        }
        // Every publication, including a supplier's first product or a post-processed bean,
        // can expose a type that was absent from the definition. Retire the entire generation.
        invalidateResolvedTypeCache();
    }

    /** Checks the owner of an instance, releasing each lifecycle lock before moving to its parent. */
    final Object findManagedSingleton(Object instance) {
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

    final void rememberSingletonReplacement(Object original, Object replacement) {
        if (isReplacedReference(original, replacement) && singletonCreationOrder.containsKey(replacement)) {
            singletonReplacements.put(original, replacement);
        }
    }

    // An equal bean or lookup snapshot can belong to a different creation.
    @SuppressWarnings("PMD.CompareObjectsWithEquals")
    private static boolean sameReference(Object left, Object right) {
        return left == right;
    }

    private static boolean isReplacedReference(Object original, Object replacement) {
        return original != null && !sameReference(original, replacement);
    }

    final Object addSingletonAlias(String name, Object instance) {
        unresolvableBeans.remove(name);
        bindSingletonName(name, instance);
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
     * postProcessAfterInitialization} sequence {@code createBean} runs for a container-constructed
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
     * (WR-02).</b> Unlike {@code createBean}, this method does not add an early reference to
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
     * ({@code @Service}/{@code @Component}), where {@code createBean} can expose early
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
        beanAssembly().registerSingleton(name, instance);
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
            Objects.requireNonNull(type, "type");
            BeanCreation owner = pendingInstances.get(instance);
            if (owner != null) {
                pendingTypes.put(type, new PendingType(owner, instance));
            } else {
                // A later registration supersedes even a binding still awaiting publication.
                pendingTypes.remove(type);
                typeMappings.put(type, instance);
            }
        }
    }

    final Object typeBinding(Class<?> type) {
        if (creationLock.isHeldByCurrentThread()) {
            synchronized (singletonLock) {
                PendingType binding = pendingTypes.get(type);
                if (binding != null) {
                    binding.owner.recordDependency();
                    return binding.instance;
                }
                // Mirror last-name replacement without hiding a surviving alias or a type-only binding.
                Object published = typeMappings.get(type);
                if (published != null && singletonCreationOrder.containsKey(published)) {
                    Map<String, Object> view = visibleSingletons();
                    if (!sameReference(view, singletonObjects)
                            && view.values().stream().noneMatch(value -> sameReference(value, published))) {
                        return null;
                    }
                }
            }
        }
        return typeMappings.get(type);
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
        return new ContainerBeanLookup(this).getBean(name);
    }

    /**
     * Get bean by type.
     *
     * @param type bean type
     * @return bean instance
     */
    public <T> T getBean(Class<T> type) {
        return new ContainerBeanLookup(this).getBean(type);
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

    /** Reload reports individual components, even when a different scanned bean is assignable. */
    boolean hasConstructedComponent(Class<?> type) {
        // Assembly binds the declared class even for a proxy. Explicit registerType bindings count too.
        if (type.isInstance(typeMappings.get(type))) {
            return true;
        }
        Set<Object> otherComponents = Collections.newSetFromMap(new IdentityHashMap<>());
        beanDefinitions.forEach((name, definition) -> {
            if (definition instanceof ScannedDefinition && definition.getBeanClass() != type) {
                otherComponents.add(singletonObjects.get(name));
            }
        });
        // A scanned instance may also appear under aliases or its own type mapping.
        Predicate<Object> matches = bean -> type.isInstance(bean) && !otherComponents.contains(bean);
        return typeMappings.values().stream().anyMatch(matches) || singletonObjects.values().stream().anyMatch(matches)
                || parent != null && parent.hasConstructedComponent(type);
    }

    /**
     * Report whether a constructed instance assignable to {@code type} already exists in this
     * container or any parent, without constructing anything.
     * <p>
     * This exists because {@link #getBeanNamesForType(Class)} answers a different question. That
     * method enumerates <i>names</i>, and it draws them from three of the four places an instance
     * can live: {@code singletons}, {@code beanDefinitions} and {@code supplierTypes}. It does
     * not consult {@code typeMappings}, so an instance installed only through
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
     * singletons here, and {@code typeMappings} holds already-constructed objects.
     *
     * @param type the type to look for
     * @return {@code true} if a constructed instance assignable to {@code type} is already held
     * @since 6.3.0
     */
    public boolean hasConstructedInstanceOfType(Class<?> type) {
        return new ContainerBeanLookup(this).hasConstructedInstanceOfType(type);
    }

    /**
     * Get bean names for type.
     * <p>
     * Enumerates names from {@code singletons}, {@code beanDefinitions} and
     * {@code supplierTypes}, plus any parent container. It deliberately answers "what is it
     * called", not "is it here": {@code typeMappings} holds instances bound by
     * {@link #registerType(Class, Object)} under no name at all, so they cannot appear here.
     * For a presence question, use {@link #hasConstructedInstanceOfType(Class)}.
     *
     * @param type bean type
     * @return bean names
     */
    public String[] getBeanNamesForType(Class<?> type) {
        return new ContainerBeanLookup(this).getBeanNamesForType(type);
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
    public void close() {
        lifecycle().close();
    }

    /**
     * Check if container contains bean.
     *
     * @param name bean name
     * @return true if contains
     */
    public boolean containsBean(String name) {
        return visibleSingletons().containsKey(name) || suppliers.containsKey(name) ||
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
            beanName = ContainerBeanLookup.getBeanName(type);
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
            return Collections.unmodifiableCollection(lifecycle().distinctManagedSingletonInstances());
        }
    }

    /**
     * The instances of {@link #getSingletonValues()} in the order in which their creation completed.
     *
     * @return a snapshot; an injected bean comes before the bean that received it, except in a dependency cycle.
     *         Empty while the container closes, because some of its beans may already be destroyed
     */
    @ApiStatus.Internal
    public List<Object> singletonsInCreationOrder() {
        synchronized (singletonLock) {
            if (closing) {
                return List.of();
            }
            List<Object> beans = lifecycle().distinctManagedSingletonInstances();
            beans.sort(Comparator.comparingLong(singletonCreationOrder::get));
            return beans;
        }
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
        lifecycle().registerShutdownHook();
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

    static final class ScannedDefinition extends BeanDefinition {
        ScannedDefinition(Class<?> type, String name) {
            super(type, name);
        }
    }

    static final class ComponentNameConflict extends ContainerException {
        ComponentNameConflict(String name, Class<?> first, Class<?> second) {
            super(ErrorCode.DUPLICATE_BEAN, "Scanned components " + first.getName() + " and " + second.getName()
                    + " both use bean name '" + name + "'.");
        }

        ComponentNameConflict(String name, Method first, Method second) {
            super(ErrorCode.DUPLICATE_BEAN, "@Bean methods " + describe(first) + " and " + describe(second)
                    + " both use bean name '" + name + "'.");
        }

        static String describe(Method factory) {
            return factory.getDeclaringClass().getName() + "#" + factory.getName() + "()";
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
            if (definition instanceof ScannedDefinition
                    && beanDefinitions.get(name) instanceof ScannedDefinition previous) {
                if (previous.getBeanClass() == beanType) {
                    return;
                }
                throw new ComponentNameConflict(name, previous.getBeanClass(), beanType);
            }
            unresolvableBeans.remove(name);
            beanDefinitions.put(name, definition);
            beanTypes.put(name, beanType);
            invalidateResolvedTypeCache();
        }
    }

    /**
     * Invalidates the by-type assignability resolution cache ({@code resolvedTypeCache}).
     * <p>
     * Called whenever a new bean definition or singleton is registered, so a subsequently
     * registered implementation of an already-resolved type participates in the next
     * adjudication instead of being masked by a resolution cached before it existed (D-12).
     * Never touches {@code typeMappings} -- that map holds author-declared bindings
     * ({@code registerType}/{@code registerTypeSupplier}/{@code registerSingleton}'s own
     * concrete-class binding), which must survive registration of unrelated beans.
     */
    final void invalidateResolvedTypeCache() {
        resolvedTypeCache = new ConcurrentHashMap<>();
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
        return new ContainerBeanLookup(this).getBeanDefinitionNames();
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
    public <T> Map<String, T> getBeansOfType(Class<T> type) {
        return new ContainerBeanLookup(this).getBeansOfType(type);
    }

    /**
     * Get beans of type ordered by @Service priority.
     * Higher priority beans come first.
     *
     * @param type bean type
     * @return ordered list of beans
     */
    public <T> List<T> getOrderedBeansOfType(Class<T> type) {
        return new ContainerBeanLookup(this).getOrderedBeansOfType(type);
    }

    /**
     * Get the highest priority bean of the given type.
     *
     * @param type bean type
     * @return highest priority bean or null
     */
    public <T> T getHighestPriorityBean(Class<T> type) {
        return new ContainerBeanLookup(this).getHighestPriorityBean(type);
    }

    /**
     * Check if bean is singleton.
     *
     * @param name bean name
     * @return true if singleton
     */
    public boolean isSingleton(String name) {
        return new ContainerBeanLookup(this).isSingleton(name);
    }

    /**
     * Check if bean is prototype.
     *
     * @param name bean name
     * @return true if prototype
     */
    public boolean isPrototype(String name) {
        return new ContainerBeanLookup(this).isPrototype(name);
    }

    /**
     * Get bean type.
     *
     * @param name bean name
     * @return bean type
     */
    public Class<?> getType(String name) {
        return new ContainerBeanLookup(this).getType(name);
    }

    /**
     * Initialize all singletons.
     */
    public void preInstantiateSingletons() {
        lifecycle().preInstantiateSingletons();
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
        new ContainerComponentDiscovery(this).scanModuleComponentsFromSource(module, testBoot, source, basePackages);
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
        new ContainerComponentDiscovery(this).scanExternalComponentsFromSource(source, owner, basePackage);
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
        new ContainerComponentDiscovery(this).processConfigurationClass(configClass);
    }

    final ContainerBeanAssembly beanAssembly() {
        return new ContainerBeanAssembly(this, LOGGER, ModuleScanDiagnostics::recordSkippedClass);
    }

    private ContainerLifecycle lifecycle() {
        return new ContainerLifecycle(this, LOGGER,
                hook -> Runtime.getRuntime().addShutdownHook(hook),
                hook -> Runtime.getRuntime().removeShutdownHook(hook), ModuleScanDiagnostics::emitSummary);
    }
}
