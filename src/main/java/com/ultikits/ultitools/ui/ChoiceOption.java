package com.ultikits.ultitools.ui;

import com.ultikits.ultitools.text.Text;
import java.util.Objects;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

/**
 * One option of a {@link Choice} or {@link ChoiceInput}: a value and how it is shown.
 * The caller must supply an immutable value to keep the containing intent immutable.
 * @param <T> value type
 * @param value the non-null answer
 * @param label the displayed label
 * @param tooltip optional explanatory text for a {@link Choice} button; not shown in a form's {@link ChoiceInput}
 * @param tone button meaning
 * @param icon optional button decoration
 * @param detail additional text displayed alongside the label
 */
public record ChoiceOption<T>(T value, Text label, @Nullable Text tooltip,
                              Tone tone, @Nullable UiIcon icon, @Nullable Text detail) {
    /** Creates a plain option with the original three arguments. */
    public ChoiceOption(T value, Text label, @Nullable Text tooltip) {
        this(value, label, tooltip, Tone.DEFAULT, null, null);
    }

    /** @since 7.15.0 */
    @ApiStatus.Experimental
    public ChoiceOption {
        Objects.requireNonNull(value, "value");
        Objects.requireNonNull(label, "label");
        Objects.requireNonNull(tone, "tone");
    }

    /** Creates an option without a tooltip. */
    public static <T> ChoiceOption<T> of(T value, Text label) { return new ChoiceOption<>(value, label, null); }

    /** @since 7.15.0 */
    @ApiStatus.Experimental
    public Tone tone() { return tone; }
    /** @since 7.15.0 */
    @ApiStatus.Experimental
    public @Nullable UiIcon icon() { return icon; }
    /** @since 7.15.0 */
    @ApiStatus.Experimental
    public @Nullable Text detail() { return detail; }
    /** @since 7.15.0 */
    @ApiStatus.Experimental
    public static <T> Builder<T> builder(T value, Text label) { return new Builder<>(value, label); }
    /** @since 7.15.0 */
    @ApiStatus.Experimental
    public static final class Builder<T> {
        private final T value;
        private final Text label;
        private @Nullable Text tooltip;
        private Tone tone = Tone.DEFAULT;
        private @Nullable UiIcon icon;
        private @Nullable Text detail;

        private Builder(T value, Text label) {
            this.value = Objects.requireNonNull(value, "value");
            this.label = Objects.requireNonNull(label, "label");
        }

        /** @since 7.15.0 */
        @ApiStatus.Experimental
        public Builder<T> tooltip(Text value) { tooltip = Objects.requireNonNull(value, "tooltip"); return this; }
        /** Sets the button tone. Form choice inputs ignore it.
         * @since 7.15.0 */
        @ApiStatus.Experimental
        public Builder<T> tone(Tone value) { tone = Objects.requireNonNull(value, "tone"); return this; }
        /** Sets a decorative icon. Plain dialogs and form choice inputs omit it.
         * @since 7.15.0 */
        @ApiStatus.Experimental
        public Builder<T> icon(UiIcon value) { icon = Objects.requireNonNull(value, "icon"); return this; }
        /** Adds detail to the label, including in form choice inputs.
         * @since 7.15.0 */
        @ApiStatus.Experimental
        public Builder<T> detail(Text value) { detail = Objects.requireNonNull(value, "detail"); return this; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental
        public ChoiceOption<T> build() { return new ChoiceOption<>(value, label, tooltip, tone, icon, detail); }
    }
}
