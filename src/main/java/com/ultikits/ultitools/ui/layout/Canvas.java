package com.ultikits.ultitools.ui.layout;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.jetbrains.annotations.ApiStatus;

/** Places nodes from back to front, in pixels from the top left.
 * The client draws rows from top to bottom, so when two indivisible graphics taller than one row
 * overlap, the one added last may appear behind the other if it starts higher.
 * Avoid such overlaps or place the top edge of the foreground graphic at or below that of the background graphic.
 * <pre>{@code
 * var canvas = Canvas.<String>builder(96, 40)
 *     .at(4, 2, Node.text(Text.plain("Info")))
 *     .at(4, 16, Controls.button(Text.plain("Open"), "open")).build();
 * }</pre>
 * @since 7.15.0 */
@ApiStatus.Experimental
public final class Canvas {
    private Canvas() {}

    /** Starts an empty canvas with positive dimensions in pixels.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public static <A> Builder<A> builder(int width, int height) {
        return new Builder<>(width, height);
    }

    /** Collects layers in paint order.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public static final class Builder<A> {
        private final int width;
        private final int height;
        private final List<Node.At<A>> layers = new ArrayList<>();

        private Builder(int width, int height) {
            if (width < 1 || height < 1) {
                throw new IllegalArgumentException("Canvas dimensions must be positive");
            }
            this.width = width;
            this.height = height;
        }

        /** Adds a layer. Layout checks the measured child against the remaining space.
         * @since 7.15.0 */
        @ApiStatus.Experimental
        public Builder<A> at(int x, int y, Node<A> child) {
            if (x < 0 || y < 0 || x >= width || y >= height) {
                throw new IllegalArgumentException("Canvas origin outside bounds");
            }
            layers.add(new Node.At<>(x, y, Objects.requireNonNull(child, "child")));
            return this;
        }

        /** Takes an immutable snapshot.
         * @since 7.15.0 */
        @ApiStatus.Experimental
        public Node<A> build() {
            return new Node.Stack<>(width, height, layers);
        }
    }
}
