package com.ultikits.ultitools.ui.runtime;

import com.ultikits.ultitools.scheduling.Scheduler;
import com.ultikits.ultitools.ui.Delivery;
import com.ultikits.ultitools.ui.SlotContainer;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletionStage;
import java.util.logging.LogRecord;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.ApiStatus;

/**
 * Host for exactly one module copy, paired with the UiOwner passed to ContainerRuntime#create.
 * Never look up another host by module name: same-name module copies may coexist. Internal.
 */
@ApiStatus.Internal
public interface ContainerHost {
    /** Makes independent stacks for delivery without changing the ledger's aggregate amounts. */
    static List<ItemStack> deliveryStacks(List<ItemStack> items) {
        List<ItemStack> stacks = new ArrayList<>();
        for (ItemStack item : items) {
            if (item.isEmpty()) { continue; }
            int limit = Math.max(1, item.getMaxStackSize());
            int remaining = item.getAmount();
            while (remaining > 0) {
                ItemStack stack = item.clone();
                int count = Math.min(remaining, limit);
                stack.setAmount(count);
                stacks.add(stack);
                remaining -= count;
            }
        }
        return List.copyOf(stacks);
    }

    /** Returns items to a contributor through UiService#deliver semantics (offline: all undelivered). */
    CompletionStage<Delivery> returnTo(UUID contributor, List<ItemStack> items);
    /**
     * Like {@link #returnTo}, but a return still pending when the contributor quits is settled inside the quit
     * event. A host without quit handling returns the items the ordinary way.
     *
     * @since 7.10.0
     */
    default CompletionStage<Delivery> returnDuringQuit(UUID contributor, List<ItemStack> items) {
        return returnTo(contributor, items);
    }
    /** Whether this owner holds the player's own inventory, so that what the player moves belongs to a game. */
    default boolean holds(UUID player) { return false; }
    /** Contents or state of {@code container} changed: redraw every session that shows it before the next tick ends. */
    void changed(SlotContainer container);
    /** Logs {@code record} (WARNING or higher, message already naming the owner) through the runtime's logger. */
    void warn(LogRecord record);
    /** The scheduler the runtime uses (tests: the RecordingScheduler wrapper). */
    Scheduler scheduler();
}
