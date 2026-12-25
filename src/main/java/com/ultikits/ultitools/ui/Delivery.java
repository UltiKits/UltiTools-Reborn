package com.ultikits.ultitools.ui;

import java.util.List;
import org.bukkit.inventory.ItemStack;

/** given + dropped + undelivered equal the input, by item and amount. Copies. */
public record Delivery(List<ItemStack> given, List<ItemStack> dropped, List<ItemStack> undelivered) {
    /** Copies all three partitions. */
    public Delivery {
        given = ContainerSpec.copyItems(given, "given");
        dropped = ContainerSpec.copyItems(dropped, "dropped");
        undelivered = ContainerSpec.copyItems(undelivered, "undelivered");
    }
    /** Items inserted into the inventory; copies. */
    @Override public List<ItemStack> given() { return ContainerSpec.copyItems(given, "given"); }
    /**
     * Items dropped at the player's feet because the inventory was full; copies. A drop is not a receipt: the item can
     * still despawn or be collected by something other than a player.
     *
     * <p>As of 7.10.1, the recipient is the {@link org.bukkit.entity.Item#setOwner owner} of the item before it spawns,
     * and no other player can pick it up. On Paper 26.3:
     * <ul>
     * <li>The owner stays set until the item is gone, also when the recipient leaves or the server restarts. The item
     * despawns at the usual time, five minutes by default.</li>
     * <li>The default pickup delay of 10 ticks applies to the recipient too.</li>
     * <li>The pickup events also fire when another player touches the item, although that player does not get it.</li>
     * <li>Hoppers and hopper minecarts ignore the owner and the pickup delay. Mobs that collect items wait for the
     * delay but ignore the owner.</li>
     * <li>Dropped items merge only when they have the same owner.</li>
     * </ul>
     * A listener of {@link org.bukkit.event.entity.ItemSpawnEvent} can change the owner.
     */
    @Override public List<ItemStack> dropped() { return ContainerSpec.copyItems(dropped, "dropped"); }
    /** Items that could not be delivered, including overflow drops refused by another plugin; copies. */
    @Override public List<ItemStack> undelivered() { return ContainerSpec.copyItems(undelivered, "undelivered"); }
}
