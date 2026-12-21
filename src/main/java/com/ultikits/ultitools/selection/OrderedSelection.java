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

/** Apply filters before computing order, until the first limit fixes membership. */
final class OrderedSelection<T> implements LiveSelection<T> {
    private enum Order { ANY, FIRST, ALL }

    @FunctionalInterface
    private interface Query<T> {
        Stream<T> run(Predicate<T> filter, Order order);
    }

    private final Query<T> query;
    private final Predicate<T> filter;

    private OrderedSelection(Query<T> query, Predicate<T> filter) {
        this.query = query;
        this.filter = filter;
    }

    /** Compute sort keys once per match and only for terminals that need them. */
    static <T, K> LiveSelection<T> ordered(Supplier<Stream<T>> source, Function<T, K> key,
                                            Comparator<K> order, Function<K, T> value) {
        return new OrderedSelection<>((filter, mode) -> {
            Stream<T> matches = source.get().filter(filter);
            return mode == Order.ANY ? matches : arrange(matches.map(key), order, mode).map(value);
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
            var matches = candidates.apply(world).stream().<Distance<T>>mapMulti((entity, emit) -> {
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
            return arrange(matches, order, mode).map(Distance::entity);
        }, item -> true);
    }

    private static <K> Stream<K> arrange(Stream<K> matches, Comparator<K> order, Order mode) {
        return switch (mode) {
            case FIRST -> matches.min(order).stream();
            case ALL -> matches.sorted(order);
            case ANY -> matches;
        };
    }

    @Override
    public LiveSelection<T> filter(Predicate<? super T> predicate) {
        return new OrderedSelection<>(query, filter.and(Objects.requireNonNull(predicate, "predicate")));
    }

    @Override
    public LiveSelection<T> limit(int count) {
        // Later filters must see precisely the first count ordered matches.
        return new LiveSelectionImpl<>(this::toList).limit(count);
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
        SelectionSupport.requireServerThread();
        Objects.requireNonNull(action, "action");
        query.run(filter, Order.ALL).forEachOrdered(action);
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
