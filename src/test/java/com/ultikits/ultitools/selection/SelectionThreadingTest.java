package com.ultikits.ultitools.selection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import com.ultikits.ultitools.utils.MockBukkitHelper;

@Timeout(30)
class SelectionThreadingTest {

    private ServerMock server;
    private World world;

    @BeforeEach
    void setUp() {
        MockBukkitHelper.ensureCleanState();
        server = MockBukkit.mock();
        world = server.addSimpleWorld("thread-world");
    }

    @AfterEach
    void tearDown() {
        MockBukkitHelper.safeUnmock();
    }

    @Test
    void liveTerminalOperationsRequireTheServerThread() {
        LiveSelection<Player> live = Players.online();

        assertThat(runOffThread(live::toList))
                .isInstanceOf(IllegalStateException.class);
        assertThat(runOffThread(live::count))
                .isInstanceOf(IllegalStateException.class);
        assertThat(runOffThread(live::exists))
                .isInstanceOf(IllegalStateException.class);
        assertThat(runOffThread(() -> live.forEach(Player::getName)))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void freezingALiveSelectionRequiresTheServerThread() {
        LiveSelection<Player> live = Players.online();

        assertThat(runOffThread(live::snapshot))
                .isInstanceOf(IllegalStateException.class);
        assertThat(runOffThread(live::first))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void snapshotOperationsWorkOffThread() {
        PlayerMock player = server.addPlayer("Snapshot");
        player.setLocation(new Location(world, 0, 64, 0));
        SnapshotSelection<Player> snapshot = Players.online().snapshot();

        assertThat(runOffThread(() -> assertThat(snapshot.toList()).containsExactly(player)))
                .isNull();
        assertThat(runOffThread(() -> assertThat(snapshot.count()).isEqualTo(1)))
                .isNull();
        assertThat(runOffThread(() -> assertThat(snapshot.first().get()).isSameAs(player)))
                .isNull();
        List<Player> visited = new ArrayList<>();
        assertThat(runOffThread(() -> snapshot.forEach(visited::add))).isNull();
        assertThat(visited).containsExactly(player);
    }

    @Test
    void factoriesAndEmptySelectionWorkOffThread() {
        assertThat(runOffThread(() -> {
            Selection<Player> live = Players.online();
            Selection<Player> empty = Selection.empty();
            assertThat(live).isNotNull();
            assertThat(empty.count()).isZero();
        })).isNull();

        UUID uuid = UUID.randomUUID();
        assertThat(runOffThread(() -> Players.of(uuid).uuid())).isNull();
        assertThat(runOffThread(() -> Entities.of(uuid).uuid())).isNull();
    }

    @Test
    void handleAccessRequiresTheServerThread() {
        PlayerMock player = server.addPlayer("Handle");
        player.setLocation(new Location(world, 0, 64, 0));
        PlayerHandle handle = Players.of(player.getUniqueId());

        assertThat(runOffThread(handle::isPresent))
                .isInstanceOf(IllegalStateException.class);
        assertThat(runOffThread(() -> handle.name().get()))
                .isInstanceOf(IllegalStateException.class);
        assertThat(runOffThread(() -> handle.health().set(10)))
                .isInstanceOf(IllegalStateException.class);
        assertThatCode(() -> handle.name()).doesNotThrowAnyException();
    }

    @Test
    void entityHandleResolutionAndMutationRequireTheServerThread() {
        Entity zombie = world.spawnEntity(new Location(world, 0, 64, 0), EntityType.ZOMBIE);
        UUID uuid = zombie.getUniqueId();
        EntityHandle handle = Entities.of(uuid);
        assertThat(handle.toOptional()).contains(zombie);
        assertThat(runOffThread(() -> {
            assertThat(handle.uuid()).isEqualTo(uuid);
            assertThat(handle.type()).isNotNull();
        })).isNull();

        assertThat(runOffThread(handle::isPresent))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Selection access must run on the server thread");
        assertThat(runOffThread(() -> handle.type().get()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Selection access must run on the server thread");
        assertThat(runOffThread(handle::remove))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Selection access must run on the server thread");
        assertThat(handle.toOptional()).contains(zombie);
    }

    @Test
    void liveSelectionFailsWithoutAServer() {
        MockBukkitHelper.safeUnmock();

        assertThatThrownBy(() -> Players.online().toList())
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Server is not running");
        server = MockBukkit.mock();
    }

    private static Throwable runOffThread(Runnable action) {
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            executor.submit(action).get(5, TimeUnit.SECONDS);
            return null;
        } catch (ExecutionException failure) {
            return failure.getCause();
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            throw new AssertionError("Off-thread action was interrupted", failure);
        } catch (TimeoutException failure) {
            throw new AssertionError("Off-thread action timed out", failure);
        } finally {
            executor.shutdownNow();
        }
    }
}
