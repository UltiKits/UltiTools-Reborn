package com.ultikits.ultitools.ui;

import java.util.Objects;

/**
 * Decides each transfer before it is applied. Runs on the container's thread; must not block.
 *
 * <p>A gesture is decided transfer by transfer, in order: one transfer for a pickup, place, quick move out or
 * one-sided hotbar swap; one per target slot for a quick move in or a spread; a take-out then a put-in for a swap.
 * When a transfer that is not part of a swap is decided, the container's getters already reflect every earlier
 * transfer of the same gesture that was allowed, so a policy that caps the container by reading
 * {@link SlotContainer#contents()} cannot be bypassed by a multi-slot gesture. Both halves of a swap see the
 * container as it was before the gesture, and the swap is applied only if both are allowed in full.
 * {@link TransferDecision#allowAtMost(int)} limits the one transfer it answers. Listeners run after the whole
 * gesture. A policy must not call the container's mutators ({@code setReadOnly}, {@code load}, {@code commit},
 * {@code drain}, {@code end}); doing so is not supported.
 * A policy or refusal callback must not change the viewer's inventory or cursor during a gesture; the engine
 * can overwrite those changes when it writes back its own copies.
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
 * <tr><td>Slot drop, offhand swap or double-click collect</td><td>Bound slot</td><td>Cancelled</td></tr>
 * <tr><td>Double-click collect</td><td>Player storage</td><td>Cancelled</td></tr>
 * <tr><td>Cursor drop</td><td>Outside the window</td><td>Cancelled if the grid has a storage binding;
 * otherwise vanilla</td></tr>
 * <tr><td>Click</td><td>Icon or empty slot</td><td>No vanilla move; eligible icons dispatch actions</td></tr>
 * <tr><td>Drag</td><td>Bound slots only</td><td>Container gesture</td></tr>
 * <tr><td>Drag</td><td>Player storage only</td><td>Vanilla</td></tr>
 * <tr><td>Drag</td><td>Any other set of slots, including mixed areas</td><td>Cancelled</td></tr>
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
