package com.ultikits.ultitools.ui.layout;

import com.ultikits.ultitools.text.Text;
import java.util.List;
import java.util.Objects;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

/**
 * A full-width choice with an optional second line. A null action disables the card.
 * Long lines use ellipses while the target retains its full name.
 * <pre>{@code
 * var day = new SelectCard<>(Text.plain("Day"), "day", true, Text.plain("Bright"), null, "day");
 * var night = new SelectCard<>(Text.plain("Night"), "night", false, null, null, "night");
 * Node<String> themes = SelectCard.list(List.of(day, night));
 * }</pre>
 * @since 7.15.0
 */
@ApiStatus.Experimental
public record SelectCard<A>(Text name, @Nullable A action, boolean selected, @Nullable Text detail,
                            @Nullable Text hint, @Nullable String key) implements UiComponent<A> {
    /** @since 7.15.0 */
    @ApiStatus.Experimental
    public SelectCard {
        Objects.requireNonNull(name, "name");
    }

    /** Stacks cards in display order.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public static <A> Node<A> list(List<SelectCard<A>> cards) {
        return Node.column(2, cards);
    }

    /** @since 7.15.0 */
    @Override
    @ApiStatus.Experimental
    public Node<A> build(BuildScope scope) {
        Theme theme = scope.theme();
        if (scope.width() <= 8) {
            throw new IllegalArgumentException("SelectCard needs room for text beyond its 8 pixels of padding");
        }
        int ink = action == null ? theme.muted() : selected ? theme.accent() : theme.text();
        Node<A> content = new Node.Label<>(name, FontSize.BODY, ink, selected, Node.Overflow.ELLIPSIS);
        if (detail != null) {
            content = Node.column(2, content, new Node.Label<>(detail, FontSize.SMALL,
                    theme.muted(), false, Node.Overflow.ELLIPSIS));
        }
        Style style = Style.builder().width(scope.width()).padding(4).radius(3).fill(theme.surface())
                .border(selected ? theme.accent() : theme.border()).build();
        return target(Node.box(style, content));
    }

    /** @since 7.15.0 */
    @Override
    @ApiStatus.Experimental
    public Node<A> buildPlain(BuildScope scope) {
        Node<A> content = Node.text(name);
        if (selected) {
            content = Node.row(2, Node.text(Text.plain("[x]")), content);
        }
        if (detail != null) {
            content = Node.column(1, content, Node.text(detail));
        }
        return target(content);
    }

    private Node<A> target(Node<A> content) {
        return action == null ? content : new Node.Target<>(name, action, hint, key, content);
    }
}
