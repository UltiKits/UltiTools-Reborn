package com.ultikits.ultitools.selection.internal;

import java.util.List;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Predicate;

import com.ultikits.ultitools.selection.SingleSelection;

/** Fixed zero-or-one selection backed by an immutable list. */
public final class SingleSelectionImpl<T> implements SingleSelection<T> {

    private final List<T> base;
    private final Pipeline<T> pipeline;

    private SingleSelectionImpl(List<T> base, Pipeline<T> pipeline) {
        this.base = base;
        this.pipeline = pipeline;
    }

    /**
     * Creates a fixed single selection from an optional value.
     *
     * @param value the captured element, or empty
     * @param <T>   element type
     * @return a single selection
     */
    public static <T> SingleSelection<T> of(Optional<T> value) {
        Objects.requireNonNull(value, "value");
        if (value.isEmpty()) {
            return EmptySelection.instance();
        }
        return new SingleSelectionImpl<>(List.of(value.get()), Pipeline.empty());
    }

    @Override
    public boolean isPresent() {
        return pipeline.exists(base);
    }

    @Override
    public T get() {
        return pipeline.first(base).orElseThrow(SingleSelectionImpl::emptyFailure);
    }

    @Override
    public T orElse(T fallback) {
        return pipeline.first(base).orElse(fallback);
    }

    @Override
    public T orElseThrow() {
        return get();
    }

    @Override
    public Optional<T> toOptional() {
        return pipeline.first(base);
    }

    @Override
    public void ifPresent(Consumer<? super T> action) {
        Objects.requireNonNull(action, "action");
        pipeline.first(base).ifPresent(action);
    }

    @Override
    public SingleSelection<T> filter(Predicate<? super T> predicate) {
        return new SingleSelectionImpl<>(base, pipeline.filter(predicate));
    }

    @Override
    public SingleSelection<T> limit(int count) {
        return new SingleSelectionImpl<>(base, pipeline.limit(count));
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
        pipeline.forEach(base, action);
    }

    @Override
    public List<T> toList() {
        return pipeline.collect(base);
    }

    @Override
    public int count() {
        return pipeline.count(base);
    }

    @Override
    public boolean exists() {
        return pipeline.exists(base);
    }

    private static NoSuchElementException emptyFailure() {
        return new NoSuchElementException("Selection is empty");
    }

    @Override
    public String toString() {
        return "SingleSelection";
    }
}
