package com.ultikits.ultitools.selection.internal;

import java.util.List;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Predicate;

import org.jetbrains.annotations.Nullable;

import com.ultikits.ultitools.selection.Selection;
import com.ultikits.ultitools.selection.SingleSelection;

/** Shared empty selection. Stateless and safe to use from any thread. */
public final class EmptySelection<T> implements SingleSelection<T> {

    private static final EmptySelection<?> INSTANCE = new EmptySelection<>();

    private EmptySelection() {
    }

    /**
     * Returns the shared empty single selection.
     *
     * @param <T> element type
     * @return the shared empty selection
     */
    @SuppressWarnings("unchecked")
    static <T> EmptySelection<T> instance() {
        return (EmptySelection<T>) INSTANCE;
    }

    /**
     * Returns the shared empty selection typed as {@link Selection}.
     *
     * @param <T> element type
     * @return the shared empty selection
     */
    @SuppressWarnings("unchecked")
    public static <T> Selection<T> empty() {
        return (Selection<T>) INSTANCE;
    }

    @Override
    public boolean isPresent() {
        return false;
    }

    @Override
    public T get() {
        throw new NoSuchElementException("Selection is empty");
    }

    @Override
    public @Nullable T orElse(@Nullable T fallback) {
        return fallback;
    }

    @Override
    public T orElseThrow() {
        throw new NoSuchElementException("Selection is empty");
    }

    @Override
    public Optional<T> toOptional() {
        return Optional.empty();
    }

    @Override
    public void ifPresent(Consumer<? super T> action) {
        Objects.requireNonNull(action, "action");
    }

    @Override
    public EmptySelection<T> filter(Predicate<? super T> predicate) {
        Objects.requireNonNull(predicate, "predicate");
        return this;
    }

    @Override
    public EmptySelection<T> limit(int count) {
        if (count < 0) {
            throw new IllegalArgumentException("count must not be negative: " + count);
        }
        return this;
    }

    @Override
    public EmptySelection<T> first() {
        return this;
    }

    @Override
    public EmptySelection<T> snapshot() {
        return this;
    }

    @Override
    public void forEach(Consumer<? super T> action) {
        Objects.requireNonNull(action, "action");
    }

    @Override
    public List<T> toList() {
        return List.of();
    }

    @Override
    public int count() {
        return 0;
    }

    @Override
    public boolean exists() {
        return false;
    }

    @Override
    public String toString() {
        return "EmptySelection";
    }
}
