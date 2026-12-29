package com.ultikits.ultitools.ui.layout;

import com.ultikits.ultitools.text.Text;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import net.kyori.adventure.text.Component;
import org.jetbrains.annotations.ApiStatus;

/**
 * Horizontal bars scaled to the largest count. All zeroes leave empty tracks.
 * Negative counts become zero. Counts up to Long.MAX_VALUE retain exact labels,
 * with ratios computed before pixel scaling to avoid integer overflow.
 * Long names use ellipsis. Narrow views list values as text.
 * LABEL and VALUE remain available in the list. TRACK and BAR require a plot.
 * Example: {@code BarChart.<String>of(List.of(BarChart.Bar.of(Text.plain("Oak"), 42)))}.
 * @since 7.15.0
 */
@ApiStatus.Experimental
public final class BarChart<A> extends DataComponent<A, BarChartPart, BarChart.Bar, BarChart<A>> {
    private final List<Bar> bars;

    /** @since 7.15.0 */
    @ApiStatus.Experimental
    public static <A> BarChart<A> of(List<Bar> bars) {
        return new BarChart<>(bars);
    }

    private BarChart(BarChart<A> source, Edits<A, BarChartPart, BarChart.Bar> edits) {
        super(edits);
        bars = source.bars;
    }

    @Override protected BarChart<A> copy(Edits<A, BarChartPart, BarChart.Bar> edits) {
        return new BarChart<>(this, edits);
    }

    private BarChart(List<Bar> bars) {
        this.bars = List.copyOf(bars);
    }

    /** @since 7.15.0 */
    @ApiStatus.Experimental public List<Bar> bars() { return bars; }

    /** @since 7.15.0 */
    @ApiStatus.Experimental
    public static final class Bar {
        private final Text label;
        private final long value;

        /** @since 7.15.0 */
        @ApiStatus.Experimental
        public static Bar of(Text label, long value) {
            return new Bar(label, value);
        }

        private Bar(Text label, long value) {
            Objects.requireNonNull(label);
            this.label = label;
            this.value = Math.max(0, value);
        }

        /** @since 7.15.0 */
        @ApiStatus.Experimental public Text label() { return label; }

        /** @since 7.15.0 */
        @ApiStatus.Experimental public long value() { return value; }
    }

    /** @since 7.15.0 */
    @Override @ApiStatus.Experimental
    protected PartComponent<A, BarChartPart, ItemState<BarChart.Bar>> defaults() {
        return PartComponent.<A, BarChartPart, ItemState<BarChart.Bar>>builder("BarChart").arrangeable().repeated()
                .plain(this::defaultPlain).packed(this::packed).build();
    }

    private int naturalWidth(BuildScope scope, int minimum) {
        int widest = 0;
        for (Bar bar : bars) {
            int label = scope.width(scope.singleLine(bar.label), FontSize.BODY, false);
            int value = scope.width(Text.plain(Long.toString(bar.value)), FontSize.BODY, false);
            widest = Math.max(widest, Math.max(minimum, label) + 4 + value);
        }
        return widest;
    }

    private Node<A> packed(BuildScope scope, PartComponent<A, BarChartPart, ItemState<BarChart.Bar>> parts) {
        if (bars.isEmpty()) return DataLabels.empty(scope, parts, BarChartPart.EMPTY,
                ItemState.builder(Bar.of(DataLabels.EMPTY, 0)).build());
        int minimum = Math.max(8, scope.width(Text.plain("\u2026"), FontSize.BODY, false));
        long max = Math.max(1, bars.stream().mapToLong(Bar::value).max().orElseThrow());
        int natural = scope.defaultWidth() == 0 ? naturalWidth(scope, minimum) : scope.defaultWidth();
        List<Node<A>> rows = new ArrayList<>();
        for (Bar bar : bars) {
            Text number = Text.plain(Long.toString(bar.value));
            int reserved = scope.width(number, FontSize.BODY, false) + 4;
            if (!parts.rearranges() && scope.width() - reserved < minimum) return compact(scope, parts);
            var state = ItemState.builder(bar).row(rows.size()).build();
            rows.add((UiComponent<A>) local -> {
                int width = local.defaultWidth() == 0 ? Math.min(local.width(), natural) : local.defaultWidth();
                int available = width - reserved;
                var nodes = new java.util.EnumMap<BarChartPart, Node<A>>(BarChartPart.class);
                var style = parts.resolve(local, BarChartPart.LABEL, state,
                        Style.builder().width(Math.max(minimum, available)).marginRight(4).build());
                var label = parts.resolvedPart(BarChartPart.LABEL, state, true, style.toBuilder().textColor(null).build(),
                        Node.<A>text(local.singleLine(DataLabels.name(local, bar.label))).color(style.textColor()).overflow(Node.Overflow.ELLIPSIS));
                var value = parts.part(BarChartPart.VALUE, state, true, Style.builder().build(), Node.text(number));
                nodes.put(BarChartPart.LABEL, label);
                nodes.put(BarChartPart.VALUE, value);
                var track = parts.graphic(local, BarChartPart.TRACK, state, Style.builder().width(width).height(6)
                        .radius(2).fill(local.theme().border()).marginTop(2).build());
                int pixels = ProgressBar.pixels((double) bar.value / max, track.width());
                var layers = new ArrayList<Node.At<A>>();
                var base = parts.resolvedPart(BarChartPart.TRACK, state, true, track, Node.space(0, 0));
                nodes.put(BarChartPart.TRACK, base);
                layers.add(Node.at(0, 0, base));
                var barStyle = parts.graphic(local, BarChartPart.BAR, state, Style.builder().width(pixels).height(track.height())
                        .radius(Math.min(2, pixels / 2)).fill(local.theme().accent()).build());
                if (pixels > 0) {
                    if (barStyle.width() == pixels) barStyle = barStyle.toBuilder()
                            .width(Math.max(0, pixels - barStyle.marginLeft() - barStyle.marginRight())).build();
                    var fill = parts.resolvedPart(BarChartPart.BAR, state, true, barStyle, Node.space(0, 0));
                    nodes.put(BarChartPart.BAR, fill);
                    layers.add(Node.at(track.marginLeft(), track.marginTop(), fill));
                }
                return parts.arrange(local, state, true, nodes, () -> Node.column(0, Node.row(0, label, value),
                        Node.stack(track.width() + track.marginLeft() + track.marginRight(),
                                track.height() + track.marginTop() + track.marginBottom(), layers)));
            });
        }
        return parts.arrangeItems(scope, true, rows, () -> Node.column(4, rows));
    }

    private Node<A> compact(BuildScope scope, PartComponent<A, BarChartPart, ItemState<Bar>> parts) {
        if (!parts.customized(scope, BarChartPart.class)) return buildPlain(scope);
        var rows = new ArrayList<Node<A>>();
        for (Bar bar : bars) {
            var state = ItemState.builder(bar).row(rows.size()).build();
            var label = DataLabels.compactPart(parts, BarChartPart.LABEL, state, true, Style.builder().build(),
                    Node.text(DataLabels.name(scope, bar.label)));
            var value = DataLabels.compactPart(parts, BarChartPart.VALUE, state, true, Style.builder().build(),
                    Node.text(Text.plain(Long.toString(bar.value))));
            rows.add(Node.column(0, label, value));
        }
        return Node.column(1, rows);
    }

    /** @since 7.15.0 */
    @Override @ApiStatus.Experimental
    protected Node<A> defaultPlain(BuildScope scope) {
        if (bars.isEmpty()) return Node.text(DataLabels.EMPTY);
        return Node.column(1, bars.stream().map(bar ->
                Node.<A>text(Text.literal(Component.empty().append(DataLabels.resolve(scope, DataLabels.name(scope, bar.label)))
                        .append(Component.text(": " + bar.value))))).toList());
    }
}
