package com.ultikits.ultitools.ui.layout;

import com.ultikits.ultitools.text.Text;
import java.util.Objects;
import java.util.stream.IntStream;
import org.jetbrains.annotations.ApiStatus;

/** A non-interactive shimmering placeholder. Supply a localized label for the plain view.
 * Snaps vertically to a text line (up to 4 px away). Opacity is baked into the texture.
 * The client keeps its current frame across page changes and reopens. Replace when ready.
 * <pre>{@code Node<String> pending = new Skeleton<>(Text.plain("Loading orders"));}</pre>
 * @since 7.15.0 */
@ApiStatus.Experimental
public record Skeleton<A>(Text label, int width) implements UiComponent<A> {
    /** @since 7.15.0 */
    @ApiStatus.Experimental
    public Skeleton(Text label) { this(label, 64); }

    /** One 8 px high row. Width must be a multiple of 8 from 8 through 288.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public Skeleton {
        Objects.requireNonNull(label, "label");
        if (width < 8 || width > 288 || width % 8 != 0)
            throw new IllegalArgumentException("Skeleton width must be a multiple of 8 in [8, 288]");
    }

    @Override
    public Node<A> build(BuildScope scope) {
        return Node.row(0, IntStream.range(0, width / 8).<Node<A>>mapToObj(i ->
                new Node.Sprite<>("motion/bar" + i % 8, 8, 8, scope.theme().muted())).toList());
    }

    @Override
    public Node<A> buildPlain(BuildScope scope) {
        return Node.text(label);
    }
}
