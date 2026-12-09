package com.ultikits.ultitools.context;

import com.ultikits.ultitools.annotations.PostConstruct;
import com.ultikits.ultitools.annotations.PreDestroy;
import com.ultikits.ultitools.exceptions.ContainerException;
import com.ultikits.ultitools.exceptions.ErrorCode;
import java.lang.reflect.Constructor;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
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
    void callbackCanWaitForIndependentLookup(CallbackPath path) throws Exception {
        var container = new SimpleContainer();
        container.registerBeanDefinition("mainThreadBean", new BeanDefinition(MainThreadBean.class));
        var entered = new CountDownLatch(1);
        var lookupFinished = new CountDownLatch(1);
        var bean = new CallbackBean(waitForLookup(entered, lookupFinished));
        var background = new FutureTask<>(() -> path.create(container, bean));
        var mainThread = new FutureTask<>(() -> {
            var resolved = container.getBean("mainThreadBean");
            lookupFinished.countDown();
            return resolved;
        });

        Thread.ofVirtual().start(background);
        try {
            assertTrue(entered.await(TIMEOUT_SECONDS, TimeUnit.SECONDS));
            Thread.ofVirtual().start(mainThread);
            assertInstanceOf(MainThreadBean.class, mainThread.get(TIMEOUT_SECONDS, TimeUnit.SECONDS));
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

    @Test
    void crossThreadCreationCycleFailsAndReleasesBothNames() {
        var container = new SimpleContainer();
        var bothCreating = new CountDownLatch(2);
        Runnable awaitBoth = waitForLookup(bothCreating, bothCreating);
        container.registerSupplier("left", () -> {
            awaitBoth.run();
            return container.getBean("right");
        });
        container.registerSupplier("right", () -> {
            awaitBoth.run();
            return container.getBean("left");
        });
        var left = new FutureTask<>(() -> container.getBean("left"));
        var right = new FutureTask<>(() -> container.getBean("right"));
        Thread.ofVirtual().start(left);
        Thread.ofVirtual().start(right);

        for (var lookup : List.of(left, right)) {
            var failure = assertThrows(ExecutionException.class, () -> lookup.get(TIMEOUT_SECONDS, TimeUnit.SECONDS));
            var circular = assertInstanceOf(ContainerException.class, failure.getCause());
            assertEquals(ErrorCode.CIRCULAR_DEPENDENCY, circular.getErrorCode());
        }
        Object recovered = new Object();
        container.registerSingleton("left", recovered);
        assertSame(recovered, container.getBean("right"));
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
            awaitPendingCreation(Thread.ofVirtual().start(waitingLookup));
        } finally {
            release.countDown();
        }

        var failure = assertThrows(ExecutionException.class, () -> creator.get(TIMEOUT_SECONDS, TimeUnit.SECONDS));
        assertSame(rejected, failure.getCause());
        assertSame(recovered, waitingLookup.get(TIMEOUT_SECONDS, TimeUnit.SECONDS));
        assertSame(recovered, container.getBean(beanName));
        assertEquals(2, attempts.get());
    }

    @Test
    void waitingLookupReportsCloseWhileCreatorIsBlocked() throws Exception {
        var container = new SimpleContainer();
        String beanName = "shared";
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var pauseCreator = waitForLookup(entered, release);
        container.registerSupplier(beanName, () -> {
            pauseCreator.run();
            return new Object();
        });
        var creator = new FutureTask<>(() -> container.getBean(beanName));
        var waitingLookup = new FutureTask<>(() -> container.getBean(beanName));
        var close = new FutureTask<>(container::close, null);

        Thread.ofVirtual().start(creator);
        try {
            assertTrue(entered.await(TIMEOUT_SECONDS, TimeUnit.SECONDS));
            awaitPendingCreation(Thread.ofVirtual().start(waitingLookup));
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
        var registration = new FutureTask<>(() -> container.registerSingleton("chosen", chosen), null);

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

    private static void awaitPendingCreation(Thread waiter) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(TIMEOUT_SECONDS);
        while (waiter.isAlive() && System.nanoTime() < deadline) {
            if (waiter.getState() == Thread.State.WAITING
                    && Arrays.stream(waiter.getStackTrace()).anyMatch(frame ->
                            SimpleContainer.class.getName().equals(frame.getClassName())
                                    && "awaitCreation".equals(frame.getMethodName()))) {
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
        EXPLICIT_SINGLETON, LAZY_DEFINITION, TYPE_SUPPLIER;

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
