package com.ultikits.ultitools.ui.layout;

import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.FormInput;
import com.ultikits.ultitools.ui.UiIcon;
import java.util.List;
import java.util.Objects;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

/** Immutable layout description. Implement {@link UiComponent} to compose nodes with your own parameters.
 * @since 7.15.0 */
@ApiStatus.Experimental
public sealed interface Node<A> permits UiComponent, Node.Flow, Node.Fill, Node.Space, Node.Align,
        Node.Box, Node.Label, Node.Icon, Node.Target, Node.Stack, Node.Sprite, Node.Image, Node.NativeControl,
        Node.Overlay {
    /** @since 7.15.0 */
    @ApiStatus.Experimental
    enum Direction { ROW, COLUMN, GRID }
    /** @since 7.15.0 */
    @ApiStatus.Experimental
    enum Alignment { START, CENTER, END }
    /** @since 7.15.0 */
    @ApiStatus.Experimental
    enum Overflow { WRAP, ELLIPSIS }

    /** @since 7.15.0 */
    @ApiStatus.Experimental
    record Flow<A>(Direction direction, int columns, int gap, Alignment crossAxis, List<Node<A>> children)
            implements Node<A> {
        /** @since 7.15.0 */
        @ApiStatus.Experimental
        public Flow {
            Objects.requireNonNull(direction, "direction");
            Objects.requireNonNull(crossAxis, "crossAxis");
            LayoutChecks.positive(columns, "columns");
            LayoutChecks.size(gap, "gap");
            children = List.copyOf(children);
        }
    }

    /** @since 7.15.0 */
    @ApiStatus.Experimental
    @SafeVarargs
    static <A> Node<A> row(int gap, Node<A>... children) {
        return row(gap, List.of(children));
    }
    /** @since 7.15.0 */
    @ApiStatus.Experimental
    static <A> Node<A> row(int gap, List<? extends Node<A>> children) {
        return new Flow<>(Direction.ROW, 1, gap, Alignment.CENTER, List.copyOf(children));
    }
    /** @since 7.15.0 */
    @ApiStatus.Experimental
    @SafeVarargs
    static <A> Node<A> column(int gap, Node<A>... children) {
        return column(gap, List.of(children));
    }
    /** @since 7.15.0 */
    @ApiStatus.Experimental
    static <A> Node<A> column(int gap, List<? extends Node<A>> children) {
        return new Flow<>(Direction.COLUMN, 1, gap, Alignment.START, List.copyOf(children));
    }
    /** @since 7.15.0 */
    @ApiStatus.Experimental
    @SafeVarargs
    static <A> Node<A> grid(int columns, int gap, Node<A>... children) {
        return grid(columns, gap, List.of(children));
    }
    /** @since 7.15.0 */
    @ApiStatus.Experimental
    static <A> Node<A> grid(int columns, int gap, List<? extends Node<A>> children) {
        return new Flow<>(Direction.GRID, columns, gap, Alignment.START, List.copyOf(children));
    }
    /** Shares remaining space on the parent flow's main axis in proportion to weight.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    record Fill<A>(int weight, Node<A> child) implements Node<A> {
        /** @since 7.15.0 */
        @ApiStatus.Experimental
        public Fill {
            LayoutChecks.positive(weight, "weight");
            Objects.requireNonNull(child, "child");
        }
    }
    /** @since 7.15.0 */
    @ApiStatus.Experimental
    static <A> Node<A> fill(Node<A> child) { return new Fill<>(1, child); }
    /** @since 7.15.0 */
    @ApiStatus.Experimental
    record Space<A>(int width, int height) implements Node<A> {
        /** @since 7.15.0 */
        @ApiStatus.Experimental
        public Space {
            LayoutChecks.dimensions(width, height);
        }
    }
    /** @since 7.15.0 */
    @ApiStatus.Experimental
    record Align<A>(Alignment horizontal, Alignment vertical, Node<A> child) implements Node<A> {
        /** @since 7.15.0 */
        @ApiStatus.Experimental
        public Align {
            Objects.requireNonNull(horizontal, "horizontal");
            Objects.requireNonNull(vertical, "vertical");
            Objects.requireNonNull(child, "child");
        }
    }
    /** @since 7.15.0 */
    @ApiStatus.Experimental
    record Box<A>(Style style, Node<A> child) implements Node<A> {
        /** @since 7.15.0 */
        @ApiStatus.Experimental
        public Box {
            Objects.requireNonNull(style, "style");
            Objects.requireNonNull(child, "child");
        }
    }
    /** @since 7.15.0 */
    @ApiStatus.Experimental
    static <A> Node<A> box(Style style, Node<A> child) { return new Box<>(style, child); }

    /** A null color inherits the theme's text color.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    record Label<A>(Text text, FontSize size, @Nullable Integer color, boolean bold, Overflow overflow)
            implements Node<A> {
        /** @since 7.15.0 */
        @ApiStatus.Experimental
        public Label {
            Objects.requireNonNull(text, "text");
            Objects.requireNonNull(size, "size");
            Objects.requireNonNull(overflow, "overflow");
        }
    }
    /** @since 7.15.0 */
    @ApiStatus.Experimental
    static <A> Node<A> text(Text text) { return new Label<>(text, FontSize.BODY, null, false, Overflow.WRAP); }
    /** @since 7.15.0 */
    @ApiStatus.Experimental
    record Icon<A>(UiIcon icon, int size) implements Node<A> {
        /** @since 7.15.0 */
        @ApiStatus.Experimental
        public Icon {
            Objects.requireNonNull(icon, "icon");
            LayoutChecks.size(size, "size");
        }
    }

    /** Wrap any content in a named click target. A null action is reserved for a hover-only hint.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    record Target<A>(Text name, @Nullable A action, @Nullable Text hint, @Nullable String key, Node<A> child)
            implements Node<A> {
        /** @since 7.15.0 */
        @ApiStatus.Experimental
        public Target {
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(child, "child");
            if (action == null && hint == null) { throw new IllegalArgumentException("Missing action or hint"); }
        }
    }
    /** @since 7.15.0 */
    @ApiStatus.Experimental
    static <A> Node<A> button(Text name, A action) {
        return new Target<>(name, Objects.requireNonNull(action, "action"), null, null,
                (UiComponent<A>) scope -> box(Style.builder().padding(4).fill(scope.theme().surface())
                        .border(scope.theme().border()).radius(2).build(), text(name)));
    }

    /** Position relative to the enclosing stack.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    record At<A>(int x, int y, Node<A> child) {
        /** @since 7.15.0 */
        @ApiStatus.Experimental
        public At {
            LayoutChecks.size(x, "x");
            LayoutChecks.size(y, "y");
            Objects.requireNonNull(child, "child");
        }
    }
    /** Later entries paint above earlier ones.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    record Stack<A>(int width, int height, List<At<A>> layers) implements Node<A> {
        /** @since 7.15.0 */
        @ApiStatus.Experimental
        public Stack {
            LayoutChecks.dimensions(width, height);
            layers = List.copyOf(layers);
        }
    }
    /** @since 7.15.0 */
    @ApiStatus.Experimental
    record Sprite<A>(String id, int width, int height, int tint) implements Node<A> {
        /** @since 7.15.0 */
        @ApiStatus.Experimental
        public Sprite {
            Objects.requireNonNull(id, "id");
            LayoutChecks.dimensions(width, height);
        }
    }
    /** @since 7.15.0 */
    @ApiStatus.Experimental
    record Image<A>(String reference, int width, int height) implements Node<A> {
        /** @since 7.15.0 */
        @ApiStatus.Experimental
        public Image {
            Objects.requireNonNull(reference, "reference");
            LayoutChecks.dimensions(width, height);
        }
    }
    /** @since 7.15.0 */
    @ApiStatus.Experimental
    record NativeControl<A>(FormInput<?> input, int width, int height) implements Node<A> {
        /** @since 7.15.0 */
        @ApiStatus.Experimental
        public NativeControl {
            Objects.requireNonNull(input, "input");
            LayoutChecks.dimensions(width, height);
        }
    }
    /**
     * Only the anchor takes space in the parent. The popup uses the canvas bounds and paints last,
     * below the anchor if possible, otherwise above it. Align left unless the right edge would overflow,
     * then align right. An outside click dismisses it. Only one overlay and no native controls may
     * appear on a canvas with a popup.
     * @since 7.15.0
     */
    @ApiStatus.Experimental
    record Overlay<A>(Node<A> anchor, Node<A> popup, Text dismissName, A dismissAction) implements Node<A> {
        /** @since 7.15.0 */
        @ApiStatus.Experimental
        public Overlay {
            Objects.requireNonNull(anchor, "anchor");
            Objects.requireNonNull(popup, "popup");
            Objects.requireNonNull(dismissName, "dismissName");
            Objects.requireNonNull(dismissAction, "dismissAction");
        }
    }
}
