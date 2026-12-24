package com.ultikits.ultitools.ui;

import org.bukkit.entity.Player;
import org.jetbrains.annotations.ApiStatus;

/** One click on a grid slot. */
@ApiStatus.NonExtendable
public interface GridClick {
    /** The player who clicked. */
    Player viewer();
    /** The clicked slot. */
    GridSlot slot();
    /** The reported kind of click. */
    ClickKind kind();
    /**
     * When the server handled the click, on the {@link System#nanoTime()} clock. The action runs in a later task, so
     * measure the time between two clicks with this value, not with the time the action runs. Only differences
     * between two such values mean anything. Clicks that waited while the server lagged are handled together,
     * so their values can be closer than the player's clicks were.
     *
     * <p>An implementation that does not record the arrival, such as a test double, returns the current time.
     * @see ClickThrottle
     * @since 7.10.0
     */
    default long arrivedAtNanos() { return System.nanoTime(); }
    /** The session the click belongs to, to update or close the screen. */
    GridSession session();
}
