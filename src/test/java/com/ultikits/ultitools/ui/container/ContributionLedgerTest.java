package com.ultikits.ultitools.ui.container;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ultikits.ultitools.ui.ContainerChanges;
import com.ultikits.ultitools.utils.MockBukkitHelper;
import java.lang.reflect.Field;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.mockbukkit.mockbukkit.MockBukkit;

@Timeout(10)
class ContributionLedgerTest {
    private final UUID first = new UUID(0, 1);
    private final UUID second = new UUID(0, 2);
    private final UUID third = new UUID(0, 3);
    @BeforeEach void setUp() { MockBukkitHelper.ensureCleanState(); MockBukkit.mock(); }
    @AfterEach void tearDown() { MockBukkitHelper.safeUnmock(); }

    @Test void takingConsumesOwnThenOldestOtherThenBaseline() {
        ContributionLedger ledger = new ContributionLedger();
        ledger.put(first, stone(3));
        ledger.put(second, stone(4));
        ledger.put(first, stone(2));
        ledger.take(second, stone(1), 5);
        assertThat(ledger.snapshot().putInBy()).containsOnlyKeys(first);
        assertThat(ledger.snapshot().putInBy().get(first)).containsExactly(stone(4));
        ledger.take(third, stone(1), 6);
        assertThat(ledger.snapshot().putIn()).isEmpty();
        assertThat(ledger.snapshot().takenOut()).containsExactly(stone(2));
    }
    @Test void puttingTheBaselineBackCreditsOnlyTheExcess() {
        ContributionLedger ledger = new ContributionLedger();
        ledger.take(first, stone(5), 5);
        ledger.put(first, stone(2));
        ContributionLedger staged = ledger.copy();
        staged.put(first, stone(4));
        assertThat(staged.snapshot().putInBy()).containsOnlyKeys(first);
        assertThat(staged.snapshot().putInBy().get(first)).containsExactly(stone(1));
        assertThat(ledger.snapshot().putInBy()).isEmpty();
    }
    @Test void anotherPlayersPutInRestoresTheBaselineUntilTheTakerPutsItBack() {
        ContributionLedger ledger = new ContributionLedger();
        ledger.take(first, stone(5), 5);
        ledger.put(second, stone(5));
        assertThat(ledger.snapshot().putInBy()).isEmpty();
        ledger.put(first, stone(5));
        assertThat(ledger.snapshot().putInBy()).containsOnlyKeys(second);
        assertThat(ledger.snapshot().putInBy().get(second)).containsExactly(stone(5));
    }
    @Test void puttingBackAnotherPlayersItemsRestoresThatPlayersCredit() {
        ContributionLedger ledger = new ContributionLedger();
        ledger.put(first, stone(5));
        ledger.take(second, stone(5), 5);
        ledger.put(second, stone(5));
        assertThat(ledger.snapshot().putInBy()).containsOnlyKeys(first);
        assertThat(ledger.snapshot().putInBy().get(first)).containsExactly(stone(5));
        assertThat(ledger.snapshot().takenOut()).isEmpty();
    }
    @Test void snapshotsAreIndependentImmutableAndMergedBySimilarity() {
        ContributionLedger ledger = new ContributionLedger();
        ItemStack contributed = stone(3);
        ledger.put(first, contributed);
        contributed.setAmount(1);
        ledger.put(first, stone(2));
        ledger.put(second, new ItemStack(Material.DIRT, 4));
        ledger.put(first, ItemStack.empty());
        ContainerChanges changes = ledger.snapshot();
        changes.putIn().getFirst().setAmount(1);
        changes.putInBy().get(first).getFirst().setAmount(1);
        assertThat(changes.isEmpty()).isFalse();
        assertThat(changes.putIn()).containsExactly(stone(5), new ItemStack(Material.DIRT, 4));
        assertThat(changes.putInBy().get(first)).containsExactly(stone(5));
        assertThatThrownBy(() -> changes.putInBy().clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> changes.putIn().clear()).isInstanceOf(UnsupportedOperationException.class);
        ledger.clear();
        assertThat(ledger.snapshot().isEmpty()).isTrue();
        assertThat(changes.putIn()).hasSize(2);
    }
    @Test void takingBaselineAndReplacingItStillCountsAsAWrite() {
        ContributionLedger ledger = new ContributionLedger();
        ledger.take(first, stone(8), 8);
        ledger.put(first, stone(8));
        assertThat(ledger.snapshot().putIn()).containsExactly(stone(8));
        assertThat(ledger.snapshot().takenOut()).containsExactly(stone(8));
        assertThat(ledger.snapshot().isEmpty()).isFalse();
        ledger.take(first, new ItemStack(Material.DIRT, 2), 2);
        assertThat(ledger.snapshot().takenOut()).isEqualTo(List.of(stone(8), new ItemStack(Material.DIRT, 2)));
    }
    @Test void passingItemsBetweenTwoPlayersDoesNotGrowTheRecords() throws ReflectiveOperationException {
        ContributionLedger ledger = new ContributionLedger();
        for (int pass = 0; pass < 2000; pass++) {
            ledger.put(first, stone(1));
            ledger.take(second, stone(1), 1);
            assertThat(records(ledger)).as("pass %d", pass).isLessThanOrEqualTo(2);
        }
        assertThat(ledger.snapshot().isEmpty()).isTrue();
        assertThat(ledger.snapshot().putInBy()).isEmpty();
        ledger.put(second, stone(2003));
        assertThat(ledger.snapshot().putInBy().get(first)).containsExactly(stone(2000));
        assertThat(ledger.snapshot().putInBy().get(second)).containsExactly(stone(3));
    }
    @Test void itemsOfTwoPlayersPassedToAThirdKeepTheirContributors() {
        ContributionLedger ledger = new ContributionLedger();
        for (int pass = 0; pass < 1000; pass++) {
            ledger.put(first, stone(1));
            ledger.take(third, stone(1), 1);
            ledger.put(second, stone(2));
            ledger.take(third, stone(2), 2);
        }
        assertThat(ledger.snapshot().putInBy()).isEmpty();
        ledger.put(third, stone(2));
        assertThat(ledger.snapshot().putInBy()).containsOnlyKeys(second);
        ledger.put(third, stone(1));
        assertThat(ledger.snapshot().putInBy().get(first)).containsExactly(stone(1));
        ledger.put(third, stone(3000));
        assertThat(ledger.snapshot().putInBy().get(first)).containsExactly(stone(1000));
        assertThat(ledger.snapshot().putInBy().get(second)).containsExactly(stone(2000));
        assertThat(ledger.snapshot().putInBy().get(third)).containsExactly(stone(3));
        assertThat(ledger.snapshot().putIn()).containsExactly(stone(3003));
    }
    @Test void movingItemsWithinTheContainerDoesNotGrowTheRecords() throws ReflectiveOperationException {
        ContributionLedger ledger = new ContributionLedger();
        ItemStack dirt = new ItemStack(Material.DIRT, 5);
        ledger.put(second, dirt);
        for (int pass = 0; pass < 2000; pass++) {
            UUID player = pass % 3 == 0 ? second : first;
            ledger.take(player, stone(5), 5);
            ledger.take(player, dirt, 5);
            ledger.put(player, dirt);
            ledger.put(player, stone(5));
            assertThat(records(ledger)).as("pass %d", pass).isLessThanOrEqualTo(8);
        }
        assertThat(ledger.snapshot().putInBy()).containsOnlyKeys(second);
        assertThat(ledger.snapshot().putInBy().get(second)).containsExactly(dirt);
    }
    @Test void takingStillReducesTheOldestPutInsOfAnyPlayer() {
        ContributionLedger ledger = new ContributionLedger();
        ledger.put(first, stone(1));
        ledger.put(second, stone(3));
        ledger.put(first, stone(3));
        ledger.take(third, stone(1), 1);
        ledger.take(third, stone(2), 2);
        assertThat(ledger.snapshot().putInBy().get(first)).containsExactly(stone(3));
        assertThat(ledger.snapshot().putInBy().get(second)).containsExactly(stone(1));
    }
    /** Every record the ledger holds, whatever lists it uses. */
    @SuppressWarnings("PMD.AvoidAccessibilityAlteration") // Counts the private lists, whatever they are called.
    private static int records(ContributionLedger ledger) throws ReflectiveOperationException {
        int total = 0;
        for (Field field : ContributionLedger.class.getDeclaredFields()) {
            field.setAccessible(true);
            if (field.get(ledger) instanceof Collection<?> records) { total += records.size(); }
        }
        return total;
    }
    private static ItemStack stone(int amount) { return new ItemStack(Material.STONE, amount); }
}
