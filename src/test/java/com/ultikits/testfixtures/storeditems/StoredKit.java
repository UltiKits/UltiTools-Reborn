package com.ultikits.testfixtures.storeditems;

import com.ultikits.ultitools.utils.ItemSerializationException;
import com.ultikits.ultitools.utils.ItemStackUtils;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

/**
 * Saves and restores an inventory the way a module or an external plugin does, with public API only.
 * It needs no injection, so the same code works in both kinds of project.
 */
public final class StoredKit {
    private StoredKit() {
        // Static fixture.
    }

    /** Returns the text to store. */
    public static String save(Inventory inventory) throws ItemSerializationException {
        return ItemStackUtils.serializeItemsOrThrow(inventory.getContents());
    }

    /** Replaces the inventory only after the stored text was read completely, and reports what happened. */
    public static String restore(Inventory inventory, String stored) {
        try {
            ItemStack[] items = ItemStackUtils.deserializeItemsOrThrow(stored);
            if (items == null) {
                return "nothing stored";
            }
            inventory.setContents(items);
            return "restored";
        } catch (ItemSerializationException damaged) {
            return "could not be read" + (damaged.getSlot().isPresent() ? ", slot " + damaged.getSlot().getAsInt() : "");
        }
    }
}
