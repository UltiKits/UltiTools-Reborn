package com.ultikits.ultitools.ui.layout;

import com.ultikits.ultitools.text.Text;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import net.kyori.adventure.text.Component;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

/** A depth-first page of visible entries. Keep expansion, selection and one-based page in page state.
 * Reserve 14 pixels per row and use {@link #page()} and {@link #pageCount()} for navigation.
 * <pre>{@code
 * var file = new TreeList.Entry<>("a", Text.plain("Notes"), "read", List.of());
 * var folder = new TreeList.Entry<>("b", Text.plain("Files"), "toggle", List.of(file));
 * var tree = new TreeList<>(List.of(folder), Set.of("b"), "a", 1, 1);
 * Node<String> view = tree.page() < tree.pageCount()
 *     ? Node.column(2, tree, Node.button(Text.plain("Next"), "page:" + (tree.page() + 1))) : tree;
 * }</pre>
 * @since 7.15.0 */
@ApiStatus.Experimental
public final class TreeList<A> implements DataComponent<A, TreeList.Piece, TreeList.Entry<?>> {
    /** Layout runs per visible row. Column reports depth. Example: {@code TreeList.Piece.ROW}.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public enum Piece implements Part<ItemState<TreeList.Entry<?>>> { ROW, SELECTION, EXPANDER, LABEL }

    /** IDs must be unique throughout the tree. A null action disables this row.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public record Entry<A>(String id, Text label, @Nullable A action, List<Entry<A>> children) {
        /** @since 7.15.0 */
        @ApiStatus.Experimental
        public Entry {
            if (id.isBlank()) { throw new IllegalArgumentException("Blank tree ID"); }
            Objects.requireNonNull(label, "label");
            children = List.copyOf(children);
        }
    }

    private record Row<A>(Entry<A> entry, int depth, boolean visible) {}
    private final List<Row<A>> rows;
    private final Set<String> expanded;
    private final String selected;
    private final int page;
    private final int pageCount;

    /** Pages start at 1. Out-of-range requests clamp to the nearest page. An empty tree has one empty page.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public TreeList(List<Entry<A>> roots, Set<String> expanded, @Nullable String selected,
                    int page, int rowsPerPage) {
        if (rowsPerPage < 1) { throw new IllegalArgumentException("TreeList needs at least one row per page"); }
        this.expanded = Set.copyOf(expanded);
        this.selected = selected;
        var visible = new ArrayList<Row<A>>();
        var ids = new HashSet<String>();
        var pending = new ArrayDeque<Row<A>>();
        for (var root : roots.reversed()) { pending.push(new Row<>(root, 0, true)); }
        while (!pending.isEmpty()) {
            var row = pending.pop();
            var entry = row.entry();
            if (!ids.add(entry.id())) { throw new IllegalArgumentException("Duplicate tree ID: " + entry.id()); }
            if (row.visible()) { visible.add(row); }
            boolean open = row.visible() && this.expanded.contains(entry.id());
            for (var child : entry.children().reversed()) {
                pending.push(new Row<>(child, row.depth() + 1, open));
            }
        }
        pageCount = Math.max(1, Math.ceilDiv(visible.size(), rowsPerPage));
        this.page = Math.clamp(page, 1, pageCount);
        int start = (this.page - 1) * rowsPerPage;
        rows = List.copyOf(visible.subList(start, start + Math.min(visible.size() - start, rowsPerPage)));
    }

    /** The displayed page, from 1 through {@link #pageCount()}. Compute navigation actions from this value.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public int page() { return page; }

    /** @since 7.15.0 */
    @ApiStatus.Experimental
    public int pageCount() { return pageCount; }

    /** Indent stops at six levels and leaves room for at least 24 pixels of text.
     * @since 7.15.0 */
    @Override
    @ApiStatus.Experimental
    public PartComponent<A, Piece, ItemState<TreeList.Entry<?>>> parts() {
        return PartComponent.<A, Piece, ItemState<TreeList.Entry<?>>>builder("TreeList").repeated()
                .plain(this::buildPlain).packed(this::packed).build();
    }

    private Node<A> packed(BuildScope scope, PartComponent<A, Piece, ItemState<TreeList.Entry<?>>> parts) {
        if (!parts.customized(scope, Piece.class) && scope.width() < 24) { throw new IllegalArgumentException("TreeList needs 24 pixels of width"); }
        return render(scope, false, parts);
    }

    /** @since 7.15.0 */
    @Override
    @ApiStatus.Experimental
    public Node<A> buildPlain(BuildScope scope) { return render(scope, true, parts()); }

    private Node<A> render(BuildScope scope, boolean plain, PartComponent<A, Piece, ItemState<Entry<?>>> parts) {
        var nodes = new ArrayList<Node<A>>();
        for (var row : rows) {
            var entry = row.entry();
            boolean chosen = entry.id().equals(selected);
            String marker = entry.children().isEmpty() ? "" : expanded.contains(entry.id()) ? "- " : "+ ";
            Text label = scope.singleLine(entry.label());
            if (scope.plain(label).isBlank()) {
                throw new IllegalArgumentException("Empty TreeList label: " + entry.id());
            }
            String prefix = (plain ? "[" + row.depth() + "] " : "") + (chosen ? "* " : "") + marker;
            Text name = prefix.isEmpty() ? label
                    : Text.literal(Component.text(prefix).append(scope.resolve().apply(label)));
            Node<A> child = plain ? Node.text(name) : parts.customized(scope, Piece.class)
                    ? custom(scope, parts, row, nodes.size(), chosen, marker, label) : styled(scope, row, chosen, name);
            nodes.add(entry.action() == null ? child : new Node.Target<>(name, entry.action(), null, entry.id(), child));
        }
        return parts.arrangeItems(scope, nodes, () -> Node.column(0, nodes));
    }

    private Node<A> custom(BuildScope scope, PartComponent<A, Piece, ItemState<Entry<?>>> parts,
                           Row<A> row, int index, boolean chosen, String marker, Text label) {
        var state = ItemState.<Entry<?>>builder(row.entry).row(index).column(row.depth).selected(chosen)
                .expanded(expanded.contains(row.entry.id())).enabled(row.entry.action() != null).build();
        int indent = Math.min(6 * Math.min(row.depth, 6), Math.max(0, scope.width() - 24));
        var theme = scope.theme();
        int color = !state.enabled() ? theme.muted() : chosen ? theme.accent() : theme.text();
        var nodes = new java.util.EnumMap<Piece, Node<A>>(Piece.class);
        if (chosen) nodes.put(Piece.SELECTION, parts.part(Piece.SELECTION, state, state.enabled(),
                Style.builder().build(), Node.text(Text.plain("* "))));
        if (!marker.isEmpty()) nodes.put(Piece.EXPANDER, parts.part(Piece.EXPANDER, state, state.enabled(),
                Style.builder().build(), Node.text(Text.plain(marker))));
        var line = new ArrayList<>(nodes.values());
        var text = parts.part(Piece.LABEL, state, state.enabled(), Style.builder().build(),
                new Node.Label<>(label, null, null, null, Node.Overflow.ELLIPSIS));
        nodes.put(Piece.LABEL, text);
        line.add(Node.fill(text));
        var body = parts.part(Piece.ROW, state, state.enabled(), Style.builder().width(scope.width()).height(14)
                .paddingLeft(indent).paddingTop(3).textColor(color).fontSize(FontSize.BODY).bold(chosen).build(),
                Node.row(0, line));
        nodes.put(Piece.ROW, body);
        return parts.arrange(scope, state.enabled(), nodes, () -> body);
    }

    private Node<A> styled(BuildScope scope, Row<A> row, boolean chosen, Text name) {
        int indent = Math.min(6 * Math.min(row.depth(), 6), scope.width() - 24);
        var theme = scope.theme();
        int color = row.entry().action() == null ? theme.muted() : chosen ? theme.accent() : theme.text();
        Node<A> line = new Node.Label<>(name, FontSize.BODY, color, chosen, Node.Overflow.ELLIPSIS);
        return Canvas.<A>builder(scope.width(), 14).at(indent, 3, line).build();
    }
}
