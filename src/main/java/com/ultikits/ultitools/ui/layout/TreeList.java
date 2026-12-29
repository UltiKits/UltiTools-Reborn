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
 * var file = TreeList.Entry.of("a", Text.plain("Notes"), "read", List.of());
 * var folder = TreeList.Entry.of("b", Text.plain("Files"), "toggle", List.of(file));
 * var tree = TreeList.of(List.of(folder), Set.of("b"), "a", 1, 1);
 * Node<String> view = tree.page() < tree.pageCount()
 *     ? Node.column(2, tree, Controls.button(Text.plain("Next"), "page:" + (tree.page() + 1))) : tree;
 * }</pre>
 * @since 7.15.0 */
@ApiStatus.Experimental
public final class TreeList<A> extends DataComponent<A, TreeListPart, TreeList.Entry<?>, TreeList<A>> {
    private final List<Entry<A>> roots;
    private final int rowsPerPage;
    private final List<Row<A>> rows;
    private final Set<String> expanded;
    private final String selected;
    private final int page;
    private final int pageCount;

    /** IDs must be unique throughout the tree. A null action disables this row.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public static final class Entry<A> {
        private final String id;
        private final Text label;
        private final A action;
        private final String key;
        private final Text hint;
        private final List<Entry<A>> children;

        /** @since 7.15.0 */
        @ApiStatus.Experimental
        public static <A> Entry<A> of(String id, Text label, @Nullable A action, List<Entry<A>> children) {
            return new Entry<>(id, label, action, children);
        }

        /** @since 7.15.0 */
        @ApiStatus.Experimental public static <A> Entry<A> of(String id, Text label, @Nullable A action) {
            return new Entry<>(id, label, action, List.of());
        }

        /** @since 7.15.0 */
        @ApiStatus.Experimental public Entry<A> children(List<Entry<A>> value) {
            return new Entry<>(id, label, action, value, key, hint);
        }

        /** @since 7.15.0 */
        @ApiStatus.Experimental public Entry<A> key(String value) {
            return new Entry<>(id, label, action, children, value, hint);
        }

        /** @since 7.15.0 */
        @ApiStatus.Experimental public Entry<A> hint(Text value) {
            return new Entry<>(id, label, action, children, key, value);
        }

        private Entry(String id, Text label, @Nullable A action, List<Entry<A>> children) {
            this(id, label, action, children, id, null);
        }

        private Entry(String id, Text label, @Nullable A action, List<Entry<A>> children, String key, Text hint) {
            this.key = TargetKeys.checkedKey(key);
            this.hint = hint;
            if (id.isBlank()) { throw new IllegalArgumentException("Blank tree ID"); }
            Objects.requireNonNull(label, "label");
            this.children = List.copyOf(children);
            this.id = id;
            this.label = label;
            this.action = action;
        }

        /** @since 7.15.0 */
        @ApiStatus.Experimental public String id() { return id; }

        /** @since 7.15.0 */
        @ApiStatus.Experimental public Text label() { return label; }

        /** @since 7.15.0 */
        @ApiStatus.Experimental public @Nullable A action() { return action; }

        /** @since 7.15.0 */
        @ApiStatus.Experimental public List<Entry<A>> children() { return children; }
    }

    private record Row<A>(Entry<A> entry, int depth, boolean visible) {}


    /** Pages start at 1. Out-of-range requests clamp to the nearest page. An empty tree has one empty page.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public static <A> TreeList<A> of(List<Entry<A>> roots, Set<String> expanded, @Nullable String selected,
                    int page, int rowsPerPage) {
        return new TreeList<>(roots, expanded, selected, page, rowsPerPage);
    }

    /** @since 7.15.0 */
    @ApiStatus.Experimental public static <A> TreeList<A> of(List<Entry<A>> roots, int rowsPerPage) {
        return of(roots, Set.of(), null, 1, rowsPerPage);
    }

    /** @since 7.15.0 */
    @ApiStatus.Experimental public TreeList<A> expanded(Set<String> ids) {
        return of(roots, ids, selected, page, rowsPerPage).copy(edits);
    }

    /** @since 7.15.0 */
    @ApiStatus.Experimental public TreeList<A> selected(@Nullable String id) {
        return of(roots, expanded, id, page, rowsPerPage).copy(edits);
    }

    /** @since 7.15.0 */
    @ApiStatus.Experimental public TreeList<A> page(int value) {
        return of(roots, expanded, selected, value, rowsPerPage).copy(edits);
    }

    private TreeList(TreeList<A> source, Edits<A, TreeListPart, TreeList.Entry<?>> edits) {
        super(edits);
        roots = source.roots;
        rowsPerPage = source.rowsPerPage;
        rows = source.rows;
        expanded = source.expanded;
        selected = source.selected;
        page = source.page;
        pageCount = source.pageCount;
    }

    @Override protected TreeList<A> copy(Edits<A, TreeListPart, TreeList.Entry<?>> edits) {
        return new TreeList<>(this, edits);
    }

    private TreeList(List<Entry<A>> roots, Set<String> expanded, @Nullable String selected,
                    int page, int rowsPerPage) {
        if (rowsPerPage < 1) { throw new IllegalArgumentException("TreeList needs at least one row per page"); }
        this.roots = List.copyOf(roots);
        this.rowsPerPage = rowsPerPage;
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
    protected PartComponent<A, TreeListPart, ItemState<TreeList.Entry<?>>> defaults() {
        return PartComponent.<A, TreeListPart, ItemState<TreeList.Entry<?>>>builder("TreeList").repeated()
                .plain(this::defaultPlain).packed(this::packed).build();
    }

    private Node<A> packed(BuildScope scope, PartComponent<A, TreeListPart, ItemState<TreeList.Entry<?>>> parts) {
        if (!parts.rearranges() && scope.width() < 24) { throw new IllegalArgumentException("TreeList needs 24 pixels of width"); }
        return render(scope, false, parts);
    }

    /** @since 7.15.0 */
    @Override
    @ApiStatus.Experimental
    protected Node<A> defaultPlain(BuildScope scope) { return render(scope, true, parts()); }

    private Node<A> render(BuildScope scope, boolean plain, PartComponent<A, TreeListPart, ItemState<Entry<?>>> parts) {
        var nodes = new ArrayList<Node<A>>();
        boolean custom = !plain && parts.rearranges();
        for (var row : rows) {
            var entry = row.entry();
            boolean chosen = entry.id().equals(selected);
            String marker = entry.children().isEmpty() ? "" : expanded.contains(entry.id()) ? "- " : "+ ";
            Text label = scope.singleLine(entry.label());
            if (scope.plain(label).isBlank()) {
                throw new IllegalArgumentException("Empty TreeList label: " + entry.id());
            }
            Text name = rowName(scope, plain, row.depth(), chosen, marker, label);
            if (plain) {
                nodes.add(target(entry, name, entry.hint, Node.text(name)));
            } else {
                int index = nodes.size();
                UiComponent<A> item = local -> packedRow(local, parts, row, index, chosen, marker, label, name);
                nodes.add(custom ? item : item.build(scope));
            }
        }
        return plain ? Node.column(0, nodes) : parts.arrangeItems(scope, true, nodes, () -> Node.column(0, nodes));
    }

    private static Text rowName(BuildScope scope, boolean plain, int depth, boolean chosen, String marker, Text label) {
        String prefix = (plain ? "[" + depth + "] " : "") + (chosen ? "* " : "") + marker;
        return prefix.isEmpty() ? label
                : Text.literal(Component.text(prefix).append(scope.resolve().apply(label)));
    }

    private Node<A> packedRow(BuildScope scope, PartComponent<A, TreeListPart, ItemState<Entry<?>>> parts,
                           Row<A> row, int index, boolean chosen, String marker, Text label, Text name) {
        var state = ItemState.<Entry<?>>builder(row.entry).row(index).column(row.depth).selected(chosen)
                .expanded(expanded.contains(row.entry.id())).clickable(true).enabled(row.entry.action() != null).build();
        var frame = rowStyle(scope, parts, state, row, chosen);
        var nodes = new java.util.EnumMap<TreeListPart, Node<A>>(TreeListPart.class);
        var line = new ArrayList<Node<A>>();
        int available = (frame.width() == 0 ? scope.width() : frame.width()) - frame.paddingLeft() - frame.paddingRight();
        var font = Objects.requireNonNullElse(frame.fontSize(), FontSize.BODY);
        boolean bold = Boolean.TRUE.equals(frame.bold());
        // Measure suffixes together so adjacent bold spans pay for the overprint only once.
        int remaining = scope.width(name, font, bold);
        for (var piece : List.of(TreeListPart.SELECTION, TreeListPart.EXPANDER)) {
            String prefix = rowPrefix(piece, chosen, marker);
            if (prefix.isEmpty()) continue;
            var suffix = rowSuffix(scope, piece, marker, label);
            int next = scope.width(suffix, font, bold);
            int width = Math.max(scope.width(Text.plain(prefix.stripTrailing()),font,bold), remaining - next);
            var style = parts.resolve(scope, piece, state, Style.builder().width(width).fontSize(font).build());
            var node = parts.resolvedPart(piece, state, state.enabled(), style, Node.text(Text.plain(prefix.stripTrailing())));
            nodes.put(piece, node);
            line.add(node);
            remaining = next;
            available -= style.width() + style.marginLeft() + style.marginRight();
        }
        var style = parts.resolve(scope, TreeListPart.LABEL, state, Style.builder().build());
        if (style.width() > 0) available = style.width();
        else available -= style.marginLeft() + style.marginRight();
        available -= style.paddingLeft() + style.paddingRight();
        font = Objects.requireNonNullElse(style.fontSize(), font);
        bold = Objects.requireNonNullElse(style.bold(), bold);
        boolean clipped = scope.width(label, font, bold) > available;
        Text visible = clipped ? shorten(scope, label, font, bold, available) : label;
        var text = parts.resolvedPart(TreeListPart.LABEL, state, state.enabled(), style,
                Node.<A>text(visible).overflow(Node.Overflow.ELLIPSIS));
        nodes.put(TreeListPart.LABEL, text);
        line.add(DataLabels.share(scope, frame.width(), text));
        var body = parts.resolvedPart(TreeListPart.ROW, state, state.enabled(), frame, Node.row(0, line));
        nodes.put(TreeListPart.ROW, body);
        var child = parts.arrange(scope, state, state.clickable(), nodes,
                inner -> parts.resolvedPart(TreeListPart.ROW, state, state.clickable(), frame, inner), () -> body);
        Text hint = row.entry.hint != null ? row.entry.hint : clipped ? name : null;
        return target(row.entry, name, hint, child);
    }

    private Node<A> target(Entry<A> entry, Text name, Text hint, Node<A> child) {
        if (entry.action() != null) return Node.target(name, entry.action(), child).hint(hint).key(entry.key);
        return hint == null ? child : Node.hover(name, hint, child).key(entry.key);
    }

    private Style rowStyle(BuildScope scope, PartComponent<A, TreeListPart, ItemState<Entry<?>>> parts,
                           ItemState<Entry<?>> state, Row<A> row, boolean chosen) {
        int indent = Math.min(6 * Math.min(row.depth, 6), Math.max(0, scope.width() - 24));
        var theme = scope.theme();
        int color = !state.enabled() ? theme.muted() : chosen ? theme.accent() : theme.text();
        return parts.resolve(scope, TreeListPart.ROW, state, Style.builder().width(scope.defaultWidth()).height(14)
                .paddingLeft(indent).paddingTop(3).textColor(color).fontSize(FontSize.BODY).bold(chosen).build());
    }

    private static String rowPrefix(TreeListPart piece, boolean chosen, String marker) {
        return piece == TreeListPart.SELECTION ? (chosen ? "* " : "") : marker;
    }

    private static Text rowSuffix(BuildScope scope, TreeListPart piece, String marker, Text label) {
        return piece == TreeListPart.SELECTION && !marker.isEmpty()
                ? Text.literal(Component.text(marker).append(scope.resolve().apply(label))) : label;
    }

    private Text shorten(BuildScope scope, Text label, FontSize font, boolean bold, int width) {
        var boundaries = java.text.BreakIterator.getCharacterInstance(scope.locale());
        boundaries.setText(scope.plain(label));
        Text best = Text.plain("…");
        for (int i = boundaries.next(); i != java.text.BreakIterator.DONE; i = boundaries.next()) {
            var candidate = Text.literal(scope.resolve().apply(scope.prefix(label, i)).append(Component.text("…")).compact());
            if (scope.width(candidate, font, bold) > width) break;
            best = candidate;
        }
        return best;
    }
}
