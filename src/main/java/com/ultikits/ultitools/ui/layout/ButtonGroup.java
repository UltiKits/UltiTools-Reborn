package com.ultikits.ultitools.ui.layout;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Set;
import java.util.function.Function;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

/** Adjacent action buttons. Use single or multiple to display selection from page state.
 * Pass item IDs as actions and reduce each click against the latest page state.
 * Selections and toggles ignore IDs that are no longer present.
 * <pre>{@code
 * var a = GroupItem.of("a", Text.plain("List"), "a");
 * var b = GroupItem.of("b", Text.plain("Grid"), "b");
 * var view = ButtonGroup.of(List.of(a,b)).single("a");
 * }</pre>
 * @since 7.15.0 */
@ApiStatus.Experimental
public final class ButtonGroup<A> extends DataComponent<A,ButtonGroupPart,GroupItem<?>,ButtonGroup<A>> {
    private final List<GroupItem<A>> buttons;
    private final GroupSelection selection;

    private ButtonGroup(List<GroupItem<A>> buttons, GroupSelection selection,
                        Edits<A,ButtonGroupPart,GroupItem<?>> edits) {
        super(edits);
        this.buttons = buttons;
        this.selection = selection;
    }

    /** Start in action mode with no selection.
     * @since 7.15.0 */
    @SuppressWarnings("unchecked") // Immutable snapshots only produce actions of type A.
    @ApiStatus.Experimental public static <A> ButtonGroup<A> of(List<? extends GroupItem<? extends A>> items) {
        var buttons = (List<GroupItem<A>>) (List<?>) List.copyOf(items);
        return new ButtonGroup<>(buttons,new GroupSelection(buttons,GroupSelection.Mode.ACTIONS,Set.of()),p -> p);
    }

    /** Null clears the single selection.
     * @since 7.15.0 */
    @ApiStatus.Experimental public ButtonGroup<A> single(@Nullable String id) {
        var ids = id == null ? Set.<String>of() : Set.of(id);
        return new ButtonGroup<>(buttons,new GroupSelection(buttons,GroupSelection.Mode.SINGLE,ids),edits);
    }

    /** @since 7.15.0 */
    @ApiStatus.Experimental public ButtonGroup<A> multiple(Set<String> ids) {
        return new ButtonGroup<>(buttons,new GroupSelection(buttons,GroupSelection.Mode.MULTIPLE,ids),edits);
    }

    /** Returns the next selection without mutating this view. In single mode a second click keeps the selection.
     * @since 7.15.0 */
    @ApiStatus.Experimental public Set<String> toggle(String id) { return selection.toggle(id,false); }

    @Override protected ButtonGroup<A> copy(Edits<A,ButtonGroupPart,GroupItem<?>> edits) {
        return new ButtonGroup<>(buttons,selection,edits);
    }

    @Override protected PartComponent<A,ButtonGroupPart,ItemState<GroupItem<?>>> defaults() {
        return PartComponent.<A,ButtonGroupPart,ItemState<GroupItem<?>>>builder("ButtonGroup")
                .arrangeable().repeated().plain(this::defaultPlain).packed(this::packed).build();
    }

    @Override protected Node<A> defaultPlain(BuildScope scope) {
        var lines = new ArrayList<Node<A>>();
        for (var button : buttons) {
            boolean on = selection.active().contains(button.id());
            String prefix = switch (selection.mode()) {
                case ACTIONS -> "";
                case SINGLE -> on ? "(*) " : "( ) ";
                case MULTIPLE -> on ? "[x] " : "[ ] ";
            };
            lines.add(button.plain(scope,prefix));
        }
        return Node.column(0,lines);
    }

    private Node<A> packed(BuildScope scope, PartComponent<A,ButtonGroupPart,ItemState<GroupItem<?>>> parts) {
        var nodes = new ArrayList<Node<A>>();
        for (var button : buttons) {
            int index = nodes.size();
            UiComponent<A> item = local -> face(local,parts,button,index);
            nodes.add(item);
        }
        return parts.arrangeItems(scope,true,nodes,() -> scope.defaultWidth() == 0
                ? Node.row(0,nodes) : Node.row(0,nodes.stream().map(Node::fill).toList()));
    }

    private Node<A> face(BuildScope scope, PartComponent<A,ButtonGroupPart,ItemState<GroupItem<?>>> parts,
                         GroupItem<A> button, int index) {
        var name = button.name(scope);
        var theme = scope.theme();
        boolean selected = selection.active().contains(button.id());
        boolean enabled = button.action() != null;
        var state = ItemState.<GroupItem<?>>builder(button).column(index).selected(selected)
                .enabled(enabled).clickable(true).build();
        int first = index == 0 ? 4 : 0;
        int last = index == buttons.size()-1 ? 4 : 0;
        var base = Style.builder().width(scope.defaultWidth()).padding(4).textAlign(Node.Alignment.CENTER)
                .topLeftRadius(first).bottomLeftRadius(first).topRightRadius(last).bottomRightRadius(last)
                .fill(selected ? theme.background() : theme.surface()).border(selected ? theme.accent() : theme.border())
                .bold(selected).textColor(enabled ? theme.text() : theme.muted()).build();
        var label = parts.part(ButtonGroupPart.LABEL,state,enabled,Style.builder().build(),
                Node.<A>text(name).overflow(Node.Overflow.ELLIPSIS));
        Function<Node<A>,Node<A>> wrap = child -> parts.part(ButtonGroupPart.BUTTON,state,enabled,base,child);
        var face = wrap.apply(label);
        var nodes = new EnumMap<ButtonGroupPart,Node<A>>(ButtonGroupPart.class);
        nodes.put(ButtonGroupPart.BUTTON,face);
        nodes.put(ButtonGroupPart.LABEL,label);
        return button.target(name,parts.arrange(scope,state,enabled,nodes,wrap,() -> face));
    }
}
