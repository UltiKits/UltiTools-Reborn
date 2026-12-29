package com.ultikits.ultitools.ui.layout;

import com.ultikits.ultitools.text.MessageKey;
import com.ultikits.ultitools.text.Text;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.function.IntFunction;
import net.kyori.adventure.text.Component;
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
 * Node<String> actions = Node.row(4,
 *     Node.fill(Controls.button(Text.plain("Back"), "back")),
 *     Node.fill(Controls.primaryButton(Text.plain("Buy"), "buy")));
 * }</pre>
 * @since 7.15.0
 */
@ApiStatus.Experimental
public final class Controls {
    private static final Text PAGE = Text.of(MessageKey.of("ultitools", "ui.page"));
    private static final Text PREVIOUS_PAGE = Text.of(MessageKey.of("ultitools", "ui.previous_page"));
    private static final Text NEXT_PAGE = Text.of(MessageKey.of("ultitools", "ui.next_page"));
    private static final Text SWITCH_ON = Text.of(MessageKey.of("ultitools", "ui.switch_on"));
    private static final Text SWITCH_OFF = Text.of(MessageKey.of("ultitools", "ui.switch_off"));
    private static final Text SELECTED = Text.of(MessageKey.of("ultitools", "ui.selected"));
    private static final Text UNSELECTED = Text.of(MessageKey.of("ultitools", "ui.unselected"));

    private Controls() {}

    /** Full-width button with a centered name. A null action disables it.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public static <A> UiComponent<A> button(Text name, @Nullable A action) {
        return button(name, action, false);
    }

    /** Full-width accent button with a centered name. A null action disables it.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public static <A> UiComponent<A> primaryButton(Text name, @Nullable A action) {
        return button(name, action, true);
    }

    private static <A> View<A> button(Text name, @Nullable A action, boolean primary) {
        return (scope, plain) -> {
            Text title = title(scope, name);
            return link(title, action, action != null,
                    cell(scope, plain, action != null, primary && action != null, title, true));
        };
    }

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
        int current = Math.clamp(page, 1, last);
        return (View<A>) (scope, plain) -> {
            Text title = translated(scope, PAGE, "Page");
            Text counter = Text.plain(current + "/" + last);
            int digits = scope.width(counter, FontSize.BODY, false);
            int side = (scope.width() - digits - 8) / 2 - (plain ? 0 : 6);
            Text left = translated(scope, PREVIOUS_PAGE, "Previous");
            Text right = translated(scope, NEXT_PAGE, "Next");
            if (side < widest(scope, left, right)) {
                left = Text.plain("<");
                right = Text.plain(">");
            }
            int arrows = widest(scope, left, right);
            requireWidth(scope, arrows + (plain ? 0 : 6), "pages");
            Node<A> prev = step(scope, plain, title, left, action != null && current > 1, current - 1, action, true);
            Node<A> next = step(scope, plain, title, right, action != null && current < last, current + 1, action, true);
            Node<A> center = label(counter, action == null ? scope.theme().muted() : scope.theme().text());
            if (side < arrows) { return Node.column(2, prev, centered(center), next); }
            return Node.row(4, Node.fill(prev), center, Node.fill(next));
        };
    }

    private static int widest(BuildScope scope, Text left, Text right) {
        return Math.max(scope.width(left, FontSize.BODY, false), scope.width(right, FontSize.BODY, false));
    }

    /** Decrease or increase by one within inclusive bounds.
     * @throws IllegalArgumentException if value is outside [min, max] or min exceeds max
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public static <A> UiComponent<A> stepper(Text name, int value, int min, int max,
                                             @Nullable IntFunction<A> action) {
        boolean enabled = action != null;
        check("stepper", value, min, max);
        return (View<A>) (scope, plain) -> {
            Text title = title(scope, name);
            String number = Integer.toString(value);
            Text left = Text.plain("-");
            Text right = Text.plain("+");
            Text center = Text.plain(number);
            requireWidth(scope, 22L + scope.width(left, FontSize.BODY, false)
                    + scope.width(right, FontSize.BODY, false) + scope.width(center, FontSize.BODY, false),
                    "stepper");
            Node<A> row = Node.row(4,
                    step(scope, plain, title, left, enabled && value > min, value - 1, action, false),
                    label(center, enabled ? scope.theme().text() : scope.theme().muted()),
                    step(scope, plain, title, right, enabled && value < max, value + 1, action, false));
            return Node.column(2, label(title, scope.theme().text()), row);
        };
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
            Text title = title(scope, name);
            List<Node<A>> cells = new ArrayList<>();
            for (int i = 0; i < count; i++) {
                int n = min + i;
                boolean selected = n == value;
                Text target = numbered(scope, title, n);
                String caption = selected && plain ? "[" + n + "]" : Integer.toString(n);
                Node<A> cell = cell(scope, plain, enabled, selected, Text.plain(caption), false);
                if (!plain) {
                    int segment = (scope.width() + 2) / (int) count - 2;
                    cell = markedSegment(cell, segment, selected, enabled && n <= value, scope.theme());
                }
                cells.add(Node.fill(link(target, enabled && !selected ? action.apply(n) : null,
                        enabled && !selected, cell)));
            }
            return Node.column(2, label(title, scope.theme().text()), Node.row(2, cells));
        };
    }

    private static <A> Node<A> markedSegment(Node<A> cell, int width, boolean selected, boolean filled, Theme theme) {
        Node<A> mark = block(width, selected ? 4 : 2, filled ? theme.accent() : theme.border());
        return Node.column(1, cell, new Node.Stack<>(width, 4,
                List.of(new Node.At<>(0, selected ? 0 : 1, mark))));
    }

    /** Two-position switch. The action receives the opposite value.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public static <A> PartComponent<A, TogglePart, ToggleState> toggle(
            Text name, boolean on, @Nullable Function<Boolean, A> action) {
        return PartComponent.<A, TogglePart, ToggleState>builder("toggle")
                .plain(binary(name, on, action, true)::buildPlain)
                .packed((scope, parts) -> {
                    Theme theme = scope.theme();
                    Text title = title(scope, name);
                    boolean enabled = action != null;
                    var state = ToggleState.builder(title).on(on).enabled(enabled).build();
                    int color = enabled && on ? theme.accent() : theme.muted();
                    var rail = parts.resolve(scope, TogglePart.TRACK, state,
                            Style.builder().width(20).height(10).fill(color).radius(5).build());
                    var knob = parts.resolve(scope, TogglePart.THUMB, state,
                            Style.builder().width(8).height(8).margin(1).fill(theme.surface()).radius(4).build());
                    var track = sized(parts, TogglePart.TRACK, state, rail);
                    var thumb = sized(parts, TogglePart.THUMB, state, knob);
                    var caption = parts.part(TogglePart.LABEL, state, enabled,
                            Style.builder().textColor(enabled ? theme.text() : theme.muted()).build(),
                            new Node.Label<>(title, null, null, null, Node.Overflow.ELLIPSIS));
                    Node<A> body = parts.arrange(scope, enabled, Map.of(TogglePart.TRACK, track,
                            TogglePart.THUMB, thumb, TogglePart.LABEL, caption), () -> {
                        int w = rail.width() + rail.marginLeft() + rail.marginRight();
                        int h = rail.height() + rail.marginTop() + rail.marginBottom();
                        requireWidth(scope, w + 16L, "toggle.TRACK");
                        int dx = rail.width() - knob.width() - knob.marginLeft() - knob.marginRight();
                        int dy = rail.height() - knob.height() - knob.marginTop() - knob.marginBottom();
                        if (dx < 0 || dy < 0) throw new IllegalArgumentException("toggle.THUMB exceeds toggle.TRACK");
                        Node<A> slider = new Node.Stack<>(w, h, List.of(new Node.At<>(0, 0, track),
                                new Node.At<>(rail.marginLeft() + (on ? dx : 0), rail.marginTop() + dy / 2, thumb)));
                        return Node.row(4, slider, Node.fill(caption));
                    });
                    Text target = prefix(scope, binaryState(scope, true, on, false) + " ", title);
                    return link(target, enabled ? action.apply(!on) : null, enabled, body);
                }).build();
    }

    private static <A> Node<A> sized(PartComponent<A, TogglePart, ToggleState> parts,
                                      TogglePart part, ToggleState state, Style style) {
        var node = parts.resolvedPart(part, state, state.enabled(), style.toBuilder().margin(0).build(),
                new Node.Space<>(0, 0));
        var bounds = new Node.Stack<>(style.width(), style.height(), List.of(new Node.At<>(0, 0, node)));
        return new Node.Stack<>(style.width() + style.marginLeft() + style.marginRight(),
                style.height() + style.marginTop() + style.marginBottom(),
                List.of(new Node.At<>(style.marginLeft(), style.marginTop(), bounds)));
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
        checkChoice(names.size(), selected, radio);
        return (scope, plain) -> {
            requireWidth(scope, radio ? 32 : names.size() * 24L - 4, radio ? "radio" : "tabs");
            List<Node<A>> items = new ArrayList<>();
            for (int i = 0; i < names.size(); i++) {
                boolean current = i == selected;
                boolean active = enabled && !current;
                Text title = title(scope, names.get(i));
                Text caption = prefix(scope, choicePrefix(scope, radio, current, plain), title);
                Node<A> item = cell(scope, plain, enabled, current, caption, !radio);
                Node<A> choice = link(caption, active ? action.apply(i) : null, active, item);
                items.add(radio ? choice : Node.fill(choice));
            }
            return radio ? Node.column(2, items) : Node.row(4, items);
        };
    }

    private static void checkChoice(int count, int selected, boolean radio) {
        check(radio ? "radio" : "tabs", selected, radio && count > 0 ? -1 : 0, count - 1);
    }

    private static String choicePrefix(BuildScope scope, boolean radio, boolean current, boolean plain) {
        if (!radio) { return plain && current ? "> " : ""; }
        if (plain) { return status(scope, current) + " "; }
        return current ? "(*) " : "( ) ";
    }

    private static <A> Node<A> step(BuildScope scope, boolean plain, Text title, Text symbol,
                                     boolean active, int destination, IntFunction<A> action, boolean stretch) {
        Node<A> button = cell(scope, plain, active, false, symbol, stretch);
        if (!active) { return button; }
        return link(numbered(scope, title, destination), action.apply(destination), true, button);
    }

    private static String binaryState(BuildScope scope, boolean toggle, boolean value, boolean plain) {
        if (toggle) { return scope.plain(translated(scope, value ? SWITCH_ON : SWITCH_OFF, value ? "On" : "Off")); }
        if (plain) { return status(scope, value); }
        return value ? "[x]" : "[ ]";
    }

    private static <A> View<A> binary(Text name, boolean value, @Nullable Function<Boolean, A> action, boolean toggle) {
        boolean enabled = action != null;
        return (scope, plain) -> {
            requireWidth(scope, 36, toggle ? "toggle" : "checkbox");
            Theme theme = scope.theme();
            Text title = title(scope, name);
            String state = binaryState(scope, toggle, value, plain);
            Text caption = prefix(scope, state + " ", title);
            int ink = enabled ? theme.text() : theme.muted();
            Node<A> content = label(caption, ink);
            return link(caption, enabled ? action.apply(!value) : null, enabled, content);
        };
    }

    private static <A> Node<A> block(int w, int h, int color) {
        return Node.box(Style.builder().fill(color).radius(h / 2).build(), new Node.Space<>(w, h));
    }

    private static <A> Node<A> cell(BuildScope scope, boolean plain, boolean enabled, boolean selected, Text text, boolean stretch) {
        Theme theme = scope.theme();
        boolean highlighted = selected && (enabled || stretch);
        Node<A> content = label(text, cellInk(theme, enabled, !plain && highlighted));
        if (stretch) { content = centered(content); }
        if (plain) { return content; }
        int edge = selected ? theme.accent() : theme.border();
        return Node.box(Style.builder().padding(3).radius(3).border(edge)
                .fill(highlighted ? theme.accent() : theme.surface()).build(),
                content);
    }

    private static int cellInk(Theme theme, boolean enabled, boolean highlighted) {
        if (highlighted) { return theme.surface(); }
        return enabled ? theme.text() : theme.muted();
    }

    private static <A> Node<A> centered(Node<A> child) {
        return new Node.Align<>(Node.Alignment.CENTER, Node.Alignment.CENTER, child);
    }

    private static <A> Node<A> label(Text text, int color) {
        return new Node.Label<>(text, FontSize.BODY, color, false, Node.Overflow.ELLIPSIS);
    }

    private static <A> Node<A> link(Text name, A action, boolean active, Node<A> child) {
        return active ? new Node.Target<>(name, Objects.requireNonNull(action, "action"), null, null, child) : child;
    }

    private static String status(BuildScope scope, boolean selected) {
        return scope.plain(translated(scope, selected ? SELECTED : UNSELECTED, selected ? "Selected" : "Unselected"));
    }

    private static Text translated(BuildScope scope, Text text, String fallback) {
        String result = scope.plain(text);
        return result.isBlank() || text instanceof Text.Translated t && result.equals(t.key().toString())
                ? Text.plain(fallback) : scope.singleLine(text);
    }

    private static Text numbered(BuildScope scope, Text title, int number) {
        return Text.literal(Component.empty().append(scope.resolve().apply(title)).append(Component.text(" " + number)));
    }

    private static Text prefix(BuildScope scope, String prefix, Text title) {
        return prefix.isEmpty() ? title : Text.literal(Component.text(prefix).append(scope.resolve().apply(title)));
    }

    private static Text title(BuildScope scope, Text text) {
        Text title = scope.singleLine(text);
        if (scope.plain(title).isBlank()) { throw new IllegalArgumentException("Empty control label"); }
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
