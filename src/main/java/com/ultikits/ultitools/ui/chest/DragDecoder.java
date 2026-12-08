package com.ultikits.ultitools.ui.chest;

import com.ultikits.ultitools.ui.Gesture;
import com.ultikits.ultitools.ui.GridSlot;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.IntPredicate;
import java.util.function.IntUnaryOperator;
import org.bukkit.event.inventory.DragType;
import org.jetbrains.annotations.ApiStatus;

/** Pure drag decoding, with raw slot numbers mapped to their ownership. */
@ApiStatus.Internal
public final class DragDecoder {
    private DragDecoder() { /* Static pure decoder. */ }

    /** Returns exactly one decision for a complete set of drag targets, including one-slot drags. */
    public static ClickDecision decode(DragType type, Map<Integer, SlotKind> targets) {
        return decode(type, targets, raw -> -1, raw -> false);
    }

    static ClickDecision decode(DragType type, Map<Integer, SlotKind> targets,
            IntUnaryOperator playerSlot, IntPredicate crossDragEnabled) {
        if (type != DragType.EVEN && type != DragType.SINGLE) { return new ClickDecision.Cancel(); }
        if (targets.isEmpty()) { return new ClickDecision.Cancel(); }
        if (targets.values().stream().allMatch(kind -> kind == SlotKind.PLAYER_STORAGE)) {
            return new ClickDecision.Allow();
        }
        if (targets.values().stream().allMatch(DragDecoder::bound)) { return boundDrag(type, targets.keySet()); }
        return crossDrag(type, targets, playerSlot, crossDragEnabled);
    }

    private static ClickDecision crossDrag(DragType type, Map<Integer, SlotKind> targets,
            IntUnaryOperator playerSlot, IntPredicate crossDragEnabled) {
        Set<GridSlot> bound = new LinkedHashSet<>();
        Set<Integer> storage = new LinkedHashSet<>();
        for (Map.Entry<Integer, SlotKind> target : targets.entrySet()) {
            int raw = target.getKey();
            if (target.getValue() == SlotKind.PLAYER_STORAGE) {
                int index = playerSlot.applyAsInt(raw);
                if (index < 0 || index >= 36 || !storage.add(index)) { return new ClickDecision.Cancel(); }
            } else if (target.getValue() == SlotKind.BOUND_EDITABLE && raw >= 0 && raw < 54
                    && crossDragEnabled.test(raw)) {
                bound.add(GridSlot.ofIndex(raw));
            } else {
                return new ClickDecision.Cancel();
            }
        }
        if (bound.isEmpty() || storage.isEmpty()) { return new ClickDecision.Cancel(); }
        return new ClickDecision.Apply(new Gesture.CrossDrag(bound, storage, type == DragType.SINGLE));
    }

    private static ClickDecision boundDrag(DragType type, Set<Integer> targets) {
        Set<GridSlot> slots = new LinkedHashSet<>();
        for (int raw : targets) {
            if (raw < 0 || raw >= 54) { return new ClickDecision.Cancel(); }
            slots.add(GridSlot.ofIndex(raw));
        }
        return switch (type) {
            case EVEN -> new ClickDecision.Apply(new Gesture.Spread(slots, false));
            case SINGLE -> new ClickDecision.Apply(new Gesture.Spread(slots, true));
            default -> new ClickDecision.Cancel();
        };
    }

    private static boolean bound(SlotKind kind) {
        return kind == SlotKind.BOUND_EDITABLE || kind == SlotKind.BOUND_VIEW;
    }
}
