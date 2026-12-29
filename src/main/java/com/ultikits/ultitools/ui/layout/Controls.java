package com.ultikits.ultitools.ui.layout;

import com.ultikits.ultitools.text.MessageKey;
import com.ultikits.ultitools.text.Text;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;
import java.util.function.IntFunction;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

/**
 * Stateless controls for module and connected plugin pages. Pass the current value on each
 * build. Action factories must be pure: layout can call them repeatedly before any click.
 * Pass a null action factory to disable the entire control. For two controls side by side,
 * wrap each in {@code Node.fill} so each receives its share of the row width.
 * Disabled controls and already selected choices have no action. Labels use one line with
 * ellipsis, keeping the full name on each target. Allow room for all numeric positions.
 * <pre>{@code
 * var names = List.of(Text.plain("Home"), Text.plain("Shop"));
 * var count = Text.plain("Tickets");
 * Node<String> body = Node.column(2,
 *     Controls.tabs(names, 0, i -> "tab" + i),
 *     Controls.pages(1, 5, i -> "page" + i),
 *     Controls.stepper(count, 2, 1, 5, n -> "count" + n),
 *     Controls.quantityBar(count, 2, 1, 5, n -> "count" + n),
 *     Controls.toggle(Text.plain("Music"), true, b -> "music" + b),
 *     Controls.checkbox(Text.plain("Gift"), false, b -> "gift" + b),
 *     Controls.radio(names, 1, i -> "destination" + i));
 * }</pre>
 * @since 7.15.0
 */
@ApiStatus.Experimental
public final class Controls {
    private Controls() {}

    /** Horizontal tabs with a zero-based selected index.
     * @throws IllegalArgumentException if the index does not identify a tab
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public static <A> UiComponent<A> tabs(List<Text> names, int selected, @Nullable IntFunction<A> action) {
        return choices(List.copyOf(names), selected, action, false);
    }

    /** Vertical single-choice list with a zero-based selected index or -1 for no selection.
     * @throws IllegalArgumentException if the index is neither -1 nor a valid choice
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public static <A> UiComponent<A> radio(List<Text> names, int selected, @Nullable IntFunction<A> action) {
        return choices(List.copyOf(names), selected, action, true);
    }

    /** Previous and next page, numbered from one. Totals below one count as one page.
     * The current page is clamped to the nearest available page.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public static <A> UiComponent<A> pages(int page, int total, @Nullable IntFunction<A> action) {
        int last = Math.max(1, total);
        return adjust(message("page"), Math.clamp(page, 1, last), 1, last, action, true);
    }

    /** Decrease or increase by one within inclusive bounds.
     * @throws IllegalArgumentException if value is outside [min, max] or min exceeds max
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public static <A> UiComponent<A> stepper(Text name, int value, int min, int max,
                                             @Nullable IntFunction<A> action) {
        return adjust(name, value, min, max, action, false);
    }

    /** One numbered segment per integer, including both endpoints. Use a stepper for large ranges.
     * @throws IllegalArgumentException if value is outside [min, max] or min exceeds max
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public static <A> UiComponent<A> quantityBar(Text name, int value, int min, int max,
                                                 @Nullable IntFunction<A> action) {
        check("quantityBar", value, min, max);
        boolean enabled = action != null;
        return (View<A>) (scope, plain) -> {
            long count = (long) max - min + 1;
            int digits = Math.max(width(scope, min), width(scope, max));
            requireWidth(scope, count * (digits + (plain ? scope.width(Text.plain("[]"), FontSize.BODY, false) + 2 : 8)) - 2, "quantityBar");
            String title = resolve(scope, name);
            List<Node<A>> cells = new ArrayList<>();
            for (int i = 0; i < count; i++) {
                int n = min + i;
                boolean selected = n == value;
                Text target = Text.plain(title + " " + n);
                String caption = selected && plain ? "[" + n + "]" : Integer.toString(n);
                Node<A> cell = cell(scope, plain, enabled, selected, Text.plain(caption));
                if (!plain) {
                    int color = enabled && n <= value ? scope.theme().accent() : scope.theme().border();
                    int segment = (scope.width() + 2) / (int) count - 2;
                    Node<A> mark = block(segment, selected ? 4 : 2, color);
                    cell = Node.column(1, cell, new Node.Stack<>(segment, 4,
                            List.of(new Node.At<>(0, selected ? 0 : 1, mark))));
                }
                cells.add(Node.fill(link(target, enabled && !selected ? action.apply(n) : null,
                        enabled && !selected, cell)));
            }
            return Node.column(2, label(name, scope.theme().text()), Node.row(2, cells));
        };
    }

    /** Two-position switch. The action receives the opposite value.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public static <A> UiComponent<A> toggle(Text name, boolean on, @Nullable Function<Boolean, A> action) {
        return binary(name, on, action, true);
    }

    /** Independent check mark. The action receives the opposite value.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public static <A> UiComponent<A> checkbox(Text name, boolean checked, @Nullable Function<Boolean, A> action) {
        return binary(name, checked, action, false);
    }

    private interface View<A> extends UiComponent<A> {
        Node<A> render(BuildScope scope, boolean plain);

        @Override
        default Node<A> build(BuildScope scope) { return render(scope, false); }

        @Override
        default Node<A> buildPlain(BuildScope scope) { return render(scope, true); }
    }

    private static <A> View<A> choices(List<Text> names, int selected, @Nullable IntFunction<A> action, boolean radio) {
        boolean enabled = action != null;
        check(radio ? "radio" : "tabs", selected, radio && !names.isEmpty() ? -1 : 0, names.size() - 1);
        return (scope, plain) -> {
            requireWidth(scope, radio ? 32 : names.size() * 22L - 2, radio ? "radio" : "tabs");
            List<Node<A>> items = new ArrayList<>();
            for (int i = 0; i < names.size(); i++) {
                boolean current = i == selected;
                boolean active = enabled && !current;
                String title = resolve(scope, names.get(i));
                Text caption = Text.plain(choicePrefix(scope, radio, current, plain) + title);
                Node<A> item = cell(scope, plain, enabled, current, caption);
                Node<A> choice = link(caption, active ? action.apply(i) : null, active, item);
                items.add(radio ? choice : Node.fill(choice));
            }
            return radio ? Node.column(2, items) : Node.row(2, items);
        };
    }

    private static String choicePrefix(BuildScope scope, boolean radio, boolean current, boolean plain) {
        if (!radio) { return current ? "> " : ""; }
        if (plain) { return status(scope, current) + " "; }
        return current ? "(*) " : "( ) ";
    }

    private static <A> View<A> adjust(Text name, int value, int min, int max,
                                      @Nullable IntFunction<A> action, boolean pages) {
        boolean enabled = action != null;
        check("stepper", value, min, max);
        return (scope, plain) -> {
            String title = pages ? translated(scope, name, "Page") : resolve(scope, name);
            String number = pages ? value + "/" + max : Integer.toString(value);
            Text left = Text.plain(pages ? "<" : "-");
            Text right = Text.plain(pages ? ">" : "+");
            Text center = Text.plain(number);
            requireWidth(scope, 22L + scope.width(left, FontSize.BODY, false)
                    + scope.width(right, FontSize.BODY, false) + scope.width(center, FontSize.BODY, false),
                    pages ? "pages" : "stepper");
            Node<A> row = Node.row(4,
                    step(scope, plain, title, left, enabled && value > min, value - 1, action),
                    label(center, enabled ? scope.theme().text() : scope.theme().muted()),
                    step(scope, plain, title, right, enabled && value < max, value + 1, action));
            return pages ? row : Node.column(2, label(name, scope.theme().text()), row);
        };
    }

    private static <A> Node<A> step(BuildScope scope, boolean plain, String title, Text symbol,
                                     boolean active, int destination, IntFunction<A> action) {
        Node<A> button = cell(scope, plain, active, false, symbol);
        if (!active) { return button; }
        return link(Text.plain(title + " " + destination), action.apply(destination), true, button);
    }

    private static String binaryState(BuildScope scope, boolean toggle, boolean value, boolean plain) {
        if (toggle) { return translated(scope, message(value ? "switch_on" : "switch_off"), value ? "On" : "Off"); }
        if (plain) { return status(scope, value); }
        return value ? "[x]" : "[ ]";
    }

    private static <A> View<A> binary(Text name, boolean value, @Nullable Function<Boolean, A> action, boolean toggle) {
        boolean enabled = action != null;
        return (scope, plain) -> {
            requireWidth(scope, 36, toggle ? "toggle" : "checkbox");
            Theme theme = scope.theme();
            String title = resolve(scope, name);
            String state = binaryState(scope, toggle, value, plain);
            Text caption = Text.plain(state + " " + title);
            int ink = enabled ? theme.text() : theme.muted();
            Node<A> content;
            if (plain || !toggle) {
                content = label(caption, ink);
            } else {
                int track = enabled && value ? theme.accent() : theme.muted();
                Node<A> slider = new Node.Stack<>(20, 10, List.of(
                        new Node.At<>(0, 0, block(20, 10, track)),
                        new Node.At<>(value ? 11 : 1, 1, block(8, 8, theme.surface()))));
                content = Node.row(4, slider, Node.fill(label(name, ink)));
            }
            return link(caption, enabled ? action.apply(!value) : null, enabled, content);
        };
    }

    private static <A> Node<A> block(int w, int h, int color) {
        return Node.box(Style.builder().fill(color).radius(h / 2).build(), new Node.Space<>(w, h));
    }

    private static <A> Node<A> cell(BuildScope scope, boolean plain, boolean enabled, boolean selected, Text text) {
        Theme theme = scope.theme();
        int ink = enabled ? theme.text() : theme.muted();
        if (plain) { return label(text, ink); }
        int edge = selected ? theme.accent() : theme.border();
        return Node.box(Style.builder().padding(3).radius(3).border(edge)
                .fill(selected && enabled ? theme.accent() : theme.surface()).build(),
                label(text, selected && enabled ? theme.surface() : ink));
    }

    private static <A> Node<A> label(Text text, int color) {
        return new Node.Label<>(text, FontSize.BODY, color, false, Node.Overflow.ELLIPSIS);
    }

    private static <A> Node<A> link(Text name, A action, boolean active, Node<A> child) {
        return active ? new Node.Target<>(name, Objects.requireNonNull(action, "action"), name, null, child) : child;
    }

    private static String status(BuildScope scope, boolean selected) {
        return translated(scope, message(selected ? "selected" : "unselected"), selected ? "Selected" : "Unselected");
    }

    private static String translated(BuildScope scope, Text text, String fallback) {
        String result = scope.resolve().apply(text);
        return result.isBlank() ? fallback : result;
    }

    private static Text message(String key) {
        return Text.of(MessageKey.of("ultitools", "ui." + key));
    }

    private static String resolve(BuildScope scope, Text text) {
        String title = scope.resolve().apply(text);
        if (title.isBlank()) { throw new IllegalArgumentException("Empty control label"); }
        return title;
    }

    private static int width(BuildScope scope, int value) {
        return scope.width(Text.plain(String.valueOf(value)), FontSize.BODY, false);
    }

    private static void requireWidth(BuildScope scope, long needed, String control) {
        if (scope.width() < needed) { throw new IllegalArgumentException(control + " needs width " + needed); }
    }

    private static void check(String control, int value, int min, int max) {
        if (value < min || value > max) {
            throw new IllegalArgumentException(control + " value " + value + " outside [" + min + ", " + max + "]");
        }
    }
}
