package com.ultikits.ultitools.ui.layout;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import org.jetbrains.annotations.ApiStatus;

/** One collapsible section or a group. The default permits one open section.
 * Keep expanded IDs in page state. Reduce toggle actions against that state on every click.
 * In layout, HEADER and wrapBody bind the trigger. CONTENT is separate and only present when open.
 * A stationary header can repeat across a row count change on non-form panels of at most 13 rows each.
 * If either panel has 14 or more rows, a row count change restores the 300 ms guard.
 * Selections and toggles ignore IDs that are no longer present.
 * <pre>{@code
 * var header = GroupItem.of("a", Text.plain("Details"), "a");
 * var section = Accordion.Section.of(header, Node.text(Text.plain("In stock")));
 * var view = Accordion.of(List.of(section)).expanded(Set.of("a"));
 * }</pre>
 * @since 7.15.0 */
@ApiStatus.Experimental
public final class Accordion<A> extends DataComponent<A,AccordionPart,GroupItem<?>,Accordion<A>> {
    private final List<Section<A>> sections;
    private final GroupSelection expansion;

    /** The content can contain its own independent buttons.
     * Example: {@code Accordion.Section.of(GroupItem.of("a", title, "a"), Node.text(detail))}.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public static final class Section<A> {
        private final GroupItem<A> header;
        private final Node<A> content;

        private Section(GroupItem<A> header, Node<A> content) {
            this.header = Objects.requireNonNull(header);
            this.content = Objects.requireNonNull(content);
        }

        /** @since 7.15.0 */
        @SuppressWarnings("unchecked") // The immutable header only supplies an action.
        @ApiStatus.Experimental public static <A> Section<A> of(GroupItem<? extends A> header, Node<A> content) {
            return new Section<>((GroupItem<A>) header,content);
        }
    }

    private Accordion(List<Section<A>> sections, GroupSelection.Mode mode, Set<String> ids,
                      Edits<A,AccordionPart,GroupItem<?>> edits) {
        super(edits);
        this.sections = sections;
        this.expansion = new GroupSelection(sections.stream().map(s -> s.header).toList(),mode,ids);
    }

    /** @since 7.15.0 */
    @SuppressWarnings("unchecked") // Immutable snapshots only produce actions of type A.
    @ApiStatus.Experimental public static <A> Accordion<A> of(List<? extends Section<? extends A>> sections) {
        return new Accordion<>((List<Section<A>>) (List<?>) List.copyOf(sections),GroupSelection.Mode.SINGLE,Set.of(),p -> p);
    }

    /** Allow independent expansion of any number of sections.
     * @since 7.15.0 */
    @ApiStatus.Experimental public Accordion<A> multiple() {
        return new Accordion<>(sections,GroupSelection.Mode.MULTIPLE,expansion.active(),edits);
    }

    /** @since 7.15.0 */
    @ApiStatus.Experimental public Accordion<A> expanded(Set<String> ids) {
        return new Accordion<>(sections,expansion.mode(),ids,edits);
    }

    /** Returns the next expanded IDs without mutating the view.
     * @since 7.15.0 */
    @ApiStatus.Experimental public Set<String> toggle(String id) { return expansion.toggle(id,true); }

    @Override protected Accordion<A> copy(Edits<A,AccordionPart,GroupItem<?>> edits) {
        return new Accordion<>(sections,expansion.mode(),expansion.active(),edits);
    }

    @Override protected PartComponent<A,AccordionPart,ItemState<GroupItem<?>>> defaults() {
        return PartComponent.<A,AccordionPart,ItemState<GroupItem<?>>>builder("Accordion")
                .arrangeable().repeated().plain(this::defaultPlain).packed(this::packed).build();
    }

    @Override protected Node<A> defaultPlain(BuildScope scope) {
        var lines = new ArrayList<Node<A>>();
        for (var section : sections) {
            boolean open = expansion.active().contains(section.header.id());
            lines.add(section.header.plain(scope,open ? "- " : "+ "));
            if (open) lines.add(section.content);
        }
        return Node.column(0,lines);
    }

    private Node<A> packed(BuildScope scope, PartComponent<A,AccordionPart,ItemState<GroupItem<?>>> parts) {
        var nodes = new ArrayList<Node<A>>();
        for (var section : sections) {
            int index = nodes.size();
            UiComponent<A> item = local -> section(local,parts,section,index);
            nodes.add(item);
        }
        return parts.arrangeItems(scope,true,nodes,() -> Node.column(3,nodes));
    }

    private Node<A> section(BuildScope scope, PartComponent<A,AccordionPart,ItemState<GroupItem<?>>> parts,
                            Section<A> section, int index) {
        var trigger = section.header;
        var name = trigger.name(scope);
        boolean open = expansion.active().contains(trigger.id());
        boolean enabled = trigger.action() != null;
        var state = ItemState.<GroupItem<?>>builder(trigger).row(index).expanded(open)
                .enabled(enabled).clickable(true).build();
        var theme = scope.theme();
        var base = Style.builder().width(scope.defaultWidth()).padding(4).radius(3).fill(theme.surface())
                .border(open ? theme.accent() : theme.border()).textColor(enabled ? theme.text() : theme.muted()).build();
        var frame = parts.resolve(scope, AccordionPart.HEADER, state, base);
        int ink = SelectionMarks.ink(theme, enabled, frame, base.textColor());
        var markerStyle = SelectionMarks.graphic(scope, parts, AccordionPart.MARKER, state,
                Style.builder().minWidth(8).textColor(ink));
        var marker = parts.resolvedPart(AccordionPart.MARKER, state, enabled, markerStyle,
                SelectionMarks.align(markerStyle, 7,
                        SelectionMarks.chevron(open, Objects.requireNonNullElse(markerStyle.textColor(), ink))));
        var label = parts.part(AccordionPart.LABEL,state,enabled,Style.builder().build(),
                Node.<A>text(name).overflow(Node.Overflow.ELLIPSIS));
        Function<Node<A>,Node<A>> wrap = child -> trigger.target(name,parts.resolvedPart(AccordionPart.HEADER,state,enabled,frame,child));
        var header = wrap.apply(Node.row(4,marker,DataLabels.share(scope,label)));
        var nodes = new EnumMap<AccordionPart,Node<A>>(AccordionPart.class);
        nodes.put(AccordionPart.HEADER,header);
        nodes.put(AccordionPart.LABEL,label);
        nodes.put(AccordionPart.MARKER,marker);
        if (open) {
            nodes.put(AccordionPart.CONTENT,parts.part(AccordionPart.CONTENT,state,true,
                    Style.builder().width(scope.defaultWidth()).padding(4).build(),section.content));
        }
        return parts.arrange(scope,state,true,nodes,wrap,() -> open
                ? Node.column(0,header,nodes.get(AccordionPart.CONTENT)) : header);
    }
}
