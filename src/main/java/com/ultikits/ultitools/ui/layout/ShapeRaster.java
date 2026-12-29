package com.ultikits.ultitools.ui.layout;

import java.util.ArrayList;
import java.util.Arrays;

/** Pixel centers are sampled at half-integer positions. Zero denotes untouched space. */
final class ShapeRaster {
    private final int width;
    private final int height;
    private final int[][] pixels;

    ShapeRaster(int width, int height) {
        this.width = width;
        this.height = height;
        pixels = new int[height][width];
    }

    void arc(int hole, int start, int sweep, Style style) {
        double outer = width / 2.0;
        double inner = hole / 2.0;
        int stroke = style.border() == null ? 0 : style.borderWidth();
        for (int y = 0; y < height; y++) for (int x = 0; x < width; x++) {
            double dx = x + 0.5 - outer;
            double dy = y + 0.5 - outer;
            double r = Math.hypot(dx, dy);
            if (r >= outer || r < inner) continue;
            boolean edge = r >= outer - stroke || inner > 0 && r < inner + stroke;
            if (sweep < 360) {
                // Assign the center to the slice containing north, and normalize before comparing.
                double bearing = r == 0 ? 0 : Math.toDegrees(Math.atan2(dx, -dy));
                double angle = (bearing + 720 - start) % 360;
                if (angle >= sweep) continue;
                // Distance to the closest bounding ray, capped at the distance to the origin.
                double delta = Math.min(90, Math.min(angle, sweep - angle));
                edge |= r * Math.sin(Math.toRadians(delta)) < stroke;
            }
            Integer ink = edge ? style.border() : style.fill();
            if (ink != null) pixels[y][x] = ink + 1;
        }
    }

    void point(int x, int y, int color) { pixels[y][x] = color + 1; }

    // Round caps and joins. Shift even widths by half a pixel to center them between samples.
    void stroke(int x0, int y0, int x1, int y1, int thickness, int color) {
        int dx = x1 - x0;
        int dy = y1 - y0;
        int length2 = dx*dx + dy*dy;
        double offset = thickness % 2 == 0 ? 0.5 : 0;
        double radius = thickness / 2.0;
        int pad = (thickness + 1) / 2;
        for (int y = Math.max(0, Math.min(y0,y1)-pad); y <= Math.min(height-1, Math.max(y0,y1)+pad); y++) {
            for (int x = Math.max(0, Math.min(x0,x1)-pad); x <= Math.min(width-1, Math.max(x0,x1)+pad); x++) {
                double u = x - x0 - offset;
                double v = y - y0 - offset;
                double t = length2 == 0 ? 0 : Math.clamp((u*dx + v*dy) / length2, 0, 1);
                if (Math.hypot(u - t*dx, v - t*dy) <= radius) pixels[y][x] = color + 1;
            }
        }
    }

    /** Merge horizontal runs of identical ink across consecutive rows. Consumes the mask. */
    <A> Node<A> finish() {
        var layers = new ArrayList<Node.At<A>>();
        appendTo(layers);
        return new Node.Stack<>(width, height, layers);
    }

    <A> void appendTo(java.util.List<Node.At<A>> layers) {
        for (int y = 0; y < height; y++) for (int x = 0; x < width;) {
            int start = x;
            int ink = pixels[y][x++];
            if (ink == 0) continue;
            while (x < width && pixels[y][x] == ink) x++;
            int bottom = y + 1;
            while (bottom < height && matches(pixels[bottom], start, x, ink)) {
                Arrays.fill(pixels[bottom++], start, x, 0);
            }
            var style = Style.builder().width(x-start).height(bottom-y).fill(ink-1).build();
            layers.add(new Node.At<>(start, y, Node.box(style, new Node.Space<>(0, 0))));
        }
    }

    private static boolean matches(int[] row, int start, int end, int ink) {
        if (start > 0 && row[start-1] == ink || end < row.length && row[end] == ink) return false;
        for (int x = start; x < end; x++) if (row[x] != ink) return false;
        return true;
    }
}
