package com.ultikits.ultitools.ui.container;

import static com.ultikits.ultitools.ui.ContainerSpec.StorageGesture.COLLECT_TO_CURSOR;
import static com.ultikits.ultitools.ui.ContainerSpec.StorageGesture.CROSS_DRAG;
import static com.ultikits.ultitools.ui.ContainerSpec.StorageGesture.OFFHAND_SWAP;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.spy;

import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.BindingMode;
import com.ultikits.ultitools.ui.ContainerChange;
import com.ultikits.ultitools.ui.ContainerChanges;
import com.ultikits.ultitools.ui.ContainerSpec;
import com.ultikits.ultitools.ui.ContainerState;
import com.ultikits.ultitools.ui.EndOutcome;
import com.ultikits.ultitools.ui.Gesture;
import com.ultikits.ultitools.ui.Grid;
import com.ultikits.ultitools.ui.GridSlot;
import com.ultikits.ultitools.ui.SlotContainer;
import com.ultikits.ultitools.ui.TransferDecision;
import com.ultikits.ultitools.ui.TransferKind;
import com.ultikits.ultitools.ui.ViewerItems;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.atomic.AtomicReference;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class StorageGestureConservationTest extends FrameworkContainerTestSupport {
    private static final GridSlot SECOND = GridSlot.ofIndex(1);
    private ViewerItems items;
    private final List<ContainerChange> changes = new ArrayList<>();

    @BeforeEach void setUpSide() { items = side(); }

    @Test void builderIsDefaultOffAndBuiltSpecsDoNotTrackBuilderChanges() {
        ContainerSpec.Builder builder = returning(1);
        assertThat(builder.build().storageGestures()).isEmpty();
        ContainerSpec collect = builder.allowGestures(COLLECT_TO_CURSOR).build();
        assertThat(builder.allowGestures(OFFHAND_SWAP).build().storageGestures())
                .containsExactlyInAnyOrder(COLLECT_TO_CURSOR, OFFHAND_SWAP);
        assertThat(collect.storageGestures()).containsExactly(COLLECT_TO_CURSOR);
        assertThatIllegalArgumentException().isThrownBy(() -> ContainerSpec.template(1).allowGestures(CROSS_DRAG).build());
    }

    @Test void collectUsesBothAreasOfAFullInventoryAndStopsAtTheCursorLimit() {
        SlotContainer box = box(COLLECT_TO_CURSOR, stone(3), stone(64));
        fillPlayerWithDirt();
        items.slot(9, stone(10));
        items.cursor(stone(58));

        assertThat(apply(box, new Gesture.CollectToCursor(null))).isTrue();
        assertThat(items.cursor()).isEqualTo(stone(64));
        assertThat(items.slot(9)).isEqualTo(stone(7));
        assertThat(items.slot(10)).isEqualTo(new ItemStack(Material.DIRT, 64));
        assertThat(box.contents()).containsExactly(ItemStack.empty(), stone(64));
        assertThat(changes).extracting(ContainerChange::kind).containsExactly(TransferKind.TAKE_OUT);
        assertThat(apply(box, new Gesture.CollectToCursor(FIRST))).isFalse();
    }

    @Test void collectDoesNotRestoreContainerAfterCursorWasWritten() {
        SlotContainer box = service.container(returning(1).allowGestures(COLLECT_TO_CURSOR)
                .initial(viewer.getUniqueId(), List.of(stone(8))).build());
        items.cursor(stone(1));
        ViewerItems throwingItems = spy(items);
        var failure = new IllegalStateException("Storage setter failed");
        doThrow(failure).when(throwingItems).slot(eq(0), any(ItemStack.class));

        assertThatThrownBy(() -> containers.engine().apply(grid(box), viewer, throwingItems,
                new Gesture.CollectToCursor(FIRST))).isSameAs(failure);

        assertThat(throwingItems.cursor()).isEqualTo(stone(9));
        assertThat(box.get(0).isEmpty()).isTrue();
        assertThat(box.changes().isEmpty()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void laterCollectRefusalRevertsEarlierContainerAndPlayerCandidates(boolean partial) {
        AtomicReference<SlotContainer> inspected = new AtomicReference<>();
        List<Integer> seen = new ArrayList<>();
        SlotContainer box = service.container(returning(2).initial(viewer.getUniqueId(), List.of(stone(3), stone(64)))
                .allowGestures(COLLECT_TO_CURSOR).onChange(changes::add).policy(request -> {
                    seen.add(request.index());
                    if (request.index() == 0) { return TransferDecision.allow(); }
                    assertThat(inspected.get().get(0).isEmpty()).isTrue();
                    assertThat(items.slot(9)).isEqualTo(stone(1));
                    return partial ? TransferDecision.allowAtMost(1) : TransferDecision.refuse();
                }).build());
        inspected.set(box);
        items.cursor(stone(58));
        items.slot(9, stone(1));
        ContainerChanges before = box.changes();

        assertThat(apply(box, new Gesture.CollectToCursor(FIRST))).isFalse();
        assertThat(seen).containsExactly(0, 1);
        assertThat(box.contents()).containsExactly(stone(3), stone(64));
        assertLedger(box, before);
        assertThat(changes).isEmpty();
        assertThat(items.slot(9)).isEqualTo(stone(1));
        assertThat(items.cursor()).isEqualTo(stone(58));
    }

    @Test void collectCannotSpendTheSameContributionTwice() {
        AtomicReference<SlotContainer> inspected = new AtomicReference<>();
        List<Integer> observedLimits = new ArrayList<>();
        var contributor = server.addPlayer("OtherContributor");
        SlotContainer box = service.container(returning(2)
                .initial(viewer.getUniqueId(), List.of(stone(5), ItemStack.empty()))
                .allowGestures(COLLECT_TO_CURSOR).onChange(changes::add).policy(request -> {
                    if (request.kind() != TransferKind.TAKE_OUT) { return TransferDecision.allow(); }
                    int net = inspected.get().changes().putInBy().getOrDefault(request.viewer().getUniqueId(), List.of())
                            .stream().mapToInt(ItemStack::getAmount).sum();
                    observedLimits.add(net);
                    return TransferDecision.allowAtMost(net);
                }).build());
        inspected.set(box);
        ViewerItems contributorItems = side();
        contributorItems.cursor(stone(5));
        assertThat(containers.engine().apply(grid(box), contributor, contributorItems, new Gesture.Place(SECOND, false)))
                .isTrue();
        changes.clear();
        ContainerChanges before = box.changes();
        assertThat(before.putInBy()).containsEntry(viewer.getUniqueId(), List.of(stone(5)))
                .containsEntry(contributor.getUniqueId(), List.of(stone(5)));
        items.cursor(stone(1));
        items.slot(9, stone(2));

        assertThat(apply(box, new Gesture.CollectToCursor(null))).isFalse();

        assertThat(observedLimits).containsExactly(5, 0);
        assertThat(box.contents()).containsExactly(stone(5), stone(5));
        assertThat(items.cursor()).isEqualTo(stone(1));
        assertThat(items.slot(9)).isEqualTo(stone(2));
        assertLedger(box, before);
        assertThat(changes).isEmpty();
    }

    @Test void offhandSwapUsesOnlyItsTwoEndpointsEvenWithFullStorageAndAtTheStackLimit() {
        SlotContainer box = box(OFFHAND_SWAP, stone(64));
        fillPlayerWithDirt();
        ItemStack offhand = new ItemStack(Material.SHIELD);
        viewer.getInventory().setItemInOffHand(offhand);
        items.cursor(stone(4));

        assertThat(apply(box, new Gesture.OffhandSwap(FIRST))).isTrue();
        assertThat(box.get(0)).isEqualTo(offhand);
        assertThat(viewer.getInventory().getItemInOffHand()).isEqualTo(stone(64));
        assertThat(items.slot(9)).isEqualTo(new ItemStack(Material.DIRT, 64));
        assertThat(items.cursor()).isEqualTo(stone(4));
        assertThat(changes).extracting(ContainerChange::kind).containsExactly(TransferKind.TAKE_OUT, TransferKind.PUT_IN);
    }

    @Test void offhandSwapRetainsContentsAndLedgerWhenSetterWritesThenThrows() {
        SlotContainer box = service.container(returning(1).allowGestures(OFFHAND_SWAP)
                .initial(viewer.getUniqueId(), List.of(stone(8))).build());
        ItemStack shield = new ItemStack(Material.SHIELD);
        var inventory = spy(viewer.getInventory());
        inventory.setItemInOffHand(shield);
        var swappingViewer = spy(viewer);
        doReturn(inventory).when(swappingViewer).getInventory();
        var failure = new IllegalStateException("Offhand setter failed after writing");
        doAnswer(call -> {
            call.callRealMethod();
            throw failure;
        }).when(inventory).setItemInOffHand(stone(8));

        assertThatThrownBy(() -> containers.engine().apply(grid(box), swappingViewer, items,
                new Gesture.OffhandSwap(FIRST))).isSameAs(failure);

        assertThat(inventory.getItemInOffHand()).isEqualTo(stone(8));
        assertThat(box.get(0)).isEqualTo(shield);
        assertThat(box.changes().putInBy()).containsOnlyKeys(viewer.getUniqueId())
                .containsEntry(viewer.getUniqueId(), List.of(shield));

        CompletionStage<EndOutcome> end = box.end();
        fixture.advanceTicks(2);
        assertThat(completed(end)).isEqualTo(EndOutcome.RETURNED);
        assertThat(viewer.getInventory().getItem(0)).isEqualTo(shield);
        assertThat(undelivered).isEmpty();
    }

    @Test void deferredEndReportsDrainedWhenChangeListenerDrainsContainer() {
        AtomicReference<SlotContainer> target = new AtomicReference<>();
        AtomicReference<CompletionStage<EndOutcome>> requestedEnd = new AtomicReference<>();
        List<ItemStack> drained = new ArrayList<>();
        SlotContainer box = service.container(returning(1).allowGestures(OFFHAND_SWAP)
                .initial(viewer.getUniqueId(), List.of(stone(8))).policy(request -> {
                    if (request.kind() == TransferKind.PUT_IN) { requestedEnd.set(target.get().end()); }
                    return TransferDecision.allow();
                }).onChange(change -> {
                    if (change.kind() == TransferKind.PUT_IN) {
                        assertThat(requestedEnd.get().toCompletableFuture()).isNotDone();
                        drained.addAll(target.get().drain());
                    }
                }).build());
        target.set(box);
        ItemStack shield = new ItemStack(Material.SHIELD);
        viewer.getInventory().setItemInOffHand(shield);

        assertThat(apply(box, new Gesture.OffhandSwap(FIRST))).isTrue();

        assertThat(drained).containsExactly(shield);
        assertThat(box.state()).isEqualTo(ContainerState.ENDED);
        assertThat(box.get(0).isEmpty()).isTrue();
        assertThat(viewer.getInventory().getItemInOffHand()).isEqualTo(stone(8));
        assertThat(completed(requestedEnd.get())).isEqualTo(EndOutcome.DRAINED);
        assertThat(completed(box.end())).isEqualTo(EndOutcome.DRAINED);
    }

    @Test void offhandPutRefusalKeepsBothEndpointsAndEmitsNoChanges() {
        AtomicReference<SlotContainer> inspected = new AtomicReference<>();
        List<TransferKind> seen = new ArrayList<>();
        SlotContainer box = service.container(returning(1).baseline(List.of(stone(12)))
                .allowGestures(OFFHAND_SWAP).onChange(changes::add).policy(request -> {
                    seen.add(request.kind());
                    if (request.kind() == TransferKind.TAKE_OUT) { return TransferDecision.allow(); }
                    assertThat(inspected.get().get(0).isEmpty()).isTrue();
                    assertThat(inspected.get().changes().takenOut()).containsExactly(stone(12));
                    return TransferDecision.refuse();
                }).build());
        inspected.set(box);
        ItemStack offhand = new ItemStack(Material.DIRT, 4);
        viewer.getInventory().setItemInOffHand(offhand);

        assertThat(apply(box, new Gesture.OffhandSwap(FIRST))).isFalse();
        assertThat(seen).containsExactly(TransferKind.TAKE_OUT, TransferKind.PUT_IN);
        assertThat(box.get(0)).isEqualTo(stone(12));
        assertThat(viewer.getInventory().getItemInOffHand()).isEqualTo(offhand);
        assertThat(box.changes().isEmpty()).isTrue();
        assertThat(changes).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void crossDragSplitsAcrossBothAreasWithoutExceedingTheStackLimit(boolean single) {
        SlotContainer box = box(CROSS_DRAG, stone(63), ItemStack.empty());
        fillPlayerWithDirt();
        items.slot(9, stone(60));
        items.cursor(stone(14));

        assertThat(apply(box, new Gesture.CrossDrag(Set.of(FIRST, SECOND), Set.of(9), single))).isTrue();
        assertThat(box.contents()).containsExactly(stone(64), stone(single ? 1 : 4));
        assertThat(items.slot(9)).isEqualTo(stone(single ? 61 : 64));
        assertThat(items.cursor()).isEqualTo(stone(single ? 11 : 5));
        assertThat(box.changes().putInBy()).containsOnlyKeys(viewer.getUniqueId())
                .containsEntry(viewer.getUniqueId(), List.of(stone(single ? 2 : 5)));
        assertThat(changes).extracting(ContainerChange::kind).containsExactly(TransferKind.PUT_IN, TransferKind.PUT_IN);
    }

    @Test void laterCrossDragRefusalRevertsTheEntireSplitAndDoesNotLeaveContributionDebt() {
        AtomicReference<SlotContainer> inspected = new AtomicReference<>();
        List<Integer> seen = new ArrayList<>();
        SlotContainer box = service.container(returning(2).allowGestures(CROSS_DRAG).onChange(changes::add)
                .policy(request -> {
                    seen.add(request.index());
                    if (request.index() == 0) { return TransferDecision.allow(); }
                    assertThat(inspected.get().get(0)).isEqualTo(stone(4));
                    assertThat(items.slot(9).isEmpty()).isTrue();
                    return TransferDecision.refuse();
                }).build());
        inspected.set(box);
        ContainerChanges before = box.changes();
        items.cursor(stone(12));

        assertThat(apply(box, new Gesture.CrossDrag(Set.of(FIRST, SECOND), Set.of(9), false))).isFalse();
        assertThat(seen).containsExactly(0, 1);
        assertThat(box.contents()).containsExactly(ItemStack.empty(), ItemStack.empty());
        assertLedger(box, before);
        assertThat(changes).isEmpty();
        assertThat(items.slot(9).isEmpty()).isTrue();
        assertThat(items.cursor()).isEqualTo(stone(12));
    }

    @Test void crossDragRefusalInAnotherContainerLeavesNeitherContainerChanged() {
        SlotContainer first = box(CROSS_DRAG, stone(2));
        SlotContainer second = service.container(returning(1).allowGestures(CROSS_DRAG).policy(request -> {
            assertThat(first.get(0)).isEqualTo(stone(6));
            assertThat(first.changes().putInBy()).containsEntry(viewer.getUniqueId(), List.of(stone(4)));
            return TransferDecision.refuse();
        }).build());
        Grid grid = Grid.builder(Text.plain("Two containers"), 1).bind(FIRST, first, 0, BindingMode.EDITABLE)
                .bind(SECOND, second, 0, BindingMode.EDITABLE).build();
        items.cursor(stone(12));

        assertThat(containers.engine().apply(grid, viewer, items,
                new Gesture.CrossDrag(Set.of(FIRST, SECOND), Set.of(9), false))).isFalse();
        assertThat(first.get(0)).isEqualTo(stone(2));
        assertThat(second.get(0).isEmpty()).isTrue();
        assertThat(first.changes().isEmpty()).isTrue();
        assertThat(second.changes().isEmpty()).isTrue();
        assertThat(changes).isEmpty();
        assertThat(items.slot(9).isEmpty()).isTrue();
        assertThat(items.cursor()).isEqualTo(stone(12));
    }

    @Test void engineDoesNotMoveAnythingForNonOptedInContainers() {
        SlotContainer box = service.container(returning(1).baseline(List.of(stone(12))).build());
        items.cursor(stone(3));
        items.slot(9, stone(8));
        viewer.getInventory().setItemInOffHand(new ItemStack(Material.DIRT));

        for (Gesture gesture : List.of(new Gesture.CollectToCursor(null), new Gesture.CollectToCursor(FIRST),
                new Gesture.OffhandSwap(FIRST), new Gesture.CrossDrag(Set.of(FIRST), Set.of(9), true))) {
            assertThat(apply(box, gesture)).as("%s", gesture).isFalse();
        }
        assertThat(box.get(0)).isEqualTo(stone(12));
        assertThat(items.cursor()).isEqualTo(stone(3));
        assertThat(items.slot(9)).isEqualTo(stone(8));
        assertThat(viewer.getInventory().getItemInOffHand()).isEqualTo(new ItemStack(Material.DIRT));
    }

    private SlotContainer box(ContainerSpec.StorageGesture gesture, ItemStack... contents) {
        return service.container(returning(contents.length).allowGestures(gesture).baseline(List.of(contents))
                .onChange(changes::add).build());
    }

    private boolean apply(SlotContainer box, Gesture gesture) {
        return containers.engine().apply(grid(box), viewer, items, gesture);
    }

    private static void assertLedger(SlotContainer box, ContainerChanges before) {
        ContainerChanges after = box.changes();
        assertThat(after.putIn()).isEqualTo(before.putIn());
        assertThat(after.takenOut()).isEqualTo(before.takenOut());
        assertThat(after.putInBy()).isEqualTo(before.putInBy());
    }

    private void fillPlayerWithDirt() {
        for (int index = 0; index < items.inventorySize(); index++) {
            items.slot(index, new ItemStack(Material.DIRT, 64));
        }
    }
}
