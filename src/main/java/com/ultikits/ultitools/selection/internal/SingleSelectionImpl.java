package com.ultikits.ultitools.selection.internal;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Predicate;

import org.jetbrains.annotations.Nullable;

import com.ultikits.ultitools.selection.SingleSelection;

/**
 * Fixed selection holding exactly one element. The empty case is {@link EmptySelection}.
 * {@code filter} and {@code limit} are evaluated when they are called, so the element reference
 * and its presence never change afterwards and no user code runs on later reads.
 */
final class SingleSelectionImpl<T> implements SingleSelection<T> {

    private final T element;

    private SingleSelectionImpl(T element) {
        this.element = element;
    }

    /**
     * Creates a fixed single selection from an optional value.
     *
     * @param value the captured element, or empty
     * @param <T>   element type
     * @return a single selection
     */
    static <T> SingleSelection<T> of(Optional<T> value) {
        Objects.requireNonNull(value, "value");
        if (value.isEmpty()) {
            return EmptySelection.instance();
        }
        return new SingleSelectionImpl<>(value.get());
    }

    @Override
    public boolean isPresent() {
        return true;
    }

    @Override
    public T get() {
        return element;
    }

    @Override
    public @Nullable T orElse(@Nullable T fallback) {
        return element;
    }

    @Override
    public T orElseThrow() {
        return element;
    }

    @Override
    public Optional<T> toOptional() {
        return Optional.of(element);
    }

    @Override
    public void ifPresent(Consumer<? super T> action) {
        Objects.requireNonNull(action, "action");
        action.accept(element);
    }

    @Override
    public SingleSelection<T> filter(Predicate<? super T> predicate) {
        Objects.requireNonNull(predicate, "predicate");
        return predicate.test(element) ? this : EmptySelection.instance();
    }

    @Override
    public SingleSelection<T> limit(int count) {
        if (count < 0) {
            throw new IllegalArgumentException("count must not be negative: " + count);
        }
        return count == 0 ? EmptySelection.instance() : this;
    }

    @Override
    public SingleSelection<T> first() {
        return this;
    }

    @Override
    public SingleSelection<T> snapshot() {
        return this;
    }

    @Override
    public void forEach(Consumer<? super T> action) {
        Objects.requireNonNull(action, "action");
        action.accept(element);
    }

    @Override
    public List<T> toList() {
        return List.of(element);
    }

    @Override
    public int count() {
        return 1;
    }

    @Override
    public boolean exists() {
        return true;
    }

    @Override
    public String toString() {
        return "SingleSelection";
    }
}
