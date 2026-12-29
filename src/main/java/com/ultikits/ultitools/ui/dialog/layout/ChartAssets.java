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
            for (int i = 0; i < 360; i += 64) {
                sprites.registerAtlas("chart/" + kind + i + ".png", 128, 64, ids.subList(i, Math.min(360, i+64)));
            }
            int n = 8;
            for (int i = 0; i+n <= 360; i += n) {
                sprites.registerRun(prefix + i + "/" + n, ids.subList(i, i+n));
            }
        }
    }

    private static void registerLines(LayoutSprites sprites) {
        for (int n = 1; n <= 16; n *= 2) {
            var ids = new ArrayList<String>();
            for (int axis = 0; axis <= 1; axis++) {
                for (int phase = 0; phase <= 1; phase++) {
                    for (int d = axis == 0 ? -2*n : 0; d <= 2*n; d++) {
                        String prefix = "chart/line/" + axis + "/" + n + "/" + phase + "/" + d + "/";
                        if (axis == 1) ids.add(prefix + "-1");
                        ids.add(prefix + "1");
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
            for (int i = unused.length - 1; i >= 0; i--) ids.remove(unused[i]);
            while (ids.size() % 16 != 0) ids.add("");
            sprites.registerAtlas("chart/line" + n + ".png", 2*n + 6, n + 3, ids);
        }
    }
}
