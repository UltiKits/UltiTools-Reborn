package com.ultikits.ultitools.ui.layout;

import com.ultikits.ultitools.text.Text;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

/**
 * A choice with an optional second line. It fills a column and fits its content in a row.
 * A null action disables the card.
 * Side actions, including replacements for LEADING and TRAILING, work even when the card is disabled.
 * Side nodes take their natural width before the center receives the remaining space.
 * Nested targets take priority within their bounds. A hover-only target blocks card clicks there.
 * Long lines use ellipses while the target retains its full name.
 * <pre>{@code
 * var day = SelectCard.of(Text.plain("Day"), "day").selected(true).detail(Text.plain("Bright"));
 * var night = SelectCard.of(Text.plain("Night"), "night");
 * Node<String> themes = SelectCard.list(List.of(day, night));
 * var avatar = com.ultikits.ultitools.ui.UiIcon.head(java.util.UUID.randomUUID());
 * var friend = SelectCard.of(Text.plain("Alex"), "profile").detail(Text.plain("Building"))
 *         .leading(Node.icon(avatar, 16)).trailing(Node.text(Text.plain("Online")));
 * }</pre>
 * @since 7.15.0
 */
@ApiStatus.Experimental
public final class SelectCard<A> extends DataComponent<A, SelectCardPart, Text, SelectCard<A>> {
    private final java.util.Set<SelectCardPart> configured;
    private final Text name;
    private final A action;
    private final boolean selected;
    private final Text detail;
    private final Text hint;
    private final String key;
    private final Node<A> leading;
    private final Node<A> trailing;

    // As with Node.column, the immutable children only contribute actions to the result.
    @SuppressWarnings("unchecked")
    static <A> List<SelectCard<A>> snapshot(List<? extends SelectCard<? extends A>> cards) {
        return (List<SelectCard<A>>) (List<?>) List.copyOf(cards);
    }

    private SelectCard(SelectCard<A> source, Edits<A, SelectCardPart, Text> edits) {
        super(edits);
        configured = source.configured;
        name = source.name;
        action = source.action;
        selected = source.selected;
        detail = source.detail;
        hint = source.hint;
        key = source.key;
        leading = source.leading;
        trailing = source.trailing;
    }

    @Override protected SelectCard<A> copy(Edits<A, SelectCardPart, Text> edits) {
        return new SelectCard<>(this, edits);
    }

    private SelectCard(Text name, A action, boolean selected, Text detail, Text hint, String key,
                       Node<A> leading, Node<A> trailing, java.util.Set<SelectCardPart> configured) {
        this.configured = configured;
        this.name = Objects.requireNonNull(name, "name");
        this.action = action;
        this.selected = selected;
        this.detail = detail;
        this.hint = hint;
        this.key = TargetKeys.checkedKey(key);
        this.leading = leading;
        this.trailing = trailing;
    }

    /** Creates an unselected card with a readable name and a click action, or null to disable it.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public static <A> SelectCard<A> of(Text name, @Nullable A action) {
        return new SelectCard<>(name, action, false, null, null, null, null, null, java.util.Set.of());
    }

    /** Copies the card with its selection marker shown or hidden.
     * @since 7.15.0 */
    @ApiStatus.Experimental public SelectCard<A> selected(boolean value) {
        return new SelectCard<A>(name, action, value, detail, hint, key, leading, trailing, configured).copy(edits);
    }

    /** Copies the card with an optional second line.
     * @since 7.15.0 */
    @ApiStatus.Experimental public SelectCard<A> detail(@Nullable Text value) {
        return new SelectCard<A>(name, action, selected, value, hint, key, leading, trailing, configured(SelectCardPart.DETAIL)).copy(edits);
    }

    /** Copies the card with hover text, even when disabled.
     * @since 7.15.0 */
    @ApiStatus.Experimental public SelectCard<A> hint(@Nullable Text value) {
        return new SelectCard<A>(name, action, selected, detail, value, key, leading, trailing, configured).copy(edits);
    }

    /** Copies the card with a stable identifier. Use a unique key per page for unambiguous lookup.
     * @since 7.15.0 */
    @ApiStatus.Experimental public SelectCard<A> key(@Nullable String value) {
        return new SelectCard<A>(name, action, selected, detail, hint, value, leading, trailing, configured).copy(edits);
    }

    /** Copies the card with content to the left of the text, or null to clear it.
     * @since 7.15.0 */
    @ApiStatus.Experimental public SelectCard<A> leading(@Nullable Node<A> value) {
        return new SelectCard<A>(name, action, selected, detail, hint, key, value, trailing, configured(SelectCardPart.LEADING)).copy(edits);
    }

    /** Copies the card with content to the right of the text, or null to clear it.
     * @since 7.15.0 */
    @ApiStatus.Experimental public SelectCard<A> trailing(@Nullable Node<A> value) {
        return new SelectCard<A>(name, action, selected, detail, hint, key, leading, value, configured(SelectCardPart.TRAILING)).copy(edits);
    }

    private java.util.Set<SelectCardPart> configured(SelectCardPart part) {
        var result = java.util.EnumSet.of(part);
        result.addAll(configured);
        return result;
    }

    /** Stacks cards in display order. List styles apply only where optional content exists.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public static <A> PartComponent<A, SelectCardPart, ItemState<Text>> list(List<? extends SelectCard<? extends A>> cards) {
        var items = SelectCard.<A>snapshot(cards);
        return PartComponent.<A, SelectCardPart, ItemState<Text>>builder("SelectCard").arrangeable().repeated()
                .plain(scope -> Node.column(2, items)).packed((scope, parts) -> {
                    var rows = new ArrayList<Node<A>>();
                    for (var item : items) {
                        int index = rows.size();
                        rows.add((UiComponent<A>) local -> item.targetContent(local, item.edits.apply(parts), index, true, Style.builder().build()));
                    }
                    return parts.arrangeItems(scope, true, rows, () -> Node.column(2, rows));
                }).build();
    }

    @Override
    @ApiStatus.Experimental
    protected PartComponent<A, SelectCardPart, ItemState<Text>> defaults() {
        return PartComponent.<A, SelectCardPart, ItemState<Text>>builder("SelectCard").arrangeable()
                .plain(this::defaultPlain).packed(this::packed).build();
    }

    private Node<A> packed(BuildScope scope, PartComponent<A, SelectCardPart, ItemState<Text>> parts) {
        if (!configured.contains(SelectCardPart.DETAIL)) parts.unavailable(SelectCardPart.DETAIL, "call detail(text) first");
        if (!configured.contains(SelectCardPart.LEADING) && !parts.replaces(SelectCardPart.LEADING))
            parts.unavailable(SelectCardPart.LEADING, "supply leading(node) or render(LEADING, ...)");
        if (!configured.contains(SelectCardPart.TRAILING) && !parts.replaces(SelectCardPart.TRAILING))
            parts.unavailable(SelectCardPart.TRAILING, "supply trailing(node) or render(TRAILING, ...)");
        return targetContent(scope, parts, 0, true, Style.builder().build());
    }

    ItemState<Text> state(int row) {
        return ItemState.builder(name).selected(selected).clickable(true).enabled(action != null).row(row).build();
    }

    Node<A> targetContent(BuildScope scope, PartComponent<A, SelectCardPart, ItemState<Text>> parts, int index, boolean wrap, Style parent) {
        var state = state(index);
        Theme theme = scope.theme();
        var style = cardStyle(scope, parts, state, theme, parent, wrap);
        int ink = action == null ? theme.muted() : selected ? theme.accent() : theme.text();
        var nodes = new java.util.EnumMap<SelectCardPart, Node<A>>(SelectCardPart.class);
        var label = parts.part(SelectCardPart.LABEL, state, state.enabled(), PartComponent.inherit(Style.builder().textColor(ink)
                .fontSize(FontSize.BODY).bold(selected), style).build(),
                Node.<A>text(DataLabels.name(scope, name)).overflow(Node.Overflow.ELLIPSIS));
        nodes.put(SelectCardPart.LABEL, label);
        Node<A> text = label;
        if (detail != null) {
            var info = parts.part(SelectCardPart.DETAIL, state, state.enabled(), PartComponent.inherit(Style.builder().marginTop(2)
                    .fontSize(FontSize.SMALL).textColor(theme.muted()).bold(false), style).build(),
                    Node.<A>text(detail).overflow(Node.Overflow.ELLIPSIS));
            nodes.put(SelectCardPart.DETAIL, info);
            text = Node.column(0, label, info);
        }
        addSides(parts, state, nodes);
        if (nodes.containsKey(SelectCardPart.LEADING) || nodes.containsKey(SelectCardPart.TRAILING)) text = withSides(text, scope, nodes, style.width());
        var card = parts.resolvedPart(SelectCardPart.CARD, state, state.enabled(), style.toBuilder().margin(0).build(), text);
        nodes.put(SelectCardPart.CARD, card);
        var body = parts.arrange(scope, state, state.clickable(), nodes,
                inner -> parts.resolvedPart(SelectCardPart.CARD, state, state.clickable(), style.toBuilder().margin(0).build(), inner),
                () -> card);
        var result = wrap ? target(scope, body) : body;
        return Node.box(Style.builder().fontSize(FontSize.BODY).marginBottom(style.marginBottom())
                .marginLeft(style.marginLeft()).marginRight(style.marginRight()).marginTop(style.marginTop()).build(), result);
    }

    private void addSides(PartComponent<A, SelectCardPart, ItemState<Text>> parts, ItemState<Text> state,
                          java.util.Map<SelectCardPart, Node<A>> nodes) {
        if (leading != null || parts.replaces(SelectCardPart.LEADING)) nodes.put(SelectCardPart.LEADING, parts.part(SelectCardPart.LEADING, state, true,
                Style.builder().fontSize(FontSize.BODY).marginRight(4).build(), leading == null ? Node.space(0,0) : leading));
        if (trailing != null || parts.replaces(SelectCardPart.TRAILING)) nodes.put(SelectCardPart.TRAILING, parts.part(SelectCardPart.TRAILING, state, true,
                Style.builder().fontSize(FontSize.BODY).marginLeft(4).build(), trailing == null ? Node.space(0,0) : trailing));
    }

    private static Style optionBackground(Style.Builder card, Style option) {
        if (option.gradientEnd() == null) return card.fill(option.fill()).build();
        return option.horizontalGradient()
                ? card.horizontalGradient(option.fill(), option.gradientEnd()).build()
                : card.verticalGradient(option.fill(), option.gradientEnd()).build();
    }

    private Style cardStyle(BuildScope scope, PartComponent<A, SelectCardPart, ItemState<Text>> parts,
                            ItemState<Text> state, Theme theme, Style parent, boolean standalone) {
        var style = parts.resolve(scope, SelectCardPart.CARD, state, PartComponent.inherit(Style.builder().width(scope.defaultWidth()).padding(4)
                .radius(3).fill(standalone ? theme.surface() : null).border(selected ? theme.accent() : theme.border()), parent).build());
        // Paint the option background with the card border in one rounded box.
        if (!standalone && style.fill() == null) style = optionBackground(style.toBuilder(), parent);
        if (!parts.rearranges() && scope.width() <= style.paddingLeft() + style.paddingRight()) {
            throw new IllegalArgumentException("SelectCard needs width " + (style.paddingLeft() + style.paddingRight() + 1)
                    + " or more including padding");
        }
        // The default card occupies the slot left after its outer margins.
        if (style.width() == scope.width() && (style.marginLeft() > 0 || style.marginRight() > 0)) {
            long margins = (long) style.marginLeft() + style.marginRight();
            if (margins > scope.width()) throw new IllegalArgumentException(
                    "SelectCard needs width " + margins + " for margins, available " + scope.width());
            return style.toBuilder().width(scope.width() - (int) margins).build();
        }
        return style;
    }

    private Node<A> withSides(Node<A> text, BuildScope scope, java.util.Map<SelectCardPart, Node<A>> nodes, int width) {
        var row = new ArrayList<Node<A>>(3);
        if (nodes.containsKey(SelectCardPart.LEADING)) { row.add(nodes.get(SelectCardPart.LEADING)); }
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
        row.add(DataLabels.share(scope, width, center));
        if (nodes.containsKey(SelectCardPart.TRAILING)) { row.add(nodes.get(SelectCardPart.TRAILING)); }
        return Node.row(0, row);
    }

    /** Keeps side actions and status text outside the card action in plain dialogs.
     * @since 7.15.0 */
    @Override
    @ApiStatus.Experimental
    protected Node<A> defaultPlain(BuildScope scope) {
        Node<A> content = Node.text(DataLabels.name(scope, name));
        if (selected) {
            content = Node.row(2, Node.text(Text.plain("[x]")), content);
        }
        if (detail != null) {
            content = Node.column(1, content, Node.text(detail));
        }
        Node<A> card = target(scope, content);
        if (leading == null && trailing == null) { return card; }
        var parts = new ArrayList<Node<A>>(3);
        if (leading != null && !(leading instanceof Node.Icon<?>)) { parts.add(leading); }
        parts.add(card);
        if (trailing != null) { parts.add(trailing); }
        return parts.size() == 1 ? card : Node.column(0, parts);
    }

    Node<A> target(BuildScope scope, Node<A> content) {
        return action == null && hint == null ? content :
                action == null ? Node.hover(DataLabels.name(scope, name), hint, content).key(key) : Node.target(DataLabels.name(scope, name), action, content).hint(hint).key(key);
    }
}
