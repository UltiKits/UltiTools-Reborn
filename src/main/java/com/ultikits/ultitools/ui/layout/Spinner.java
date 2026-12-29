package com.ultikits.ultitools.ui.layout;

import com.ultikits.ultitools.text.Text;
import java.util.Objects;
import org.jetbrains.annotations.ApiStatus;

/** A non-interactive loading spinner. Defaults to 8 by 8 pixels. Supply a localized label for the plain view.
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

    /** Use square content from 8 through 162 pixels. textColor tints the animation. Example: {@code Spinner.Piece.INDICATOR}.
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
                    UiComponent<A> animation = local -> {
                        int size = style.height() == 0 ? 8 : style.height() - style.paddingTop() - style.paddingBottom();
                        if (size < 8 || size != local.width())
                            throw new IllegalArgumentException("Spinner.INDICATOR requires square content in [8, 162]");
                        return Shape.spinner().size(size)
                                .color(Objects.requireNonNullElse(style.textColor(), scope.theme().accent())).build();
                    };
                    var node = parts.resolvedPart(Piece.INDICATOR, state, true, style, animation);
                    return parts.arrange(scope, state, true, java.util.Map.of(Piece.INDICATOR, node), () -> node);
                }).build();
    }

    @Override
    public Node<A> buildPlain(BuildScope scope) {
        return Node.text(label);
    }
}
