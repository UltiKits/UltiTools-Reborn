package com.ultikits.ultitools.ui;

/**
 * What ended a session whose reason is {@link CloseReason#INTERRUPTED}. Constants may be added in a 7.x minor
 * release, so keep a default branch when you switch over them.
 * @see UiSession#closeCause()
 * @since 7.10.0
 */
public enum CloseCause {
    /**
     * The player died. On Paper 26.3 a chest closes after every {@code PlayerDeathEvent} listener has run; a
     * listener of that event that closes the inventory itself is reported as {@link #PLUGIN}.
     */ DEATH,
    /**
     * The player changed worlds. This ends a Dialog, and a grid while its {@link GridSession#ask} question is open.
     * Paper 26.3 keeps a chest open, so no other grid ends this way.
     */ WORLD_CHANGE,
    /** The game or another plugin opened another inventory. */ OTHER_SCREEN,
    /**
     * A plugin closed the inventory with {@code Player#closeInventory()}, including the plugin or module that
     * showed the screen. {@link UiSession#close()} ends with {@link CloseReason#CLOSED_BY_CODE} instead.
     */ PLUGIN,
    /**
     * The screen was refused, or a chest could not reopen to show a new title or to come back after a
     * {@link GridSession#ask} question: the player was dead, another plugin refused to let the chest inventory open,
     * or opening that inventory threw. {@link UiSession#wasShown()} tells
     * a first open from a reopen. Other failures, such as an icon that cannot be rendered or a Dialog that cannot
     * be presented, end with {@link CloseReason#UNSUPPORTED} and have no cause.
     */ OPEN_REFUSED,
    /** Any other cause, including the ones the server does not name. */ OTHER
}
