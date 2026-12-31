package com.ultikits.ultitools.ui;

import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.layout.Theme;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

/**
 * Something to show to one player, completing with a value of type {@code R}. Immutable.
 * The set of permitted subtypes may grow in a 7.x minor release. Code outside the framework
 * must not switch over it exhaustively without a {@code default} branch.
 * @param <R> the answer type
 */
public sealed interface UiIntent<R> permits Notice, Confirm, Confirm.Mapped, Form, Choice, Grid, Layout {
    /** Title shown by every backend. */
    Text title();

    /** The theme set by the author, or {@code null} to use the session or server defaults.
     * Absent for grids. Plain dialogs do not apply panel colors.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    default @Nullable Theme explicitTheme() { return null; }

    /** Optional dialog icon. Absent for grids.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    default @Nullable UiIcon icon() { return null; }

    /** Optional dialog summary. Absent for grids.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    default @Nullable Text summary() { return null; }

    /** Optional dialog status. Absent for grids.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    default @Nullable Text status() { return null; }
}
