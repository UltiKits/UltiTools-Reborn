package com.ultikits.ultitools.ui.layout;

import lombok.EqualsAndHashCode;
import lombok.ToString;
import org.jetbrains.annotations.ApiStatus;

/** Semantic colors as 24-bit RGB values (0xRRGGBB). The builder starts with the light palette.
 * @since 7.15.0 */
@ApiStatus.Experimental
@EqualsAndHashCode
@ToString
public final class Theme {
    /** @since 7.15.0 */
    @ApiStatus.Experimental public static final Theme LIGHT = builder().build();
    /** @since 7.15.0 */
    @ApiStatus.Experimental public static final Theme DARK = builder()
            .background(0x141D30).surface(0x212E46).border(0x445777).text(0xF1F6FF).muted(0xAEC1DA)
            .accent(0x50DBC9).success(0x73D99F).warning(0xFFCA68).danger(0xFF8896).info(0x88BBFF)
            .build();

    private final int background, surface, border, text, muted;
    private final int accent, success, warning, danger, info;

    private Theme(Builder b) {
        background = b.background;
        surface = b.surface;
        border = b.border;
        text = b.text;
        muted = b.muted;
        accent = b.accent;
        success = b.success;
        warning = b.warning;
        danger = b.danger;
        info = b.info;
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
    @ApiStatus.Experimental public static Builder builder() { return new Builder(); }
    /** @since 7.15.0 */
    @ApiStatus.Experimental public Builder toBuilder() { return new Builder(this); }

    /** @since 7.15.0 */
    @ApiStatus.Experimental public int background() { return background; }
    /** @since 7.15.0 */
    @ApiStatus.Experimental public int surface() { return surface; }
    /** @since 7.15.0 */
    @ApiStatus.Experimental public int border() { return border; }
    /** @since 7.15.0 */
    @ApiStatus.Experimental public int text() { return text; }
    /** @since 7.15.0 */
    @ApiStatus.Experimental public int muted() { return muted; }
    /** @since 7.15.0 */
    @ApiStatus.Experimental public int accent() { return accent; }
    /** @since 7.15.0 */
    @ApiStatus.Experimental public int success() { return success; }
    /** @since 7.15.0 */
    @ApiStatus.Experimental public int warning() { return warning; }
    /** @since 7.15.0 */
    @ApiStatus.Experimental public int danger() { return danger; }
    /** @since 7.15.0 */
    @ApiStatus.Experimental public int info() { return info; }

    /** @since 7.15.0 */
    @ApiStatus.Experimental
    public static final class Builder {
        private int background = 0xEAF1F7;
        private int surface = 0xFFFFFF;
        private int border = 0xBFD0E3;
        private int text = 0x243651;
        private int muted = 0x596F8A;
        private int accent = 0x09796F;
        private int success = 0x147447;
        private int warning = 0x955700;
        private int danger = 0xB33142;
        private int info = 0x245BA6;

        private Builder() {}

        private Builder(Theme source) {
            background = source.background;
            surface = source.surface;
            border = source.border;
            text = source.text;
            muted = source.muted;
            accent = source.accent;
            success = source.success;
            warning = source.warning;
            danger = source.danger;
            info = source.info;
        }

        /** @since 7.15.0 */
        @ApiStatus.Experimental public Builder background(int value) { background = value; return this; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public Builder surface(int value) { surface = value; return this; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public Builder border(int value) { border = value; return this; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public Builder text(int value) { text = value; return this; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public Builder muted(int value) { muted = value; return this; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public Builder accent(int value) { accent = value; return this; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public Builder success(int value) { success = value; return this; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public Builder warning(int value) { warning = value; return this; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public Builder danger(int value) { danger = value; return this; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public Builder info(int value) { info = value; return this; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public Theme build() { return new Theme(this); }
    }
}
