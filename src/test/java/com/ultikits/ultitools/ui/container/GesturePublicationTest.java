package com.ultikits.ultitools.ui.container;

import static com.ultikits.ultitools.ui.ContainerSpec.StorageGesture.COLLECT_TO_CURSOR;
import static com.ultikits.ultitools.ui.ContainerSpec.StorageGesture.CROSS_DRAG;
import static com.ultikits.ultitools.ui.ContainerSpec.StorageGesture.OFFHAND_SWAP;
import static org.assertj.core.api.Assertions.assertThat;

import com.ultikits.ultitools.ui.ContainerSpec;
import com.ultikits.ultitools.ui.Gesture;
import com.ultikits.ultitools.ui.GridSlot;
import com.ultikits.ultitools.ui.SlotContainer;
import com.ultikits.ultitools.ui.TransferDecision;
import com.ultikits.ultitools.ui.ViewerItems;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.Test;

class GesturePublicationTest extends FrameworkContainerTestSupport {
    private final List<Integer> writes = new ArrayList<>();
    private int cursorWrites;
    private int slotReads;
    private int cursorReads;

    private ViewerItems counting(ViewerItems items) {
        return new ViewerItems() {
            @Override public int inventorySize() { return items.inventorySize(); }
            @Override public ItemStack cursor() { cursorReads++; return items.cursor(); }
            @Override public void cursor(ItemStack item) { cursorWrites++; items.cursor(item); }
            @Override public ItemStack slot(int index) { slotReads++; return items.slot(index); }
            @Override public void slot(int index, ItemStack item) { writes.add(index); items.slot(index, item); }
        };
    }

    private void move(SlotContainer box, ViewerItems items, Gesture gesture, int cursors, Integer... slots) {
        writes.clear();
        cursorWrites = 0;
        assertThat(containers.engine().apply(grid(box), viewer, counting(items), gesture)).isTrue();
        assertThat(writes).containsExactlyInAnyOrder(slots);
        assertThat(cursorWrites).isEqualTo(cursors);
    }

    @Test void pickupSpreadAndPlaceOnlyPublishTheFinalCursor() {
        SlotContainer box = service.container(returning(2).baseline(List.of(stone(9), ItemStack.empty())).build());
        ViewerItems items = side();
        move(box, items, new Gesture.Pickup(FIRST, false), 1);
        assertThat(items.cursor()).isEqualTo(stone(9));
        assertThat(box.get(0).isEmpty()).isTrue();
        move(box, items, new Gesture.Spread(Set.of(FIRST, GridSlot.ofIndex(1)), false), 1);
        assertThat(items.cursor()).isEqualTo(stone(1));
        assertThat(box.contents()).containsExactly(stone(4), stone(4));
        move(box, items, new Gesture.Place(FIRST, false), 1);
        assertThat(items.cursor().isEmpty()).isTrue();
        assertThat(box.contents()).containsExactly(stone(5), stone(4));
        assertThat(slotReads).isZero();
    }

    @Test void shiftClickBothWaysOnlyWritesChangedSlotsOnce() {
        SlotContainer box = service.container(returning(2).baseline(List.of(stone(8), ItemStack.empty())).build());
        ViewerItems items = side();
        items.slot(11, stone(62));
        move(box, items, new Gesture.QuickMoveOut(FIRST), 0, 11, 0);
        assertThat(items.slot(11)).isEqualTo(stone(64));
        assertThat(items.slot(0)).isEqualTo(stone(6));
        assertThat(box.get(0).isEmpty()).isTrue();
        move(box, items, new Gesture.QuickMoveIn(0), 0, 0);
        move(box, items, new Gesture.QuickMoveIn(11), 0, 11);
        assertThat(box.contents()).containsExactly(stone(64), stone(6));
        assertThat(items.slot(0).isEmpty() && items.slot(11).isEmpty()).isTrue();
        assertThat(cursorReads).isZero();
    }

    @Test void numberKeyAndOffhandUseOnlyTheirRespectiveSlots() {
        SlotContainer box = service.container(returning(1).baseline(List.of(stone(8)))
                .allowGestures(OFFHAND_SWAP).build());
        ViewerItems items = side();
        ItemStack dirt = new ItemStack(Material.DIRT, 4);
        items.slot(2, dirt);
        move(box, items, new Gesture.HotbarSwap(FIRST, 2), 0, 2);
        assertThat(items.slot(2)).isEqualTo(stone(8));
        assertThat(box.get(0)).isEqualTo(dirt);
        viewer.getInventory().setItemInOffHand(stone(3));
        move(box, items, new Gesture.OffhandSwap(FIRST), 0);
        assertThat(viewer.getInventory().getItemInOffHand()).isEqualTo(dirt);
        assertThat(items.slot(2)).isEqualTo(stone(8));
        assertThat(box.get(0)).isEqualTo(stone(3));
        assertThat(cursorReads).isZero();
        assertThat(slotReads).isOne();
    }

    @Test void doubleClickAndCrossDragOnlyPublishChangedStacks() {
        SlotContainer box = service.container(returning(1).baseline(List.of(stone(8)))
                .allowGestures(COLLECT_TO_CURSOR, CROSS_DRAG).build());
        ViewerItems items = side();
        items.slot(9, stone(5));
        items.slot(10, stone(64));
        items.cursor(stone(2));
        move(box, items, new Gesture.CollectToCursor(FIRST), 1, 9, 10);
        assertThat(items.cursor()).isEqualTo(stone(64));
        assertThat(items.slot(9).isEmpty() && box.get(0).isEmpty()).isTrue();
        assertThat(items.slot(10)).isEqualTo(stone(15));
        move(box, items, new Gesture.CrossDrag(Set.of(FIRST), Set.of(9, 10), false), 1, 9, 10);
        assertThat(items.cursor()).isEqualTo(stone(1));
        assertThat(items.slot(9)).isEqualTo(stone(21));
        assertThat(items.slot(10)).isEqualTo(stone(36));
        assertThat(box.get(0)).isEqualTo(stone(21));
    }

    @Test void refusedCrossDragDoesNotPublishStagedPlayerSlots() {
        SlotContainer box = service.container(returning(1).allowGestures(CROSS_DRAG)
                .policy(request -> TransferDecision.refuse()).build());
        ViewerItems items = side();
        items.cursor(stone(8));
        assertThat(containers.engine().apply(grid(box), viewer, counting(items),
                new Gesture.CrossDrag(Set.of(FIRST), Set.of(9), false))).isFalse();
        assertThat(writes).isEmpty();
        assertThat(cursorWrites).isZero();
        assertThat(items.cursor()).isEqualTo(stone(8));
        assertThat(items.slot(9).isEmpty() && box.get(0).isEmpty()).isTrue();
    }

    @Test void templateGesturesNeverWritePlayerItemsOrReadUnrelatedSlots() {
        SlotContainer box = service.container(ContainerSpec.template(1).build());
        ViewerItems items = side();
        items.cursor(stone(8));
        move(box, items, new Gesture.Place(FIRST, false), 0);
        assertThat(box.get(0)).isEqualTo(stone(8));
        move(box, items, new Gesture.QuickMoveOut(FIRST), 0);
        assertThat(items.cursor()).isEqualTo(stone(8));
        assertThat(box.get(0).isEmpty()).isTrue();
        assertThat(slotReads).isZero();
        assertThat(cursorReads).isOne();
    }
}
