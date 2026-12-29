package com.ultikits.ultitools.ui.layout;

import com.ultikits.ultitools.text.Text;
import java.util.Objects;
import org.jetbrains.annotations.ApiStatus;

/** A non-interactive 8 by 8 pixel loading spinner. Supply a localized label for the plain view.
 * Snaps vertically to a text line (up to 4 px away). Opacity is baked into the texture.
 * The client keeps its current frame across page changes and reopens. Replace when ready.
 * <pre>{@code Node<String> pending = new Spinner<>(Text.plain("Loading orders"));}</pre>
 * @since 7.15.0 */
@ApiStatus.Experimental
public record Spinner<A>(Text label) implements UiComponent<A> {
    /** @since 7.15.0 */
    @ApiStatus.Experimental
    public Spinner {
        Objects.requireNonNull(label, "label");
    }

    @Override
    public Node<A> build(BuildScope scope) {
        return new Node.Sprite<>("motion/spinner", 8, 8, scope.theme().accent());
    }

    @Override
    public Node<A> buildPlain(BuildScope scope) {
        return Node.text(label);
    }
}
