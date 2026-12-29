package com.ultikits.ultitools.ui.layout;

import com.ultikits.ultitools.text.Text;
import java.util.List;
import java.util.Objects;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

/**
 * A left-click menu. Pass the current value as the dropdown name, or a descriptive
 * name for the compact ellipsis button. A null open action disables the trigger.
 * The page handles the open, dismiss and option actions and supplies the next open state.
 * Only one menu may be open per page, and an open menu excludes native inputs.
 * <pre>{@code
 * var choices = List.of(new SelectCard<>(Text.plain("Day"), "day", true, null, null, null));
 * var dropdown = new PopupMenu<>(PopupMenu.Trigger.DROPDOWN, Text.plain("Day"),
 *         false, "open", Text.plain("Close"), "close", choices, null, "theme");
 * var menu = new PopupMenu<>(PopupMenu.Trigger.MORE, Text.plain("More themes"),
 *         true, "open", Text.plain("Close"), "close", choices, null, "more");
 * }</pre>
 * @since 7.15.0
 */
@ApiStatus.Experimental
public record PopupMenu<A>(Trigger trigger, Text name, boolean open, @Nullable A openAction,
                           Text dismissName, A dismissAction, List<SelectCard<A>> options,
                           @Nullable Text hint, @Nullable String key) implements UiComponent<A> {
    /** @since 7.15.0 */
    @ApiStatus.Experimental
    public enum Trigger { DROPDOWN, MORE }

    /** @since 7.15.0 */
    @ApiStatus.Experimental
    public PopupMenu {
        Objects.requireNonNull(trigger, "trigger");
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(dismissName, "dismissName");
        Objects.requireNonNull(dismissAction, "dismissAction");
        options = List.copyOf(options);
        if (options.isEmpty() || (open && openAction == null)) {
            throw new IllegalArgumentException("PopupMenu requires options and an enabled trigger when open");
        }
    }

    /** @since 7.15.0 */
    @Override
    @ApiStatus.Experimental
    public Node<A> build(BuildScope scope) {
        Theme theme = scope.theme();
        int color = openAction == null ? theme.muted() : open ? theme.accent() : theme.text();
        boolean more = trigger == Trigger.MORE;
        Text marker = triggerMarker();
        int markerWidth = scope.width(marker, FontSize.BODY, false);
        int width = more ? markerWidth + 8 : scope.width();
        if (scope.width() < markerWidth + (more ? 8 : 16)) {
            throw new IllegalArgumentException("PopupMenu trigger is too narrow");
        }
        Node<A> content = new Node.Label<>(marker, FontSize.BODY, color, false, Node.Overflow.ELLIPSIS);
        if (!more) {
            Node<A> value = new Node.Label<>(name, FontSize.BODY, color, false, Node.Overflow.ELLIPSIS);
            content = Node.row(3, Node.fill(value), content);
        }
        Node<A> anchor = Node.box(Style.builder().width(width).padding(4).radius(3)
                .border(open ? theme.accent() : theme.border()).fill(theme.surface()).build(), content);
        if (!open) {
            return closed(anchor);
        }
        UiComponent<A> popup = canvas -> Node.box(Style.builder().width(Math.min(canvas.width(),
                Math.max(width, 112))).padding(2).radius(4).shadow(true).fill(theme.surface())
                .border(theme.border()).build(), SelectCard.list(options));
        return new Node.Overlay<>(anchor, popup, dismissName, dismissAction);
    }

    /** Lists the options inline followed by an explicit dismiss action.
     * @since 7.15.0 */
    @Override
    @ApiStatus.Experimental
    public Node<A> buildPlain(BuildScope scope) {
        return open ? Node.column(2, SelectCard.list(options), Node.button(dismissName, dismissAction))
                : closed(Node.text(name));
    }

    private Text triggerMarker() {
        if (trigger == Trigger.MORE) {
            return Text.plain("\u22ef");
        }
        return Text.plain(open ? "\u25b2" : "\u25bc");
    }

    private Node<A> closed(Node<A> content) {
        return openAction == null ? content : new Node.Target<>(name, openAction, hint, key, content);
    }
}
