package com.ultikits.ultitools.selection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

class LiveSelectionWorkTest {
    @Test
    void namesAreReadOnceForOrderedMatchesAndNeverForUnorderedQueries() {
        try (var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(Bukkit::getServer).thenReturn(mock(Server.class));
            bukkit.when(Bukkit::isPrimaryThread).thenReturn(true);
            var players = List.of(player("Charlie"), player("Alice"), player("Bob"), player("Dana"));
            bukkit.when(Bukkit::getOnlinePlayers).thenReturn(players);
            var online = Players.online();
            assertThat(online.exists()).isTrue();
            assertThat(online.count()).isEqualTo(4);
            players.forEach(p -> verify(p, never()).getName());

            assertThat(online.filter(p -> p != players.get(3)).toList())
                    .containsExactly(players.get(1), players.get(2), players.get(0));
            players.subList(0, 3).forEach(p -> verify(p).getName());
            verify(players.get(3), never()).getName();
            assertThat(online.limit(1).filter(p -> p != players.get(1)).exists()).isFalse();
            assertThat(online.filter(p -> p != players.get(1)).limit(1).first().get()).isSameAs(players.get(2));
            assertThat(online.limit(2).filter(p -> p == players.get(0)).count()).isZero();
        }
    }

    @Test
    void forEachChecksRemainingStockBetweenActionsWithOrWithoutLimit() {
        try (var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(Bukkit::getServer).thenReturn(mock(Server.class));
            bukkit.when(Bukkit::isPrimaryThread).thenReturn(true);
            var players = List.of(player("C"), player("A"), player("B"));
            bukkit.when(Bukkit::getOnlinePlayers).thenReturn(players);
            var stock = new AtomicInteger(1);
            var eligible = Players.online().filter(p -> stock.get() > 0);
            for (var selection : List.of(eligible, eligible.limit(2))) {
                stock.set(1);
                var given = new ArrayList<Player>();
                selection.forEach(p -> {
                    stock.decrementAndGet();
                    given.add(p);
                });
                assertThat(given).containsExactly(players.get(1));
                assertThat(stock).hasValue(0);
            }
        }
    }

    @Test
    void entityInvalidatedByEarlierActionIsSkipped() {
        try (var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(Bukkit::getServer).thenReturn(mock(Server.class));
            bukkit.when(Bukkit::isPrimaryThread).thenReturn(true);
            var world = mock(World.class);
            UUID id = UUID.randomUUID();
            when(world.getUID()).thenReturn(id);
            bukkit.when(() -> Bukkit.getWorld(id)).thenReturn(world);
            var hit = new ArrayList<Entity>();
            var entities = IntStream.range(0, 3).mapToObj(i -> {
                var entity = mock(Entity.class);
                when(entity.getUniqueId()).thenReturn(new UUID(0, i));
                when(entity.isValid()).thenAnswer(call -> hit.isEmpty());
                return entity;
            }).toList();
            when(world.getEntities()).thenReturn(entities);
            Entities.inWorld(world).filter(Entity::isValid).forEach(hit::add);
            assertThat(hit).containsExactly(entities.getFirst());
        }
    }

    @Test
    void firstAndLimitOnlyCheckOnePredicateWhenTheMinimumMatchesFirst() {
        try (var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(Bukkit::getServer).thenReturn(mock(Server.class));
            bukkit.when(Bukkit::isPrimaryThread).thenReturn(true);
            var players = IntStream.range(100, 200).mapToObj(i -> player("P" + i)).toList();
            bukkit.when(Bukkit::getOnlinePlayers).thenReturn(players);
            var calls = new AtomicInteger();
            var selection = Players.online().filter(p -> calls.incrementAndGet() > 0);
            assertThat(selection.first().get()).isSameAs(players.getFirst());
            assertThat(calls.getAndSet(0)).isEqualTo(1);
            assertThat(selection.limit(1).toList()).containsExactly(players.getFirst());
            assertThat(calls).hasValue(1);
        }
    }

    private Player player(String name) {
        Player player = mock(Player.class);
        when(player.getName()).thenReturn(name);
        return player;
    }

    @Test
    void entityQueriesShortCircuitWithoutOrderingAndFirstUsesALinearMinimum() {
        try (var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(Bukkit::getServer).thenReturn(mock(Server.class));
            bukkit.when(Bukkit::isPrimaryThread).thenReturn(true);
            var world = mock(World.class);
            UUID id = UUID.randomUUID();
            when(world.getUID()).thenReturn(id);
            bukkit.when(() -> Bukkit.getWorld(id)).thenReturn(world);
            bukkit.when(Bukkit::getWorlds).thenReturn(List.of(world));
            AtomicInteger keys = new AtomicInteger();
            var entities = List.of(5, 2, 3, 1, 4).stream().map(i -> {
                Entity e = mock(Entity.class);
                when(e.getUniqueId()).thenAnswer(call -> {
                    keys.incrementAndGet();
                    return new UUID(0, i);
                });
                when(e.getWorld()).thenReturn(world);
                when(e.getLocation()).thenReturn(new Location(world, i, 64, 0));
                return e;
            }).toList();
            when(world.getEntities()).thenReturn(entities);
            var all = Entities.inWorld(world);
            assertThat(all.exists()).isTrue();
            assertThat(all.count()).isEqualTo(5);
            assertThat(keys).hasValue(0);
            assertThat(all.first().get()).isSameAs(entities.get(3));
            assertThat(keys.get()).isBetween(5, 8);
            assertThat(Entities.near(new Location(world, 0, 64, 0), 4e7).exists()).isTrue();
            verify(entities.getFirst()).getLocation();
            verify(entities.get(1), never()).getLocation();
        }
    }
}
