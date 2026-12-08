package com.ultikits.ultitools.selection.internal;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * Immutable, ordered filter/limit pipeline. Evaluation is a single pass so that {@code exists}
 * can stop at the first match and exhausted limits stop scanning immediately.
 */
final class Pipeline<T> {

    private static final String BASE = "base";
    private static final Pipeline<?> EMPTY = new Pipeline<>(List.of());

    private final List<Stage<T>> stages;

    private Pipeline(List<Stage<T>> stages) {
        this.stages = List.copyOf(stages);
    }

    @SuppressWarnings("unchecked")
    static <T> Pipeline<T> empty() {
        return (Pipeline<T>) EMPTY;
    }

    Pipeline<T> filter(Predicate<? super T> predicate) {
        Objects.requireNonNull(predicate, "predicate");
        List<Stage<T>> next = new ArrayList<>(stages.size() + 1);
        next.addAll(stages);
        next.add(new FilterStage<>(predicate));
        return new Pipeline<>(next);
    }

    Pipeline<T> limit(int count) {
        if (count < 0) {
            throw new IllegalArgumentException("count must not be negative: " + count);
        }
        List<Stage<T>> next = new ArrayList<>(stages.size() + 1);
        next.addAll(stages);
        next.add(new LimitStage<>(count));
        return new Pipeline<>(next);
    }

    List<T> collect(List<T> base) {
        Objects.requireNonNull(base, BASE);
        List<T> result = new ArrayList<>();
        walk(base, item -> {
            result.add(item);
            return false;
        });
        return List.copyOf(result);
    }

    Optional<T> first(List<T> base) {
        Objects.requireNonNull(base, BASE);
        Object[] holder = new Object[1];
        walk(base, item -> {
            holder[0] = item;
            return true;
        });
        @SuppressWarnings("unchecked")
        T value = (T) holder[0];
        return Optional.ofNullable(value);
    }

    int count(List<T> base) {
        Objects.requireNonNull(base, BASE);
        int[] count = {0};
        walk(base, item -> {
            count[0]++;
            return false;
        });
        return count[0];
    }

    boolean exists(List<T> base) {
        Objects.requireNonNull(base, BASE);
        boolean[] found = {false};
        walk(base, item -> {
            found[0] = true;
            return true;
        });
        return found[0];
    }

    void forEach(List<T> base, Consumer<? super T> action) {
        Objects.requireNonNull(base, BASE);
        Objects.requireNonNull(action, "action");
        walk(base, item -> {
            action.accept(item);
            return false;
        });
    }

    private void walk(List<T> base, Emitter<T> emitter) {
        if (stages.isEmpty()) {
            for (T item : base) {
                if (emitter.emit(item)) {
                    return;
                }
            }
            return;
        }

        int[] counters = new int[stages.size()];
        outer:
        for (T item : base) {
            for (int i = 0; i < stages.size(); i++) {
                Stage<T> stage = stages.get(i);
                if (!stage.accept(i, item, counters)) {
                    if (stage.exhausted(i, counters)) {
                        return;
                    }
                    continue outer;
                }
            }
            if (emitter.emit(item)) {
                return;
            }
            for (int i = 0; i < stages.size(); i++) {
                if (stages.get(i).exhausted(i, counters)) {
                    return;
                }
            }
        }
    }

    @FunctionalInterface
    private interface Emitter<T> {
        /** Returns {@code true} to stop walking. */
        boolean emit(T item);
    }

    private abstract static class Stage<T> {
        abstract boolean accept(int index, T item, int[] counters);

        abstract boolean exhausted(int index, int[] counters);
    }

    private static final class FilterStage<T> extends Stage<T> {
        private final Predicate<? super T> predicate;

        private FilterStage(Predicate<? super T> predicate) {
            this.predicate = predicate;
        }

        @Override
        boolean accept(int index, T item, int[] counters) {
            return predicate.test(item);
        }

        @Override
        boolean exhausted(int index, int[] counters) {
            return false;
        }
    }

    private static final class LimitStage<T> extends Stage<T> {
        private final int max;

        private LimitStage(int max) {
            this.max = max;
        }

        @Override
        boolean accept(int index, T item, int[] counters) {
            if (counters[index] >= max) {
                return false;
            }
            counters[index]++;
            return true;
        }

        @Override
        boolean exhausted(int index, int[] counters) {
            return counters[index] >= max;
        }
    }
}
