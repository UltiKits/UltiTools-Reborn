package com.ultikits.ultitools.selection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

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
