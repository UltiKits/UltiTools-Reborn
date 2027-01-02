package com.ultikits.ultitools.ui.layout;

import com.ultikits.ultitools.text.MessageKey;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.Tone;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.function.IntFunction;
import java.util.function.Supplier;
import net.kyori.adventure.text.Component;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

import static com.ultikits.ultitools.ui.Layout.contentHeight;
import static com.ultikits.ultitools.ui.Layout.contentWidth;

/**
 * Stateless controls for module and connected plugin pages. Pass the current value on each
 * build. Action factories must be pure: layout can call them repeatedly before any click.
 * Pass a null action factory to disable the entire control. Controls in a row use their content width.
 * Wrap each in {@code Node.fill} to share the remaining row width instead.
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
 *     Node.fill(Controls.button(Text.plain("Buy"), "buy", Tone.PRIMARY)));
 * }</pre>
 * Steppers and quantity bars derive repeat keys from the control type and displayed name.
 * Pages use {@code pages.page.PREVIOUS} and {@code pages.page.NEXT} in every locale.
 * Supply a unique key per instance when names coincide or rapid clicks will be dropped.
 * Pages and steppers append the
 * direction, as do compact quantity controls. Numbered segments append the value.
 * Checkbox and radio MARK use textColor for the check or dot and border for the outline.
 * Set both to red for a red symbol and outline. Null textColor restores the state default.
 * Tabs and radio append the zero-based
 * index to an explicit key. Change that key when reordering choices.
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

    /** A button that fills its column and fits its name in a row. A null action disables it.
     * Rapid clicks are dropped by default. To preserve them, set a unique {@code key} and change it for each new record.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public static <A> PartComponent<A, ButtonPart, ControlState> button(Text name, @Nullable A action) {
        return button(name, action, Tone.DEFAULT);
    }

    /** Themed button with a centered name. Set ButtonPart.BODY width to zero to fit the name even in columns. A null action disables it.
     * Rapid clicks are dropped by default. To preserve them, set a unique {@code key} and change it for each new record.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public static <A> PartComponent<A, ButtonPart, ControlState> button(Text name, @Nullable A action, Tone tone) {
        Objects.requireNonNull(tone, "tone");
        return PartComponent.<A, ButtonPart, ControlState>builder("button").arrangeable().targets()
                .plain((scope, p) -> {
                    Text title = title(scope, name);
                    return p.target(title, action, cell(scope, true, action != null, false, DataLabels.name(scope, name), true));
                }).packed((scope, p) -> {
                    Text title = title(scope, name);
                    var st = ControlState.builder(title).enabled(action != null).clickable(action != null).tone(tone).build();
                    return p.target(title, action, face(scope, p, st, ButtonPart.BODY, ButtonPart.LABEL,
                            null, null, tone != Tone.DEFAULT && st.enabled(), st.enabled()));
                }).build();
    }

    private static <A, P extends Enum<P> & Part<ControlState>> Node<A> caption(
            PartComponent<A, P, ControlState> p, P key, ControlState st, Text text, int ink) {
        return p.part(key, st, st.clickable(), Style.builder().textColor(ink).build(),
                Node.<A>text(text).overflow(Node.Overflow.ELLIPSIS));
    }

    private static Style.Builder surface(Theme theme, boolean selected, boolean highlighted) {
        return Style.builder().padding(3).radius(3).border(selected ? theme.accent() : theme.border())
                .fill(highlighted ? theme.accent() : theme.surface());
    }

    private static void styleButton(Style.Builder base, BuildScope scope, boolean highlighted, Tone tone) {
        base.width(scope.defaultWidth());
        if (!highlighted) return;
        Theme theme = scope.theme();
        int color = switch (tone) {
            case SUCCESS -> theme.success();
            case DANGER -> theme.danger();
            case WARNING -> theme.warning();
            case INFO -> theme.info();
            default -> theme.accent();
        };
        base.fill(color).border(color);
    }

    private static <A, P extends Enum<P> & Part<ControlState>> Node<A> face(BuildScope scope,
            PartComponent<A, P, ControlState> p, ControlState st, P body, P label, P mark, String prefix,
            boolean selected, boolean enabled) {
        Theme theme = scope.theme();
        boolean highlighted = selected && mark == null;
        int ink = cellInk(theme, enabled, highlighted);
        Map<P, Node<A>> nodes = new java.util.HashMap<>();
        var base = surface(theme, selected, highlighted);
        if (body == RadioPart.BODY && selected && !enabled) base.border(theme.muted());
        if (body == ButtonPart.BODY) styleButton(base, scope, highlighted, st.tone());
        Style frame = body == null ? Style.builder().build() : p.resolve(scope, body, st, base.build());
        var type = PartComponent.inherit(Style.builder().textColor(ink), frame).build();
        var text = p.part(label, st, st.clickable(), type,
                Node.<A>text(st.name()).overflow(Node.Overflow.ELLIPSIS));
        nodes.put(label, text);
        Node<A> content = body == ButtonPart.BODY && frame.width() == 0 ? text : centered(text);
        if (mark != null) {
            int advance = scope.width(Text.plain(prefix), FontSize.BODY, false);
            int limit = scope.width() - frame.paddingLeft() - frame.paddingRight()
                    - scope.width(Text.plain("…"), FontSize.BODY, false);
            nodes.put(mark, SelectionMarks.choice(scope, p, mark, st, frame, Math.min(advance, limit)));
            content = Node.row(0, nodes.get(mark), Node.flexible(text));
        }
        Function<Node<A>, Node<A>> wrap = child -> body == null ? child :
                p.resolvedPart(body, st, st.clickable(), frame, child);
        var result = wrap.apply(content);
        if (body != null) nodes.put(body, result);
        return p.arrange(scope, st, st.clickable(), nodes, wrap, () -> result);
    }

    /** Horizontal tabs with a zero-based selected index.
     * Wrap crowded tabs in {@code Node.fill} inside a row so they wrap within the remaining width.
     * Tabs wrap when crowded. An invalid index, including -1, leaves every tab unselected.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public static <A> PartComponent<A, TabPart, ControlState> tabs(List<Text> names, int selected, @Nullable IntFunction<A> action) {
        return choices(List.copyOf(names), selected, action, TabPart.BODY, TabPart.LABEL, null, TabPart.EMPTY);
    }

    /** Vertical single-choice list with a zero-based selected index or -1 for no selection.
     * Any out-of-range index leaves all choices unselected.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public static <A> PartComponent<A, RadioPart, ControlState> radio(List<Text> names, int selected, @Nullable IntFunction<A> action) {
        return choices(List.copyOf(names), selected, action, RadioPart.BODY, RadioPart.LABEL, RadioPart.MARK, RadioPart.EMPTY);
    }

    /** Previous and next page, numbered from one. Totals below one count as one page.
     * The current page is clamped to the nearest available page.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public static <A> PartComponent<A, PagePart, ControlState> pages(int page, int total, @Nullable IntFunction<A> action) {
        int last = Math.max(1, total);
        int current = Math.clamp(page, 1, last);
        return control("pages", false, (scope, plain, p) -> {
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
            if (plain || !p.rearranges()) requireWidth(scope, arrows + (plain ? 0 : 6), "pages");
            var prev = step(scope, plain, p, p, PagePart.PREVIOUS, left,
                    stepState(title, action != null, current > 1, current - 1), action);
            var next = step(scope, plain, p, p, PagePart.NEXT, right,
                    stepState(title, action != null, current < last, current + 1), action);
            int ink = action == null ? scope.theme().muted() : scope.theme().text();
            var st = ControlState.builder(title).enabled(action != null).value(current).build();
            Node<A> center = plain ? label(counter, ink) : caption(p, PagePart.COUNTER, st, counter, ink);
            Node<A> row = pageRow(scope, side, arrows, prev, center, next);
            return plain ? row : p.arrange(scope, st, st.enabled(), Map.of(PagePart.PREVIOUS, prev,
                    PagePart.NEXT, next, PagePart.COUNTER, center), () -> row);
        });
    }

    private static <A> Node<A> pageRow(BuildScope scope, int side, int arrows, Node<A> prev, Node<A> center, Node<A> next) {
        return side < arrows ? Node.column(2, prev, centered(center), next)
                : Node.row(4, DataLabels.share(scope, prev), center, DataLabels.share(scope, next));
    }

    private static int widest(BuildScope scope, Text left, Text right) {
        return Math.max(scope.width(left, FontSize.BODY, false), scope.width(right, FontSize.BODY, false));
    }

    /** Decrease or increase by one within inclusive bounds after clamping the value.
     * @throws IllegalArgumentException if min exceeds max
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public static <A> PartComponent<A, StepperPart, ControlState> stepper(Text name, int requested, int min, int max,
                                             @Nullable IntFunction<A> action) {
        return stepper(name, requested, min, max, action, null);
    }

    private static <A> PartComponent<A, StepperPart, ControlState> stepper(Text name, int requested, int min, int max,
            @Nullable IntFunction<A> action, @Nullable PartComponent<A, QuantityPart, ControlState> quantity) {
        boolean enabled = action != null;
        int value = Math.clamp(requested, min, max);
        return control("stepper", false, (scope, plain, p) -> {
            Text title = title(scope, name);
            String number = Integer.toString(value);
            Text left = Text.plain("-");
            Text right = Text.plain("+");
            Text center = Text.plain(number);
            if (plain || !p.rearranges()) {
                requireWidth(scope, 22L + scope.width(left, FontSize.BODY, false)
                        + scope.width(right, FontSize.BODY, false) + scope.width(center, FontSize.BODY, false),
                        "stepper");
            }
            PartComponent<A, ?, ControlState> targets = quantity == null ? p : quantity;
            var dec = step(scope, plain, p, targets, StepperPart.DECREASE, left,
                    stepState(title, enabled, value > min, value - 1), action);
            var inc = step(scope, plain, p, targets, StepperPart.INCREASE, right,
                    stepState(title, enabled, value < max, value + 1), action);
            int ink = enabled ? scope.theme().text() : scope.theme().muted();
            var st = ControlState.builder(title).enabled(enabled).value(value).build();
            Node<A> numberNode = plain ? label(center, ink) : caption(p, StepperPart.VALUE, st, center, ink);
            Node<A> heading = stepHeading(scope, plain, p, quantity, st);
            Node<A> result = Node.column(2, heading, Node.row(4, dec, numberNode, inc));
            return plain ? result : p.arrange(scope, st, enabled, Map.of(StepperPart.LABEL, heading,
                    StepperPart.DECREASE, dec, StepperPart.INCREASE, inc, StepperPart.VALUE, numberNode), () -> result);
        });
    }

    private static <A> Node<A> stepHeading(BuildScope scope, boolean plain, PartComponent<A, StepperPart, ControlState> stepper,
            @Nullable PartComponent<A, QuantityPart, ControlState> quantity, ControlState state) {
        int ink = scope.theme().text();
        if (plain) return label(state.name(), ink);
        return quantity == null ? caption(stepper, StepperPart.LABEL, state, state.name(), ink)
                : DataLabels.compactPart(quantity, QuantityPart.LABEL, state, state.clickable(),
                        Style.builder().textColor(ink).build(), Node.<A>text(state.name()).overflow(Node.Overflow.ELLIPSIS));
    }

    /** One numbered segment per integer, including both endpoints. Values clamp to the range.
     * Large ranges use a stepper retaining the key prefix, hint and LABEL edits. The suffixes
     * become DECREASE and INCREASE. CELL, NUMBER and TRACK have no corresponding segments.
     * @throws IllegalArgumentException if min exceeds max
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public static <A> PartComponent<A, QuantityPart, ControlState> quantityBar(Text name, int requested, int min, int max,
                                                 @Nullable IntFunction<A> action) {
        int value = Math.clamp(requested, min, max);
        boolean enabled = action != null;
        return control("quantityBar", true, (scope, plain, p) -> {
            long count = (long) max - min + 1;
            if (!quantityFits(scope, plain, p, count, min, max)) {
                var compact = stepper(name, value, min, max, action, p);
                if (plain) return compact.buildPlain(scope);
                return Node.box(Style.builder().width(scope.defaultWidth()).build(), compact.build(scope));
            }
            Text title = title(scope, name);
            List<Node<A>> cells = new ArrayList<>();
            List<Node<A>> numbers = new ArrayList<>();
            List<Node<A>> tracks = new ArrayList<>();
            Theme theme = scope.theme();
            for (int i = 0; i < count; i++) {
                int n = min + i;
                boolean selected = n == value;
                Text target = numbered(scope, title, n);
                String caption = selected && plain ? "[" + n + "]" : Integer.toString(n);
                boolean active = enabled && !selected;
                A click = active ? action.apply(n) : null;
                Node<A> cell;
                if (plain) cell = cell(scope, true, enabled, selected, Text.plain(caption), false);
                else {
                    var st = ControlState.builder(title).enabled(enabled).clickable(active).index(i).value(n).selected(selected).build();
                    var frame = p.resolve(scope, QuantityPart.CELL, st, surface(theme, selected, enabled && selected).build());
                    int color = cellInk(theme, enabled, enabled && selected);
                    var number = p.part(QuantityPart.NUMBER, st, active,
                            PartComponent.inherit(Style.builder().textColor(color), frame).build(),
                            Node.<A>text(Text.plain(caption)).overflow(Node.Overflow.ELLIPSIS));
                    var button = p.resolvedPart(QuantityPart.CELL, st, active, frame, number);
                    UiComponent<A> mark = quantityMark(p, st, active, theme, enabled && n <= value, selected);
                    numbers.add(DataLabels.share(scope, p.target(target, click, number, Integer.toString(n), scope.plain(title))));
                    tracks.add(DataLabels.share(scope, p.target(target, click, mark, Integer.toString(n), scope.plain(title))));
                    cell = Node.column(1, button, mark);
                }
                cells.add(p.target(target, click, cell, Integer.toString(n), scope.plain(title)));
            }
            if (plain) return Node.column(2, label(title, theme.text()), itemRow(scope, 2, cells));
            var st = ControlState.builder(title).enabled(enabled).value(value).build();
            var heading = caption(p, QuantityPart.LABEL, st, title, theme.text());
            var row = p.arrangeItems(scope, enabled, cells, () -> itemRow(scope, 2, cells));
            return p.arrange(scope, st, enabled, Map.of(QuantityPart.LABEL, heading, QuantityPart.CELL, row,
                    QuantityPart.NUMBER, Node.row(2, numbers), QuantityPart.TRACK, Node.row(2, tracks)),
                    () -> Node.column(2, heading, row));
        });
    }

    private static <A> boolean quantityFits(BuildScope scope, boolean plain,
                                               PartComponent<A, QuantityPart, ControlState> p, long count, int min, int max) {
        int digits = Math.max(width(scope, min), width(scope, max));
        boolean custom = !plain && p.rearranges();
        if (custom) return count <= (long) contentWidth() * contentHeight();
        int spacing = plain ? scope.width(Text.plain("[]"), FontSize.BODY, false) + 2 : 8;
        return count * (digits + spacing) - 2 <= scope.width();
    }

    private static <A> UiComponent<A> quantityMark(PartComponent<A, QuantityPart, ControlState> p,
                                                   ControlState st, boolean active, Theme theme, boolean filled, boolean selected) {
        int color = filled ? theme.accent() : theme.border();
        var markStyle = Style.builder().height(selected ? 4 : 2).radius(selected ? 2 : 1)
                .marginTop(selected ? 0 : 1).marginBottom(selected ? 0 : 1).fill(color).build();
        return local -> p.resolvedPart(QuantityPart.TRACK, st, active,
                p.graphic(local, QuantityPart.TRACK, st, markStyle.toBuilder()
                        .width(local.defaultWidth() == 0 ? width(local, st.value()) + 6 : local.width()).build()), Node.space(0, 0));
    }

    /** Two-position switch. The action receives the opposite value.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public static <A> PartComponent<A, TogglePart, ToggleState> toggle(
            Text name, boolean on, @Nullable Function<Boolean, A> action) {
        return PartComponent.<A, TogglePart, ToggleState>builder("toggle").arrangeable().targets()
                .plain((scope, p) -> binary(scope, p, name, on, action, true, true))
                .packed((scope, parts) -> {
                    Theme theme = scope.theme();
                    Text title = title(scope, name);
                    boolean enabled = action != null;
                    var state = ToggleState.builder(title).on(on).enabled(enabled).clickable(enabled).build();
                    int color = enabled && on ? theme.accent() : theme.muted();
                    var rail = parts.graphic(scope, TogglePart.TRACK, state,
                            Style.builder().width(20).height(10).fill(color).radius(5).build());
                    var knob = parts.graphic(scope, TogglePart.THUMB, state,
                            Style.builder().width(8).height(8).margin(1).fill(theme.surface()).radius(4).build());
                    var track = sized(parts, TogglePart.TRACK, state, rail);
                    var thumb = sized(parts, TogglePart.THUMB, state, knob);
                    var caption = parts.part(TogglePart.LABEL, state, enabled,
                            Style.builder().textColor(enabled ? theme.text() : theme.muted()).build(),
                            Node.<A>text(title).overflow(Node.Overflow.ELLIPSIS));
                    Node<A> body = parts.arrange(scope, state, enabled, Map.of(TogglePart.TRACK, track,
                            TogglePart.THUMB, thumb, TogglePart.LABEL, caption), () -> {
                        int w = rail.width() + rail.marginLeft() + rail.marginRight();
                        int h = rail.height() + rail.marginTop() + rail.marginBottom();
                        if (!parts.rearranges()) requireWidth(scope, w + 16L, "toggle.TRACK");
                        int dx = rail.width() - knob.width() - knob.marginLeft() - knob.marginRight();
                        int dy = rail.height() - knob.height() - knob.marginTop() - knob.marginBottom();
                        if (dx < 0 || dy < 0) throw new IllegalArgumentException("toggle.THUMB exceeds toggle.TRACK");
                        Node<A> slider = Node.stack(w, h, List.of(Node.at(0, 0, track),
                                Node.at(rail.marginLeft() + (on ? dx : 0), rail.marginTop() + dy / 2, thumb)));
                        return Node.row(4, slider, DataLabels.share(scope, caption));
                    });
                    Text target = prefix(scope, binaryState(scope, true, on, false) + " ", title);
                    return parts.target(target, enabled ? action.apply(!on) : null, body);
                }).build();
    }

    private static <A> Node<A> sized(PartComponent<A, TogglePart, ToggleState> parts,
                                      TogglePart part, ToggleState state, Style style) {
        var node = parts.resolvedPart(part, state, state.enabled(), style.toBuilder().margin(0).build(),
                Node.space(0, 0));
        var bounds = Node.stack(style.width(), style.height(), List.of(Node.at(0, 0, node)));
        return Node.stack(style.width() + style.marginLeft() + style.marginRight(),
                style.height() + style.marginTop() + style.marginBottom(),
                List.of(Node.at(style.marginLeft(), style.marginTop(), bounds)));
    }

    /** Independent check mark. The action receives the opposite value.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public static <A> PartComponent<A, CheckboxPart, ControlState> checkbox(Text name, boolean checked, @Nullable Function<Boolean, A> action) {
        return PartComponent.<A, CheckboxPart, ControlState>builder("checkbox").arrangeable().targets()
                .plain((scope, p) -> binary(scope, p, name, checked, action, false, true))
                .packed((scope, p) -> {
                    if (!p.rearranges()) requireWidth(scope, 36, "checkbox");
                    Text title = title(scope, name);
                    String mark = checked ? "[x] " : "[ ] ";
                    var st = ControlState.builder(title).selected(checked).enabled(action != null).clickable(action != null).build();
                    Node<A> row = face(scope, p, st, null, CheckboxPart.LABEL, CheckboxPart.MARK, mark, false, st.enabled());
                    return p.target(prefix(scope, mark, title), action == null ? null : action.apply(!checked), row);
                }).build();
    }

    private interface Layout<A, P extends Enum<P> & Part<ControlState>> {
        Node<A> draw(BuildScope scope, boolean plain, PartComponent<A, P, ControlState> parts);
    }

    private static <A, P extends Enum<P> & Part<ControlState>> PartComponent<A, P, ControlState> control(
            String name, boolean repeated, Layout<A, P> view) {
        var builder = PartComponent.<A, P, ControlState>builder(name).arrangeable().targets();
        return (repeated ? builder.repeated() : builder).plain((scope, p) -> view.draw(scope, true, p))
                .packed((scope, parts) -> view.draw(scope, false, parts)).build();
    }

    private static <A, P extends Enum<P> & Part<ControlState>> PartComponent<A, P, ControlState> choices(
            List<Text> names, int selected, @Nullable IntFunction<A> action, P body, P label, P mark, P empty) {
        boolean radio = mark != null;
        boolean enabled = action != null;
        return control(radio ? "radio" : "tabs", true, (scope, plain, p) -> {
            if (names.isEmpty()) return emptyChoices(scope, plain, p, empty);
            checkChoiceWidth(scope, plain, p, radio);
            List<Node<A>> items = new ArrayList<>();
            for (int i = 0; i < names.size(); i++) {
                boolean current = i == selected;
                boolean active = enabled && !current;
                Text title = title(scope, names.get(i));
                Text caption = prefix(scope, choicePrefix(scope, radio, current, plain), title);
                var st = ControlState.builder(title).enabled(enabled).clickable(active).index(i).selected(current).build();
                Node<A> item = plain
                        ? cell(scope, plain, enabled, current, caption, !radio)
                        : face(scope, p, st, body, label, mark, choicePrefix(scope, radio, current, false), current, enabled);
                A click = active ? action.apply(i) : null;
                Node<A> choice = p.target(caption, click, item, Integer.toString(i), null);
                items.add(choice);
            }
            Supplier<Node<A>> defaults = () -> radio ? Node.column(2, items)
                    : tabRows(scope, items);
            return plain ? defaults.get() : p.arrangeItems(scope, enabled, items, defaults);
        });
    }

    private static <A, P extends Enum<P> & Part<ControlState>> Node<A> emptyChoices(
            BuildScope scope, boolean plain, PartComponent<A, P, ControlState> parts, P empty) {
        if (plain) return Node.text(DataLabels.EMPTY);
        return DataLabels.empty(scope, parts, empty, ControlState.builder(DataLabels.EMPTY).build());
    }

    private static void checkChoiceWidth(BuildScope scope, boolean plain, PartComponent<?, ?, ?> parts, boolean radio) {
        if (plain || !parts.rearranges()) requireWidth(scope, radio ? 32 : 20, radio ? "radio" : "tabs");
    }

    private static <A> Node<A> itemRow(BuildScope scope, int gap, List<Node<A>> items) {
        return scope.defaultWidth() == 0 ? Node.row(gap, items)
                : Node.row(gap, items.stream().map(Node::fill).toList());
    }

    private static <A> Node<A> tabRows(BuildScope scope, List<Node<A>> items) {
        int columns = Math.max(1, (scope.width() + 4) / 24);
        if (items.size() > columns) return DataLabels.grid(scope, columns, 4, items);
        return itemRow(scope, 4, items);
    }

    private static String choicePrefix(BuildScope scope, boolean radio, boolean current, boolean plain) {
        if (!radio) { return plain && current ? "> " : ""; }
        if (plain) { return status(scope, current) + " "; }
        return current ? "(*) " : "( ) ";
    }

    private static ControlState stepState(Text title, boolean enabled, boolean inRange, int destination) {
        return ControlState.builder(title).enabled(enabled).clickable(inRange).value(destination).build();
    }

    private static <A, P extends Enum<P> & Part<ControlState>> Node<A> step(BuildScope scope, boolean plain,
            PartComponent<A, P, ControlState> p, PartComponent<A, ?, ControlState> targets, P key, Text symbol,
            ControlState st, IntFunction<A> action) {
        boolean stretch = key instanceof PagePart;
        boolean active = st.clickable();
        Text title = st.name();
        int destination = st.value();
        var style = surface(scope.theme(), false, false).textColor(cellInk(scope.theme(), active, false)).build();
        Node<A> text = Node.<A>text(symbol).overflow(Node.Overflow.ELLIPSIS);
        Node<A> button = plain ? cell(scope, true, active, false, symbol, stretch)
                : p.part(key, st, active, style, stretch ? centered(text) : text);
        Text name = active ? numbered(scope, title, destination) : title;
        Node<A> target = targets.target(name, active ? action.apply(destination) : null, button, key.name(), stretch ? "page" : scope.plain(title));
        // Without the resource pack, a disabled page button without a hint would be a lone word between the lines.
        return plain && stretch && !active && target == button ? Node.space(0, 0) : target;
    }

    private static String binaryState(BuildScope scope, boolean toggle, boolean value, boolean plain) {
        if (toggle) { return scope.plain(translated(scope, value ? SWITCH_ON : SWITCH_OFF, value ? "On" : "Off")); }
        if (plain) { return status(scope, value); }
        return value ? "[x]" : "[ ]";
    }

    private static <A> Node<A> binary(BuildScope scope, PartComponent<A,?,?> parts, Text name, boolean value,
                                       @Nullable Function<Boolean, A> action, boolean toggle, boolean plain) {
        requireWidth(scope, 36, toggle ? "toggle" : "checkbox");
        Text caption = prefix(scope, binaryState(scope, toggle, value, plain) + " ", title(scope, name));
        Node<A> content = label(caption, action != null ? scope.theme().text() : scope.theme().muted());
        return parts.target(caption, action == null ? null : action.apply(!value), content);
    }

    private static <A> Node<A> cell(BuildScope scope, boolean plain, boolean enabled, boolean selected, Text text, boolean stretch) {
        Theme theme = scope.theme();
        boolean highlighted = selected && (enabled || stretch);
        Node<A> content = label(text, cellInk(theme, enabled, !plain && highlighted));
        if (stretch) { content = centered(content); }
        if (plain) { return content; }
        return Node.box(surface(theme, selected, highlighted).build(), content);
    }

    private static int cellInk(Theme theme, boolean enabled, boolean highlighted) {
        if (highlighted) { return theme.surface(); }
        return enabled ? theme.text() : theme.muted();
    }

    private static <A> Node<A> centered(Node<A> child) {
        return Node.align(Node.Alignment.CENTER, Node.Alignment.CENTER, child);
    }

    private static <A> Node<A> label(Text text, int color) {
        return Node.<A>text(text).size(FontSize.BODY).color(color).bold(false).overflow(Node.Overflow.ELLIPSIS);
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
        return DataLabels.name(scope, scope.singleLine(text));
    }

    private static int width(BuildScope scope, int value) {
        return scope.width(Text.plain(String.valueOf(value)), FontSize.BODY, false);
    }

    private static void requireWidth(BuildScope scope, long needed, String control) {
        if (scope.width() < needed) { throw new IllegalArgumentException(control + " needs width " + needed); }
    }
}
