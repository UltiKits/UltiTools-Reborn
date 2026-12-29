package com.ultikits.ultitools.ui.dialog.layout;

import com.ultikits.ultitools.ui.layout.DrawCommand;
import java.util.List;
import com.ultikits.ultitools.ui.layout.FontSize;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class LayoutFontsTest {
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
            assertEquals(64,runs.get(1).advance4());
            assertEquals(d%2,runs.get(1).residualY());
            assertEquals(d,runs.get(2).residualY());
            assertEquals(68,runs.get(2).advance4());
            assertEquals(runs.getFirst().font(),runs.getLast().font());
            assertEquals(fonts.width("中éЖ汐あ龘😀W",size,true),
                    Math.ceilDiv(runs.stream().mapToInt(LayoutFonts.Run::advance4).sum(),4));
        }
    }

    @Test void unknownAndComplex() {
        var fonts = LayoutFonts.INSTANCE;
        var runs = fonts.runs("𠮷\ue012\ud800\n\t\u0001",FontSize.SMALL,false,-4);
        assertEquals("□□□",runs.getFirst().text());
        assertEquals(72,runs.getFirst().advance4());
        assertTrue(fonts.runs("",FontSize.TITLE,false,0).isEmpty());
        for (String s : java.util.List.of("عربي", "עברית", "e\u0301", "👨‍👨‍👦"))
            assertThrows(LayoutFonts.Unmeasurable.class, () -> fonts.width(s,FontSize.BODY,false));
        assertThrows(IllegalArgumentException.class, () -> fonts.runs("A",FontSize.BODY,false,5));
    }

    @Test void localizedSpacesKeepTheirVanillaAdvance() {
        var fonts = LayoutFonts.INSTANCE;
        String spaces = "\u00a0\u202f\u2000\u2001\u2002\u2003\u2004\u2005\u2006\u2007\u2008\u2009\u200a\u205f";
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
