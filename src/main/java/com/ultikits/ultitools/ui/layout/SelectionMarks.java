package com.ultikits.ultitools.ui.layout;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** Small graphics built entirely from public layout primitives. */
final class SelectionMarks {
    private SelectionMarks() {}

    static <A, P extends Enum<P> & Part<ControlState>> Node<A> choice(
            BuildScope scope, PartComponent<A, P, ControlState> parts, P part, ControlState state, int advance) {
        Theme theme = scope.theme();
        boolean checkbox = part == CheckboxPart.MARK;
        int ink = state.enabled() ? theme.accent() : theme.muted();
        int gap = Math.max(4, advance - 8);
        var base = Style.builder().radius(checkbox ? 2 : 4)
                .marginRight(state.enabled() ? gap : gap - 4).textColor(ink);
        if (checkbox && state.selected()) base.fill(ink).textColor(theme.surface());
        else base.border(ink);
        Style style = graphic(scope, parts, part, state, base);
        int color = Objects.requireNonNullElse(style.textColor(), ink);
        if (Objects.equals(style.border(), ink) && color != ink) {
            style = style.toBuilder().border(color).build();
        }
        Node<A> symbol = state.selected() ? selected(checkbox, color) : Node.space(8, 8);
        if (state.enabled()) return parts.resolvedPart(part, state, state.clickable(), style, symbol);
        Node<A> disabled = Node.row(0, Node.box(style, symbol),
                Node.stack(4, 8, List.of(Node.at(1, 1, bar(2, 2, ink)), Node.at(1, 5, bar(2, 2, ink)))));
        return parts.resolvedPart(part, state, false, Style.builder().build(), disabled);
    }

    static <A, S, P extends Enum<P> & Part<S>> Style graphic(BuildScope scope, PartComponent<A, P, S> parts,
                                                              P part, S state, Style.Builder base) {
        var style = parts.resolve(scope, part, state, base.build());
        if (!parts.replaces(part) && (style.fontSize() != null || style.bold() != null)) {
            throw new IllegalArgumentException(part.getDeclaringClass().getSimpleName() + "." + part
                    + " is a graphic. Use textColor or render a label instead of setting fontSize or bold.");
        }
        return style;
    }

    private static <A> Node<A> selected(boolean checkbox, int color) {
        if (checkbox) return Node.stack(8, 8, List.of(Node.at(1, 1, Shape.check().size(6).color(color).build())));
        return Node.stack(8, 8, List.of(Node.at(2, 2, Shape.rectangle().size(4).radius(2).fill(color).build())));
    }

    static <A> Node<A> bar(int width, int height, int color) {
        return Shape.rectangle().width(width).height(height).fill(color).build();
    }

    static <A> Node<A> triangle(boolean open, int color) {
        var layers = new ArrayList<Node.At<A>>();
        for (int i = 0; i < 4; i++) {
            int length = 7 - 2 * i;
            layers.add(open ? Node.at(i, i + 2, bar(length, 1, color))
                    : Node.at(i + 1, i, bar(1, length, color)));
        }
        return Node.stack(7, 8, layers);
    }
}
