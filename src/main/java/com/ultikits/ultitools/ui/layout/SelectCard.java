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
 * var day = SelectCard.of(Text.plain("Day"), "day").selected(true).detail(Text.plain("Bright"));
 * var night = SelectCard.of(Text.plain("Night"), "night");
 * Node<String> themes = SelectCard.list(List.of(day, night));
 * }</pre>
 * @since 7.15.0
 */
@ApiStatus.Experimental
public final class SelectCard<A> implements UiComponent<A> {
    private final Text name;
    private final A action;
    private final boolean selected;
    private final Text detail;
    private final Text hint;
    private final String key;

    private SelectCard(Text name, A action, boolean selected, Text detail, Text hint, String key) {
        this.name = Objects.requireNonNull(name, "name");
        this.action = action;
        this.selected = selected;
        this.detail = detail;
        this.hint = hint;
        this.key = key;
    }

    /** Creates an unselected card with a readable name and a click action, or null to disable it.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public static <A> SelectCard<A> of(Text name, @Nullable A action) {
        return new SelectCard<>(name, action, false, null, null, null);
    }

    /** Copies the card with its selection marker shown or hidden.
     * @since 7.15.0 */
    @ApiStatus.Experimental public SelectCard<A> selected(boolean value) {
        return new SelectCard<>(name, action, value, detail, hint, key);
    }

    /** Copies the card with an optional second line.
     * @since 7.15.0 */
    @ApiStatus.Experimental public SelectCard<A> detail(@Nullable Text value) {
        return new SelectCard<>(name, action, selected, value, hint, key);
    }

    /** Copies the card with hover text, even when disabled.
     * @since 7.15.0 */
    @ApiStatus.Experimental public SelectCard<A> hint(@Nullable Text value) {
        return new SelectCard<>(name, action, selected, detail, value, key);
    }

    /** Copies the card with a stable identifier. Use a unique key per page for unambiguous lookup.
     * @since 7.15.0 */
    @ApiStatus.Experimental public SelectCard<A> key(@Nullable String value) {
        return new SelectCard<>(name, action, selected, detail, hint, value);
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
        return action == null && hint == null ? content : new Node.Target<>(name, action, hint, key, content);
    }
}
