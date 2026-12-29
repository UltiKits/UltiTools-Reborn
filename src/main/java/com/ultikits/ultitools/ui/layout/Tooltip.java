package com.ultikits.ultitools.ui.layout;

import com.ultikits.ultitools.text.Text;
import java.util.Objects;
import org.jetbrains.annotations.ApiStatus;

/**
 * A hover hint for otherwise passive content. For a clickable card use its own hint.
 * <pre>{@code
 * Node<String> help = new Tooltip<>(Text.plain("Help"), Text.plain("Pick one"),
 *         Node.text(Text.plain("?")));
 * }</pre>
 * @since 7.15.0
 */
@ApiStatus.Experimental
public record Tooltip<A>(Text name, Text hint, Node<A> child) implements UiComponent<A> {
    /** @since 7.15.0 */
    @ApiStatus.Experimental
    public Tooltip {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(hint, "hint");
        Objects.requireNonNull(child, "child");
    }

    /** @since 7.15.0 */
    @Override
    @ApiStatus.Experimental
    public Node<A> build(BuildScope scope) {
        return new Node.Target<>(name, null, hint, null, child);
    }
}
