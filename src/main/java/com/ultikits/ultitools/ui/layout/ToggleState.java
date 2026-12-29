package com.ultikits.ultitools.ui.layout;

import com.ultikits.ultitools.text.Text;
import java.util.Objects;
import org.jetbrains.annotations.ApiStatus;

/** Current switch values, before a click. Example:
 * {@code ToggleState.builder(Text.plain("Music")).on(true).build()}.
 * @since 7.15.0 */
@ApiStatus.Experimental
public final class ToggleState implements PartState {
    private final Text name;
    private final boolean on;
    private final boolean enabled;
    private final boolean clickable;

    @Override public int index() { return -1; }
    @Override public boolean selected() { return on; }
    @Override public boolean clickable() { return clickable; }

    private ToggleState(Builder b) {
        name = b.name;
        on = b.on;
        enabled = b.enabled;
        clickable = enabled && b.clickable;
    }

    /** Localized single-line caption.
     * @since 7.15.0 */
    @ApiStatus.Experimental public Text name() { return name; }
    /** @since 7.15.0 */
    @ApiStatus.Experimental public boolean on() { return on; }
    /** @since 7.15.0 */
    @ApiStatus.Experimental public boolean enabled() { return enabled; }
    /** Starts off and enabled.
     * @since 7.15.0 */
    @ApiStatus.Experimental public static Builder builder(Text name) { return new Builder(name); }

    /** @since 7.15.0 */
    @ApiStatus.Experimental
    public static final class Builder {
        private final Text name;
        private boolean on;
        private boolean enabled = true;
        private boolean clickable;

        /** @since 7.15.0 */
        @ApiStatus.Experimental public Builder clickable(boolean value) { clickable = value; return this; }

        private Builder(Text name) { this.name = Objects.requireNonNull(name); }

        /** @since 7.15.0 */
        @ApiStatus.Experimental public Builder on(boolean value) { on = value; return this; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public Builder enabled(boolean value) { enabled = value; return this; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public ToggleState build() { return new ToggleState(this); }
    }
}
