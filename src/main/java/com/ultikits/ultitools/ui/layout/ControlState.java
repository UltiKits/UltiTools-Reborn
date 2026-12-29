package com.ultikits.ultitools.ui.layout;

import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.Tone;
import org.jetbrains.annotations.ApiStatus;

/** State for one control or repeated item. Index is zero-based, value is the represented
 * number or page. Example: {@code ControlState.builder(Text.plain("Music")).selected(true).build()}.
 * @since 7.15.0 */
@ApiStatus.Experimental
public final class ControlState implements PartState {
    private final Text name;
    private final int index;
    private final int value;
    private final boolean enabled;
    private final boolean clickable;
    private final boolean selected;
    private final Tone tone;

    private ControlState(Builder b) {
        name = b.name;
        index = b.index;
        value = b.value;
        enabled = b.enabled;
        clickable = enabled && b.clickable;
        selected = b.selected;
        tone = b.tone;
    }
    /** @since 7.15.0 */
    @ApiStatus.Experimental public Text name() { return name; }
    /** @since 7.15.0 */
    @ApiStatus.Experimental public int index() { return index; }
    /** @since 7.15.0 */
    @ApiStatus.Experimental public int value() { return value; }
    /** Whether the control is enabled, including its selected choices.
     * @since 7.15.0 */
    @ApiStatus.Experimental public boolean enabled() { return enabled; }
    /** Whether this item can trigger its action now. Selected choices cannot, but checked boxes can.
     * Disabled controls always return false.
     * @since 7.15.0 */
    @ApiStatus.Experimental public boolean clickable() { return clickable; }
    /** @since 7.15.0 */
    @ApiStatus.Experimental public boolean selected() { return selected; }
    /** @since 7.15.0 */
    @ApiStatus.Experimental public Tone tone() { return tone; }
    /** @since 7.15.0 */
    @ApiStatus.Experimental public static Builder builder(Text name) { return new Builder(name); }

    /** @since 7.15.0 */
    @ApiStatus.Experimental
    public static final class Builder {
        private final Text name;
        private int index = -1;
        private int value;
        private boolean enabled = true;
        private boolean clickable;
        private boolean selected;
        private Tone tone = Tone.DEFAULT;
        private Builder(Text name) { this.name = java.util.Objects.requireNonNull(name); }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public Builder index(int n) { index = n; return this; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public Builder value(int n) { value = n; return this; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public Builder enabled(boolean b) { enabled = b; return this; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public Builder clickable(boolean b) { clickable = b; return this; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public Builder selected(boolean b) { selected = b; return this; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public Builder tone(Tone value) { tone = java.util.Objects.requireNonNull(value); return this; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public ControlState build() { return new ControlState(this); }
    }
}
