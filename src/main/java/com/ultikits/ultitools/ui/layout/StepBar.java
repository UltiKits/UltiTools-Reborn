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
public record StepBar<A>(List<Text> steps, int current) implements UiComponent<A> {
    /** @since 7.15.0 */
    @ApiStatus.Experimental
    public StepBar {
        steps = List.copyOf(steps);
        if (current < 0 || current >= steps.size()) throw new IllegalArgumentException("Invalid StepBar index");
    }

    /** @since 7.15.0 */
    @Override @ApiStatus.Experimental
    public Node<A> build(BuildScope scope) {
        int minimum = Math.max(8, scope.width(Text.plain("\u2026"), FontSize.SMALL, true));
        if (scope.width() / steps.size() < minimum) throw new IllegalArgumentException("StepBar too narrow");
        List<Node<A>> items = new ArrayList<>();
        Theme t = scope.theme();
        int remaining = scope.width();
        for (int i = 0; i < steps.size(); i++) {
            int width = remaining / (steps.size() - i);
            remaining -= width;
            int color = i < current ? t.success() : i == current ? t.accent() : t.muted();
            Node<A> track = Node.box(Style.builder().fill(color).radius(1).build(), new Node.Space<>(width - 2, 3));
            Node<A> label = new Node.Label<>(scope.singleLine(steps.get(i)), FontSize.SMALL, color, i == current, Node.Overflow.ELLIPSIS);
            items.add(Node.box(Style.builder().width(width).build(), Node.column(2, track, label)));
        }
        return Node.row(0, items);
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
