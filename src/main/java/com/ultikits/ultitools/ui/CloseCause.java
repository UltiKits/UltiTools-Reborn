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
    /** The player changed worlds. Only Dialogs end this way; Paper 26.3 keeps a chest open. */ WORLD_CHANGE,
    /** The game or another plugin opened another inventory. */ OTHER_SCREEN,
    /**
     * A plugin closed the inventory with {@code Player#closeInventory()}, including the plugin or module that
     * showed the screen. {@link UiSession#close()} ends with {@link CloseReason#CLOSED_BY_CODE} instead.
     */ PLUGIN,
    /**
     * The screen could not open, or a chest could not reopen to show a new title: another plugin refused the
     * open, opening threw, or the player was dead. {@link UiSession#wasShown()} tells the two apart.
     */ OPEN_REFUSED,
    /** Any other cause, including the ones the server does not name. */ OTHER
}
