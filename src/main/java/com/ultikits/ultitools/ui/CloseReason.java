package com.ultikits.ultitools.ui;

/** Why an intent ended without an answer. Constants may be added in a 7.x minor release. */
public enum CloseReason {
    /** The player explicitly closed a chest or chose a Dialog's cancel/exit action. */ PLAYER,
    /**
     * A chest was closed by the game or another plugin, or its first open, title reopen or return after a
     * {@link GridSession#ask} question failed.
     * Death, world change or an uncancelled inventory opening interrupted a Dialog. A panel configuration
     * reload also interrupts a Dialog waiting for a pack reply (as of 7.15.2). If the Dialog
     * is the open question of a grid, the grid ends with it.
     * {@link UiSession#closeCause()} and {@link UiSession#wasShown()} tell these cases apart.
     */ INTERRUPTED,
    /**
     * The player was offline before the first open or left the server, including a chest CANT_USE followed
     * by a quit in the same tick.
     */ DISCONNECTED,
    /** Another intent replaced this one, possibly while waiting for a pack reply. */ REPLACED,
    /** {@link ShowOptions#timeout()} elapsed. */ TIMED_OUT,
    /** {@link UiSession#close()} was called. */ CLOSED_BY_CODE,
    /** The module that showed it was unloaded. */ OWNER_UNLOADED,
    /** No backend can show this intent to this player. */ UNSUPPORTED
}
