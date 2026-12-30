package com.ultikits.ultitools.ui.layout;

import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.Choice;
import com.ultikits.ultitools.ui.Layout;
import com.ultikits.ultitools.ui.dialog.LayoutFallback;
import com.ultikits.ultitools.ui.dialog.layout.LayoutFonts;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.junit.jupiter.api.Test;
import static com.ultikits.ultitools.ui.layout.DataPartsTest.S;
import static org.junit.jupiter.api.Assertions.*;

class DisclosurePartsTest {
    static final GroupItem<String> FIRST = GroupItem.of("a",Text.plain("Overview"),"a").key("overview").hint(Text.plain("Summary"));
    static final GroupItem<String> SECOND = GroupItem.of("b",Text.plain("Details"),"b");
    static final Accordion<String> FAQ = Accordion.of(List.of(
            Accordion.Section.of(FIRST,Node.text(Text.plain("Three items in stock"))),
            Accordion.Section.of(SECOND,Node.text(Text.plain("Delivery tomorrow"))))).expanded(Set.of("a"));
    static final ButtonGroup<String> GROUP = ButtonGroup.of(List.of(FIRST,SECOND)).single("a");

    @Test void partsAndKeys() {
        DisplayPartsTest.check(FAQ.parts(),AccordionPart.values());
        DisplayPartsTest.check(GROUP.parts(),ButtonGroupPart.values());
        for (var view : List.<UiComponent<String>>of(FAQ,GROUP,GROUP.multiple(Set.of("a","b")),
                ButtonGroup.of(List.of(FIRST,SECOND)))) {
            for (var node : List.of(view,view.buildPlain(S))) {
                var drawing = Drawing.record(node,S,162);
                assertEquals(List.of("a","b"),drawing.actions());
                assertTrue(drawing.commands().stream().anyMatch(c -> c instanceof DrawCommand.Hit h
                        && "overview".equals(h.key()) && S.plain(h.hint()).equals("Summary")));
            }
        }
    }

    @Test void stateLivesInThePage() {
        assertEquals(Set.of("b"),FAQ.toggle("b"));
        assertEquals(Set.of(),FAQ.toggle("a"));
        assertEquals(Set.of("a","b"),FAQ.multiple().toggle("b"));
        assertEquals(Set.of("b"),GROUP.toggle("b"));
        assertEquals(Set.of("a"),GROUP.toggle("a"));
        var ids = Set.<String>of();
        for (String click : List.of("a","b","a")) ids = GROUP.multiple(ids).toggle(click);
        assertEquals(Set.of("b"),ids);
        assertThrows(IllegalArgumentException.class,() -> FAQ.expanded(Set.of("a","b")));
        assertThrows(IllegalArgumentException.class,() -> ButtonGroup.of(List.of(FIRST,FIRST)));
        assertThrows(IllegalArgumentException.class,() -> ButtonGroup.of(List.of(FIRST)).toggle("a"));
    }

    @Test void removedItemsAreIgnored() {
        assertEquals(Set.of(),GROUP.single("gone").toggle("gone"));
        assertEquals(Set.of("a"),GROUP.multiple(Set.of("a","gone")).toggle("gone"));
        assertEquals(Set.of("a"),FAQ.expanded(Set.of("a","gone")).toggle("gone"));
        assertEquals(Set.of("b"),FAQ.multiple().expanded(Set.of("gone")).toggle("b"));
    }

    @Test void intrinsicDisclosureRows() {
        for (var view : List.<UiComponent<String>>of(FAQ,GROUP)) {
            assertEquals(List.of("a","b"),Drawing.record(Node.row(4,view,Node.text(DataPartsTest.X)),S,162).actions());
            assertEquals(List.of("a","b"),Drawing.record(Node.row(4,Card.<String>builder().content(view).build(),Node.text(DataPartsTest.X)),S,162).actions());
        }
    }

    @Test void headersAlignAcrossExpansionStates() {
        var scope = BuildScope.of(Theme.LIGHT,196,Locale.ENGLISH,LayoutFonts.INSTANCE,S.resolve());
        var labels = Drawing.record(FAQ,scope,162).commands().stream()
                .filter(DrawCommand.Line.class::isInstance).map(DrawCommand.Line.class::cast)
                .filter(line -> Set.of("Overview","Details").contains(line.runs().getFirst().text())).toList();
        assertEquals(2,labels.size());
        assertEquals(labels.getFirst().x(),labels.getLast().x());
    }

    @Test void expandedBackgroundSpansHeaderWidth() {
        var view = FAQ.style(AccordionPart.CONTENT,(b,state) -> b.fill(0x123456));
        assertTrue(Drawing.record(view,S,162).commands().stream().anyMatch(c -> c instanceof DrawCommand.Box box
                && Integer.valueOf(0x123456).equals(box.fill()) && box.rect().width() == S.width()));
    }

    @Test void rearrangedDisabledAndEmpty() {
        var disabled = GroupItem.<String>of("off",Text.plain("Unavailable"),null);
        var single = Accordion.of(List.of(Accordion.Section.of(disabled,Controls.button(Text.plain("Open"),"go"))));
        assertEquals(Set.of(),single.toggle("off"));
        assertEquals(Set.of("a"),ButtonGroup.of(List.of(FIRST,disabled)).single("a").toggle("off"));
        assertTrue(Drawing.record(single,S,162).actions().isEmpty());
        assertEquals(List.of("go"), Drawing.record(single.expanded(Set.of("off")),S,162).actions());
        assertTrue(Drawing.record(ButtonGroup.of(List.of(disabled)),S,162).actions().isEmpty());
        assertEquals(List.of("b","a"),Drawing.record(GROUP.items((s,n) -> Node.column(2,n.reversed())),S,162).actions());
        assertEquals(List.of("b","a"),Drawing.record(FAQ.items((s,n) -> Node.column(2,n.reversed())),S,162).actions());
        assertEquals(List.of("a","b"),Drawing.record(GROUP.render(ButtonGroupPart.BUTTON,c -> Node.text(FIRST.label())),S,162).actions());
        Drawing.record(Accordion.of(List.of()),S,162);
        Drawing.record(ButtonGroup.of(List.of()),S,162);
    }

    private static Choice<?> plain(Node<String> root) {
        var page = Layout.<String>builder(DisplayPartsTest.TITLE).root(root).build();
        return (Choice<?>) LayoutFallback.pages(page,S).getFirst();
    }

    @Test void fallbackKeepsTextAndMarksCurrentState() {
        var faq = plain(FAQ);
        assertEquals(List.of(Text.plain("Three items in stock")),faq.body());
        assertEquals(List.of("- Overview","+ Details"),faq.options().stream().map(o -> S.plain(o.label())).toList());
        assertEquals(List.of("(*) Overview","( ) Details"),plain(GROUP).options().stream().map(o -> S.plain(o.label())).toList());
        assertEquals(List.of("[x] Overview","[x] Details"),plain(GROUP.multiple(Set.of("a","b")))
                .options().stream().map(o -> S.plain(o.label())).toList());
        assertEquals(List.of("Inventory","No matching items","0 results","Clear filters","Ready","Today"),
                plain(Node.column(0,DisplayPartsTest.CARD,DisplayPartsTest.BADGE,DisplayPartsTest.SEP))
                        .body().stream().map(S::plain).toList());
        for (var view : List.of(DisplayPartsTest.ALERT,DisplayPartsTest.EMPTY)) {
            var notice = plain(view);
            assertTrue(notice.body().containsAll(List.of(DisplayPartsTest.TITLE, DisplayPartsTest.DETAIL)));
            assertEquals("Clear filters",S.plain(notice.options().getFirst().label()));
        }
    }

    @Test void themeLayoutAndWidth() {
        var theme = Theme.DARK.toBuilder().style(ButtonGroupPart.BUTTON,(b,x) -> b.fill(1234)).build();
        var local = BuildScope.of(theme,80,S.locale(),S.measure(),S.resolve());
        var group = GROUP.layout(c -> c.wrapBody(c.get(ButtonGroupPart.LABEL)));
        var drawing = Drawing.record(group,local,162);
        assertEquals(2,drawing.commands().stream().filter(c -> c instanceof DrawCommand.Box b
                && Integer.valueOf(1234).equals(b.fill())).count());
        assertEquals(List.of("a","b"),drawing.actions());
        assertEquals(List.of("a","b"),Drawing.record(FAQ.layout(c ->
                c.wrapBody(c.get(AccordionPart.LABEL))),local,162).actions());
        assertThrows(IllegalArgumentException.class,() -> Drawing.record(GROUP,S.withSize(10,162),162));
        assertThrows(IllegalArgumentException.class,() -> ButtonGroup.of(List.of(FIRST,SECOND.key("overview"))));
    }
}
