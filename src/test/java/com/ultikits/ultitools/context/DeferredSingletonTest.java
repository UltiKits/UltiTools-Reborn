package com.ultikits.ultitools.context;

import com.ultikits.ultitools.annotations.Autowired;
import com.ultikits.ultitools.annotations.PostConstruct;
import com.ultikits.ultitools.annotations.PreDestroy;
import com.ultikits.ultitools.exceptions.ContainerException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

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
}
