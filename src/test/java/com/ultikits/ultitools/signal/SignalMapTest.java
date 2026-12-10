package com.ultikits.ultitools.signal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("Derived signals created with map")
class SignalMapTest {

    @Test
    void aDerivedSignalReadsTheMappedCurrentValue() {
        MutableSignal<Integer> health = Signal.mutable(20);

        Signal<Boolean> alive = health.map(value -> value > 0);

        assertThat(alive.get()).isTrue();
    }

    @Test
    void aDerivedSignalNotifiesWhenTheMappedValueChanges() {
        MutableSignal<Integer> health = Signal.mutable(20);
        Signal<Boolean> alive = health.map(value -> value > 0);
        List<Boolean> values = new ArrayList<>();

        alive.subscribe(values::add);
        health.set(0);

        assertThat(values).containsExactly(true, false);
    }

    @Test
    void aSourceChangeThatMapsToAnEqualValueDoesNotNotify() {
        MutableSignal<Integer> health = Signal.mutable(20);
        Signal<Boolean> alive = health.map(value -> value > 0);
        List<Boolean> values = new ArrayList<>();

        alive.subscribe(values::add);
        health.set(21);

        assertThat(values).containsExactly(true);
    }

    @Test
    void derivedSignalsCanBeChained() {
        MutableSignal<Integer> health = Signal.mutable(20);
        Signal<Boolean> alive = health.map(value -> value > 0);
        Signal<String> label = alive.map(value -> value ? "alive" : "dead");
        List<String> values = new ArrayList<>();

        label.subscribe(values::add);
        health.set(0);

        assertThat(values).containsExactly("alive", "dead");
        assertThat(label.get()).isEqualTo("dead");
    }

    @Test
    void oneSourceCanFeedSeveralDerivedSignals() {
        MutableSignal<Integer> health = Signal.mutable(20);
        Signal<Boolean> alive = health.map(value -> value > 0);
        Signal<Boolean> critical = health.map(value -> value < 5);
        List<Boolean> aliveValues = new ArrayList<>();
        List<Boolean> criticalValues = new ArrayList<>();

        alive.subscribe(aliveValues::add);
        critical.subscribe(criticalValues::add);
        health.set(3);

        assertThat(aliveValues).containsExactly(true);
        assertThat(criticalValues).containsExactly(false, true);
    }

    @Test
    void aDerivedSignalRecomputesOnEveryGet() {
        MutableSignal<Integer> health = Signal.mutable(20);
        AtomicInteger calls = new AtomicInteger();
        Signal<Integer> doubled = health.map(value -> {
            calls.incrementAndGet();
            return value * 2;
        });

        assertThat(doubled.get()).isEqualTo(40);
        assertThat(doubled.get()).isEqualTo(40);

        assertThat(calls).hasValue(2);
    }

    @Test
    void theLastUnsubscribeReleasesTheSourceSubscription() {
        MutableSignal<Integer> health = Signal.mutable(20);
        AtomicInteger calls = new AtomicInteger();
        Signal<Boolean> alive = health.map(value -> {
            calls.incrementAndGet();
            return value > 0;
        });
        SignalSubscription subscription = alive.subscribe(value -> {
            // Observe only.
        });

        int afterSubscribe = calls.get();
        subscription.unsubscribe();
        health.set(0);

        assertThat(calls).hasValue(afterSubscribe);
    }

    @Test
    void aDerivedSignalCanBeSubscribedAgainAfterItWasReleased() {
        MutableSignal<Integer> health = Signal.mutable(20);
        Signal<Boolean> alive = health.map(value -> value > 0);
        SignalSubscription first = alive.subscribe(value -> {
            // Observe only.
        });
        first.unsubscribe();

        List<Boolean> values = new ArrayList<>();
        alive.subscribe(values::add);
        health.set(0);

        assertThat(values).containsExactly(true, false);
    }

    @Test
    void aChangeMadeWhileUnobservedDoesNotSuppressTheNextNotification() {
        MutableSignal<Integer> health = Signal.mutable(20);
        Signal<Boolean> middle = health.map(value -> value > 0);
        SignalSubscription first = middle.subscribe(value -> {
            // Observe only.
        });
        first.unsubscribe();
        health.set(0);

        Signal<String> leaf = middle.map(value -> value ? "alive" : "dead");
        List<String> values = new ArrayList<>();
        leaf.subscribe(values::add);
        health.set(21);

        assertThat(values).containsExactly("dead", "alive");
    }

    @Test
    void severalSubscribersShareOneSourceSubscription() {
        MutableSignal<Integer> health = Signal.mutable(20);
        AtomicInteger calls = new AtomicInteger();
        Signal<Boolean> alive = health.map(value -> {
            calls.incrementAndGet();
            return value > 0;
        });
        List<Boolean> first = new ArrayList<>();
        List<Boolean> second = new ArrayList<>();
        SignalSubscription firstSubscription = alive.subscribe(first::add);
        alive.subscribe(second::add);

        health.set(0);
        firstSubscription.unsubscribe();
        health.set(1);

        assertThat(first).containsExactly(true, false);
        assertThat(second).containsExactly(true, false, true);
    }

    @Test
    void mappingToNullIsRejectedByGet() {
        Signal<String> mapped = Signal.<String>mutable("value").map(value -> null);

        assertThatThrownBy(mapped::get)
                .isInstanceOf(NullPointerException.class)
                .hasMessage("mapper result");
    }

    @Test
    void mappingToNullIsRejectedBySubscribeAndRollsBack() {
        Signal<String> mapped = Signal.<String>mutable("value").map(value -> null);

        assertThatThrownBy(() -> mapped.subscribe(value -> {
            // Never reached.
        }))
                .isInstanceOf(NullPointerException.class)
                .hasMessage("mapper result");
    }

    @Test
    void aMappedSignalRecoversAfterAFailedInitialSubscription() {
        MutableSignal<Integer> health = Signal.mutable(1);
        AtomicBoolean fail = new AtomicBoolean(true);
        Signal<Integer> mapped = health.map(value -> {
            if (fail.get()) {
                throw new IllegalStateException("mapper failed");
            }
            return value;
        });

        assertThatThrownBy(() -> mapped.subscribe(value -> {
            // Never reached while the mapper fails.
        })).isInstanceOf(IllegalStateException.class);

        fail.set(false);
        List<Integer> values = new ArrayList<>();
        mapped.subscribe(values::add);
        health.set(2);

        assertThat(values).containsExactly(1, 2);
    }

    @Test
    void getReflectsSourceChangesWithoutASubscriber() {
        MutableSignal<Integer> health = Signal.mutable(20);
        Signal<Boolean> alive = health.map(value -> value > 0);

        health.set(0);

        assertThat(alive.get()).isFalse();
    }

    @Test
    void oneDerivedSignalCanDetachWhileAnotherStaysAttached() {
        MutableSignal<Integer> health = Signal.mutable(20);
        Signal<Boolean> first = health.map(value -> value > 0);
        Signal<Boolean> second = health.map(value -> value < 5);
        List<Boolean> firstValues = new ArrayList<>();
        List<Boolean> secondValues = new ArrayList<>();
        SignalSubscription firstSubscription = first.subscribe(firstValues::add);
        second.subscribe(secondValues::add);

        firstSubscription.unsubscribe();
        health.set(3);

        assertThat(firstValues).containsExactly(true);
        assertThat(secondValues).containsExactly(false, true);
    }

    @Test
    void mappingToNullDuringNotificationIsLoggedAndSkipped() {
        MutableSignal<Integer> health = Signal.mutable(1);
        AtomicBoolean nullNow = new AtomicBoolean();
        Signal<Integer> mapped = health.map(value -> nullNow.get() ? null : value);
        List<Integer> values = new ArrayList<>();
        mapped.subscribe(values::add);

        nullNow.set(true);
        health.set(2);
        nullNow.set(false);
        health.set(3);

        assertThat(values).containsExactly(1, 3);
    }

    @Test
    void aMapperExceptionPropagatesFromGet() {
        Signal<Integer> mapped = Signal.mutable(1).map(value -> {
            throw new IllegalStateException("mapper failed");
        });

        assertThatThrownBy(mapped::get)
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("mapper failed");
    }

    @Test
    void aMapperExceptionDuringNotificationIsSkipped() {
        MutableSignal<Integer> health = Signal.mutable(1);
        AtomicBoolean fail = new AtomicBoolean();
        Signal<Integer> mapped = health.map(value -> {
            if (fail.get()) {
                throw new IllegalStateException("mapper failed");
            }
            return value;
        });
        List<Integer> values = new ArrayList<>();
        mapped.subscribe(values::add);

        fail.set(true);
        health.set(2);
        fail.set(false);
        health.set(3);

        assertThat(values).containsExactly(1, 3);
    }
}
