package com.ultikits.ultitools.ui.layout;

import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.FormInput;
import com.ultikits.ultitools.ui.UiIcon;
import java.util.List;
import java.util.Objects;
import lombok.EqualsAndHashCode;
import lombok.ToString;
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
    enum Alignment { START, CENTER, END, STRETCH }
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
     * alignment positions each child horizontally within its cell. STRETCH expands automatic
     * boxes to the row height, column width or grid cell width. Fixed sizes and maxima win.
     * Example: {@code Node.row(4, left, right).crossAxis(Alignment.END)}.
     * @since 7.15.0
     */
    @ApiStatus.Experimental
    @EqualsAndHashCode
    @ToString
    sealed class Flow<A> implements Node<A> permits Grid {
        private final Direction direction;
        private final int gap;
        private final Alignment crossAxis;
        private final List<Node<A>> children;

        private Flow(Direction direction, int gap, Alignment crossAxis, List<Node<A>> children) {
            Objects.requireNonNull(direction, "direction");
            Objects.requireNonNull(crossAxis, "crossAxis");
            LayoutChecks.size(gap, "gap");
            this.direction = direction;
            this.gap = gap;
            this.crossAxis = crossAxis;
            this.children = List.copyOf(children);
        }

        /** @since 7.15.0 */
        @ApiStatus.Experimental public Direction direction() { return direction; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public int gap() { return gap; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public Alignment crossAxis() { return crossAxis; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public List<Node<A>> children() { return children; }

        /** @since 7.15.0 */
        @ApiStatus.Experimental public Flow<A> crossAxis(Alignment value) {
            return new Flow<>(direction, gap, value, children);
        }
    }
    /** A grid is the only flow with a column count.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    @EqualsAndHashCode(callSuper = true)
    @ToString(callSuper = true)
    final class Grid<A> extends Flow<A> {
        private final int columns;

        private Grid(int columns, int gap, Alignment crossAxis, List<Node<A>> children) {
            super(Direction.GRID, gap, crossAxis, children);
            LayoutChecks.positive(columns, "columns");
            this.columns = columns;
        }

        /** @since 7.15.0 */
        @ApiStatus.Experimental public int columns() { return columns; }

        /** @since 7.15.0 */
        @Override @ApiStatus.Experimental public Grid<A> crossAxis(Alignment value) {
            return new Grid<>(columns, gap(), value, children());
        }
    }

    /** @since 7.15.0 */
    @ApiStatus.Experimental
    @SafeVarargs
    static <A> Flow<A> row(int gap, Node<A>... children) {
        return row(gap, List.of(children));
    }
    /** @since 7.15.0 */
    @ApiStatus.Experimental
    static <A> Flow<A> row(int gap, List<? extends Node<? extends A>> children) {
        return new Flow<>(Direction.ROW, gap, Alignment.CENTER, widen(children));
    }
    /** @since 7.15.0 */
    @ApiStatus.Experimental
    @SafeVarargs
    static <A> Flow<A> column(int gap, Node<A>... children) {
        return column(gap, List.of(children));
    }
    /** @since 7.15.0 */
    @ApiStatus.Experimental
    static <A> Flow<A> column(int gap, List<? extends Node<? extends A>> children) {
        return new Flow<>(Direction.COLUMN, gap, Alignment.START, widen(children));
    }
    /** @since 7.15.0 */
    @ApiStatus.Experimental
    @SafeVarargs
    static <A> Grid<A> grid(int columns, int gap, Node<A>... children) {
        return grid(columns, gap, List.of(children));
    }
    /** @since 7.15.0 */
    @ApiStatus.Experimental
    static <A> Grid<A> grid(int columns, int gap, List<? extends Node<? extends A>> children) {
        return new Grid<>(columns, gap, Alignment.START, widen(children));
    }
    // Immutable nodes only produce actions. The snapshot prevents callers from inserting other subtypes.
    @SuppressWarnings("unchecked")
    private static <A> List<Node<A>> widen(List<? extends Node<? extends A>> children) {
        return (List<Node<A>>) (List<?>) List.copyOf(children);
    }

    /** Shares remaining space on the parent flow's main axis in proportion to weight.
     * Each share rounds down, then the first fills receive one extra pixel each until none remain.
     * The slot reserves the whole share. Automatic boxes grow to that share within their size limits.
     * Example: {@code Node.row(0, Node.fill(Node.<String>text(name)).weight(2), Node.fill(Node.<String>text(detail)))}.
     * Requires a direct parent row or column with a finite limit. Other placements fail at layout time.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    @EqualsAndHashCode
    @ToString
    final class Fill<A> implements Node<A> {
        private final int weight;
        private final Node<A> child;

        private Fill(int weight, Node<A> child) {
            LayoutChecks.positive(weight, "weight");
            Objects.requireNonNull(child, "child");
            this.weight = weight;
            this.child = child;
        }

        /** @since 7.15.0 */
        @ApiStatus.Experimental public int weight() { return weight; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public Node<A> child() { return child; }

        /** @since 7.15.0 */
        @ApiStatus.Experimental public Fill<A> weight(int value) {
            return new Fill<>(value, child);
        }
    }
    /** @since 7.15.0 */
    @ApiStatus.Experimental
    static <A> Fill<A> fill(Node<A> child) { return new Fill<>(1, child); }
    /** A direct row or column child measured after fixed children. It shares remaining space
     * with fills and other flexible children by weight, using only its measured size.
     * Unused space stays free. A child that expands to its limit uses the whole share.
     * Example: {@code Node.row(2, mark, Node.flexible(caption))}.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    @EqualsAndHashCode
    @ToString
    final class Flexible<A> implements Node<A> {
        private final int weight;
        private final Node<A> child;

        private Flexible(int weight, Node<A> child) {
            LayoutChecks.positive(weight, "weight");
            Objects.requireNonNull(child, "child");
            this.weight = weight;
            this.child = child;
        }

        /** @since 7.15.0 */
        @ApiStatus.Experimental public int weight() { return weight; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public Node<A> child() { return child; }

        /** @since 7.15.0 */
        @ApiStatus.Experimental public Flexible<A> weight(int value) {
            return new Flexible<>(value, child);
        }
    }
    /** Measures a child within one share of the remaining width or height.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    static <A> Flexible<A> flexible(Node<A> child) { return new Flexible<>(1, child); }
    /** Reserves the given width and height without painting.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    @EqualsAndHashCode
    @ToString
    final class Space<A> implements Node<A> {
        private final int width;
        private final int height;

        private Space(int width, int height) {
            LayoutChecks.dimensions(width, height);
            this.width = width;
            this.height = height;
        }

        /** @since 7.15.0 */
        @ApiStatus.Experimental public int width() { return width; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public int height() { return height; }
    }
    /** @since 7.15.0 */
    @ApiStatus.Experimental
    static <A> Space<A> space(int width, int height) {
        return new Space<>(width, height);
    }
    /** Takes all available width. Height follows the child, growing to at least the enclosing
     * box's minimum content height. A fixed-height box, vertical fill, stack layer or recorded
     * subtree root supplies the full slot height. Centering rounds toward the top left.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    @EqualsAndHashCode
    @ToString
    final class Align<A> implements Node<A> {
        private final Alignment horizontal;
        private final Alignment vertical;
        private final Node<A> child;

        private Align(Alignment horizontal, Alignment vertical, Node<A> child) {
            Objects.requireNonNull(horizontal, "horizontal");
            Objects.requireNonNull(vertical, "vertical");
            Objects.requireNonNull(child, "child");
            this.horizontal = horizontal;
            this.vertical = vertical;
            this.child = child;
        }

        /** @since 7.15.0 */
        @ApiStatus.Experimental public Alignment horizontal() { return horizontal; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public Alignment vertical() { return vertical; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public Node<A> child() { return child; }

        /** @since 7.15.0 */
        @ApiStatus.Experimental public Align<A> horizontal(Alignment value) {
            return new Align<>(value, vertical, child);
        }

        /** @since 7.15.0 */
        @ApiStatus.Experimental public Align<A> vertical(Alignment value) {
            return new Align<>(horizontal, value, child);
        }
    }
    /** @since 7.15.0 */
    @ApiStatus.Experimental
    static <A> Align<A> align(Alignment horizontal, Alignment vertical, Node<A> child) {
        return new Align<>(horizontal, vertical, child);
    }
    /** Reserves margins outside the box. Fixed, minimum and maximum sizes include padding.
     * An automatic dimension wraps the child plus padding, growing to meet its minimum.
     * The child must fit inside the available size after margins, size limits and padding
     * are applied. An aligned child can use the extra height provided by a minimum.
     * Borders paint inward and shadows take no layout space.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    @EqualsAndHashCode
    @ToString
    final class Box<A> implements Node<A> {
        private final Style style;
        private final Node<A> child;

        private Box(Style style, Node<A> child) {
            Objects.requireNonNull(style, "style");
            Objects.requireNonNull(child, "child");
            this.style = style;
            this.child = child;
        }

        /** @since 7.15.0 */
        @ApiStatus.Experimental public Style style() { return style; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public Node<A> child() { return child; }
    }
    /** @since 7.15.0 */
    @ApiStatus.Experimental
    static <A> Box<A> box(Style style, Node<A> child) { return new Box<>(style, child); }

    /** Use 0xRRGGBB for color. Null size, color or bold inherits from the nearest box setting that property.
     * The resolved text supplies color and bold where set, including explicit non-bold.
     * Elsewhere the label defaults apply. Layout drops italics, underlining, strikethrough,
     * obfuscation, custom fonts, shadows, click and hover events and insertion text.
     * By default width is the longest resolved line, height is the line count times the font size.
     * Example: {@code Node.<String>text(name).bold(true)} for a {@code Layout<String>}.
     * Wrap follows the viewer locale and breaks oversized segments at grapheme boundaries.
     * Ellipsis shortens each explicit line to fit, including the marker itself.
     * Hover reveals the original line. Automatic hints yield to explicit targets in the same layer.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    @EqualsAndHashCode
    @ToString
    final class Label<A> implements Node<A> {
        private final Text text;
        private final @Nullable FontSize size;
        private final @Nullable Integer color;
        private final @Nullable Boolean bold;
        private final Overflow overflow;

        private Label(Text text, @Nullable FontSize size, @Nullable Integer color, @Nullable Boolean bold, Overflow overflow) {
            Objects.requireNonNull(text, "text");
            Objects.requireNonNull(overflow, "overflow");
            LayoutChecks.rgb(color, "color");
            this.text = text;
            this.size = size;
            this.color = color;
            this.bold = bold;
            this.overflow = overflow;
        }

        /** @since 7.15.0 */
        @ApiStatus.Experimental public Text text() { return text; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public @Nullable FontSize size() { return size; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public @Nullable Integer color() { return color; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public @Nullable Boolean bold() { return bold; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public Overflow overflow() { return overflow; }

        /** @since 7.15.0 */
        @ApiStatus.Experimental public Label<A> size(@Nullable FontSize value) {
            return new Label<>(text, value, color, bold, overflow);
        }

        /** @since 7.15.0 */
        @ApiStatus.Experimental public Label<A> color(@Nullable Integer value) {
            return new Label<>(text, size, value, bold, overflow);
        }

        /** @since 7.15.0 */
        @ApiStatus.Experimental public Label<A> bold(@Nullable Boolean value) {
            return new Label<>(text, size, color, value, overflow);
        }

        /** @since 7.15.0 */
        @ApiStatus.Experimental public Label<A> overflow(Overflow value) {
            return new Label<>(text, size, color, bold, value);
        }
    }
    /** @since 7.15.0 */
    @ApiStatus.Experimental
    static <A> Label<A> text(Text text) { return new Label<>(text, null, null, null, Overflow.WRAP); }
    /**
     * Reserves a square of 8 or 16 pixels. The renderer chooses the nearest of three vertical
     * offsets for 16-pixel item sprites, keeping them within 1 pixel at any row spacing.
     * A head or an item without a 16-pixel sprite uses a centered 8-pixel icon in a 16-pixel slot.
     * For player heads and 8-pixel icons, space the centers vertically in multiples of 9 pixels
     * and leave room below the content for the renderer to shift it down by up to 8 pixels.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    @EqualsAndHashCode
    @ToString
    final class Icon<A> implements Node<A> {
        private final UiIcon icon;
        private final int size;

        private Icon(UiIcon icon, int size) {
            Objects.requireNonNull(icon, "icon");
            if (size != 8 && size != 16) {
                throw new IllegalArgumentException("Icon size must be 8 or 16: " + size);
            }
            this.icon = icon;
            this.size = size;
        }

        /** @since 7.15.0 */
        @ApiStatus.Experimental public UiIcon icon() { return icon; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public int size() { return size; }
    }
    /** @since 7.15.0 */
    @ApiStatus.Experimental
    static <A> Icon<A> icon(UiIcon icon, int size) {
        return new Icon<>(icon, size);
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
    @EqualsAndHashCode
    @ToString
    final class Target<A> implements Node<A> {
        private final Text name;
        private final @Nullable A action;
        private final @Nullable Text hint;
        private final @Nullable String key;
        private final Node<A> child;

        private Target(Text name, @Nullable A action, @Nullable Text hint, @Nullable String key, Node<A> child) {
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(child, "child");
            if (action == null && hint == null) { throw new IllegalArgumentException("Missing action or hint"); }
            this.name = name;
            this.action = action;
            this.hint = hint;
            this.key = key;
            this.child = child;
        }

        /** @since 7.15.0 */
        @ApiStatus.Experimental public Text name() { return name; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public @Nullable A action() { return action; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public @Nullable Text hint() { return hint; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public @Nullable String key() { return key; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public Node<A> child() { return child; }

        /** @since 7.15.0 */
        @ApiStatus.Experimental public Target<A> child(Node<A> value) {
            return new Target<>(name, action, hint, key, value);
        }

        /** @since 7.15.0 */
        @ApiStatus.Experimental public Target<A> hint(@Nullable Text value) {
            return new Target<>(name, action, value, key, child);
        }

        /** @since 7.15.0 */
        @ApiStatus.Experimental public Target<A> key(@Nullable String value) {
            return new Target<>(name, action, hint, value, child);
        }
    }
    /** Adds a click to any node. Example: {@code Node.target(name, action, card).key("open").hint(info)}.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    static <A> Target<A> target(Text name, A action, Node<A> child) {
        return new Target<>(name, action, null, null, child);
    }
    /** A hint without a click action.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    static <A> Target<A> hover(Text name, Text hint, Node<A> child) {
        return new Target<>(name, null, hint, null, child);
    }
    /** @since 7.15.0 */
    @ApiStatus.Experimental
    static <A> Node<A> button(Text name, A action) {
        return new Target<>(name, Objects.requireNonNull(action, "action"), null, null, new Button<>(name));
    }

    /** Position relative to the enclosing stack.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    @EqualsAndHashCode
    @ToString
    final class At<A> {
        private final int x;
        private final int y;
        private final Node<A> child;

        private At(int x, int y, Node<A> child) {
            LayoutChecks.size(x, "x");
            LayoutChecks.size(y, "y");
            Objects.requireNonNull(child, "child");
            this.x = x;
            this.y = y;
            this.child = child;
        }

        /** @since 7.15.0 */
        @ApiStatus.Experimental public int x() { return x; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public int y() { return y; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public Node<A> child() { return child; }
    }
    /** @since 7.15.0 */
    @ApiStatus.Experimental
    static <A> At<A> at(int x, int y, Node<A> child) {
        return new At<>(x, y, child);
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
    @EqualsAndHashCode
    @ToString
    final class Stack<A> implements Node<A> {
        private final int width;
        private final int height;
        private final List<At<A>> layers;

        private Stack(int width, int height, List<At<A>> layers) {
            LayoutChecks.dimensions(width, height);
            this.width = width;
            this.height = height;
            this.layers = List.copyOf(layers);
        }

        /** @since 7.15.0 */
        @ApiStatus.Experimental public int width() { return width; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public int height() { return height; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public List<At<A>> layers() { return layers; }
    }
    /** @since 7.15.0 */
    @ApiStatus.Experimental
    static <A> Stack<A> stack(int width, int height, List<At<A>> layers) {
        return new Stack<>(width, height, layers);
    }
    /** Internal drawing primitive. Use {@link Shape} for custom graphics.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    @ApiStatus.Internal
    @EqualsAndHashCode
    @ToString
    final class Sprite<A> implements Node<A> {
        private final String id;
        private final int width;
        private final int height;
        private final int tint;

        private Sprite(String id, int width, int height, int tint) {
            Objects.requireNonNull(id, "id");
            LayoutChecks.rgb(tint, "tint");
            LayoutChecks.dimensions(width, height);
            this.id = id;
            this.width = width;
            this.height = height;
            this.tint = tint;
        }

        /** @since 7.15.0 */
        @ApiStatus.Experimental public String id() { return id; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public int width() { return width; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public int height() { return height; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public int tint() { return tint; }
    }
    /** @since 7.15.0 */
    @ApiStatus.Internal
    @ApiStatus.Experimental
    static <A> Sprite<A> sprite(String id, int width, int height, int tint) {
        return new Sprite<>(id, width, height, tint);
    }
    /** Image with a fixed rectangle that must fit the parent. The reference is the file stem
     * in {@code dialog-images}, e.g. {@code badge} for {@code badge.png}. IDs match {@code [a-z0-9_-]{1,48}}.
     * Supply the original dimensions and plain-view alternative. There is no implicit plate.
     * An empty localized alternative skips a decorative image in the plain view.
     * Example: {@code Node.image("badge", 24, 24, Text.plain("Badge"))}.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    @EqualsAndHashCode
    @ToString
    final class Image<A> implements Node<A> {
        private final String reference;
        private final int width;
        private final int height;
        private final Text alt;

        private Image(String reference, int width, int height, Text alt) {
            LayoutChecks.imageName(reference, "image");
            Objects.requireNonNull(alt, "alt");
            LayoutChecks.positive(width, "image width");
            LayoutChecks.positive(height, "image height");
            this.reference = reference;
            this.width = width;
            this.height = height;
            this.alt = alt;
        }

        /** @since 7.15.0 */
        @ApiStatus.Experimental public String reference() { return reference; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public int width() { return width; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public int height() { return height; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public Text alt() { return alt; }
    }
    /** @since 7.15.0 */
    @ApiStatus.Experimental
    static <A> Image<A> image(String reference, int width, int height, Text alt) {
        return new Image<>(reference, width, height, alt);
    }
    /** Internal form input. Use {@code FormPage} to collect player input.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    @ApiStatus.Internal
    @EqualsAndHashCode
    @ToString
    final class NativeControl<A> implements Node<A> {
        private final FormInput<?> input;
        private final int width;
        private final int height;

        private NativeControl(FormInput<?> input, int width, int height) {
            Objects.requireNonNull(input, "input");
            LayoutChecks.dimensions(width, height);
            this.input = input;
            this.width = width;
            this.height = height;
        }

        /** @since 7.15.0 */
        @ApiStatus.Experimental public FormInput<?> input() { return input; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public int width() { return width; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public int height() { return height; }
    }
    /** @since 7.15.0 */
    @ApiStatus.Internal
    @ApiStatus.Experimental
    static <A> NativeControl<A> nativeControl(FormInput<?> input, int width, int height) {
        return new NativeControl<>(input, width, height);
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
    @EqualsAndHashCode
    @ToString
    final class Overlay<A> implements Node<A> {
        private final Node<A> anchor;
        private final Node<A> popup;
        private final Text dismissName;
        private final A dismissAction;

        private Overlay(Node<A> anchor, Node<A> popup, Text dismissName, A dismissAction) {
            Objects.requireNonNull(anchor, "anchor");
            Objects.requireNonNull(popup, "popup");
            Objects.requireNonNull(dismissName, "dismissName");
            Objects.requireNonNull(dismissAction, "dismissAction");
            this.anchor = anchor;
            this.popup = popup;
            this.dismissName = dismissName;
            this.dismissAction = dismissAction;
        }

        /** @since 7.15.0 */
        @ApiStatus.Experimental public Node<A> anchor() { return anchor; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public Node<A> popup() { return popup; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public Text dismissName() { return dismissName; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental public A dismissAction() { return dismissAction; }
    }
    /** @since 7.15.0 */
    @ApiStatus.Experimental
    static <A> Overlay<A> overlay(Node<A> anchor, Node<A> popup, Text dismissName, A dismissAction) {
        return new Overlay<>(anchor, popup, dismissName, dismissAction);
    }
}

record Button<A>(Text name) implements UiComponent<A> {
    @Override public Node<A> build(BuildScope scope) {
        return Node.box(Style.builder().padding(4).fill(scope.theme().surface())
                .border(scope.theme().border()).radius(2).build(), Node.text(name));
    }
}
