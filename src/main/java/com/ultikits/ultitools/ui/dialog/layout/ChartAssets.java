package com.ultikits.ultitools.ui.dialog.layout;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;

/** Row order matches chart_atlas.py. */
final class ChartAssets {
    private ChartAssets() {}

    static void register(LayoutSprites sprites) {
        sprites.registerAtlas("chart/dot.png", 8, 4, List.of("chart/dot"));
        registerLines(sprites);
        for (String kind : List.of("pie", "ring")) {
            String prefix = "chart/" + kind + "/";
            var ids = IntStream.range(0, 360).mapToObj(i -> prefix + i).toList();
            // Bounds of the three 30-degree bands in the upper-right quadrant.
            var bands = kind.equals("pie")
                    ? List.of(new Band(32,0,48,32), new Band(32,4,60,32), new Band(32,16,64,32))
                    : List.of(new Band(32,0,48,16), new Band(41,4,60,23), new Band(48,16,64,32));
            for (int i = 0; i < 6; i++) {
                Band band = bands.get(i/2);
                boolean lower = i%2 != 0;
                int start = i/2*30;
                var tiles = IntStream.range(0,60).mapToObj(j -> {
                    int angle = start + j%30;
                    if (lower) angle = 179-angle;
                    return ids.get(j < 30 ? angle : 359-angle);
                }).toList();
                sprites.registerCroppedAtlas("chart/" + kind + i + ".png", 64, tiles,
                        band.right-band.x, band.bottom-band.y, lower ? 64-band.bottom : band.y,
                        j -> j < 30 ? band.x : 64-band.right);
            }
            int n = 8;
            for (int i = 0; i+n <= 360; i += n) {
                sprites.registerRun(prefix + i + "/" + n, ids.subList(i, i+n));
            }
        }
    }

    private record Band(int x, int y, int right, int bottom) {}

    private record Segment(String id, int axis, int delta) {}

    private static void registerLines(LayoutSprites sprites) {
        for (int n = 1; n <= 16; n *= 2) {
            var ids = new ArrayList<String>();
            var horizontal = new ArrayList<String>();
            var vertical = new ArrayList<String>();
            for (Segment segment : lineSegments(n)) {
                if (n != 16 || Math.abs(segment.delta) > 16) ids.add(segment.id);
                else if (segment.axis == 0) horizontal.add(segment.id);
                else vertical.add(segment.id);
            }
            if (n == 16) {
                sprites.registerCroppedAtlas("chart/line16h.png", 19, horizontal, 19, 11, 0, i -> 0);
                sprites.registerCroppedAtlas("chart/line16v.png", 19, vertical, 11, 19, 0, i -> 0);
            }
            while (ids.size() % 16 != 0) ids.add("");
            sprites.registerAtlas("chart/line" + n + ".png", 2*n + 6, n + 3, ids);
        }
    }

    private static List<Segment> lineSegments(int n) {
        var segments = new ArrayList<Segment>();
        for (int axis = 0; axis <= 1; axis++) {
            for (int phase = 0; phase <= 1; phase++) {
                for (int d = axis == 0 ? -2*n : 0; d <= 2*n; d++) {
                    String prefix = "chart/line/" + axis + "/" + n + "/" + phase + "/" + d + "/";
                    if (axis == 1) segments.add(new Segment(prefix + "-1", axis, d));
                    segments.add(new Segment(prefix + "1", axis, d));
                }
            }
        }
        // Indices printed by chart_atlas.py, removed in reverse to preserve row order.
        int[] unused = switch (n) {
            case 1 -> new int[]{3, 5, 6, 7, 9, 12, 13, 16, 17, 20, 21};
            case 2 -> new int[]{9, 13, 17, 28, 29, 36, 37};
            case 4 -> new int[]{17, 25, 33, 34, 35};
            case 8 -> new int[]{33, 49, 65, 66, 67, 68, 69, 98, 99, 100, 101, 102, 103, 132, 133};
            case 16 -> new int[]{130, 131, 132, 133, 134, 135, 194, 195, 196, 197, 198, 199, 200, 201};
            default -> throw new IllegalStateException("Unknown line length " + n);
        };
        for (int i = unused.length - 1; i >= 0; i--) segments.remove(unused[i]);
        return segments;
    }
}
