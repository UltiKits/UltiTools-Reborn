package com.ultikits.ultitools.ui.layout;

import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.Layout;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Objects;
import org.jetbrains.annotations.ApiStatus;

/** An image of up to 32 by 32 cells. Equal horizontal runs on consecutive rows share
 * a box. Fully opaque images use the most frequent color as a base. With any transparent
 * cell, only visible runs are drawn. Every opaque two-color image fits the 513-box limit.
 * Supply the encoded information as the plain alternative.
 * <pre>{@code
 * var art = PixelArt.<String>of(new int[][]{{0, PixelArt.TRANSPARENT}, {PixelArt.TRANSPARENT, 0}},
 *     4, Text.plain("Black diagonal"));
 * }</pre>
 * @since 7.15.0 */
@ApiStatus.Experimental
public final class PixelArt<A> implements UiComponent<A> {
    /** Leave this cell unpainted while retaining its space in the image.
     * Convert ARGB pixels explicitly. For binary alpha use
     * {@code (argb >>> 24) == 0 ? TRANSPARENT : argb & 0xffffff}.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public static final int TRANSPARENT = 0x0154524e;

    private static final int LIMIT = 513;
    private final Node<A> image;
    private final Text alternative;

    /** Creates an image with the same dimensions and plain alternative as the constructor.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public static <A> PixelArt<A> of(int[][] rows, int side, Text alternative) {
        return new PixelArt<>(rows, side, alternative);
    }

    /** Rows run top to bottom. Each cell is a 24-bit RGB value or {@link #TRANSPARENT}
     * and occupies a square of the given side length in pixels. Rejects images requiring more than 513 boxes.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public PixelArt(int[][] rows, int side, Text alternative) {
        this.alternative = Objects.requireNonNull(alternative, "alternative");
        if (rows.length < 1 || rows.length > 32 || rows[0].length < 1 || rows[0].length > 32) {
            throw new IllegalArgumentException("PixelArt dimensions must be in 1..32");
        }
        int width = rows[0].length;
        if (side < 1 || side > Layout.contentWidth() / width || side > Layout.contentHeight() / rows.length) {
            throw new IllegalArgumentException("PixelArt cell size does not fit the page");
        }
        int background = background(rows, width);
        List<Tile> tiles = tiles(rows, background);
        if (tiles.size() > LIMIT) {
            throw new IllegalArgumentException("PixelArt requires " + tiles.size() + " boxes, limit " + LIMIT
                    + ". Reduce the grid size or use longer runs of the same color.");
        }
        var canvas = Canvas.<A>builder(width * side, rows.length * side);
        for (Tile tile : tiles) {
            var style = Style.builder().width(tile.run.width * side).height(tile.height * side)
                    .fill(tile.run.color).build();
            canvas.at(tile.run.x * side, tile.y * side, Node.box(style, Node.space(1, 1)));
        }
        image = canvas.build();
    }

    private static int background(int[][] rows, int width) {
        var counts = new HashMap<Integer, Integer>();
        int best = 0;
        int background = 0;
        for (int[] row : rows) {
            if (row.length != width) { throw new IllegalArgumentException("Uneven PixelArt rows"); }
            for (int color : row) {
                if (color != TRANSPARENT && (color & 0xff000000) != 0) {
                    throw new IllegalArgumentException("Expected 24-bit RGB or PixelArt.TRANSPARENT");
                }
                int count = counts.merge(color, 1, Integer::sum);
                if (count > best) {
                    best = count;
                    background = color;
                }
            }
        }
        return counts.containsKey(TRANSPARENT) ? TRANSPARENT : background;
    }

    private record Run(int x, int width, int color) {}
    private record Tile(Run run, int y, int height) {}

    private static List<Tile> tiles(int[][] rows, int background) {
        var result = new ArrayList<Tile>();
        if (background != TRANSPARENT) {
            result.add(new Tile(new Run(0, rows[0].length, background), 0, rows.length));
        }
        var previous = new HashMap<Run, Integer>();
        for (int y = 0; y < rows.length; y++) {
            var current = new HashMap<Run, Integer>();
            int[] row = rows[y];
            for (int x = 0; x < row.length;) {
                int start = x;
                int color = row[x++];
                while (x < row.length && row[x] == color) { x++; }
                if (color == background) { continue; }
                var run = new Run(start, x - start, color);
                int index = previous.getOrDefault(run, result.size());
                current.put(run, index);
                if (index == result.size()) {
                    result.add(new Tile(run, y, 1));
                } else {
                    var tile = result.get(index);
                    result.set(index, new Tile(run, tile.y, tile.height + 1));
                }
            }
            previous = current;
        }
        return result;
    }

    /** @since 7.15.0 */
    @Override
    @ApiStatus.Experimental
    public Node<A> build(BuildScope scope) { return image; }

    /** @since 7.15.0 */
    @Override
    @ApiStatus.Experimental
    public Node<A> buildPlain(BuildScope scope) { return Node.text(DataLabels.name(scope, alternative)); }
}
