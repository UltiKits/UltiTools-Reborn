package com.ultikits.ultitools.ui.layout;

import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

/** Outer dimensions include padding. Zero means automatic sizing. Fill and border accept 0xRRGGBB or null for transparent.
 * @since 7.15.0 */
@ApiStatus.Experimental
public record Style(int width, int height, int padding, @Nullable Integer fill,
                    @Nullable Integer border, int radius, boolean shadow) {
    /** @since 7.15.0 */
    @ApiStatus.Experimental
    public Style {
        LayoutChecks.dimensions(width, height);
        LayoutChecks.size(padding, "padding");
        LayoutChecks.size(radius, "radius");
        LayoutChecks.rgb(fill, "fill");
        LayoutChecks.rgb(border, "border");
    }

    /** @since 7.15.0 */
    @ApiStatus.Experimental
    public static Builder builder() { return new Builder(); }

    /** @since 7.15.0 */
    @ApiStatus.Experimental
    public static final class Builder {
        private int width;
        private int height;
        private int padding;
        private int radius;
        private @Nullable Integer fill;
        private @Nullable Integer border;
        private boolean shadow;

        private Builder() {}
        /** @since 7.15.0 */
        @ApiStatus.Experimental
        public Builder width(int value) { width = value; return this; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental
        public Builder height(int value) { height = value; return this; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental
        public Builder padding(int value) { padding = value; return this; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental
        public Builder fill(int value) { fill = value; return this; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental
        public Builder border(int value) { border = value; return this; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental
        public Builder radius(int value) { radius = value; return this; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental
        public Builder shadow(boolean value) { shadow = value; return this; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental
        public Style build() { return new Style(width, height, padding, fill, border, radius, shadow); }
    }
}
