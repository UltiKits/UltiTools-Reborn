package com.ultikits.ultitools.ui.layout;

import com.ultikits.ultitools.text.Text;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.BiFunction;
import net.kyori.adventure.text.Component;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

/**
 * Fixed columns retain their widths. Weighted columns share all remaining pixels.
 * Wrap a table with weighted columns in {@code Node.fill} inside a row.
 * Each column needs at least 16 pixels including padding. Line breaks become spaces.
 * Long cells end with an ellipsis. Allow 12 pixels for the header and 13 per data row.
 * Paginate larger tables. A PANEL with a one-line title and no other content fits ten rows.
 * Plain views preserve full values and mark selected rows with an asterisk.
 * <pre>{@code
 * Table.<String>of(List.of(Table.Column.weighted(Text.plain("Port"), 1)),
 *     List.of(Table.Row.of(Text.plain("Oak"), List.of(Text.plain("Oak")), "oak", true)),
 *     Text.plain("No ports"));
 * }</pre>
 * @since 7.15.0
 */
@ApiStatus.Experimental
public final class Table<A> extends DataComponent<A, TablePart, Text, Table<A>> {
    private final List<Column> columns;
    private final List<Row<A>> rows;
    private final Text empty;

    private static final int MIN_WIDTH = 16;

    /** @since 7.15.0 */
    @ApiStatus.Experimental
    public static <A> Table<A> of(List<? extends Column> columns, List<? extends Row<? extends A>> rows, Text empty) {
        // Rows are immutable and only produce actions.
        @SuppressWarnings("unchecked") var snapshot = (List<Row<A>>) (List<?>) List.copyOf(rows);
        return new Table<>(List.copyOf(columns), snapshot, empty);
    }

    private Table(Table<A> source, Edits<A, TablePart, Text> edits) {
        super(edits);
        columns = source.columns;
        rows = source.rows;
        empty = source.empty;
    }

    @Override protected Table<A> copy(Edits<A, TablePart, Text> edits) {
        return new Table<>(this, edits);
    }

    private Table(List<Column> columns, List<Row<A>> rows, Text empty) {
        this.columns = List.copyOf(columns);
        this.rows = List.copyOf(rows);
        Objects.requireNonNull(empty);
        if (columns.isEmpty()) throw new IllegalArgumentException("Table requires columns");
        for (Row<A> row : rows) {
            if (row.cells.size() != columns.size()) throw new IllegalArgumentException("Table row size mismatch");
        }
        this.empty = empty;
    }

    /** @since 7.15.0 */
    @ApiStatus.Experimental public List<Column> columns() { return columns; }

    /** @since 7.15.0 */
    @ApiStatus.Experimental public List<Row<A>> rows() { return rows; }

    /** @since 7.15.0 */
    @ApiStatus.Experimental public Text empty() { return empty; }

    /** Exactly one of pixels and weight is positive, the other zero.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public static final class Column {
        private final Text header;
        private final int pixels;
        private final int weight;

        private Column(Text header, int pixels, int weight) {
            Objects.requireNonNull(header);
            if (!(pixels >= MIN_WIDTH && weight == 0 || pixels == 0 && weight > 0)) {
                throw new IllegalArgumentException("Table column needs a width >= 16 or a positive weight");
            }
            this.header = header;
            this.pixels = pixels;
            this.weight = weight;
        }

        /** @since 7.15.0 */
        @ApiStatus.Experimental public Text header() { return header; }

        /** @since 7.15.0 */
        @ApiStatus.Experimental public int pixels() { return pixels; }

        /** @since 7.15.0 */
        @ApiStatus.Experimental public int weight() { return weight; }
        /** @since 7.15.0 */
        @ApiStatus.Experimental
        public static Column fixed(Text header, int pixels) { return new Column(header, pixels, 0); }
        /** @since 7.15.0 */
        @ApiStatus.Experimental
        public static Column weighted(Text header, int weight) { return new Column(header, 0, weight); }
    }

    /** A null action disables the row. Selection belongs to the page.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public static final class Row<A> {
        private final Text name;
        private final List<Text> cells;
        private final A action;
        private final boolean selected;
        private final String key;
        private final Text hint;

        /** @since 7.15.0 */
        @ApiStatus.Experimental
        public static <A> Row<A> of(Text name, List<Text> cells, @Nullable A action, boolean selected) {
            return new Row<>(name, cells, action, selected);
        }

        /** @since 7.15.0 */
        @ApiStatus.Experimental public static <A> Row<A> of(Text name, List<Text> cells, @Nullable A action) {
            return new Row<>(name, cells, action, false);
        }

        /** @since 7.15.0 */
        @ApiStatus.Experimental public Row<A> selected(boolean value) {
            return new Row<>(name, cells, action, value, key, hint);
        }

        /** @since 7.15.0 */
        @ApiStatus.Experimental public Row<A> key(String value) {
            return new Row<>(name, cells, action, selected, value, hint);
        }

        /** @since 7.15.0 */
        @ApiStatus.Experimental public Row<A> hint(Text value) {
            return new Row<>(name, cells, action, selected, key, value);
        }

        private Row(Text name, List<Text> cells, @Nullable A action, boolean selected) {
            this(name, cells, action, selected, null, null);
        }

        private Row(Text name, List<Text> cells, @Nullable A action, boolean selected, String key, Text hint) {
            this.key = TargetKeys.checkedKey(key);
            this.hint = hint;
            Objects.requireNonNull(name);
            this.cells = List.copyOf(cells);
            this.name = name;
            this.action = action;
            this.selected = selected;
        }

        /** @since 7.15.0 */
        @ApiStatus.Experimental public Text name() { return name; }

        /** @since 7.15.0 */
        @ApiStatus.Experimental public List<Text> cells() { return cells; }

        /** @since 7.15.0 */
        @ApiStatus.Experimental public @Nullable A action() { return action; }

        /** @since 7.15.0 */
        @ApiStatus.Experimental public boolean selected() { return selected; }

        private Node<A> wrap(BuildScope scope, Node<A> child) {
            return action == null && hint == null ? child :
                    action == null ? Node.hover(DataLabels.name(scope, name), hint, child).key(key) : Node.target(DataLabels.name(scope, name), action, child).hint(hint).key(key);
        }
    }

    int[] widths(int width) { return widths(width, true); }

    private int[] widths(int width, boolean strict) {
        long remaining = width - columns.stream().mapToLong(Column::pixels).sum();
        long weights = columns.stream().mapToLong(Column::weight).sum();
        int[] result = new int[columns.size()];
        for (int i = 0; i < result.length; i++) {
            Column c = columns.get(i);
            result[i] = c.pixels;
            if (c.weight > 0 && remaining >= 0) {
                result[i] = (int) (remaining * c.weight / weights);
                remaining -= result[i];
                weights -= c.weight;
            }
            if (!strict) result[i] = Math.max(MIN_WIDTH, result[i]);
            else if (remaining < 0 || result[i] < MIN_WIDTH) throw new IllegalArgumentException("Table too narrow at column " + i);
        }
        return result;
    }

    /** @since 7.15.0 */
    @Override @ApiStatus.Experimental
    protected PartComponent<A, TablePart, ItemState<Text>> defaults() {
        return PartComponent.<A, TablePart, ItemState<Text>>builder("Table").arrangeable().repeated().group(TablePart.CELL)
                .plain(this::defaultPlain).packed((scope, parts) -> packed(scope, parts, parts.group(TablePart.CELL), parts.group(TablePart.CELL) == null)).build();
    }

    private Node<A> packed(BuildScope scope, PartComponent<A, TablePart, ItemState<Text>> parts,
                           BiFunction<BuildScope, List<Node<A>>, Node<A>> change, boolean standard) {
        int[] widths = widths(scope.width(), standard && !parts.rearranges());
        var header = line(scope, parts, widths, -1, change, Style.builder().build());
        List<Node<A>> body = new ArrayList<>();
        for (int i = 0; i < rows.size(); i++) {
            var row = rows.get(i);
            var state = ItemState.builder(row.name).row(i).clickable(true).enabled(row.action != null).selected(row.selected).build();
            body.add((UiComponent<A>) local -> {
                var style = parts.resolve(local, TablePart.ROW, state,
                        Style.builder().fill(rowFill(local.theme(), state.enabled(), state.selected())).build());
                var outer = style.toBuilder().margin(0);
                if (paintPerCell(style, change != null)) outer.fill(null);
                var content = parts.resolvedPart(TablePart.ROW, state, state.enabled(), outer.build(),
                        line(local, parts, widths(local.width(), false), state.row(), change, style));
                return Node.box(Style.builder().fontSize(FontSize.BODY).marginTop(style.marginTop()).marginBottom(style.marginBottom())
                        .marginLeft(style.marginLeft()).marginRight(style.marginRight()).build(), row.wrap(scope, content));
            });
        }
        Node<A> data = rows.isEmpty()
                ? parts.part(TablePart.EMPTY, ItemState.builder(empty).build(), true,
                        Style.builder().textColor(scope.theme().muted()).fontSize(FontSize.BODY).bold(false).build(),
                        Node.<A>text(scope.singleLine(empty)).overflow(Node.Overflow.ELLIPSIS))
                : parts.arrangeItems(scope, true, body, () -> Node.column(1, body));
        var groups = new java.util.EnumMap<TablePart, Node<A>>(TablePart.class);
        groups.put(TablePart.HEADER, header);
        if (rows.isEmpty()) groups.put(TablePart.EMPTY, data);
        else {
            groups.put(TablePart.ROW, data);
            groups.put(TablePart.CELL, data);
        }
        return parts.arrange(scope, ItemState.builder(empty).build(), true, groups, () -> Node.column(0, header, data));
    }

    private Node<A> line(BuildScope scope, PartComponent<A, TablePart, ItemState<Text>> parts, int[] widths, int index,
                         BiFunction<BuildScope, List<Node<A>>, Node<A>> change, Style frame) {
        boolean header = index < 0;
        Row<A> row = header ? null : rows.get(index);
        boolean enabled = header || row.action != null;
        boolean selected = !header && row.selected;
        boolean perCell = paintPerCell(frame, change != null);
        List<Node<A>> nodes = new ArrayList<>();
        for (int i = 0; i < widths.length; i++) {
            Text text = header ? DataLabels.name(scope, columns.get(i).header) : row.cells.get(i);
            var state = ItemState.builder(text).index(i).row(index).column(i).clickable(!header).enabled(enabled).selected(selected).build();
            var style = cellStyle(scope.theme(), widths[i], header, enabled, selected);
            var piece = header ? TablePart.HEADER : TablePart.CELL;
            var resolved = parts.resolve(scope, piece, state, PartComponent.inherit(style, frame).build());
            resolved = cellBackground(resolved, frame, perCell);
            var cell = parts.resolvedPart(piece, state, enabled, resolved,
                    Node.<A>text(scope.singleLine(text)).overflow(Node.Overflow.ELLIPSIS));
            nodes.add(Node.box(Style.builder().fontSize(FontSize.BODY)
                    .width(resolved.width() + resolved.marginLeft() + resolved.marginRight()).build(), cell));
        }
        return change == null ? Node.row(0, nodes) : change.apply(scope, List.copyOf(nodes));
    }

    private static Style cellBackground(Style cell, Style frame, boolean perCell) {
        if (!perCell || frame.fill() == null || cell.fill() != null) return cell;
        return cell.toBuilder().fill(frame.fill()).build();
    }

    // Keep the original cell rectangles and combine each border with its share of a solid row.
    private static boolean paintPerCell(Style frame, boolean rearranged) {
        return !rearranged && frame.equals(Style.builder().fill(frame.fill()).build());
    }

    private static Style.Builder cellStyle(Theme theme, int width, boolean header, boolean enabled, boolean selected) {
        var style = Style.builder().width(width).padding(2).fill(header ? theme.border() : null)
                .fontSize(FontSize.BODY).bold(header || selected).textColor(rowInk(theme, enabled, selected))
                .marginBottom(header ? 1 : 0);
        if (!enabled && selected) style.border(theme.accent());
        return style;
    }

    private static int rowFill(Theme t, boolean enabled, boolean selected) {
        return enabled && selected ? t.accent() : t.surface();
    }

    private static int rowInk(Theme t, boolean enabled, boolean selected) {
        return !enabled ? t.muted() : selected ? t.surface() : t.text();
    }

    @Override @ApiStatus.Experimental
    protected Node<A> defaultPlain(BuildScope scope) {
        List<Node<A>> body = new ArrayList<>();
        body.add(plain(scope, columns.stream().map(c -> DataLabels.name(scope, c.header)).toList(), false));
        for (Row<A> row : rows) body.add(row.wrap(scope, plain(scope, row.cells, row.selected)));
        if (rows.isEmpty()) body.add(Node.text(scope.singleLine(empty)));
        return Node.column(1, body);
    }

    private Node<A> plain(BuildScope scope, List<Text> cells, boolean selected) {
        var line = Component.text();
        if (selected) line.append(Component.text("* "));
        for (int i = 0; i < cells.size(); i++) {
            if (i > 0) line.append(Component.text(" | "));
            line.append(DataLabels.resolve(scope, cells.get(i)));
        }
        return Node.text(Text.literal(line.build()));
    }
}
