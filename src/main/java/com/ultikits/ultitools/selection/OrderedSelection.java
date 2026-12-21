package com.ultikits.ultitools.selection;

import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.stream.Stream;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Entity;

import com.ultikits.ultitools.selection.internal.LiveSelectionImpl;
import com.ultikits.ultitools.selection.internal.SelectionSupport;
import com.ultikits.ultitools.selection.internal.SelectionSupport.SpatialAnchor;

/** Choose an ordered walk for actions and limits, or optimize a read-only terminal. */
final class OrderedSelection<T> implements LiveSelection<T> {
    private final Query<T> query;
    private final Predicate<T> filter;

    private enum Order { ANY, FIRST, ALL, WALK }

    @FunctionalInterface
    private interface Query<T> {
        Stream<T> run(Predicate<T> filter, Order order);
    }

    private OrderedSelection(Query<T> query, Predicate<T> filter) {
        this.query = query;
        this.filter = filter;
    }

    /** Compute sort keys once per match and only for terminals that need them. */
    static <T, K> LiveSelection<T> ordered(Supplier<Stream<T>> source, Function<T, K> key,
                                            Comparator<K> order, Function<K, T> value) {
        return new OrderedSelection<>((filter, mode) -> {
            Stream<T> items = source.get();
            if (mode == Order.FIRST) {
                return minimum(items.map(key), order, value, filter);
            }
            Stream<T> matches = items.filter(filter);
            return mode == Order.ANY ? matches : matches.map(key).sorted(order).map(value);
        }, item -> true);
    }

    private record Distance<T extends Entity>(T entity, double squared) {}

    /** Re-resolve the world and sample each candidate position once per execution. */
    static <T extends Entity> LiveSelection<T> near(SpatialAnchor anchor, double radius,
            Function<World, Collection<? extends T>> candidates) {
        Comparator<Distance<T>> order = Comparator.comparingDouble(Distance<T>::squared)
                .thenComparing(match -> match.entity().getUniqueId());
        return new OrderedSelection<>((filter, mode) -> {
            World world = anchor.resolveWorld();
            if (world == null) {
                return Stream.empty();
            }
            var items = candidates.apply(world);
            if (mode == Order.WALK) {
                return anchor.<T>nearest(items, radius).stream();
            }
            Stream<Distance<T>> matches = distances(items, anchor, radius,
                    mode == Order.FIRST ? item -> true : filter);
            if (mode == Order.FIRST) {
                return minimum(matches, order, Distance::entity, filter);
            }
            return (mode == Order.ANY ? matches : matches.sorted(order)).map(Distance::entity);
        }, item -> true);
    }

    private static <T extends Entity> Stream<Distance<T>> distances(Collection<? extends T> items,
            SpatialAnchor anchor, double radius, Predicate<T> filter) {
        return items.stream().mapMulti((entity, emit) -> {
            World current = entity.getWorld();
            if (current == null || !anchor.worldId().equals(current.getUID())) {
                return;
            }
            Location location = entity.getLocation();
            double x = location.getX() - anchor.x();
            double y = location.getY() - anchor.y();
            double z = location.getZ() - anchor.z();
            double squared = x * x + y * y + z * z;
            // Squaring a tiny non-zero difference can underflow to zero.
            boolean inside = radius == 0 ? x == 0 && y == 0 && z == 0 : squared <= radius * radius;
            if (inside && filter.test(entity)) {
                emit.accept(new Distance<>(entity, squared));
            }
        });
    }

    private static <T, K> Stream<T> minimum(Stream<K> items, Comparator<K> order,
            Function<K, T> value, Predicate<T> filter) {
        K best = null;
        var iterator = items.iterator();
        while (iterator.hasNext()) {
            K candidate = iterator.next();
            if ((best == null || order.compare(candidate, best) < 0) && filter.test(value.apply(candidate))) {
                best = candidate;
            }
        }
        return Stream.ofNullable(best).map(value);
    }

    // An action can invalidate the next candidate. The pipeline tests each item immediately
    // before acting and stops as soon as any limit stage is exhausted.
    private LiveSelection<T> orderedWalk() {
        return new LiveSelectionImpl<>(() -> query.run(item -> true, Order.WALK).toList()).filter(filter);
    }

    @Override
    public LiveSelection<T> filter(Predicate<? super T> predicate) {
        return new OrderedSelection<>(query, filter.and(Objects.requireNonNull(predicate, "predicate")));
    }

    @Override
    public LiveSelection<T> limit(int count) {
        // Later filters must see precisely the first count ordered matches.
        return orderedWalk().limit(count);
    }

    @Override
    public SingleSelection<T> first() {
        return new LiveSelectionImpl<>(() -> query.run(filter, Order.FIRST).toList()).first();
    }

    @Override
    public SnapshotSelection<T> snapshot() {
        return new LiveSelectionImpl<>(this::toList).snapshot();
    }

    @Override
    public void forEach(Consumer<? super T> action) {
        orderedWalk().forEach(action);
    }

    @Override
    public List<T> toList() {
        SelectionSupport.requireServerThread();
        return query.run(filter, Order.ALL).toList();
    }

    @Override
    public int count() {
        SelectionSupport.requireServerThread();
        return Math.toIntExact(query.run(filter, Order.ANY).count());
    }

    @Override
    public boolean exists() {
        SelectionSupport.requireServerThread();
        return query.run(filter, Order.ANY).findAny().isPresent();
    }

    @Override
    public String toString() {
        return "LiveSelection";
    }
}
