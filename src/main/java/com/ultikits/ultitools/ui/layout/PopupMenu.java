package com.ultikits.ultitools.ui.layout;

import com.ultikits.ultitools.text.Text;
import java.util.List;
import java.util.function.Function;
import java.util.Objects;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

/**
 * A left-click menu. Pass the current value as the dropdown name, or a descriptive
 * name for the compact ellipsis button. A null open action disables the trigger.
 * The page handles the open, dismiss and option actions and supplies the next open state.
 * Each option is an independent card. Its side buttons remain active even without a card action.
 * Only one menu may be open per page, and an open menu excludes native inputs.
 * A dropdown fills its column and fits its label and marker in a row.
 * Wrap it in {@code Node.fill(menu)} to claim the remaining row width.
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
public final class PopupMenu<A> extends DataComponent<A, PopupMenuPart, Text, PopupMenu<A>> {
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

    /** Starts a closed dropdown with a readable trigger name and choices in display order.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public static <A> Builder<A> builder(Text name, List<? extends SelectCard<? extends A>> options) {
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

        private Builder(Text name, List<? extends SelectCard<? extends A>> options) {
            this.name = Objects.requireNonNull(name, "name");
            this.options = SelectCard.snapshot(options);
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
        @ApiStatus.Experimental public Builder<A> key(@Nullable String value) { key = TargetKeys.checkedKey(value); return this; }
        /** Creates an immutable menu with a required dismiss action.
         * @since 7.15.0 */
        @ApiStatus.Experimental public PopupMenu<A> build() { return new PopupMenu<>(this); }
    }

    private PopupMenu(PopupMenu<A> source, Edits<A, PopupMenuPart, Text> edits) {
        super(edits);
        trigger = source.trigger;
        name = source.name;
        dismissName = source.dismissName;
        open = source.open;
        openAction = source.openAction;
        dismissAction = source.dismissAction;
        options = source.options;
        hint = source.hint;
        key = source.key;
    }

    @Override protected PopupMenu<A> copy(Edits<A, PopupMenuPart, Text> edits) {
        return new PopupMenu<>(this, edits);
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
        if (open && openAction == null && !options.isEmpty()) {
            throw new IllegalArgumentException("PopupMenu requires an enabled trigger when open");
        }
    }

    /** @since 7.15.0 */
    @Override
    @ApiStatus.Experimental
    protected PartComponent<A, PopupMenuPart, ItemState<Text>> defaults() {
        return PartComponent.<A, PopupMenuPart, ItemState<Text>>builder("PopupMenu").arrangeable().repeated()
                .plain(this::defaultPlain).packed(this::packed).build();
    }

    private Node<A> packed(BuildScope scope, PartComponent<A, PopupMenuPart, ItemState<Text>> parts) {
        if (options.isEmpty()) return DataLabels.empty(scope, parts, PopupMenuPart.EMPTY, ItemState.builder(name).build());
        Theme theme = scope.theme();
        int color = triggerColor(theme);
        boolean more = trigger == Trigger.MORE;
        Text marker = triggerMarker();
        int width = triggerWidth(scope, parts, marker, more);
        boolean enabled = openAction != null;
        var state = ItemState.builder(name).enabled(enabled).clickable(!open).expanded(open).build();
        var nodes = new java.util.EnumMap<PopupMenuPart, Node<A>>(PopupMenuPart.class);
        var frame = parts.resolve(scope, PopupMenuPart.TRIGGER, state, Style.builder().width(width).padding(4).radius(3)
                .border(open ? theme.accent() : theme.border()).fill(theme.surface()).build());
        if (more) parts.unavailable(PopupMenuPart.LABEL, "MORE has only a MARKER. Use the text trigger for LABEL");
        var symbol = parts.part(PopupMenuPart.MARKER, state, enabled, PartComponent.inherit(Style.builder().textColor(color).fontSize(FontSize.BODY)
                .bold(false).marginLeft(more ? 0 : 3), frame).build(),
                Node.<A>text(marker).overflow(Node.Overflow.ELLIPSIS));
        nodes.put(PopupMenuPart.MARKER, symbol);
        Node<A> content = symbol;
        if (!more) {
            var value = parts.part(PopupMenuPart.LABEL, state, enabled, PartComponent.inherit(Style.builder().textColor(color)
                    .fontSize(FontSize.BODY).bold(false), frame).build(),
                    Node.<A>text(DataLabels.name(scope, name)).overflow(Node.Overflow.ELLIPSIS));
            nodes.put(PopupMenuPart.LABEL, value);
            content = Node.row(0, DataLabels.share(scope, frame.width(), value), symbol);
        }
        var triggerNode = parts.resolvedPart(PopupMenuPart.TRIGGER, state, enabled, frame, content);
        nodes.put(PopupMenuPart.TRIGGER, triggerNode);
        if (!open) return closed(scope, parts.arrange(scope, state, enabled, nodes, () -> triggerNode));
        Function<BuildScope, Style> panel = canvas -> parts.resolve(canvas, PopupMenuPart.PANEL, state,
                Style.builder().width(Math.min(canvas.width(), Math.max(width, 112))).padding(2).radius(4)
                        .shadow(true).fill(theme.surface()).border(theme.border()).build());
        UiComponent<A> list = local -> options(local, parts, panel.apply(local), enabled);
        UiComponent<A> popup = canvas -> {
            var frameStyle = panel.apply(canvas);
            UiComponent<A> contentList = local -> options(local, parts, frameStyle, enabled);
            return parts.resolvedPart(PopupMenuPart.PANEL, state, true, frameStyle, contentList);
        };
        nodes.put(PopupMenuPart.PANEL, popup);
        nodes.put(PopupMenuPart.OPTION, list);
        var anchor = parts.arrange(scope, state, enabled, nodes, () -> triggerNode);
        return Node.overlay(anchor, popup, DataLabels.name(scope, dismissName), dismissAction);
    }

    private int triggerWidth(BuildScope scope, PartComponent<A, PopupMenuPart, ItemState<Text>> parts,
                             Text marker, boolean more) {
        int markerWidth = scope.width(marker, FontSize.BODY, false);
        int width = more ? markerWidth + 8 : scope.defaultWidth();
        if (!parts.rearranges() && scope.width() < markerWidth + (more ? 8 : 16)) {
            throw new IllegalArgumentException("PopupMenu trigger is too narrow");
        }
        return width;
    }

    private Node<A> options(BuildScope scope, PartComponent<A, PopupMenuPart, ItemState<Text>> parts,
                            Style panel, boolean enabled) {
        var items = new java.util.ArrayList<Node<A>>();
        for (var option : options) {
            int i = items.size();
            var item = option.state(i);
            UiComponent<A> row = local -> {
                var optionStyle = parts.resolve(local, PopupMenuPart.OPTION, item,
                        PartComponent.inherit(Style.builder().fill(local.theme().surface()), panel).build());
                UiComponent<A> view = slot -> option.targetContent(slot, option.parts(), i, false, optionStyle);
                return parts.resolvedPart(PopupMenuPart.OPTION, item, true, optionStyle.toBuilder().fill(null).build(), view);
            };
            items.add(option.target(scope, row));
        }
        return parts.arrangeItems(scope, enabled, items, () -> Node.column(2, items));
    }

    private int triggerColor(Theme theme) {
        return openAction == null ? theme.muted() : open ? theme.accent() : theme.text();
    }

    @Override
    @ApiStatus.Experimental
    protected Node<A> defaultPlain(BuildScope scope) {
        if (options.isEmpty()) return Node.text(DataLabels.EMPTY);
        return open ? Node.column(2, Node.column(2, options), Controls.button(dismissName, dismissAction).buildPlain(scope))
                : closed(scope, Node.text(DataLabels.name(scope, name)));
    }

    private Text triggerMarker() {
        if (trigger == Trigger.MORE) {
            return Text.plain("\u22ef");
        }
        return Text.plain(open ? "\u25b2" : "\u25bc");
    }

    private Node<A> closed(BuildScope scope, Node<A> content) {
        return openAction == null && hint == null ? content :
                openAction == null ? Node.hover(DataLabels.name(scope, name), hint, content).key(key) : Node.target(DataLabels.name(scope, name), openAction, content).hint(hint).key(key);
    }
}
