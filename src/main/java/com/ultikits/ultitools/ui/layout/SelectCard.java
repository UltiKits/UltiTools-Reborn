package com.ultikits.ultitools.ui.layout;

import com.ultikits.ultitools.text.Text;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

/**
 * A full-width choice with an optional second line. A null action disables the card.
 * Side nodes take their natural width before the center receives the remaining space.
 * Nested targets take priority within their bounds. A hover-only target blocks card clicks there.
 * Long lines use ellipses while the target retains its full name.
 * <pre>{@code
 * var day = SelectCard.of(Text.plain("Day"), "day").selected(true).detail(Text.plain("Bright"));
 * var night = SelectCard.of(Text.plain("Night"), "night");
 * Node<String> themes = SelectCard.list(List.of(day, night));
 * var avatar = com.ultikits.ultitools.ui.UiIcon.head(java.util.UUID.randomUUID());
 * var friend = SelectCard.of(Text.plain("Alex"), "profile").detail(Text.plain("Building"))
 *         .leading(new Node.Icon<>(avatar, 16)).trailing(Node.text(Text.plain("Online")));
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
    private final Node<A> leading;
    private final Node<A> trailing;

    private SelectCard(Text name, A action, boolean selected, Text detail, Text hint, String key,
                       Node<A> leading, Node<A> trailing) {
        this.name = Objects.requireNonNull(name, "name");
        this.action = action;
        this.selected = selected;
        this.detail = detail;
        this.hint = hint;
        this.key = key;
        this.leading = leading;
        this.trailing = trailing;
    }

    /** Creates an unselected card with a readable name and a click action, or null to disable it.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public static <A> SelectCard<A> of(Text name, @Nullable A action) {
        return new SelectCard<>(name, action, false, null, null, null, null, null);
    }

    /** Copies the card with its selection marker shown or hidden.
     * @since 7.15.0 */
    @ApiStatus.Experimental public SelectCard<A> selected(boolean value) {
        return new SelectCard<>(name, action, value, detail, hint, key, leading, trailing);
    }

    /** Copies the card with an optional second line.
     * @since 7.15.0 */
    @ApiStatus.Experimental public SelectCard<A> detail(@Nullable Text value) {
        return new SelectCard<>(name, action, selected, value, hint, key, leading, trailing);
    }

    /** Copies the card with hover text, even when disabled.
     * @since 7.15.0 */
    @ApiStatus.Experimental public SelectCard<A> hint(@Nullable Text value) {
        return new SelectCard<>(name, action, selected, detail, value, key, leading, trailing);
    }

    /** Copies the card with a stable identifier. Use a unique key per page for unambiguous lookup.
     * @since 7.15.0 */
    @ApiStatus.Experimental public SelectCard<A> key(@Nullable String value) {
        return new SelectCard<>(name, action, selected, detail, hint, value, leading, trailing);
    }

    /** Copies the card with content to the left of the text, or null to clear it.
     * @since 7.15.0 */
    @ApiStatus.Experimental public SelectCard<A> leading(@Nullable Node<A> value) {
        return new SelectCard<>(name, action, selected, detail, hint, key, value, trailing);
    }

    /** Copies the card with content to the right of the text, or null to clear it.
     * @since 7.15.0 */
    @ApiStatus.Experimental public SelectCard<A> trailing(@Nullable Node<A> value) {
        return new SelectCard<>(name, action, selected, detail, hint, key, leading, value);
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
            throw new IllegalArgumentException("SelectCard needs width 9 or more including padding");
        }
        int ink = action == null ? theme.muted() : selected ? theme.accent() : theme.text();
        Node<A> content = new Node.Label<>(name, FontSize.BODY, ink, selected, Node.Overflow.ELLIPSIS);
        if (detail != null) {
            content = Node.column(2, content, new Node.Label<>(detail, FontSize.SMALL,
                    theme.muted(), false, Node.Overflow.ELLIPSIS));
        }
        if (leading != null || trailing != null) {
            content = withSides(content, scope);
        }
        Style style = Style.builder().width(scope.width()).padding(4).radius(3).fill(theme.surface())
                .border(selected ? theme.accent() : theme.border()).build();
        return target(Node.box(style, content));
    }

    private Node<A> withSides(Node<A> text, BuildScope scope) {
        var row = new ArrayList<Node<A>>(3);
        if (leading != null) { row.add(leading); }
        UiComponent<A> center = remaining -> {
            Text marker = Text.plain("\u2026");
            int minimum = remaining.width(marker, FontSize.BODY, selected);
            if (detail != null) {
                minimum = Math.max(minimum, remaining.width(marker, FontSize.SMALL, false));
            }
            if (remaining.width() < minimum) {
                long need = (long) scope.width() - remaining.width() + minimum;
                throw new IllegalArgumentException("SelectCard needs width " + need + ", available " + scope.width());
            }
            return text;
        };
        row.add(Node.fill(center));
        if (trailing != null) { row.add(trailing); }
        return Node.row(4, row);
    }

    /** Keeps side actions and status text outside the card action in plain dialogs.
     * @since 7.15.0 */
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
        Node<A> card = target(content);
        if (leading == null && trailing == null) { return card; }
        var parts = new ArrayList<Node<A>>(3);
        if (leading != null && !(leading instanceof Node.Icon<?>)) { parts.add(leading); }
        parts.add(card);
        if (trailing != null) { parts.add(trailing); }
        return parts.size() == 1 ? card : Node.column(0, parts);
    }

    private Node<A> target(Node<A> content) {
        return action == null && hint == null ? content : new Node.Target<>(name, action, hint, key, content);
    }
}
