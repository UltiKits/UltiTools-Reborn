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
public record BarChart<A>(List<Bar> bars) implements DataComponent<A, BarChartPart, BarChart.Bar> {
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
    public PartComponent<A, BarChartPart, ItemState<BarChart.Bar>> parts() {
        return PartComponent.<A, BarChartPart, ItemState<BarChart.Bar>>builder("BarChart").repeated()
                .plain(this::buildPlain).packed(this::packed).build();
    }

    private Node<A> packed(BuildScope scope, PartComponent<A, BarChartPart, ItemState<BarChart.Bar>> parts) {
        int minimum = Math.max(8, scope.width(Text.plain("\u2026"), FontSize.BODY, false));
        long max = Math.max(1, bars.stream().mapToLong(Bar::value).max().orElseThrow());
        List<Node<A>> rows = new ArrayList<>();
        for (Bar bar : bars) {
            Text number = Text.plain(Long.toString(bar.value));
            int reserved = scope.width(number, FontSize.BODY, false) + 4;
            if (!parts.customized(scope, BarChartPart.class) && scope.width() - reserved < minimum) throw new IllegalArgumentException("BarChart too narrow for label and value");
            var state = ItemState.builder(bar).row(rows.size()).build();
            rows.add((UiComponent<A>) local -> {
                int available = local.width() - reserved;
                var nodes = new java.util.EnumMap<BarChartPart, Node<A>>(BarChartPart.class);
                var style = parts.resolve(local, BarChartPart.LABEL, state,
                        Style.builder().width(Math.max(minimum, available)).marginRight(4).build());
                var label = parts.resolvedPart(BarChartPart.LABEL, state, true, style.toBuilder().textColor(null).build(),
                        new Node.Label<>(local.singleLine(bar.label), null, style.textColor(), null, Node.Overflow.ELLIPSIS));
                var value = parts.part(BarChartPart.VALUE, state, true, Style.builder().build(), Node.text(number));
                nodes.put(BarChartPart.LABEL, label);
                nodes.put(BarChartPart.VALUE, value);
                var track = parts.resolve(local, BarChartPart.TRACK, state, Style.builder().width(local.width()).height(6)
                        .radius(2).fill(local.theme().border()).marginTop(2).build());
                int pixels = ProgressBar.pixels((double) bar.value / max, track.width());
                var layers = new ArrayList<Node.At<A>>();
                var base = parts.resolvedPart(BarChartPart.TRACK, state, true, track, new Node.Space<>(0, 0));
                nodes.put(BarChartPart.TRACK, base);
                layers.add(new Node.At<>(0, 0, base));
                if (pixels > 0) {
                    var barStyle = parts.resolve(local, BarChartPart.BAR, state, Style.builder().width(pixels).height(track.height())
                            .radius(Math.min(2, pixels / 2)).fill(local.theme().accent()).build());
                    if (barStyle.width() == pixels) barStyle = barStyle.toBuilder()
                            .width(Math.max(0, pixels - barStyle.marginLeft() - barStyle.marginRight())).build();
                    var fill = parts.resolvedPart(BarChartPart.BAR, state, true, barStyle, new Node.Space<>(0, 0));
                    nodes.put(BarChartPart.BAR, fill);
                    layers.add(new Node.At<>(track.marginLeft(), track.marginTop(), fill));
                }
                return parts.arrange(local, state, true, nodes, () -> Node.column(0, Node.row(0, label, value),
                        new Node.Stack<>(track.width() + track.marginLeft() + track.marginRight(),
                                track.height() + track.marginTop() + track.marginBottom(), layers)));
            });
        }
        return parts.arrangeItems(scope, true, rows, () -> Node.column(4, rows));
    }

    /** @since 7.15.0 */
    @Override @ApiStatus.Experimental
    public Node<A> buildPlain(BuildScope scope) {
        return Node.column(1, bars.stream().map(bar ->
                Node.<A>text(Text.literal(Component.empty().append(DataLabels.resolve(scope, bar.label))
                        .append(Component.text(": " + bar.value))))).toList());
    }
}
