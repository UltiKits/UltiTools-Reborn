package com.ultikits.ultitools.context;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;

import com.ultikits.ultitools.annotations.ExceptionCatch;
import com.ultikits.ultitools.annotations.PostConstruct;
import com.ultikits.ultitools.annotations.PreDestroy;
import com.ultikits.ultitools.annotations.Transactional;
import com.ultikits.ultitools.aop.AopEligibility;
import com.ultikits.ultitools.aop.ProxyFactory;
import com.ultikits.ultitools.context.SimpleContainer.BeanCreation;
import com.ultikits.ultitools.context.SimpleContainer.ContainerClosedDuringCreation;
import com.ultikits.ultitools.context.SimpleContainer.PrototypeIdentity;
import com.ultikits.ultitools.exceptions.ContainerException;
import com.ultikits.ultitools.exceptions.Diagnostic;
import com.ultikits.ultitools.exceptions.ErrorCode;
import com.ultikits.ultitools.utils.ReflectionUtil;

import org.jetbrains.annotations.Nullable;

@SuppressWarnings("PMD.AvoidAccessibilityAlteration") // IoC container invokes constructors and lifecycle methods
final class ContainerBeanAssembly {
    private static final ThreadLocal<Set<ContainerException>> DEPENDENCY_FAILURES = new ThreadLocal<>();

    private final SimpleContainer container;
    private final Logger logger;
    private final SkippedClassRecorder skippedClassRecorder;

    @FunctionalInterface
    interface SkippedClassRecorder {
        void record(@Nullable String ownerLabel, String className, Throwable failure);
    }

    ContainerBeanAssembly(SimpleContainer container, Logger logger, SkippedClassRecorder skippedClassRecorder) {
        this.container = container;
        this.logger = logger;
        this.skippedClassRecorder = skippedClassRecorder;
    }

    void registerSingleton(String name, Object instance) {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(instance, "instance");
        long generation = container.closeGeneration;
        if (!registerExistingSingleton(name, instance, generation)) {
            container.withCreationLock(name, generation, () -> assembleAndRegisterSingleton(name, instance, generation));
        }
    }

    /** A free name for an already assembled object needs bookkeeping only. */
    private boolean registerExistingSingleton(String name, Object instance, long generation) {
        synchronized (container.singletonLock) {
            container.requireOpen(name, generation);
            if (container.pendingCreations.containsKey(name)) {
                return false;
            }
            if (container.isTestStandIn(instance)) {
                bindRegisteredSingleton(name, instance, instance);
                return true;
            }
            Object managed = container.findManagedSingleton(instance);
            if (managed == null) {
                return false;
            }
            container.addSingletonAlias(name, managed);
            return true;
        }
    }

    private Object assembleAndRegisterSingleton(String name, Object instance, long generation) {
        try (BeanCreation creation = container.beginCreation(name, generation)) {
            boolean standIn = container.isTestStandIn(instance);
            if (!standIn) {
                Object managed = container.claimInstance(creation, instance);
                if (managed != null) {
                    return container.commitCreation(creation, managed,
                            () -> container.addSingletonAlias(name, managed), null);
                }
                refuseIfAopAnnotated(instance);
            }

            Object bean = standIn ? instance : assembleSingletonInstance(name, instance);
            return container.commitCreation(creation, bean,
                    () -> bindRegisteredSingleton(name, instance, bean), standIn ? null : bean);
        }
    }

    private Object bindRegisteredSingleton(String name, Object original, Object bean) {
        container.unresolvableBeans.remove(name);
        container.bindOwnedSingleton(name, bean);
        container.rememberSingletonReplacement(original, bean);
        container.typeMappings.put(bean.getClass(), bean);
        container.invalidateResolvedTypeCache();
        return bean;
    }

    private Object assembleSingletonInstance(String name, Object bean) {
        Object assembled = bean;
        for (BeanPostProcessor processor : container.beanPostProcessors) {
            assembled = processor.postProcessBeforeInitialization(assembled, name);
        }
        container.getAutowireCapableBeanFactory().autowireBean(assembled);
        invokePostConstructMethods(name, assembled);
        for (BeanPostProcessor processor : container.beanPostProcessors) {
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
    private static void refuseIfAopAnnotated(Object instance) {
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

    Object createPrototype(String name, BeanDefinition definition, long generation) {
        Set<String> pending = container.prototypesInCreation.get();
        if (!pending.add(name)) {
            throw new ContainerException(ErrorCode.CIRCULAR_DEPENDENCY,
                    "Circular dependency detected for prototype bean '" + name
                            + "'. Currently creating beans: " + pending);
        }
        try {
            return createBean(name, definition, container.new BeanCreation(name, generation));
        } finally {
            pending.remove(name);
            if (pending.isEmpty()) {
                container.prototypesInCreation.remove();
            }
        }
    }

    private void claimSuppliedPrototype(String name, Object instance, long generation) {
        synchronized (container.singletonLock) {
            container.requireOpen(name, generation);
            for (var retired = container.retiredPrototypes.poll(); retired != null; retired = container.retiredPrototypes.poll()) {
                container.suppliedPrototypes.remove(retired);
            }
            if (!container.suppliedPrototypes.add(new PrototypeIdentity(instance, container.retiredPrototypes))) {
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
    Object createBean(String name, BeanDefinition definition, BeanCreation creation) {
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
            logger.fine("Creating bean: " + name);

            Method factory = definition.getFactoryMethod();
            List<BeanInstantiationExtension> extensions = container.beanInstantiationExtensions;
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
            boolean standIn = container.isTestStandIn(original);
            Object managed = null;
            if (!standIn && (singleton || factory != null || supplied)) {
                managed = singleton ? container.claimInstance(creation, original) : container.findManagedSingleton(original);
            }
            Object bean = original;
            if (managed != null) {
                if (singleton) {
                    Class<?> declaredType = definition.getBeanClass();
                    Object alias = managed;
                    container.commitCreation(creation, alias, () -> {
                        container.addSingletonAlias(name, alias);
                        if (!container.typeSuppliers.containsKey(declaredType)) {
                            container.typeMappings.putIfAbsent(declaredType, alias);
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
                container.addSingletonFactory(name, () -> earlyBean);
            }

            // Apply bean post processors before initialization
            for (BeanPostProcessor processor : container.beanPostProcessors) {
                bean = processor.postProcessBeforeInitialization(bean, name);
            }

            // Autowire dependencies (may trigger circular dependency resolution)
            container.getAutowireCapableBeanFactory().autowireBean(bean);

            try {
                invokePostConstructMethods(name, bean);
            } catch (ContainerException e) {
                // Only this bean's callback supplies the headline; a failed dependency is logged
                // in the context of the bean that depended on it below.
                callbackFailure = Diagnostic.descriptionOf(e);
                throw e;
            }

            // Apply bean post processors after initialization
            for (BeanPostProcessor processor : container.beanPostProcessors) {
                bean = processor.postProcessAfterInitialization(bean, name);
            }

            if (singleton) {
                creation.warnIfEarlyReferenceReplaced(name, definition, bean);
                Object assembled = bean;
                Object initial = original;
                Class<?> declaredType = definition.getBeanClass();
                container.commitCreation(creation, assembled, () -> {
                    container.bindOwnedSingleton(name, assembled);
                    container.rememberSingletonReplacement(initial, assembled);
                    container.typeMappings.put(declaredType, assembled);
                    return assembled;
                }, standIn ? null : assembled);
            }

            logger.fine("Successfully created bean: " + name);
            return bean;
        } catch (ContainerClosedDuringCreation e) {
            logger.info(() -> "Abandoning creation of bean " + beanSubject(name, definition)
                    + ": a container was closing or closed before publication.");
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
                logger.severe("Failed to create bean " + beanSubject(name, definition)
                        + " because a dependency failed; see the earlier error");
            } else {
                ErrorCode code = e.getErrorCode() == null ? ErrorCode.BEAN_CREATION_FAILED : e.getErrorCode();
                String occurrence = callbackFailure == null
                        ? "Failed to create bean: " + beanSubject(name, definition) : callbackFailure;
                new Diagnostic(code, occurrence).log(logger, Level.SEVERE, e);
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
            // injected recorder below now fires exactly once per distinct poisoned bean
            // name rather than once per encounter.
            synchronized (container.singletonLock) {
                if (!container.closing && container.closeGeneration == creation.generation) {
                    container.unresolvableBeans.put(name, e);
                }
            }
            boolean failedInitializer = isFailedStaticInitializer(e);
            if (!failedInitializer) {
                SkippedBeanDiagnostics.warn(container.diagnosticOwnerLabel(), definition.getBeanClass(), e, logger);
            }
            skippedClassRecorder.record(container.diagnosticOwnerLabel(), definition.getBeanClass().getName(), e);
            ErrorCode code = failedInitializer ? ErrorCode.BEAN_CREATION_FAILED : ErrorCode.MODULE_CLASSES_SKIPPED;
            String reason = failedInitializer ? "its class's static initializer failed."
                    : "its class references a symbol absent from the classpath.";
            Diagnostic.fromCause(code, "Skipping bean " + beanSubject(name, definition) + ": " + reason, e)
                    .log(logger, Level.WARNING, e);
            throw e;
        } catch (Exception e) {
            Diagnostic diagnostic = Diagnostic.fromCause(ErrorCode.BEAN_CREATION_FAILED,
                    "Failed to create bean: " + beanSubject(name, definition), e);
            diagnostic.log(logger, Level.SEVERE, e);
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
        synchronized (container.singletonLock) {
            if (container.closeGeneration != generation || !container.warnedUnproxiedExtensionBeans.add(name)) {
                return;
            }
        }
        logger.warning(() -> "Bean '" + name + "' (" + type.getName() + ", " + annotationSite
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
        return container.aopProxyResolver == null ? declaredType : container.aopProxyResolver.resolve(declaredType);
    }

    private static Object suppliedInstance(Class<?> declaredType, List<BeanInstantiationExtension> extensions) {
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

    static String beanSubject(String name, BeanDefinition definition) {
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
            args[i] = container.getBean(paramTypes[i]);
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
    private static Constructor<?> findMatchingConstructor(Class<?> beanClass, Object[] args) throws NoSuchMethodException {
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

    private static Constructor<?> firstMatchingConstructor(Constructor<?>[] constructors, Object[] args) {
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
    private static boolean isAssignable(Class<?> paramType, Object value) {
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
    private static boolean isPrimitiveWrapperOf(Class<?> primitive, Class<?> wrapper) {
        if (primitive == int.class) {
            return wrapper == Integer.class;
        } else if (primitive == long.class) {
            return wrapper == Long.class;
        } else if (primitive == double.class) {
            return wrapper == Double.class;
        } else if (primitive == float.class) {
            return wrapper == Float.class;
        } else if (primitive == boolean.class) {
            return wrapper == Boolean.class;
        } else if (primitive == byte.class) {
            return wrapper == Byte.class;
        } else if (primitive == short.class) {
            return wrapper == Short.class;
        } else if (primitive == char.class) {
            return wrapper == Character.class;
        }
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
                    logger.fine("Invoked @PostConstruct method: " + method.getName());
                } catch (Exception e) {
                    if (e.getCause() instanceof ContainerClosedDuringCreation refusal) {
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
     * @param logger the container logger
     */
    static void invokePreDestroyMethods(Object bean, Logger logger) {
        // Same hierarchy walk and de-dup as invokePostConstructMethods; see the comment there.
        for (Method method : ReflectionUtil.getAllMethods(bean.getClass())) {
            if (method.isAnnotationPresent(PreDestroy.class)) {
                try {
                    method.setAccessible(true);
                    method.invoke(bean);
                    logger.fine("Invoked @PreDestroy method: " + method.getName());
                } catch (Throwable e) { // NOPMD - must catch Error (e.g. NoClassDefFoundError when dependency plugins unload first)
                    logger.log(Level.WARNING, "Failed to invoke @PreDestroy method: " + method.getName(), e);
                }
            }
        }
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
