package com.ultikits.ultitools.ui.layout;

import com.ultikits.ultitools.text.Text;
import java.util.ArrayList;
import java.util.List;
import net.kyori.adventure.text.Component;
import org.jetbrains.annotations.ApiStatus;

/** Read-only steps with a clamped zero-based current index, or -1 for an empty list.
 * In narrow lists STEP and LABEL remain available, but there is no TRACK.
 * Example: {@code StepBar.<String>of(List.of(Text.plain("Pick"), Text.plain("Pay")), 1)}.
 * @since 7.15.0 */
@ApiStatus.Experimental
public final class StepBar<A> extends DataComponent<A, StepBarPart, Text, StepBar<A>> {
    private final List<Text> steps;
    private final int current;

    /** @since 7.15.0 */
    @ApiStatus.Experimental
    public static <A> StepBar<A> of(List<Text> steps, int current) {
        return new StepBar<>(steps, current);
    }

    /** @since 7.15.0 */
    @ApiStatus.Experimental public StepBar<A> current(int index) {
        return StepBar.<A>of(steps, index).copy(edits);
    }

    private StepBar(StepBar<A> source, Edits<A, StepBarPart, Text> edits) {
        super(edits);
        steps = source.steps;
        current = source.current;
    }

    @Override protected StepBar<A> copy(Edits<A, StepBarPart, Text> edits) {
        return new StepBar<>(this, edits);
    }

    private StepBar(List<Text> steps, int current) {
        this.steps = List.copyOf(steps);
        this.current = this.steps.isEmpty() ? -1 : Math.clamp(current, 0, this.steps.size() - 1);
    }

    /** @since 7.15.0 */
    @ApiStatus.Experimental public List<Text> steps() { return steps; }

    /** @since 7.15.0 */
    @ApiStatus.Experimental public int current() { return current; }

    /** @since 7.15.0 */
    @Override @ApiStatus.Experimental
    protected PartComponent<A, StepBarPart, ItemState<Text>> defaults() {
        return PartComponent.<A, StepBarPart, ItemState<Text>>builder("StepBar").arrangeable().repeated()
                .plain(this::defaultPlain).packed(this::packed).build();
    }

    private Node<A> packed(BuildScope scope, PartComponent<A, StepBarPart, ItemState<Text>> parts) {
        if (steps.isEmpty()) return DataLabels.empty(scope, parts, StepBarPart.EMPTY, ItemState.builder(DataLabels.EMPTY).build());
        int minimum = Math.max(8, scope.width(Text.plain("\u2026"), FontSize.SMALL, true));
        if (!parts.rearranges() && scope.width() / steps.size() < minimum) return compact(scope, parts);
        List<Node<A>> items = new ArrayList<>();
        List<Node<A>> defaults = new ArrayList<>();
        int remaining = scope.defaultWidth();
        if (remaining == 0) {
            int widest = minimum;
            for (int i = 0; i < steps.size(); i++) {
                widest = Math.max(widest, scope.width(scope.singleLine(steps.get(i)), FontSize.SMALL, i == current));
            }
            remaining = (int) Math.min(scope.width(), (long) widest * steps.size());
        }
        for (int i = 0; i < steps.size(); i++) {
            int width = Math.max(minimum, remaining / (steps.size() - i));
            remaining -= width;
            int index = i;
            items.add((UiComponent<A>) local -> step(local, parts, index,
                    local.defaultWidth() == 0 ? width : local.defaultWidth()));
            defaults.add((UiComponent<A>) local -> step(local, parts, index, width));
        }
        return parts.arrangeItems(scope, true, items, () -> Node.row(0, defaults));
    }

    private Node<A> step(BuildScope scope, PartComponent<A, StepBarPart, ItemState<Text>> parts, int i, int width) {
        Theme t = scope.theme();
        int color = i < current ? t.success() : i == current ? t.accent() : t.muted();
        var state = ItemState.builder(steps.get(i)).column(i).current(i == current).build();
        var strip = parts.graphic(scope, StepBarPart.TRACK, state, Style.builder().fill(color).radius(1)
                .width(width - 2).height(3).marginBottom(2).build());
        var track = parts.resolvedPart(StepBarPart.TRACK, state, true, strip, Node.space(0, 0));
        var frame = parts.resolve(scope, StepBarPart.STEP, state, Style.builder().width(width).build());
        var label = parts.part(StepBarPart.LABEL, state, true, PartComponent.inherit(Style.builder().fontSize(FontSize.SMALL)
                .textColor(color).bold(i == current), frame).build(),
                Node.<A>text(scope.singleLine(DataLabels.name(scope, steps.get(i)))).overflow(Node.Overflow.ELLIPSIS));
        var step = parts.resolvedPart(StepBarPart.STEP, state, true, frame, Node.column(0, track, label));
        return parts.arrange(scope, state, true, java.util.Map.of(StepBarPart.TRACK, track, StepBarPart.LABEL, label,
                StepBarPart.STEP, step), () -> step);
    }

    private Node<A> compact(BuildScope scope, PartComponent<A, StepBarPart, ItemState<Text>> parts) {
        if (!parts.customized(scope, StepBarPart.class)) return buildPlain(scope);
        var rows = new ArrayList<Node<A>>();
        for (int i = 0; i < steps.size(); i++) {
            var state = ItemState.builder(steps.get(i)).column(i).current(i == current).build();
            var frame = DataLabels.compactStyle(scope, parts.resolve(scope, StepBarPart.STEP, state, Style.builder().build()));
            var label = DataLabels.compactPart(parts, StepBarPart.LABEL, state, true, PartComponent.inherit(Style.builder(), frame).build(),
                    Node.text(marked(scope, i)));
            rows.add(parts.resolvedPart(StepBarPart.STEP, state, true, frame, label));
        }
        return Node.column(1, rows);
    }

    private Text marked(BuildScope scope, int i) {
        String mark = i < current ? "[x] " : i == current ? "> " : "[ ] ";
        return Text.literal(Component.text(mark).append(DataLabels.resolve(scope, DataLabels.name(scope, steps.get(i)))));
    }

    /** @since 7.15.0 */
    @Override @ApiStatus.Experimental
    protected Node<A> defaultPlain(BuildScope scope) {
        if (steps.isEmpty()) return Node.text(DataLabels.EMPTY);
        List<Node<A>> items = new ArrayList<>();
        for (int i = 0; i < steps.size(); i++) {
            items.add(Node.text(marked(scope, i)));
        }
        return Node.column(1, items);
    }
}
