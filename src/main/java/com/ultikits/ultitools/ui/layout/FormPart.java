package com.ultikits.ultitools.ui.layout;

import com.ultikits.ultitools.ui.FormInput;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

/** Form slots. Example: {@code builder.style(FormPart.INPUT, (s, state) -> s.radius(3))}.
 * INPUT takes widths 106, 194 or 282 and a uniform radius up to 8. TRACK takes 110, 178 or 266.
 * INPUT and TRACK renderers wrap the caption, leaving the native editor or slider interactive.
 * LABEL content has a ten-pixel line. SUBMIT uses 108 by 15 pixels and options use 278 by 20.
 * INPUT textColor (nearest of eight) and THUMB fill (nearest of four) apply to the whole page.
 * Include a {@code default} branch in switches to handle future parts.
 * @since 7.15.0 */
@ApiStatus.Experimental
public enum FormPart implements Part<FormPart.State> {
    SUBMIT,
    /** Native text color is shared across inputs. Choose a fill with enough contrast for that color. */
    INPUT,
    /** Native slider digits cannot be recolored independently. Choose a contrasting fill for wide tracks. */
    TRACK,
    THUMB, TOGGLE, CHOICE, LABEL;

    /** Option index starts at zero. Other slots use -1. SUBMIT has no field.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public static final class State {
        private final FormInput<?> field;
        private final int index;
        private final Object value;

        State(FormInput<?> field, int index, Object value) {
            this.field = field;
            this.index = index;
            this.value = value;
        }

        /** @since 7.15.0 */
        @ApiStatus.Experimental public @Nullable FormInput<?> field() { return field; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public int index() { return index; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public @Nullable Object value() { return value; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public boolean on() { return Boolean.TRUE.equals(value); }
    }
}
