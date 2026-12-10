package com.ultikits.ultitools.signal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.ultikits.signal.fixtures.ObjectFixtures.CycleNode;
import com.ultikits.signal.fixtures.ObjectFixtures.FinalInnerOuter;
import com.ultikits.signal.fixtures.ObjectFixtures.Inner;
import com.ultikits.signal.fixtures.ObjectFixtures.Outer;
import com.ultikits.signal.fixtures.ObjectFixtures.PlainOuter;
import com.ultikits.signal.fixtures.ObjectFixtures.SharedOuter;

@DisplayName("Nested object fields in object-valued signals")
class SignalObjectNestedTest {

    @Test
    void nestedSetterNotifiesTheRootSignal() {
        MutableSignal<Outer> signal = Signal.mutable(new Outer());
        List<Outer> values = new ArrayList<>();
        signal.subscribe(values::add);

        signal.get().inner().setValue(5);

        assertThat(values).hasSize(2);
        assertThat(values.get(1)).isSameAs(signal.get());
        assertThat(values.get(1).inner().value()).isEqualTo(5);
    }

    @Test
    void nestedMutationInsideARootMethodNotifiesOnce() {
        MutableSignal<Outer> signal = Signal.mutable(new Outer());
        List<Outer> values = new ArrayList<>();
        signal.subscribe(values::add);

        signal.get().bumpInner();

        assertThat(values).hasSize(2);
        assertThat(values.get(1).inner().value()).isEqualTo(1);
    }

    @Test
    void replacingANestedObjectWrapsTheReplacementAndDetachesTheOldProxy() {
        MutableSignal<Outer> signal = Signal.mutable(new Outer());
        List<Outer> values = new ArrayList<>();
        signal.subscribe(values::add);
        Outer outer = signal.get();
        Inner oldInner = outer.inner();

        outer.setInner(new Inner());

        assertThat(values).hasSize(2);
        oldInner.setValue(1);
        assertThat(values).hasSize(2);

        outer.inner().setValue(2);
        assertThat(values).hasSize(3);
    }

    @Test
    void sharedNestedReferencesUseOneProxy() {
        MutableSignal<SharedOuter> signal = Signal.mutable(new SharedOuter());
        List<SharedOuter> values = new ArrayList<>();
        signal.subscribe(values::add);

        SharedOuter outer = signal.get();
        assertThat(outer.first()).isSameAs(outer.second());

        outer.first().setValue(3);

        assertThat(values).hasSize(2);
        assertThat(values.get(1).second().value()).isEqualTo(3);
    }

    @Test
    void cyclicReferencesDoNotOverflowAndStillNotify() {
        MutableSignal<CycleNode> signal = Signal.mutable(new CycleNode());
        assertThat(signal.get().next()).isSameAs(signal.get());

        List<CycleNode> values = new ArrayList<>();
        signal.subscribe(values::add);
        signal.get().setValue(1);

        assertThat(values).hasSize(2);
        assertThat(values.get(1).value()).isEqualTo(1);
    }

    @Test
    void finalNestedFieldsAreWrappedToo() {
        MutableSignal<FinalInnerOuter> signal = Signal.mutable(new FinalInnerOuter());
        List<FinalInnerOuter> values = new ArrayList<>();
        signal.subscribe(values::add);

        signal.get().inner().setValue(3);

        assertThat(values).hasSize(2);
        assertThat(values.get(1).inner().value()).isEqualTo(3);
    }

    @Test
    void ineligibleNestedObjectsStayPlain() {
        MutableSignal<PlainOuter> signal = Signal.mutable(new PlainOuter());
        List<PlainOuter> values = new ArrayList<>();
        signal.subscribe(values::add);

        signal.get().bumpPlain();
        assertThat(values).hasSize(1);

        signal.get().inner().setValue(9);
        assertThat(values).hasSize(1);
        assertThat(signal.get().inner().value()).isEqualTo(9);
    }
}
