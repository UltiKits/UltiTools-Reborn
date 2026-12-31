package com.ultikits.ultitools.ui.dialog;

import com.ultikits.ultitools.ui.Tone;
import com.ultikits.ultitools.ui.UiIcon;
import com.ultikits.ultitools.ui.layout.Theme;
import java.util.List;
import net.kyori.adventure.text.Component;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

/**
 * Immutable, already-localized dialog description without Paper registry objects.
 * @param title screen title
 * @param body body lines in display order
 * @param inputs form controls in display order
 * @param buttons primary actions in display order
 * @param exit optional exit action
 * @param kind arrangement of the actions
 * @param escapeCloses whether Escape may dismiss the screen
 */
@ApiStatus.Internal
public record DialogModel(Component title, List<Component> body, List<Input> inputs,
                          List<Button> buttons, @Nullable Button exit, Kind kind, boolean escapeCloses,
                          @Nullable UiIcon icon, @Nullable Component summary, @Nullable Component status, int columns,
                          @Nullable Theme theme) {
    DialogModel inherit(@Nullable Theme fallback) {
        if (theme != null || fallback == null) return this;
        return new DialogModel(title, body, inputs, buttons, exit, kind, escapeCloses, icon, summary, status, columns, fallback);
    }

    public DialogModel(Component title, List<Component> body, List<Input> inputs, List<Button> buttons,
                       @Nullable Button exit, Kind kind, boolean escapeCloses) {
        this(title, body, inputs, buttons, exit, kind, escapeCloses, null, null, null, 1, null);
    }

    /** Copies all collections before publication. */
    public DialogModel {
        body = List.copyOf(body);
        inputs = List.copyOf(inputs);
        buttons = List.copyOf(buttons);
    }

    /** Position-only wire key, independent of module keys and Paper's reserved callback id. */
    static String inputKey(int index) {
        return "i" + index;
    }

    /** Paper-independent action layout. */
    @ApiStatus.Internal
    public enum Kind {
        NOTICE, CONFIRMATION, MULTI_ACTION,
        /** A native notice whose sole action uses the exit slot of a choice. */
        EXIT_ONLY
    }

    /**
     * One rendered action.
     * @param label button label
     * @param tooltip optional hover text
     * @param role semantic action
     */
    @ApiStatus.Internal
    public record Button(Component label, @Nullable Component tooltip, ButtonRole role,
                         Tone tone, @Nullable UiIcon icon, @Nullable Component detail) {
        public Button(Component label, @Nullable Component tooltip, ButtonRole role) {
            this(label, tooltip, role, role instanceof ButtonRole.Yes ? Tone.PRIMARY : Tone.DEFAULT, null, null);
        }
    }

    /** A form control; positional wire keys are mapped back to the original handles on submission. */
    @ApiStatus.Internal
    public sealed interface Input permits Text, Toggle, Single, Range {
        /** Positional wire key, not the module's form input key. */
        String key();
        /** Already-localized control label. */
        Component label();
    }

    /**
     * Text control.
     * @param key input key
     * @param label rendered label
     * @param initial initial text
     * @param maxLength maximum UTF-16 length
     * @param maxLines maximum line count
     * @param panelWidth width of the panel text box
     */
    @ApiStatus.Internal
    public record Text(String key, Component label, String initial, int maxLength, int maxLines, int panelWidth) implements Input {
        @Override public String toString() { return "Text[" + key + ']'; }

        public Text(String key, Component label, String initial, int maxLength, int maxLines) {
            this(key,label,initial,maxLength,maxLines,278);
        }
    }

    /**
     * Boolean control.
     * @param key input key
     * @param label rendered label
     * @param initial initial checked state
     */
    @ApiStatus.Internal
    public record Toggle(String key, Component label, boolean initial) implements Input {
        @Override public String toString() { return "Toggle[" + key + ']'; }
    }

    /**
     * Single-option control.
     * @param key input key
     * @param label rendered label
     * @param options ordered options with positional wire identifiers
     */
    @ApiStatus.Internal
    public record Single(String key, Component label, List<Option> options) implements Input {
        @Override public String toString() { return "Single[" + key + ']'; }

        /** Copies options before publication. */
        public Single { options = List.copyOf(options); }
    }

    /**
     * One option, identified independently of the domain value's string representation.
     * @param id positional wire identifier
     * @param display rendered label
     * @param initial whether initially selected
     */
    @ApiStatus.Internal
    public record Option(String id, Component display, boolean initial, @Nullable Component detail) {
        @Override public String toString() { return "Option[" + id + ']'; }

        public Option(String id, Component display, boolean initial) {
            this(id, display, initial, null);
        }
    }

    /**
     * Single-precision numeric control.
     * @param key input key
     * @param label rendered label
     * @param start inclusive minimum
     * @param end inclusive maximum
     * @param step positive increment
     * @param labelFormat client value and caption order for packed sliders
     * @param panelWidth width of the panel slider
     * @param initial initial value
     */
    @ApiStatus.Internal
    public record Range(String key, Component label, float start, float end, float step, float initial,
                        int panelWidth, String labelFormat) implements Input {
        @Override public String toString() { return "Range[" + key + ']'; }

        static final String DEFAULT_FORMAT = "%2$s%1$s";

        public Range(String key, Component label, float start, float end, float step, float initial, int panelWidth) {
            this(key,label,start,end,step,initial,panelWidth,DEFAULT_FORMAT);
        }
        public Range(String key, Component label, float start, float end, float step, float initial) {
            this(key,label,start,end,step,initial,128);
        }
    }
}
