package com.ultikits.ultitools.selection;

import static org.assertj.core.api.Assertions.assertThat;

import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.World;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import com.ultikits.ultitools.utils.MockBukkitHelper;

class LiveAndSnapshotSelectionTest {

    private ServerMock server;
    private World world;

    @BeforeEach
    void setUp() {
        MockBukkitHelper.ensureCleanState();
        server = MockBukkit.mock();
        world = server.addSimpleWorld("live-world");
    }

    @AfterEach
    void tearDown() {
        MockBukkitHelper.safeUnmock();
    }

    @Test
    void liveSelectionSeesLaterPlayers() {
        PlayerMock first = addPlayer("First");

        LiveSelection<Player> live = Players.online();
        assertThat(live.toList()).containsExactly(first);

        PlayerMock second = addPlayer("Second");
        assertThat(live.toList()).containsExactly(first, second);
    }

    @Test
    void snapshotDoesNotSeeLaterPlayers() {
        PlayerMock first = addPlayer("First");
        SnapshotSelection<Player> snapshot = Players.online().snapshot();

        addPlayer("Second");

        assertThat(snapshot.toList()).containsExactly(first);
        assertThat(Players.online().toList()).hasSize(2);
    }

    @Test
    void firstFreezesTheCurrentFirstElement() {
        PlayerMock alice = addPlayer("Alice");
        addPlayer("Bob");

        SingleSelection<Player> first = Players.online().first();
        assertThat(first.get()).isSameAs(alice);

        addPlayer("Aaron");
        alice.disconnect();

        assertThat(first.isPresent()).isTrue();
        assertThat(first.get()).isSameAs(alice);
        assertThat(Players.online().first().get().getName()).isEqualTo("Aaron");
    }

    @Test
    void firstOnLiveSelectionUsesTheWholePipeline() {
        addPlayer("Alice");
        PlayerMock bob = addPlayer("Bob");
        addPlayer("Carol");

        SingleSelection<Player> first = Players.online()
                .filter(player -> !player.getName().equals("Alice"))
                .first();

        assertThat(first.get()).isSameAs(bob);
    }

    @Test
    void snapshotKeepsTheElementOrder() {
        PlayerMock alice = addPlayer("Alice");
        PlayerMock bob = addPlayer("Bob");

        assertThat(Players.online().snapshot().toList()).containsExactly(alice, bob);
        assertThat(Players.online().snapshot().first().get()).isSameAs(alice);
    }

    @Test
    void snapshotOperationsArePurelyLocal() {
        PlayerMock player = addPlayer("Local");
        SnapshotSelection<Player> snapshot = Players.online().snapshot();

        assertThat(snapshot.filter(candidate -> candidate == player).count()).isEqualTo(1);
        assertThat(snapshot.limit(0).count()).isZero();
        assertThat(snapshot.snapshot()).isSameAs(snapshot);
    }

    private PlayerMock addPlayer(String name) {
        PlayerMock player = server.addPlayer(name);
        player.setLocation(new Location(world, 0, 64, 0));
        return player;
    }
}
