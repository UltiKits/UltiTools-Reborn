package com.ultikits.ultitools.ui.runtime;

import org.jetbrains.annotations.ApiStatus;

/** Whose game a player's inventory belongs to, seen from the owner of a UI service. */
@ApiStatus.Internal
public enum InventoryHold {
    /** The player has their own inventory. */ NONE,
    /** This owner took the player's own inventory: what the current one holds is void in the end. */ OWN,
    /** Another owner did, so anything given now would be lost. */ FOREIGN
}
