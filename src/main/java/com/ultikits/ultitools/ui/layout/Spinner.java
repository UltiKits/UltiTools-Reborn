package com.ultikits.ultitools.ui.layout;

import com.ultikits.ultitools.text.Text;
import java.util.Objects;
import org.jetbrains.annotations.ApiStatus;

/** A non-interactive 8 by 8 pixel loading spinner. Supply a localized label for the plain view.
 * Snaps vertically to a text line (up to 4 px away).
 * The client keeps its current frame across page changes and reopens. Replace when ready.
 * <pre>{@code Node<String> pending = new Spinner<>(Text.plain("Loading orders"));}</pre>
 * @since 7.15.0 */
@ApiStatus.Experimental
public record Spinner<A>(Text label) implements DataComponent<A, Spinner.Piece, Text> {
    /** @since 7.15.0 */
    @ApiStatus.Experimental
    public Spinner {
        Objects.requireNonNull(label, "label");
    }

    /** textColor tints the animation. Example: {@code Spinner.Piece.INDICATOR}.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public enum Piece implements Part<ItemState<Text>> { INDICATOR }

    /** @since 7.15.0 */
    @Override @ApiStatus.Experimental
    public PartComponent<A, Piece, ItemState<Text>> parts() {
        return PartComponent.<A, Piece, ItemState<Text>>builder("Spinner").plain(this::buildPlain)
                .packed((scope, parts) -> {
                    var state = ItemState.builder(label).build();
                    var style = parts.resolve(scope, Piece.INDICATOR, state, Style.builder()
                            .width(8).height(8).textColor(scope.theme().accent()).build());
                    UiComponent<A> animation = local -> Shape.spinner()
                            .color(Objects.requireNonNullElse(style.textColor(), scope.theme().accent())).build();
                    var node = parts.resolvedPart(Piece.INDICATOR, state, true, style, animation);
                    return parts.arrange(scope, state, true, java.util.Map.of(Piece.INDICATOR, node), () -> node);
                }).build();
    }

    @Override
    public Node<A> buildPlain(BuildScope scope) {
        return Node.text(label);
    }
}
