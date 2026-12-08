package com.ultikits.ultitools.ui.chest;

import static org.assertj.core.api.Assertions.assertThat;

import com.ultikits.ultitools.ui.Gesture;
import com.ultikits.ultitools.ui.GridSlot;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import org.bukkit.event.inventory.DragType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

@Timeout(10)
class DragDecoderExhaustiveTest {
    private static final Set<SlotKind> BOUND = EnumSet.of(SlotKind.BOUND_EDITABLE, SlotKind.BOUND_VIEW);

    @Test void everyNonemptyTargetCombinationAndDragTypeMatchesTheTable() {
        int combinations = 0;
        int mismatches = 0;
        for (DragType type : DragType.values()) {
            for (Map<Integer, SlotKind> targets : targets()) {
                combinations++;
                if (!expected(type, targets).equals(DragDecoder.decode(type, targets))) { mismatches++; }
            }
        }
        assertThat(DragType.values()).hasSize(2);
        assertThat(combinations).isEqualTo(2 * (6 + 36 + 216));
        assertThat(mismatches).isZero();
    }

    @Test void noTargetsCancelRatherThanVacuouslyAllowing() {
        for (DragType type : DragType.values()) {
            assertThat(DragDecoder.decode(type, Map.of())).isEqualTo(new ClickDecision.Cancel());
        }
    }

    @Test void crossDragRequiresExplicitOptInForEveryEditableBoundTarget() {
        int combinations = 0;
        for (DragType type : DragType.values()) {
            for (Map<Integer, SlotKind> targets : targets()) {
                Set<SlotKind> areas = EnumSet.copyOf(targets.values());
                for (Set<Integer> enabled : List.of(Set.<Integer>of(), Set.of(0), Set.of(0, 1, 2))) {
                    combinations++;
                    ClickDecision expected = expected(type, targets);
                    if (areas.equals(Set.of(SlotKind.BOUND_EDITABLE, SlotKind.PLAYER_STORAGE))) {
                        Set<GridSlot> top = new HashSet<>();
                        Set<Integer> player = new HashSet<>();
                        targets.forEach((raw, kind) -> {
                            if (kind == SlotKind.PLAYER_STORAGE) { player.add(raw + 9); }
                            else { top.add(GridSlot.ofIndex(raw)); }
                        });
                        if (top.stream().map(GridSlot::index).allMatch(enabled::contains)) {
                            expected = new ClickDecision.Apply(new Gesture.CrossDrag(top, player, type == DragType.SINGLE));
                        }
                    }
                    assertThat(DragDecoder.decode(type, targets, raw -> raw + 9, enabled::contains))
                            .as("%s %s with %s", type, targets, enabled).isEqualTo(expected);
                }
            }
        }
        assertThat(combinations).isEqualTo(2 * (6 + 36 + 216) * 3);
    }

    @Test void invalidConvertedPlayerSlotCancelsRatherThanTouchingEquipment() {
        assertThat(DragDecoder.decode(DragType.EVEN, Map.of(0, SlotKind.BOUND_EDITABLE, 9, SlotKind.PLAYER_STORAGE),
                raw -> 40, raw -> true)).isEqualTo(new ClickDecision.Cancel());
    }

    private static List<Map<Integer, SlotKind>> targets() {
        List<Map<Integer, SlotKind>> targets = new ArrayList<>();
        for (SlotKind first : SlotKind.values()) {
            targets.add(Map.of(0, first));
            for (SlotKind second : SlotKind.values()) {
                targets.add(Map.of(0, first, 1, second));
                for (SlotKind third : SlotKind.values()) {
                    Map<Integer, SlotKind> row = new LinkedHashMap<>();
                    row.put(0, first);
                    row.put(1, second);
                    row.put(2, third);
                    targets.add(row);
                }
            }
        }
        return targets;
    }

    private static ClickDecision expected(DragType type, Map<Integer, SlotKind> targets) {
        Set<SlotKind> areas = EnumSet.copyOf(targets.values());
        if (areas.equals(Set.of(SlotKind.PLAYER_STORAGE))) { return new ClickDecision.Allow(); }
        if (!BOUND.containsAll(areas)) { return new ClickDecision.Cancel(); }
        Set<GridSlot> slots = switch (targets.size()) {
            case 1 -> Set.of(GridSlot.ofIndex(0));
            case 2 -> Set.of(GridSlot.ofIndex(0), GridSlot.ofIndex(1));
            case 3 -> Set.of(GridSlot.ofIndex(0), GridSlot.ofIndex(1), GridSlot.ofIndex(2));
            default -> throw new AssertionError("Unexpected table size");
        };
        return new ClickDecision.Apply(new Gesture.Spread(slots, type == DragType.SINGLE));
    }
}
