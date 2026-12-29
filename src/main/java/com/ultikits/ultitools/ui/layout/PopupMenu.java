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
 * A dropdown takes the available width. Wrap it in {@code Node.fill(menu)} in a row.
 * Test the open state. The entire popup must fit above or below the trigger.
 * Allow 4 pixels of padding in total, 16 per option, 9 extra per detail and 2 per gap.
 * Taller side content increases the option height. Use a separate page for longer lists.
 * <pre>{@code
 * var choices = List.of(SelectCard.of(Text.plain("Day"), "day").selected(true));
 * var menu = PopupMenu.builder(Text.plain("Day"), choices)
 *         .trigger(PopupMenu.Trigger.DROPDOWN).open(false).openAction("open")
 *         .dismiss(Text.plain("Close"), "close").key("theme").build();
 * }</pre>
 * @since 7.15.0
 */
@ApiStatus.Experimental
public final class PopupMenu<A> implements UiComponent<A> {
    private final Trigger trigger;
    private final Text name;
    private final Text dismissName;
    private final boolean open;
    private final A openAction;
    private final A dismissAction;
    private final List<SelectCard<A>> options;
    private final Text hint;
    private final String key;

    /** @since 7.15.0 */
    @ApiStatus.Experimental
    public enum Trigger { DROPDOWN, MORE }

    /** Starts a closed dropdown with a readable trigger name and nonempty choices in display order.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public static <A> Builder<A> builder(Text name, List<SelectCard<A>> options) {
        return new Builder<>(name, options);
    }

    /** Configures one menu state. Call {@code dismiss} before building.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public static final class Builder<A> {
        private final Text name;
        private final List<SelectCard<A>> options;
        private Trigger trigger = Trigger.DROPDOWN;
        private boolean open;
        private A openAction;
        private A dismissAction;
        private Text dismissName;
        private Text hint;
        private String key;

        private Builder(Text name, List<SelectCard<A>> options) {
            this.name = Objects.requireNonNull(name, "name");
            this.options = List.copyOf(options);
        }
        /** Chooses the trigger style. Defaults to a dropdown.
         * @since 7.15.0 */
        @ApiStatus.Experimental public Builder<A> trigger(Trigger value) {
            trigger = Objects.requireNonNull(value, "trigger");
            return this;
        }
        /** Shows the popup when the page state says it is open.
         * @since 7.15.0 */
        @ApiStatus.Experimental public Builder<A> open(boolean value) { open = value; return this; }
        /** Sets the trigger action. Null or omitted disables the closed trigger.
         * @since 7.15.0 */
        @ApiStatus.Experimental public Builder<A> openAction(@Nullable A action) { openAction = action; return this; }
        /** Sets the plain close button label and the action for that button or an outside click.
         * @since 7.15.0 */
        @ApiStatus.Experimental public Builder<A> dismiss(Text label, A action) {
            dismissName = Objects.requireNonNull(label, "label");
            dismissAction = Objects.requireNonNull(action, "action");
            return this;
        }
        /** Sets hover text for the closed trigger, even when disabled.
         * @since 7.15.0 */
        @ApiStatus.Experimental public Builder<A> hint(@Nullable Text value) { hint = value; return this; }
        /** Sets an optional stable trigger identifier. Use a unique key per page for unambiguous lookup.
         * @since 7.15.0 */
        @ApiStatus.Experimental public Builder<A> key(@Nullable String value) { key = value; return this; }
        /** Creates an immutable menu with a required dismiss action.
         * @since 7.15.0 */
        @ApiStatus.Experimental public PopupMenu<A> build() { return new PopupMenu<>(this); }
    }

    private PopupMenu(Builder<A> builder) {
        trigger = builder.trigger;
        name = builder.name;
        open = builder.open;
        openAction = builder.openAction;
        dismissName = builder.dismissName;
        dismissAction = Objects.requireNonNull(builder.dismissAction, "Call dismiss before build");
        options = builder.options;
        hint = builder.hint;
        key = builder.key;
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
        return openAction == null && hint == null ? content : new Node.Target<>(name, openAction, hint, key, content);
    }
}
