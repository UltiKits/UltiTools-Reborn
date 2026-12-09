package com.ultikits.ultitools.signal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("Mutable signals, subscriptions and delivery")
class SignalApiTest {

    @Test
    void mutableSignalHoldsItsInitialValue() {
        MutableSignal<Integer> health = Signal.mutable(20);
        MutableSignal<String> name = Signal.mutable("Steve");

        assertThat(health.get()).isEqualTo(20);
        assertThat(name.get()).isEqualTo("Steve");
    }

    @Test
    void setMakesTheNewValueVisibleToGet() {
        MutableSignal<Integer> health = Signal.mutable(20);

        health.set(10);

        assertThat(health.get()).isEqualTo(10);
    }

    @Test
    void settingAnEqualValueNotifiesNobody() {
        MutableSignal<Integer> health = Signal.mutable(20);
        List<Integer> values = new ArrayList<>();
        health.subscribe(values::add);

        health.set(20);

        assertThat(values).containsExactly(20);
    }

    @Test
    void mutationInPlaceDoesNotNotify() {
        List<Integer> levels = new ArrayList<>();
        MutableSignal<List<Integer>> signal = Signal.mutable(levels);
        List<List<Integer>> values = new ArrayList<>();
        signal.subscribe(values::add);

        levels.add(10);
        signal.set(levels);

        assertThat(values).containsExactly(levels);
        assertThat(values.get(0)).isSameAs(levels);
    }

    @Test
    void mutableSignalStoresOnlyDistinctValues() {
        MutableSignal<Integer> health = Signal.mutable(20);
        List<Integer> values = new ArrayList<>();
        health.subscribe(values::add);

        health.set(10);
        health.set(10);

        assertThat(health.get()).isEqualTo(10);
        assertThat(values).containsExactly(20, 10);
    }

    @Test
    void updateReplacesTheValueAndIgnoresAnEqualResult() {
        MutableSignal<Integer> health = Signal.mutable(20);
        List<Integer> values = new ArrayList<>();
        health.subscribe(values::add);

        health.update(value -> value - 1);
        health.update(value -> value);

        assertThat(health.get()).isEqualTo(19);
        assertThat(values).containsExactly(20, 19);
    }

    @Test
    void subscribeReceivesTheCurrentValueAndThenChanges() {
        MutableSignal<Integer> health = Signal.mutable(20);
        List<Integer> values = new ArrayList<>();

        health.subscribe(values::add);
        health.set(10);
        health.set(30);

        assertThat(values).containsExactly(20, 10, 30);
    }

    @Test
    void subscribersRunInSubscriptionOrder() {
        MutableSignal<Integer> health = Signal.mutable(20);
        List<String> values = new ArrayList<>();

        health.subscribe(value -> values.add("first:" + value));
        health.subscribe(value -> values.add("second:" + value));
        health.set(10);

        assertThat(values).containsExactly(
                "first:20", "second:20", "first:10", "second:10");
    }

    @Test
    void unsubscribeStopsDeliveriesAndIsIdempotent() {
        MutableSignal<Integer> health = Signal.mutable(20);
        List<Integer> values = new ArrayList<>();
        SignalSubscription subscription = health.subscribe(values::add);

        subscription.unsubscribe();
        subscription.unsubscribe();
        health.set(10);

        assertThat(subscription.isActive()).isFalse();
        assertThat(values).containsExactly(20);
    }

    @Test
    void closeIsAnAliasOfUnsubscribe() {
        MutableSignal<Integer> health = Signal.mutable(20);
        List<Integer> values = new ArrayList<>();
        SignalSubscription subscription = health.subscribe(values::add);

        subscription.close();
        health.set(10);

        assertThat(subscription.isActive()).isFalse();
        assertThat(values).containsExactly(20);
    }

    @Test
    void tryWithResourcesReleasesTheSubscription() {
        MutableSignal<Integer> health = Signal.mutable(20);
        List<Integer> values = new ArrayList<>();
        SignalSubscription subscription;

        try (SignalSubscription opened = health.subscribe(values::add)) {
            subscription = opened;
            assertThat(subscription.isActive()).isTrue();
        }

        health.set(10);

        assertThat(subscription.isActive()).isFalse();
        assertThat(values).containsExactly(20);
    }

    @Test
    void aSubscriberCanUnsubscribeItself() {
        MutableSignal<Integer> health = Signal.mutable(20);
        List<Integer> values = new ArrayList<>();
        AtomicBoolean initial = new AtomicBoolean(true);
        AtomicReference<SignalSubscription> subscription = new AtomicReference<>();

        subscription.set(health.subscribe(value -> {
            values.add(value);
            if (initial.getAndSet(false)) {
                return;
            }
            subscription.get().unsubscribe();
        }));
        health.set(10);
        health.set(20);

        assertThat(values).containsExactly(20, 10);
    }

    @Test
    void subscribingDuringACallbackDeliversTheCurrentValueAfterTheRound() {
        MutableSignal<Integer> health = Signal.mutable(1);
        List<Integer> innerValues = new ArrayList<>();
        AtomicBoolean subscribed = new AtomicBoolean();

        health.subscribe(value -> {
            if (value == 2 && subscribed.compareAndSet(false, true)) {
                health.subscribe(innerValues::add);
            }
        });

        health.set(2);

        assertThat(innerValues).containsExactly(2);
    }

    @Test
    void aReentrantSetIsDeliveredAfterTheCurrentRound() {
        MutableSignal<Integer> health = Signal.mutable(0);
        List<Integer> values = new ArrayList<>();

        health.subscribe(value -> {
            values.add(value);
            if (value == 0) {
                health.set(1);
            }
        });

        assertThat(values).containsExactly(0, 1);
    }

    @Test
    void aBurstOfReentrantSetsIsConflatedToTheLatestValue() {
        MutableSignal<Integer> health = Signal.mutable(0);
        List<Integer> values = new ArrayList<>();

        health.subscribe(value -> {
            values.add(value);
            if (value == 0) {
                health.set(1);
                health.set(2);
            }
        });

        assertThat(values).containsExactly(0, 2);
    }

    @Test
    void nullValuesAndArgumentsAreRejected() {
        MutableSignal<String> signal = Signal.mutable("value");

        assertThatThrownBy(() -> Signal.mutable((String) null))
                .isInstanceOf(NullPointerException.class)
                .hasMessage("initialValue");
        assertThatThrownBy(() -> signal.set(null))
                .isInstanceOf(NullPointerException.class)
                .hasMessage("value");
        assertThatThrownBy(() -> signal.update(null))
                .isInstanceOf(NullPointerException.class)
                .hasMessage("updater");
        assertThatThrownBy(() -> signal.update(value -> null))
                .isInstanceOf(NullPointerException.class)
                .hasMessage("updater result");
        assertThatThrownBy(() -> signal.subscribe(null))
                .isInstanceOf(NullPointerException.class)
                .hasMessage("subscriber");
        assertThatThrownBy(() -> signal.map(null))
                .isInstanceOf(NullPointerException.class)
                .hasMessage("mapper");
    }
}
