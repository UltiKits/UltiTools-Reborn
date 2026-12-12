package com.ultikits.ultitools.context;

import com.ultikits.ultitools.annotations.Autowired;
import com.ultikits.ultitools.annotations.ExceptionCatch;
import com.ultikits.ultitools.annotations.PostConstruct;
import com.ultikits.ultitools.annotations.PreDestroy;
import com.ultikits.ultitools.aop.AopAdvisor;
import com.ultikits.ultitools.aop.AopProxyResolver;
import com.ultikits.ultitools.aop.MethodInvocation;
import com.ultikits.ultitools.exceptions.ContainerException;
import com.ultikits.ultitools.exceptions.ErrorCode;
import java.lang.reflect.Constructor;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.logging.SimpleFormatter;
import java.util.logging.StreamHandler;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

class SimpleContainerCreationTest {
    private static final long TIMEOUT_SECONDS = 5;

    static class Left {
        @Autowired Right right;
        boolean ready;

        @PostConstruct
        void initialize() {
            if (right.attempts.incrementAndGet() == 1) {
                throw new IllegalStateException("First attempt failed");
            }
            ready = true;
        }
    }

    static class Right {
        @Autowired Left left;
        @Autowired AtomicInteger attempts;
        boolean destroyed;

        @PreDestroy
        void destroy() {
            destroyed = true;
        }
    }

    @Test
    void retryRebuildsCycle() {
        var container = new SimpleContainer();
        try {
            BeanRegistry registry = container;
            var attempts = new AtomicInteger();
            registry.registerSingleton("attempts", attempts);
            List<Right> processed = new ArrayList<>();
            container.addBeanPostProcessor(new BeanPostProcessor() {
                @Override
                public Object postProcessAfterInitialization(Object bean, String name) {
                    if (bean instanceof Right right) {
                        processed.add(right);
                    } else if (bean instanceof Left left) {
                        assertNull(container.getSingleton("right", false));
                        assertSame(left.right, registry.getBean(Right.class));
                    }
                    return bean;
                }
            });
            registry.registerBean(Left.class);
            registry.registerBean(Right.class);
            assertThrows(ContainerException.class, () -> registry.getBean(Left.class));

            Left left = registry.getBean(Left.class);
            assertSame(left, left.right.left);
            assertEquals(2, processed.size());
            assertTrue(processed.getFirst().destroyed);
            assertSame(processed.getLast(), left.right);
            assertFalse(left.right.destroyed);
            assertTrue(left.ready);
            assertSame(left.right, registry.getBean(Right.class));
            assertSame(attempts, left.right.attempts);
            assertEquals(2, attempts.get());
        } finally {
            container.close();
        }
    }

    @Test
    void warnsOnceOnlyForExtensionInstanceMissingItsAopProxy() throws Exception {
        var container = new SimpleContainer();
        var resolver = new AopProxyResolver();
        resolver.addAdvisor(AopAdvisor.forAnnotation(ExceptionCatch.class, MethodInvocation::proceed, 200));
        container.setAopProxyResolver(resolver);
        var unproxied = new AdvisedBean();
        var anotherUnproxied = new AdvisedBean();
        var proxied = resolver.resolve(AdvisedBean.class).getDeclaredConstructor().newInstance();
        var plain = new MainThreadBean();
        var candidates = List.of(unproxied, anotherUnproxied, proxied, plain).iterator();
        container.setBeanInstantiationExtensions(List.of(new BeanInstantiationExtension() {
            @Override
            public Object existingInstance(Class<?> declaredType) {
                return candidates.next();
            }
        }));
        var prototype = new BeanDefinition(AdvisedBean.class);
        prototype.setScope(SimpleContainer.BeanScope.PROTOTYPE);
        container.registerBeanDefinition("unproxied", prototype);
        container.registerBeanDefinition("proxied", new BeanDefinition(AdvisedBean.class));
        container.registerBeanDefinition("plain", new BeanDefinition(MainThreadBean.class));

        var records = new ArrayList<LogRecord>();
        Logger logger = Logger.getLogger(SimpleContainer.class.getName());
        Handler handler = captureLogs(Thread.currentThread(), records);
        logger.addHandler(handler);
        try {
            assertSame(unproxied, container.getBean("unproxied"));
            assertSame(anotherUnproxied, container.getBean("unproxied"));
            assertSame(proxied, container.getBean("proxied"));
            assertSame(plain, container.getBean("plain"));
            assertEquals(1, records.size());
            assertEquals(Level.WARNING, records.getFirst().getLevel());
            String message = records.getFirst().getMessage();
            assertTrue(message.contains("unproxied"));
            assertTrue(message.contains("AOP advice will not run"));
            assertTrue(message.contains("If the container has a matching AOP advisor"));
            assertTrue(message.contains("return null from existingInstance"));
        } finally {
            logger.removeHandler(handler);
            container.close();
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void closeRefusesPostConstructLookupWithoutLoggingCreationFailure(boolean separateContainer) throws Exception {
        var container = new SimpleContainer();
        var dependencyContainer = separateContainer ? new SimpleContainer() : container;
        var callbackEntered = new CountDownLatch(1);
        var closeEntered = new CountDownLatch(1);
        var releaseClose = new CountDownLatch(1);
        dependencyContainer.registerSingleton("closeBarrier", new Object() {
            @PreDestroy
            void destroy() {
                waitForLookup(closeEntered, releaseClose).run();
            }
        });
        var bean = new CallbackBean(() -> {
            waitForLookup(callbackEntered, closeEntered).run();
            dependencyContainer.getBean("dependency");
        });
        container.setBeanInstantiationExtensions(List.of(new BeanInstantiationExtension() {
            @Override
            public Object existingInstance(Class<?> declaredType) {
                return declaredType == CallbackBean.class ? bean : null;
            }
        }));
        container.registerBeanDefinition("callback", new BeanDefinition(CallbackBean.class));
        dependencyContainer.registerBeanDefinition("dependency", new BeanDefinition(MainThreadBean.class));
        var creation = new FutureTask<>(() -> container.getBean("callback"));
        Thread creator = Thread.ofVirtual().unstarted(creation);
        var close = new FutureTask<>(dependencyContainer::close, null);
        var records = new CopyOnWriteArrayList<LogRecord>();
        Logger logger = Logger.getLogger(SimpleContainer.class.getName());
        Handler handler = captureLogs(creator, records);
        logger.addHandler(handler);
        try {
            creator.start();
            assertTrue(callbackEntered.await(TIMEOUT_SECONDS, TimeUnit.SECONDS));
            Thread.ofVirtual().start(close);

            var failure = assertThrows(ExecutionException.class, () -> creation.get(TIMEOUT_SECONDS, TimeUnit.SECONDS));
            assertInstanceOf(ContainerException.class, failure.getCause());
            assertEquals(1, records.size());
            assertEquals(Level.INFO, records.getFirst().getLevel(), records.getFirst()::getMessage);
            assertTrue(records.getFirst().getMessage().contains("a container was closing or closed before publication"),
                    records.getFirst()::getMessage);
        } finally {
            releaseClose.countDown();
            logger.removeHandler(handler);
            close.run();
            close.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
            if (separateContainer) {
                container.close();
            }
        }
    }

    @Test
    void closeWinsDefinitionPublicationWithoutLoggingCreationFailure() throws Exception {
        var container = new SimpleContainer();
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var bean = new CallbackBean(waitForLookup(entered, release));
        container.setBeanInstantiationExtensions(List.of(new BeanInstantiationExtension() {
            @Override
            public Object existingInstance(Class<?> declaredType) {
                return bean;
            }
        }));
        container.registerBeanDefinition("closedBeforePublish", new BeanDefinition(CallbackBean.class));
        var creation = new FutureTask<>(() -> container.getBean("closedBeforePublish"));
        Thread creator = Thread.ofVirtual().unstarted(creation);
        var records = new CopyOnWriteArrayList<LogRecord>();
        Logger logger = Logger.getLogger(SimpleContainer.class.getName());
        Handler handler = captureLogs(creator, records);
        logger.addHandler(handler);
        try {
            creator.start();
            assertTrue(entered.await(TIMEOUT_SECONDS, TimeUnit.SECONDS));
            container.close();
            release.countDown();
            var failure = assertThrows(ExecutionException.class, () -> creation.get(TIMEOUT_SECONDS, TimeUnit.SECONDS));
            assertInstanceOf(ContainerException.class, failure.getCause());
            assertEquals(1, bean.destroys.get());
            assertEquals(1, records.size());
            assertEquals(Level.INFO, records.getFirst().getLevel());
            assertFalse(new SimpleFormatter().format(records.getFirst())
                    .contains(ErrorCode.BEAN_CREATION_FAILED.getFormattedCode()));
        } finally {
            release.countDown();
            logger.removeHandler(handler);
        }
    }

    private static Handler captureLogs(Thread thread, List<LogRecord> records) {
        long threadId = thread.threadId();
        return new StreamHandler() {
            @Override
            public void publish(LogRecord record) {
                if (Long.compare(record.getLongThreadID(), threadId) == 0
                        && record.getLevel().intValue() >= Level.INFO.intValue()) {
                    records.add(record);
                }
            }
        };
    }

    @Test
    void skippedDefinitionLogsSpecificCauseCodeOnTheHeadline() {
        var container = new SimpleContainer();
        var cause = ContainerException.beanNotFound(MainThreadBean.class);
        var failure = new ExceptionInInitializerError(cause);
        container.setBeanInstantiationExtensions(List.of(new BeanInstantiationExtension() {
            @Override
            public Object existingInstance(Class<?> declaredType) {
                throw failure;
            }
        }));
        container.registerBeanDefinition("initializerFailure", new BeanDefinition(MainThreadBean.class));
        var records = new ArrayList<LogRecord>();
        Logger logger = Logger.getLogger(SimpleContainer.class.getName());
        Handler handler = captureLogs(Thread.currentThread(), records);
        logger.addHandler(handler);
        try {
            assertSame(failure, assertThrows(ExceptionInInitializerError.class,
                    () -> container.getBean("initializerFailure")));
            assertEquals(1, records.size());
            String formatted = new SimpleFormatter().format(records.getFirst());
            assertTrue(formatted.lines().anyMatch(line -> line.contains(ErrorCode.BEAN_NOT_FOUND.getFormattedCode())
                    && line.contains("Skipping bean 'initializerFailure'")), formatted);
        } finally {
            logger.removeHandler(handler);
            container.close();
        }
    }

    @Test
    void prototypeExtensionBorrowsAncestorSingletonWithoutOwningIt() {
        var root = new SimpleContainer();
        var child = new SimpleContainer(root);
        var bean = new CallbackBean(() -> { });
        root.registerSingleton("rootBean", bean);
        registerPrototype(child, () -> bean);
        try {
            assertSame(bean, child.getBean("prototype"));
            assertSame(bean, child.getBean("prototype"));
            assertEquals(1, bean.inits.get());
        } finally {
            child.close();
            assertEquals(0, bean.destroys.get());
            root.close();
        }
        assertEquals(1, bean.destroys.get());
    }

    @Test
    void firstInterfaceLookupOfPublishedBeanDoesNotWaitForCreationLock() throws Exception {
        var container = new SimpleContainer();
        Runnable published = () -> { };
        container.registerSingleton("published", published);
        var entered = new CountDownLatch(1);
        var lookupFinished = new CountDownLatch(1);
        var bean = new CallbackBean(waitForLookup(entered, lookupFinished));
        var creation = new FutureTask<>(() -> container.registerSingleton("inFlight", bean), null);
        var lookup = new FutureTask<>(() -> container.getBean(Runnable.class));
        Thread.ofVirtual().start(creation);
        try {
            assertTrue(entered.await(TIMEOUT_SECONDS, TimeUnit.SECONDS));
            Thread.ofVirtual().start(lookup);
            assertSame(published, lookup.get(TIMEOUT_SECONDS, TimeUnit.SECONDS));
            assertFalse(creation.isDone());
        } finally {
            lookupFinished.countDown();
        }
        creation.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
    }

    public static class AdvisedBean {
        @ExceptionCatch
        public String advised() {
            return "advised";
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void namedSupplierAliasesAncestorWithoutTakingOwnership(boolean typed) {
        var root = new SimpleContainer();
        var child = new SimpleContainer(root);
        var bean = new CallbackBean(() -> { });
        root.registerSingleton("rootBean", bean);
        if (typed) {
            child.registerSupplier("alias", () -> bean, CallbackBean.class);
        } else {
            child.registerSupplier("alias", () -> bean);
        }

        try {
            assertSame(bean, child.getBean("alias"));
            child.close();
            assertEquals(0, bean.destroys.get());
            assertSame(bean, root.getBean("rootBean"));
        } finally {
            root.close();
        }
        assertEquals(1, bean.destroys.get());
    }

    @Test
    void extensionCannotSupplySamePrototypeTwice() {
        var container = new SimpleContainer();
        var bean = new CallbackBean(() -> { });
        registerPrototype(container, () -> bean);

        assertSame(bean, container.getBean("prototype"));
        var failure = assertThrows(ContainerException.class, () -> container.getBean("prototype"));
        assertEquals(ErrorCode.BEAN_CREATION_FAILED, failure.getErrorCode());
        assertTrue(failure.getMessage().contains("prototype"));
        assertTrue(failure.getMessage().contains("fresh instance"));
        assertEquals(1, bean.inits.get());
    }

    @Test
    void distinctPrototypesCanAssembleInParallel() throws Exception {
        var container = new SimpleContainer();
        var blocked = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var calls = new AtomicInteger();
        registerPrototype(container, () -> new CallbackBean(calls.getAndIncrement() == 0
                ? waitForLookup(blocked, release) : () -> { }));

        var first = new FutureTask<>(() -> container.getBean("prototype"));
        var second = new FutureTask<>(() -> container.getBean("prototype"));
        Thread.ofVirtual().start(first);
        try {
            assertTrue(blocked.await(TIMEOUT_SECONDS, TimeUnit.SECONDS));
            Thread.ofVirtual().start(second);
            var secondBean = assertInstanceOf(CallbackBean.class, second.get(TIMEOUT_SECONDS, TimeUnit.SECONDS));
            assertEquals(1, secondBean.inits.get());
            release.countDown();
            assertNotSame(first.get(TIMEOUT_SECONDS, TimeUnit.SECONDS), secondBean);
        } finally {
            release.countDown();
        }
    }

    @Test
    void extensionListIsSafelyPublished() throws NoSuchFieldException {
        assertTrue(Modifier.isVolatile(SimpleContainer.class.getDeclaredField("beanInstantiationExtensions").getModifiers()));
    }

    @Test
    void extensionCallbacksRunOnTheThreadCreatingTheBean() throws Exception {
        var container = new SimpleContainer();
        var callers = new ArrayList<Thread>();
        container.setBeanInstantiationExtensions(List.of(new BeanInstantiationExtension() {
            @Override
            public Object existingInstance(Class<?> declaredType) {
                callers.add(Thread.currentThread());
                return null;
            }

            @Override
            public List<Constructor<?>> constructorCandidates(Class<?> declaredType, Class<?> instantiatedType,
                    List<Constructor<?>> candidates) {
                callers.add(Thread.currentThread());
                return candidates;
            }
        }));
        container.registerBeanDefinition("lazy", new BeanDefinition(MainThreadBean.class));
        var lookup = new FutureTask<>(() -> container.getBean("lazy"));
        Thread creator = Thread.ofVirtual().start(lookup);

        assertInstanceOf(MainThreadBean.class, lookup.get(TIMEOUT_SECONDS, TimeUnit.SECONDS));
        assertEquals(List.of(creator, creator), callers);
    }

    @ParameterizedTest
    @EnumSource(CallbackPath.class)
    void callbackCanWaitForPublishedBeanLookup(CallbackPath path) throws Exception {
        var container = new SimpleContainer();
        var published = new MainThreadBean();
        container.registerSingleton("mainThreadBean", published);
        var entered = new CountDownLatch(1);
        var lookupFinished = new CountDownLatch(1);
        var bean = new CallbackBean(waitForLookup(entered, lookupFinished));
        var background = new FutureTask<>(() -> path.create(container, bean));
        var mainThread = new FutureTask<>(() -> {
            assertSame(published, container.getBean("mainThreadBean"));
            assertSame(published, container.getBean(MainThreadBean.class));
            container.registerSingleton("alias", published);
            var resolved = container.getBean("alias");
            lookupFinished.countDown();
            return resolved;
        });

        Thread.ofVirtual().start(background);
        try {
            assertTrue(entered.await(TIMEOUT_SECONDS, TimeUnit.SECONDS));
            Thread.ofVirtual().start(mainThread);
            assertSame(published, mainThread.get(TIMEOUT_SECONDS, TimeUnit.SECONDS));
            assertInstanceOf(CallbackBean.class, background.get(TIMEOUT_SECONDS, TimeUnit.SECONDS));
        } finally {
            lookupFinished.countDown();
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void lookupDoesNotExposeAnotherThreadsEarlyReference(boolean typed) throws Exception {
        var container = new SimpleContainer();
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var definition = new BeanDefinition(CallbackBean.class);
        definition.setConstructorArgValues(new Object[] { waitForLookup(entered, release) });
        container.registerBeanDefinition("lazy", definition);
        var creator = new FutureTask<>(() -> container.getBean("lazy"));
        var readerStarted = new CountDownLatch(1);
        var reader = new FutureTask<>(() -> {
            readerStarted.countDown();
            return typed ? container.getBean(CallbackBean.class) : container.getBean("lazy");
        });

        Thread.ofVirtual().start(creator);
        try {
            assertTrue(entered.await(TIMEOUT_SECONDS, TimeUnit.SECONDS));
            Thread.ofVirtual().start(reader);
            assertTrue(readerStarted.await(TIMEOUT_SECONDS, TimeUnit.SECONDS));
            assertThrows(TimeoutException.class, () -> reader.get(250, TimeUnit.MILLISECONDS));
        } finally {
            release.countDown();
        }
        var bean = assertInstanceOf(CallbackBean.class, creator.get(TIMEOUT_SECONDS, TimeUnit.SECONDS));
        assertSame(bean, reader.get(TIMEOUT_SECONDS, TimeUnit.SECONDS));
        assertEquals(1, bean.inits.get());
    }

    @ParameterizedTest
    @EnumSource(FieldCyclePath.class)
    void concurrentFieldCycleLookupsShareInitializedSingletons(FieldCyclePath path) throws Exception {
        var container = new SimpleContainer();
        var leftWitness = new CycleWitness();
        var rightWitness = new CycleWitness();
        var nestedWitness = new CycleWitness();
        boolean nested = path == FieldCyclePath.NESTED_EARLY_REFERENCE;
        registerCycleBean(container, "leftCycle", LeftCycleBean.class, leftWitness, true);
        registerCycleBean(container, "rightCycle", nested ? NestedRightCycleBean.class : RightCycleBean.class,
                rightWitness, false);
        if (nested) {
            nestedWitness.proceed.countDown();
            registerCycleBean(container, "earlyReference", EarlyReferenceBean.class, nestedWitness, true);
        }

        var leftLookup = new FutureTask<>(() -> container.getBean("leftCycle", LeftCycleBean.class));
        var rightLookup = new FutureTask<>(() -> {
            if (path == FieldCyclePath.PRE_INSTANTIATION) {
                container.preInstantiateSingletons();
            }
            return container.getBean(RightCycleBean.class);
        });
        Thread leftThread = Thread.ofVirtual().unstarted(leftLookup);
        Thread rightThread = Thread.ofVirtual().unstarted(rightLookup);
        var severeCount = new AtomicInteger();
        Logger logger = Logger.getLogger(SimpleContainer.class.getName());
        Handler capture = captureCreationErrors(leftThread, rightThread, severeCount);
        logger.addHandler(capture);
        try {
            leftThread.start();
            assertTrue(leftWitness.constructed.await(TIMEOUT_SECONDS, TimeUnit.SECONDS));
            rightThread.start();
            awaitSuspendedLookup(rightThread);
            rightWitness.proceed.countDown();
            leftWitness.proceed.countDown();

            var left = assertInstanceOf(LeftCycleBean.class, leftLookup.get(TIMEOUT_SECONDS, TimeUnit.SECONDS));
            var right = assertInstanceOf(RightCycleBean.class, rightLookup.get(TIMEOUT_SECONDS, TimeUnit.SECONDS));
            assertSame(left, right.left);
            assertSame(right, left.right);
            assertSame(left, container.getBean(LeftCycleBean.class));
            assertSame(right, container.getBean("rightCycle"));
            assertTrue(left.initialized);
            assertTrue(right.initialized);
            leftWitness.assertInitializedOnce();
            rightWitness.assertInitializedOnce();
            if (nested) {
                var earlyReference = container.getBean(EarlyReferenceBean.class);
                assertSame(assertInstanceOf(NestedRightCycleBean.class, right).earlyReference, earlyReference);
                assertSame(right, earlyReference.right);
                assertTrue(earlyReference.initialized);
                nestedWitness.assertInitializedOnce();
            }
            assertEquals(0, severeCount.get());
        } finally {
            leftWitness.proceed.countDown();
            rightWitness.proceed.countDown();
            container.close();
            logger.removeHandler(capture);
        }
        assertEquals(1, leftWitness.destroys.get());
        assertEquals(1, rightWitness.destroys.get());
        assertEquals(nested ? 1 : 0, nestedWitness.destroys.get());
    }

    @Test
    void nestedEarlyReferenceIsInitializedBeforeInjectingItIntoLaterConstructor() {
        var container = new SimpleContainer();
        var witness = new CycleWitness();
        witness.proceed.countDown();
        registerCycleBean(container, "leftCycle", LeftCycleBean.class, witness, true);
        registerCycleBean(container, "rightCycle", ConstructorConsumerRight.class, witness, true);
        registerCycleBean(container, "earlyReference", EarlyReferenceBean.class, witness, true);
        container.registerBean(ConstructorConsumer.class);

        var right = container.getBean("rightCycle", ConstructorConsumerRight.class);
        assertSame(right, right.earlyReference.right);
        assertSame(right.earlyReference, right.consumer.earlyReference);
        assertTrue(right.consumer.initializedAtConstruction);
    }

    @Test
    void namedSupplierCycleFailsAndReleasesBothNames() {
        var container = new SimpleContainer();
        container.registerSupplier("left", () -> container.getBean("right"));
        container.registerSupplier("right", () -> container.getBean("left"));
        assertCircularDependency(() -> container.getBean("left"));
        assertCircularDependency(() -> container.getBean("right"));
        Object recovered = new Object();
        container.registerSingleton("left", recovered);
        assertSame(recovered, container.getBean("right"));
    }

    @Test
    void constructorCycleWithoutAnEarlyReferenceStillFails() {
        var container = new SimpleContainer();
        container.registerBean(ConstructorLeft.class);
        container.registerBean(ConstructorRight.class);
        assertCircularDependency(() -> container.getBean(ConstructorLeft.class));
        assertCircularDependency(() -> container.getBean(ConstructorRight.class));
    }

    @Test
    void typeAndNamedSupplierCycleWithoutAnEarlyReferenceStillFails() {
        var container = new SimpleContainer();
        container.registerTypeSupplier(MainThreadBean.class,
                () -> container.getBean("byName", MainThreadBean.class));
        container.registerSupplier("byName", () -> container.getBean(MainThreadBean.class));
        assertCircularDependency(() -> container.getBean(MainThreadBean.class));
        assertCircularDependency(() -> container.getBean("byName"));
    }

    @Test
    void waitingLookupRetriesWhenCreatorThrows() throws Exception {
        var container = new SimpleContainer();
        String beanName = "shared";
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var attempts = new AtomicInteger();
        var rejected = new IllegalStateException("first creation failed");
        Object recovered = new Object();
        var pauseCreator = waitForLookup(entered, release);
        container.registerSupplier(beanName, () -> {
            if (attempts.incrementAndGet() == 1) {
                pauseCreator.run();
                throw rejected;
            }
            return recovered;
        });
        var creator = new FutureTask<>(() -> container.getBean(beanName));
        var waitingLookup = new FutureTask<>(() -> container.getBean(beanName));

        Thread.ofVirtual().start(creator);
        try {
            assertTrue(entered.await(TIMEOUT_SECONDS, TimeUnit.SECONDS));
            awaitSuspendedLookup(Thread.ofVirtual().start(waitingLookup));
        } finally {
            release.countDown();
        }

        var failure = assertThrows(ExecutionException.class, () -> creator.get(TIMEOUT_SECONDS, TimeUnit.SECONDS));
        assertSame(rejected, failure.getCause());
        assertSame(recovered, waitingLookup.get(TIMEOUT_SECONDS, TimeUnit.SECONDS));
        assertSame(recovered, container.getBean(beanName));
        assertEquals(2, attempts.get());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void waitingLookupReportsCloseWhileCreatorIsBlocked(boolean sameName) throws Exception {
        var container = new SimpleContainer();
        String beanName = "shared";
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var pauseCreator = waitForLookup(entered, release);
        container.registerSupplier(beanName, () -> {
            pauseCreator.run();
            return new Object();
        });
        String waitingName = sameName ? beanName : "other";
        if (!sameName) {
            container.registerSupplier(waitingName, Object::new);
        }
        var creator = new FutureTask<>(() -> container.getBean(beanName));
        var waitingLookup = new FutureTask<>(() -> container.getBean(waitingName));
        var close = new FutureTask<>(container::close, null);

        Thread.ofVirtual().start(creator);
        try {
            assertTrue(entered.await(TIMEOUT_SECONDS, TimeUnit.SECONDS));
            awaitSuspendedLookup(Thread.ofVirtual().start(waitingLookup));
            Thread.ofVirtual().start(close);
            close.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);

            var failure = assertThrows(ExecutionException.class,
                    () -> waitingLookup.get(TIMEOUT_SECONDS, TimeUnit.SECONDS));
            var refusal = assertInstanceOf(ContainerException.class, failure.getCause());
            assertTrue(refusal.getMessage().contains("container is closing or closed"), refusal::getMessage);
            assertFalse(creator.isDone());
        } finally {
            release.countDown();
        }

        var failure = assertThrows(ExecutionException.class, () -> creator.get(TIMEOUT_SECONDS, TimeUnit.SECONDS));
        assertInstanceOf(ContainerException.class, failure.getCause());
    }

    @Test
    void pendingTypeSupplierDoesNotOverwriteNewerSingletonBinding() throws Exception {
        var container = new SimpleContainer();
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        container.registerTypeSupplier(MainThreadBean.class, () -> {
            waitForLookup(entered, release).run();
            return new MainThreadBean();
        });
        var lookup = new FutureTask<>(() -> container.getBean(MainThreadBean.class));
        var chosen = new MainThreadBean();
        var registration = new FutureTask<>(() -> container.registerType(MainThreadBean.class, chosen), null);

        Thread.ofVirtual().start(lookup);
        try {
            assertTrue(entered.await(TIMEOUT_SECONDS, TimeUnit.SECONDS));
            Thread.ofVirtual().start(registration);
            registration.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } finally {
            release.countDown();
        }
        assertSame(chosen, lookup.get(TIMEOUT_SECONDS, TimeUnit.SECONDS));
        assertSame(chosen, container.getBean(MainThreadBean.class));
    }

    @Test
    void closeDoesNotWaitForOrPublishAnInFlightRegistration() throws Exception {
        var container = new SimpleContainer();
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var bean = new CallbackBean(waitForLookup(entered, release));
        var registration = new FutureTask<>(() -> container.registerSingleton("inFlight", bean), null);
        var close = new FutureTask<>(container::close, null);

        Thread.ofVirtual().start(registration);
        try {
            assertTrue(entered.await(TIMEOUT_SECONDS, TimeUnit.SECONDS));
            assertFalse(container.containsBean("inFlight"));
            assertNull(container.getBean(CallbackBean.class));
            Thread.ofVirtual().start(close);
            close.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } finally {
            release.countDown();
        }

        var failure = assertThrows(ExecutionException.class, () -> registration.get(TIMEOUT_SECONDS, TimeUnit.SECONDS));
        assertInstanceOf(ContainerException.class, failure.getCause());
        assertNull(container.getBean("inFlight"));
        assertNull(container.getBean(CallbackBean.class));
        assertEquals(1, bean.destroys.get());
    }

    private static void registerCycleBean(SimpleContainer container, String name, Class<?> type,
            CycleWitness witness, boolean lazy) {
        var definition = new BeanDefinition(type);
        definition.setConstructorArgValues(new Object[] { witness });
        definition.setLazyInit(lazy);
        container.registerBeanDefinition(name, definition);
    }

    private static Handler captureCreationErrors(Thread left, Thread right, AtomicInteger severeCount) {
        return new Handler() {
            @Override
            public void publish(LogRecord record) {
                long origin = record.getLongThreadID();
                if (record.getLevel().intValue() >= Level.SEVERE.intValue()
                        && (origin == left.threadId() || origin == right.threadId())) {
                    severeCount.incrementAndGet();
                }
            }

            @Override
            public void flush() {
                // The handler counts records immediately and has no buffer.
            }

            @Override
            public void close() {
                // The handler does not own a stream or any other resource.
            }
        };
    }

    private static void assertCircularDependency(Supplier<Object> lookup) {
        var request = new FutureTask<>(lookup::get);
        Thread.ofVirtual().start(request);
        var failure = assertThrows(ExecutionException.class, () -> request.get(TIMEOUT_SECONDS, TimeUnit.SECONDS));
        var circular = assertInstanceOf(ContainerException.class, failure.getCause());
        assertEquals(ErrorCode.CIRCULAR_DEPENDENCY, circular.getErrorCode());
    }

    private static void registerPrototype(SimpleContainer container, Supplier<CallbackBean> supplier) {
        var definition = new BeanDefinition(CallbackBean.class);
        definition.setScope(SimpleContainer.BeanScope.PROTOTYPE);
        container.registerBeanDefinition("prototype", definition);
        container.setBeanInstantiationExtensions(List.of(new BeanInstantiationExtension() {
            @Override
            public Object existingInstance(Class<?> declaredType) {
                return supplier.get();
            }
        }));
    }

    private static void awaitSuspendedLookup(Thread waiter) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(TIMEOUT_SECONDS);
        while (waiter.isAlive() && System.nanoTime() < deadline) {
            Thread.State state = waiter.getState();
            if ((state == Thread.State.WAITING || state == Thread.State.TIMED_WAITING)
                    && Arrays.stream(waiter.getStackTrace()).anyMatch(frame ->
                            SimpleContainer.class.getName().equals(frame.getClassName())
                                    && "getBean".equals(frame.getMethodName()))) {
                return;
            }
            Thread.sleep(10);
        }
        fail("Lookup did not wait for pending bean creation");
    }

    private static Runnable waitForLookup(CountDownLatch entered, CountDownLatch release) {
        return () -> {
            entered.countDown();
            try {
                assertTrue(release.await(3 * TIMEOUT_SECONDS, TimeUnit.SECONDS));
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new AssertionError(interrupted);
            }
        };
    }

    private enum CallbackPath {
        EXPLICIT_SINGLETON, LAZY_DEFINITION, NAMED_SUPPLIER, TYPE_SUPPLIER;

        Object create(SimpleContainer container, CallbackBean bean) {
            return switch (this) {
                case EXPLICIT_SINGLETON -> {
                    BeanRegistry registry = container;
                    registry.registerSingleton("async", bean);
                    yield registry.getBean("async");
                }
                case LAZY_DEFINITION -> {
                    var definition = new BeanDefinition(CallbackBean.class);
                    definition.setConstructorArgValues(new Object[] { bean.callback });
                    container.registerBeanDefinition("async", definition);
                    yield container.getBean("async");
                }
                case NAMED_SUPPLIER -> {
                    container.registerSupplier("async", () -> {
                        bean.callback.run();
                        return bean;
                    });
                    yield container.getBean("async");
                }
                case TYPE_SUPPLIER -> {
                    container.registerTypeSupplier(CallbackBean.class, () -> {
                        bean.callback.run();
                        return bean;
                    });
                    yield container.getBean(CallbackBean.class);
                }
            };
        }
    }

    static final class MainThreadBean { }

    private enum FieldCyclePath {
        LOOKUP, PRE_INSTANTIATION, NESTED_EARLY_REFERENCE
    }

    static final class CycleWitness {
        final CountDownLatch constructed = new CountDownLatch(1);
        final CountDownLatch proceed = new CountDownLatch(1);
        final AtomicInteger constructions = new AtomicInteger();
        final AtomicInteger inits = new AtomicInteger();
        final AtomicInteger destroys = new AtomicInteger();

        void assertInitializedOnce() {
            assertEquals(1, constructions.get());
            assertEquals(1, inits.get());
            assertEquals(0, destroys.get());
        }
    }

    abstract static class CycleBean {
        private final CycleWitness witness;
        boolean initialized;

        CycleBean(CycleWitness witness) {
            this.witness = witness;
            witness.constructions.incrementAndGet();
            waitForLookup(witness.constructed, witness.proceed).run();
        }

        @PostConstruct
        void init() {
            witness.inits.incrementAndGet();
            initialized = true;
        }

        @PreDestroy
        void destroy() {
            witness.destroys.incrementAndGet();
        }
    }

    static final class LeftCycleBean extends CycleBean {
        @Autowired RightCycleBean right;

        LeftCycleBean(CycleWitness witness) {
            super(witness);
        }
    }

    static class RightCycleBean extends CycleBean {
        @Autowired LeftCycleBean left;

        RightCycleBean(CycleWitness witness) {
            super(witness);
        }
    }

    static final class NestedRightCycleBean extends RightCycleBean {
        @Autowired EarlyReferenceBean earlyReference;

        NestedRightCycleBean(CycleWitness witness) {
            super(witness);
        }
    }

    static final class EarlyReferenceBean extends CycleBean {
        @Autowired RightCycleBean right;

        EarlyReferenceBean(CycleWitness witness) {
            super(witness);
        }
    }

    static class ConstructorConsumerRightBase extends RightCycleBean {
        @Autowired ConstructorConsumer consumer;

        ConstructorConsumerRightBase(CycleWitness witness) {
            super(witness);
        }
    }

    static final class ConstructorConsumerRight extends ConstructorConsumerRightBase {
        @Autowired EarlyReferenceBean earlyReference;

        ConstructorConsumerRight(CycleWitness witness) {
            super(witness);
        }
    }

    static final class ConstructorConsumer {
        final EarlyReferenceBean earlyReference;
        final boolean initializedAtConstruction;

        ConstructorConsumer(EarlyReferenceBean earlyReference) {
            this.earlyReference = earlyReference;
            this.initializedAtConstruction = earlyReference.initialized;
        }
    }

    static final class ConstructorLeft {
        ConstructorLeft(ConstructorRight right) {
            Objects.requireNonNull(right);
        }
    }

    static final class ConstructorRight {
        ConstructorRight(ConstructorLeft left) {
            Objects.requireNonNull(left);
        }
    }

    static final class CallbackBean {
        final Runnable callback;
        final AtomicInteger inits = new AtomicInteger();
        final AtomicInteger destroys = new AtomicInteger();

        CallbackBean(Runnable callback) {
            this.callback = callback;
        }

        @PostConstruct
        void init() {
            callback.run();
            inits.incrementAndGet();
        }

        @PreDestroy
        void destroy() {
            destroys.incrementAndGet();
        }
    }
}
