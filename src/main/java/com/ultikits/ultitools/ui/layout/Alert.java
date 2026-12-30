package com.ultikits.ultitools.ui.layout;

import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.Tone;
import java.util.Objects;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

/** A tone-bordered notice. Set key and hint on the built action view.
 * Rapid clicks are dropped by default. To preserve them, set a unique {@code key} and change it for each new record.
 * <pre>{@code
 * var view = Alert.<String>builder(Text.plain("Inventory")).action(Text.plain("Refresh"), "refresh").build();
 * }</pre>
 * @since 7.15.0 */
@ApiStatus.Experimental
public final class Alert {
    private Alert() {}

    /** @since 7.15.0 */
    @ApiStatus.Experimental public static <A> Builder<A> builder(Text title) {
        return new Builder<>(title);
    }

    /** Configure the slots before building an immutable view.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public static final class Builder<A> {
        private final Text title;
        private Text label;
        private A action;
        private Node<A> icon;
        private Text description;
        private Tone tone = Tone.WARNING;

        private Builder(Text title) { this.title = Objects.requireNonNull(title); }

        /** @since 7.15.0 */
        @ApiStatus.Experimental public Builder<A> icon(Node<A> value) {
            icon = Objects.requireNonNull(value);
            return this;
        }

        /** @since 7.15.0 */
        @ApiStatus.Experimental public Builder<A> description(Text value) {
            description = Objects.requireNonNull(value);
            return this;
        }

        /** @since 7.15.0 */
        @ApiStatus.Experimental public Builder<A> tone(Tone value) {
            tone = Objects.requireNonNull(value);
            return this;
        }

        /** A null value displays a disabled action.
         * @since 7.15.0 */
        @ApiStatus.Experimental public Builder<A> action(Text name, @Nullable A value) {
            label = Objects.requireNonNull(name);
            action = value;
            return this;
        }

        /** @since 7.15.0 */
        @ApiStatus.Experimental public PartComponent<A,AlertPart,ControlState> build() {
            return new View<>(title, description, icon, label, action, tone).create();
        }
    }

    private record View<A>(Text title, Text description, Node<A> icon, Text label, A action, Tone tone) {
        PartComponent<A,AlertPart,ControlState> create() {
            var builder = PartComponent.<A,AlertPart,ControlState>builder("Alert").arrangeable();
            if (label != null) builder.targets();
            return builder.packed(this::packed).plain(this::plain).build();
        }

        Node<A> packed(BuildScope scope, PartComponent<A,AlertPart,ControlState> parts) {
            var theme = scope.theme();
            var state = ControlState.builder(title).tone(tone).enabled(label == null || action != null).clickable(action != null).build();
            var frame = new DisplayFrame<>(scope,parts,AlertPart.BODY,state);
            frame.add(AlertPart.ICON,Style.builder(),icon);
            frame.headings(AlertPart.TITLE,AlertPart.DESCRIPTION,title,description);
            frame.action(AlertPart.ACTION,label,action);
            return frame.notice(Style.builder().width(scope.defaultWidth()).padding(6).radius(4)
                    .fill(theme.surface()).border(DisplayFrame.color(theme,tone)),AlertPart.ICON);
        }

        Node<A> plain(BuildScope scope, PartComponent<A,AlertPart,ControlState> parts) {
            var lines = new java.util.ArrayList<Node<A>>();
            if (icon != null) lines.add(icon);
            lines.add(Node.text(title));
            if (description != null) lines.add(Node.text(description));
            if (label != null) {
                var name = DataLabels.singleName(scope,label);
                lines.add(parts.target(name,action,Node.text(name)));
            }
            return Node.column(0,lines);
        }
    }
}
