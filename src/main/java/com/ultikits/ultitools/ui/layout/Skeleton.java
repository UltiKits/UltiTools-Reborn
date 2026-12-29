package com.ultikits.ultitools.ui.layout;

import com.ultikits.ultitools.text.Text;
import java.util.Objects;
import org.jetbrains.annotations.ApiStatus;

/** A non-interactive shimmering placeholder. Supply a localized label for the plain view.
 * Snaps vertically to a text line (up to 4 px away).
 * The client keeps its current frame across page changes and reopens. Replace when ready.
 * <pre>{@code Node<String> pending = new Skeleton<>(Text.plain("Loading orders"));}</pre>
 * @since 7.15.0 */
@ApiStatus.Experimental
public record Skeleton<A>(Text label, int width) implements DataComponent<A, Skeleton.Piece, Text> {
    /** @since 7.15.0 */
    @ApiStatus.Experimental
    public Skeleton(Text label) { this(label, 64); }

    /** Defaults to 8 px high. Width ranges from 8 through 288.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public Skeleton {
        Objects.requireNonNull(label, "label");
        if (width < 8 || width > 288)
            throw new IllegalArgumentException("Skeleton width must be in [8, 288]");
    }

    /** textColor tints the animation. Example: {@code Skeleton.Piece.SHIMMER}.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public enum Piece implements Part<ItemState<Text>> { SHIMMER }

    /** @since 7.15.0 */
    @Override @ApiStatus.Experimental
    public PartComponent<A, Piece, ItemState<Text>> parts() {
        return PartComponent.<A, Piece, ItemState<Text>>builder("Skeleton").plain(this::buildPlain)
                .packed((scope, parts) -> {
                    var state = ItemState.builder(label).build();
                    var style = parts.resolve(scope, Piece.SHIMMER, state, Style.builder()
                            .width(width).height(8).textColor(scope.theme().muted()).build());
                    UiComponent<A> animation = local -> {
                        int height = style.height() == 0 ? 8 : style.height() - style.paddingTop() - style.paddingBottom();
                        if (height < 8)
                            throw new IllegalArgumentException("Skeleton.SHIMMER content height must be in [8, 162]");
                        if (local.width() < 8 || local.width() > 288)
                            throw new IllegalArgumentException("Skeleton.SHIMMER content width must be in [8, 288]");
                        return Shape.shimmer().width(local.width()).height(height)
                                .color(Objects.requireNonNullElse(style.textColor(), scope.theme().muted())).build();
                    };
                    var node = parts.resolvedPart(Piece.SHIMMER, state, true, style, animation);
                    return parts.arrange(scope, state, true, java.util.Map.of(Piece.SHIMMER, node), () -> node);
                }).build();
    }

    @Override
    public Node<A> buildPlain(BuildScope scope) {
        return Node.text(label);
    }
}
