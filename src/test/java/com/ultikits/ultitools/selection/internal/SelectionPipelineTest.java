package com.ultikits.ultitools.selection.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import com.ultikits.ultitools.selection.Selection;
import com.ultikits.ultitools.selection.SingleSelection;
import com.ultikits.ultitools.selection.SnapshotSelection;

class SelectionPipelineTest {

    private static SnapshotSelection<Integer> selection(Integer... values) {
        return new SnapshotSelectionImpl<>(List.of(values));
    }

    @Test
    void filterAndLimitApplyInCallOrder() {
        assertThat(selection(1, 2, 3, 4, 5).limit(2).filter(value -> value > 1).toList())
                .containsExactly(2);
        assertThat(selection(1, 2, 3, 4, 5).filter(value -> value > 1).limit(2).toList())
                .containsExactly(2, 3);
    }

    @Test
    void repeatedLimitsKeepTheSmallestBound() {
        assertThat(selection(1, 2, 3, 4, 5).limit(3).limit(2).toList())
                .containsExactly(1, 2);
        assertThat(selection(1, 2, 3, 4, 5).limit(2).limit(3).toList())
                .containsExactly(1, 2);
    }

    @Test
    void limitZeroProducesAnEmptyResultAndPreservesFlavor() {
        SnapshotSelection<Integer> limited = selection(1, 2, 3).limit(0);

        assertThat(limited.toList()).isEmpty();
        assertThat(limited.count()).isZero();
        assertThat(limited.exists()).isFalse();
        assertThat(limited).isInstanceOf(SnapshotSelection.class);
    }

    @Test
    void filterRejectsNullAndNegativeLimit() {
        assertThatThrownBy(() -> selection(1).filter(null))
                .isInstanceOf(NullPointerException.class)
                .hasMessage("predicate");
        assertThatThrownBy(() -> selection(1).limit(-1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> selection(1).forEach(null))
                .isInstanceOf(NullPointerException.class)
                .hasMessage("action");
    }

    @Test
    void countExistsToListAndForEachSeeTheSamePipeline() {
        SnapshotSelection<Integer> pipeline = selection(1, 2, 3, 4)
                .filter(value -> value % 2 == 0)
                .limit(1);

        List<Integer> visited = new ArrayList<>();
        pipeline.forEach(visited::add);

        assertThat(pipeline.count()).isEqualTo(1);
        assertThat(pipeline.exists()).isTrue();
        assertThat(pipeline.toList()).containsExactly(2);
        assertThat(visited).containsExactly(2);
    }

    @Test
    void existsStopsAtTheFirstMatch() {
        AtomicInteger evaluations = new AtomicInteger();
        SnapshotSelection<Integer> pipeline = selection(1, 2, 3, 4)
                .filter(value -> {
                    evaluations.incrementAndGet();
                    return value == 2;
                });

        assertThat(pipeline.exists()).isTrue();
        assertThat(evaluations).hasValue(2);

        evaluations.set(0);
        assertThat(pipeline.first().isPresent()).isTrue();
        assertThat(evaluations).hasValue(2);
    }

    @Test
    void forEachStopsAfterReachingTheLimit() {
        List<Integer> visited = new ArrayList<>();
        selection(1, 2, 3, 4).limit(2).forEach(visited::add);

        assertThat(visited).containsExactly(1, 2);
    }

    @Test
    void predicateAndConsumerFailuresPropagate() {
        assertThatThrownBy(() -> selection(1).filter(value -> {
            throw new IllegalStateException("predicate failed");
        }).toList())
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("predicate failed");

        assertThatThrownBy(() -> selection(1).forEach(value -> {
            throw new IllegalArgumentException("consumer failed");
        }))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("consumer failed");
    }

    @Test
    void toListIsImmutable() {
        List<Integer> values = selection(1, 2).toList();

        assertThatThrownBy(() -> values.add(3))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void snapshotReturnsItselfAndKeepsFilteringItsCapturedMembers() {
        SnapshotSelection<Integer> snapshot = selection(1, 2, 3);

        assertThat(snapshot.snapshot()).isSameAs(snapshot);
        assertThat(snapshot.filter(value -> value > 1).toList()).containsExactly(2, 3);
    }

    @Test
    void singleSelectionExposesTheFixedElement() {
        SingleSelection<Integer> single = selection(7).first();
        AtomicInteger visits = new AtomicInteger();

        assertThat(single.isPresent()).isTrue();
        assertThat(single.get()).isEqualTo(7);
        assertThat(single.orElse(0)).isEqualTo(7);
        assertThat(single.orElseThrow()).isEqualTo(7);
        assertThat(single.toOptional()).contains(7);
        single.ifPresent(value -> visits.incrementAndGet());

        assertThat(visits).hasValue(1);
        assertThat(single.toList()).containsExactly(7);
        assertThat(single.count()).isEqualTo(1);
        assertThat(single.exists()).isTrue();
        assertThat(single.first()).isSameAs(single);
        assertThat(single.snapshot()).isSameAs(single);
    }

    @Test
    void singleSelectionCanBecomeEmptyThroughFiltersAndLimits() {
        SingleSelection<Integer> filtered = selection(7).first().filter(value -> value > 10);
        SingleSelection<Integer> limited = selection(7).first().limit(0);

        assertThat(filtered.isPresent()).isFalse();
        assertThat(limited.isPresent()).isFalse();
        assertThatThrownBy(filtered::get).isInstanceOf(NoSuchElementException.class);
        assertThatThrownBy(limited::orElseThrow).isInstanceOf(NoSuchElementException.class);
        assertThat(filtered.orElse(9)).isEqualTo(9);
        assertThat(filtered.toOptional()).isEmpty();
    }

    @Test
    void firstOnEmptySnapshotIsAbsent() {
        SingleSelection<Integer> single = selection().first();

        assertThat(single.isPresent()).isFalse();
        assertThat(single.count()).isZero();
        assertThat(single.toList()).isEmpty();
    }

    @Test
    void emptySelectionIsAThreadSafeNoOp() {
        Selection<Integer> empty = Selection.empty();
        AtomicInteger evaluations = new AtomicInteger();
        AtomicInteger visits = new AtomicInteger();

        assertThat(empty.filter(value -> {
            evaluations.incrementAndGet();
            return true;
        }).toList()).isEmpty();
        assertThat(empty.limit(10).toList()).isEmpty();
        assertThat(empty.count()).isZero();
        assertThat(empty.exists()).isFalse();
        assertThat(empty.first().isPresent()).isFalse();
        assertThat(empty.first().toOptional()).isEmpty();
        assertThat(empty.snapshot().toList()).isEmpty();
        empty.forEach(value -> visits.incrementAndGet());

        assertThat(evaluations).hasValue(0);
        assertThat(visits).hasValue(0);
        assertThatCode(empty::first).doesNotThrowAnyException();
    }

    @Test
    void emptySelectionValidatesArguments() {
        Selection<Integer> empty = Selection.empty();

        assertThatThrownBy(() -> empty.filter(null))
                .isInstanceOf(NullPointerException.class)
                .hasMessage("predicate");
        assertThatThrownBy(() -> empty.limit(-1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> empty.forEach(null))
                .isInstanceOf(NullPointerException.class)
                .hasMessage("action");
        assertThatThrownBy(() -> empty.first().ifPresent(null))
                .isInstanceOf(NullPointerException.class)
                .hasMessage("action");
    }
}
