package com.ultikits.signal.fixtures;

import java.util.ArrayList;
import java.util.List;

/**
 * Plain state-holder fixtures for object-value signal tests.
 *
 * <p>They deliberately live outside {@code com.ultikits.ultitools} because framework types are
 * treated as plain values by the observation policy.
 */
public final class ObjectFixtures {

    private ObjectFixtures() {
    }

    public static class Counter {
        private int value;
        private String label = "";

        public Counter() {
        }

        public int value() {
            return value;
        }

        public String label() {
            return label;
        }

        public void setValue(int value) {
            this.value = value;
        }

        public void setLabel(String label) {
            this.label = label;
        }

        public void increment() {
            value++;
        }

        public synchronized void synchronizedIncrement() {
            value++;
        }

        public void incrementTwice() {
            increment();
            increment();
        }

        public void incrementViaPrivateHelper() {
            addOne();
        }

        private void addOne() {
            value++;
        }

        public void setBoth(int value, String label) {
            this.value = value;
            this.label = label;
        }

        public void incrementAndThrow() {
            value++;
            throw new IllegalStateException("boom");
        }

        public void noop() {
            // Deliberately does not touch a field.
        }
    }

    public static class ConstructorCounter {
        public static int constructions;

        private int value;

        public ConstructorCounter() {
            constructions++;
            value = 7;
        }

        public int value() {
            return value;
        }

        public void setValue(int value) {
            this.value = value;
        }
    }

    public static class ArgOnlyCounter {
        private int value;

        public ArgOnlyCounter(int value) {
            this.value = value;
        }

        public int value() {
            return value;
        }

        public void setValue(int value) {
            this.value = value;
        }
    }

    public static class PackageConstructorCounter {
        private int value;

        PackageConstructorCounter() {
        }

        public static PackageConstructorCounter create() {
            return new PackageConstructorCounter();
        }

        public int value() {
            return value;
        }

        public void setValue(int value) {
            this.value = value;
        }
    }

    public static final class FinalCounter {
        private int value;

        public FinalCounter() {
        }

        public int value() {
            return value;
        }

        public void setValue(int value) {
            this.value = value;
        }
    }

    public static class FinalFieldCounter {
        private final int base;
        private int value;

        public FinalFieldCounter() {
            base = 5;
        }

        public int base() {
            return base;
        }

        public int value() {
            return value;
        }

        public void increment() {
            value++;
        }
    }

    public static class PrivateConstructorCounter {
        private int value;

        private PrivateConstructorCounter() {
        }

        public static PrivateConstructorCounter create() {
            return new PrivateConstructorCounter();
        }

        public int value() {
            return value;
        }

        public void setValue(int value) {
            this.value = value;
        }
    }

    public sealed static class SealedCounter permits SealedChild {
        private int value;

        public SealedCounter() {
        }

        public int value() {
            return value;
        }

        public void setValue(int value) {
            this.value = value;
        }
    }

    public static final class SealedChild extends SealedCounter {
        public SealedChild() {
            super();
        }
    }

    public interface Contract {
        int value();

        void setValue(int value);
    }

    public static class ContractImpl implements Contract {
        private int value;

        public ContractImpl() {
        }

        @Override
        public int value() {
            return value;
        }

        @Override
        public void setValue(int value) {
            this.value = value;
        }
    }

    public static class Inner {
        private int value;

        public Inner() {
        }

        public int value() {
            return value;
        }

        public void setValue(int value) {
            this.value = value;
        }

        public void increment() {
            value++;
        }
    }

    public static class Outer {
        private Inner inner = new Inner();

        public Outer() {
        }

        public Inner inner() {
            return inner;
        }

        public void setInner(Inner inner) {
            this.inner = inner;
        }

        public void bumpInner() {
            inner.increment();
        }
    }

    public static class SharedOuter {
        private Inner first;
        private Inner second;

        public SharedOuter() {
            first = new Inner();
            second = first;
        }

        public Inner first() {
            return first;
        }

        public Inner second() {
            return second;
        }
    }

    public static class FinalInnerOuter {
        private final Inner inner = new Inner();

        public FinalInnerOuter() {
        }

        public Inner inner() {
            return inner;
        }
    }

    public static class CycleNode {
        private CycleNode next;
        private int value;

        public CycleNode() {
            next = this;
        }

        public CycleNode next() {
            return next;
        }

        public int value() {
            return value;
        }

        public void setValue(int value) {
            this.value = value;
        }
    }

    public static class PlainInner {
        private int value;

        public PlainInner(int value) {
            this.value = value;
        }

        public int value() {
            return value;
        }

        public void setValue(int value) {
            this.value = value;
        }
    }

    public static class PlainOuter {
        private PlainInner inner = new PlainInner(1);

        public PlainOuter() {
        }

        public PlainInner inner() {
            return inner;
        }

        public void bumpPlain() {
            inner.setValue(inner.value() + 1);
        }
    }

    public static class CollectionState {
        private List<Integer> values = new ArrayList<>();

        public CollectionState() {
        }

        public List<Integer> values() {
            return values;
        }

        public void add(int value) {
            values.add(value);
        }

        public void replace(List<Integer> values) {
            this.values = values;
        }
    }

    public static class FieldOnly {
        public int value;

        public FieldOnly() {
        }
    }

    public static class PublicFieldState {
        public int value;

        public PublicFieldState() {
        }

        public void touch() {
            // The method itself does not change a field.
        }
    }

    public static class NoFields {
        public NoFields() {
        }

        public void touch() {
            // Deliberately does not touch a field.
        }
    }

    public static Object localInstance() {
        class LocalCounter {
            private int value;

            void setValue(int value) {
                this.value = value;
            }
        }
        return new LocalCounter();
    }
}
