package com.ultikits.ultitools.ui.layout;

import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.Layout;
import com.ultikits.ultitools.ui.Tone;
import java.util.List;
import java.util.Objects;
import org.junit.jupiter.api.Test;
import static com.ultikits.ultitools.ui.layout.DataPartsTest.S;
import static org.junit.jupiter.api.Assertions.*;

class DisplayPartsTest {
    static final Text TITLE = Text.plain("Inventory");
    static final Text DETAIL = Text.plain("No matching items");
    static final Text RESET = Text.plain("Clear filters");
    static final PartComponent<String,CardPart,ControlState> CARD = Card.<String>builder()
            .title(TITLE).description(DETAIL).content(Node.text(Text.plain("0 results")))
            .footer(Node.text(RESET)).build();
    static final PartComponent<String,BadgePart,ControlState> BADGE = Badge.<String>of(Text.plain("Ready"), Tone.SUCCESS);
    static final PartComponent<String,SeparatorPart,ControlState> SEP = Separator.<String>horizontal(Text.plain("Today"));
    static final PartComponent<String,AlertPart,ControlState> ALERT = Alert.<String>builder(TITLE).tone(Tone.WARNING).icon(Node.text(Text.plain("!")))
            .description(DETAIL).action(RESET,"reset").build().key("clear").hint(DETAIL);
    static final PartComponent<String,EmptyStatePart,ControlState> EMPTY = EmptyState.<String>builder(TITLE).icon(Node.text(Text.plain("[]")))
            .description(DETAIL).action(RESET,"reset").build().key("clear").hint(DETAIL);

    @Test void displayParts() {
        check(CARD, CardPart.values());
        check(BADGE, BadgePart.values());
        check(SEP, SeparatorPart.values());
        check(ALERT, AlertPart.values());
        check(EMPTY, EmptyStatePart.values());
        for (var view : List.of(ALERT, EMPTY)) {
            for (var node : List.of(view, view.buildPlain(S))) {
                var drawing = Drawing.record(node,S,162);
                assertEquals(List.of("reset"),drawing.actions());
                assertTrue(drawing.commands().stream().anyMatch(c -> c instanceof DrawCommand.Hit h
                        && "clear".equals(h.key()) && DETAIL.equals(h.hint())));
            }
        }
    }

    static <P extends Enum<P> & Part<V>, V> void check(PartComponent<String,P,V> view, P[] parts) {
        var base = Drawing.record(view,S,162);
        for (var theme : List.of(Theme.DARK,Theme.LIGHT)) {
            for (var appearance : Layout.Appearance.values()) {
                var page = Layout.<String>builder(TITLE).root(view).theme(theme).appearance(appearance).build();
                assertEquals(base.actions(),Drawing.layout(page,S.locale(),S.measure(),S.resolve()).actions());
            }
        }
        for (var part : parts) {
            var styled = view.style(part,(b,x) -> b.fill(0x123456));
            assertTrue(Drawing.record(styled,S,162).commands().stream().anyMatch(cmd ->
                    cmd instanceof DrawCommand.Box b && Objects.equals(b.fill(),0x123456)),part.name());
            var replaced = view.render(part,c -> Node.space(2,2));
            assertNotEquals(base.commands(),Drawing.record(replaced,S,162).commands(),part.name());
            assertEquals(Drawing.record(view.buildPlain(S),S,162),Drawing.record(replaced.buildPlain(S),S,162));
        }
    }

    @Test void missingPartsAndDimensions() {
        assertThrows(IllegalArgumentException.class, () -> Drawing.record(Card.builder().build()
                .style(CardPart.TITLE,(s,x) -> s.bold(true)),S,162));
        assertThrows(IllegalArgumentException.class, () -> Drawing.record(Separator.horizontal()
                .style(SeparatorPart.LINE,(s,x) -> s.bold(true)),S,162));
        assertThrows(IllegalArgumentException.class, () -> Drawing.record(BADGE.items((s,n) -> Node.column(0,n)),S,162));
        assertThrows(IllegalArgumentException.class, () -> Separator.vertical(0));
        Drawing.record(Card.builder().build(),S,162);
        Drawing.record(Separator.vertical(48,TITLE),S,162);
        Drawing.record(Separator.vertical(18),S,162);
        Drawing.record(Separator.horizontal(),S,162);
        var longText = Text.plain("Word".repeat(100));
        Drawing.record(Badge.of(longText),S.withSize(32,162),162);
        Drawing.record(Separator.horizontal(longText),S.withSize(48,162),162);
        assertEquals(List.of("reset"), Drawing.record(ALERT.render(AlertPart.ACTION,c -> Node.text(TITLE)),S,162).actions());
    }

    @Test void intrinsicDisplayRows() {
        for (var view : List.of(ALERT,EMPTY,CARD,BADGE,Separator.<String>vertical(20))) {
            assertTrue(Drawing.record(Node.row(4,view,Node.text(DataPartsTest.X)),S,162)
                    .commands().stream().anyMatch(c -> c instanceof DrawCommand.Line line
                            && "X".equals(line.runs().getFirst().text())));
            assertTrue(Drawing.record(Node.row(4,Card.<String>builder().content(view).build(),Node.text(DataPartsTest.X)),S,162)
                    .commands().stream().anyMatch(c -> c instanceof DrawCommand.Line line
                            && "X".equals(line.runs().getFirst().text())));
        }
    }

    @Test void horizontalRulesNeedAssignedRowWidth() {
        for (var rule : List.of(SEP,Separator.<String>horizontal())) {
            var error = assertThrows(IllegalArgumentException.class,
                    () -> Drawing.record(Node.row(4,rule,Node.text(TITLE)),S,162));
            assertTrue(error.getMessage().contains("Node.fill"),error::getMessage);
            Drawing.record(Node.row(4,Node.fill(rule),Node.text(TITLE)),S,162);
        }
    }

    @Test void decorativeRulesDoNotConsumePlainEntries() {
        for (var rule : List.of(Separator.horizontal(),Separator.vertical(20)))
            assertTrue(Drawing.record(rule.buildPlain(S),S,162).commands().isEmpty());
    }

    @Test void statusAndActionNamesStayOnOneLine() {
        for (var name : List.of(Text.plain("a\nb"),Text.plain("  "))) {
            var expected = S.plain(name).isBlank() ? "—" : S.plain(S.singleLine(name));
            for (var view : List.of(Badge.<String>of(name),Alert.<String>builder(TITLE).action(name,"go").build(),
                    EmptyState.<String>builder(TITLE).action(name,"go").build())) {
                for (var node : List.of(view,view.buildPlain(S))) {
                    var lines = Drawing.record(node,S,162).commands().stream().filter(DrawCommand.Line.class::isInstance)
                            .map(DrawCommand.Line.class::cast).toList();
                    assertEquals(expected,lines.getLast().runs().getFirst().text());
                }
            }
        }
    }
}
