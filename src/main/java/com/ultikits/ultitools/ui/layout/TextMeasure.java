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

    /** @since 7.15.0 */
    @ApiStatus.Experimental
    @ApiStatus.Internal
    int width(List<DrawCommand.Run> runs, FontSize size);
}
