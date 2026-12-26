package com.ultikits.ultitools.ui.container;

import static org.assertj.core.api.Assertions.assertThat;

import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.BindingMode;
import com.ultikits.ultitools.ui.CommitOutcome;
import com.ultikits.ultitools.ui.ContainerChange;
import com.ultikits.ultitools.ui.ContainerSpec.StorageGesture;
import com.ultikits.ultitools.ui.EndOutcome;
import com.ultikits.ultitools.ui.Gesture;
import com.ultikits.ultitools.ui.Grid;
import com.ultikits.ultitools.ui.GridSlot;
import com.ultikits.ultitools.ui.SlotContainer;
import com.ultikits.ultitools.ui.StoreAnswer;
import com.ultikits.ultitools.ui.TransferKind;
import com.ultikits.ultitools.ui.ViewerItems;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

/** What the container keeps and what it gives back always add up to what was there. */
@Timeout(60)
class ContributionConservationTest extends FrameworkContainerTestSupport {
    private static final int SIZE = 4;
    private static final int ROUNDS = 100;
    private final List<PlayerMock> players = new ArrayList<>();
    private final List<ViewerItems> sides = new ArrayList<>();
    private final List<ContainerChange> changes = new ArrayList<>();
    private List<ItemStack> kinds;

    @BeforeEach void addPlayers() {
        players.add(viewer);
        players.add(server.addPlayer("SecondContributor"));
        players.add(server.addPlayer("ThirdContributor"));
        ItemStack named = new ItemStack(Material.ENDER_PEARL); // Stacks to 16.
        named.editMeta(meta -> meta.displayName(Component.text("Named")));
        kinds = List.of(stone(1), new ItemStack(Material.ENDER_PEARL), named);
    }

    @Test void movingTheBaselineWithinTheContainerRefundsNothing() {
        assertRearranged(GridSlot.ofIndex(1));
        assertRearranged(FIRST);
    }

    private void assertRearranged(GridSlot target) {
        List<ItemStack> baseline = List.of(stone(5), ItemStack.empty());
        SlotContainer container = service.container(committed(2, snapshot ->
                CompletableFuture.completedFuture(StoreAnswer.refused(baseline))).baseline(baseline).build());
        ViewerItems side = side();
        assertThat(containers.engine().apply(grid(container), viewer, side, new Gesture.Pickup(FIRST, false))).isTrue();
        assertThat(containers.engine().apply(grid(container), viewer, side, new Gesture.Place(target, false))).isTrue();
        assertThat(container.changes().putIn()).containsExactly(stone(5));
        assertThat(container.changes().takenOut()).containsExactly(stone(5));

        var result = container.commit();
        fixture.advanceTicks(3);

        assertThat(completed(result)).isEqualTo(CommitOutcome.REFUSED);
        assertThat(container.contents()).isEqualTo(baseline);
        assertThat(received(viewer, stone(1))).isZero();
        assertThat(undelivered).isEmpty();
    }

    @ParameterizedTest @ValueSource(longs = {1950, 7101, 20261225}) void refusedCommitsConserveEveryRandomSequence(long seed) {
        Random random = new Random(seed);
        int refunding = 0;
        int withdrawn = 0;
        for (int round = 0; round < ROUNDS; round++) {
            AtomicReference<StoreAnswer> answer = new AtomicReference<>(StoreAnswer.written());
            SlotContainer container = service.container(committed(SIZE, snapshot ->
                    CompletableFuture.completedFuture(answer.get())).baseline(randomBaseline(random))
                    .allowGestures(StorageGesture.values()).onChange(changes::add).build());
            equipPlayers(random);
            if (random.nextBoolean()) {
                play(container, random);
                var saved = container.commit();
                fixture.advanceTicks(3);
                assertThat(completed(saved)).isIn(CommitOutcome.WRITTEN, CommitOutcome.UNCHANGED);
                assertThat(players).allSatisfy(player -> assertThat(kinds).allSatisfy(kind ->
                        assertThat(received(player, kind)).isZero()));
            }
            List<ItemStack> baseline = container.contents();
            answer.set(StoreAnswer.refused(baseline));
            play(container, random);
            List<ItemStack> before = container.contents();

            var result = container.commit();
            fixture.advanceTicks(3);

            assertThat(completed(result)).isIn(CommitOutcome.REFUSED, CommitOutcome.UNCHANGED);
            for (ItemStack kind : kinds) {
                int net = count(before, kind) - count(baseline, kind);
                assertThat(assertRefunds(round, kind)).as("round %d %s", round, kind).isEqualTo(Math.max(0, net));
                if (net > 0) { refunding++; }
                if (net < 0) { withdrawn++; }
            }
            assertThat(undelivered).isEmpty();
        }
        assertThat(refunding).isPositive();
        assertThat(withdrawn).isPositive();
    }

    @ParameterizedTest @ValueSource(longs = {1950, 7101, 20261225}) void returningEndsConserveEveryRandomSequence(long seed) {
        Random random = new Random(seed);
        for (int round = 0; round < ROUNDS; round++) {
            undelivered.clear();
            SlotContainer container = service.container(returning(SIZE).baseline(randomBaseline(random))
                    .allowGestures(StorageGesture.values()).onChange(changes::add).build());
            equipPlayers(random);
            play(container, random);
            List<ItemStack> before = container.contents();

            var result = container.end();
            fixture.advanceTicks(3);

            assertThat(completed(result)).isEqualTo(EndOutcome.RETURNED);
            List<ItemStack> unattributed = undelivered.getOrDefault(new UUID(0, 0), List.of());
            for (ItemStack kind : kinds) {
                assertThat(assertRefunds(round, kind) + count(unattributed, kind))
                        .as("round %d %s", round, kind).isEqualTo(count(before, kind));
            }
        }
    }

    /** Checks each player against their own net transfers and returns what all of them received. */
    private int assertRefunds(int round, ItemStack kind) {
        int total = 0;
        for (PlayerMock player : players) {
            int net = changes.stream().filter(change -> change.viewer().equals(player) && change.item().isSimilar(kind))
                    .mapToInt(change -> change.kind() == TransferKind.PUT_IN ? change.amount() : -change.amount()).sum();
            int received = received(player, kind);
            assertThat(received).as("round %d %s %s", round, player.getName(), kind).isBetween(0, Math.max(0, net));
            total += received;
        }
        return total;
    }

    private void equipPlayers(Random random) {
        sides.clear();
        for (PlayerMock player : players) {
            player.getInventory().clear();
            ViewerItems side = side();
            side.cursor(randomStack(random));
            for (int index = 0; index < 4; index++) { side.slot(index, randomStack(random)); }
            sides.add(side);
        }
    }

    /** Lets the players use every gesture on the shared container and records only these changes. */
    private void play(SlotContainer container, Random random) {
        changes.clear();
        Grid grid = Grid.builder(Text.plain("Shared"), 1).bindRange(0, 0, SIZE, container, 0, BindingMode.EDITABLE).build();
        int steps = 1 + random.nextInt(24);
        for (int step = 0; step < steps; step++) {
            int actor = random.nextInt(players.size());
            containers.engine().apply(grid, players.get(actor), sides.get(actor), gesture(random));
        }
    }

    private static Gesture gesture(Random random) {
        GridSlot slot = GridSlot.ofIndex(random.nextInt(SIZE));
        return switch (random.nextInt(10)) {
            case 0 -> new Gesture.Pickup(slot, random.nextBoolean());
            case 1 -> new Gesture.Place(slot, random.nextBoolean());
            case 2 -> new Gesture.SwapWithCursor(slot);
            case 3 -> new Gesture.HotbarSwap(slot, random.nextInt(4));
            case 4 -> new Gesture.QuickMoveOut(slot);
            case 5 -> new Gesture.QuickMoveIn(random.nextInt(4));
            case 6 -> new Gesture.Spread(Set.of(slot, GridSlot.ofIndex((slot.index() + 1) % SIZE)), random.nextBoolean());
            case 7 -> new Gesture.OffhandSwap(slot);
            case 8 -> new Gesture.CrossDrag(Set.of(slot), Set.of(random.nextInt(4)), random.nextBoolean());
            default -> new Gesture.CollectToCursor(slot);
        };
    }

    private List<ItemStack> randomBaseline(Random random) {
        List<ItemStack> items = new ArrayList<>();
        for (int index = 0; index < SIZE; index++) { items.add(randomStack(random)); }
        return List.copyOf(items);
    }
    private ItemStack randomStack(Random random) {
        int amount = random.nextInt(12);
        return amount < 4 ? ItemStack.empty() : kinds.get(random.nextInt(kinds.size())).asQuantity(amount);
    }
    private static int received(PlayerMock player, ItemStack kind) {
        return count(Arrays.asList(player.getInventory().getStorageContents()), kind);
    }
    private static int count(List<ItemStack> items, ItemStack kind) {
        return items.stream().filter(item -> item != null && item.isSimilar(kind)).mapToInt(ItemStack::getAmount).sum();
    }
}
