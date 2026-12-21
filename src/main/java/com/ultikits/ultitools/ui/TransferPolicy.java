package com.ultikits.ultitools.ui;

import java.util.Objects;

/**
 * Decides each transfer before it is applied. Runs on the container's thread; must not block.
 *
 * <p>A gesture is decided transfer by transfer, in order: one transfer for a pickup, place, quick move out or
 * one-sided hotbar swap; one per target slot for a quick move in or a spread; a take-out then a put-in for a swap.
 * When a transfer that is not part of a swap is decided, the container's getters already reflect every earlier
 * transfer of the same gesture that was allowed, so a policy that caps the container by reading
 * {@link SlotContainer#contents()} cannot be bypassed by a multi-slot gesture. Both halves of a cursor or
 * number-key exchange see the container as it was before the gesture, and the exchange is applied only if
 * both are allowed in full. An opt-in offhand swap instead uses the staging rules below.
 * {@link TransferDecision#allowAtMost(int)} limits the one transfer it answers. Listeners run after the whole
 * gesture. A policy must not call the container's mutators ({@code setReadOnly}, {@code load}, {@code commit},
 * {@code drain}); doing so is not supported. {@link SlotContainer#drain()} is also unsupported in code invoked
 * synchronously by the policy, such as the author's own {@code InventoryCloseEvent} listener.
 * A policy or refusal callback must not change the viewer's inventory or cursor during a gesture; the engine
 * reads stacks as needed and can overwrite edits to the cursor or slots the gesture changes.
 *
 * <p>As of 7.5.0, a policy may request {@link UiSession#close()} or {@link SlotContainer#end()}. The framework
 * closes the session or runs the disposition only after the gesture has committed or rolled back. Do not wait
 * for either result inside a policy. Use the session API to request a close; calling Bukkit's
 * {@code Player.closeInventory()} inside a policy is not supported. If Bukkit still closes or changes the
 * view during a policy call, the framework rolls back the gesture without writing to the viewer's inventory
 * or cursor, then runs container cleanup.
 *
 * <p>As of 7.4.0, a storage container can opt in with {@link ContainerSpec.Builder#allowGestures}. A double-click
 * proposes a take-out for each matching bound stack it needs; an offhand swap uses the same take-out/put-in
 * order as a number-key swap; a cross-area drag proposes a put-in for each bound target that has room.
 * Stack capacity is applied before asking the policy. For these opt-in gestures, any refusal, including an
 * {@code allowAtMost} that permits less than requested, cancels the entire gesture. No items, contribution
 * records or change listeners are updated on refusal, even if earlier proposals were allowed. While a policy
 * is deciding a step, {@link SlotContainer#contents()} and {@link SlotContainer#changes()} reflect the earlier
 * approved steps, including the take-out before the put-in of an offhand swap. The viewer's actual items are
 * unchanged until commit. Player-only steps do not call a container policy.
 *
 * <p>Chest input is routed before a transfer policy runs. The policy sees only the transfers of a gesture
 * routed to the container engine, not cancelled inputs or vanilla actions:
 * <table>
 * <caption>Chest input routing</caption>
 * <thead><tr><th>Input</th><th>Area</th><th>Decision</th></tr></thead>
 * <tbody>
 * <tr><td>Left/right, supported Shift move or number-key swap</td><td>Bound slot</td><td>Container gesture</td></tr>
 * <tr><td>Shift move into the grid</td><td>Player storage</td><td>Container gesture</td></tr>
 * <tr><td>Normal pickup, placement or swap; slot drop</td><td>Player storage</td><td>Vanilla</td></tr>
 * <tr><td>Slot drop</td><td>Bound slot</td><td>Cancelled</td></tr>
 * <tr><td>Offhand swap</td><td>Bound slot</td><td>Atomic container gesture only at an editable storage binding
 * with {@code OFFHAND_SWAP}; otherwise cancelled</td></tr>
 * <tr><td>Double-click collect</td><td>Bound slot or player storage</td><td>Atomic container gesture when
 * started at an editable storage binding with {@code COLLECT_TO_CURSOR}, or in player storage while one is
 * visible. Only those bindings and player storage are scanned. Otherwise cancelled</td></tr>
 * <tr><td>Cursor drop</td><td>Outside the window</td><td>Cancelled if the grid has a storage binding;
 * otherwise vanilla</td></tr>
 * <tr><td>Click</td><td>Icon or empty slot</td><td>No vanilla move; eligible icons dispatch actions</td></tr>
 * <tr><td>Drag</td><td>Bound slots only</td><td>Container gesture</td></tr>
 * <tr><td>Drag</td><td>Player storage only</td><td>Vanilla</td></tr>
 * <tr><td>Drag</td><td>Bound slots and player storage</td><td>Atomic container gesture if every bound target is
 * an editable storage binding with {@code CROSS_DRAG}; otherwise cancelled</td></tr>
 * <tr><td>Drag</td><td>Any other set of slots</td><td>Cancelled</td></tr>
 * </tbody>
 * </table>
 */
@FunctionalInterface
public interface TransferPolicy {
    TransferDecision decide(TransferRequest request);
    /** Allows every proposed transfer. */
    static TransferPolicy allowAll() {
        return request -> {
            Objects.requireNonNull(request, "request");
            return TransferDecision.allow();
        };
    }
}
