package com.ultikits.ultitools.ui.layout;

import com.ultikits.ultitools.text.Text;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import org.jetbrains.annotations.ApiStatus;

/**
 * Immutable data chart for a layout. Module authors and connected external plugins use the same nodes.
 * <pre>{@code
 * var data = List.of(new Chart.Entry(Text.plain("Mon"), 12, 0x00877B),
 *                    new Chart.Entry(Text.plain("Tue"), 31, 0xF2A326));
 * Layout<Void> page = Layout.<Void>builder(Text.plain("Online")).root(Chart.line(data)).build();
 * }</pre>
 * Circular charts round cumulative angles to degrees. Hover regions approximate curves in
 * horizontal bands. The legend retains the exact values even for slices that round to zero.
 * @since 7.15.0
 */
@ApiStatus.Experimental
public final class Chart<A> implements UiComponent<A> {
    /** A finite value with a label and a 24-bit RGB marker or slice color.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public record Entry(Text label, double value, int color) {
        /** @since 7.15.0 */
        @ApiStatus.Experimental
        public Entry {
            Objects.requireNonNull(label, "label");
            if (!Double.isFinite(value) || (color >>> 24) != 0) {
                throw new IllegalArgumentException("Chart requires a finite value and RGB color");
            }
        }
        private BigDecimal number() { return BigDecimal.valueOf(value); }
    }

    private enum Kind { LINE, PIE, RING }
    private final Kind kind;
    private final List<Entry> data;
    private final BigDecimal total;

    private Chart(Kind kind, List<Entry> entries) {
        this.kind = kind;
        data = List.copyOf(entries);
        if (kind == Kind.LINE && (data.size() == 1 || data.size() > 30)) {
            throw new IllegalArgumentException("Chart.line expects an empty series or 2 to 30 points");
        }
        if (kind != Kind.LINE && data.stream().anyMatch(e -> e.value < 0)) {
            throw new IllegalArgumentException("Chart slices require nonnegative values");
        }
        total = data.stream().map(Entry::number).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    /** Empty or 2 to 30 equally spaced points. The theme accent connects the markers.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public static <A> Chart<A> line(List<Entry> data) { return new Chart<>(Kind.LINE, data); }

    /** Nonnegative slices, clockwise from the top. A zero total displays just the values.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public static <A> Chart<A> pie(List<Entry> data) { return new Chart<>(Kind.PIE, data); }

    /** Like {@link #pie}, with an open center.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public static <A> Chart<A> ring(List<Entry> data) { return new Chart<>(Kind.RING, data); }

    private Text detail(BuildScope scope, Entry entry) {
        String text = scope.resolve().apply(entry.label) + " " + entry.number().stripTrailingZeros().toPlainString();
        if (kind != Kind.LINE && total.signum() > 0) {
            var pct = entry.number().movePointRight(2).divide(total, 2, RoundingMode.HALF_UP);
            text += " (" + pct.stripTrailingZeros().toPlainString() + "%)";
        }
        return Text.plain(text);
    }

    /** Lists labels, original values and, for nonzero circular charts, percentages.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    @Override public Node<A> buildPlain(BuildScope scope) {
        if (data.isEmpty()) return Node.text(Text.plain("—"));
        return Node.column(0, data.stream().map(e -> Node.<A>text(detail(scope, e))).toList());
    }

    /** Uses the textual view when the plot cannot fit horizontally.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    @Override public Node<A> build(BuildScope scope) {
        if (data.isEmpty() || scope.width() < (kind == Kind.LINE ? 170 : 96)) return buildPlain(scope);
        if (kind == Kind.LINE) return plot(scope);
        return total.signum() == 0 ? buildPlain(scope) : circle(scope);
    }

    private Node<A> hover(Text hint, Node<A> child) {
        return new Node.Target<>(hint, null, hint, null, child);
    }

    private Node<A> dot(Entry entry) { return new Node.Sprite<>("chart/dot", 4, 4, entry.color); }

    private Node<A> plot(BuildScope scope) {
        var layers = new ArrayList<Node.At<A>>();
        var points = new ArrayList<Node.At<A>>();
        var min = data.stream().map(Entry::number).min(BigDecimal::compareTo).orElseThrow();
        var max = data.stream().map(Entry::number).max(BigDecimal::compareTo).orElseThrow();
        int lastX = 0, lastY = 0;
        for (int i = 0; i < data.size(); i++) {
            Entry entry = data.get(i);
            int x = 2 + (int) Math.rint(148.0 * i / (data.size()-1));
            int y = 2 + (min.compareTo(max) == 0 ? 26 : max.subtract(entry.number()).multiply(BigDecimal.valueOf(52))
                    .divide(max.subtract(min), 0, RoundingMode.HALF_EVEN).intValueExact());
            if (i > 0) connect(layers, lastX, lastY, x-lastX, y-lastY, scope.theme().accent());
            points.add(new Node.At<>(x-2, y-2, hover(detail(scope, entry), dot(entry))));
            lastX = x;
            lastY = y;
        }
        layers.addAll(points);
        return new Node.Stack<>(170, 74, layers);
    }

    // Major coordinates are integral. The cell encodes the minor axis in half-pixel steps.
    private void connect(List<Node.At<A>> layers, int x, int y, int dx, int dy, int color) {
        boolean vertical = Math.abs(dy) > dx;
        int major = vertical ? Math.abs(dy) : dx, minor = vertical ? dx : dy;
        int sign = vertical && dy < 0 ? -1 : 1;
        for (int offset = 0, last = 0; offset < major;) {
            int n = Math.min(16, Integer.highestOneBit(major-offset));
            int next = (int) Math.rint(2.0 * minor * (offset+n) / major);
            int low = Math.min(last, next);
            int left = x - 1 + (vertical ? Math.floorDiv(low, 2) : offset);
            int top = y - 1 + (vertical ? sign * offset + Math.min(0, sign*n) : Math.floorDiv(low, 2));
            String id = "chart/line/" + (vertical ? 1 : 0) + "/" + n + "/" + (low & 1) + "/" + (next-last) + "/" + sign;
            layers.add(new Node.At<>(left, top, new Node.Sprite<>(id, n+3, n+3, color)));
            offset += n;
            last = next;
        }
    }

    private Node<A> circle(BuildScope scope) {
        var arcs = new ArrayList<Node.Sprite<A>>();
        var legend = new ArrayList<Node<A>>();
        var hints = new Text[360];
        BigDecimal cumulative = BigDecimal.ZERO;
        int start = 0;
        for (Entry entry : data) {
            cumulative = cumulative.add(entry.number());
            int end = cumulative.multiply(BigDecimal.valueOf(360)).divide(total, 0, RoundingMode.HALF_EVEN).intValueExact();
            Text hint = detail(scope, entry);
            Arrays.fill(hints, start, end, hint);
            while (start < end) {
                int n = start % 8 == 0 && end - start >= 8 ? 8 : 1;
                String id = (kind == Kind.PIE ? "chart/pie/" : "chart/ring/") + start + (n == 1 ? "" : "/" + n);
                arcs.add(new Node.Sprite<>(id, 64, 64, entry.color));
                start += n;
            }
            legend.add(hover(hint, Node.row(3, dot(entry),
                    Node.fill(new Node.Label<>(hint, FontSize.SMALL, null, false, Node.Overflow.ELLIPSIS)))));
        }
        var layers = new ArrayList<Node.At<A>>();
        arcs.sort(Comparator.comparingInt(Node.Sprite::tint));
        arcs.forEach(s -> layers.add(new Node.At<>(0, 0, s)));
        for (int y = 0; y < 64; y += 8) {
            int left = 0;
            Text current = null;
            for (int x = 0; x <= 64; x++) {
                Text next = sample(hints, x-31.5, y-28);
                if (current != next) {
                    if (current != null) layers.add(new Node.At<>(left, y, hover(current, new Node.Space<>(x-left, 8))));
                    current = next;
                    left = x;
                }
            }
        }
        return Node.row(6, new Node.Stack<>(64, 64, layers), Node.fill(Node.column(2, legend)));
    }

    private Text sample(Text[] hints, double x, double y) {
        double radius = Math.hypot(x, y);
        if (radius >= 32 || (kind == Kind.RING && radius < 19)) return null;
        return hints[(int) ((Math.toDegrees(Math.atan2(x, -y)) + 360) % 360)];
    }
}
