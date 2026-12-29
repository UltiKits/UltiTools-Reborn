package com.ultikits.ultitools.ui.layout;

import com.ultikits.ultitools.ui.Layout;
import java.util.ArrayList;
import java.util.List;
import org.jetbrains.annotations.ApiStatus;

/**
 * Immutable decoration for a layout. Dimensions are in pixels and colors are 0xRRGGBB.
 * Supply meaningful text in the enclosing component's plain view.
 * <pre>{@code
 * Shape<String> progress = Shape.ring().start(270).sweep(120).color(0x457ADE).build();
 * Node<String> badge = Shape.rectangle().width(20).height(10).radius(3).color(0x008877).build();
 * Node<String> trend = Shape.polyline().width(24).height(12).point(0, 8).point(23, 2).build();
 * }</pre>
 * @since 7.15.0
 */
@ApiStatus.Experimental
public final class Shape<A> implements UiComponent<A> {
    private enum Kind { RECTANGLE, CIRCLE, RING, SECTOR, POLYLINE, CHECK, ARROW, SPINNER, SHIMMER }
    private record Point(int x, int y) {}

    private final Node<A> node;
    private final int color;

    private Shape(Node<A> node, int color) {
        this.node = node;
        this.color = color;
    }

    /** Returns the drawing in the local coordinate system.
     * @since 7.15.0 */
    @Override @ApiStatus.Experimental public Node<A> build(BuildScope scope) { return node; }

    /** The RGB ink used by this shape.
     * @since 7.15.0 */
    @ApiStatus.Experimental public int color() { return color; }

    /** A filled rectangle with optional rounded corners. Defaults to 8 by 8.
     * @since 7.15.0 */
    @ApiStatus.Experimental public static Builder rectangle() { return new Builder(Kind.RECTANGLE, 8); }

    /** A disk of diameter 4 or 64. Defaults to 64 by 64.
     * @since 7.15.0 */
    @ApiStatus.Experimental public static Builder circle() { return new Builder(Kind.CIRCLE, 64); }

    /** A full or partial ring of diameter 64 with a 38 pixel opening. Defaults to 64 by 64.
     * @since 7.15.0 */
    @ApiStatus.Experimental public static Builder ring() { return new Builder(Kind.RING, 64); }

    /** A sector of diameter 64. Angles run clockwise from the top. Defaults to 64 by 64.
     * @since 7.15.0 */
    @ApiStatus.Experimental public static Builder sector() { return new Builder(Kind.SECTOR, 64); }

    /** A connected path through at least two points inside the declared canvas. Defaults to 8 by 8.
     * @since 7.15.0 */
    @ApiStatus.Experimental public static Builder polyline() { return new Builder(Kind.POLYLINE, 8); }

    /** A check mark in a square of side 4 to 162. Defaults to 8 by 8.
     * @since 7.15.0 */
    @ApiStatus.Experimental public static Builder check() { return new Builder(Kind.CHECK, 8); }

    /** An upward arrow in a square of side 4 to 162. Defaults to 8 by 8.
     * @since 7.15.0 */
    @ApiStatus.Experimental public static Builder arrow() { return new Builder(Kind.ARROW, 8); }

    /** An animated 8 by 8 loading indicator aligned to the nearest text row. Defaults to 8 by 8.
     * @since 7.15.0 */
    @ApiStatus.Experimental public static Builder spinner() { return new Builder(Kind.SPINNER, 8); }

    /** An animated strip 8 high and a multiple of 8 wide, aligned to the nearest text row. Defaults to 8 by 8.
     * @since 7.15.0 */
    @ApiStatus.Experimental public static Builder shimmer() { return new Builder(Kind.SHIMMER, 8); }

    /** Configure a shape before taking an immutable snapshot.
     * <pre>{@code Shape.Builder tile = Shape.rectangle().size(8).color(0x123456);}</pre>
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public static final class Builder {
        private final Kind kind;
        private final List<Point> points = new ArrayList<>();
        private int width, height, radius, color, start, angle;
        private int sweep = 360;

        private Builder(Kind kind, int size) {
            this.kind = kind;
            width = height = size;
        }

        /** RGB ink, black by default.
         * @since 7.15.0 */
        @ApiStatus.Experimental public Builder color(int value) { color = value; return this; }

        /** Sets both width and height.
         * @since 7.15.0 */
        @ApiStatus.Experimental public Builder size(int value) { width = height = value; return this; }

        /** Width between 1 and 288, subject to the shape's limits.
         * @since 7.15.0 */
        @ApiStatus.Experimental public Builder width(int value) { width = value; return this; }

        /** Height between 1 and 162, subject to the shape's limits.
         * @since 7.15.0 */
        @ApiStatus.Experimental public Builder height(int value) { height = value; return this; }

        /** Rectangle corner radius from zero to half the shorter side.
         * @since 7.15.0 */
        @ApiStatus.Experimental public Builder radius(int value) { radius = value; return this; }

        /** Ring or sector start in degrees clockwise from the top, 0 through 359.
         * @since 7.15.0 */
        @ApiStatus.Experimental public Builder start(int value) { start = value; return this; }

        /** Ring or sector extent in degrees, 1 through 360. Wraps past the top.
         * @since 7.15.0 */
        @ApiStatus.Experimental public Builder sweep(int value) { sweep = value; return this; }

        /** Arrow rotation clockwise in degrees, 0, 90, 180 or 270.
         * @since 7.15.0 */
        @ApiStatus.Experimental public Builder angle(int value) { angle = value; return this; }

        /** Adds a polyline vertex, relative to the top left. Both coordinates start at zero.
         * @since 7.15.0 */
        @ApiStatus.Experimental public Builder point(int x, int y) {
            points.add(new Point(x, y));
            return this;
        }

        /** Creates an immutable decoration. Invalid dimensions or parameters throw IllegalArgumentException.
         * @since 7.15.0 */
        @ApiStatus.Experimental public <A> Shape<A> build() {
            LayoutChecks.rgb(color, "color");
            range("width", width, 1, Layout.CONTENT_WIDTH);
            range("height", height, 1, Layout.CONTENT_HEIGHT);
            range("radius", radius, 0, kind == Kind.RECTANGLE ? Math.min(width, height)/2 : 0);
            boolean arc = kind == Kind.RING || kind == Kind.SECTOR;
            range("start", start, 0, arc ? 359 : 0);
            range("sweep", sweep, arc ? 1 : 360, 360);
            range("angle", angle, 0, kind == Kind.ARROW ? 270 : 0);
            if (angle % 90 != 0) throw invalid("angle", angle, "0, 90, 180 or 270");
            if (kind != Kind.POLYLINE && !points.isEmpty()) throw invalid("points", points.size(), "0");
            Node<A> result = switch (kind) {
                case RECTANGLE -> box(width, height, radius);
                case CIRCLE, SECTOR, RING -> {
                    if (kind == Kind.CIRCLE && width != 4 && width != 64) throw invalid("width", width, "4 or 64");
                    if (kind != Kind.CIRCLE) range("width", width, 64, 64);
                    range("height", height, width, width);
                    yield width == 4 ? new Node.Sprite<>("chart/dot", 4, 4, color) : arc();
                }
                case SPINNER, SHIMMER -> {
                    range("height", height, 8, 8);
                    if (kind == Kind.SPINNER) {
                        range("width", width, 8, 8);
                        yield new Node.Sprite<>("motion/spinner", 8, 8, color);
                    }
                    if (width % 8 != 0) throw invalid("width", width, "multiples of 8 in [8, 288]");
                    var row = new ArrayList<Node<A>>();
                    for (int i = 0; i < width/8; i++) row.add(new Node.Sprite<>("motion/bar" + i%8, 8, 8, color));
                    yield Node.row(0, row);
                }
                case CHECK, ARROW, POLYLINE -> path();
            };
            return new Shape<>(result, color);
        }

        private IllegalArgumentException invalid(String name, int value, String allowed) {
            return new IllegalArgumentException(kind + " " + name + " must be " + allowed + ", got " + value);
        }

        private void range(String name, int value, int min, int max) {
            if (value < min || value > max) throw invalid(name, value, "[" + min + ", " + max + "]");
        }

        private <A> Node<A> box(int w, int h, int r) {
            return Node.box(Style.builder().width(w).height(h).radius(r).fill(color).build(), new Node.Space<>(0, 0));
        }

        private <A> Node<A> arc() {
            var layers = new ArrayList<Node.At<A>>();
            String prefix = kind == Kind.RING ? "chart/ring/" : "chart/pie/";
            for (int i = 0; i < sweep;) {
                int degree = (start + i) % 360;
                int n = degree % 8 == 0 && sweep - i >= 8 ? 8 : 1;
                String id = prefix + degree + (n == 1 ? "" : "/" + n);
                layers.add(new Node.At<>(0, 0, new Node.Sprite<>(id, 64, 64, color)));
                i += n;
            }
            return new Node.Stack<>(64, 64, layers);
        }

        private Point rotate(int x, int y) {
            int end = width - 1;
            return switch (angle) {
                case 90 -> new Point(end-y, x);
                case 180 -> new Point(end-x, end-y);
                case 270 -> new Point(y, end-x);
                default -> new Point(x, y);
            };
        }

        private <A> Node<A> path() {
            List<Point> vertices = points;
            if (kind != Kind.POLYLINE) {
                range("width", width, 4, Layout.CONTENT_HEIGHT);
                range("height", height, width, width);
                int end = width - 1, mid = end / 2;
                vertices = kind == Kind.CHECK
                        ? List.of(new Point(0, mid), new Point(end/3, end), new Point(end, 0))
                        : List.of(rotate(0, mid), rotate(mid, 0), rotate(end, mid), rotate(mid, 0), rotate(mid, end));
            }
            if (vertices.size() < 2) throw invalid("points", vertices.size(), "at least 2");
            var layers = new ArrayList<Node.At<A>>();
            Point previous = null;
            for (var p : vertices) {
                range("x", p.x, 0, width-1);
                range("y", p.y, 0, height-1);
                if (previous != null) {
                    if (previous.x <= p.x) connect(layers, previous, p);
                    else connect(layers, p, previous);
                }
                previous = p;
            }
            return new Node.Stack<>(width, height, layers);
        }

        // The smooth segments in chart_atlas.py cover these spacings and rises up to 52.
        private static final boolean[] SMOOTH = new boolean[149];
        static {
            for (int gaps = 1; gaps <= 29; gaps++) {
                for (int i = 0; i < gaps; i++) {
                    int dx = (int) Math.rint(148.0 * (i+1) / gaps) - (int) Math.rint(148.0 * i / gaps);
                    SMOOTH[dx] = true;
                }
            }
        }

        private <A> void connect(List<Node.At<A>> layers, Point from, Point to) {
            int dx = to.x - from.x, dy = to.y - from.y;
            if (dx < SMOOTH.length && SMOOTH[dx] && Math.abs(dy) <= 52) {
                int count = layers.size();
                if (smooth(layers, from.x, from.y, dx, dy)) return;
                layers.subList(count, layers.size()).clear();
            }
            // Tight bounds and arbitrary slopes use the nearest pixel on each major-axis step.
            int steps = Math.max(dx, Math.abs(dy));
            Node<A> pixel = box(1, 1, 0);
            for (int i = 0; i <= steps; i++) {
                double fraction = (double) i / Math.max(steps, 1);
                layers.add(new Node.At<>(from.x + (int) Math.round(dx * fraction),
                        from.y + (int) Math.round(dy * fraction), pixel));
            }
        }

        private <A> boolean smooth(List<Node.At<A>> layers, int x, int y, int dx, int dy) {
            boolean vertical = Math.abs(dy) > dx;
            int major = vertical ? Math.abs(dy) : dx;
            int minor = vertical ? dx : dy;
            int sign = vertical && dy < 0 ? -1 : 1;
            for (int offset = 0, last = 0; offset < major;) {
                int n = Math.min(16, Integer.highestOneBit(major-offset));
                int next = (int) Math.rint(2.0 * minor * (offset+n) / major);
                int low = Math.min(last, next);
                int left = x - 1 + (vertical ? Math.floorDiv(low, 2) : offset);
                int top = y - 1 + (vertical ? sign * offset + Math.min(0, sign*n) : Math.floorDiv(low, 2));
                String id = "chart/line/" + (vertical ? 1 : 0) + "/" + n + "/" + (low & 1) + "/" + (next-last) + "/" + sign;
                if (left < 0 || top < 0 || left+n+3 > width || top+n+3 > height) return false;
                layers.add(new Node.At<>(left, top, new Node.Sprite<>(id, n+3, n+3, color)));
                offset += n;
                last = next;
            }
            return true;
        }
    }
}
