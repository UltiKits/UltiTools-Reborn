package com.ultikits.ultitools.ui.layout;

import com.ultikits.ultitools.text.Text;
import java.text.BreakIterator;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.flattener.ComponentFlattener;
import net.kyori.adventure.text.flattener.FlattenerListener;
import net.kyori.adventure.text.format.TextDecoration;

final class DataLabels {
    static final Text EMPTY = Text.plain("—");

    private DataLabels() {}

    // Resolve nested labels after the outer frame has taken its margins and padding.
    static <A, P extends Enum<P> & Part<S>, S> Node<A> compactPart(
            PartComponent<A, P, S> parts, P key, S state, boolean enabled, Style defaults, Node<A> content) {
        return (UiComponent<A>) local -> {
            Style style = compactStyle(local, parts.resolve(local, key, state, defaults));
            return parts.resolvedPart(key, state, enabled, style, content);
        };
    }

    static Style compactStyle(BuildScope scope, Style style) {
        long available = (long) scope.width() - style.marginLeft() - style.marginRight();
        if (available <= (long) style.paddingLeft() + style.paddingRight()) {
            return style.toBuilder().marginLeft(0).marginRight(0).paddingLeft(0).paddingRight(0)
                    .minWidth(0).width(0).build();
        }
        if (style.width() <= available && style.minWidth() <= available) return style;
        return style.toBuilder().minWidth(Math.min(style.minWidth(), (int) available))
                .width(Math.min(style.width(), (int) available)).build();
    }

    // Only an assigned container can give its internal row the remaining space.
    static <A> Node<A> share(BuildScope scope, Node<A> child) {
        return share(scope, 0, child);
    }

    static <A> Node<A> share(BuildScope scope, int frameWidth, Node<A> child) {
        return frameWidth == 0 && scope.defaultWidth() == 0 ? Node.flexible(child) : Node.fill(child);
    }

    // A grid consumes the entire assigned width. In a row, cap each cell at its
    // share but let short labels return unused space to the next component.
    static <A> Node<A> grid(BuildScope scope, int columns, int gap, List<Node<A>> items) {
        if (scope.defaultWidth() != 0) return Node.grid(columns, gap, items);
        var rows = new ArrayList<Node<A>>();
        for (int i = 0; i < items.size(); i += columns) {
            var cells = items.subList(i, Math.min(i + columns, items.size()));
            rows.add(Node.row(gap, cells.stream().map(Node::flexible).toList()));
        }
        return Node.column(gap, rows);
    }

    static Text singleName(BuildScope scope, Text label) {
        return name(scope, scope.singleLine(label));
    }

    static Text name(BuildScope scope, Text text) {
        return scope.plain(text).isBlank() ? EMPTY : text;
    }

    static <A, P extends Enum<P> & Part<S>, S> Node<A> empty(
            BuildScope scope, PartComponent<A, P, S> parts, P key, S state) {
        var node = parts.part(key, state, true, Style.builder().width(scope.defaultWidth()).build(), Node.text(EMPTY));
        return parts.arrange(scope, state, true, java.util.Map.of(key, node), () -> node);
    }

    static Text shorten(BuildScope scope, Text label, int limit, FontSize font, boolean bold,
                        int width, String suffix, Text fallback) {
        String text = scope.plain(label).substring(0, limit);
        var boundaries = BreakIterator.getCharacterInstance(scope.locale());
        boundaries.setText(text);
        int end = 0;
        long used = scope.width(Text.plain(suffix), font, bold);
        var weights = weights(scope, label, bold);
        for (int i = boundaries.next(); i != BreakIterator.DONE; i = boundaries.next()) {
            boolean startsBold = weights.get(end) && (end == 0 || !weights.get(end - 1));
            used += scope.width(Text.plain(text.substring(end, i)), font, startsBold);
            if (used > width) break;
            end = i;
        }
        if (end == 0) return fallback;
        return Text.literal(Component.text().append(scope.resolve().apply(scope.prefix(label, end)))
                .append(Component.text(suffix)).build().compact());
    }

    // Track inherited weight by UTF-16 offset without repeatedly rebuilding styled prefixes.
    private static BitSet weights(BuildScope scope, Text label, boolean bold) {
        var result = new BitSet();
        var stack = new ArrayDeque<Boolean>();
        stack.push(bold);
        ComponentFlattener.basic().flatten(scope.resolve().apply(label),
                new FlattenerListener() {
                    private int offset;

                    @Override public void pushStyle(net.kyori.adventure.text.format.Style style) {
                        var decoration = TextDecoration.BOLD;
                        stack.push(style.decoration(decoration) == TextDecoration.State.NOT_SET
                                ? stack.element() : style.hasDecoration(decoration));
                    }

                    @Override public void component(String value) {
                        if (stack.element()) result.set(offset, offset + value.length());
                        offset += value.length();
                    }

                    @Override public void popStyle(net.kyori.adventure.text.format.Style style) { stack.pop(); }
                });
        return result;
    }

    static Component resolve(BuildScope scope, Text label) {
        return scope.resolve().apply(scope.singleLine(label));
    }
}
