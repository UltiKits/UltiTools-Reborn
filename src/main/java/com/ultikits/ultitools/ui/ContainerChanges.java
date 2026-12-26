package com.ultikits.ultitools.ui;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.ApiStatus;

/**
 * Changes since the baseline. All lists contain copies with aggregate amounts by similarity.
 * These amounts can exceed the stack maximum and must be split before delivery or serialization.
 */
@ApiStatus.NonExtendable
public interface ContainerChanges {
    boolean isEmpty();
    /** Net items put in, merged by similarity. */
    List<ItemStack> putIn();
    /** Net items taken out of the baseline, merged by similarity. */
    List<ItemStack> takenOut();
    /**
     * Net put-ins per contributor: what a refused commit or an end with {@link Disposition#RETURN_TO_CONTRIBUTORS}
     * gives back. As of 7.10.1, similar items one player takes out and puts in offset each other in any order, and what
     * a player still holds of the container reduces the other contributors' oldest put-ins. The amounts can therefore add
     * up to less than {@link #putIn()}, which also counts items that were taken out of the baseline and put back.
     */
    Map<UUID, List<ItemStack>> putInBy();
}
