package com.ultikits.ultitools.selection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.doubleThat;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;
import org.mockbukkit.mockbukkit.world.WorldMock;

import com.ultikits.ultitools.utils.MockBukkitHelper;

class EntitiesSelectionTest {

    private ServerMock server;
    private World world;

    @BeforeEach
    void setUp() {
        MockBukkitHelper.ensureCleanState();
        server = MockBukkit.mock();
        world = server.addSimpleWorld("entity-world");
    }

    @AfterEach
    void tearDown() {
        MockBukkitHelper.safeUnmock();
    }

    @Test
    void typeSearchesEveryLoadedWorld() {
        World other = server.addSimpleWorld("other-entity-world");
        Entity zombie = world.spawnEntity(new Location(world, 0, 64, 0), EntityType.ZOMBIE);
        Entity skeleton = world.spawnEntity(new Location(world, 1, 64, 0), EntityType.SKELETON);
        Entity otherZombie = other.spawnEntity(new Location(other, 0, 64, 0), EntityType.ZOMBIE);

        assertThat(Entities.type(EntityType.ZOMBIE).toList())
                .containsExactlyInAnyOrder(zombie, otherZombie);
        assertThat(Entities.type(EntityType.SKELETON).toList())
                .containsExactly(skeleton);
    }

    @Test
    void inWorldOnlySelectsThatWorld() {
        World other = server.addSimpleWorld("other-entity-world");
        Entity zombie = world.spawnEntity(new Location(world, 0, 64, 0), EntityType.ZOMBIE);
        Entity otherZombie = other.spawnEntity(new Location(other, 0, 64, 0), EntityType.ZOMBIE);

        assertThat(Entities.inWorld(world).toList()).containsExactly(zombie);
        assertThat(Entities.inWorld(other).toList()).containsExactly(otherZombie);
    }

    @Test
    void nearUsesSphereWorldAndDistanceOrder() {
        Entity near = world.spawnEntity(new Location(world, 1, 64, 0), EntityType.ZOMBIE);
        Entity mid = world.spawnEntity(new Location(world, 2, 64, 0), EntityType.SKELETON);
        Entity far = world.spawnEntity(new Location(world, 4, 64, 0), EntityType.ZOMBIE);
        World other = server.addSimpleWorld("other-entity-world");
        other.spawnEntity(new Location(other, 1, 64, 0), EntityType.ZOMBIE);

        assertThat(Entities.near(new Location(world, 0, 64, 0), 2.5).toList())
                .containsExactly(near, mid);
        assertThat(Entities.near(new Location(world, 0, 64, 0), 1).toList())
                .containsExactly(near);
        assertThat(Entities.near(new Location(world, 0, 64, 0), 3).toList())
                .doesNotContain(far);
    }

    @Test
    void nearIncludesPlayersAndHandlesRadiusZero() {
        PlayerMock player = server.addPlayer("NearPlayer");
        player.setLocation(new Location(world, 0, 64, 0));
        Entity atAnchor = world.spawnEntity(new Location(world, 0, 64, 0), EntityType.ZOMBIE);
        Entity away = world.spawnEntity(new Location(world, 0.01, 64, 0), EntityType.ZOMBIE);

        assertThat(Entities.near(new Location(world, 0, 64, 0), 0).toList())
                .containsExactlyInAnyOrder(player, atAnchor);
        assertThat(Entities.near(new Location(world, 0, 64, 0), 0).toList())
                .doesNotContain(away);
    }

    @Test
    void radiusZeroQueriesOnlyNearbyCandidatesAndRequiresAnExactPosition() {
        WorldMock queryWorld = spy(new WorldMock());
        queryWorld.setName("point-query");
        server.addWorld(queryWorld);
        Location anchor = new Location(queryWorld, 0, 64, 0);
        Entity exact = queryWorld.spawnEntity(anchor, EntityType.ZOMBIE);
        Entity almost = queryWorld.spawnEntity(anchor.clone().add(Double.MIN_VALUE, 0, 0), EntityType.ZOMBIE);
        doReturn(List.of(exact, almost)).when(queryWorld)
                .getNearbyEntities(any(Location.class), anyDouble(), anyDouble(), anyDouble());

        assertThat(Entities.near(anchor, 0).toList()).containsExactly(exact);
        verify(queryWorld, never()).getEntities();
        verify(queryWorld).getNearbyEntities(any(Location.class),
                doubleThat(extent -> extent > 0 && extent <= 1),
                doubleThat(extent -> extent > 0 && extent <= 1),
                doubleThat(extent -> extent > 0 && extent <= 1));
    }

    @Test
    void nearReadsEachCandidateLocationOnlyOnceAndBreaksTiesByUuid() {
        WorldMock queryWorld = spy(new WorldMock());
        queryWorld.setName("distance-order");
        server.addWorld(queryWorld);
        Entity later = positionedEntity(queryWorld, 1, new UUID(0, 2));
        Entity earlier = positionedEntity(queryWorld, -1, new UUID(0, 1));
        Entity far = positionedEntity(queryWorld, 2, new UUID(0, 0));
        doReturn(List.of(later, far, earlier)).when(queryWorld)
                .getNearbyEntities(any(Location.class), anyDouble(), anyDouble(), anyDouble());

        assertThat(Entities.near(new Location(queryWorld, 0, 64, 0), 3).toList())
                .containsExactly(earlier, later, far);
        verify(later).getLocation();
        verify(earlier).getLocation();
        verify(far).getLocation();
    }

    @ParameterizedTest
    @ValueSource(doubles = {2, Double.MIN_VALUE})
    void nearFindsPointEntitiesAtRoundedCandidateBounds(double radius) {
        WorldMock queryWorld = spy(new WorldMock());
        queryWorld.setName("point-boundary");
        server.addWorld(queryWorld);
        Location anchor = new Location(queryWorld, 1000, 64, 0);
        Entity onBoundary = positionedEntity(queryWorld, anchor.getX() + radius, new UUID(0, 1));
        Entity outsideRadius = positionedEntity(queryWorld, anchor.getX() + radius + 0.5, new UUID(0, 2));
        doAnswer(invocation -> {
            Location center = invocation.getArgument(0);
            double extent = invocation.getArgument(1);
            double upper = center.getX() + extent;
            return List.of(onBoundary, outsideRadius).stream().filter(entity -> entity.getLocation().getX() < upper).toList();
        }).when(queryWorld).getNearbyEntities(any(Location.class), anyDouble(), anyDouble(), anyDouble());

        assertThat(Entities.near(anchor, radius).toList()).containsExactly(onBoundary);
    }

    private static Entity positionedEntity(World world, double x, UUID uuid) {
        Entity entity = mock(Entity.class);
        when(entity.getWorld()).thenReturn(world);
        when(entity.getLocation()).thenReturn(new Location(world, x, 64, 0));
        when(entity.getUniqueId()).thenReturn(uuid);
        return entity;
    }

    @Test
    void typeSelectionIsLive() {
        LiveSelection<Entity> zombies = Entities.type(EntityType.ZOMBIE);
        assertThat(zombies.toList()).isEmpty();

        Entity zombie = world.spawnEntity(new Location(world, 0, 64, 0), EntityType.ZOMBIE);
        assertThat(zombies.toList()).containsExactly(zombie);

        zombie.remove();
        assertThat(zombies.toList()).isEmpty();
    }

    @Test
    void snapshotDoesNotSeeLaterEntities() {
        SnapshotSelection<Entity> snapshot = Entities.type(EntityType.ZOMBIE).snapshot();
        Entity zombie = world.spawnEntity(new Location(world, 0, 64, 0), EntityType.ZOMBIE);

        assertThat(snapshot.toList()).isEmpty();
        assertThat(Entities.type(EntityType.ZOMBIE).toList()).containsExactly(zombie);
    }

    @Test
    void handleResolvesAndRemovesTheEntity() {
        Entity zombie = world.spawnEntity(new Location(world, 0, 64, 0), EntityType.ZOMBIE);
        EntityHandle handle = Entities.of(zombie.getUniqueId());

        assertThat(handle.isPresent()).isTrue();
        assertThat(handle.toOptional()).contains(zombie);
        assertThat(handle.type().get()).isEqualTo(EntityType.ZOMBIE);
        assertThat(handle.location().get().getWorld()).isSameAs(world);
        assertThat(handle.isValid()).isTrue();

        AtomicInteger visits = new AtomicInteger();
        handle.ifPresent(ignored -> visits.incrementAndGet());
        assertThat(visits).hasValue(1);

        assertThat(handle.teleport(new Location(world, 4, 64, 4))).isTrue();
        assertThat(handle.location().get().getX()).isEqualTo(4);

        handle.remove();

        assertThat(handle.isPresent()).isFalse();
        assertThat(handle.isValid()).isFalse();
        assertThat(handle.toOptional()).isEmpty();
        assertThatCode(handle::type).doesNotThrowAnyException();
        assertThatThrownBy(() -> handle.type().get())
                .isInstanceOf(java.util.NoSuchElementException.class);
        assertThatThrownBy(handle::remove)
                .isInstanceOf(java.util.NoSuchElementException.class);

        handle.ifPresent(ignored -> visits.incrementAndGet());
        assertThat(visits).hasValue(1);
    }

    @Test
    void absentHandleIsSafeToQueryButRejectsActions() {
        EntityHandle handle = Entities.of(UUID.randomUUID());

        assertThat(handle.isPresent()).isFalse();
        assertThat(handle.isValid()).isFalse();
        assertThat(handle.toOptional()).isEmpty();
        assertThat(handle.type().toOptional()).isEmpty();
        assertThat(handle.location().toOptional()).isEmpty();
        assertThatThrownBy(() -> handle.teleport(new Location(world, 0, 64, 0)))
                .isInstanceOf(java.util.NoSuchElementException.class);
    }

    @Test
    void factoriesRejectNullArguments() {
        assertThatThrownBy(() -> Entities.near(null, 1))
                .isInstanceOf(NullPointerException.class)
                .hasMessage("location");
        assertThatThrownBy(() -> Entities.near(new Location(world, 0, 0, 0), -0.1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Entities.type(null))
                .isInstanceOf(NullPointerException.class)
                .hasMessage("type");
        assertThatThrownBy(() -> Entities.inWorld(null))
                .isInstanceOf(NullPointerException.class)
                .hasMessage("world");
        assertThatThrownBy(() -> Entities.of(null))
                .isInstanceOf(NullPointerException.class)
                .hasMessage("uuid");
    }
}
