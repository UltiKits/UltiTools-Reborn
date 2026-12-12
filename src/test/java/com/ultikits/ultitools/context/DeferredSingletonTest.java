package com.ultikits.ultitools.context;

import com.ultikits.ultitools.annotations.Autowired;
import com.ultikits.ultitools.annotations.PostConstruct;
import com.ultikits.ultitools.annotations.PreDestroy;
import com.ultikits.ultitools.exceptions.ContainerException;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

class DeferredSingletonTest {
    private final SimpleContainer container = new SimpleContainer();
    private final BeanRegistry registry = container;

    @AfterEach
    void close() {
        container.close();
    }

    static class Owner {
        private final Consumer<Owner> callback;
        @Autowired Member member;

        Owner(Consumer<Owner> callback) {
            this.callback = callback;
        }

        @PostConstruct
        void initialize() {
            callback.accept(this);
        }
    }

    interface Service {}

    static class Member implements Service {
        final Owner owner;
        int starts;
        int stops;

        Member(Owner owner) {
            this.owner = owner;
        }

        @PostConstruct
        void start() {
            starts++;
        }

        @PreDestroy
        void stop() {
            stops++;
        }
    }

    private void registerCycle(Consumer<Owner> callback) {
        registry.registerBean(Owner.class, callback);
        registry.registerBean(Member.class);
    }

    @Test
    void aliasSharesCycleLifecycle() {
        var failed = new AtomicReference<Member>();
        registerCycle(owner -> {
            registry.registerSingleton("alias", owner.member);
            if (failed.compareAndSet(null, owner.member)) {
                throw new IllegalStateException("First attempt failed");
            }
        });

        assertThrows(ContainerException.class, () -> registry.getBean(Owner.class));
        assertEquals(1, failed.get().starts);
        assertEquals(1, failed.get().stops);
        assertNull(registry.getBean("alias"));

        Owner retry = registry.getBean(Owner.class);
        assertNotSame(failed.get(), retry.member);
        assertSame(retry, retry.member.owner);
        assertSame(retry.member, registry.getBean("alias"));
        assertEquals(1, retry.member.starts);
        container.close();
        assertEquals(1, failed.get().stops);
        assertEquals(1, retry.member.stops);
    }

    @Test
    void typeBindingRollsBackWithItsMember() {
        var failed = new AtomicReference<Member>();
        registerCycle(owner -> {
            if (failed.compareAndSet(null, owner.member)) {
                registry.registerType(Service.class, owner.member);
                throw new IllegalStateException("First attempt failed");
            }
        });

        assertThrows(ContainerException.class, () -> registry.getBean(Owner.class));
        Owner retry = registry.getBean(Owner.class);
        assertEquals(1, failed.get().stops);
        assertSame(retry.member, registry.getBean(Service.class));
    }

    @Test
    void typeBindingReplacesPreviousOnlyAfterSuccess() {
        Service previous = new Service() {};
        registry.registerType(Service.class, previous);
        var failed = new AtomicReference<Member>();
        registerCycle(owner -> {
            registry.registerType(Service.class, owner.member);
            if (failed.compareAndSet(null, owner.member)) {
                throw new IllegalStateException("First attempt failed");
            }
        });

        assertThrows(ContainerException.class, () -> registry.getBean(Owner.class));
        assertSame(previous, registry.getBean(Service.class));
        Owner retry = registry.getBean(Owner.class);
        assertSame(retry.member, registry.getBean(Service.class));
    }

    @Test
    void typeBindingIsPrivateUntilCommitAndRespectsLaterRegistrations() {
        Service previous = new Service() {};
        Service later = new Service() {};
        registry.registerType(Service.class, previous);
        registerCycle(owner -> {
            registry.registerType(Service.class, owner.member);
            assertSame(owner.member, registry.getBean(Service.class));
            assertSame(previous, CompletableFuture.supplyAsync(() -> registry.getBean(Service.class)).join());
            registry.registerType(Service.class, later);
        });

        registry.getBean(Owner.class);
        assertSame(later, registry.getBean(Service.class));
    }

    interface Role {}

    static class Previous implements Role {}

    static class Child implements Role {
        @Autowired Owner owner;
    }

    static class Dependent {
        @Autowired Child child;
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void nestedRegistrationIsVisibleOnlyToCreator(boolean replace) {
        Previous previous = replace ? new Previous() : null;
        if (replace) {
            registry.registerSingleton("child", previous);
        }
        Child child = new Child();
        Dependent dependent = new Dependent();
        registerCycle(owner -> {
            registry.registerSingleton("child", child);
            registry.registerSingleton("dependent", dependent);
            assertSame(child, dependent.child);
            assertNull(registry.getBean(Previous.class));
            assertSame(Child.class, container.getType("child"));
            assertSame(child, registry.getBean("child"));
            assertSame(child, registry.getBean(Child.class));
            assertSame(child, registry.getBean(Role.class));
            assertSame(child, registry.getBeansOfType(Role.class).get("child"));
            assertEquals(List.of(child), registry.getOrderedBeansOfType(Role.class));
            assertEquals(List.of("child"), List.of(container.getBeanNamesForType(Role.class)));
            assertSame(previous, CompletableFuture.supplyAsync(() -> registry.getBean("child")).join());
            assertSame(previous, CompletableFuture.supplyAsync(() -> registry.getBean(Role.class)).join());
        });

        Owner owner = registry.getBean(Owner.class);
        assertSame(owner, child.owner);
        assertSame(child, registry.getBean("child"));
        assertSame(dependent, registry.getBean(Dependent.class));
    }

    @Test
    void pendingReplacementShadowsCachedCandidateWithoutPollutingOtherThreads() {
        Role previous = new Role() {};
        registry.registerSingleton("child", previous);
        assertSame(previous, registry.getBean(Role.class));
        Child child = new Child();
        var observed = new AtomicReference<Role>();
        registerCycle(owner -> {
            registry.registerSingleton("child", child);
            assertSame(child, registry.getBean("child"));
            assertSame(child, registry.getBean(Role.class));
            assertSame(previous, CompletableFuture.supplyAsync(() -> registry.getBean(Role.class)).join());
            observed.set(registry.getBean(Role.class));
            throw new IllegalStateException("Roll back replacement");
        });

        assertThrows(ContainerException.class, () -> registry.getBean(Owner.class));
        assertSame(child, observed.get());
        assertSame(previous, registry.getBean(Role.class));
    }

    @Test
    void equalSingletonDoesNotKeepDisplacedBindingAlive() {
        record Value(int number) {}
        Value surviving = new Value(1);
        Value displaced = new Value(1);
        registry.registerSingleton("other", surviving);
        registry.registerSingleton("child", displaced);
        assertSame(displaced, registry.getBean(Value.class));
        registerCycle(owner -> {
            registry.registerSingleton("child", new Child());
            assertSame(surviving, registry.getBean(Value.class));
        });

        registry.getBean(Owner.class);
        assertSame(surviving, registry.getBean(Value.class));
    }
}
