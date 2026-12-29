package com.ultikits.ultitools.ui.layout;

import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.Layout;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.BreakIterator;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import net.kyori.adventure.text.Component;
import org.jetbrains.annotations.ApiStatus;

/**
 * Immutable data chart for a layout. Module authors and connected external plugins use the same nodes.
 * <pre>{@code
 * var data = List.of(Chart.Entry.of(Text.plain("Mon"), 12, 0x00877B),
 *                    Chart.Entry.of(Text.plain("Tue"), 31, 0xF2A326));
 * Layout<Void> page = Layout.<Void>builder(Text.plain("Online")).root(Chart.line(data)).build();
 * }</pre>
 * Circular charts round cumulative angles to degrees. Hover regions approximate curves in
 * horizontal bands. Legend hints retain the exact values even for slices that round to zero.
 * @since 7.15.0
 */
@ApiStatus.Experimental
public final class Chart<A> extends DataComponent<A, ChartPart, Chart.Entry, Chart<A>> {
    /** A finite value with a label and a 24-bit RGB marker or slice color.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public static final class Entry {
        private final Text label;
        private final double value;
        private final int color;

        /** @since 7.15.0 */
        @ApiStatus.Experimental
        public static Entry of(Text label, double value, int color) {
            return new Entry(label, value, color);
        }

        private Entry(Text label, double value, int color) {
            Objects.requireNonNull(label, "label");
            if (!Double.isFinite(value)) {
                throw new IllegalArgumentException("Expected finite value for " + label + ", got " + value);
            }
            if ((color >>> 24) != 0) {
                throw new IllegalArgumentException("Expected 24-bit RGB for " + label + ", got 0x" + Integer.toHexString(color));
            }
            this.label = label;
            this.value = value;
            this.color = color;
        }

        /** @since 7.15.0 */
        @ApiStatus.Experimental public Text label() { return label; }

        /** @since 7.15.0 */
        @ApiStatus.Experimental public double value() { return value; }

        /** @since 7.15.0 */
        @ApiStatus.Experimental public int color() { return color; }
        private BigDecimal number() { return BigDecimal.valueOf(value); }
    }

    private enum Kind { LINE, PIE, RING }
    private final Kind kind;
    private final List<Entry> data;
    private final BigDecimal total;

    private final int lineWidth;
    private final Integer innerDiameter;

    private Chart(Chart<A> source, Edits<A, ChartPart, Chart.Entry> edits) {
        super(edits);
        kind = source.kind;
        data = source.data;
        total = source.total;
        lineWidth = source.lineWidth;
        innerDiameter = source.innerDiameter;
    }

    @Override protected Chart<A> copy(Edits<A, ChartPart, Chart.Entry> edits) {
        return new Chart<>(this, edits);
    }

    private Chart(Kind kind, List<Entry> entries) {
        this(kind, entries, 1, null);
    }

    private Chart(Kind kind, List<Entry> entries, int lineWidth, Integer innerDiameter) {
        this.lineWidth = lineWidth;
        this.innerDiameter = innerDiameter;
        this.kind = kind;
        data = List.copyOf(entries);
        int limit = kind == Kind.LINE ? 30 : 16;
        if (data.size() > limit) {
            throw new IllegalArgumentException(kind + " accepts at most " + limit + " entries, got " + data.size());
        }
        for (int i = 0; kind != Kind.LINE && i < data.size(); i++) {
            if (data.get(i).value < 0) {
                throw new IllegalArgumentException("Negative slice at entry " + (i+1) + ": " + data.get(i).value);
            }
        }
        total = data.stream().map(Entry::number).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    /** 0 to 30 equally spaced points. The theme accent connects the markers.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public static <A> Chart<A> line(List<Entry> data) { return new Chart<>(Kind.LINE, data); }

    /** Up to 16 nonnegative slices, clockwise from the top. A zero total displays just the values.
     * Combine smaller slices into an "Other" entry if necessary.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public static <A> Chart<A> pie(List<Entry> data) { return new Chart<>(Kind.PIE, data); }

    /** Like {@link #pie}, with an open center and the same 16-entry limit.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public static <A> Chart<A> ring(List<Entry> data) { return new Chart<>(Kind.RING, data); }

    /** Returns a line chart with the given stroke in pixels, default 1.
     * Example: {@code Chart.line(data).lineWidth(3)}.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public Chart<A> lineWidth(int pixels) {
        if (kind != Kind.LINE || pixels < 1 || pixels > Layout.CONTENT_HEIGHT)
            throw new IllegalArgumentException("Chart.lineWidth requires a line chart and 1.." + Layout.CONTENT_HEIGHT + " pixels");
        return new Chart<A>(kind, data, pixels, null).copy(edits);
    }

    /** Returns a ring with a fixed hole diameter in pixels, smaller than the styled plot.
     * The default scales with the plot. Example: {@code Chart.ring(data).innerDiameter(24)}.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public Chart<A> innerDiameter(int pixels) {
        if (kind != Kind.RING || pixels < 0 || pixels >= Layout.CONTENT_HEIGHT)
            throw new IllegalArgumentException("Chart.innerDiameter requires a ring and 0.." + (Layout.CONTENT_HEIGHT - 1) + " pixels");
        return new Chart<A>(kind, data, 1, pixels).copy(edits);
    }

    private String figures(Entry entry) {
        String text = entry.number().stripTrailingZeros().toPlainString();
        if (kind == Kind.LINE || total.signum() == 0) return text;
        var percent = entry.number().movePointRight(2);
        if (entry.value > 0 && percent.movePointRight(2).compareTo(total) < 0) return text + " (<0.01%)";
        return text + " (" + percent.divide(total, 2, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString() + "%)";
    }

    private Text detail(BuildScope scope, Entry entry) {
        Component label = scope.resolve().apply(scope.singleLine(entry.label));
        return Text.literal(Component.text().append(label).append(Component.text(" " + figures(entry))).build().compact());
    }

    private Node<A> caption(BuildScope scope, Entry entry, int width, boolean legend,
                            PartComponent<A, ChartPart, ItemState<Entry>> parts, int index, Style marker) {
        Text full = detail(scope, entry);
        Text visible = full;
        boolean clipped = scope.width(full, FontSize.SMALL, false) > width;
        if (clipped) {
            String numbers = figures(entry);
            if (scope.width(Text.plain(numbers), FontSize.SMALL, false) <= width) {
                visible = shorten(scope, full, numbers, width);
            }
        }
        var state = state(index);
        var frame = parts.resolve(scope, ChartPart.LEGEND, state, Style.builder().fontSize(FontSize.SMALL).build());
        Node<A> child = parts.part(ChartPart.LABEL, state, true, PartComponent.inherit(Style.builder().bold(false), frame).build(),
                new Node.Label<>(visible, null, null, null, Node.Overflow.ELLIPSIS));
        if (legend) child = Node.row(0, marker(parts, state, marker), Node.fill(child));
        child = parts.resolvedPart(ChartPart.LEGEND, state, true, frame, child);
        // When even the figures overflow, the engine supplies the original styled line on hover.
        if (visible != full || (legend && !clipped)) return hover(full, child);
        return child;
    }

    private Text shorten(BuildScope scope, Text full, String numbers, int width) {
        String text = scope.plain(full);
        var chars = BreakIterator.getCharacterInstance(scope.locale());
        chars.setText(text.substring(0, text.length() - numbers.length() - 1));
        Text best = Text.plain(numbers);
        for (int end = chars.first(); end != BreakIterator.DONE; end = chars.next()) {
            var candidate = Text.literal(Component.text().append(scope.resolve().apply(scope.prefix(full, end)))
                    .append(Component.text("\u2026 " + numbers)).build());
            if (scope.width(candidate, FontSize.SMALL, false) > width) break;
            best = candidate;
        }
        return best;
    }

    private ItemState<Entry> state(int index) {
        return ItemState.builder(data.get(index)).row(index).build();
    }

    private Style tint(BuildScope scope, PartComponent<A, ChartPart, ItemState<Entry>> parts, int i, boolean legend) {
        return parts.graphic(scope, ChartPart.MARKER, state(i), Style.builder().marginRight(legend ? 3 : 0)
                .textColor(data.get(i).color()).build());
    }

    private Node<A> marker(PartComponent<A, ChartPart, ItemState<Entry>> parts, ItemState<Entry> state, Style marker) {
        return parts.resolvedPart(ChartPart.MARKER, state, true, marker,
                dot(Objects.requireNonNullElse(marker.textColor(), state.data().color())));
    }

    private Node<A> compact(BuildScope scope, PartComponent<A, ChartPart, ItemState<Entry>> parts) {
        int columns = data.size() > 16 ? 2 : 1;
        var items = new ArrayList<Node<A>>();
        for (var entry : data) {
            int index = items.size();
            items.add((UiComponent<A>) local -> caption(local, entry, local.width(), false, parts, index, null));
        }
        var list = parts.arrangeItems(scope, true, items, () -> Node.grid(columns, 2, items));
        return parts.arrange(scope, state(0), true, java.util.Map.of(ChartPart.LEGEND, list, ChartPart.LABEL, list), () -> list);
    }

    /** Lists labels, original values and, for nonzero circular charts, percentages.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    @Override protected Node<A> defaultPlain(BuildScope scope) {
        if (data.isEmpty()) return Node.text(Text.plain("—"));
        return Node.column(0, data.stream().map(e -> Node.<A>text(detail(scope, e))).toList());
    }

    /** Uses the textual view when the plot cannot fit horizontally.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    @Override
    protected PartComponent<A, ChartPart, ItemState<Chart.Entry>> defaults() {
        return PartComponent.<A, ChartPart, ItemState<Chart.Entry>>builder("Chart").repeated()
                .plain(this::defaultPlain).packed(this::packed).build();
    }

    private Node<A> packed(BuildScope scope, PartComponent<A, ChartPart, ItemState<Chart.Entry>> parts) {
        if (data.isEmpty()) {
            return emptyPlot(scope, parts);
        }
        boolean line = kind == Kind.LINE;
        if (!line && total.signum() == 0) return compact(scope, parts);
        var defaults = line ? Style.builder().width(170).height(74).textColor(scope.theme().accent())
                : Style.builder().width(64).height(64).fontSize(FontSize.SMALL).marginRight(6);
        var style = parts.graphic(scope, ChartPart.PLOT, state(0), defaults.build());
        if (!parts.customized(scope, ChartPart.class) && scope.width() < (line ? 170 : 96)) return compact(scope, parts);
        if (!line) return circle(scope, parts, style);
        if (scope.width() >= style.width()) {
            parts.unavailable(ChartPart.LEGEND, "the line plot has no legend. Use MARKER or PLOT");
            parts.unavailable(ChartPart.LABEL, "the line plot has no labels. Use MARKER or PLOT");
        }
        return linePlot(scope, parts, style);
    }

    private Node<A> emptyPlot(BuildScope scope, PartComponent<A, ChartPart, ItemState<Entry>> parts) {
        if (!parts.customized(scope, ChartPart.class)) return buildPlain(scope);
        var state = ItemState.builder(new Entry(Text.plain("—"), 0, 0)).build();
        var empty = parts.part(ChartPart.EMPTY, state,
                true, Style.builder().build(), buildPlain(scope));
        return parts.arrange(scope, state, true, java.util.Map.of(ChartPart.EMPTY, empty), () -> empty);
    }

    private Node<A> linePlot(BuildScope scope, PartComponent<A, ChartPart, ItemState<Entry>> parts, Style style) {
        if (!parts.customized(scope, ChartPart.class)) return plot(scope, parts, style);
        UiComponent<A> path = local -> plot(scope, parts, style);
        var plot = parts.resolvedPart(ChartPart.PLOT, state(0), true, style, path);
        return parts.arrange(scope, state(0), true, java.util.Map.of(ChartPart.PLOT, plot),
                () -> scope.width() < style.width() ? compact(scope, parts) : plot);
    }

    private Node<A> hover(Text hint, Node<A> child) {
        return new Node.Target<>(hint, null, hint, null, child);
    }

    private Node<A> dot(int color) { return Shape.circle().size(4).color(color).build(); }

    private Node<A> plot(BuildScope scope, PartComponent<A, ChartPart, ItemState<Entry>> parts, Style style) {
        var layers = new ArrayList<Node.At<A>>();
        var points = new ArrayList<Node.At<A>>();
        var min = data.stream().map(Entry::number).min(BigDecimal::compareTo).orElseThrow();
        var max = data.stream().map(Entry::number).max(BigDecimal::compareTo).orElseThrow();
        int width = style.width() - style.paddingLeft() - style.paddingRight();
        int height = style.height() - style.paddingTop() - style.paddingBottom();
        if (width < 4 || height < 4) throw new IllegalArgumentException("ChartPart.PLOT requires 4x4 content for markers");
        var line = Shape.polyline().width(width).height(height).lineWidth(lineWidth)
                .color(Objects.requireNonNullElse(style.textColor(), scope.theme().accent()));
        for (int i = 0; i < data.size(); i++) {
            Entry entry = data.get(i);
            int x = data.size() == 1 ? 76 : 2 + (int) Math.rint(148.0 * i / (data.size()-1));
            int y = 2 + (min.compareTo(max) == 0 ? 26 : max.subtract(entry.number()).multiply(BigDecimal.valueOf(52))
                    .divide(max.subtract(min), 0, RoundingMode.HALF_EVEN).intValueExact());
            // Scale the original plot coordinates, leaving room for the point markers.
            x = 2 + (int) Math.round((x - 2) * (width - 4.0) / 166);
            y = 2 + (int) Math.round((y - 2) * (height - 4.0) / 70);
            line.point(x, y);
            points.add(new Node.At<>(x-2, y-2, hover(detail(scope, entry), marker(parts, state(i), tint(scope, parts, i, false)))));
        }
        if (points.size() > 1) layers.add(new Node.At<>(0, 0, line.build()));
        layers.addAll(points);
        return new Node.Stack<>(width, height, layers);
    }

    private Node<A> circle(BuildScope scope, PartComponent<A, ChartPart, ItemState<Entry>> parts, Style style) {
        int size = style.width() - style.paddingLeft() - style.paddingRight();
        if (size < 1 || size != style.height() - style.paddingTop() - style.paddingBottom()) throw new IllegalArgumentException("ChartPart.PLOT requires a square for pie and ring charts");
        int hole = innerDiameter == null ? Math.min(size - 1, Math.round(size * 38f / 64)) : innerDiameter;
        if (hole >= size) throw new IllegalArgumentException("ChartPart.PLOT innerDiameter must be smaller than " + size);
        record Arc<A>(int order, Shape<A> shape) {}
        var arcs = new ArrayList<Arc<A>>();
        var legend = new ArrayList<Node<A>>();
        var hints = new Text[360];
        BigDecimal cumulative = BigDecimal.ZERO;
        int start = 0;
        for (Entry entry : data) {
            var marker = tint(scope, parts, legend.size(), true);
            cumulative = cumulative.add(entry.number());
            int end = cumulative.multiply(BigDecimal.valueOf(360)).divide(total, 0, RoundingMode.HALF_EVEN).intValueExact();
            Text hint = detail(scope, entry);
            Arrays.fill(hints, start, end, hint);
            if (start < end) {
                var arc = kind == Kind.PIE ? Shape.sector() : Shape.ring().innerDiameter(hole);
                arcs.add(new Arc<>(entry.color, arc.size(size).start(start).sweep(end-start)
                        .color(Objects.requireNonNullElse(marker.textColor(), entry.color)).build()));
                start = end;
            }
            int index = legend.size();
            legend.add((UiComponent<A>) local -> caption(local, entry, local.width() - 4 - marker.marginRight(),
                    true, parts, index, marker));
        }
        var layers = new ArrayList<Node.At<A>>();
        arcs.sort(Comparator.comparingInt(Arc::order));
        arcs.forEach(s -> layers.add(new Node.At<>(0, 0, s.shape())));
        addArcHints(layers, hints, size, hole);
        return arrangeCircle(scope, parts, style, size, layers, legend);
    }

    private void addArcHints(List<Node.At<A>> layers, Text[] hints, int size, int hole) {
        for (int y = 0; y < size; y += 8) {
            int band = Math.min(8, size - y);
            int left = 0;
            Text current = null;
            for (int x = 0; x <= size; x++) {
                Text next = sample(hints, x - (size - 1) / 2.0, y + (band - size) / 2.0, size, hole);
                if (current != next) {
                    if (current != null) layers.add(new Node.At<>(left, y, hover(current, new Node.Space<>(x-left, band))));
                    current = next;
                    left = x;
                }
            }
        }
    }

    private Node<A> arrangeCircle(BuildScope scope, PartComponent<A, ChartPart, ItemState<Entry>> parts,
                                      Style style, int size, List<Node.At<A>> layers, List<Node<A>> legend) {
        if (!parts.customized(scope, ChartPart.class)) return Node.row(style.marginRight(), new Node.Stack<>(size, size, layers),
                Node.fill(Node.column(2, legend)));
        var plot = parts.resolvedPart(ChartPart.PLOT, state(0), true, style, new Node.Stack<>(size, size, layers));
        UiComponent<A> list = local -> parts.arrangeItems(local, true, legend, () -> Node.column(2, legend));
        return parts.arrange(scope, state(0), true, java.util.Map.of(ChartPart.PLOT, plot, ChartPart.LEGEND, list),
                () -> scope.width() < style.width() + style.marginLeft() + style.marginRight() + 26 ? compact(scope, parts)
                        : Node.row(0, plot, Node.fill(list)));
    }

    private Text sample(Text[] hints, double x, double y, int size, int hole) {
        double radius = Math.hypot(x, y);
        if (radius >= size / 2.0 || (kind == Kind.RING && radius < hole / 2.0)) return null;
        return hints[(int) ((Math.toDegrees(Math.atan2(x, -y)) + 360) % 360)];
    }
}
