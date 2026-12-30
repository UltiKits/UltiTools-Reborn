package com.ultikits.ultitools.ui.layout;

import com.ultikits.ultitools.text.Text;
import org.jetbrains.annotations.ApiStatus;

/** Page slots. PLATE radii are limited to 0..7 to cover the native focus outline.
 * With the controls pack at GUI scales 1 to 4, radii 5..7 keep their vertical
 * extent and use a horizontal radius of 4 pixels.
 * Example: {@code builder.style(LayoutPart.TITLE, (s, title) -> s.bold(false))}.
 * Include a {@code default} branch in switches to handle future parts.
 * @since 7.15.0 */
@ApiStatus.Experimental
public enum LayoutPart implements Part<LayoutPart.State> {
    TITLE, LEAVE, PLATE;

    /** Page context shared by all layout parts.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public static final class State {
        private final Text title;
        @ApiStatus.Internal public State(Text title) { this.title = title; }

        /** @since 7.15.0 */
        @ApiStatus.Experimental public Text title() { return title; }
    }
}
