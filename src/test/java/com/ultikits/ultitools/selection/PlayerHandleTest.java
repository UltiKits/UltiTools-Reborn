package com.ultikits.ultitools.selection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.NoSuchElementException;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import org.bukkit.Location;
import org.bukkit.World;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import com.ultikits.ultitools.utils.MockBukkitHelper;

class PlayerHandleTest {

    private ServerMock server;
    private World world;

    @BeforeEach
    void setUp() {
        MockBukkitHelper.ensureCleanState();
        server = MockBukkit.mock();
        world = server.addSimpleWorld("handle-world");
    }

    @AfterEach
    void tearDown() {
        MockBukkitHelper.safeUnmock();
    }

    @Test
    void handleExposesNameHealthAndLocation() {
        PlayerMock player = server.addPlayer("Handle");
        player.setLocation(new Location(world, 1.5, 65, -2.5));
        PlayerHandle handle = Players.of(player.getUniqueId());

        assertThat(handle.name().get()).isEqualTo("Handle");
        assertThat(handle.name().toOptional()).contains("Handle");
        assertThat(handle.health().get()).isEqualTo(player.getHealth());
        assertThat(handle.location().get()).isEqualTo(player.getLocation());
        assertThat(handle.toOptional()).contains(player);
    }

    @Test
    void healthWritesThroughToThePlayer() {
        PlayerMock player = server.addPlayer("Health");
        player.setLocation(new Location(world, 0, 64, 0));
        PlayerHandle handle = Players.of(player.getUniqueId());

        handle.health().set(10);
        assertThat(player.getHealth()).isEqualTo(10);
        assertThat(handle.health().get()).isEqualTo(10);

        handle.health().set(20);
        assertThat(handle.health().get()).isEqualTo(20);
    }

    @Test
    void locationReadsAreDefensiveCopies() {
        PlayerMock player = server.addPlayer("Location");
        player.setLocation(new Location(world, 1, 64, 2));
        PlayerHandle handle = Players.of(player.getUniqueId());

        Location first = handle.location().get();
        first.setX(100);

        assertThat(handle.location().get().getX()).isEqualTo(1);
    }

    @Test
    void teleportWritesThroughToThePlayer() {
        PlayerMock player = server.addPlayer("Teleport");
        player.setLocation(new Location(world, 0, 64, 0));
        PlayerHandle handle = Players.of(player.getUniqueId());

        boolean moved = handle.teleport(new Location(world, 10, 64, 10));

        assertThat(moved).isTrue();
        assertThat(player.getLocation().getX()).isEqualTo(10);
        assertThat(handle.location().get().getZ()).isEqualTo(10);
    }

    @Test
    void ifPresentOnlyRunsForOnlinePlayers() {
        PlayerMock player = server.addPlayer("Present");
        player.setLocation(new Location(world, 0, 64, 0));
        PlayerHandle handle = Players.of(player.getUniqueId());
        AtomicInteger visits = new AtomicInteger();

        handle.ifPresent(ignored -> visits.incrementAndGet());
        assertThat(visits).hasValue(1);

        player.disconnect();
        handle.ifPresent(ignored -> visits.incrementAndGet());

        assertThat(visits).hasValue(1);
        assertThat(handle.isPresent()).isFalse();
    }

    @Test
    void absentHandleRejectsPropertyAccessAndActions() {
        PlayerHandle handle = Players.of(UUID.randomUUID());

        assertThat(handle.isPresent()).isFalse();
        assertThat(handle.toOptional()).isEmpty();
        assertThat(handle.name().isPresent()).isFalse();
        assertThat(handle.name().toOptional()).isEmpty();
        assertThat(handle.health().isPresent()).isFalse();
        assertThat(handle.health().toOptional()).isEmpty();
        assertThat(handle.location().isPresent()).isFalse();
        assertThat(handle.location().toOptional()).isEmpty();

        assertThatThrownBy(() -> handle.name().get())
                .isInstanceOf(NoSuchElementException.class);
        assertThatThrownBy(() -> handle.health().get())
                .isInstanceOf(NoSuchElementException.class);
        assertThatThrownBy(() -> handle.health().set(10))
                .isInstanceOf(NoSuchElementException.class);
        assertThatThrownBy(() -> handle.location().get())
                .isInstanceOf(NoSuchElementException.class);
        assertThatThrownBy(() -> handle.teleport(new Location(world, 0, 64, 0)))
                .isInstanceOf(NoSuchElementException.class);
        assertThatCode(() -> handle.name()).doesNotThrowAnyException();
    }

    @Test
    void invalidArgumentsAreRejectedBeforeTheServerIsTouched() {
        PlayerMock player = server.addPlayer("Arguments");
        player.setLocation(new Location(world, 0, 64, 0));
        PlayerHandle handle = Players.of(player.getUniqueId());

        assertThatThrownBy(() -> handle.health().set(Double.NaN))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> handle.health().set(Double.POSITIVE_INFINITY))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> handle.teleport(null))
                .isInstanceOf(NullPointerException.class)
                .hasMessage("destination");
        assertThatThrownBy(() -> handle.teleport(new Location(null, 0, 64, 0)))
                .isInstanceOf(NullPointerException.class)
                .hasMessage("destination.world");
        assertThatThrownBy(() -> handle.ifPresent(null))
                .isInstanceOf(NullPointerException.class)
                .hasMessage("action");
    }
}
