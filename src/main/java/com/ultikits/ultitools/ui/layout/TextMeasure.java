package com.ultikits.ultitools.ui.layout;

import java.util.List;
import org.jetbrains.annotations.ApiStatus;

/** Advance of one resolved line in interface pixels, including any bold advance.
 * Sum fractional advances across all runs and round only the final line width.
 * @since 7.15.0 */
@ApiStatus.Experimental
@ApiStatus.Internal
@FunctionalInterface
public interface TextMeasure {
    /** The current viewer accepted the optional curve font renderer. */
    @ApiStatus.Internal
    interface Curves extends TextMeasure {}

    /** Advances a line without rounding the previous prefix. */
    @ApiStatus.Internal
    interface Cursor {
        void add(int codePoint, boolean bold);
        int width(boolean ellipsis, boolean bold);
    }

    /** Whole-line measures can instead use bounded searches at character boundaries. */
    default @org.jetbrains.annotations.Nullable Cursor cursor(FontSize size) { return null; }

    /** Wrapping may bound the estimate for an unsupported grapheme by the local line width.
     * @since 7.16.0 */
    @ApiStatus.Experimental
    @ApiStatus.Internal
    default int wrappedWidth(List<DrawCommand.Run> runs, FontSize size, int limit) {
        return width(runs, size);
    }

    /** @since 7.15.0 */
    @ApiStatus.Experimental
    @ApiStatus.Internal
    int width(List<DrawCommand.Run> runs, FontSize size);
}
