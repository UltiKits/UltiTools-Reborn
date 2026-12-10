package com.ultikits.ultitools.signal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.ultikits.signal.fixtures.ObjectFixtures;
import com.ultikits.signal.fixtures.ObjectFixtures.ArgOnlyCounter;
import com.ultikits.signal.fixtures.ObjectFixtures.CollectionState;
import com.ultikits.signal.fixtures.ObjectFixtures.ConstructorCounter;
import com.ultikits.signal.fixtures.ObjectFixtures.Contract;
import com.ultikits.signal.fixtures.ObjectFixtures.ContractImpl;
import com.ultikits.signal.fixtures.ObjectFixtures.Counter;
import com.ultikits.signal.fixtures.ObjectFixtures.FieldOnly;
import com.ultikits.signal.fixtures.ObjectFixtures.FinalCounter;
import com.ultikits.signal.fixtures.ObjectFixtures.FinalFieldCounter;
import com.ultikits.signal.fixtures.ObjectFixtures.NoFields;
import com.ultikits.signal.fixtures.ObjectFixtures.PackageConstructorCounter;
import com.ultikits.signal.fixtures.ObjectFixtures.PrivateConstructorCounter;
import com.ultikits.signal.fixtures.ObjectFixtures.PublicFieldState;
import com.ultikits.signal.fixtures.ObjectFixtures.SealedCounter;

@DisplayName("Object-valued Signal field observation")
class SignalObjectValueTest {

    @Test
    void objectValueIsReplacedByAnObservedProxyAndSetterNotifies() {
        Counter original = new Counter();
        MutableSignal<Counter> signal = Signal.mutable(original);
        List<Counter> values = new ArrayList<>();
        signal.subscribe(values::add);

        assertThat(signal.get()).isNotSameAs(original);
        assertThat(signal.get()).isInstanceOf(Counter.class);
        assertThat(signal.get().getClass()).isNotEqualTo(Counter.class);

        signal.get().setValue(10);

        assertThat(values).hasSize(2);
        assertThat(values.get(1)).isSameAs(signal.get());
        assertThat(values.get(1).value()).isEqualTo(10);
        assertThat(original.value()).isZero();
    }

    @Test
    void nonSetterMethodsAndPrivateHelperMutationsNotify() {
        MutableSignal<Counter> signal = Signal.mutable(new Counter());
        List<Counter> values = new ArrayList<>();
        signal.subscribe(values::add);

        signal.get().incrementTwice();
        assertThat(values).hasSize(2);
        assertThat(values.get(1).value()).isEqualTo(2);

        signal.get().incrementViaPrivateHelper();
        assertThat(values).hasSize(3);
        assertThat(values.get(2).value()).isEqualTo(3);
    }

    @Test
    void gettersAndEqualSettersDoNotNotify() {
        MutableSignal<Counter> signal = Signal.mutable(new Counter());
        List<Counter> values = new ArrayList<>();
        signal.subscribe(values::add);

        signal.get().value();
        signal.get().label();
        signal.get().noop();
        signal.get().setValue(0);

        assertThat(values).hasSize(1);
    }

    @Test
    void aMethodThatThrowsAfterMutationStillNotifies() {
        MutableSignal<Counter> signal = Signal.mutable(new Counter());
        List<Counter> values = new ArrayList<>();
        signal.subscribe(values::add);

        assertThatThrownBy(() -> signal.get().incrementAndThrow())
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("boom");

        assertThat(values).hasSize(2);
        assertThat(values.get(1).value()).isEqualTo(1);
    }

    @Test
    void setReplacesTheObservedGraphAndDetachesTheOldProxy() {
        MutableSignal<Counter> signal = Signal.mutable(new Counter());
        List<Counter> values = new ArrayList<>();
        signal.subscribe(values::add);
        Counter first = signal.get();

        first.setValue(1);
        assertThat(values).hasSize(2);

        signal.set(new Counter());
        assertThat(signal.get()).isNotSameAs(first);
        assertThat(values).hasSize(3);

        first.setValue(2);
        assertThat(values).hasSize(3);

        signal.get().setValue(3);
        assertThat(values).hasSize(4);
    }

    @Test
    void updateMutatingTheCurrentObjectNotifiesWithoutReplacingIt() {
        MutableSignal<Counter> signal = Signal.mutable(new Counter());
        List<Counter> values = new ArrayList<>();
        signal.subscribe(values::add);
        Counter current = signal.get();

        signal.update(counter -> {
            counter.increment();
            return counter;
        });

        assertThat(signal.get()).isSameAs(current);
        assertThat(values).hasSize(2);
        assertThat(values.get(1).value()).isEqualTo(1);

        signal.update(counter -> new Counter());
        assertThat(signal.get()).isNotSameAs(current);
        assertThat(values).hasSize(3);

        signal.update(counter -> counter);
        assertThat(values).hasSize(3);
    }

    @Test
    void interfaceTypedObjectValuesAreWrapped() {
        MutableSignal<Contract> signal = Signal.mutable(new ContractImpl());
        List<Contract> values = new ArrayList<>();
        signal.subscribe(values::add);

        signal.get().setValue(5);

        assertThat(values).hasSize(2);
        assertThat(values.get(1).value()).isEqualTo(5);
        assertThat(signal.get()).isInstanceOf(ContractImpl.class);
    }

    @Test
    void plainValuesKeepTheirExistingValueSemantics() {
        MutableSignal<String> text = Signal.mutable("Steve");
        MutableSignal<Integer> number = Signal.mutable(20);
        MutableSignal<ArrayList<Integer>> list = Signal.mutable(new ArrayList<>());
        MutableSignal<FinalCounter> finalValue = Signal.mutable(new FinalCounter());
        List<String> textValues = new ArrayList<>();
        List<ArrayList<Integer>> listValues = new ArrayList<>();
        text.subscribe(textValues::add);
        list.subscribe(listValues::add);

        assertThat(text.get()).isSameAs(text.get());
        assertThat(number.get()).isEqualTo(20);
        assertThat(finalValue.get()).isInstanceOf(FinalCounter.class);
        list.get().add(1);
        assertThat(listValues).hasSize(1);

        finalValue.get().setValue(1);
        assertThat(finalValue.get().value()).isEqualTo(1);
        text.set("Alex");
        assertThat(textValues).hasSize(2);
    }

    @Test
    void objectValuesWithoutInstanceFieldsOrMethodsStayPlain() {
        FieldOnly fieldOnly = new FieldOnly();
        NoFields noFields = new NoFields();

        assertThat(Signal.mutable(fieldOnly).get()).isSameAs(fieldOnly);
        assertThat(Signal.mutable(noFields).get()).isSameAs(noFields);
    }

    @Test
    void ineligibleCustomObjectsAreRejected() {
        assertThatThrownBy(() -> Signal.mutable(new ArgOnlyCounter(1)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining(ArgOnlyCounter.class.getName());
        assertThatThrownBy(() -> Signal.mutable(PrivateConstructorCounter.create()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining(PrivateConstructorCounter.class.getName());
        assertThatThrownBy(() -> Signal.mutable(new SealedCounter()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining(SealedCounter.class.getName());

        assertThatThrownBy(() -> Signal.mutable(ObjectFixtures.localInstance()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("LocalCounter");
    }

    @Test
    void constructorRunsOnTheProxyAndFieldsAreCopied() {
        ConstructorCounter.CONSTRUCTIONS.set(0);
        ConstructorCounter original = new ConstructorCounter();
        assertThat(ConstructorCounter.CONSTRUCTIONS.get()).isEqualTo(1);
        original.setValue(42);

        MutableSignal<ConstructorCounter> signal = Signal.mutable(original);

        assertThat(ConstructorCounter.CONSTRUCTIONS.get()).isEqualTo(2);
        assertThat(signal.get().value()).isEqualTo(42);
        signal.get().setValue(9);
        assertThat(signal.get().value()).isEqualTo(9);
        assertThat(original.value()).isEqualTo(42);
    }

    @Test
    void finalFieldsAreCopiedAndOtherFieldsStillNotify() {
        MutableSignal<FinalFieldCounter> signal = Signal.mutable(new FinalFieldCounter());
        List<FinalFieldCounter> values = new ArrayList<>();
        signal.subscribe(values::add);

        assertThat(signal.get().base()).isEqualTo(5);
        signal.get().increment();

        assertThat(values).hasSize(2);
        assertThat(values.get(1).value()).isEqualTo(1);
    }

    @Test
    void derivedSignalsSeeFieldChanges() {
        MutableSignal<Counter> signal = Signal.mutable(new Counter());
        Signal<Boolean> positive = signal.map(counter -> counter.value() > 0);
        List<Boolean> values = new ArrayList<>();
        positive.subscribe(values::add);

        signal.get().setValue(1);

        assertThat(values).containsExactly(false, true);
    }

    @Test
    void packagePrivateNoArgConstructorIsSupported() {
        MutableSignal<PackageConstructorCounter> signal =
                Signal.mutable(PackageConstructorCounter.create());
        List<PackageConstructorCounter> values = new ArrayList<>();
        signal.subscribe(values::add);

        signal.get().setValue(4);

        assertThat(values).hasSize(2);
        assertThat(values.get(1).value()).isEqualTo(4);
    }

    @Test
    void directPublicFieldWritesAreNotObserved() {
        MutableSignal<PublicFieldState> signal = Signal.mutable(new PublicFieldState());
        List<PublicFieldState> values = new ArrayList<>();
        signal.subscribe(values::add);

        signal.get().value = 1;
        signal.get().touch();

        assertThat(values).hasSize(1);
        assertThat(signal.get().value).isEqualTo(1);
    }

    @Test
    void collectionElementsAreNotTrackedButReplacingTheCollectionIs() {
        MutableSignal<CollectionState> signal = Signal.mutable(new CollectionState());
        List<CollectionState> values = new ArrayList<>();
        signal.subscribe(values::add);

        signal.get().add(1);
        assertThat(values).hasSize(1);

        signal.get().replace(new ArrayList<>(List.of(1, 2)));
        assertThat(values).hasSize(2);
    }
}
