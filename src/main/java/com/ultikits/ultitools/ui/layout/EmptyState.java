package com.ultikits.ultitools.ui.layout;

import com.ultikits.ultitools.text.Text;
import java.util.Objects;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

/** A centered placeholder. Set key and hint on the built action view.
 * Rapid clicks are dropped by default. To preserve them, set a unique {@code key} and change it for each new record.
 * <pre>{@code
 * var view = EmptyState.<String>builder(Text.plain("Inventory")).action(Text.plain("Refresh"), "refresh").build();
 * }</pre>
 * @since 7.15.0 */
@ApiStatus.Experimental
public final class EmptyState {
    private EmptyState() {}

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

        /** A null value displays a disabled action.
         * @since 7.15.0 */
        @ApiStatus.Experimental public Builder<A> action(Text name, @Nullable A value) {
            label = Objects.requireNonNull(name);
            action = value;
            return this;
        }

        /** @since 7.15.0 */
        @ApiStatus.Experimental public PartComponent<A,EmptyStatePart,ControlState> build() {
            return new View<>(title, description, icon, label, action).create();
        }
    }

    private record View<A>(Text title, Text description, Node<A> icon, Text label, A action) {
        PartComponent<A,EmptyStatePart,ControlState> create() {
            var builder = PartComponent.<A,EmptyStatePart,ControlState>builder("EmptyState").arrangeable();
            if (label != null) builder.targets();
            return builder.packed(this::packed).plain(this::plain).build();
        }

        Node<A> packed(BuildScope scope, PartComponent<A,EmptyStatePart,ControlState> parts) {
            var theme = scope.theme();
            var state = ControlState.builder(title).enabled(label == null || action != null).clickable(action != null).build();
            var frame = new DisplayFrame<>(scope,parts,EmptyStatePart.BODY,state);
            frame.add(EmptyStatePart.ICON,Style.builder(),icon);
            frame.headings(EmptyStatePart.TITLE,EmptyStatePart.DESCRIPTION,title,description);
            frame.action(EmptyStatePart.ACTION,label,action);
            return frame.centered(Style.builder().width(scope.defaultWidth()).padding(6).radius(4)
                    .fill(theme.surface()).border(theme.border()));
        }

        Node<A> plain(BuildScope scope, PartComponent<A,EmptyStatePart,ControlState> parts) {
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
