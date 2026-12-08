package com.ultikits.ultitools.selection.internal;

import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.Supplier;

import com.ultikits.ultitools.selection.LiveSelection;
import com.ultikits.ultitools.selection.SingleSelection;
import com.ultikits.ultitools.selection.SnapshotSelection;

/** Live selection backed by a query supplier that is re-run for every terminal operation. */
public final class LiveSelectionImpl<T> implements LiveSelection<T> {

    private final Supplier<List<T>> query;
    private final Pipeline<T> pipeline;

    public LiveSelectionImpl(Supplier<List<T>> query) {
        this.query = Objects.requireNonNull(query, "query");
        this.pipeline = Pipeline.empty();
    }

    private LiveSelectionImpl(Supplier<List<T>> query, Pipeline<T> pipeline) {
        this.query = query;
        this.pipeline = pipeline;
    }

    @Override
    public LiveSelection<T> filter(Predicate<? super T> predicate) {
        return new LiveSelectionImpl<>(query, pipeline.filter(predicate));
    }

    @Override
    public LiveSelection<T> limit(int count) {
        return new LiveSelectionImpl<>(query, pipeline.limit(count));
    }

    @Override
    public SingleSelection<T> first() {
        SelectionSupport.requireServerThread();
        return SingleSelectionImpl.of(pipeline.first(query.get()));
    }

    @Override
    public SnapshotSelection<T> snapshot() {
        SelectionSupport.requireServerThread();
        return new SnapshotSelectionImpl<>(pipeline.collect(query.get()));
    }

    @Override
    public void forEach(Consumer<? super T> action) {
        SelectionSupport.requireServerThread();
        pipeline.forEach(query.get(), action);
    }

    @Override
    public List<T> toList() {
        SelectionSupport.requireServerThread();
        return pipeline.collect(query.get());
    }

    @Override
    public int count() {
        SelectionSupport.requireServerThread();
        return pipeline.count(query.get());
    }

    @Override
    public boolean exists() {
        SelectionSupport.requireServerThread();
        return pipeline.exists(query.get());
    }

    @Override
    public String toString() {
        return "LiveSelection";
    }
}
