package com.ultikits.ultitools.ui.layout;

import com.ultikits.ultitools.text.Text;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import net.kyori.adventure.text.Component;
import org.jetbrains.annotations.ApiStatus;

/**
 * Horizontal bars scaled to the largest count. All zeroes leave empty tracks.
 * Negative counts are rejected. Counts up to Long.MAX_VALUE retain exact labels,
 * with ratios computed before pixel scaling to avoid integer overflow.
 * Long names use ellipsis. The number must fit alongside the name.
 * Example: {@code new BarChart<String>(List.of(new BarChart.Bar(Text.plain("Oak"), 42)))}.
 * @since 7.15.0
 */
@ApiStatus.Experimental
public record BarChart<A>(List<Bar> bars) implements UiComponent<A> {
    /** @since 7.15.0 */
    @ApiStatus.Experimental
    public BarChart {
        bars = List.copyOf(bars);
        if (bars.isEmpty()) throw new IllegalArgumentException("BarChart requires data");
    }

    /** @since 7.15.0 */
    @ApiStatus.Experimental
    public record Bar(Text label, long value) {
        /** @since 7.15.0 */
        @ApiStatus.Experimental
        public Bar {
            Objects.requireNonNull(label);
            if (value < 0) throw new IllegalArgumentException("BarChart requires nonnegative counts");
        }
    }

    /** @since 7.15.0 */
    @Override @ApiStatus.Experimental
    public Node<A> build(BuildScope scope) {
        int minimum = Math.max(8, scope.width(Text.plain("\u2026"), FontSize.BODY, false));
        long max = Math.max(1, bars.stream().mapToLong(Bar::value).max().orElseThrow());
        List<Node<A>> rows = new ArrayList<>();
        for (Bar bar : bars) {
            Text number = Text.plain(Long.toString(bar.value));
            int available = scope.width() - scope.width(number, FontSize.BODY, false) - 4;
            if (available < minimum) throw new IllegalArgumentException("BarChart too narrow for label and value");
            Node<A> label = Node.box(Style.builder().width(available).build(),
                    new Node.Label<>(scope.singleLine(bar.label), FontSize.BODY, null, false, Node.Overflow.ELLIPSIS));
            rows.add(Node.column(2, Node.row(4, label, Node.text(number)), new ProgressBar<>((double) bar.value / max)));
        }
        return Node.column(4, rows);
    }

    /** @since 7.15.0 */
    @Override @ApiStatus.Experimental
    public Node<A> buildPlain(BuildScope scope) {
        return Node.column(1, bars.stream().map(bar ->
                Node.<A>text(Text.literal(Component.empty().append(DataLabels.resolve(scope, bar.label))
                        .append(Component.text(": " + bar.value))))).toList());
    }
}
