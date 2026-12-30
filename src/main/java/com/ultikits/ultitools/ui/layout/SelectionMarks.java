package com.ultikits.ultitools.ui.layout;

import java.util.List;
import java.util.Objects;

/** Small graphics built entirely from public layout primitives. */
final class SelectionMarks {
    private SelectionMarks() {}

    static <A, P extends Enum<P> & Part<ControlState>> Node<A> choice(
            BuildScope scope, PartComponent<A, P, ControlState> parts, P part, ControlState state, Style frame, int advance) {
        Theme theme = scope.theme();
        boolean checkbox = part == CheckboxPart.MARK;
        int ink = ink(theme, state.enabled(), frame, null);
        var base = choiceStyle(checkbox, state.selected(), advance, ink, theme.surface());
        Style style = graphic(scope, parts, part, state, base);
        int color = Objects.requireNonNullElse(style.textColor(), checkbox && state.selected() ? theme.surface() : ink);
        Node<A> symbol = state.selected() ? selected(checkbox, color) : Node.space(8, 8);
        return parts.resolvedPart(part, state, state.clickable(), style, align(style, 8, symbol));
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
        return parts.graphic(scope, part, state, base.build());
    }

    static int ink(Theme theme, boolean enabled, Style frame, Integer defaultText) {
        Integer color = frame.textColor();
        if (color != null && !color.equals(defaultText)) return color;
        return enabled ? theme.accent() : theme.muted();
    }

    static <A> Node<A> align(Style style, int width, Node<A> symbol) {
        int w = Math.max(width, Math.max(style.width(), style.minWidth()) - style.paddingLeft() - style.paddingRight());
        int h = Math.max(8, Math.max(style.height(), style.minHeight()) - style.paddingTop() - style.paddingBottom());
        if (w == width && h == 8) return symbol;
        int x = switch (Objects.requireNonNullElse(style.textAlign(), Node.Alignment.CENTER)) {
            case START -> 0;
            case END -> w - width;
            default -> (w - width) / 2;
        };
        return Node.stack(w, h, List.of(Node.at(x, (h - 8) / 2, symbol)));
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
