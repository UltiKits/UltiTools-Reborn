package com.ultikits.ultitools.context;

import java.lang.ref.ReferenceQueue;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.logging.Logger;

import com.ultikits.ultitools.context.SimpleContainer.ActiveClose;

final class ContainerLifecycle {
    private final SimpleContainer container;
    private final Logger logger;
    private final Consumer<Thread> registerHook;
    private final Consumer<Thread> removeHook;
    private final Consumer<String> emitScanSummary;

    ContainerLifecycle(SimpleContainer container, Logger logger, Consumer<Thread> registerHook,
            Consumer<Thread> removeHook, Consumer<String> emitScanSummary) {
        this.container = container;
        this.logger = logger;
        this.registerHook = registerHook;
        this.removeHook = removeHook;
        this.emitScanSummary = emitScanSummary;
    }

    @SuppressWarnings("PMD.CompareObjectsWithEquals") // Only the registered hook thread may acknowledge its snapshot.
    void close() {
        ActiveClose run;
        Thread hook;
        boolean owner;
        synchronized (container.shutdownHookLock) {
            owner = container.activeClose == null;
            if (owner) {
                if (container.closedForShutdownHooks && Thread.currentThread() == container.shutdownHook) {
                    // A normal close finished after the JVM had already taken its snapshot of hooks.
                    container.shutdownHook = null;
                    return;
                }
                container.activeClose = new ActiveClose(Thread.currentThread(), new CountDownLatch(1));
                container.closedForShutdownHooks = true;
            }
            run = container.activeClose;
            hook = container.shutdownHook;
        }
        if (!owner) {
            awaitClose(run);
            return;
        }
        try {
            closeBeans();
        } finally {
            synchronized (container.singletonLock) {
                container.closing = false;
            }
            try {
                if (hook != null) { removeShutdownHook(hook); }
            } finally {
                synchronized (container.shutdownHookLock) {
                    container.activeClose = null;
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
            if (run.done().await(container.closeWaitMillis, TimeUnit.MILLISECONDS)) { return; }
        } catch (InterruptedException interrupted) {
            caller.interrupt();
        } finally {
            synchronized (container.shutdownHookLock) {
                if (caller == container.shutdownHook) { container.shutdownHook = null; }
            }
        }
        logger.warning("Stopped waiting for container close; the container may still be releasing its beans.");
    }

    @SuppressWarnings("PMD.CompareObjectsWithEquals") // Only this exact hook can release its own snapshot reference.
    private void removeShutdownHook(Thread hook) {
        try {
            removeHook.accept(hook);
        } catch (IllegalStateException ignored) {
            if (hook != Thread.currentThread()) {
                // The JVM will still call this particular thread. Keep its identity until it arrives.
                return;
            }
        }
        synchronized (container.shutdownHookLock) {
            container.shutdownHook = null;
        }
    }

    private void closeBeans() {
        logger.fine("Closing container...");

        List<Object> beans;
        synchronized (container.singletonLock) {
            container.closing = true;
            container.closeGeneration++;
            container.pendingCreations.clear();
            container.pendingInstances.clear();
            container.pendingTypes.clear();
            container.singletonLock.notifyAll();
            beans = distinctManagedSingletonInstances();
            beans.sort(Comparator.comparingLong(container.singletonCreationOrder::get));
        }
        for (Object bean : beans.reversed()) {
            ContainerBeanAssembly.invokePreDestroyMethods(bean, logger);
        }

        synchronized (container.singletonLock) {
            container.singletonObjects.clear();
            container.singletonCreationOrder.clear();
            container.singletonReplacements.clear();
            container.nextSingletonOrder = 0;
            container.testStandIns.clear();
            container.suppliers.clear();
            container.typeMappings.clear();
            container.typeSuppliers.clear();
            container.beanScopes.clear();
            container.beanTypes.clear();
            container.beanDefinitions.clear();
            container.beanPostProcessors.clear();
            container.beanInstantiationExtensions = List.of();
            container.supplierTypes.clear();
            container.invalidateResolvedTypeCache();
            container.unresolvableBeans.clear();
            container.warnedUnproxiedExtensionBeans.clear();
            container.suppliedPrototypes.clear();
            container.retiredPrototypes = new ReferenceQueue<>();
            container.assembledConfigurations.clear();
            container.beanFactories.clear();
            container.isStarted = false;
        }

        logger.info("Container closed.");
    }

    /**
     * Each distinct owned singleton instance in this container once, by reference identity -- the same
     * {@link IdentityHashMap} technique {@link SimpleContainer#getOrderedBeansOfType(Class)} uses, and for the
     * same reason: a bean may override {@code equals()}, and only the same object reached through
     * two names may collapse (C50).
     *
     * @return a new list of distinct singleton instances
     */
    List<Object> distinctManagedSingletonInstances() {
        Map<Object, Boolean> seenByIdentity = new IdentityHashMap<>();
        List<Object> distinct = new ArrayList<>();
        for (Object bean : container.singletonObjects.values()) {
            if (container.singletonCreationOrder.containsKey(bean) && !container.testStandIns.contains(bean)
                    && seenByIdentity.put(bean, Boolean.TRUE) == null) {
                distinct.add(bean);
            }
        }
        return distinct;
    }

    void registerShutdownHook() {
        synchronized (container.shutdownHookLock) {
            if (container.activeClose != null || container.shutdownHook != null || (container.closedForShutdownHooks && !container.isStarted)) {
                return;
            }
            Thread hook = new Thread(container::close);
            registerHook.accept(hook);
            container.shutdownHook = hook;
            container.closedForShutdownHooks = false;
        }
    }

    void preInstantiateSingletons() {
        try {
            String[] beanNames = container.getBeanDefinitionNames();
            for (String beanName : beanNames) {
                BeanDefinition definition = container.beanDefinitions.get(beanName);
                if (definition != null && definition.isSingleton() && !definition.isLazyInit()) {
                    try {
                        container.getBean(beanName);
                    } catch (LinkageError | TypeNotPresentException e) {
                        // createBean already recorded the skip through the injected recorder and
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
            // multi-keyed-accumulator design plan 07-04 already established. The emitter logs
            // nothing when no skipped beans were recorded.
            emitScanSummary.accept(container.diagnosticOwnerLabel());
        }
    }
}
