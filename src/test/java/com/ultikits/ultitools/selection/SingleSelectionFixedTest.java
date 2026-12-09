package com.ultikits.ultitools.selection;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import com.ultikits.ultitools.utils.MockBukkitHelper;

/** A single selection is fixed when it is created, including after filter and limit. */
@Timeout(30)
class SingleSelectionFixedTest {

    private ServerMock server;
    private World world;

    @BeforeEach
    void setUp() {
        MockBukkitHelper.ensureCleanState();
        server = MockBukkit.mock();
        world = server.addSimpleWorld("single-world");
    }

    @AfterEach
    void tearDown() {
        MockBukkitHelper.safeUnmock();
    }

    @Test
    void orElseAcceptsANullFallback() {
        PlayerMock player = server.addPlayer("Fallback");

        assertThat(Players.online().first().orElse(null)).isSameAs(player);
        assertThat(Selection.<Player>empty().first().orElse(null)).isNull();
    }

    @Test
    void filterResultDoesNotChangeWhenStateChangesLater() {
        PlayerMock player = addPlayer("Fixed");
        AtomicBoolean passes = new AtomicBoolean(true);

        SingleSelection<Player> filtered = Players.online().first().filter(p -> passes.get());
        passes.set(false);

        assertThat(filtered.isPresent()).isTrue();
        assertThat(filtered.get()).isSameAs(player);
        assertThat(filtered.toList()).containsExactly(player);
        assertThat(filtered.count()).isEqualTo(1);
    }

    @Test
    void filterThatRejectsStaysEmptyWhenStateChangesLater() {
        addPlayer("Rejected");
        AtomicBoolean passes = new AtomicBoolean(false);

        SingleSelection<Player> filtered = Players.online().first().filter(p -> passes.get());
        passes.set(true);

        assertThat(filtered.isPresent()).isFalse();
        assertThat(filtered.toOptional()).isEmpty();
        assertThat(filtered.count()).isZero();
    }

    @Test
    void filterEvaluatesThePredicateOnceAtTheCall() {
        addPlayer("Counted");
        AtomicInteger calls = new AtomicInteger();

        SingleSelection<Player> filtered = Players.online().first().filter(p -> {
            calls.incrementAndGet();
            return true;
        });
        assertThat(calls.get()).isEqualTo(1);

        filtered.isPresent();
        filtered.get();
        filtered.toOptional();
        filtered.toList();
        filtered.count();
        filtered.exists();
        filtered.forEach(p -> { });

        assertThat(calls.get()).isEqualTo(1);
    }

    @Test
    void readingAFilteredSingleSelectionOffThreadDoesNotCallThePredicate() throws Exception {
        PlayerMock player = addPlayer("Async");
        long callerThreadId = Thread.currentThread().threadId();
        AtomicInteger offThreadCalls = new AtomicInteger();

        SingleSelection<Player> filtered = Players.online().first().filter(p -> {
            if (Thread.currentThread().threadId() != callerThreadId) {
                offThreadCalls.incrementAndGet();
            }
            return true;
        });

        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<Player> read = executor.submit(() -> {
                assertThat(filtered.isPresent()).isTrue();
                return filtered.get();
            });
            assertThat(read.get(10, TimeUnit.SECONDS)).isSameAs(player);
        } finally {
            executor.shutdownNow();
        }
        assertThat(offThreadCalls.get()).isZero();
    }

    @Test
    void limitIsFixedAtTheCall() {
        PlayerMock player = addPlayer("Limited");
        SingleSelection<Player> single = Players.online().first();

        assertThat(single.limit(1)).isSameAs(single);
        assertThat(single.limit(5).get()).isSameAs(player);
        assertThat(single.limit(0).isPresent()).isFalse();
    }

    @Test
    void filterThatPassesReturnsThisSelection() {
        addPlayer("Same");
        SingleSelection<Player> single = Players.online().first();

        assertThat(single.filter(p -> true)).isSameAs(single);
    }

    private PlayerMock addPlayer(String name) {
        PlayerMock player = server.addPlayer(name);
        player.setLocation(new Location(world, 0, 64, 0));
        return player;
    }
}
