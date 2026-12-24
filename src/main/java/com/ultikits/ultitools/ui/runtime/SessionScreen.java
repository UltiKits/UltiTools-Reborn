package com.ultikits.ultitools.ui.runtime;

import com.ultikits.ultitools.ui.UiSession;
import org.bukkit.inventory.InventoryHolder;
import org.jetbrains.annotations.ApiStatus;

/** Holder of an inventory that a backend opened for a session, so the session's owner can be told from the inventory. */
@ApiStatus.Internal
public interface SessionScreen extends InventoryHolder {
    /** The session whose screen this is. */
    UiSession<?> session();
}
