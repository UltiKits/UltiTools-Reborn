package com.ultikits.ultitools.ui.layout;

import com.ultikits.ultitools.ui.Layout;
import com.ultikits.ultitools.ui.layout.DrawCommand.Point;
import java.util.ArrayList;
import java.util.List;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

/**
 * Immutable decoration for a layout. Dimensions are in pixels and colors are 0xRRGGBB.
 * Thin arcs and small openings may disappear when rounded to whole pixels.
 * Use fewer slices for large pies. Pages above 160 KiB trigger a warning and
 * pages above 256 KiB fall back to a plain dialog.
 * Supply meaningful text in the enclosing component's plain view.
 * <pre>{@code
 * Shape<String> progress = Shape.ring().start(270).sweep(120).fill(0x457ADE).build();
 * Node<String> badge = Shape.rectangle().width(20).height(10).radius(3).fill(0x008877).build();
 * Node<String> outline = Shape.circle().size(20).fill(null).border(0x457ADE).borderWidth(2).build();
 * Node<String> trend = Shape.polyline().width(24).height(12).point(0, 8).point(23, 2).build();
 * }</pre>
 * @since 7.15.0
 */
@ApiStatus.Experimental
public final class Shape<A> implements UiComponent<A> {
    private enum Kind { RECTANGLE, CIRCLE, RING, SECTOR, POLYLINE, CHECK, ARROW, SPINNER, SHIMMER }

    private final Node<A> node;
    private final int color;

    final DrawCommand.Curve curve;

    private Shape(Node<A> node, int color, DrawCommand.Curve curve) {
        this.curve = curve;
        this.node = node;
        this.color = color;
    }

    /** Returns the drawing in the local coordinate system.
     * @since 7.15.0 */
    @Override @ApiStatus.Experimental public Node<A> build(BuildScope scope) { return node; }

    /** The RGB fill or stroke ink. An outline uses its border color, or black if neither is set.
     * @since 7.15.0 */
    @ApiStatus.Experimental public int color() { return color; }

    /** A rectangle with optional rounded corners. Defaults to 8 by 8.
     * @since 7.15.0 */
    @ApiStatus.Experimental public static Builder rectangle() { return new Builder(Kind.RECTANGLE, 8); }

    /** A disk of diameter 1 to 162. Defaults to 64 by 64.
     * @since 7.15.0 */
    @ApiStatus.Experimental public static Builder circle() { return new Builder(Kind.CIRCLE, 64); }

    /** A full or partial ring of diameter 1 to 162 with a configurable opening. Defaults to 64 by 64.
     * @since 7.15.0 */
    @ApiStatus.Experimental public static Builder ring() { return new Builder(Kind.RING, 64); }

    /** A sector of diameter 1 to 162. Angles run clockwise from the top. Defaults to 64 by 64.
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

    /** A square loading indicator, 8 to 162 pixels.
     * Defaults to 8 by 8. Without the overlay, centered 8 by 8 tiles snap to a text row.
     * A scaled animation that would cover foreground on an earlier row also uses this fallback.
     * @since 7.15.0 */
    @ApiStatus.Experimental public static Builder spinner() { return new Builder(Kind.SPINNER, 8); }

    /** An animated strip, 8 to 288 wide and 8 to 162 high.
     * Defaults to 8 by 8. Without the overlay, centered 8 by 8 tiles snap to a text row.
     * A scaled animation that would cover foreground on an earlier row also uses this fallback.
     * @since 7.15.0 */
    @ApiStatus.Experimental public static Builder shimmer() { return new Builder(Kind.SHIMMER, 8); }

    /** Configure a shape before taking an immutable snapshot.
     * <pre>{@code Shape.Builder tile = Shape.rectangle().size(8).fill(0x123456);}</pre>
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public static final class Builder {
        private final Kind kind;
        private final List<Point> points = new ArrayList<>();
        private int width;
        private int height;
        private int radius;
        private int color;
        private int start;
        private int angle;
        private int sweep = 360;
        private int lineWidth = 1;
        private Integer innerDiameter;
        private boolean square;
        private final Style.Builder paint = Style.builder().fill(0);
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

        private Builder(Kind kind, int size) {
            this.kind = kind;
            width = height = size;
        }

        /** Stroke color for a polyline, check or arrow. Defaults to black.
         * @since 7.15.0 */
        @ApiStatus.Experimental public Builder color(int value) {
            if (!isStroke()) throw new IllegalArgumentException(kind + " uses fill(rgb) instead of color(rgb)");
            LayoutChecks.rgb(value, "color");
            return ink(value);
        }

        private boolean isStroke() {
            return kind == Kind.POLYLINE || kind == Kind.CHECK || kind == Kind.ARROW;
        }

        /** Fill for rectangles, circular shapes and animated tiles. Use {@code fill(null).border(rgb)} for an outline.
         * @since 7.15.0 */
        @ApiStatus.Experimental public Builder fill(@Nullable Integer value) {
            if (isStroke()) throw new IllegalArgumentException(kind + " uses color(rgb) instead of fill(rgb)");
            return ink(value);
        }

        private Builder ink(@Nullable Integer value) {
            paint.fill(value);
            color = value == null ? 0 : value;
            return this;
        }

        /** Inward border for rectangles and circular shapes, as in {@link Style}.
         * @since 7.15.0 */
        @ApiStatus.Experimental public Builder border(@Nullable Integer value) { paint.border(value); return this; }

        /** Nonnegative border thickness, one by default.
         * @since 7.15.0 */
        @ApiStatus.Experimental public Builder borderWidth(int value) { paint.borderWidth(value); return this; }

        /** Ring opening from zero through diameter minus one. Defaults to 38/64 of the diameter, rounded.
         * @since 7.15.0 */
        @ApiStatus.Experimental public Builder innerDiameter(int value) { innerDiameter = value; return this; }

        /** Polyline, check or arrow width from 1 to 162. Strokes are clipped to the canvas.
         * @since 7.15.0 */
        @ApiStatus.Experimental public Builder lineWidth(int value) { lineWidth = value; return this; }

        /** Sets both width and height.
         * @since 7.15.0 */
        @ApiStatus.Experimental public Builder size(int value) { square = true; width = height = value; return this; }

        /** Width between 1 and 288, subject to the shape's limits.
         * @since 7.15.0 */
        @ApiStatus.Experimental public Builder width(int value) { square = false; width = value; return this; }

        /** Height between 1 and 162, subject to the shape's limits.
         * @since 7.15.0 */
        @ApiStatus.Experimental public Builder height(int value) { square = false; height = value; return this; }

        /** Nonnegative rectangle radius, capped at half the shorter side.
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
            var style = paint.build();
            boolean path = isStroke();
            checkPaint(style, path);
            checkDimensions();
            boolean arc = kind == Kind.RING || kind == Kind.SECTOR;
            checkAnglesAndPoints(arc);
            var vertices = path ? vertices() : List.<Point>of();
            int hole = kind == Kind.RING ? Math.min(width-1, Math.round(width * 38f / 64)) : 0;
            if (innerDiameter != null) hole = innerDiameter;
            Node<A> result = switch (kind) {
                case RECTANGLE -> Node.box(style.toBuilder().width(width).height(height)
                        .radius(Math.min(radius, Math.min(width, height) / 2)).build(),
                        Node.space(0, 0));
                case CIRCLE, SECTOR, RING -> circular(style, hole);
                case SPINNER, SHIMMER -> motion();
                case CHECK, ARROW, POLYLINE -> path(vertices);
            };
            return decorate(result, style, hole, vertices, path || arc || kind == Kind.CIRCLE);
        }

        private void checkPaint(Style style, boolean path) {
            range("lineWidth", lineWidth, 1, path ? Layout.contentHeight() : 1);
            if (innerDiameter != null && kind != Kind.RING)
                throw new IllegalArgumentException("innerDiameter is only valid on rings");
            if (path || kind == Kind.SHIMMER || kind == Kind.SPINNER) {
                if (style.fill() == null) throw new IllegalArgumentException(kind + " fill must be 0xRRGGBB");
                if (style.border() != null || style.borderWidth() != 1)
                    throw new IllegalArgumentException(kind + " does not support border or borderWidth");
            }
        }

        private void checkDimensions() {
            if (square) {
                switch (kind) {
                    case CHECK, ARROW -> range("size", width, 4, Layout.contentHeight());
                    case SPINNER, SHIMMER -> range("size", width, 8, Layout.contentHeight());
                    default -> range("size", width, 1, Layout.contentHeight());
                }
            }
            range("width", width, 1, Layout.contentWidth());
            range("height", height, 1, Layout.contentHeight());
            range("radius", radius, 0, kind == Kind.RECTANGLE ? Integer.MAX_VALUE : 0);
        }

        private void checkAnglesAndPoints(boolean arc) {
            range("start", start, 0, arc ? 359 : 0);
            range("sweep", sweep, arc ? 1 : 360, 360);
            range("angle", angle, 0, kind == Kind.ARROW ? 270 : 0);
            if (angle % 90 != 0) throw invalid("angle", angle, "0, 90, 180 or 270");
            if (kind != Kind.POLYLINE && !points.isEmpty()) throw invalid("points", points.size(), "0");
        }

        private <A> Node<A> circular(Style style, int hole) {
            range("width", width, 1, Layout.contentHeight());
            range("height", height, width, width);
            range("innerDiameter", hole, 0, width-1);
            if (style.fill() != null && (style.border() == null || style.borderWidth() == 0)) {
                if (width == 4 && kind == Kind.CIRCLE) return new Node.Sprite<>("chart/dot", 4, 4, color);
                if (width == 64 && (kind != Kind.RING || hole == 38)) return arc();
            }
            var raster = new ShapeRaster(width, height);
            raster.arc(hole, start, sweep, style);
            return raster.finish();
        }

        private <A> Shape<A> decorate(Node<A> result, Style style, int hole, List<Point> vertices, boolean curved) {
            var curve = curved ? new DrawCommand.Curve(
                    new Rect(0,0,width,height),style,hole,start,sweep,lineWidth,vertices) : null;
            return new Shape<>(result, style.fill() == null && style.border() != null ? style.border() : color, curve);
        }

        private <A> Node<A> motion() {
            range("height",height,8,Layout.contentHeight());
            boolean spin = kind == Kind.SPINNER;
            range("width",width,spin ? height : 8,spin ? height : Layout.contentWidth());
            int cells = spin ? 1 : width/8;
            Node<A> old = fallbackMotion(spin, cells);
            if (height==8 && width%8==0) return old;
            var centered = Node.<A>stack(width,height,List.of(
                    Node.at((width-cells*8)/2,(height-8)/2,old)));
            Node<A> scaled = scaledMotion(spin);
            return (UiComponent<A>) scope -> scope.measure() instanceof TextMeasure.Curves ? scaled : centered;
        }

        private <A> Node<A> scaledMotion(boolean spin) {
            var tiles = new ArrayList<Node<A>>();
            for (int x=0; !spin && x<width; x+=8)
                tiles.add(new Node.Sprite<>("motion/scaled/bar"+(height-1)/36,Math.min(8,width-x),height,color));
            return spin ? new Node.Sprite<>("motion/scaled/spinner",width,height,color) : Node.row(0,tiles);
        }

        private <A> Node<A> fallbackMotion(boolean spin, int cells) {
            var fallback = new ArrayList<Node<A>>();
            for (int i=0; i<cells; i++)
                fallback.add(new Node.Sprite<>(spin ? "motion/spinner" : "motion/bar"+i%8,8,8,color));
            return spin ? fallback.getFirst() : Node.row(0,fallback);
        }

        private IllegalArgumentException invalid(String name, int value, String allowed) {
            return new IllegalArgumentException(kind + " " + name + " must be " + allowed + ", got " + value);
        }

        private void range(String name, int value, int min, int max) {
            if (value < min || value > max) throw invalid(name, value, "[" + min + ", " + max + "]");
        }

        private <A> Node<A> arc() {
            var layers = new ArrayList<Node.At<A>>();
            String prefix = kind == Kind.RING ? "chart/ring/" : "chart/pie/";
            for (int i = 0; i < sweep;) {
                int degree = (start + i) % 360;
                int n = degree % 8 == 0 && sweep - i >= 8 ? 8 : 1;
                String id = prefix + degree + (n == 1 ? "" : "/" + n);
                layers.add(Node.at(0, 0, new Node.Sprite<>(id, 64, 64, color)));
                i += n;
            }
            return Node.stack(64, 64, layers);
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

        private List<Point> vertices() {
            List<Point> vertices = points;
            if (kind != Kind.POLYLINE) {
                range("width", width, 4, Layout.contentHeight());
                range("height", height, width, width);
                int end = width - 1;
                int mid = end / 2;
                vertices = kind == Kind.CHECK
                        ? List.of(new Point(0, mid), new Point(end/3, end), new Point(end, 0))
                        : List.of(rotate(0, mid), rotate(mid, 0), rotate(end, mid), rotate(mid, 0), rotate(mid, end));
            }
            return vertices;
        }

        private <A> Node<A> path(List<Point> vertices) {
            if (vertices.size() < 2) throw invalid("points", vertices.size(), "at least 2");
            var layers = new ArrayList<Node.At<A>>();
            var raster = lineWidth == 1 ? null : new ShapeRaster(width, height);
            Point previous = null;
            for (var p : vertices) {
                range("x", p.x(), 0, width-1);
                range("y", p.y(), 0, height-1);
                if (previous != null) {
                    if (lineWidth > 1) raster.stroke(previous.x(), previous.y(), p.x(), p.y(), lineWidth, color);
                    else if (previous.x() <= p.x()) raster = connect(layers, raster, previous, p);
                    else raster = connect(layers, raster, p, previous);
                }
                previous = p;
            }
            if (raster != null) raster.appendTo(layers);
            return Node.stack(width, height, layers);
        }

        private <A> ShapeRaster connect(List<Node.At<A>> layers, ShapeRaster raster, Point from, Point to) {
            int dx = to.x() - from.x();
            int dy = to.y() - from.y();
            if (dx < SMOOTH.length && SMOOTH[dx] && Math.abs(dy) <= 52) {
                int count = layers.size();
                if (smooth(layers, from.x(), from.y(), dx, dy)) return raster;
                layers.subList(count, layers.size()).clear();
            }
            // Tight bounds and arbitrary slopes use the nearest pixel on each major-axis step.
            int steps = Math.max(dx, Math.abs(dy));
            ShapeRaster result = raster == null ? new ShapeRaster(width, height) : raster;
            for (int i = 0; i <= steps; i++) {
                double fraction = (double) i / Math.max(steps, 1);
                result.point(from.x() + (int) Math.round(dx * fraction),
                        from.y() + (int) Math.round(dy * fraction), color);
            }
            return result;
        }

        private <A> boolean smooth(List<Node.At<A>> layers, int x, int y, int dx, int dy) {
            boolean vertical = Math.abs(dy) > dx;
            int major = vertical ? Math.abs(dy) : dx;
            int minor = vertical ? dx : dy;
            int sign = vertical && dy < 0 ? -1 : 1;
            return smoothSegments(layers, x, y, vertical, major, minor, sign);
        }

        private <A> boolean smoothSegments(List<Node.At<A>> layers, int x, int y, boolean vertical,
                                                   int major, int minor, int sign) {
            for (int offset = 0, last = 0; offset < major;) {
                int n = Math.min(16, Integer.highestOneBit(major-offset));
                int next = (int) Math.rint(2.0 * minor * (offset+n) / major);
                int low = Math.min(last, next);
                int left = x - 1 + (vertical ? Math.floorDiv(low, 2) : offset);
                int top = y - 1 + (vertical ? sign * offset + Math.min(0, sign*n) : Math.floorDiv(low, 2));
                String id = "chart/line/" + (vertical ? 1 : 0) + "/" + n + "/" + (low & 1) + "/" + (next-last) + "/" + sign;
                if (left < 0 || top < 0 || left+n+3 > width || top+n+3 > height) return false;
                layers.add(Node.at(left, top, new Node.Sprite<>(id, n+3, n+3, color)));
                offset += n;
                last = next;
            }
            return true;
        }
    }
}
