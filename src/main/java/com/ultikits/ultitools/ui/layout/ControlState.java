package com.ultikits.ultitools.ui.layout;

import com.ultikits.ultitools.text.Text;
import org.jetbrains.annotations.ApiStatus;

/** State for one control or repeated item. Index is zero-based, value is the represented
 * number or page. Example: {@code ControlState.builder(Text.plain("Music")).selected(true).build()}.
 * @since 7.15.0 */
@ApiStatus.Experimental
public final class ControlState {
    private final Text name;
    private final int index, value;
    private final boolean enabled, selected, primary;

    private ControlState(Builder b) {
        name = b.name;
        index = b.index;
        value = b.value;
        enabled = b.enabled;
        selected = b.selected;
        primary = b.primary;
    }
    /** @since 7.15.0 */
    @ApiStatus.Experimental public Text name() { return name; }
    /** @since 7.15.0 */
    @ApiStatus.Experimental public int index() { return index; }
    /** @since 7.15.0 */
    @ApiStatus.Experimental public int value() { return value; }
    /** @since 7.15.0 */
    @ApiStatus.Experimental public boolean enabled() { return enabled; }
    /** @since 7.15.0 */
    @ApiStatus.Experimental public boolean selected() { return selected; }
    /** @since 7.15.0 */
    @ApiStatus.Experimental public boolean primary() { return primary; }
    /** @since 7.15.0 */
    @ApiStatus.Experimental public static Builder builder(Text name) { return new Builder(name); }

    /** @since 7.15.0 */
    @ApiStatus.Experimental
    public static final class Builder {
        private final Text name;
        private int index, value;
        private boolean enabled = true, selected, primary;
        private Builder(Text name) { this.name = java.util.Objects.requireNonNull(name); }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public Builder index(int n) { index = n; return this; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public Builder value(int n) { value = n; return this; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public Builder enabled(boolean b) { enabled = b; return this; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public Builder selected(boolean b) { selected = b; return this; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public Builder primary(boolean b) { primary = b; return this; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public ControlState build() { return new ControlState(this); }
    }
}
