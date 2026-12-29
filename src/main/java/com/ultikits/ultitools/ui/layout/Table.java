package com.ultikits.ultitools.ui.layout;

import com.ultikits.ultitools.text.Text;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

/**
 * Fixed columns retain their widths. Weighted columns share all remaining pixels.
 * Cells use one line with ellipsis and require at least eight pixels including padding.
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
            if (!(pixels >= 8 && weight == 0 || pixels == 0 && weight > 0)) {
                throw new IllegalArgumentException("Table column needs a width >= 8 or a positive weight");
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
            if (remaining < 0 || result[i] < 8) throw new IllegalArgumentException("Table too narrow at column " + i);
        }
        return result;
    }

    /** @since 7.15.0 */
    @Override @ApiStatus.Experimental
    public Node<A> build(BuildScope scope) {
        int[] widths = widths(scope.width());
        Theme t = scope.theme();
        List<Node<A>> body = new ArrayList<>();
        body.add(line(columns.stream().map(Column::header).toList(), widths, t.border(), t.text(), true));
        for (Row<A> row : rows) {
            int ink = row.action == null ? t.muted() : row.selected ? t.accent() : t.text();
            body.add(row.wrap(line(row.cells, widths, row.selected ? t.background() : t.surface(), ink, row.selected)));
        }
        if (rows.isEmpty()) body.add(new Node.Label<>(empty, FontSize.BODY, t.muted(), false, Node.Overflow.ELLIPSIS));
        return Node.column(1, body);
    }

    private Node<A> line(List<Text> cells, int[] widths, int fill, int ink, boolean bold) {
        List<Node<A>> nodes = new ArrayList<>();
        for (int i = 0; i < widths.length; i++) {
            nodes.add(Node.box(Style.builder().width(widths[i]).padding(2).fill(fill).build(),
                    new Node.Label<>(cells.get(i), FontSize.BODY, ink, bold, Node.Overflow.ELLIPSIS)));
        }
        return Node.row(0, nodes);
    }

    /** @since 7.15.0 */
    @Override @ApiStatus.Experimental
    public Node<A> buildPlain(BuildScope scope) {
        List<Node<A>> body = new ArrayList<>();
        body.add(plain(scope, columns.stream().map(Column::header).toList(), false));
        for (Row<A> row : rows) body.add(row.wrap(plain(scope, row.cells, row.selected)));
        if (rows.isEmpty()) body.add(Node.text(empty));
        return Node.column(1, body);
    }

    private Node<A> plain(BuildScope scope, List<Text> cells, boolean selected) {
        return Node.text(Text.plain((selected ? "* " : "") + String.join(" | ",
                cells.stream().map(scope.resolve()).toList())));
    }
}
