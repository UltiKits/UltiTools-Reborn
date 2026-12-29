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
 * Each column needs at least 16 pixels including padding. Line breaks become spaces.
 * Long cells end with an ellipsis. Allow 12 pixels for the header and 13 per data row.
 * Paginate larger tables. A PANEL with a one-line title and no other content fits ten rows.
 * Plain views preserve full values and mark selected rows with an asterisk.
 * <pre>{@code
 * new Table<String>(List.of(Table.Column.weighted(Text.plain("Port"), 1)),
 *     List.of(new Table.Row<>(Text.plain("Oak"), List.of(Text.plain("Oak")), "oak", true)),
 *     Text.plain("No ports"));
 * }</pre>
 * @since 7.15.0
 */
@ApiStatus.Experimental
public record Table<A>(List<Column> columns, List<Row<A>> rows, Text empty) implements DataComponent<A, Table.Piece, Text> {
    /** Layout receives the header row and either all data rows or the empty message. Example: {@code Table.Piece.HEADER}.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public enum Piece implements Part<ItemState<Text>> { HEADER, ROW, CELL, EMPTY }

    private static final int MIN_WIDTH = 16;

    /** @since 7.15.0 */
    @ApiStatus.Experimental
    public Table {
        columns = List.copyOf(columns);
        rows = List.copyOf(rows);
        Objects.requireNonNull(empty);
        if (columns.isEmpty()) throw new IllegalArgumentException("Table requires columns");
        for (Row<A> row : rows) {
            if (row.cells.size() != columns.size()) throw new IllegalArgumentException("Table row size mismatch");
        }
    }

    /** Exactly one of pixels and weight is positive, the other zero.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public record Column(Text header, int pixels, int weight) {
        /** @since 7.15.0 */
        @ApiStatus.Experimental
        public Column {
            Objects.requireNonNull(header);
            if (!(pixels >= MIN_WIDTH && weight == 0 || pixels == 0 && weight > 0)) {
                throw new IllegalArgumentException("Table column needs a width >= 16 or a positive weight");
            }
        }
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
    public record Row<A>(Text name, List<Text> cells, @Nullable A action, boolean selected) {
        /** @since 7.15.0 */
        @ApiStatus.Experimental
        public Row { Objects.requireNonNull(name); cells = List.copyOf(cells); }

        private Node<A> wrap(Node<A> child) {
            return action == null ? child : new Node.Target<>(name, action, null, null, child);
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
    public PartComponent<A, Piece, ItemState<Text>> parts() {
        return columnLayout((scope, cells) -> Node.row(0, cells), true);
    }

    /** Arranges the header cells and each row's cells independently, before the row action is bound.
     * Example: {@code table.columnLayout((scope, cells) -> Node.column(2, cells)).items((s,r) -> Node.column(3,r))}.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public PartComponent<A, Piece, ItemState<Text>> columnLayout(BiFunction<BuildScope, List<Node<A>>, Node<A>> change) {
        return columnLayout(Objects.requireNonNull(change), false);
    }

    private PartComponent<A, Piece, ItemState<Text>> columnLayout(
            BiFunction<BuildScope, List<Node<A>>, Node<A>> change, boolean standard) {
        return PartComponent.<A, Piece, ItemState<Text>>builder("Table").repeated()
                .plain(this::buildPlain).packed((scope, parts) -> packed(scope, parts, change, standard)).build();
    }

    private Node<A> packed(BuildScope scope, PartComponent<A, Piece, ItemState<Text>> parts,
                           BiFunction<BuildScope, List<Node<A>>, Node<A>> change, boolean standard) {
        int[] widths = widths(scope.width(), standard && !parts.customized(scope, Piece.class));
        var header = line(scope, parts, widths, -1, change);
        List<Node<A>> body = new ArrayList<>();
        for (int i = 0; i < rows.size(); i++) {
            var row = rows.get(i);
            var state = ItemState.builder(row.name).row(i).clickable(true).enabled(row.action != null).selected(row.selected).build();
            body.add((UiComponent<A>) local -> {
                var style = parts.resolve(local, Piece.ROW, state, Style.builder().build());
                var content = parts.resolvedPart(Piece.ROW, state, state.enabled(), style.toBuilder().margin(0).build(),
                        line(local, parts, widths(local.width(), false), state.row(), change));
                return Node.box(Style.builder().fontSize(FontSize.BODY).marginTop(style.marginTop()).marginBottom(style.marginBottom())
                        .marginLeft(style.marginLeft()).marginRight(style.marginRight()).build(), row.wrap(content));
            });
        }
        Node<A> data = rows.isEmpty()
                ? parts.part(Piece.EMPTY, ItemState.builder(empty).build(), true,
                        Style.builder().textColor(scope.theme().muted()).fontSize(FontSize.BODY).bold(false).build(),
                        new Node.Label<>(scope.singleLine(empty), null, null, null, Node.Overflow.ELLIPSIS))
                : parts.arrangeItems(scope, true, body, () -> Node.column(1, body));
        var groups = new java.util.EnumMap<Piece, Node<A>>(Piece.class);
        groups.put(Piece.HEADER, header);
        if (rows.isEmpty()) groups.put(Piece.EMPTY, data);
        else {
            groups.put(Piece.ROW, data);
            groups.put(Piece.CELL, data);
        }
        return parts.arrange(scope, ItemState.builder(empty).build(), true, groups, () -> Node.column(0, header, data));
    }

    private Node<A> line(BuildScope scope, PartComponent<A, Piece, ItemState<Text>> parts, int[] widths, int index,
                         BiFunction<BuildScope, List<Node<A>>, Node<A>> change) {
        Theme t = scope.theme();
        boolean header = index < 0;
        Row<A> row = header ? null : rows.get(index);
        boolean enabled = header || row.action != null;
        boolean selected = !header && row.selected;
        int fill = rowFill(t, header, enabled, selected);
        int ink = rowInk(t, enabled, selected);
        List<Node<A>> nodes = new ArrayList<>();
        for (int i = 0; i < widths.length; i++) {
            Text text = header ? columns.get(i).header : row.cells.get(i);
            var state = ItemState.builder(text).row(index).column(i).clickable(!header).enabled(enabled).selected(selected).build();
            var style = Style.builder().width(widths[i]).padding(2).fill(fill).fontSize(FontSize.BODY)
                    .bold(header || selected).textColor(ink).marginBottom(header ? 1 : 0);
            if (!enabled && selected) style.border(t.accent());
            var piece = header ? Piece.HEADER : Piece.CELL;
            var resolved = parts.resolve(scope, piece, state, style.build());
            var cell = parts.resolvedPart(piece, state, enabled, resolved,
                    new Node.Label<>(scope.singleLine(text), null, null, null, Node.Overflow.ELLIPSIS));
            nodes.add(Node.box(Style.builder().fontSize(FontSize.BODY)
                    .width(resolved.width() + resolved.marginLeft() + resolved.marginRight()).build(), cell));
        }
        return change.apply(scope, List.copyOf(nodes));
    }

    private static int rowFill(Theme t, boolean header, boolean enabled, boolean selected) {
        return header ? t.border() : enabled && selected ? t.accent() : t.surface();
    }

    private static int rowInk(Theme t, boolean enabled, boolean selected) {
        return !enabled ? t.muted() : selected ? t.surface() : t.text();
    }

    @Override @ApiStatus.Experimental
    public Node<A> buildPlain(BuildScope scope) {
        List<Node<A>> body = new ArrayList<>();
        body.add(plain(scope, columns.stream().map(Column::header).toList(), false));
        for (Row<A> row : rows) body.add(row.wrap(plain(scope, row.cells, row.selected)));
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
