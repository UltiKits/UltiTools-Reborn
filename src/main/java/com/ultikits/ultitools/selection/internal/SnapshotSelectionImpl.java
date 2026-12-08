package com.ultikits.ultitools.selection.internal;

import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Predicate;

import com.ultikits.ultitools.selection.SingleSelection;
import com.ultikits.ultitools.selection.SnapshotSelection;

/** Snapshot selection over an immutable captured list. */
public final class SnapshotSelectionImpl<T> implements SnapshotSelection<T> {

    private final List<T> base;
    private final Pipeline<T> pipeline;

    public SnapshotSelectionImpl(List<T> base) {
        this(List.copyOf(Objects.requireNonNull(base, "base")), Pipeline.empty());
    }

    private SnapshotSelectionImpl(List<T> base, Pipeline<T> pipeline) {
        this.base = base;
        this.pipeline = pipeline;
    }

    @Override
    public SnapshotSelection<T> filter(Predicate<? super T> predicate) {
        return new SnapshotSelectionImpl<>(base, pipeline.filter(predicate));
    }

    @Override
    public SnapshotSelection<T> limit(int count) {
        return new SnapshotSelectionImpl<>(base, pipeline.limit(count));
    }

    @Override
    public SingleSelection<T> first() {
        return SingleSelectionImpl.of(pipeline.first(base));
    }

    @Override
    public SnapshotSelection<T> snapshot() {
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

    @Override
    public String toString() {
        return "SnapshotSelection";
    }
}
