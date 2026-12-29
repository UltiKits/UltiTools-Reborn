package com.ultikits.ultitools.ui.layout;

import org.jetbrains.annotations.ApiStatus;

/** Height in interface pixels. Future releases may add values. Include a {@code default} branch in switches.
 * @since 7.15.0 */
@ApiStatus.Experimental
public enum FontSize {
    SMALL(7), BODY(8), MEDIUM(9), TITLE(10);

    private final int pixels;
    FontSize(int pixels) { this.pixels = pixels; }

    /** @since 7.15.0 */
    @ApiStatus.Experimental
    public int pixels() { return pixels; }
}
