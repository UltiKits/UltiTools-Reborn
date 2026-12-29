package com.ultikits.ultitools.ui.layout;

import com.ultikits.ultitools.text.Text;
import java.util.ArrayList;
import java.util.List;
import net.kyori.adventure.text.Component;
import org.jetbrains.annotations.ApiStatus;

/** Read-only steps with a zero-based current index. Each needs at least eight pixels.
 * Example: {@code new StepBar<String>(List.of(Text.plain("Pick"), Text.plain("Pay")), 1)}.
 * @since 7.15.0 */
@ApiStatus.Experimental
public record StepBar<A>(List<Text> steps, int current) implements DataComponent<A, StepBar.Piece, Text> {
    /** Layout runs for each step. Column is its index. Example: {@code StepBar.Piece.TRACK}.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public enum Piece implements Part<ItemState<Text>> { TRACK, LABEL, STEP }

    /** @since 7.15.0 */
    @ApiStatus.Experimental
    public StepBar {
        steps = List.copyOf(steps);
        if (current < 0 || current >= steps.size()) throw new IllegalArgumentException("Invalid StepBar index");
    }

    /** @since 7.15.0 */
    @Override @ApiStatus.Experimental
    public PartComponent<A, Piece, ItemState<Text>> parts() {
        return PartComponent.<A, Piece, ItemState<Text>>builder("StepBar").repeated()
                .plain(this::buildPlain).packed(this::packed).build();
    }

    private Node<A> packed(BuildScope scope, PartComponent<A, Piece, ItemState<Text>> parts) {
        int minimum = Math.max(8, scope.width(Text.plain("\u2026"), FontSize.SMALL, true));
        if (!parts.customized(scope, Piece.class) && scope.width() / steps.size() < minimum) throw new IllegalArgumentException("StepBar too narrow");
        List<Node<A>> items = new ArrayList<>();
        List<Node<A>> defaults = new ArrayList<>();
        int remaining = scope.width();
        for (int i = 0; i < steps.size(); i++) {
            int width = Math.max(minimum, remaining / (steps.size() - i));
            remaining -= width;
            int index = i;
            items.add((UiComponent<A>) local -> step(local, parts, index, local.width()));
            defaults.add((UiComponent<A>) local -> step(local, parts, index, width));
        }
        return parts.arrangeItems(scope, true, items, () -> Node.row(0, defaults));
    }

    private Node<A> step(BuildScope scope, PartComponent<A, Piece, ItemState<Text>> parts, int i, int width) {
        Theme t = scope.theme();
        int color = i < current ? t.success() : i == current ? t.accent() : t.muted();
        var state = ItemState.builder(steps.get(i)).column(i).current(i == current).build();
        var track = parts.part(Piece.TRACK, state, true, Style.builder().fill(color).radius(1)
                .width(width - 2).height(3).marginBottom(2).build(), new Node.Space<>(0, 0));
        var label = parts.part(Piece.LABEL, state, true, Style.builder().fontSize(FontSize.SMALL)
                .textColor(color).bold(i == current).build(),
                new Node.Label<>(scope.singleLine(steps.get(i)), null, null, null, Node.Overflow.ELLIPSIS));
        var step = parts.part(Piece.STEP, state, true, Style.builder().width(width).build(), Node.column(0, track, label));
        return parts.arrange(scope, state, true, java.util.Map.of(Piece.TRACK, track, Piece.LABEL, label,
                Piece.STEP, step), () -> step);
    }

    /** @since 7.15.0 */
    @Override @ApiStatus.Experimental
    public Node<A> buildPlain(BuildScope scope) {
        List<Node<A>> items = new ArrayList<>();
        for (int i = 0; i < steps.size(); i++) {
            String mark = i < current ? "[x] " : i == current ? "> " : "[ ] ";
            items.add(Node.text(Text.literal(Component.text(mark).append(DataLabels.resolve(scope, steps.get(i))))));
        }
        return Node.column(1, items);
    }
}
