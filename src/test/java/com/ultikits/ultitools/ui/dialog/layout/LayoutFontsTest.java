package com.ultikits.ultitools.ui.dialog.layout;

import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.layout.BuildScope;
import com.ultikits.ultitools.ui.layout.DrawCommand;
import com.ultikits.ultitools.ui.layout.Drawing;
import com.ultikits.ultitools.ui.layout.FontSize;
import com.ultikits.ultitools.ui.layout.Node;
import com.ultikits.ultitools.ui.layout.Theme;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class LayoutFontsTest {
    @Test void commonSymbolsInTitlesAndBodyUseMeasuredGlyphs() {
        var fonts = LayoutFonts.INSTANCE;
        for (FontSize size : List.of(FontSize.TITLE,FontSize.BODY)) {
            var runs = fonts.runs("⚠️✔✖⭐❤→▶\ufe45",size,false,0);
            assertEquals("⚠✔✖⭐❤→▶□",String.join("",runs.stream().map(LayoutFonts.Run::text).toList()));
            assertEquals(fonts.width("⚠",size,false),fonts.width("⚠️",size,false));
        }
    }

    @Test void roundsOnlyOnce() {
        var fonts = LayoutFonts.INSTANCE;
        assertEquals(29, fonts.width("A中i W0", FontSize.BODY, false));
        assertEquals(66, fonts.width("…".repeat(8), FontSize.BODY, false));
        assertEquals(115, fonts.runs("A中i W0", FontSize.BODY, false, 0).getFirst().advance4());
    }

    @Test void boldOverprintsOncePerSpanAndColorDoesNotRoundTheAdvance() {
        var fonts = LayoutFonts.INSTANCE;
        var plain = new DrawCommand.Run("…",0,false);
        var bold = new DrawCommand.Run("…",1,true);
        assertEquals(66,fonts.width(java.util.Collections.nCopies(8,plain),FontSize.BODY));
        assertEquals(67,fonts.width(java.util.Collections.nCopies(8,bold),FontSize.BODY));
        assertEquals(116,fonts.runs("A中i W0",FontSize.BODY,true,0).getFirst().advance4());
        assertEquals(29,fonts.width(List.of(new DrawCommand.Run("A中",0,true),
                new DrawCommand.Run("i W0",1,true)),FontSize.BODY));
        assertEquals(30,fonts.width(List.of(new DrawCommand.Run("A",0,true),new DrawCommand.Run("中",1,false),
                new DrawCommand.Run("i W0",1,true)),FontSize.BODY));
    }

    @Test void fontsAndResiduals() {
        var fonts = LayoutFonts.INSTANCE;
        for (FontSize size : FontSize.values()) for (int d=-4; d<=4; d++) {
            var runs = fonts.runs("中éЖ汐あ龘😀W",size,true,d);
            assertEquals(4,runs.size());
            assertEquals(0,runs.get(0).residualY());
            assertEquals("汐あ",runs.get(1).text());
            boolean title = size == FontSize.TITLE;
            int shift = title ? List.of(-3,-3,-3,0,0,0,3,3,3).get(d+4) : d-d%2;
            assertEquals(title ? 80 : 64,runs.get(1).advance4());
            assertEquals(LayoutSprites.BASE + (title ? "t9_" : "t8_") + shift,runs.get(1).font().value());
            assertEquals(d-shift,runs.get(1).residualY());
            assertTrue(Math.abs(runs.get(1).residualY()) <= 1);
            assertEquals(d,runs.get(2).residualY());
            assertEquals(68,runs.get(2).advance4());
            assertEquals(runs.getFirst().font(),runs.getLast().font());
            assertEquals(fonts.width("中éЖ汐あ龘😀W",size,true),
                    Math.ceilDiv(runs.stream().mapToInt(LayoutFonts.Run::advance4).sum(),4));
        }
    }

    @Test void extraFaceMatchesFreeTypeFullEmAdvances() {
        byte[] metrics = LayoutSprites.asset("widths.bin");
        int checked = 0;
        for (int cp = 0; cp < 65536; cp++) {
            if (metrics[8*65536+cp] == 0) continue;
            String glyph = Character.toString(cp);
            for (var size : List.of(FontSize.BODY, FontSize.TITLE)) {
                var run = LayoutFonts.INSTANCE.runs(glyph, size, false, 0).getFirst();
                assertEquals(glyph, run.text());
                assertEquals(size.pixels()*4, run.advance4(), glyph);
            }
            checked++;
        }
        assertEquals(3452, checked);
        for (String mark : List.of("\u3099", "\u309a")) {
            assertThrows(LayoutFonts.Unmeasurable.class, () -> LayoutFonts.INSTANCE.width(mark, FontSize.TITLE, false));
        }
    }

    @Test void titleClippingIncludesTheBoldOverprint() {
        var scope = BuildScope.of(Theme.LIGHT, 30, Locale.CHINESE, LayoutFonts.INSTANCE, t -> ((Text.Literal) t).component());
        var text = Text.plain("汐汐汐汐");
        for (boolean bold : List.of(true, false)) {
            var label = Node.text(text).size(FontSize.TITLE).color(123).bold(bold).overflow(Node.Overflow.ELLIPSIS);
            var line = Drawing.record(label, scope, 10).commands().stream()
                    .filter(DrawCommand.Line.class::isInstance).map(DrawCommand.Line.class::cast).findFirst().orElseThrow();
            assertEquals(List.of(new DrawCommand.Run(bold ? "汐…" : "汐汐…", 123, bold)), line.runs());
            assertEquals(bold ? 41 : 40, scope.width(text, FontSize.TITLE, bold));
        }
    }

    @Test void unknownAndComplex() {
        var fonts = LayoutFonts.INSTANCE;
        var runs = fonts.runs("𠮷\ue012\ud800\n\t\u0001",FontSize.SMALL,false,-4);
        assertEquals("□□□",runs.getFirst().text());
        assertEquals(72,runs.getFirst().advance4());
        assertTrue(fonts.runs("",FontSize.TITLE,false,0).isEmpty());
        for (String s : List.of("عربي", "עברית", "e\u0301", "👨‍👨‍👦"))
            assertThrows(LayoutFonts.Unmeasurable.class, () -> fonts.width(s,FontSize.BODY,false));
        assertThrows(IllegalArgumentException.class, () -> fonts.runs("A",FontSize.BODY,false,5));
    }

    /** It keeps the words of a command on one line, and has to look like any other space. */
    @Test void aNoBreakSpaceIsDrawnAsASpace() {
        var fonts = LayoutFonts.INSTANCE;
        for (var size : FontSize.values()) {
            assertEquals(fonts.runs("/upm pending", size, false, 0), fonts.runs("/upm\u00a0pending", size, false, 0));
            var line = List.of(new DrawCommand.Run("/upm\u00a0pending", 0xffffff, false));
            assertEquals(fonts.width("/upm pending", size, false), fonts.width(line, size));
        }
    }

    @Test void localizedSpacesKeepTheirVanillaAdvance() {
        var fonts = LayoutFonts.INSTANCE;
        String spaces = "\u202f\u2000\u2001\u2002\u2003\u2004\u2005\u2006\u2007\u2008\u2009\u200a\u205f";
        for (char space : spaces.toCharArray()) {
            var run = fonts.runs(String.valueOf(space), FontSize.BODY, false, 0).getFirst();
            assertEquals(String.valueOf(space), run.text());
            assertEquals(20, run.advance4());
        }
        var time = fonts.runs("3:45\u202fPM", FontSize.BODY, true, 0);
        assertEquals("\u202f", time.get(1).text());
        assertEquals(20, time.get(1).advance4());
        int plain = fonts.runs("3:45\u202fPM", FontSize.BODY, false, 0).stream().mapToInt(LayoutFonts.Run::advance4).sum();
        assertEquals(plain + 1, time.stream().mapToInt(LayoutFonts.Run::advance4).sum());
    }
}
