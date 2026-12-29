package com.ultikits.ultitools.ui.layout;

import com.ultikits.ultitools.text.Text;
import java.util.Objects;
import org.jetbrains.annotations.ApiStatus;

/** A non-interactive loading spinner. Supply a localized label for the plain view.
 * Replace this node when the content is ready.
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
        return buildPlain(scope);
    }

    @Override
    public Node<A> buildPlain(BuildScope scope) {
        return Node.text(label);
    }
}
