package com.ultikits.ultitools.signal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.ultikits.signal.fixtures.ObjectFixtures.Counter;

/**
 * Compiles and runs the examples from the {@link Signal} documentation.
 */
@DisplayName("Documented Signal usage")
class DocumentedUsageTest {

    @Test
    void createExposeSetSubscribeAndDerive() {
        var health = Signal.mutable(20);
        var name = Signal.mutable("Steve");

        Signal<Integer> exposedHealth = health;
        Signal<String> exposedName = name;

        assertThat(health.get()).isEqualTo(20);
        assertThat(exposedHealth.get()).isEqualTo(20);
        assertThat(exposedName.get()).isEqualTo("Steve");

        List<Integer> observed = new ArrayList<>();
        exposedHealth.subscribe(observed::add);
        health.set(10);

        assertThat(observed).containsExactly(20, 10);

        var isAlive = exposedHealth.map(value -> value > 0);
        assertThat(isAlive.get()).isTrue();
    }

    @Test
    void subscribeExampleCompiles() {
        var health = Signal.mutable(20);
        List<Integer> observed = new ArrayList<>();

        health.subscribe(value -> {
            observed.add(value);
        });

        assertThat(observed).containsExactly(20);
    }

    @Test
    void subscriptionHandleWorksInTryWithResources() {
        var health = Signal.mutable(20);
        SignalSubscription subscription;

        try (SignalSubscription opened = health.subscribe(value -> {
            // Observe only.
        })) {
            subscription = opened;
            assertThat(subscription.isActive()).isTrue();
        }

        assertThat(subscription.isActive()).isFalse();
    }

    @Test
    void readOnlyExposureIsReturnedAsTheSignalType() {
        PlayerState state = new PlayerState();
        Signal<Integer> health = state.health();

        state.setHealth(10);

        assertThat(health.get()).isEqualTo(10);
    }

    @Test
    void objectSignalExampleCompilesAndNotifies() {
        var state = Signal.mutable(new Counter());
        List<Counter> observed = new ArrayList<>();
        state.subscribe(observed::add);

        state.get().setValue(10);

        assertThat(observed).hasSize(2);
        assertThat(observed.get(1).value()).isEqualTo(10);
    }

    private static final class PlayerState {

        private final MutableSignal<Integer> health = Signal.mutable(20);

        private Signal<Integer> health() {
            return health;
        }

        private void setHealth(int value) {
            health.set(value);
        }
    }
}
