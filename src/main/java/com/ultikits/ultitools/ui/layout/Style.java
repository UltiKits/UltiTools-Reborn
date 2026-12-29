package com.ultikits.ultitools.ui.layout;

import lombok.EqualsAndHashCode;
import lombok.ToString;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

import static com.ultikits.ultitools.ui.Layout.*;

/** Immutable box style. Width and height include padding but exclude margins.
 * Zero means automatic sizing for dimensions and no upper limit for maxima.
 * Minimum and maximum sizes constrain the padded box. Fixed sizes must fit those limits.
 * Borders paint inward without moving content. Each radius is capped at half the shorter side.
 * Colors are 0xRRGGBB. A missing fill or border is transparent. The last fill or gradient wins.
 * Shadows default to 0x324059 at (+1,+1), occupy no space and stop at the page edge.
 * Offsets range from -288 to 288 horizontally and -162 to 162 vertically.
 * Setting a shadow color or offset enables the shadow. Use shadow(false) to hide it.
 * Individual sides and corners override the last shorthand, and a new shorthand resets all four.
 * @since 7.15.0 */
@ApiStatus.Experimental
@EqualsAndHashCode
@ToString
public final class Style {
    private final @Nullable Integer textColor;
    private final @Nullable FontSize fontSize;
    private final @Nullable Boolean bold;
    private final @Nullable Node.Alignment textAlign;
    private final @Nullable Integer maxLines;
    private final int width;
    private final int height;
    private final int minWidth;
    private final int minHeight;
    private final int maxWidth;
    private final int maxHeight;
    private final int paddingTop;
    private final int paddingRight;
    private final int paddingBottom;
    private final int paddingLeft;
    private final int marginTop;
    private final int marginRight;
    private final int marginBottom;
    private final int marginLeft;
    private final int topLeftRadius;
    private final int topRightRadius;
    private final int bottomRightRadius;
    private final int bottomLeftRadius;
    private final int borderWidth;
    private final int shadowColor;
    private final int shadowOffsetX;
    private final int shadowOffsetY;
    private final @Nullable Integer fill;
    private final @Nullable Integer border;
    private final @Nullable Integer gradientEnd;
    private final boolean horizontalGradient;
    private final boolean shadow;

    /** Null inherits the enclosing box value.
     * @since 7.15.0 */
    @ApiStatus.Experimental public @Nullable Integer textColor() { return textColor; }
    /** Null inherits the enclosing box value.
     * @since 7.15.0 */
    @ApiStatus.Experimental public @Nullable FontSize fontSize() { return fontSize; }
    /** Null inherits the enclosing box value.
     * @since 7.15.0 */
    @ApiStatus.Experimental public @Nullable Boolean bold() { return bold; }

    /** Horizontal alignment for each line, or null to inherit.
     * @since 7.15.0 */
    @ApiStatus.Experimental public @Nullable Node.Alignment textAlign() { return textAlign; }
    /** Line limit per label, or null to inherit.
     * @since 7.15.0 */
    @ApiStatus.Experimental public @Nullable Integer maxLines() { return maxLines; }

    private Style(Builder b) {
        textAlign = b.textAlign;
        maxLines = b.maxLines;
        validateTextLayout();
        textColor = b.textColor;
        fontSize = b.fontSize;
        bold = b.bold;
        width = range("width", b.width, 0, Integer.MAX_VALUE);
        height = range("height", b.height, 0, Integer.MAX_VALUE);
        minWidth = range("minWidth", b.minWidth, 0, Integer.MAX_VALUE);
        minHeight = range("minHeight", b.minHeight, 0, Integer.MAX_VALUE);
        maxWidth = range("maxWidth", b.maxWidth, 0, Integer.MAX_VALUE);
        maxHeight = range("maxHeight", b.maxHeight, 0, Integer.MAX_VALUE);
        paddingTop = range("paddingTop", b.paddingTop, 0, Integer.MAX_VALUE);
        paddingRight = range("paddingRight", b.paddingRight, 0, Integer.MAX_VALUE);
        paddingBottom = range("paddingBottom", b.paddingBottom, 0, Integer.MAX_VALUE);
        paddingLeft = range("paddingLeft", b.paddingLeft, 0, Integer.MAX_VALUE);
        marginTop = range("marginTop", b.marginTop, 0, Integer.MAX_VALUE);
        marginRight = range("marginRight", b.marginRight, 0, Integer.MAX_VALUE);
        marginBottom = range("marginBottom", b.marginBottom, 0, Integer.MAX_VALUE);
        marginLeft = range("marginLeft", b.marginLeft, 0, Integer.MAX_VALUE);
        topLeftRadius = range("topLeftRadius", b.topLeftRadius, 0, Integer.MAX_VALUE);
        topRightRadius = range("topRightRadius", b.topRightRadius, 0, Integer.MAX_VALUE);
        bottomRightRadius = range("bottomRightRadius", b.bottomRightRadius, 0, Integer.MAX_VALUE);
        bottomLeftRadius = range("bottomLeftRadius", b.bottomLeftRadius, 0, Integer.MAX_VALUE);
        borderWidth = range("borderWidth", b.borderWidth, 0, Integer.MAX_VALUE);
        shadowColor = b.shadowColor;
        shadowOffsetX = range("shadowOffsetX", b.shadowOffsetX, -contentWidth(), contentWidth());
        shadowOffsetY = range("shadowOffsetY", b.shadowOffsetY, -contentHeight(), contentHeight());
        fill = b.fill;
        border = b.border;
        gradientEnd = b.gradientEnd;
        horizontalGradient = b.horizontalGradient;
        shadow = b.shadow;
        LayoutChecks.rgb(textColor, "textColor");
        LayoutChecks.rgb(fill, gradientEnd == null ? "fill" : "gradientStart");
        LayoutChecks.rgb(border, "border");
        LayoutChecks.rgb(gradientEnd, "gradientEnd");
        LayoutChecks.rgb(shadowColor, "shadowColor");
        if (maxWidth != 0) range("maxWidth", maxWidth, minWidth, Integer.MAX_VALUE);
        if (maxHeight != 0) range("maxHeight", maxHeight, minHeight, Integer.MAX_VALUE);
        if (width != 0) range("width", width, minWidth, maxWidth == 0 ? Integer.MAX_VALUE : maxWidth);
        if (height != 0) range("height", height, minHeight, maxHeight == 0 ? Integer.MAX_VALUE : maxHeight);
    }

    private void validateTextLayout() {
        if (maxLines != null) LayoutChecks.positive(maxLines, "maxLines");
        if (textAlign == Node.Alignment.STRETCH) {
            throw new IllegalArgumentException("textAlign cannot stretch glyphs. Use START, CENTER or END.");
        }
    }

    private static int range(String field, int value, int min, int max) {
        if (value < min || value > max) {
            throw new IllegalArgumentException(field + " must be in [" + min + ", " + max + "], got " + value);
        }
        return value;
    }

    /** @since 7.15.0 */
    @ApiStatus.Experimental public static Builder builder() { return new Builder(); }
    /** @since 7.15.0 */
    @ApiStatus.Experimental public Builder toBuilder() { return new Builder(this); }

    /** @since 7.15.0 */
    @ApiStatus.Experimental public int width() { return width; }
    /** @since 7.15.0 */
    @ApiStatus.Experimental public int height() { return height; }
    /** @since 7.15.0 */
    @ApiStatus.Experimental public int minWidth() { return minWidth; }
    /** @since 7.15.0 */
    @ApiStatus.Experimental public int minHeight() { return minHeight; }
    /** @since 7.15.0 */
    @ApiStatus.Experimental public int maxWidth() { return maxWidth; }
    /** @since 7.15.0 */
    @ApiStatus.Experimental public int maxHeight() { return maxHeight; }
    /** @since 7.15.0 */
    @ApiStatus.Experimental public int paddingTop() { return paddingTop; }
    /** @since 7.15.0 */
    @ApiStatus.Experimental public int paddingRight() { return paddingRight; }
    /** @since 7.15.0 */
    @ApiStatus.Experimental public int paddingBottom() { return paddingBottom; }
    /** @since 7.15.0 */
    @ApiStatus.Experimental public int paddingLeft() { return paddingLeft; }
    /** @since 7.15.0 */
    @ApiStatus.Experimental public int marginTop() { return marginTop; }
    /** @since 7.15.0 */
    @ApiStatus.Experimental public int marginRight() { return marginRight; }
    /** @since 7.15.0 */
    @ApiStatus.Experimental public int marginBottom() { return marginBottom; }
    /** @since 7.15.0 */
    @ApiStatus.Experimental public int marginLeft() { return marginLeft; }
    /** @since 7.15.0 */
    @ApiStatus.Experimental public int topLeftRadius() { return topLeftRadius; }
    /** @since 7.15.0 */
    @ApiStatus.Experimental public int topRightRadius() { return topRightRadius; }
    /** @since 7.15.0 */
    @ApiStatus.Experimental public int bottomRightRadius() { return bottomRightRadius; }
    /** @since 7.15.0 */
    @ApiStatus.Experimental public int bottomLeftRadius() { return bottomLeftRadius; }
    /** @since 7.15.0 */
    @ApiStatus.Experimental public int borderWidth() { return borderWidth; }
    /** @since 7.15.0 */
    @ApiStatus.Experimental public int shadowColor() { return shadowColor; }
    /** @since 7.15.0 */
    @ApiStatus.Experimental public int shadowOffsetX() { return shadowOffsetX; }
    /** @since 7.15.0 */
    @ApiStatus.Experimental public int shadowOffsetY() { return shadowOffsetY; }
    /** Solid color or the first color of a gradient.
     * @since 7.15.0 */
    @ApiStatus.Experimental public @Nullable Integer fill() { return fill; }
    /** @since 7.15.0 */
    @ApiStatus.Experimental public @Nullable Integer border() { return border; }
    /** @since 7.15.0 */
    @ApiStatus.Experimental public @Nullable Integer gradientEnd() { return gradientEnd; }
    /** @since 7.15.0 */
    @ApiStatus.Experimental public boolean horizontalGradient() { return horizontalGradient; }
    /** @since 7.15.0 */
    @ApiStatus.Experimental public boolean shadow() { return shadow; }

    /** @since 7.15.0 */
    @ApiStatus.Experimental
    public static final class Builder {
        private int width;
        private int height;
        private int minWidth;
        private int minHeight;
        private int maxWidth;
        private int maxHeight;
        private int paddingTop;
        private int paddingRight;
        private int paddingBottom;
        private int paddingLeft;
        private int marginTop;
        private int marginRight;
        private int marginBottom;
        private int marginLeft;
        private int topLeftRadius;
        private int topRightRadius;
        private int bottomRightRadius;
        private int bottomLeftRadius;
        private int borderWidth = 1;
        private int shadowColor = 0x324059;
        private int shadowOffsetX = 1;
        private int shadowOffsetY = 1;
        private @Nullable Integer fill;
        private @Nullable Integer border;
        private @Nullable Integer gradientEnd;
        private boolean horizontalGradient;
        private boolean shadow;

        private @Nullable Integer textColor;
        private @Nullable FontSize fontSize;
        private @Nullable Boolean bold;
        private @Nullable Node.Alignment textAlign;
        private @Nullable Integer maxLines;

        /** @since 7.15.0 */
        @ApiStatus.Experimental public Builder textColor(@Nullable Integer value) { textColor = value; return this; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public Builder fontSize(@Nullable FontSize value) { fontSize = value; return this; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public Builder bold(@Nullable Boolean value) { bold = value; return this; }
        /** Align each line of descendant labels within the available width.
         * Use START, CENTER or END. Null inherits from the nearest box.
         * @since 7.15.0 */
        @ApiStatus.Experimental public Builder textAlign(@Nullable Node.Alignment value) {
            textAlign = value;
            return this;
        }
        /** Limit each descendant label to a positive line count. Extra text is available on hover.
         * Example: {@code Style.builder().maxLines(2).textAlign(Node.Alignment.CENTER).build()}.
         * Null inherits from the nearest box. The default has no limit.
         * @since 7.15.0 */
        @ApiStatus.Experimental public Builder maxLines(@Nullable Integer value) {
            maxLines = value;
            return this;
        }
        private Builder() {}

        private Builder(Style source) {
            textColor = source.textColor;
            fontSize = source.fontSize;
            bold = source.bold;
            textAlign = source.textAlign;
            maxLines = source.maxLines;
            width = source.width;
            height = source.height;
            minWidth = source.minWidth;
            minHeight = source.minHeight;
            maxWidth = source.maxWidth;
            maxHeight = source.maxHeight;
            paddingTop = source.paddingTop;
            paddingRight = source.paddingRight;
            paddingBottom = source.paddingBottom;
            paddingLeft = source.paddingLeft;
            marginTop = source.marginTop;
            marginRight = source.marginRight;
            marginBottom = source.marginBottom;
            marginLeft = source.marginLeft;
            topLeftRadius = source.topLeftRadius;
            topRightRadius = source.topRightRadius;
            bottomRightRadius = source.bottomRightRadius;
            bottomLeftRadius = source.bottomLeftRadius;
            borderWidth = source.borderWidth;
            shadowColor = source.shadowColor;
            shadowOffsetX = source.shadowOffsetX;
            shadowOffsetY = source.shadowOffsetY;
            fill = source.fill;
            border = source.border;
            gradientEnd = source.gradientEnd;
            horizontalGradient = source.horizontalGradient;
            shadow = source.shadow;
        }

        /** @since 7.15.0 */
        @ApiStatus.Experimental public Builder padding(int value) {
            paddingTop = paddingRight = paddingBottom = paddingLeft = value;
            return this;
        }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public Builder margin(int value) {
            marginTop = marginRight = marginBottom = marginLeft = value;
            return this;
        }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public Builder radius(int value) {
            topLeftRadius = topRightRadius = bottomRightRadius = bottomLeftRadius = value;
            return this;
        }
        /** Interpolates from left to right. In a measured 288 by 162 box with a one-pixel border,
         * this added about 76 KiB over a solid fill. Prefer solid fills for repeated controls.
         * Pages above 160 KiB log a warning and above 256 KiB fall back to a plain dialog.
         * @since 7.15.0 */
        @ApiStatus.Experimental public Builder horizontalGradient(int start, int end) {
            fill = start;
            gradientEnd = end;
            horizontalGradient = true;
            return this;
        }
        /** Interpolates from top to bottom. In a measured 288 by 162 box with a one-pixel border,
         * this added about 66 KiB over a solid fill. Prefer solid fills for repeated controls.
         * Pages above 160 KiB log a warning and above 256 KiB fall back to a plain dialog.
         * @since 7.15.0 */
        @ApiStatus.Experimental public Builder verticalGradient(int start, int end) {
            fill = start;
            gradientEnd = end;
            horizontalGradient = false;
            return this;
        }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public Builder width(int value) { width = value; return this; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public Builder height(int value) { height = value; return this; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public Builder minWidth(int value) { minWidth = value; return this; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public Builder minHeight(int value) { minHeight = value; return this; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public Builder maxWidth(int value) { maxWidth = value; return this; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public Builder maxHeight(int value) { maxHeight = value; return this; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public Builder paddingTop(int value) { paddingTop = value; return this; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public Builder paddingRight(int value) { paddingRight = value; return this; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public Builder paddingBottom(int value) { paddingBottom = value; return this; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public Builder paddingLeft(int value) { paddingLeft = value; return this; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public Builder marginTop(int value) { marginTop = value; return this; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public Builder marginRight(int value) { marginRight = value; return this; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public Builder marginBottom(int value) { marginBottom = value; return this; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public Builder marginLeft(int value) { marginLeft = value; return this; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public Builder topLeftRadius(int value) { topLeftRadius = value; return this; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public Builder topRightRadius(int value) { topRightRadius = value; return this; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public Builder bottomRightRadius(int value) { bottomRightRadius = value; return this; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public Builder bottomLeftRadius(int value) { bottomLeftRadius = value; return this; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public Builder borderWidth(int value) { borderWidth = value; return this; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public Builder shadowColor(int value) {
            shadowColor = value;
            shadow = true;
            return this;
        }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public Builder shadowOffsetX(int value) {
            shadowOffsetX = value;
            shadow = true;
            return this;
        }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public Builder shadowOffsetY(int value) {
            shadowOffsetY = value;
            shadow = true;
            return this;
        }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public Builder fill(int value) { return fill(Integer.valueOf(value)); }
        /** Pass null to clear the fill.
         * @since 7.15.0 */
        @ApiStatus.Experimental public Builder fill(@Nullable Integer value) {
            fill = value;
            gradientEnd = null;
            horizontalGradient = false;
            return this;
        }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public Builder border(int value) { return border(Integer.valueOf(value)); }
        /** Pass null to clear the border.
         * @since 7.15.0 */
        @ApiStatus.Experimental public Builder border(@Nullable Integer value) { border = value; return this; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public Builder shadow(boolean value) { shadow = value; return this; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public Style build() { return new Style(this); }
    }
}
