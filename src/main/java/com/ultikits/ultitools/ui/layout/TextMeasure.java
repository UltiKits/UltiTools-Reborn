package com.ultikits.ultitools.ui.layout;

import org.jetbrains.annotations.ApiStatus;

/** Advance of one resolved line in interface pixels, including any bold advance.
 * @since 7.15.0 */
@ApiStatus.Experimental
@FunctionalInterface
public interface TextMeasure {
    /** @since 7.15.0 */
    @ApiStatus.Experimental
    int width(String line, FontSize size, boolean bold);
}
