package com.ultikits.ultitools.ui.layout;

import org.jetbrains.annotations.ApiStatus;

/** Semantic colors as 24-bit RGB values (0xRRGGBB).
 * @since 7.15.0 */
@ApiStatus.Experimental
public record Theme(int background, int surface, int border, int text, int muted,
                    int accent, int success, int warning, int danger, int info) {
    /** @since 7.15.0 */
    @ApiStatus.Experimental
    public Theme {
        LayoutChecks.rgb(background, "background");
        LayoutChecks.rgb(surface, "surface");
        LayoutChecks.rgb(border, "border");
        LayoutChecks.rgb(text, "text");
        LayoutChecks.rgb(muted, "muted");
        LayoutChecks.rgb(accent, "accent");
        LayoutChecks.rgb(success, "success");
        LayoutChecks.rgb(warning, "warning");
        LayoutChecks.rgb(danger, "danger");
        LayoutChecks.rgb(info, "info");
    }

    /** @since 7.15.0 */
    @ApiStatus.Experimental
    public static final Theme LIGHT = new Theme(0xEAF1F7, 0xFFFFFF, 0xBFD0E3, 0x243651, 0x596F8A,
            0x09796F, 0x147447, 0x955700, 0xB33142, 0x245BA6);
    /** @since 7.15.0 */
    @ApiStatus.Experimental
    public static final Theme DARK = new Theme(0x141D30, 0x212E46, 0x445777, 0xF1F6FF, 0xAEC1DA,
            0x50DBC9, 0x73D99F, 0xFFCA68, 0xFF8896, 0x88BBFF);
}
