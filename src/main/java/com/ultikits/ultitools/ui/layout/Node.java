package com.ultikits.ultitools.ui.layout;

import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.FormInput;
import com.ultikits.ultitools.ui.UiIcon;
import java.util.List;
import java.util.Objects;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

/** Immutable layout description. Implement {@link UiComponent} to compose nodes with your own parameters.
 * Future releases may add node types. Include a {@code default} branch in switches.
 * Rows, columns and grids accept lists whose actions implement a shared interface.
 * <pre>{@code
 * sealed interface Action permits Open {}
 * record Open(String name) implements Action {}
 * var buttons = names.stream().map(n -> Node.button(Text.plain(n), new Open(n))).toList();
 * Node<Action> page = Node.column(4, buttons);
 * }</pre>
 * @since 7.15.0 */
@ApiStatus.Experimental
public sealed interface Node<A> permits UiComponent, Node.Flow, Node.Fill, Node.Flexible, Node.Space, Node.Align,
        Node.Box, Node.Label, Node.Icon, Node.Target, Node.Stack, Node.Sprite, Node.Image, Node.NativeControl,
        Node.Overlay {
    /** Future releases may add values. Include a {@code default} branch in switches.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    enum Direction { ROW, COLUMN, GRID }
    /** Future releases may add values. Include a {@code default} branch in switches.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    enum Alignment { START, CENTER, END }
    /** Future releases may add values. Include a {@code default} branch in switches.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    enum Overflow { WRAP, ELLIPSIS }

    /**
     * A row or column offers each ordinary child the parent's maximum dimensions.
     * It sums their main dimensions and gaps, then distributes any remainder to fills.
     * A row inside a column therefore uses its natural width unless it has a fill or
     * a child that takes all the width. The largest child sets the cross dimension.
     * Rows center children vertically by default. Columns align them to the left.
     * A grid takes all the width, divides it equally after gaps (extra pixels go to
     * the leftmost columns) and uses the tallest cell in each row. Its cross-axis
     * alignment positions each child horizontally within its cell.
     * @since 7.15.0
     */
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
    static <A> Node<A> row(int gap, List<? extends Node<? extends A>> children) {
        return new Flow<>(Direction.ROW, 1, gap, Alignment.CENTER, widen(children));
    }
    /** @since 7.15.0 */
    @ApiStatus.Experimental
    @SafeVarargs
    static <A> Node<A> column(int gap, Node<A>... children) {
        return column(gap, List.of(children));
    }
    /** @since 7.15.0 */
    @ApiStatus.Experimental
    static <A> Node<A> column(int gap, List<? extends Node<? extends A>> children) {
        return new Flow<>(Direction.COLUMN, 1, gap, Alignment.START, widen(children));
    }
    /** @since 7.15.0 */
    @ApiStatus.Experimental
    @SafeVarargs
    static <A> Node<A> grid(int columns, int gap, Node<A>... children) {
        return grid(columns, gap, List.of(children));
    }
    /** @since 7.15.0 */
    @ApiStatus.Experimental
    static <A> Node<A> grid(int columns, int gap, List<? extends Node<? extends A>> children) {
        return new Flow<>(Direction.GRID, columns, gap, Alignment.START, widen(children));
    }
    // Immutable nodes only produce actions. The snapshot prevents callers from inserting other subtypes.
    @SuppressWarnings("unchecked")
    private static <A> List<Node<A>> widen(List<? extends Node<? extends A>> children) {
        return (List<Node<A>>) (List<?>) List.copyOf(children);
    }

    /** Shares remaining space on the parent flow's main axis in proportion to weight.
     * Each share rounds down, then the first fills receive one extra pixel each until none remain.
     * The slot reserves the whole share. The child may use less and starts at the leading edge.
     * Requires a direct parent row or column with a finite limit. Other placements fail at layout time.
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
    /** A direct row or column child measured after fixed children. It shares remaining space
     * with fills and other flexible children by weight, using only its measured size.
     * Unused space stays free. A child that expands to its limit uses the whole share.
     * Example: {@code Node.row(2, mark, Node.flexible(caption))}.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    record Flexible<A>(int weight, Node<A> child) implements Node<A> {
        /** @since 7.15.0 */
        @ApiStatus.Experimental
        public Flexible {
            LayoutChecks.positive(weight, "weight");
            Objects.requireNonNull(child, "child");
        }
    }
    /** Measures a child within one share of the remaining width or height.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    static <A> Node<A> flexible(Node<A> child) { return new Flexible<>(1, child); }
    /** Reserves the given width and height without painting.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    record Space<A>(int width, int height) implements Node<A> {
        /** @since 7.15.0 */
        @ApiStatus.Experimental
        public Space {
            LayoutChecks.dimensions(width, height);
        }
    }
    /** Takes all available width. Height follows the child, growing to at least the enclosing
     * box's minimum content height. A fixed-height box, vertical fill, stack layer or recorded
     * subtree root supplies the full slot height. Centering rounds toward the top left.
     * @since 7.15.0 */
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
    /** Reserves margins outside the box. Fixed, minimum and maximum sizes include padding.
     * An automatic dimension wraps the child plus padding, growing to meet its minimum.
     * The child must fit inside the available size after margins, size limits and padding
     * are applied. An aligned child can use the extra height provided by a minimum.
     * Borders paint inward and shadows take no layout space.
     * @since 7.15.0 */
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

    /** Use 0xRRGGBB for color. Null size, color or bold inherits from the nearest box setting that property.
     * The resolved text supplies color and bold where set, including explicit non-bold.
     * Elsewhere the label defaults apply. Layout drops italics, underlining, strikethrough,
     * obfuscation, custom fonts, shadows, click and hover events and insertion text.
     * Width is the longest resolved line, height is the line count times the font size.
     * Wrap follows the viewer locale and breaks oversized segments at grapheme boundaries.
     * Ellipsis shortens each explicit line to fit, including the marker itself.
     * Hover reveals the original line. Automatic hints yield to explicit targets in the same layer.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    record Label<A>(Text text, @Nullable FontSize size, @Nullable Integer color, @Nullable Boolean bold, Overflow overflow)
            implements Node<A> {
        /** @since 7.15.0 */
        @ApiStatus.Experimental
        public Label {
            Objects.requireNonNull(text, "text");
            Objects.requireNonNull(overflow, "overflow");
            LayoutChecks.rgb(color, "color");
        }
    }
    /** @since 7.15.0 */
    @ApiStatus.Experimental
    static <A> Node<A> text(Text text) { return new Label<>(text, null, null, null, Overflow.WRAP); }
    /**
     * Reserves a square of 8 or 16 pixels. The renderer chooses the nearest of three vertical
     * offsets for 16-pixel item sprites, keeping them within 1 pixel at any row spacing.
     * A head or an item without a 16-pixel sprite uses a centered 8-pixel icon in a 16-pixel slot.
     * For player heads and 8-pixel icons, space the centers vertically in multiples of 9 pixels
     * and leave room below the content for the renderer to shift it down by up to 8 pixels.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    record Icon<A>(UiIcon icon, int size) implements Node<A> {
        /** @since 7.15.0 */
        @ApiStatus.Experimental
        public Icon {
            Objects.requireNonNull(icon, "icon");
            if (size != 8 && size != 16) {
                throw new IllegalArgumentException("Icon size must be 8 or 16: " + size);
            }
        }
    }

    /** Wrap any content in a named click target. A null action is reserved for a hover-only hint.
     * Passes constraints through and uses the child's bounds. For a box, including one built
     * by a component, the target includes padding and excludes the outer margins.
     * On a tall dialog the renderer may extend a short target at the top to eight pixels
     * into free space, which can include the bottom margin. Leave eight pixels
     * for the target to avoid a plain dialog when another region blocks this extension.
     * Nested targets take precedence, including a hover-only child which blocks clicks on its parent.
     * Truncated lines appear in order before the supplied hint, each on its own line.
     * A stable, nonempty key identifies the same target across redraws for rapid clicks.
     * Duplicate keys are allowed but cannot identify a unique target. Omit the key if unnecessary.
     * Omit this wrapper and use the muted theme color for a disabled item.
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
        record Button<A>(Text name) implements UiComponent<A> {
            @Override public Node<A> build(BuildScope scope) {
                return box(Style.builder().padding(4).fill(scope.theme().surface())
                        .border(scope.theme().border()).radius(2).build(), text(name));
            }
        }
        return new Target<>(name, Objects.requireNonNull(action, "action"), null, null, new Button<>(name));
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
    /** Takes its declared size. Each child receives the remaining space from its offset
     * to the bottom right. Overflow is an error. Later entries paint above earlier ones.
     * The dialog client draws text rows from top to bottom. If two indivisible graphics overlap,
     * a later graphic starting on a higher row can appear behind the earlier one.
     * Keep the foreground graphic on the same row or start it lower.
     * Decorations, including opaque boxes, allow clicks through to targets beneath them.
     * Use {@link Overlay} for a popup that blocks the underlying targets.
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
    /** Tinted graphic with a fixed rectangle that must fit the parent.
     * Use a 0xRRGGBB tint. Built-in rectangles use {@code solid/WxH}, for example
     * {@code solid/16x16}. At any vertical position, W can be 1, 2, 4, 8, 16, 32, 64 or 128
     * and H can be 8, 16, 32, 64 or 128. Match the declared size to the ID.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    record Sprite<A>(String id, int width, int height, int tint) implements Node<A> {
        /** @since 7.15.0 */
        @ApiStatus.Experimental
        public Sprite {
            Objects.requireNonNull(id, "id");
            LayoutChecks.rgb(tint, "tint");
            LayoutChecks.dimensions(width, height);
        }
    }
    /** Image with a fixed rectangle that must fit the parent. The reference is the file stem
     * in {@code dialog-images}, e.g. {@code badge} for {@code badge.png}. IDs match {@code [a-z0-9_-]{1,48}}.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    record Image<A>(String reference, int width, int height) implements Node<A> {
        /** @since 7.15.0 */
        @ApiStatus.Experimental
        public Image {
            Objects.requireNonNull(reference, "reference");
            LayoutChecks.dimensions(width, height);
        }
    }
    /** Internal form input. Use {@code FormPage} to collect player input.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    @ApiStatus.Internal
    record NativeControl<A>(FormInput<?> input, int width, int height) implements Node<A> {
        /** @since 7.15.0 */
        @ApiStatus.Experimental
        @ApiStatus.Internal
        public NativeControl {
            Objects.requireNonNull(input, "input");
            LayoutChecks.dimensions(width, height);
        }
    }
    /**
     * Only the anchor takes space in the parent. The popup uses the canvas bounds and paints last,
     * below the anchor if possible, otherwise above it. Align left unless the right edge would overflow,
     * then align right. An outside click dismisses it. On pages 154 to 162 pixels tall with fewer than eight pixels
     * above the popup, the thin strip above it ignores clicks. Only one overlay and no native controls may
     * appear on a canvas with a popup. Layout fails if neither alignment or neither side fits.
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
