package com.ultikits.ultitools.ui.layout;

import org.jetbrains.annotations.ApiStatus;

/** Pixel bounds from the top left. The right and bottom edges are exclusive.
 * @since 7.15.0 */
@ApiStatus.Experimental
public record Rect(int x, int y, int width, int height) {
    /** @since 7.15.0 */
    @ApiStatus.Experimental
    public Rect {
        LayoutChecks.dimensions(width, height);
    }
}
