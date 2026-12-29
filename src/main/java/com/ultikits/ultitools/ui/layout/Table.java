package com.ultikits.ultitools.ui.layout;

import com.ultikits.ultitools.text.Text;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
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
public record Table<A>(List<Column> columns, List<Row<A>> rows, Text empty) implements UiComponent<A> {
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

    int[] widths(int width) {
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
            if (remaining < 0 || result[i] < MIN_WIDTH) throw new IllegalArgumentException("Table too narrow at column " + i);
        }
        return result;
    }

    /** @since 7.15.0 */
    @Override @ApiStatus.Experimental
    public Node<A> build(BuildScope scope) {
        int[] widths = widths(scope.width());
        Theme t = scope.theme();
        List<Node<A>> body = new ArrayList<>();
        body.add(line(scope, columns.stream().map(Column::header).toList(), widths, t.border(), t.text(), true, null));
        for (Row<A> row : rows) {
            boolean enabled = row.action != null;
            int fill = enabled && row.selected ? t.accent() : t.surface();
            int ink = !enabled ? t.muted() : row.selected ? t.surface() : t.text();
            Integer border = !enabled && row.selected ? t.accent() : null;
            body.add(row.wrap(line(scope, row.cells, widths, fill, ink, row.selected, border)));
        }
        if (rows.isEmpty()) body.add(new Node.Label<>(scope.singleLine(empty), FontSize.BODY, t.muted(), false, Node.Overflow.ELLIPSIS));
        return Node.column(1, body);
    }

    private Node<A> line(BuildScope scope, List<Text> cells, int[] widths, int fill, int ink,
                         boolean bold, @Nullable Integer border) {
        List<Node<A>> nodes = new ArrayList<>();
        for (int i = 0; i < widths.length; i++) {
            var style = Style.builder().width(widths[i]).padding(2).fill(fill);
            if (border != null) style.border(border);
            nodes.add(Node.box(style.build(),
                    new Node.Label<>(scope.singleLine(cells.get(i)), FontSize.BODY, ink, bold, Node.Overflow.ELLIPSIS)));
        }
        return Node.row(0, nodes);
    }

    /** @since 7.15.0 */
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
