package com.ultikits.ultitools.ui.layout;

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
        var base = choiceStyle(checkbox, state.selected(), advance, ink, theme.surface());
        Style style = graphic(scope, parts, part, state, base);
        int color = Objects.requireNonNullElse(style.textColor(), ink);
        if (Objects.equals(style.border(), ink) && color != ink) {
            style = style.toBuilder().border(color).build();
        }
        Node<A> symbol = state.selected() ? selected(checkbox, color) : Node.space(8, 8);
        return parts.resolvedPart(part, state, state.clickable(), style, symbol);
    }

    private static Style.Builder choiceStyle(boolean checkbox, boolean selected, int advance, int ink, int surface) {
        int gap = Math.max(4, advance - 8);
        var base = Style.builder().radius(checkbox ? 2 : 4)
                .marginRight(gap).textColor(ink);
        if (checkbox && selected) base.fill(ink).textColor(surface);
        else base.border(ink);
        return base;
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
        if (checkbox) {
            // Keep the stroke clear of the rounded corners on the eight-pixel text line.
            return Shape.polyline().size(8).color(color).point(1, 3).point(3, 5).point(6, 2).build();
        }
        return Node.stack(8, 8, List.of(Node.at(2, 2, Shape.rectangle().size(4).radius(2).fill(color).build())));
    }

    static <A> Node<A> bar(int width, int height, int color) {
        return Shape.rectangle().width(width).height(height).fill(color).build();
    }

    static <A> Node<A> chevron(boolean open, int color) {
        var path = Shape.polyline().width(7).height(8).color(color);
        return open ? path.point(0, 2).point(3, 5).point(6, 2).build()
                : path.point(2, 0).point(5, 3).point(2, 6).build();
    }
}
